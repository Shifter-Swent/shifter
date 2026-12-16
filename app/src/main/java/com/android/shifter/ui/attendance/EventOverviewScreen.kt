// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.attendance

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.swent.shifter.R
import com.swent.shifter.model.time.MinuteClock
import com.swent.shifter.ui.components.ErrorMessage
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.time.rememberNow

/**
 * The Overview of an event as the signed-in user may see it: whoever manages one of its teams, or
 * organizes it, watches the live attendance of the missions they are responsible for; anyone else
 * gets [volunteerOverview].
 *
 * Whether they may watch it comes from [AttendanceViewModel], which reads it from the teams it
 * already loads, so opening this tab asks the backend for nothing more than it is allowed to show.
 * The role is decided here once: a caller filling in [volunteerOverview] never repeats it.
 *
 * @param volunteerOverview what someone who manages no team of the event sees instead. It is the
 *   stand-in until #204 puts the volunteer's planning there, and the only place to change for it.
 * @param managerAutoCheckIn drawn above a manager's attendance: their own automatic check-in, since
 *   a manager can be assigned to missions too (#319). [volunteerOverview] shows a volunteer's.
 * @param clock moves the attendance on each minute, so a check-in window opens on its own without
 *   an arrival to announce it.
 * @param onViewOnMap shows the team on the map, the now card's one action.
 * @param onAddMission opens the mission creation form, offered to a manager only.
 * @param onEditMission opens the edit form of a mission, offered to a manager only, and none when
 *   null.
 * @param initialTeamId the team whose missions a manager's Overview lists at first, as a
 *   notification about that team asks; all of them when null. A volunteer's has no team filter.
 * @param revealMissionId a mission a manager's Overview shows at first, as a notification about it
 *   asks, on its day with its card expanded. A volunteer's ignores it.
 * @param snackbarHostState where a manager's Overview says its messages, the caller's among them.
 */
@Composable
fun EventOverviewScreen(
    viewModel: AttendanceViewModel,
    volunteerOverview: @Composable () -> Unit,
    managerAutoCheckIn: @Composable () -> Unit,
    clock: MinuteClock,
    modifier: Modifier = Modifier,
    onViewOnMap: () -> Unit = {},
    onAddMission: () -> Unit = {},
    onEditMission: ((String) -> Unit)? = null,
    initialTeamId: String? = null,
    revealMissionId: String? = null,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
  val state by viewModel.uiState.collectAsState()
  // A check-in still in its undo window is sent when the screen is left or the app goes to the
  // background, rather than lost with them. Not on a rotation: the ViewModel outlives it, and so
  // does the chance to undo.
  val activity = LocalActivity.current
  val sendUnlessRotating = {
    if (activity?.isChangingConfigurations != true) viewModel.sendUndoableCheckIn()
  }
  LifecycleEventEffect(Lifecycle.Event.ON_STOP) { sendUnlessRotating() }
  DisposableEffect(viewModel) { onDispose { sendUnlessRotating() } }
  when (state.canViewAttendance) {
    true ->
        Column(modifier.fillMaxSize()) {
          managerAutoCheckIn()
          ManagerOverviewContent(
              state = state,
              now = rememberNow(clock),
              onRetry = viewModel::refresh,
              modifier = Modifier.weight(1f),
              onCheckIn = viewModel::checkIn,
              onViewOnMap = onViewOnMap,
              onUndoCheckIn = viewModel::undoCheckIn,
              onUndoWindowOver = viewModel::sendUndoableCheckIn,
              onCheckInErrorShown = viewModel::onCheckInErrorShown,
              onMarkCompleted = viewModel::markCompleted,
              onCompletionFailureShown = viewModel::onCompletionFailureShown,
              onAddMission = onAddMission,
              onEditMission = onEditMission,
              initialTeamId = initialTeamId,
              revealMissionId = revealMissionId,
              snackbarHostState = snackbarHostState,
          )
        }
    false -> volunteerOverview()
    // Not known yet, which a first load that failed also leaves it at: neither screen is shown,
    // since the attendance is not offered to someone whose part in the event is unknown.
    null -> UnknownRole(state.loadFailed, viewModel::refresh, modifier)
  }
}

/** Either the read is still running, or it failed and is worth another try. */
@Composable
private fun UnknownRole(loadFailed: Boolean, onRetry: () -> Unit, modifier: Modifier = Modifier) {
  if (!loadFailed) {
    // The wait of the whole screen, centered as on the other screens.
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      ShifterLoadingIndicator()
    }
    return
  }
  ErrorMessage(
      message = stringResource(R.string.attendance_load_failed),
      testTag = EventOverviewScreenTestTags.ROLE_LOAD_ERROR,
      modifier = modifier.fillMaxWidth().padding(16.dp),
      onRetry = onRetry,
      retryTestTag = EventOverviewScreenTestTags.ROLE_RETRY,
  )
}

/** Tags of the Overview of an event while the user's role in it is not known. */
object EventOverviewScreenTestTags {
  /** Why the user's role could not be read, in place of the Overview. */
  const val ROLE_LOAD_ERROR = "EventOverviewRoleLoadError"

  /** The Retry next to [ROLE_LOAD_ERROR]. */
  const val ROLE_RETRY = "EventOverviewRoleRetry"
}
