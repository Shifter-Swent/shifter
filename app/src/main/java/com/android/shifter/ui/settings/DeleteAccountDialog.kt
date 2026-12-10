// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swent.shifter.R

object DeleteAccountDialogTestTags {
  const val DIALOG = "DeleteAccountDialog"
  const val CONFIRM = "DeleteAccountDialogConfirm"
  const val CANCEL = "DeleteAccountDialogCancel"
  const val ORGANIZED_EVENTS = "DeleteAccountDialogOrganizedEvents"
}

/**
 * Asks the user to confirm the deletion of their account, saying what goes and what stays, then
 * follows it: [AccountDeletionState.Running] while it runs, [AccountDeletionState.OwnsEvents] for
 * an account whose events go first, and the confirmation for every other state, which all leave the
 * account whole. Delete is offered only there, so neither a second attempt nor an account that
 * still owns an event sends one. Stateless: [onConfirm] starts it, [onDismiss] closes this.
 */
@Composable
fun DeleteAccountDialog(
    state: AccountDeletionState,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
  val owned = state as? AccountDeletionState.OwnsEvents
  val running = state is AccountDeletionState.Running
  AlertDialog(
      // A deletion under way is not interrupted by a tap beside the dialog.
      onDismissRequest = { if (!running) onDismiss() },
      title = {
        Text(
            stringResource(
                if (owned != null) R.string.delete_account_events_title
                else R.string.delete_account_title
            )
        )
      },
      text = {
        when {
          owned != null ->
              Text(
                  pluralStringResource(R.plurals.delete_account_events, owned.count, owned.count),
                  modifier = Modifier.testTag(DeleteAccountDialogTestTags.ORGANIZED_EVENTS),
              )
          running -> Text(stringResource(R.string.finish_deletion_running))
          else ->
              Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.delete_account_deleted))
                Text(
                    stringResource(R.string.delete_account_kept),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    stringResource(R.string.delete_account_google),
                    style = MaterialTheme.typography.bodySmall,
                )
              }
        }
      },
      confirmButton = {
        TextButton(
            onClick = onConfirm,
            enabled = !running && owned == null,
            colors =
                ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.testTag(DeleteAccountDialogTestTags.CONFIRM),
        ) {
          Text(stringResource(R.string.delete_account_confirm), fontWeight = FontWeight.SemiBold)
        }
      },
      dismissButton = {
        TextButton(
            onClick = onDismiss,
            enabled = !running,
            modifier = Modifier.testTag(DeleteAccountDialogTestTags.CANCEL),
        ) {
          Text(
              stringResource(
                  if (owned != null) R.string.delete_account_close
                  else R.string.delete_account_cancel
              )
          )
        }
      },
      modifier = Modifier.testTag(DeleteAccountDialogTestTags.DIALOG),
  )
}
