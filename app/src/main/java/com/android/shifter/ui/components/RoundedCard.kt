// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** The shape of a [RoundedCard], to clip what a tappable card draws on a tap to its corners. */
internal val RoundedCardShape = RoundedCornerShape(18.dp)

/**
 * A rounded, outlined block of a screen, as on the organizer's Overview and the proposed schedule.
 *
 * @param borderColor the outline's colour, e.g. amber for a mission still short of people.
 */
@Composable
fun RoundedCard(
    modifier: Modifier = Modifier,
    borderColor: Color = MaterialTheme.colorScheme.outline,
    content: @Composable () -> Unit,
) {
  Box(
      modifier =
          modifier
              .fillMaxWidth()
              .clip(RoundedCardShape)
              .background(MaterialTheme.colorScheme.surfaceVariant)
              .border(1.dp, borderColor, RoundedCardShape)
              .padding(16.dp)
  ) {
    content()
  }
}
