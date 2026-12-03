// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events.staff

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.shift.Shift
import com.swent.shifter.ui.components.shifts.ShiftGrid
import com.swent.shifter.ui.components.shifts.ShiftGridMode
import com.swent.shifter.ui.event.PickedSummary
import com.swent.shifter.ui.event.ShiftPicking
import com.swent.shifter.ui.event.pickingDays
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

object ChangeShiftsTestTags {
  const val SHEET = "changeShiftsSheet"
  const val TITLE = "changeShiftsTitle"
  const val SUBTITLE = "changeShiftsSubtitle"
  const val LOADING = "changeShiftsLoading"
  const val SUMMARY = "changeShiftsSummary"
  const val PICK_A_SHIFT = "changeShiftsPickAShift"
  const val ERROR = "changeShiftsError"
  const val CANCEL = "changeShiftsCancel"
  const val RETRY = "changeShiftsRetry"
  const val SAVE = "changeShiftsSave"
}

/**
 * The bottom sheet in which a volunteer changes the shifts of a pending application (Figma "My
 * Events · Change my shifts sheet"), shown while [state] is open, and slid down once it closes.
 *
 * It cannot be swiped away while the shifts are being saved, so the answer always lands on it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangeShiftsSheet(
    state: ChangeShiftsUiState,
    onShiftPicked: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    onRetry: () -> Unit = {},
    zone: ZoneId = ZoneId.systemDefault(),
) {
  val isSaving by rememberUpdatedState(state.isSaving)
  val sheetState =
      rememberModalBottomSheetState(
          skipPartiallyExpanded = true,
          confirmValueChange = { it != SheetValue.Hidden || !isSaving },
      )
  // What the sheet shows: the last open state, kept while it slides down once closed, by Cancel or
  // a save, so it leaves the screen like a swiped sheet rather than vanishing.
  var shown by remember { mutableStateOf<ChangeShiftsUiState?>(null) }
  LaunchedEffect(state) {
    if (state.isOpen) {
      shown = state
      // Reopened while sliding down: the sheet is still composed, so it is shown again here.
      if (sheetState.targetValue == SheetValue.Hidden) sheetState.show()
    } else if (shown != null) {
      sheetState.hide()
      shown = null
    }
  }
  // An open state is drawn at once; [shown] only lasts through the slide down.
  val sheet = if (state.isOpen) state else shown ?: return
  ModalBottomSheet(
      onDismissRequest = onDismiss,
      sheetState = sheetState,
      containerColor = MaterialTheme.colorScheme.surfaceContainer,
      modifier = Modifier.testTag(ChangeShiftsTestTags.SHEET),
  ) {
    ChangeShiftsContent(
        state = sheet,
        onShiftPicked = onShiftPicked,
        onSave = onSave,
        onCancel = onDismiss,
        onRetry = onRetry,
        zone = zone,
    )
  }
}

/**
 * What the sheet holds: the event's title, the grid preset to the shifts picked, the line summing
 * them up, and Cancel and Save. Stateless, so it can be tested without the sheet around it.
 */
@Composable
fun ChangeShiftsContent(
    state: ChangeShiftsUiState,
    onShiftPicked: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
    zone: ZoneId = ZoneId.systemDefault(),
) {
  val colors = MaterialTheme.colorScheme
  Column(
      verticalArrangement = Arrangement.spacedBy(16.dp),
      modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp).navigationBarsPadding(),
  ) {
    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
    ) {
      // Once the shifts can no longer change, saying they can until the organizer answers is wrong.
      Header(state.event?.title, showSubtitle = state.error?.isFinal != true)
      val event = state.event
      when {
        state.isLoading ->
            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
              CircularProgressIndicator(
                  color = colors.primary,
                  modifier = Modifier.testTag(ChangeShiftsTestTags.LOADING),
              )
            }
        event != null -> Picking(event, state.shiftPicking, onShiftPicked, zone)
      }
      state.error?.let { ErrorText(it.messageRes) }
    }
    Actions(state, onSave, onCancel, onRetry)
    Box(Modifier.height(8.dp))
  }
}

@Composable
private fun Header(title: String?, showSubtitle: Boolean) {
  val colors = MaterialTheme.colorScheme
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(
        // The title waits for the event: an empty name would read "Your shifts at".
        text =
            if (title == null) stringResource(R.string.change_shifts_title_loading)
            else stringResource(R.string.change_shifts_title, title),
        color = colors.onSurface,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.testTag(ChangeShiftsTestTags.TITLE),
    )
    if (showSubtitle) {
      Text(
          text = stringResource(R.string.change_shifts_subtitle),
          color = colors.onSurfaceVariant,
          fontSize = 13.sp,
          modifier = Modifier.testTag(ChangeShiftsTestTags.SUBTITLE),
      )
    }
  }
}

/** The grid in Pick mode, then the line summing up the shifts picked, or asking for one. */
@Composable
private fun Picking(
    event: Event,
    shiftPicking: ShiftPicking,
    onShiftPicked: (String) -> Unit,
    zone: ZoneId,
) {
  val days =
      remember(event, shiftPicking.shifts, shiftPicking.pickableFrom, zone) {
        pickingDays(event, shiftPicking, zone)
      }
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    ShiftGrid(
        days = days,
        shifts = shiftPicking.shifts,
        mode = ShiftGridMode.PICK,
        zone = zone,
        pickedShiftIds = shiftPicking.pickedShiftIds,
        onSlot = { onShiftPicked(it.shiftId) },
    )
    if (shiftPicking.picked.isEmpty()) {
      Text(
          text = stringResource(R.string.change_shifts_pick_a_shift),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          fontSize = 13.sp,
          modifier = Modifier.testTag(ChangeShiftsTestTags.PICK_A_SHIFT),
      )
    } else {
      PickedSummary(shiftPicking, zone, Modifier.testTag(ChangeShiftsTestTags.SUMMARY))
    }
  }
}

@Composable
private fun ErrorText(@StringRes message: Int) {
  Text(
      text = stringResource(message),
      color = MaterialTheme.colorScheme.error,
      fontSize = 13.sp,
      modifier = Modifier.testTag(ChangeShiftsTestTags.ERROR),
  )
}

/**
 * Cancel, and Save, which spins while the shifts are being saved. Once the sheet could not be
 * loaded, Retry takes the place of Save.
 */
@Composable
private fun Actions(
    state: ChangeShiftsUiState,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
) {
  val loadFailed = state.event == null && state.error == ChangeShiftsError.LOAD_FAILED
  Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
    OutlinedButton(
        onClick = onCancel,
        enabled = !state.isSaving,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.weight(1f).height(48.dp).testTag(ChangeShiftsTestTags.CANCEL),
    ) {
      Text(stringResource(R.string.dialog_cancel), fontWeight = FontWeight.SemiBold)
    }
    if (loadFailed) {
      Button(
          onClick = onRetry,
          shape = MaterialTheme.shapes.medium,
          modifier = Modifier.weight(1f).height(48.dp).testTag(ChangeShiftsTestTags.RETRY),
      ) {
        Text(stringResource(R.string.change_shifts_retry), fontWeight = FontWeight.SemiBold)
      }
    } else {
      Button(
          onClick = onSave,
          enabled = state.canSave,
          shape = MaterialTheme.shapes.medium,
          modifier = Modifier.weight(1f).height(48.dp).testTag(ChangeShiftsTestTags.SAVE),
      ) {
        if (state.isSaving) {
          CircularProgressIndicator(
              color = MaterialTheme.colorScheme.onPrimary,
              strokeWidth = 2.dp,
              modifier = Modifier.size(18.dp),
          )
        } else {
          Text(stringResource(R.string.change_shifts_save), fontWeight = FontWeight.SemiBold)
        }
      }
    }
  }
}

@get:StringRes
private val ChangeShiftsError.messageRes: Int
  get() =
      when (this) {
        ChangeShiftsError.LOAD_FAILED -> R.string.change_shifts_load_error
        ChangeShiftsError.NO_LONGER_PENDING -> R.string.change_shifts_no_longer_pending
        ChangeShiftsError.EVENT_ENDED -> R.string.change_shifts_event_ended
        ChangeShiftsError.NO_SHIFTS -> R.string.change_shifts_no_shifts
        ChangeShiftsError.SAVE_FAILED -> R.string.change_shifts_save_error
        ChangeShiftsError.OFFLINE -> R.string.change_shifts_offline
        ChangeShiftsError.SHIFT_CLOSED -> R.string.change_shifts_shift_closed
      }

@Preview
@Composable
private fun ChangeShiftsContentPreview() {
  val friday = Instant.parse("2025-06-20T15:00:00Z")
  val shifts =
      listOf(18L, 20L, 40L, 42L, 44L).map { hours ->
        val start = Instant.parse("2025-06-20T00:00:00Z").plusSeconds(hours * 3_600)
        Shift(
            eventId = "summer",
            startAt = start,
            endAt = start.plusSeconds(7_200),
            createdAt = friday,
        )
      }
  ShifterTheme {
    ChangeShiftsContent(
        state =
            ChangeShiftsUiState(
                eventId = "summer",
                event =
                    Event(
                        id = "summer",
                        organizerId = "organizer",
                        title = "Summer Festival",
                        description = "",
                        type = EventType.MUSIC,
                        startAt = friday,
                        endAt = Instant.parse("2025-06-22T11:00:00Z"),
                        location = EventLocation("Lakeside Park"),
                        createdAt = friday,
                    ),
                shiftPicking =
                    ShiftPicking(shifts, setOf(shifts[0].id, shifts[2].id, shifts[3].id)),
            ),
        onShiftPicked = {},
        onSave = {},
        onCancel = {},
        zone = ZoneOffset.UTC,
    )
  }
}
