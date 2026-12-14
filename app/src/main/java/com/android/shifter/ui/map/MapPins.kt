// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.ui.theme.shifterColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

object MapPinTestTags {
  /** A mission's pin, by the [MissionPhase] it is coloured by. */
  fun missionPin(phase: MissionPhase) = "MapMissionPin_${phase.name}"

  /** The title a selected pin adds. */
  const val PIN_TITLE = "MapMissionPinTitle"

  /** The small person on the pins of the user's own missions. */
  const val PIN_ASSIGNED = "MapMissionPinAssigned"

  /** The "+N" badge of a pin that stands for several missions. */
  const val PIN_BADGE = "MapMissionPinBadge"
}

/** The colours a mission pin is filled and written in. */
private data class PinColors(val fill: Color, val content: Color)

/**
 * The colours of a pin in this phase: green while it runs, the primary blue for the user's next
 * one, a neutral grey for the later ones, and faded once over.
 */
private val MissionPhase.pinColors: PinColors
  @Composable
  @ReadOnlyComposable
  get() {
    val colors = MaterialTheme.colorScheme
    return when (this) {
      MissionPhase.LIVE -> PinColors(MaterialTheme.shifterColors.success, colors.surface)
      MissionPhase.NEXT -> PinColors(colors.primary, colors.onPrimary)
      MissionPhase.UPCOMING -> PinColors(colors.outline, colors.onSurface)
      MissionPhase.PAST -> PinColors(colors.surfaceVariant, MaterialTheme.shifterColors.mutedText)
    }
  }

/**
 * A mission on the map: a squircle filled by its [MissionPhase] above a pointer whose tip is its
 * place, so the map anchors it by its bottom centre. Unselected, it says only when the mission
 * starts ("14:00", "Live", a tick once over), so many fit without covering one another; [selected],
 * it grows and adds the title above the hours. The user's own missions carry a small person. A pin
 * that stands for [hidden] other missions at the same place carries a "+N" badge on its corner.
 */
@Composable
internal fun MissionPinMarker(pin: MissionPin, selected: Boolean, hidden: Int = 0) {
  val colors = pin.phase.pinColors
  Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier = Modifier.testTag(MapPinTestTags.missionPin(pin.phase)),
  ) {
    // The room the badge hangs in, on both sides so the pointer stays under the pin's middle. Only
    // a pin with a badge has it, so the others keep a tap area no wider than their bubble.
    val overhang = if (hidden > 0) BADGE_OVERHANG else 0.dp
    Box(modifier = Modifier.padding(top = overhang, start = overhang, end = overhang)) {
      Row(
          modifier =
              Modifier.background(colors.fill, SquircleShape(if (selected) 16.dp else 13.dp))
                  .padding(
                      horizontal = if (selected) 14.dp else 10.dp,
                      vertical = if (selected) 9.dp else 6.dp,
                  ),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        PhaseIcon(pin, colors.content, if (selected) 16.dp else 14.dp)
        Column {
          if (selected) {
            Text(
                text = pin.marker.title,
                color = colors.content,
                fontSize = 15.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 190.dp).testTag(MapPinTestTags.PIN_TITLE),
            )
          }
          Text(
              text =
                  when {
                    selected -> stringResource(R.string.map_pin_hours, pin.startTime, pin.endTime)
                    pin.phase == MissionPhase.LIVE -> stringResource(R.string.map_pin_live)
                    else -> pin.startTime
                  },
              color = colors.content.copy(alpha = if (selected) 0.85f else 1f),
              fontSize = 13.sp,
              lineHeight = 16.sp,
              fontWeight = if (selected) FontWeight.Medium else FontWeight.Bold,
              maxLines = 1,
          )
        }
      }
      if (hidden > 0)
          StackBadge(
              hidden,
              Modifier.align(Alignment.TopEnd).offset(x = BADGE_OVERHANG, y = -BADGE_OVERHANG),
          )
    }
    Pointer(colors.fill)
  }
}

/** How far the badge hangs past the corner of the pin. */
private val BADGE_OVERHANG = 10.dp

/** The "+N" of a pin that hides [hidden] more missions, in the colours that stand out from any. */
@Composable
private fun StackBadge(hidden: Int, modifier: Modifier) {
  Text(
      text = stringResource(R.string.map_pin_badge, hidden),
      color = MaterialTheme.colorScheme.inverseOnSurface,
      fontSize = 11.sp,
      lineHeight = 13.sp,
      fontWeight = FontWeight.Bold,
      maxLines = 1,
      modifier =
          modifier
              .background(MaterialTheme.colorScheme.inverseSurface, CircleShape)
              .padding(horizontal = 6.dp, vertical = 2.dp)
              .testTag(MapPinTestTags.PIN_BADGE),
  )
}

/**
 * What leads a pin's text: a dot while the mission runs, a tick once it is over, and a small person
 * on the user's own missions, after the dot on a live one, so they can tell theirs among those
 * running at once.
 */
@Composable
private fun PhaseIcon(pin: MissionPin, color: Color, size: Dp) {
  when (pin.phase) {
    MissionPhase.LIVE ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Box(Modifier.size(8.dp).background(color, CircleShape))
          if (pin.isAssigned) AssignedIcon(color, size)
        }
    MissionPhase.PAST ->
        Icon(Icons.Filled.Check, null, tint = color, modifier = Modifier.size(size))
    else -> if (pin.isAssigned) AssignedIcon(color, size)
  }
}

/** The small person on the pins of the user's own missions. */
@Composable
private fun AssignedIcon(color: Color, size: Dp) {
  Icon(
      Icons.Filled.Person,
      null,
      tint = color,
      modifier = Modifier.size(size).testTag(MapPinTestTags.PIN_ASSIGNED),
  )
}

/**
 * What TalkBack reads for a pin, which is drawn into a bitmap: its title, its phase and hours,
 * whether it is the user's own mission, and how many other missions it hides.
 */
@Composable
internal fun missionPinDescription(pin: MissionPin, hidden: Int = 0): String {
  val title = pin.marker.title
  val description =
      when (pin.phase) {
        MissionPhase.LIVE -> stringResource(R.string.map_pin_description_live, title, pin.endTime)
        MissionPhase.PAST -> stringResource(R.string.map_pin_description_past, title)
        else ->
            stringResource(R.string.map_pin_description_upcoming, title, pin.startTime, pin.endTime)
      }
  val yours =
      if (pin.isAssigned) stringResource(R.string.map_pin_description_yours, description)
      else description
  return if (hidden > 0) stringResource(R.string.map_pin_description_stack, yours, hidden)
  else yours
}

/** The pointer under a pin's bubble, its tip on the place; it tucks under the bubble's edge. */
@Composable
internal fun Pointer(color: Color) {
  Canvas(Modifier.size(width = 14.dp, height = 8.dp)) {
    // Starts a little above the canvas, under the bubble, so no seam shows between them; the tip
    // stays at the bottom, where the map anchors the pin.
    val tuck = -1.dp.toPx()
    val round = 1.5.dp.toPx()
    val path =
        Path().apply {
          moveTo(0f, tuck)
          lineTo(size.width, tuck)
          // A slightly rounded tip, so the pointer matches the squircle above it.
          lineTo(size.width / 2 + round, size.height - round)
          quadraticTo(size.width / 2, size.height, size.width / 2 - round, size.height - round)
          close()
        }
    drawPath(path, color)
  }
}

/**
 * A rectangle with squircle corners: each corner a quarter of a superellipse of [radius], which
 * meets the straight sides more smoothly than a circle's arc.
 */
internal class SquircleShape(private val radius: Dp) : Shape {
  override fun createOutline(
      size: Size,
      layoutDirection: LayoutDirection,
      density: Density,
  ): Outline {
    val r = minOf(with(density) { radius.toPx() }, size.width / 2, size.height / 2)
    val path = Path()
    // The corners' centres, clockwise from the top right, each with the angle its quarter starts
    // at.
    val corners =
        listOf(
            Triple(size.width - r, r, -PI / 2),
            Triple(size.width - r, size.height - r, 0.0),
            Triple(r, size.height - r, PI / 2),
            Triple(r, r, PI),
        )
    corners.forEachIndexed { index, (cx, cy, from) ->
      for (step in 0..CORNER_STEPS) {
        val t = from + (PI / 2) * step / CORNER_STEPS
        val x = cx + r * superellipse(cos(t))
        val y = cy + r * superellipse(sin(t))
        if (index == 0 && step == 0) path.moveTo(x.toFloat(), y.toFloat())
        else path.lineTo(x.toFloat(), y.toFloat())
      }
    }
    path.close()
    return Outline.Generic(path)
  }

  /** A superellipse's coordinate for a circle's [value] at the same angle. */
  private fun superellipse(value: Double) = sign(value) * abs(value).pow(2.0 / SQUIRCLE_EXPONENT)
}

/** How square the squircle's corners are: 2 is a circle, higher is squarer. */
private const val SQUIRCLE_EXPONENT = 4.0

/** How many segments draw each corner of the squircle. */
private const val CORNER_STEPS = 12
