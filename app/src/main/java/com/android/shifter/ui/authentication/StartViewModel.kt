// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.authentication

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.authentication.AuthRepository
import com.swent.shifter.model.user.AccountLocalData
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.hasAcceptedCurrentTerms
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the app opens once [StartViewModel] has read the profile. */
sealed interface StartState {
  /** The profile is being read. */
  data object Reading : StartState

  /** The profile exists: the app enters [mode]. */
  data class Enter(val mode: UserMode) : StartState

  /** The profile has not accepted the current terms: they are asked before entering [mode]. */
  data class AcceptTerms(val mode: UserMode) : StartState

  /**
   * There is no profile, as the user left the terms or the mode choice without answering: both are
   * asked again.
   */
  data object NoProfile : StartState

  /** The account's deletion started: it can only be finished, never used again. */
  data object Deleting : StartState
}

/** How long what the phone already holds is waited for, before the server is asked instead. */
private const val CACHE_TIMEOUT_MILLIS = 1_000L

/**
 * The deletions this phone owes, read on [fileDispatcher] since they are a file. One it cannot read
 * answers none, so the caller goes on to the server and no screen is brought down by it.
 */
internal suspend fun owedDeletions(
    localData: AccountLocalData,
    fileDispatcher: CoroutineDispatcher,
): Set<String> = phoneMarks(fileDispatcher) { localData.pendingDeletions() }

/**
 * The accounts this phone knows were deleted, kept from Firestore's cache before it is cleared,
 * read as [owedDeletions] is: one it cannot read answers none.
 */
internal suspend fun knownDeletedAccounts(
    localData: AccountLocalData,
    fileDispatcher: CoroutineDispatcher,
): Set<String> = phoneMarks(fileDispatcher) { localData.knownDeleted() }

/** [read] on [fileDispatcher], or none when the phone cannot read its file. */
private suspend fun phoneMarks(
    fileDispatcher: CoroutineDispatcher,
    read: () -> Set<String>,
): Set<String> =
    try {
      withContext(fileDispatcher) { read() }
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      Log.w("DeletionGate", "Could not read the deletions this phone keeps", e)
      emptySet()
    }

/**
 * Whether [uid]'s deletion started: this phone marked one or knows the account was deleted, or the
 * public profile is a tombstone. Read before the profile everywhere, so no failure or timeout there
 * can let the account in, and only what is known counts, so an unreadable profile still leaves an
 * ordinary account its launch. The phone's own mark is a file, so it is read on [fileDispatcher].
 */
internal suspend fun deletionStarted(
    uid: String,
    users: UserRepository,
    localData: AccountLocalData,
    fileDispatcher: CoroutineDispatcher,
): Boolean =
    try {
      uid in owedDeletions(localData, fileDispatcher) ||
          uid in knownDeletedAccounts(localData, fileDispatcher) ||
          withTimeoutOrNull(StartViewModel.READ_TIMEOUT_MILLIS) {
            withTimeoutOrNull(CACHE_TIMEOUT_MILLIS) { users.hasCachedDeletionTombstone(uid) } ==
                true || users.getPublicProfile(uid)?.deleted == true
          } == true
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w("DeletionGate", "Could not read whether the account is being deleted", e)
      false
    }

/**
 * Reads, at launch with a session, the mode the user enters: the one saved on their profile, read
 * from the Firestore cache when offline. A profile that has not accepted the current terms is asked
 * for them first.
 *
 * A profile without a mode enters Volunteer, and nothing is written. So does a profile that cannot
 * be read in [READ_TIMEOUT_MILLIS], or fails to be read, so the app never stays stuck on the
 * loading screen: the terms are then not checked, until the next launch that reads the profile.
 * Only a profile known not to exist asks for the mode.
 */
class StartViewModel(
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
    private val localData: AccountLocalData,
    /** Where the phone's own marks are read; a test passes one it can drain. */
    private val fileDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

  private val _state = MutableStateFlow<StartState>(StartState.Reading)

  /** What to open, [StartState.Reading] while the profile is read. */
  val state: StateFlow<StartState> = _state.asStateFlow()

  init {
    // Without a session, the navigation returns to sign-in: there is no mode to read.
    authRepository.currentUser()?.uid?.let { uid ->
      viewModelScope.launch { _state.value = read(uid) }
    }
  }

  private suspend fun read(uid: String): StartState = coroutineScope {
    // Together, so the gate costs no second wait, and each answers on its own: a profile that
    // fails or runs out of time can never override a deletion this phone or the server knows of.
    val deleting = async { deletionStarted(uid, userRepository, localData, fileDispatcher) }
    val profile = async { profileOf(uid) }
    if (deleting.await()) {
      // The mode is of no use to an account that can only be deleted, and waiting for it
      // would hold this answer back for as long as the read takes.
      profile.cancel()
      return@coroutineScope StartState.Deleting
    }
    val read = profile.await()
    when {
      read == null -> StartState.Enter(UserMode.VOLUNTEER)
      read.profile == null -> StartState.NoProfile
      !read.profile.hasAcceptedCurrentTerms() ->
          StartState.AcceptTerms(read.profile.mode ?: UserMode.VOLUNTEER)
      else -> StartState.Enter(read.profile.mode ?: UserMode.VOLUNTEER)
    }
  }

  /** The profile read in time, `null` when it failed or took too long. */
  private suspend fun profileOf(uid: String): Read? =
      try {
        withTimeoutOrNull(READ_TIMEOUT_MILLIS) { Read(userRepository.getUser(uid)) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Could not read the mode, entering Volunteer", e)
        null
      }

  /** A profile read in time, null when it does not exist: a timeout gives no [Read] at all. */
  private class Read(val profile: User?)

  companion object {
    private const val TAG = "StartViewModel"

    /** How long the profile and the deletion gate are each waited for, at launch and sign-in. */
    const val READ_TIMEOUT_MILLIS = 5_000L

    fun factory(
        authRepository: AuthRepository,
        userRepository: UserRepository,
        localData: AccountLocalData,
        fileDispatcher: CoroutineDispatcher,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer { StartViewModel(authRepository, userRepository, localData, fileDispatcher) }
    }
  }
}
