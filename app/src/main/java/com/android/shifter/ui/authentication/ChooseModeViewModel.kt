// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.authentication

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.authentication.AuthRepository
import com.swent.shifter.model.user.CURRENT_TERMS_VERSION
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.UserRepositoryException
import com.swent.shifter.ui.components.ActionFailure
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The state of the mode choice.
 *
 * @property confirming the mode tapped, waiting for the user to confirm it; nothing is saved
 *   meanwhile.
 * @property saving whether the profile is being created with the mode chosen; it stays true once
 *   created, until the screen has left, so the choices are not offered again.
 * @property entered one-shot event: the mode to enter once the profile exists, reset once the
 *   screen has navigated.
 * @property saveFailure the profile could not be created with this mode, until the screen has said
 *   it. After a failure that may clear, the user stays signed in, on this screen, to try again:
 *   Retry saves the same mode, already confirmed, and the choices stay offered meanwhile. After a
 *   refusal, which fails the same way again, they are signed out once it is said.
 * @property deleting one-shot event: the account's deletion started, so no profile is created and
 *   the deletion is offered to be finished instead.
 */
data class ChooseModeUiState(
    val confirming: UserMode? = null,
    val saving: Boolean = false,
    val entered: UserMode? = null,
    val saveFailure: ActionFailure<UserMode>? = null,
    val deleting: Boolean = false,
)

/**
 * Asks a signed-in user without a profile whether they are a Volunteer or an Organizer, once, asks
 * them to confirm it, then creates their profile with it. The mode is changed later in Settings.
 *
 * The user reaches it only after accepting the terms, which could not be saved without a profile:
 * the acceptance of the [CURRENT_TERMS_VERSION] is saved with the profile, in the same transaction.
 */
class ChooseModeViewModel(
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
) : ViewModel() {

  private val _uiState = MutableStateFlow(ChooseModeUiState())
  val uiState: StateFlow<ChooseModeUiState> = _uiState.asStateFlow()

  /** Asks to confirm [mode] before anything is saved. Ignored once a mode is being saved. */
  fun select(mode: UserMode) {
    val state = _uiState.value
    if (state.saving || state.entered != null) return
    _uiState.update { it.copy(confirming = mode) }
  }

  /** Goes back to the choice, nothing saved. */
  fun cancel() {
    _uiState.update { it.copy(confirming = null) }
  }

  /** Saves the mode being confirmed, see [save]. */
  fun confirm() {
    // Only a mode being confirmed is saved: select() is ignored once saving.
    val mode = _uiState.value.confirming ?: return
    // Closed even without a session, so Continue never leaves a dialog that does nothing.
    _uiState.update { it.copy(confirming = null) }
    save(mode)
  }

  /**
   * Creates the signed-in user's profile with [mode], already confirmed, then enters it: from
   * [confirm], or from the Retry of a failed save, which does not ask again. A profile created
   * meanwhile, from another device, keeps its own mode, which is the one entered. Ignored while a
   * mode is being saved, so a Retry never saves twice.
   */
  fun save(mode: UserMode) {
    val state = _uiState.value
    if (state.saving || state.entered != null) return
    val user = authRepository.currentUser() ?: return
    _uiState.update { it.copy(saving = true, saveFailure = null) }
    viewModelScope.launch {
      try {
        val profile =
            userRepository.getOrCreateUser(
                user.uid,
                user.displayName.orEmpty(),
                user.email.orEmpty(),
                CURRENT_TERMS_VERSION,
                mode,
            )
        // Still saving until the screen has left, so the choices do not show again meanwhile.
        _uiState.update { it.copy(entered = profile.mode ?: mode) }
      } catch (e: CancellationException) {
        _uiState.update { it.copy(saving = false) }
        throw e
      } catch (e: UserRepositoryException.DeletionInProgress) {
        // The account is a tombstone: it is never signed out of here, it is finished instead.
        _uiState.value = ChooseModeUiState(deleting = true)
      } catch (e: Exception) {
        // The exception's text is technical: logged, never shown. The session stays: on this
        // screen the user may try again, and a later launch without a profile comes back here.
        Log.w(TAG, "Could not create the profile", e)
        // A refusal of the rules fails the same way again: no Retry for it.
        val failure =
            ActionFailure(mode, retryable = e !is UserRepositoryException.PermissionDenied)
        _uiState.update { it.copy(saving = false, saveFailure = failure) }
      }
    }
  }

  /** Marks the mode entered as handled, so the screen does not navigate again. */
  fun onEnteredHandled() {
    _uiState.update { it.copy(entered = null) }
  }

  /**
   * Forgets the failed save once the screen has said it, so that it is said only once. After a
   * refusal, which neither Retry nor another mode would get past, signs the user out, back to the
   * sign-in, rather than leaving them on a screen with nothing that works.
   */
  fun onErrorShown() {
    val failure = _uiState.value.saveFailure
    _uiState.update { it.copy(saveFailure = null) }
    if (failure?.retryable == false) {
      authRepository.signOut().onFailure { Log.e(TAG, "Could not sign out after a refusal", it) }
    }
  }

  companion object {
    private const val TAG = "ChooseModeViewModel"

    fun factory(
        authRepository: AuthRepository,
        userRepository: UserRepository,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer { ChooseModeViewModel(authRepository, userRepository) }
    }
  }
}
