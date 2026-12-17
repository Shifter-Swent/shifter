// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.model.event.Event
import com.swent.shifter.ui.components.PrimaryButton
import com.swent.shifter.ui.components.StepFlowCloseConfirmation
import com.swent.shifter.ui.components.StepFlowSheet
import com.swent.shifter.ui.components.rememberStepFlowSheetState

/** A step of applying to an event, named by [title] in the header of the sheet. */
private enum class ApplyStep(@StringRes val title: Int) {
  EVENT(R.string.event_details_title),
  TEAM(R.string.join_event_step_team),
  SHIFTS(R.string.join_event_step_shifts),
}

/**
 * The steps of [state]: the event, then its team and, for an event with shifts, its shifts. An
 * ended event the volunteer has not applied to takes no request, so it only has its details. A
 * request sent before the event had shifts holds none, so it has no shift step to show them.
 */
private fun applyStepsOf(state: JoinEventUiState): List<ApplyStep> {
  if (state.hasEnded && state.requestStatus == null) return listOf(ApplyStep.EVENT)
  val picking = state.shiftPicking
  val sentWithoutShifts = state.requestStatus != null && picking.picked.isEmpty()
  val hasShiftStep = picking.eventHasShifts && !sentWithoutShifts
  return listOfNotNull(ApplyStep.EVENT, ApplyStep.TEAM, ApplyStep.SHIFTS.takeIf { hasShiftStep })
}

/**
 * Applying to the [event] found by its code in the step sheet (#414): Event details, Team selection
 * and, for an event with shifts, Shift selection. Next waits for a team on Team selection, unless
 * the event has none (#1083), and the last step holds Apply. When teams were added to it meanwhile,
 * the sheet goes back to Team selection to pick one. Back, on screen or on the device, returns to
 * the previous step; on the first step the device's Back closes the sheet, as its close button and
 * a pull down do, and [onClose] then leaves for the events list.
 *
 * While a request can still be sent, closing first asks whether to leave the application (#1223):
 * Keep applying keeps the step and the picks. While a request is being sent, the sheet refuses to
 * close (#1206), so nothing is asked.
 */
@Composable
internal fun JoinEventSteps(
    uiState: JoinEventUiState,
    event: Event,
    onClose: () -> Unit,
    onTeamSelected: (String) -> Unit,
    onShiftPicked: (String) -> Unit,
    onApply: () -> Unit,
) {
  val steps = applyStepsOf(uiState)
  var index by rememberSaveable(event.id) { mutableIntStateOf(0) }
  // The steps shrink to the event alone when it ends while the volunteer applies.
  val current = index.coerceAtMost(steps.lastIndex)
  val teamsAdded = uiState.error == JoinEventError.TEAMS_ADDED
  // Apply may be on the shifts: the teams to choose from are a step back. Saved, so that a rotation
  // does not send the volunteer back again from where they went since.
  var sentBack by rememberSaveable(event.id) { mutableStateOf(false) }
  LaunchedEffect(teamsAdded) {
    if (teamsAdded && !sentBack) index = steps.indexOf(ApplyStep.TEAM)
    sentBack = teamsAdded
  }
  val sheetState = rememberStepFlowSheetState()
  val lastIndex = steps.lastIndex
  BackHandler {
    // Reads the step when Back comes rather than when the handler was composed.
    val at = index.coerceAtMost(lastIndex)
    // As the Back button, the device's Back keeps the step while a request is being sent.
    if (at == 0) sheetState.requestClose()
    else if (!uiState.isLoading && !sheetState.isClosing) index = at - 1
  }
  StepFlowSheet(
      stepCount = steps.size,
      currentStep = current,
      title = stringResource(steps[current].title),
      onClose = onClose,
      state = sheetState,
      dismissible = !uiState.isLoading,
      confirmClose = leaveConfirmation().takeIf { uiState.canStillApply },
      animateClose = false,
      bottomBar = {
        StepActions(
            uiState = uiState,
            step = steps[current],
            isFirst = current == 0,
            isLast = current == steps.lastIndex,
            isClosing = sheetState.isClosing,
            onBack = { index = current - 1 },
            onNext = { index = current + 1 },
            onApply = { if (!sheetState.isClosing) onApply() },
        )
      },
  ) { shown ->
    StepContent(
        steps[shown.coerceAtMost(steps.lastIndex)],
        uiState,
        event,
        onTeamSelected,
        onShiftPicked,
    )
  }
}

/**
 * Whether the volunteer can still send a request: leaving then loses the picks. Once it is sent, or
 * once the event has ended without one, leaving loses nothing.
 */
private val JoinEventUiState.canStillApply: Boolean
  get() = requestStatus == null && !hasEnded

/** What the sheet asks before leaving an application that has not been sent. */
@Composable
private fun leaveConfirmation() =
    StepFlowCloseConfirmation(
        title = stringResource(R.string.join_event_leave_title),
        message = stringResource(R.string.join_event_leave_message),
        confirmLabel = stringResource(R.string.join_event_leave_confirm),
        dismissLabel = stringResource(R.string.join_event_leave_dismiss),
    )

/** What [step] shows: the parts of the event's former single page, one per step. */
@Composable
private fun StepContent(
    step: ApplyStep,
    uiState: JoinEventUiState,
    event: Event,
    onTeamSelected: (String) -> Unit,
    onShiftPicked: (String) -> Unit,
) {
  // Scrolls, so the sheet takes a pull down from the top of the step.
  Column(
      Modifier.fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 24.dp, vertical = 8.dp)
  ) {
    when (step) {
      ApplyStep.EVENT -> EventDetailsContent(event)
      ApplyStep.TEAM ->
          TeamSelector(
              teams = uiState.teams,
              selectedTeamId = uiState.selectedTeamId,
              enabled = !uiState.isLoading && uiState.requestStatus == null,
              requestSent = uiState.requestStatus != null,
              onTeamSelected = onTeamSelected,
          )
      ApplyStep.SHIFTS ->
          ShiftSelector(
              event = event,
              shiftPicking = uiState.shiftPicking,
              onShiftPicked = onShiftPicked,
              requestSent = uiState.requestStatus != null,
          )
    }
  }
}

/** Under [step]: Apply on the last step, Next on the others, each with Back after the first. */
@Composable
private fun StepActions(
    uiState: JoinEventUiState,
    step: ApplyStep,
    isFirst: Boolean,
    isLast: Boolean,
    isClosing: Boolean,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onApply: () -> Unit,
) {
  val picking = uiState.shiftPicking
  if (isLast) {
    ApplyBar(
        isLoading = uiState.isLoading,
        requestStatus = uiState.requestStatus,
        error = uiState.error,
        canApply = uiState.canApply && !isClosing,
        // With no shift left, the step already says so.
        lacksAShift = picking.lacksAPick && !picking.noneLeft,
        onApply = onApply,
        closed = uiState.hasEnded && uiState.requestStatus == null,
        onBack = onBack.takeUnless { isFirst },
    )
  } else {
    NextBar(
        canGoOn = step != ApplyStep.TEAM || !uiState.lacksATeam,
        // The other errors are those of Apply, shown with it on the last step.
        error = uiState.error.takeIf { it == JoinEventError.TEAMS_ADDED },
        onBack = onBack.takeUnless { isFirst },
        onNext = onNext,
    )
  }
}

/**
 * Next, enabled once the step is complete, after Back when there is a step to go back to, and under
 * the [error] that sent the volunteer back to this step, if any.
 */
@Composable
private fun NextBar(
    canGoOn: Boolean,
    error: JoinEventError?,
    onBack: (() -> Unit)?,
    onNext: () -> Unit,
) {
  Column(Modifier.fillMaxWidth()) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    error?.let {
      Box(
          Modifier.align(Alignment.CenterHorizontally)
              .padding(start = 24.dp, top = 16.dp, end = 24.dp)
      ) {
        ErrorText(it)
      }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
      onBack?.let { StepBackButton(onClick = it, enabled = true) }
      Box(Modifier.weight(1f)) {
        PrimaryButton(
            stringResource(R.string.join_event_next),
            onNext,
            JoinEventScreenTestTags.NEXT_BUTTON,
            canGoOn,
        )
      }
    }
  }
}

/** Returns to the previous step, beside Next or Apply. */
@Composable
internal fun StepBackButton(onClick: () -> Unit, enabled: Boolean) {
  TextButton(
      onClick = onClick,
      enabled = enabled,
      modifier = Modifier.heightIn(min = 48.dp).testTag(JoinEventScreenTestTags.STEP_BACK_BUTTON),
  ) {
    Text(stringResource(R.string.join_event_back), fontWeight = FontWeight.SemiBold)
  }
}
