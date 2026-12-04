// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Picks [dateTime] on the date card tagged [cardTag] of the event form, as an organizer does: the
 * card opens the date picker, where the day is typed over in its text input mode rather than
 * reached month by month, then the time picker, where the hour and the minute are tapped on the
 * dial.
 *
 * The pickers' content descriptions are read in English, the language of the test devices. The dial
 * only labels every fifth minute, so [dateTime] has to fall on one.
 */
fun ComposeTestRule.pickEventDateTime(cardTag: String, dateTime: LocalDateTime) {
  require(dateTime.minute % 5 == 0) { "The dial only labels every fifth minute: $dateTime" }
  onNodeWithTag(cardTag).performScrollTo().performClick()
  onNodeWithContentDescription("Switch to text input mode").performClick()
  onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(CreateEventScreenTestTags.DATE_PICKER)))
      .performTextReplacement(inputDigits(dateTime.toLocalDate()))
  onNodeWithTag(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()
  onNode(dialNumber("${dateTime.hour} hours")).performClick()
  // The dial only moves on to the minutes by itself when no accessibility service is on.
  onNodeWithContentDescription("Select minutes").performClick()
  onNode(dialNumber("${dateTime.minute} minutes")).performClick()
  onNodeWithTag(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()
}

/**
 * The number of the time picker's dial described as [description]. The hour and minute selectors
 * above the dial show the current value under the same description, so they are told apart by their
 * radio button role.
 */
private fun dialNumber(description: String): SemanticsMatcher =
    hasContentDescription(description) and
        !SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

/**
 * The digits of [date] in the order the date picker's text input reads them: Material3 takes it
 * from the short date pattern of the default locale (month, day, year in English), with no
 * separator to type.
 */
private fun inputDigits(date: LocalDate): String =
    DateTimeFormatterBuilder.getLocalizedDateTimePattern(
            FormatStyle.SHORT,
            null,
            IsoChronology.INSTANCE,
            Locale.getDefault(),
        )
        .filter { it in "yMd" }
        .toList()
        .distinct()
        .joinToString("") {
          when (it) {
            'y' -> "%04d".format(date.year)
            'M' -> "%02d".format(date.monthValue)
            else -> "%02d".format(date.dayOfMonth)
          }
        }
