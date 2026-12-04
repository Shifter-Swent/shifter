// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.model.event.EventType
import com.swent.shifter.ui.theme.ShifterTheme

/** The rings around the icon: their radius and how strongly they show the accent. */
private val rings = listOf(30.dp to 0.14f, 56.dp to 0.14f, 82.dp to 0.08f)

/** The icon's center, from the top right corner of the cover. */
private val iconCenterFromEnd = 58.dp
private val iconCenterFromTop = 40.dp

/**
 * The default cover of an event without a photo: the colour of its [type], its icon in rings at the
 * top right, and its name in a pill at the bottom left. Stateless, its size set by [modifier].
 *
 * @param title the event's title under the pill, or null to leave it out, as on a card that shows
 *   it below the cover.
 * @param pillModifier for the pill, such as its test tag.
 */
@Composable
fun EventCover(
    type: EventType,
    modifier: Modifier = Modifier,
    title: String? = null,
    pillModifier: Modifier = Modifier,
) {
  val colors = type.colors
  Box(
      modifier =
          modifier.clipToBounds().background(colors.container).drawBehind {
            val center = Offset(size.width - iconCenterFromEnd.toPx(), iconCenterFromTop.toPx())
            val stroke = Stroke(width = 2.dp.toPx())
            rings.forEach { (radius, alpha) ->
              drawCircle(colors.accent.copy(alpha = alpha), radius.toPx(), center, style = stroke)
            }
          }
  ) {
    Icon(
        imageVector = type.icon,
        contentDescription = null,
        tint = colors.accent,
        modifier =
            Modifier.align(Alignment.TopEnd)
                .padding(top = iconCenterFromTop - 15.dp, end = iconCenterFromEnd - 15.dp)
                .size(30.dp),
    )
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.align(Alignment.BottomStart).padding(12.dp, 10.dp),
    ) {
      Pill(
          text = stringResource(type.label),
          colors = PillColors(content = colors.onAccent, container = colors.accent),
          modifier = pillModifier,
      )
      if (title != null) {
        Text(
            text = title,
            color = coverTitleColor(colors.container),
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

/** Light text on a dark container and dark text on a light one, so the title always reads. */
private fun coverTitleColor(container: Color): Color =
    if (container.luminance() < 0.5f) Color(0xFFF7F9FF) else Color(0xFF151D27)

@Preview
@Composable
private fun EventCoverPreview() {
  ShifterTheme {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      EventCover(EventType.MARKET, Modifier.fillMaxWidth().height(120.dp))
      EventCover(EventType.MUSIC, Modifier.fillMaxWidth().height(160.dp), "Summer Jazz Night")
    }
  }
}
