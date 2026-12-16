// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Based on Bootcamp authentication material.
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>

package com.swent.shifter.ui.authentication

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.swent.shifter.R
import com.swent.shifter.model.authentication.AuthRepository
import com.swent.shifter.model.authentication.AuthUser
import com.swent.shifter.model.user.AccountLocalData
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.UserRepositoryException
import com.swent.shifter.model.user.hasAcceptedCurrentTerms
import com.swent.shifter.ui.components.ActionFailure
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AuthUIState(
    val isLoading: Boolean = false,
    val user: AuthUser? = null,
    /**
     * Why the sign-in failed, as a string resource, until the screen has said it. A new failure
     * each time, so that the same reason twice in a row is said twice.
     */
    val error: ActionFailure<Int>? = null,
    /** One-shot event: the mode to enter after a sign-in, reset once the screen has navigated. */
    val signedInAs: UserMode? = null,
    /**
     * One-shot event: the user signed in has no profile yet, so they must accept the terms and
     * choose their mode before it is created. Reset once the screen has navigated.
     */
    val noProfile: Boolean = false,
    /**
     * One-shot event: the profile has not accepted the current terms, so the user accepts them
     * before entering this mode. Reset once the screen has navigated.
     */
    val termsChangedFor: UserMode? = null,
    /**
     * One-shot event: the account's deletion started, so it can only be finished. Reset once the
     * screen has navigated.
     */
    val deleting: Boolean = false,
) {
  /** Whether the sign-in event is waiting to be handled. */
  val signedIn: Boolean
    get() = signedInAs != null || noProfile || termsChangedFor != null || deleting
}

/**
 * Signs the user in with Google, then reads their Firestore profile: an existing account enters the
 * mode saved on it, once it has accepted the current terms, and a new one is sent to accept them
 * and choose its mode, which creates the profile.
 */
class SignInViewModel(
    private val repository: AuthRepository,
    private val userRepository: UserRepository,
    private val localData: AccountLocalData,
    /** Where the phone's files are cleared; a test passes one it can drain. */
    private val fileDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
  private val _uiState = MutableStateFlow(AuthUIState())
  val uiState: StateFlow<AuthUIState> = _uiState.asStateFlow()

  init {
    viewModelScope.launch(fileDispatcher) {
      // Read here, not in the constructor: this is built in a composition. Nobody is signed
      // in, so what is still marked only needs the phone cleared.
      if (repository.currentUser() != null) return@launch
      val deleted = knownDeletedAccounts(localData, fileDispatcher)
      owedDeletions(localData, fileDispatcher).forEach { uid ->
        try {
          // Only an account this phone knows was deleted or holds a tombstone for: a mark that
          // outlived a deletion which wrote nothing belongs to an account still whole. The mark
          // stays either way.
          if (uid !in deleted && !userRepository.hasCachedDeletionTombstone(uid)) return@forEach
          localData.clear(uid)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.w(TAG, "Could not clear the phone of a deleted account", e)
        }
      }
    }
  }

  /** Forgets the sign-in error once the screen has said it, so that it is said only once. */
  fun onErrorShown() {
    _uiState.update { it.copy(error = null) }
  }

  /** Marks the sign-in event as handled, so the screen does not navigate again. */
  fun onSignedInHandled() {
    _uiState.update {
      it.copy(signedInAs = null, noProfile = false, termsChangedFor = null, deleting = false)
    }
  }

  /** Starts Google sign-in and updates the state with the result. */
  fun signIn(context: Context, credentialManager: CredentialManager) {
    if (_uiState.value.isLoading) return

    viewModelScope.launch {
      _uiState.update { it.copy(isLoading = true, error = null) }

      try {
        val option =
            GetSignInWithGoogleOption.Builder(
                    serverClientId = context.getString(R.string.default_web_client_id)
                )
                .build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val credential = credentialManager.getCredential(context, request).credential

        repository
            .signInWithGoogle(credential)
            .fold(
                onSuccess = { user -> loadProfile(user) },
                onFailure = { error -> showError(R.string.sign_in_error_failed, error) },
            )
      } catch (e: GetCredentialCancellationException) {
        _uiState.update { it.copy(isLoading = false) }
      } catch (e: NoCredentialException) {
        showError(R.string.sign_in_error_no_account, e)
      } catch (e: GetCredentialException) {
        showError(R.string.sign_in_error_failed, e)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        showError(R.string.sign_in_error_failed, e)
      }
    }
  }

  /**
   * Reads the profile of [user]. A new account has none: nothing is created, as the terms must be
   * accepted and its mode chosen first. An existing one goes through
   * [UserRepository.getOrCreateUser], which also creates its public profile when it predates them,
   * and enters its mode, Volunteer when it has none, once it has accepted the current terms.
   *
   * Without a readable profile the app cannot work, so a failure signs the user out again:
   * otherwise the next launch would skip this screen.
   */
  private suspend fun loadProfile(user: AuthUser) {
    val profile: User?
    try {
      // Before the profile, so a tombstoned account is never taken for a new one. Inside the
      // try, so a cancellation here still closes the session this screen must not leave open.
      if (deletionStarted(user.uid, userRepository, localData, fileDispatcher)) {
        _uiState.value = AuthUIState(user = user, deleting = true)
        return
      }
      profile =
          userRepository.getUser(user.uid)?.let {
            userRepository.getOrCreateUser(
                user.uid,
                user.displayName.orEmpty(),
                user.email.orEmpty(),
                // The profile exists, so it keeps the acceptance it holds.
                acceptedTermsVersion = null,
            )
          }
    } catch (e: CancellationException) {
      signOutWithoutProfile()
      _uiState.update { it.copy(isLoading = false) }
      throw e
    } catch (e: UserRepositoryException.DeletionInProgress) {
      // The account is a tombstone the gate did not see, so it is finished, not signed out of.
      _uiState.value = AuthUIState(user = user, deleting = true)
      return
    } catch (e: Exception) {
      // The same message whether the sign-out worked or not: either way the user can only sign in
      // again, and a failed sign-out is logged.
      signOutWithoutProfile()
      showError(R.string.sign_in_error_profile, e)
      return
    }
    val mode = profile?.mode ?: UserMode.VOLUNTEER
    _uiState.value =
        when {
          profile == null -> AuthUIState(user = user, noProfile = true)
          !profile.hasAcceptedCurrentTerms() -> AuthUIState(user = user, termsChangedFor = mode)
          else -> AuthUIState(user = user, signedInAs = mode)
        }
  }

  /** Closes the session left without a profile. Returns `false`, after logging, if it could not. */
  private fun signOutWithoutProfile(): Boolean =
      repository
          .signOut()
          .onFailure { Log.e(TAG, "Could not sign out after a profile failure", it) }
          .isSuccess

  /** Shows [message] and logs [cause], whose text is technical and never shown. */
  private fun showError(@StringRes message: Int, cause: Throwable) {
    Log.w(TAG, "Sign-in failed", cause)
    _uiState.update { it.copy(isLoading = false, error = ActionFailure(message)) }
  }

  companion object {
    private const val TAG = "SignInViewModel"

    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments.
     */
    fun factory(
        repository: AuthRepository,
        userRepository: UserRepository,
        localData: AccountLocalData,
        fileDispatcher: CoroutineDispatcher,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer { SignInViewModel(repository, userRepository, localData, fileDispatcher) }
    }
  }
}
