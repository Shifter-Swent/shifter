// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.authentication.AuthUser
import com.swent.shifter.ui.components.ShownRefusal
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn

/**
 * Tells the user, one at a time and oldest first, about the changes the backend refused after the
 * app said they were kept on the phone (#1058), whatever screen is open. It forgets them once the
 * user is signed out, in whatever way, so another account never hears of them.
 *
 * @param refusedWrites the refused writes the repositories report.
 * @param authState the signed-in user, null once signed out, as
 *   [com.swent.shifter.model.authentication.AuthRepository.authState] gives.
 */
class RefusedWritesViewModel(
    private val refusedWrites: RefusedWrites,
    authState: Flow<AuthUser?>,
) : ViewModel() {

  /** How many refusals were told, which numbers the next one. */
  private val told = MutableStateFlow(0)

  /** The refusal to tell now, the oldest not told yet, or null when there is none. */
  val current: StateFlow<ShownRefusal?> =
      combine(refusedWrites.refused, told) { writes, number -> shown(writes.firstOrNull(), number) }
          .stateIn(
              viewModelScope,
              SharingStarted.Eagerly,
              shown(refusedWrites.refused.value.firstOrNull(), told.value),
          )

  init {
    authState.filter { it == null }.onEach { refusedWrites.clear() }.launchIn(viewModelScope)
  }

  /**
   * Marks [refusal] as told, which moves on to the next one. Ignored when [refusal] is no longer
   * the current one, as when it is reported dismissed twice.
   */
  fun dismiss(refusal: ShownRefusal) {
    if (refusal != current.value) return
    refusedWrites.dismiss(refusal.write)
    told.value++
  }

  private fun shown(write: RefusedWrite?, number: Int): ShownRefusal? = write?.let {
    ShownRefusal(it, number)
  }

  companion object {
    /** A factory taking what this ViewModel reads out of [repositories]. */
    fun factory(repositories: RepositoryProvider): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        RefusedWritesViewModel(
            repositories.refusedWrites,
            repositories.authRepository.authState,
        )
      }
    }
  }
}
