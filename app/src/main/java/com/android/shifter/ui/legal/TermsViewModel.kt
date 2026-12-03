// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.legal

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.authentication.AuthRepository
import com.swent.shifter.model.user.CURRENT_TERMS_VERSION
import com.swent.shifter.model.user.UserRepository
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The state of the terms screen.
 *
 * @property accepted one-shot event: the user accepted, reset once the screen has navigated.
 * @property leaving whether the user accepted; it stays true until the screen has left, so a second
 *   tap during the transition does not navigate again.
 * @property updated whether the user accepted an older version, so the screen says the terms have
 *   changed.
 */
data class TermsUiState(
    val accepted: Boolean = false,
    val leaving: Boolean = false,
    val updated: Boolean = false,
)

/**
 * Asks the user to accept the current terms of use and privacy policy. Without accepting, they can
 * only sign out.
 *
 * Without a profile ([hasProfile] false), nothing is saved here: the mode choice saves the
 * acceptance with the profile it creates. With one, as after a new version of the terms, the
 * acceptance is saved on it.
 */
class TermsViewModel(
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
    private val hasProfile: Boolean,
) : ViewModel() {

  private val _uiState = MutableStateFlow(TermsUiState(updated = hasProfile))
  val uiState: StateFlow<TermsUiState> = _uiState.asStateFlow()

  fun accept() {
    if (_uiState.value.leaving) return
    if (hasProfile) authRepository.currentUser()?.uid?.let(::saveAcceptance)
    _uiState.update { it.copy(accepted = true, leaving = true) }
  }

  /**
   * Saves that [uid] accepted the current terms, without waiting: offline, the write only returns
   * once the device reconnects, and entering the app must not depend on it. Firestore queues it at
   * once, so leaving the screen, which stops waiting for it, does not cancel it. Only a failure
   * before the screen leaves is logged; if the write never reaches the server, the next launch asks
   * again.
   */
  private fun saveAcceptance(uid: String) {
    viewModelScope.launch {
      try {
        userRepository.acceptTerms(uid, CURRENT_TERMS_VERSION)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Could not save the terms accepted", e)
      }
    }
  }

  /** Marks the acceptance as handled, so the screen does not navigate again. */
  fun onAcceptedHandled() {
    _uiState.update { it.copy(accepted = false) }
  }

  /**
   * Signs the user out, which takes them back to sign-in. If that fails, they stay here, where they
   * can only accept or try again.
   */
  fun signOut() {
    authRepository.signOut().onFailure { Log.e(TAG, "Could not sign out from the terms", it) }
  }

  companion object {
    private const val TAG = "TermsViewModel"

    fun factory(
        authRepository: AuthRepository,
        userRepository: UserRepository,
        hasProfile: Boolean,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer { TermsViewModel(authRepository, userRepository, hasProfile) }
    }
  }
}
