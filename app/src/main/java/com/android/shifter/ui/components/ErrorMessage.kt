// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.swent.shifter.R

/**
 * Why something could not be loaded, shown in place of what failed: a whole screen, or only the
 * part of it that failed, while the bars and the rest of the screen stay usable. It is in the error
 * color, so it is never mistaken for a list that is merely empty, and offers Retry only where
 * trying again can help, e.g. not for an event that no longer exists. Each screen gives its own
 * message and test tags.
 *
 * @param testTag the test tag of the message.
 * @param onRetry loads again, or null when retrying cannot help: there is then no button.
 * @param retryTestTag the test tag of the Retry button.
 * @param retrying whether the retry is running: the button then shows a spinner and cannot be
 *   tapped, so the retry shows its loading and is not sent twice. The spinner is read as "Loading",
 *   so a screen reader still says what the button does once its text is gone.
 * @param retryEnabled whether Retry can be tapped, e.g. not while another load of the screen runs.
 */
@Composable
fun ErrorMessage(
    message: String,
    testTag: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    retryTestTag: String? = null,
    retrying: Boolean = false,
    retryEnabled: Boolean = true,
) {
  Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
    Text(
        text = message,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.weight(1f).testTag(testTag),
    )
    if (onRetry != null) {
      TextButton(
          onClick = onRetry,
          enabled = retryEnabled && !retrying,
          // Material's 40 dp text button, raised to the 48 dp touch target of every button.
          modifier =
              Modifier.heightIn(min = MIN_TOUCH_TARGET)
                  .then(retryTestTag?.let { Modifier.testTag(it) } ?: Modifier),
      ) {
        if (retrying) ShifterLoadingIndicator(size = ShifterLoadingIndicatorDefaults.SmallSize)
        else Text(stringResource(R.string.retry))
      }
    }
  }
}

private val MIN_TOUCH_TARGET = 48.dp
