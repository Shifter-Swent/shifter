// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import android.content.res.Resources
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.flow.filterNotNull

/**
 * A message a screen leaves for the one under it in the back stack, to be said there in a Snackbar
 * once the screen that left it is gone, e.g. a request just sent or a mission kept on this phone.
 *
 * It goes through the saved state of the receiving screen's back stack entry, which survives the
 * sender leaving and the process dying: [SavedStateHandle.putMessage] leaves it, and
 * [BackStackSnackbar] says it once.
 *
 * @param key where the message is kept in the saved state: unique among the messages one screen
 *   receives.
 * @param text what the Snackbar says, from the value left with the message.
 * @param T what the sender leaves with the message, such as an event's title. A type the saved
 *   state can hold.
 */
class BackStackMessage<T : Any>(
    internal val key: String,
    internal val text: (resources: Resources, value: T) -> String,
)

/** Leaves [message], with [value], for the screen owning this handle to say. */
fun <T : Any> SavedStateHandle.putMessage(message: BackStackMessage<T>, value: T) {
  this[message.key] = value
}

/**
 * Says in [snackbarHostState] each [message] left in [handle] by [putMessage]. It is cleared before
 * it shows, so coming back to the screen or rotating it does not say it again.
 */
@Composable
fun <T : Any> BackStackSnackbar(
    handle: SavedStateHandle,
    message: BackStackMessage<T>,
    snackbarHostState: SnackbarHostState,
) {
  val resources = LocalResources.current
  LaunchedEffect(handle, message, snackbarHostState) {
    handle.getStateFlow<T?>(message.key, null).filterNotNull().collect { value ->
      handle[message.key] = null
      snackbarHostState.showSnackbar(message.text(resources, value))
    }
  }
}
