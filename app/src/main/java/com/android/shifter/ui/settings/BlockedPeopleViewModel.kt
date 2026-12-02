// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.block.BlockRepository
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.displayNames
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Someone the user blocked, as the list shows them.
 *
 * @property name their public name, or null while it loads, when they have none or when it cannot
 *   be read.
 * @property blockedAt when they were blocked.
 */
data class BlockedPerson(val userId: String, val name: String?, val blockedAt: Instant)

/**
 * What the Blocked people screen shows.
 *
 * @property people the people blocked, the most recent block first.
 * @property loadFailed whether the list could not be read; Retry reads it again.
 * @property unblockFailed someone who could not be unblocked, to tell the user once, or null.
 */
data class BlockedPeopleUiState(
    val people: List<BlockedPerson> = emptyList(),
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val unblockFailed: BlockedPerson? = null,
)

/**
 * Lists, in real time, the people the signed-in user blocked, with their names, and unblocks them.
 *
 * Each name is read once, the first time its person is listed, so the list shows with its names; a
 * name that could not be read is tried again the next time the list changes. An unblock is recorded
 * on the phone at once, so the person leaves the list right away, also offline: their messages show
 * again in the chat.
 *
 * @param currentUserId returns the signed-in user's id, or null when nobody is signed in.
 */
class BlockedPeopleViewModel(
    private val blockRepository: BlockRepository,
    private val userRepository: UserRepository,
    private val currentUserId: () -> String?,
) : ViewModel() {

  private val _uiState = MutableStateFlow(BlockedPeopleUiState())
  val uiState: StateFlow<BlockedPeopleUiState> = _uiState.asStateFlow()

  /** The names read so far, by uid; null for a profile that has no name. */
  private val names = mutableMapOf<String, String?>()

  private var loading: Job? = null

  init {
    load()
  }

  /** Starts listening to the people blocked, again after an error. */
  fun load() {
    loading?.cancel()
    _uiState.update { it.copy(isLoading = true, loadFailed = false) }
    loading = viewModelScope.launch {
      try {
        val me = currentUserId() ?: error("Nobody is signed in")
        blockRepository.blocked(me).collect { blocked ->
          names += userRepository.displayNames(blocked.map { it.userId }.filter { it !in names })
          val people = blocked.map { BlockedPerson(it.userId, names[it.userId], it.blockedAt) }
          _uiState.update { it.copy(people = people, isLoading = false) }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _uiState.update { it.copy(isLoading = false, loadFailed = true) }
      }
    }
  }

  /** Unblocks [userId]: they leave the list, and their messages show again. */
  fun unblock(userId: String) {
    val person = _uiState.value.people.firstOrNull { it.userId == userId } ?: return
    viewModelScope.launch {
      try {
        val me = currentUserId() ?: error("Nobody is signed in")
        blockRepository.unblock(me, userId)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _uiState.update { it.copy(unblockFailed = person) }
      }
    }
  }

  /** Clears the failed unblock once the user was told. */
  fun onUnblockErrorShown() {
    _uiState.update { it.copy(unblockFailed = null) }
  }

  companion object {
    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments.
     */
    fun factory(
        blockRepository: BlockRepository,
        userRepository: UserRepository,
        currentUserId: () -> String?,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer { BlockedPeopleViewModel(blockRepository, userRepository, currentUserId) }
    }
  }
}
