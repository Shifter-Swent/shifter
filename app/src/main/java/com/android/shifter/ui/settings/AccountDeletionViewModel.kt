// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import android.content.Context
import android.util.Log
import androidx.credentials.Credential
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.swent.shifter.R
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.authentication.AuthRepository
import com.swent.shifter.model.authentication.RecentLoginRequiredException
import com.swent.shifter.model.user.AccountDeletion
import com.swent.shifter.model.user.AccountLocalData
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.UserRepositoryException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Where a deletion stands, and what the user may still do about it. */
sealed interface AccountDeletionState {

  /** Whether resuming from here has to prove the account again. */
  val needsCredential: Boolean
    get() = false

  /** Nothing is being deleted: the account is whole and may be used, and nothing is to be said. */
  data object Idle : AccountDeletionState

  data object Running : AccountDeletionState

  /** Nothing was destroyed — the server says so, or nothing was attempted: the account is whole. */
  data object Failed : AccountDeletionState

  /**
   * The deletion started, or could not be proved not to have started, so it can only be finished.
   * [needsCredential] is set when the account has to be proved again: an authentication grown too
   * old, or a proof refused or never given.
   */
  data class MustFinish(override val needsCredential: Boolean) : AccountDeletionState

  /**
   * The account still owns [count] events, which go first. [mustFinish] tells the account that can
   * no longer be kept from the one nothing has been written for yet.
   */
  data class OwnsEvents(val count: Int, val mustFinish: Boolean) : AccountDeletionState

  /**
   * The server could not say whether the deletion began, so nothing was touched. [needsCredential]
   * is the one of the attempt before, so a retry asks for nothing it does not need.
   */
  data class Unreachable(override val needsCredential: Boolean) : AccountDeletionState

  /** The account is gone and the session with it. */
  data object Finished : AccountDeletionState
}

/**
 * Deletes the signed-in account: the data first, through [AccountDeletion], then the files the
 * phone keeps, then the authentication account, and the mark last of all. The deletion is marked on
 * the phone before anything irreversible, so one the process dies in the middle of is found again
 * at the next launch. It opens on [AccountDeletionState.MustFinish] for the screen that finishes a
 * deletion, and on [AccountDeletionState.Idle] for Settings, which starts one with [start].
 */
class AccountDeletionViewModel(
    private val auth: AuthRepository,
    private val users: UserRepository,
    private val accountDeletion: AccountDeletion,
    private val localData: AccountLocalData,
    /** Where the phone's files are written; a test passes one it can drain. */
    private val fileDispatcher: CoroutineDispatcher,
    /**
     * Where it opens: a deletion to finish for the screen that finishes one, [Idle] for Settings.
     */
    initial: AccountDeletionState = AccountDeletionState.MustFinish(true),
    /** The accounts being deleted; the process-wide one unless a test passes its own. */
    private val beingDeleted: MutableSet<String> = BEING_DELETED,
) : ViewModel() {

  private val _state = MutableStateFlow(initial)
  val state: StateFlow<AccountDeletionState> = _state.asStateFlow()

  /**
   * Finishes the deletion, asking for the Google account again only when the attempt before could
   * not prove it: every other failure is tried again as it is.
   */
  fun resume(context: Context, credentialManager: CredentialManager) {
    if (_state.value is AccountDeletionState.Running) return
    val uid = auth.currentUser()?.uid ?: return
    val before = _state.value
    val asks = before.needsCredential
    _state.value = AccountDeletionState.Running
    // Undispatched, so the server read starts without waiting for a turn on the main thread, and
    // the picker opens only once it has answered: offline, none opens for nothing.
    viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
      // Held from the first read to the last write: a server read taken before the guard could
      // be answered by a deletion that commits its tombstone and releases it a moment later.
      if (!beingDeleted.add(uid)) {
        _state.value = AccountDeletionState.MustFinish(needsCredential = asks)
        return@launch
      }
      try {
        // This screen only finishes a deletion, so the server confirms one began before anything
        // is destroyed again. Starting one is another entry point's business and skips this.
        when (startedOnTheServer(uid)) {
          false -> {
            withContext(fileDispatcher) { forget(uid) }
            _state.value = AccountDeletionState.Failed
            return@launch
          }
          null -> {
            _state.value = AccountDeletionState.Unreachable(asks)
            return@launch
          }
          true -> Unit
        }
        // Outside the uncancellable block: a picker walked away from must stay cancellable.
        val credential = if (asks) credential(context, credentialManager).getOrNull() else null
        if (asks && credential == null) {
          // The server answered, so the account is owed a proof rather than a stale failure.
          _state.value = AccountDeletionState.MustFinish(needsCredential = true)
          return@launch
        }
        // Uncancellable: leaving the screen must not stop a deletion under way, and stops no
        // write already sent. Off the main thread, since the phone's files are written as it goes.
        withContext(NonCancellable + fileDispatcher) {
          // Never left running: the screen offers nothing while a deletion is under way.
          _state.value =
              orNull("The deletion could not be finished") { delete(uid, credential, before) }
                  ?: AccountDeletionState.MustFinish(needsCredential = false)
        }
      } finally {
        // On every way out, a cancelled screen included.
        beingDeleted.remove(uid)
      }
    }
  }

  /**
   * Starts the deletion the user has just confirmed. The Google account is proved first, so nothing
   * is written until it is: a picker left alone, or a proof refused, keeps it whole.
   */
  fun start(context: Context, credentialManager: CredentialManager) {
    if (_state.value is AccountDeletionState.Running) return
    val uid = auth.currentUser()?.uid ?: return
    _state.value = AccountDeletionState.Running
    // Undispatched, so the picker opens without waiting for a turn on the main thread.
    viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
      // One deletion of an account at a time in this process, whichever screen asks for it.
      if (!beingDeleted.add(uid)) {
        _state.value = AccountDeletionState.MustFinish(needsCredential = false)
        return@launch
      }
      try {
        // Outside the uncancellable block: a picker walked away from must stay cancellable.
        val proof = credential(context, credentialManager)
        val credential = proof.getOrNull()
        if (credential == null) {
          // Nothing was asked of the server either way. Only the user closing the picker leaves
          // the account where it was; anything else is a failure to tell them about.
          _state.value =
              if (proof.exceptionOrNull() is GetCredentialCancellationException)
                  AccountDeletionState.Idle
              else AccountDeletionState.Failed
          return@launch
        }
        // Uncancellable: leaving Settings must not stop a deletion under way. Off the main
        // thread, since the phone's files are written as it goes.
        withContext(NonCancellable + fileDispatcher) {
          _state.value =
              orNull("The deletion could not be started") {
                delete(uid, credential, AccountDeletionState.Failed)
              } ?: AccountDeletionState.MustFinish(needsCredential = false)
        }
      } finally {
        // On every way out, a cancelled screen included.
        beingDeleted.remove(uid)
      }
    }
  }

  /** Forgets a failure once the user has been told of it, so it is reported only once. */
  fun failureShown() {
    _state.compareAndSet(AccountDeletionState.Failed, AccountDeletionState.Idle)
  }

  /** Closes the session without deleting anything more. */
  fun signOut() {
    auth.signOut().onFailure { Log.w(TAG, "Could not sign out of the deleted account", it) }
  }

  private suspend fun credential(
      context: Context,
      credentialManager: CredentialManager,
  ): Result<Credential> =
      try {
        val option =
            GetSignInWithGoogleOption.Builder(
                    serverClientId = context.getString(R.string.default_web_client_id)
                )
                .build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        Result.success(credentialManager.getCredential(context, request).credential)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "The account was not proved again", e)
        Result.failure(e)
      }

  /**
   * Deletes everything of [uid], the data on the server first. [before] is where the account stands
   * when nothing is written: the events it still owns, or [AccountDeletionState.Failed] for a
   * deletion that never started, which a refused proof then leaves whole.
   */
  private suspend fun delete(
      uid: String,
      credential: Credential?,
      before: AccountDeletionState,
  ): AccountDeletionState {
    if (credential != null) {
      val proved =
          withTimeoutOrNull(AUTH_TIMEOUT_MILLIS) { auth.reauthenticateWithGoogle(credential) }
              ?.getOrNull()
      // Nothing is written either way, so the deletion stands where it did, still to be proved.
      if (proved?.uid != uid) {
        return kept(before, AccountDeletionState.MustFinish(needsCredential = true))
      }
    }
    // The session may have ended while another deletion of the same account finished, once
    // the guard was released: nothing of an account already gone is marked again.
    if (auth.currentUser()?.uid != uid) return AccountDeletionState.Finished
    try {
      if (!localData.startDeletion(uid)) {
        Log.w(TAG, "The deletion was not marked on the phone, so none was started")
        // The server confirmed the deletion a moment ago, so no failure before it still stands;
        // the events an organizer still owns do.
        return kept(
            before,
            (before as? AccountDeletionState.OwnsEvents)
                ?: AccountDeletionState.MustFinish(needsCredential = false),
        )
      }
      withTimeoutOrNull(DELETE_TIMEOUT_MILLIS) { accountDeletion.delete(uid) }
          // The wait stopped; the writes did not, so the deletion may have gone through.
          ?: return AccountDeletionState.MustFinish(needsCredential = false)
    } catch (e: UserRepositoryException.OwnsEvents) {
      if (!e.alreadyStarted) forget(uid)
      return AccountDeletionState.OwnsEvents(e.eventIds.size, e.alreadyStarted)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "The account's data could not be deleted", e)
      return whatTheServerSays(uid)
    }
    return deleteTheAuthAccount(uid)
  }

  /**
   * [otherwise], unless [before] already says the account was whole: a deletion that never started
   * leaves it whole, while one that did is still to be finished.
   */
  private fun kept(before: AccountDeletionState, otherwise: AccountDeletionState) =
      if (before is AccountDeletionState.Failed) before else otherwise

  /**
   * Only an absence the server confirms proves nothing was written: a read that fails or times out
   * leaves the deletion to be finished rather than the account to be used again.
   */
  private suspend fun whatTheServerSays(uid: String): AccountDeletionState {
    if (startedOnTheServer(uid) == false) {
      forget(uid)
      return AccountDeletionState.Failed
    }
    return AccountDeletionState.MustFinish(needsCredential = false)
  }

  /** Whether the server holds the tombstone, `null` when it could not say in time. */
  private suspend fun startedOnTheServer(uid: String): Boolean? =
      orNull("The deletion could not be confirmed") {
        withTimeoutOrNull(CONFIRM_TIMEOUT_MILLIS) { users.hasDeletionTombstone(uid) }
      }

  /**
   * [block]'s answer, or `null` with [message] logged. A cancellation is always rethrown: the
   * deletion of a screen that is gone runs on under [NonCancellable].
   */
  private suspend fun <T> orNull(message: String, block: suspend () -> T): T? =
      try {
        block()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, message, e)
        null
      }

  private suspend fun deleteTheAuthAccount(uid: String): AccountDeletionState {
    // Before the account goes: once it is deleted, the sign-in sweep is all that could still clear
    // the phone, and it clears a uid only while this device holds its tombstone in the Firestore
    // cache, which may be evicted or never written here. A phone that can never be cleared never
    // finishes its deletion, which is the cost of an order that always ends with the phone clean.
    orNull("The phone could not be cleared of the deleted account") { localData.clear(uid) }
        ?: return AccountDeletionState.MustFinish(needsCredential = false)
    val deleted =
        withTimeoutOrNull(AUTH_TIMEOUT_MILLIS) { auth.deleteAccount(uid) }
            // The request may still be on its way, so the deletion stays owed rather than finished.
            ?: return AccountDeletionState.MustFinish(needsCredential = false)
    deleted.exceptionOrNull()?.let {
      Log.w(TAG, "The authentication account could not be deleted", it)
      return AccountDeletionState.MustFinish(it is RecentLoginRequiredException)
    }
    // Last of all: until the account is gone, a launch must find the deletion. Its unsynced mark
    // goes with it, as nobody can sign in again to send those writes, and Firestore's cache is left
    // to clear.
    keepTombstones(uid)
    if (!localData.finishDeletion(uid)) Log.w(TAG, "The deletion is still marked on the phone")
    // Deleting the account already ended its session; another account's must never be ended.
    if (auth.currentUser()?.uid == uid) signOut()
    return AccountDeletionState.Finished
  }

  /**
   * Keeps [uid] on the phone as deleted, with every tombstone Firestore's cache holds, so they stay
   * refused offline once that cache is cleared. [uid] is kept even when the cache cannot be read:
   * its deletion is confirmed by now, whether or not its tombstone is cached. The others are only a
   * head start: the cleanup may run many launches later, and it keeps the tombstones the cache then
   * holds right before it clears (see [AccountLocalData.cachesToClear]), so a failure here is only
   * logged.
   */
  private suspend fun keepTombstones(uid: String) {
    val cached =
        orNull("The tombstones the phone holds could not be read") {
          withTimeoutOrNull(CONFIRM_TIMEOUT_MILLIS) { users.cachedDeletionTombstones() }
        }
    if (!localData.rememberDeleted(cached.orEmpty() + uid)) {
      Log.w(TAG, "The deleted accounts could not be kept on the phone")
    }
  }

  /**
   * Forgets the deletion of [uid], given up while its authentication account still exists, so the
   * account's unsynced mark stays. A phone that refuses is only logged: the caller reports the
   * account's state on the server, and a mark left behind is found at the next launch.
   */
  private fun forget(uid: String) {
    if (!localData.endDeletion(uid)) Log.w(TAG, "The deletion is still marked on the phone")
  }

  companion object {
    private const val TAG = "AccountDeletionViewModel"

    /**
     * The accounts being deleted in this process. A recreation sends the restored session to the
     * screen that finishes a deletion as soon as the phone is marked, where Resume would start a
     * second one beside the first, which runs on uncancellable and in another ViewModel.
     */
    private val BEING_DELETED: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** How long the data deletion, the tombstone reads and each auth call are waited for. */
    private const val DELETE_TIMEOUT_MILLIS = 60_000L
    private const val CONFIRM_TIMEOUT_MILLIS = 10_000L
    private const val AUTH_TIMEOUT_MILLIS = 30_000L

    fun factory(
        repositories: RepositoryProvider,
        initial: AccountDeletionState = AccountDeletionState.MustFinish(true),
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        AccountDeletionViewModel(
            repositories.authRepository,
            repositories.userRepository,
            repositories.accountDeletion,
            repositories.accountLocalData,
            Dispatchers.IO,
            initial,
        )
      }
    }
  }
}
