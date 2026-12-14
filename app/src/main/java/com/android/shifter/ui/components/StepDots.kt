// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** How much of the primary color a dot already done keeps, faint beside the current one. */
private const val DONE_ALPHA = 0.45f

/**
 * Where the user is in a flow of [count] steps, counted from 0: the [current] one is a longer dot,
 * the ones done are filled, the ones to come are faint. The dots draw nothing for TalkBack: the row
 * reads as [description] (e.g. "Page 2 of 5"), given by the caller in its own words, and says it
 * again when it changes, as the dots alone would not. A [current] outside 0 to [count] - 1 shows no
 * current dot. The dots grow and take their color with a short animation as the step changes.
 */
@Composable
fun StepDots(count: Int, current: Int, description: String, modifier: Modifier = Modifier) {
  Row(
      modifier =
          modifier.semantics {
            contentDescription = description
            liveRegion = LiveRegionMode.Polite
          },
      horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    repeat(count) { index -> Dot(isCurrent = index == current, isDone = index < current) }
  }
}

/** One dot, growing and taking its color as the step it stands for becomes current or done. */
@Composable
private fun Dot(isCurrent: Boolean, isDone: Boolean) {
  val colors = MaterialTheme.colorScheme
  val width by animateDpAsState(if (isCurrent) 24.dp else 8.dp, label = "stepDotWidth")
  val color by
      animateColorAsState(
          when {
            isCurrent -> colors.primary
            isDone -> colors.primary.copy(alpha = DONE_ALPHA)
            else -> colors.outlineVariant
          },
          label = "stepDotColor",
      )
  Box(Modifier.height(8.dp).width(width).background(color, CircleShape))
}
