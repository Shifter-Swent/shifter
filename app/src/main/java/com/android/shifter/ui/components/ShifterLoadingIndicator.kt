// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swent.shifter.R

/**
 * The indicator of every short wait whose progress is unknown, such as a screen, a card or a button
 * loading, so they all look the same (#352). Material 3 recommends its `LoadingIndicator` for such
 * waits, but it is only in the alpha of Material 3 1.5: until it is stable, this draws an
 * indeterminate [CircularProgressIndicator], and only its inside will change.
 *
 * Its stroke follows its [size], so a small one inside a button is as light as Material's. A longer
 * operation, such as an action running on a list, keeps a `LinearProgressIndicator` instead.
 *
 * @param contentDescription what screen readers say for it, "Loading" by default; a wait that has a
 *   clearer name, such as saving, can give it. Null only when a text right next to it, or the
 *   button it is in, already says what runs, so it is not said twice.
 * @param size [ShifterLoadingIndicatorDefaults.Size] for a screen, a sheet or a card,
 *   [ShifterLoadingIndicatorDefaults.SmallSize] inside a button or for a part of a screen that
 *   shows other content around it. Pass the size here, never through [modifier]: a size given there
 *   would win over this one while the stroke still follows this one.
 * @param color the theme's primary by default; inside a button, its content color.
 */
@Composable
fun ShifterLoadingIndicator(
    modifier: Modifier = Modifier,
    contentDescription: String? = stringResource(R.string.content_description_loading),
    size: Dp = ShifterLoadingIndicatorDefaults.Size,
    color: Color = MaterialTheme.colorScheme.primary,
) {
  val described =
      contentDescription?.let { description ->
        Modifier.semantics { this.contentDescription = description }
      } ?: Modifier
  CircularProgressIndicator(
      modifier = modifier.size(size).then(described),
      color = color,
      strokeWidth = strokeWidthOf(size),
  )
}

/** The two sizes of [ShifterLoadingIndicator], so that every screen uses the same ones. */
object ShifterLoadingIndicatorDefaults {
  /** For the wait of a screen, a sheet or a card. */
  val Size: Dp = 48.dp

  /** Inside a button, or for a part of a screen that shows other content around it. */
  val SmallSize: Dp = 24.dp
}

/**
 * A twelfth of [size], never under 2 dp: at 48 dp, the 4 dp of Material's default stroke, and 2 dp
 * inside a button, as the indicators drawn there before.
 */
private fun strokeWidthOf(size: Dp): Dp = (size / 12).coerceAtLeast(2.dp)
