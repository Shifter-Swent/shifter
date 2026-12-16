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

/** Picks [dateTime] as the start of the event, in its day and time fields. */
fun ComposeTestRule.pickEventStart(dateTime: LocalDateTime) =
    pickEventDateTime(
        CreateEventScreenTestTags.START_DATE_FIELD,
        CreateEventScreenTestTags.START_TIME_FIELD,
        dateTime,
    )

/** Picks [dateTime] as the end of the event, in its day and time fields. */
fun ComposeTestRule.pickEventEnd(dateTime: LocalDateTime) =
    pickEventDateTime(
        CreateEventScreenTestTags.END_DATE_FIELD,
        CreateEventScreenTestTags.END_TIME_FIELD,
        dateTime,
    )

/**
 * Picks [dateTime] in the day field tagged [dateTag] and the time field tagged [timeTag] of the
 * event form, as an organizer does: the day field opens the date picker, where the day is typed
 * over in its text input mode rather than reached month by month, and the time field opens the time
 * picker, where the hour and the minute are tapped on the dial.
 *
 * The pickers' content descriptions are read in English, the language of the test devices. The dial
 * only labels every fifth minute, so [dateTime] has to fall on one.
 */
private fun ComposeTestRule.pickEventDateTime(
    dateTag: String,
    timeTag: String,
    dateTime: LocalDateTime,
) {
  pickEventDay(dateTag, dateTime.toLocalDate())
  pickEventTime(timeTag, dateTime.hour, dateTime.minute)
}

/** Types [day] in the date picker the day field tagged [dateTag] opens, and confirms it. */
fun ComposeTestRule.pickEventDay(dateTag: String, day: LocalDate) {
  onNodeWithTag(dateTag).performScrollTo().performClick()
  onNodeWithContentDescription("Switch to text input mode").performClick()
  onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(CreateEventScreenTestTags.DATE_PICKER)))
      .performTextReplacement(inputDigits(day))
  onNodeWithTag(CreateEventScreenTestTags.PICKER_CONFIRM).performClick()
}

/**
 * Taps [hour] and [minute] on the dial the time field tagged [timeTag] opens, and confirms them.
 * [minute] has to be a fifth one, the only ones the dial labels.
 */
fun ComposeTestRule.pickEventTime(timeTag: String, hour: Int, minute: Int) {
  require(minute % 5 == 0) { "The dial only labels every fifth minute: $minute" }
  onNodeWithTag(timeTag).performScrollTo().performClick()
  onNode(dialNumber("$hour hours")).performClick()
  // The dial only moves on to the minutes by itself when no accessibility service is on.
  onNodeWithContentDescription("Select minutes").performClick()
  onNode(dialNumber("$minute minutes")).performClick()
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
