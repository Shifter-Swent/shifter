// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.res.stringResource
import com.swent.shifter.R

/**
 * Says a failed action in a Snackbar of [hostState], the screen's `Scaffold` one, so that it shows
 * wherever the screen is scrolled and keeps the content and what the user typed (AGENTS.md "Loading
 * and errors").
 *
 * Each new [failure] is shown once: [onShown] is called when its Snackbar is gone, for the
 * ViewModel to forget it, so that neither a recreation nor a return to the screen says it again.
 * With [onRetry], the Snackbar offers Retry, which runs it with the failure after [onShown], e.g.
 * with the id of the item whose action failed.
 *
 * A failure that a flag keeps passes `Unit.takeIf { failed }`, since a `false` is not null.
 *
 * @param failure what failed, or null while nothing did. A new value replaces the Snackbar shown.
 * @param message what failed, said to the user.
 */
@Composable
fun <T : Any> FailureSnackbar(
    failure: T?,
    message: String,
    hostState: SnackbarHostState,
    onShown: () -> Unit,
    onRetry: ((T) -> Unit)? = null,
) {
  val retryLabel = stringResource(R.string.retry)
  val currentMessage by rememberUpdatedState(message)
  val currentOnShown by rememberUpdatedState(onShown)
  val currentOnRetry by rememberUpdatedState(onRetry)
  LaunchedEffect(failure, hostState) {
    if (failure == null) return@LaunchedEffect
    val retry = currentOnRetry
    val retried = hostState.showFailure(currentMessage, retryLabel.takeIf { retry != null })
    currentOnShown()
    if (retried) retry?.invoke(failure)
  }
}

/**
 * Shows [message] as the only Snackbar of this host, with [retryLabel] as its action when given,
 * and returns whether the user tapped it.
 *
 * One Snackbar at a time: one already shown is dismissed first rather than queued behind. Without
 * an action, it stays [SnackbarDuration.Short] (4 seconds); with one, [SnackbarDuration.Long], so
 * that there is time to reach it, rather than the indefinite one Material gives an action.
 */
suspend fun SnackbarHostState.showFailure(message: String, retryLabel: String? = null): Boolean {
  currentSnackbarData?.dismiss()
  val result =
      showSnackbar(
          message = message,
          actionLabel = retryLabel,
          duration = if (retryLabel == null) SnackbarDuration.Short else SnackbarDuration.Long,
      )
  return result == SnackbarResult.ActionPerformed
}
