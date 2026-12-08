// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.ui.theme.ShifterTheme
import com.swent.shifter.ui.theme.shifterColors

/** The colours a person's dot is filled, ringed and written in. */
private data class PersonDotColors(val fill: Color, val ring: Color, val initials: Color)

/**
 * The colours of a person's dot: their role's while their position is fresh, the volunteer green
 * for a volunteer, the warning amber for a manager and a light dot for an organizer. Once
 * [isStale], since they may have moved since, it is muted, with a grey ring, but keeps a dark tint
 * of the role, so a stale manager or organizer still reads as one.
 */
@Composable
@ReadOnlyComposable
private fun personDotColors(role: PersonRole, isStale: Boolean): PersonDotColors {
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

/** The name the map shows for [person]: their own, or a generic one when it is unknown. */
@Composable
private fun shownName(person: MapPerson): String =
    person.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.map_volunteer_unknown)

/**
 * A person as drawn on the map: a round dot with their initials, in their role's colour, small
 * enough to stay readable next to a mission's pin. The map anchors it by its centre, on their
 * position. A stale position is greyed out.
 *
 * Drawn in the dark theme's colours whatever the app's theme, as the Figma's markers are: the same
 * dot on the light map as on the dark one.
 */
@Composable
internal fun PersonDot(person: MapPerson) {
  ShifterTheme(darkTheme = true) { PersonDotContent(person) }
}

@Composable
private fun PersonDotContent(person: MapPerson) {
  val colors = personDotColors(person.role, person.isStale)
  Box(Modifier.testTag(MapScreenTestTags.person(person.userId))) {
    Dot(
        color = colors.fill,
        ring = colors.ring,
        ringWidth = 2.5.dp,
        size = 30.dp,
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

/** What TalkBack reads for a person's dot, which is drawn into a bitmap: their name and age. */
@Composable
internal fun personDescription(person: MapPerson): String =
    stringResource(
        R.string.map_person_description,
        shownName(person),
        volunteerAge(LocalResources.current, person.minutesAgo),
    )
