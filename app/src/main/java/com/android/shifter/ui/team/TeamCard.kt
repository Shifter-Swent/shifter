// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.team

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.model.team.Team
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.ShifterLoadingIndicatorDefaults
import com.swent.shifter.ui.theme.shifterColors

/** Tags of the read-only card of a saved team. */
object TeamCardTestTags {
  fun icon(teamId: String) = "TeamCardIcon_$teamId"

  fun menuButton(teamId: String) = "TeamCardMenu_$teamId"

  fun editButton(teamId: String) = "TeamCardEdit_$teamId"

  fun deleteButton(teamId: String) = "TeamCardDelete_$teamId"

  fun deletingIndicator(teamId: String) = "TeamCardDeleting_$teamId"
}

/**
 * A team the event already has, as it reads: its icon, its name and its description, styled like
 * the card of the creation form but with nothing to type in. Its actions sit behind three dots:
 * editing it, with [onEdit], and deleting it, with [onDelete].
 *
 * @param canOpenMenu whether its menu may open: not while another team's edit stays open, e.g. on
 *   an invalid field. A tap on the three dots that closes that edit opens the menu in the same tap.
 * @param onLeaveEdit tries to end that edit, as a tap around it does: called by a click on the
 *   three dots while [canOpenMenu] is false, e.g. a TalkBack double tap, which touches nothing.
 * @param deleting whether the team's deletion runs: a spinner then takes the place of its actions.
 */
@Composable
fun TeamCard(
    team: Team,
    canOpenMenu: Boolean,
    onLeaveEdit: () -> Unit,
    deleting: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
  val colorScheme = MaterialTheme.colorScheme
  val shape = MaterialTheme.shapes.large
  Row(
      modifier =
          modifier
              .fillMaxWidth()
              .clip(shape)
              .background(colorScheme.surfaceVariant)
              .border(1.dp, colorScheme.outlineVariant, shape)
              .padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    TeamGlyph(team)
    // Read out as one item, the name then what the team does.
    Column(
        modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
          text = team.name,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
          color = colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
      )
      Text(
          text = team.description,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.shifterColors.mutedText,
      )
    }
    Box(modifier = Modifier.size(ACTION_SIZE), contentAlignment = Alignment.Center) {
      if (deleting) {
        ShifterLoadingIndicator(
            modifier = Modifier.testTag(TeamCardTestTags.deletingIndicator(team.id)),
            size = ShifterLoadingIndicatorDefaults.SmallSize,
        )
      } else {
        TeamCardMenu(
            team,
            canOpen = canOpenMenu,
            onLeaveEdit = onLeaveEdit,
            onEdit = onEdit,
            onDelete = onDelete,
        )
      }
    }
  }
}

/** The 48dp touch target Material asks for, kept by the spinner so the card does not move. */
private val ACTION_SIZE = 48.dp

/** The three dots of a card, and the menu they open: edit the team, or delete it. */
@Composable
private fun TeamCardMenu(
    team: Team,
    canOpen: Boolean,
    onLeaveEdit: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
  val colorScheme = MaterialTheme.colorScheme
  var expanded by remember { mutableStateOf(false) }
  // Never disabled: a tap around the team being edited closes that edit as the finger lifts, before
  // this click, so the menu shows once [canOpen] follows. A click with no touch, from TalkBack,
  // ends the edit itself. An edit kept open opens nothing.
  LaunchedEffect(expanded, canOpen) { if (expanded && !canOpen) expanded = false }
  IconButton(
      onClick = {
        if (!canOpen) onLeaveEdit()
        expanded = true
      },
      modifier = Modifier.testTag(TeamCardTestTags.menuButton(team.id)),
  ) {
    Icon(
        imageVector = Icons.Filled.MoreVert,
        contentDescription = stringResource(R.string.team_setup_actions, team.name),
        tint = MaterialTheme.shifterColors.mutedText,
    )
  }
  DropdownMenu(
      expanded = expanded && canOpen,
      onDismissRequest = { expanded = false },
      shape = MaterialTheme.shapes.medium,
      containerColor = colorScheme.surfaceVariant,
      border = BorderStroke(1.dp, colorScheme.outlineVariant),
  ) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.team_setup_edit)) },
        onClick = {
          expanded = false
          onEdit()
        },
        leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
        modifier = Modifier.testTag(TeamCardTestTags.editButton(team.id)),
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.team_setup_delete)) },
        onClick = {
          expanded = false
          onDelete()
        },
        leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
        colors =
            MenuDefaults.itemColors(
                textColor = colorScheme.error,
                leadingIconColor = colorScheme.error,
            ),
        modifier = Modifier.testTag(TeamCardTestTags.deleteButton(team.id)),
    )
  }
}

/**
 * The icon of [team] in the box the form's selector draws it in. A team whose icon is no longer
 * offered keeps a generic one, so the card never shows an empty box; it is not read out, as it says
 * nothing about the team.
 */
@Composable
private fun TeamGlyph(team: Team) {
  val colorScheme = MaterialTheme.colorScheme
  val icon = TeamIcon.fromId(team.icon)
  Box(
      contentAlignment = Alignment.Center,
      modifier =
          Modifier.size(40.dp)
              .clip(MaterialTheme.shapes.small)
              .background(colorScheme.primaryContainer)
              .testTag(TeamCardTestTags.icon(team.id)),
  ) {
    if (icon != null) {
      Icon(
          painter = painterResource(icon.drawable),
          contentDescription =
              stringResource(R.string.create_team_icon_selected, stringResource(icon.label)),
          tint = colorScheme.primary,
          modifier = Modifier.size(20.dp),
      )
    } else {
      Icon(
          imageVector = Icons.Outlined.Groups,
          contentDescription = null,
          tint = colorScheme.primary,
          modifier = Modifier.size(20.dp),
      )
    }
  }
}
