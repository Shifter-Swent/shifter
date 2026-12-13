// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.swent.shifter.R
import com.swent.shifter.model.location.LocationStatus
import com.swent.shifter.ui.checkin.AutoCheckInUiState
import com.swent.shifter.ui.checkin.AutoCheckInViewModel
import com.swent.shifter.ui.checkin.CheckInPause
import com.swent.shifter.ui.location.LocationPermissionGate
import com.swent.shifter.ui.theme.shifterColors

/**
 * The automatic check-in of a manager, shown above the attendance of their Overview (#319): a
 * manager can be assigned to missions too, and is checked in to them like a volunteer.
 *
 * It runs while this is shown, since [autoCheckIn] only reads positions while its state is
 * collected, with the lifecycle so the GPS stops in the background. Its notices only show while the
 * manager has a mission they can still be checked in to, in any event, including one whose window
 * has not opened yet, as the check-in itself follows them all: most managers have none, and the
 * attendance is no place to ask them for their location for nothing. The location permission gate
 * is the compact one, as it stays above the attendance while the list scrolls under it.
 *
 * @param autoCheckIn the Overview's automatic check-in, the same one a volunteer's Overview uses.
 */
@Composable
fun ManagerAutoCheckIn(autoCheckIn: AutoCheckInViewModel, modifier: Modifier = Modifier) {
  val state by autoCheckIn.uiState.collectAsStateWithLifecycle()
  if (state.hasOpenMission) {
    Column(modifier.padding(horizontal = 16.dp)) {
      AutoCheckInNotices(
          state,
          autoCheckIn::refreshLocation,
          autoCheckIn::retry,
          compactGate = true,
      )
    }
  }
}

/**
 * What the automatic check-in [checkIn] asks of the user, in either Overview: the location
 * permission gate while positions cannot be read, and a notice while it has stopped following the
 * missions. Nothing while it works.
 *
 * @param onRefreshLocation reads the permission and the location services again.
 * @param onRetryCheckIn follows the missions again at once, which it also tries on its own.
 * @param compactGate shows the smaller location permission gate, for a screen where it does not
 *   scroll away with the content.
 */
@Composable
fun AutoCheckInNotices(
    checkIn: AutoCheckInUiState,
    onRefreshLocation: () -> Unit,
    onRetryCheckIn: () -> Unit,
    compactGate: Boolean = false,
) {
  if (checkIn.locationStatus != LocationStatus.GRANTED) {
    LocationPermissionGate(
        status = checkIn.locationStatus,
        onRefreshStatus = onRefreshLocation,
        compact = compactGate,
        modifier = Modifier.padding(top = 12.dp).testTag(VolunteerOverviewTestTags.LOCATION_GATE),
    )
  }
  checkIn.paused?.let { CheckInStopped(it, onRetryCheckIn) }
}

/**
 * The automatic check-in no longer follows the missions, for the reason [pause]: it follows them
 * again on its own, or at once on [onRetry].
 */
@Composable
private fun CheckInStopped(pause: CheckInPause, onRetry: () -> Unit) {
  Row(
      modifier = Modifier.padding(top = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
        text =
            stringResource(
                when (pause) {
                  CheckInPause.OFFLINE -> R.string.auto_check_in_paused_offline
                  CheckInPause.STOPPED -> R.string.auto_check_in_paused
                }
            ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.shifterColors.mutedText,
        modifier = Modifier.weight(1f).testTag(VolunteerOverviewTestTags.CHECK_IN_STOPPED),
    )
    TextButton(
        onClick = onRetry,
        modifier = Modifier.testTag(VolunteerOverviewTestTags.CHECK_IN_RETRY),
    ) {
      Text(stringResource(R.string.auto_check_in_retry), fontWeight = FontWeight.SemiBold)
    }
  }
}
