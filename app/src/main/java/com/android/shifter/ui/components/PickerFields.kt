// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.swent.shifter.R
import com.swent.shifter.model.time.formatTime
import com.swent.shifter.model.time.formatWeekday
import com.swent.shifter.ui.theme.shifterColors
import java.time.LocalDate
import java.time.LocalTime

/**
 * A read-only field that opens a picker when tapped. It shows [text], or "Choose" while nothing is
 * picked, so a form never asks for a value in a format to type (#1080).
 */
@Composable
fun PickerField(
    text: String?,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
  val colorScheme = MaterialTheme.colorScheme
  val shape = MaterialTheme.shapes.medium
  Box(
      modifier =
          modifier
              .fillMaxWidth()
              .heightIn(min = 48.dp)
              .clip(shape)
              .background(colorScheme.surfaceVariant)
              .border(1.dp, colorScheme.outline, shape)
              .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
              .padding(12.dp)
              .testTag(testTag),
      contentAlignment = Alignment.CenterStart,
  ) {
    Text(
        text = text ?: stringResource(R.string.pick_placeholder),
        style = MaterialTheme.typography.bodyMedium,
        color = if (text != null) colorScheme.onSurface else MaterialTheme.shifterColors.mutedText,
    )
  }
}

/** The tags of the dialogs a [DateField] or a [TimeField] opens, for the tests to drive them. */
data class PickerTestTags(val confirm: String, val picker: String? = null)

/**
 * A labelled day, picked in a Material3 date picker: the day field of the mission and of the event
 * forms (#1080).
 *
 * Only the days from [firstDay] to [lastDay] can be picked, either end left open when null. The
 * picker opens on [day], or else on [firstDay], or else on today. Its OK is disabled while no day
 * is selected, which happens when the year typed is outside the picker's range, so it never writes
 * a day the organizer did not choose; cancelling leaves [day] as it was.
 *
 * @param formatDay how the chosen day is written in the field, "Wed 21 Jul 2027" by default.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(
    label: String,
    day: LocalDate?,
    onDayChange: (LocalDate) -> Unit,
    enabled: Boolean,
    testTag: String,
    pickerTags: PickerTestTags,
    modifier: Modifier = Modifier,
    firstDay: LocalDate? = null,
    lastDay: LocalDate? = null,
    formatDay: (LocalDate) -> String = { it.formatWeekday(withYear = true) },
) {
  var open by rememberSaveable { mutableStateOf(false) }
  Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    FieldLabel(label)
    PickerField(
        text = day?.let(formatDay),
        enabled = enabled,
        onClick = { open = true },
        testTag = testTag,
    )
  }
  if (open) {
    DayPickerDialog(
        initialDay = day ?: firstDay ?: LocalDate.now(),
        firstDay = firstDay,
        lastDay = lastDay,
        pickerTags = pickerTags,
        onPick = onDayChange,
        onClose = { open = false },
    )
  }
}

/** The date picker of a [DateField], limited to the days from [firstDay] to [lastDay]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayPickerDialog(
    initialDay: LocalDate,
    firstDay: LocalDate?,
    lastDay: LocalDate?,
    pickerTags: PickerTestTags,
    onPick: (LocalDate) -> Unit,
    onClose: () -> Unit,
) {
  val years = DatePickerDefaults.YearRange
  val pickerState =
      rememberDatePickerState(
          initialSelectedDateMillis = initialDay.toPickerMillis(),
          yearRange = (firstDay?.year ?: years.first)..(lastDay?.year ?: years.last),
          selectableDates =
              remember(firstDay, lastDay) {
                object : SelectableDates {
                  override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                    val date = utcTimeMillis.toPickerDate()
                    return (firstDay == null || !date.isBefore(firstDay)) &&
                        (lastDay == null || !date.isAfter(lastDay))
                  }
                }
              },
      )
  // The calendar is taller than a phone in landscape: there it scrolls under the dialog's buttons,
  // which stay put below, rather than being cut off. Upright it fits and does not move.
  val calendarScroll = rememberScrollState()
  val shortWindow = isWindowShortForACalendar()
  DatePickerDialog(
      onDismissRequest = onClose,
      confirmButton = {
        TextButton(
            onClick = {
              pickerState.selectedDateMillis?.let { onPick(it.toPickerDate()) }
              onClose()
            },
            // Nothing to confirm without a day.
            enabled = pickerState.selectedDateMillis != null,
            modifier = Modifier.testTag(pickerTags.confirm),
        ) {
          Text(stringResource(R.string.dialog_confirm))
        }
      },
      dismissButton = {
        TextButton(onClick = onClose) { Text(stringResource(R.string.dialog_cancel)) }
      },
  ) {
    DatePicker(
        state = pickerState,
        modifier =
            Modifier.then(if (shortWindow) Modifier.verticalScroll(calendarScroll) else Modifier)
                .then(pickerTags.picker?.let { Modifier.testTag(it) } ?: Modifier),
    )
  }
}

/**
 * A labelled time of day, picked on a Material3 dial in 24 hours: the time fields of the mission
 * and of the event forms (#1080). The dial starts from [time], or else from [initial], or else
 * noon; cancelling leaves [time] as it was.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeField(
    label: String,
    time: LocalTime?,
    initial: LocalTime?,
    enabled: Boolean,
    onTimeChange: (LocalTime) -> Unit,
    testTag: String,
    pickerTags: PickerTestTags,
    modifier: Modifier = Modifier,
) {
  var open by rememberSaveable { mutableStateOf(false) }
  Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    FieldLabel(label)
    PickerField(
        text = time?.formatTime(),
        enabled = enabled,
        onClick = { open = true },
        testTag = testTag,
    )
  }
  if (open) {
    val start = time ?: initial ?: LocalTime.NOON
    val pickerState =
        rememberTimePickerState(
            initialHour = start.hour,
            initialMinute = start.minute,
            is24Hour = true,
        )
    AlertDialog(
        onDismissRequest = { open = false },
        // The dial lies down in landscape, wider than a platform dialog: let it size itself.
        properties = DialogProperties(usePlatformDefaultWidth = false),
        confirmButton = {
          TextButton(
              onClick = {
                onTimeChange(LocalTime.of(pickerState.hour, pickerState.minute))
                open = false
              },
              modifier = Modifier.testTag(pickerTags.confirm),
          ) {
            Text(stringResource(R.string.dialog_confirm))
          }
        },
        dismissButton = {
          TextButton(onClick = { open = false }) { Text(stringResource(R.string.dialog_cancel)) }
        },
        text = {
          TimePicker(
              state = pickerState,
              modifier = pickerTags.picker?.let { Modifier.testTag(it) } ?: Modifier,
          )
        },
    )
  }
}
