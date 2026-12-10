// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.swent.shifter.R
import com.swent.shifter.ui.theme.ShifterTheme
import com.swent.shifter.ui.theme.shifterColors

/** The colours a person's dot is filled, ringed and written in. */
internal data class PersonDotColors(val fill: Color, val ring: Color, val initials: Color)

/**
 * The colours of a person's dot: their role's while their position is fresh, the volunteer green
 * for a volunteer, the warning amber for a manager and a light dot for an organizer. Once
 * [isStale], since they may have moved since, it is muted, with a grey ring, but keeps a dark tint
 * of the role, so a stale manager or organizer still reads as one.
 */
@Composable
@ReadOnlyComposable
internal fun personDotColors(role: PersonRole, isStale: Boolean): PersonDotColors {
  val colors = MaterialTheme.colorScheme
  val shifterColors = MaterialTheme.shifterColors
  if (isStale) {
    val fill =
        when (role) {
          PersonRole.VOLUNTEER -> shifterColors.successContainer
          PersonRole.MANAGER -> shifterColors.warningContainer
          PersonRole.ORGANIZER -> colors.surfaceVariant
        }
    return PersonDotColors(fill, shifterColors.mutedText, colors.onSurface)
  }
  return when (role) {
    PersonRole.VOLUNTEER ->
        PersonDotColors(shifterColors.success, colors.onSurface, colors.inverseOnSurface)
    PersonRole.MANAGER ->
        PersonDotColors(shifterColors.warning, colors.onSurface, colors.inverseOnSurface)
    PersonRole.ORGANIZER ->
        PersonDotColors(colors.onSurface, colors.inverseOnSurface, colors.inverseOnSurface)
  }
}

/**
 * The initials of [name]: the first letter of its first word and of its last, or of its only one,
 * in capitals; empty for a blank name.
 */
internal fun initials(name: String): String {
  val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
  val shown = if (words.size > 1) listOf(words.first(), words.last()) else words
  return shown.joinToString("") { it.substring(0, it.offsetByCodePoints(0, 1)) }.uppercase()
}

/**
 * The name the map shows for [person], on their dot, their label and their card: their own, or a
 * generic one when it is unknown.
 */
@Composable
internal fun shownName(person: MapPerson): String =
    person.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.map_volunteer_unknown)

/** The size of a person's dot, without the ring of a selected one. */
private val DOT_SIZE = 30.dp

/** The ring around a selected dot, 4 dp off it: the tip of its label's pointer touches it. */
private val SELECTED_SIZE = 38.dp

/**
 * A person as drawn on the map: a round dot with their initials, in their role's colour, small
 * enough to stay readable next to a mission's pin. The map anchors it by its centre, on their
 * position. A stale position is greyed out. [selected], the dot the user tapped, it is circled.
 *
 * Drawn in the dark theme's colours whatever the app's theme, as the Figma's markers are: the same
 * dot on the light map as on the dark one.
 */
@Composable
internal fun PersonDot(person: MapPerson, selected: Boolean = false) {
  ShifterTheme(darkTheme = true) { PersonDotContent(person, selected) }
}

@Composable
private fun PersonDotContent(person: MapPerson, selected: Boolean) {
  val colors = personDotColors(person.role, person.isStale)
  val ring =
      if (selected) {
        Modifier.size(SELECTED_SIZE).border(2.dp, MaterialTheme.shifterColors.success, CircleShape)
      } else Modifier
  Box(
      modifier = Modifier.testTag(MapScreenTestTags.person(person.userId)).then(ring),
      contentAlignment = Alignment.Center,
  ) {
    Dot(
        color = colors.fill,
        ring = colors.ring,
        ringWidth = 2.5.dp,
        size = DOT_SIZE,
        modifier =
            if (person.isStale) Modifier.testTag(MapScreenTestTags.STALE_PERSON) else Modifier,
    ) {
      Text(
          text = initials(shownName(person)),
          color = colors.initials,
          fontSize = 11.sp,
          lineHeight = 13.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
      )
    }
  }
}

/**
 * A person's name and the age of their position, in a bubble under their dot: shown for the dot the
 * user tapped, and for every dot once the map is zoomed in close enough.
 *
 * The map anchors it by its top centre on the person's position, like their dot by its centre: an
 * empty space as tall as half a selected dot sets the pointer's tip on its ring, 4 dp below the
 * dot. Drawn in the dark theme's colours, as the dot is.
 */
@Composable
internal fun PersonLabel(person: MapPerson) {
  ShifterTheme(darkTheme = true) { PersonLabelContent(person) }
}

@Composable
private fun PersonLabelContent(person: MapPerson) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(13.dp)
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Spacer(Modifier.height(SELECTED_SIZE / 2))
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier =
            // Room for the shadow, which the bitmap of the marker would otherwise cut.
            Modifier.padding(start = 4.dp, end = 4.dp, bottom = 6.dp),
    ) {
      LabelPointer(fill = colors.surfaceContainer, edge = colors.outline)
      Row(
          modifier =
              Modifier.dropShadow(shape, LABEL_SHADOW)
                  .background(colors.surfaceContainer, shape)
                  .border(1.dp, colors.outline, shape)
                  .padding(horizontal = 10.dp, vertical = 6.dp)
                  .testTag(MapScreenTestTags.PERSON_NAME),
          horizontalArrangement = Arrangement.spacedBy(4.dp),
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
            text = shownName(person),
            color = colors.onSurface,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Text(
            text =
                if (person.minutesAgo == 0L) stringResource(R.string.map_person_label_now)
                else {
                  stringResource(
                      R.string.map_person_label_ago,
                      volunteerAge(LocalResources.current, person.minutesAgo),
                  )
                },
            color = colors.onSurfaceVariant,
            fontSize = 13.sp,
            maxLines = 1,
        )
      }
    }
  }
}

/** The shadow under a label, which lifts it off the map. */
private val LABEL_SHADOW = Shadow(radius = 3.dp, offset = DpOffset(0.dp, 2.dp), alpha = 0.25f)

/** The pointer above a label, its tip towards the dot; it tucks under the bubble's border. */
@Composable
private fun LabelPointer(fill: Color, edge: Color) {
  // Drawn over the bubble, so its fill covers the border under the pointer's base.
  Canvas(Modifier.size(width = 14.dp, height = 7.dp).zIndex(1f)) {
    val tuck = size.height + 1.dp.toPx()
    val sides =
        Path().apply {
          moveTo(0f, tuck)
          lineTo(size.width / 2, 0f)
          lineTo(size.width, tuck)
        }
    drawPath(
        Path().apply {
          addPath(sides)
          close()
        },
        fill,
    )
    drawPath(sides, edge, style = Stroke(width = 1.dp.toPx()))
  }
}

/** What TalkBack reads for a person's dot, which is drawn into a bitmap: their name and age. */
@Composable
internal fun personDescription(person: MapPerson): String =
    stringResource(
        R.string.map_person_description,
        shownName(person),
        volunteerAge(LocalResources.current, person.minutesAgo),
    )
