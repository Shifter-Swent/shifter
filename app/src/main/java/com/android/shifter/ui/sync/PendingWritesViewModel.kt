// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.sync.PendingWrites
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withTimeoutOrNull

/** What the pill of the event's tabs says about the changes made on this phone (#1109). */
enum class PendingWritesStatus {
  /** Nothing to say: no change waits, or the wait is too short to tell. */
  NONE,
  /** Changes made on this phone wait to be sent, as offline. */
  WAITING,
  /** The changes that waited were just sent: said for a moment, then [NONE]. */
  SENT,
}

/**
 * Tells whether the changes made on this phone wait to be sent, from [pendingWrites], whatever
 * screen made them.
 *
 * Firestore has no listener for its queue, so this asks it again and again, only while [status] is
 * collected, which the root does while an event's tabs are seen. A change sent within [GRACE] says
 * nothing, so a save online never shows the pill. [GRACE] is as long as a short Snackbar, so the
 * pill comes once the "saved on this phone" message of an offline save is gone. Once the changes
 * that waited are sent, it says so for [SENT_SHOWN].
 */
class PendingWritesViewModel(private val pendingWrites: PendingWrites) : ViewModel() {

  /** What the pill says now. */
  val status: StateFlow<PendingWritesStatus> = flow {
    while (true) {
      val sentInTime = withTimeoutOrNull(GRACE) { pendingWrites.awaitSent() }
      if (sentInTime == null) {
        emit(PendingWritesStatus.WAITING)
        // A wait given up, as when the user changes, says nothing it does not know. This waits for
        // the writes queued when it is asked only: one made meanwhile may still wait once it says
        // "sent", if the connection drops again before it goes out. The next ask, POLL later,
        // shows the pill again after GRACE.
        if (pendingWrites.awaitSent()) {
          emit(PendingWritesStatus.SENT)
          delay(SENT_SHOWN)
        }
      }
      // Also when collected again after a pause, so a state from before it does not stay.
      emit(PendingWritesStatus.NONE)
      delay(POLL)
    }
  }
      .distinctUntilChanged()
      .stateIn(
          viewModelScope,
          SharingStarted.WhileSubscribed(STOP_TIMEOUT.inWholeMilliseconds),
          PendingWritesStatus.NONE,
      )

  companion object {
    /** How long a change may take to be sent before the pill says it waits: a short Snackbar. */
    val GRACE = 4.seconds

    /** How long the pill waits before asking again whether changes wait. */
    val POLL = 2.seconds

    /** How long the pill says the changes were sent. */
    val SENT_SHOWN = 2.seconds

    /** How long the asking goes on once nothing collects [status], as across a rotation. */
    private val STOP_TIMEOUT = 5.seconds

    /** A factory taking what this ViewModel reads out of [repositories]. */
    fun factory(repositories: RepositoryProvider): ViewModelProvider.Factory = viewModelFactory {
      initializer { PendingWritesViewModel(repositories.pendingWrites) }
    }
  }
}
