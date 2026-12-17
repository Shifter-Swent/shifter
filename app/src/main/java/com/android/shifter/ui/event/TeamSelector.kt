// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.team.TeamChoice

/**
 * The teams of the event, of which the volunteer picks the single one they apply to. Only names and
 * descriptions are shown, never who is already in a team.
 *
 * @param enabled false once the request is sent or while it is being sent, which leaves the pick
 *   shown but fixed.
 * @param requestSent whether the request is sent: without a team of the event, the selector then
 *   says so, rather than show [teams] none of which is picked. Before that, an event with no team
 *   says that the volunteer can apply without one (#1083).
 */
@Composable
internal fun TeamSelector(
    teams: List<TeamChoice>,
    selectedTeamId: String?,
    enabled: Boolean,
    requestSent: Boolean,
    onTeamSelected: (String) -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val sentWithoutTeam = requestSent && teams.none { it.id == selectedTeamId }
  if (teams.isEmpty() || sentWithoutTeam) {
    Text(
        text =
            stringResource(
                if (sentWithoutTeam) R.string.join_event_request_without_team
                else R.string.join_event_no_teams
            ),
        color = colors.onSurfaceVariant,
        fontSize = 15.sp,
        modifier = Modifier.testTag(JoinEventScreenTestTags.NO_TEAMS),
    )
    return
  }
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
        text = stringResource(R.string.join_event_choose_team),
        color = colors.onBackground,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
    )
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.selectableGroup(),
    ) {
      teams.forEach { team ->
        TeamOption(team, team.id == selectedTeamId, enabled) { onTeamSelected(team.id) }
      }
    }
  }
}

@Composable
private fun TeamOption(team: TeamChoice, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(16.dp)
  Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      modifier =
          Modifier.fillMaxWidth()
              .clip(shape)
              .background(colors.surfaceVariant)
              .border(1.dp, if (selected) colors.primary else colors.outlineVariant, shape)
              .selectable(
                  selected = selected,
                  enabled = enabled,
                  role = Role.RadioButton,
                  onClick = onClick,
              )
              .padding(horizontal = 12.dp, vertical = 12.dp)
              .testTag(JoinEventScreenTestTags.teamOption(team.id)),
  ) {
    RadioButton(selected = selected, onClick = null, enabled = enabled)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
      Text(
          text = team.name,
          color = colors.onSurface,
          fontSize = 16.sp,
          fontWeight = FontWeight.SemiBold,
      )
      if (team.description.isNotBlank()) {
        Text(text = team.description, color = colors.onSurfaceVariant, fontSize = 14.sp)
      }
    }
  }
}
