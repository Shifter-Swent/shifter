// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.legal

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.authentication.AuthRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The state of the terms screen.
 *
 * @property accepted one-shot event: the user accepted, reset once the screen has navigated.
 * @property leaving whether the user accepted; it stays true until the screen has left, so a second
 *   tap during the transition does not navigate again.
 */
data class TermsUiState(val accepted: Boolean = false, val leaving: Boolean = false)

/**
 * Asks a new user to accept the terms of use and the privacy policy before choosing their mode.
 * Nothing is saved here, as there is no profile yet: the mode choice saves the acceptance once it
 * has created the profile. Without accepting, the user can only sign out.
 */
class TermsViewModel(private val authRepository: AuthRepository) : ViewModel() {

  private val _uiState = MutableStateFlow(TermsUiState())
  val uiState: StateFlow<TermsUiState> = _uiState.asStateFlow()

  fun accept() {
    if (_uiState.value.leaving) return
    _uiState.value = TermsUiState(accepted = true, leaving = true)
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

    fun factory(authRepository: AuthRepository): ViewModelProvider.Factory = viewModelFactory {
      initializer { TermsViewModel(authRepository) }
    }
  }
}
