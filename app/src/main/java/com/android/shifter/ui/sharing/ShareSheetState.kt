// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.sharing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Where the share of the Sharing tab is, so its buttons open one share sheet per tap (#1148).
 * Starting the sheet returns before it shows, so a share is only over once the organizer is back
 * from it: until then, Share and Export are both disabled.
 *
 * The screen tells it when it is paused, as the sheet opens over it, and resumed, as the sheet
 * closes; see [rememberShareSheetState].
 */
@Stable
class ShareSheetState {

  private enum class Phase {
    /** Nothing shared: the buttons are enabled. */
    IDLE,
    /** The QR code is being written, before its sheet is started. */
    PREPARING,
    /** The sheet was started and has not shown yet. */
    OPENING,
    /** The sheet is over the screen. */
    OPEN,
  }

  private var phase by mutableStateOf(Phase.IDLE)

  /** Whether a share may start: none is being prepared, opened, or shown. */
  val isIdle: Boolean
    get() = phase == Phase.IDLE

  /**
   * Whether the sheet was started and has not shown yet, which [SHEET_OPEN_TIMEOUT_MILLIS] ends.
   */
  internal val isOpening: Boolean
    get() = phase == Phase.OPENING

  /** Opens the share sheet with [open], unless a share runs already. */
  fun share(open: () -> Unit) {
    if (!start()) return
    try {
      open()
      phase = Phase.OPENING
    } finally {
      // As in [export]: a sheet that could not be started frees the buttons.
      if (phase == Phase.PREPARING) phase = Phase.IDLE
    }
  }

  /**
   * Opens the share sheet with [open] in [scope], unless a share runs already. [open] first writes
   * what it shares: when it throws an [IOException], no sheet is started, the buttons are freed at
   * once, and [onFailure] is called.
   */
  fun export(scope: CoroutineScope, open: suspend () -> Unit, onFailure: suspend () -> Unit) {
    if (!start()) return
    scope.launch {
      val failed =
          try {
            open()
            phase = Phase.OPENING
            false
          } catch (_: IOException) {
            true
          } finally {
            // Before [onFailure], which may suspend. The screen left meanwhile started no sheet
            // either.
            if (phase == Phase.PREPARING) phase = Phase.IDLE
          }
      if (failed) onFailure()
    }
  }

  /** Starts a share unless one runs: set at once, so a second tap in the same frame finds it. */
  private fun start(): Boolean {
    if (phase != Phase.IDLE) return false
    phase = Phase.PREPARING
    return true
  }

  /** The screen was paused: the sheet started has shown over it. */
  internal fun onPause() {
    if (phase == Phase.OPENING) phase = Phase.OPEN
  }

  /** The screen is back: the sheet is closed, shared from or not. */
  internal fun onResume() {
    if (phase == Phase.OPEN) phase = Phase.IDLE
  }

  /** The sheet started never showed, such as with no app to share to: the buttons are freed. */
  internal fun timedOut() {
    if (phase == Phase.OPENING) phase = Phase.IDLE
  }

  companion object {
    /**
     * How long a sheet started may take to show before the buttons are enabled again, so they never
     * stay disabled when none shows. A sheet shows within a few hundred milliseconds.
     */
    const val SHEET_OPEN_TIMEOUT_MILLIS = 2_000L
  }
}

/**
 * A [ShareSheetState] told when the screen is paused and resumed, and freed after
 * [ShareSheetState.SHEET_OPEN_TIMEOUT_MILLIS] when the sheet started never shows.
 */
@Composable
fun rememberShareSheetState(): ShareSheetState {
  val state = remember { ShareSheetState() }
  LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { state.onPause() }
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { state.onResume() }
  LaunchedEffect(state.isOpening) {
    if (state.isOpening) {
      delay(ShareSheetState.SHEET_OPEN_TIMEOUT_MILLIS)
      state.timedOut()
    }
  }
  return state
}
