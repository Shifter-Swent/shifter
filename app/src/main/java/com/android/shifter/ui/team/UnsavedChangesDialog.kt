// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.team

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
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
import com.swent.shifter.model.team.Team
import com.swent.shifter.ui.theme.shifterColors

object UnsavedChangesDialogTestTags {
  const val DIALOG = "UnsavedChangesDialog"
  const val SAVE_BUTTON = "UnsavedChangesDialogSaveButton"
  const val DISCARD_BUTTON = "UnsavedChangesDialogDiscardButton"
  const val KEEP_EDITING = "UnsavedChangesDialogKeepEditing"
}

/**
 * Asks the organizer what to do with the changes made to [team] when they press Back: [onSave] them
 * or [onDiscard] them, or [onKeepEditing], a discreet link under the two buttons that goes back to
 * the card. A tap outside the dialog does the same as that link. Stateless: the callbacks only
 * report the choice.
 */
@Composable
fun UnsavedChangesDialog(
    team: Team,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onKeepEditing: () -> Unit,
) {
  AlertDialog(
      onDismissRequest = onKeepEditing,
      title = { Text(stringResource(R.string.team_setup_unsaved_title)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(stringResource(R.string.team_setup_unsaved_message, team.name))
          TextButton(
              onClick = onKeepEditing,
              modifier =
                  Modifier.align(Alignment.CenterHorizontally)
                      .heightIn(min = 48.dp)
                      .testTag(UnsavedChangesDialogTestTags.KEEP_EDITING),
          ) {
            Text(
                text = stringResource(R.string.team_setup_unsaved_keep_editing),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.shifterColors.mutedText,
            )
          }
        }
      },
      confirmButton = {
        TextButton(
            onClick = onSave,
            modifier = Modifier.testTag(UnsavedChangesDialogTestTags.SAVE_BUTTON),
        ) {
          Text(
              stringResource(R.string.team_setup_unsaved_save),
              fontWeight = FontWeight.SemiBold,
          )
        }
      },
      dismissButton = {
        TextButton(
            onClick = onDiscard,
            colors =
                ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.testTag(UnsavedChangesDialogTestTags.DISCARD_BUTTON),
        ) {
          Text(stringResource(R.string.team_setup_unsaved_discard))
        }
      },
      modifier = Modifier.testTag(UnsavedChangesDialogTestTags.DIALOG),
  )
}
