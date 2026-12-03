// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.planning

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.ui.components.OfflineNotice
import com.swent.shifter.ui.theme.shifterColors
import java.time.LocalDate

object PlanningScreenTestTags {
  const val LOADING = "planningLoading"
  const val ERROR = "planningError"
  const val RETRY_BUTTON = "planningRetryButton"
  const val CHECK_INS_UNAVAILABLE = "planningCheckInsUnavailable"
  const val MISSIONS_OUTDATED = "planningMissionsOutdated"
  const val OFFLINE_NOTICE = "planningOfflineNotice"
}

/**
 * The Planning once loaded from [PlanningViewModel], or what replaces it while loading and after an
 * error. It does not scroll: the volunteer's Overview that hosts it, under the now card, does.
 *
 * @param expandedMissionId the mission whose row shows its description, none when null.
 * @param onMissionClick called with the id of a row tapped; the rows cannot be tapped when null.
 * @param revealRequest a new value brings the expanded row into view again.
 * @param initialDay the day the Planning shows at first rather than today, none when null.
 */
@Composable
fun PlanningContent(
    state: PlanningUiState,
    today: LocalDate,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    expandedMissionId: String? = null,
    onMissionClick: ((String) -> Unit)? = null,
    revealRequest: Int = 0,
    initialDay: LocalDate? = null,
) {
  Column(modifier = modifier.fillMaxWidth().padding(top = 16.dp)) {
    when {
      state.isLoading ->
          CircularProgressIndicator(
              modifier =
                  Modifier.align(Alignment.CenterHorizontally)
                      .size(24.dp)
                      .testTag(PlanningScreenTestTags.LOADING),
              strokeWidth = 2.dp,
          )
      state.error != null -> LoadError(state.error, onRetry)
      else -> {
        if (state.checkInsUnavailable) {
          Text(
              text = stringResource(R.string.planning_check_ins_unavailable),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.shifterColors.mutedText,
              modifier = Modifier.testTag(PlanningScreenTestTags.CHECK_INS_UNAVAILABLE),
          )
        }
        if (state.offline) OfflineNotice(Modifier.testTag(PlanningScreenTestTags.OFFLINE_NOTICE))
        if (state.missionsOutdated) {
          Text(
              text = stringResource(R.string.planning_missions_outdated),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.shifterColors.mutedText,
              modifier = Modifier.testTag(PlanningScreenTestTags.MISSIONS_OUTDATED),
          )
        }
        Planning(
            missions = state.missions,
            eventPeriod = state.eventPeriod,
            today = today,
            expandedMissionId = expandedMissionId,
            onMissionClick = onMissionClick,
            revealRequest = revealRequest,
            initialDay = initialDay,
        )
      }
    }
  }
}

@Composable
private fun LoadError(error: PlanningError, onRetry: () -> Unit) {
  Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
        text =
            stringResource(
                when (error) {
                  PlanningError.OFFLINE -> R.string.planning_error_offline
                  PlanningError.UNEXPECTED -> R.string.planning_error_unexpected
                }
            ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.shifterColors.mutedText,
        modifier = Modifier.weight(1f).testTag(PlanningScreenTestTags.ERROR),
    )
    TextButton(
        onClick = onRetry,
        modifier = Modifier.testTag(PlanningScreenTestTags.RETRY_BUTTON),
    ) {
      Text(stringResource(R.string.planning_retry), fontWeight = FontWeight.SemiBold)
    }
  }
}
