// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events.staff

import androidx.annotation.StringRes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.swent.shifter.R
import com.swent.shifter.ui.events.WithdrawConsequence

object WithdrawDialogTestTags {
  const val DIALOG = "WithdrawDialog"
  const val CONFIRM_BUTTON = "WithdrawDialogConfirmButton"
  const val CANCEL_BUTTON = "WithdrawDialogCancelButton"
}

/**
 * Asks the user to confirm their withdrawal from the event [eventTitle], saying what it does:
 * [consequence] (#796). Stateless: [onConfirm] and [onDismiss] only report the choice.
 */
@Composable
fun WithdrawDialog(
    eventTitle: String,
    consequence: WithdrawConsequence,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
  AlertDialog(
      onDismissRequest = onDismiss,
      title = { Text(stringResource(R.string.my_events_withdraw_dialog_title, eventTitle)) },
      text = {
        // A manager reads what any volunteer does, then what it leaves their team with.
        val note =
            if (consequence == WithdrawConsequence.LEAVE_AS_MANAGER) {
              "\n\n" + stringResource(R.string.my_events_withdraw_dialog_manager_note)
            } else ""
        Text(stringResource(consequence.message) + note)
      },
      confirmButton = {
        TextButton(
            onClick = onConfirm,
            colors =
                ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.testTag(WithdrawDialogTestTags.CONFIRM_BUTTON),
        ) {
          Text(stringResource(R.string.my_events_action_withdraw), fontWeight = FontWeight.SemiBold)
        }
      },
      dismissButton = {
        TextButton(
            onClick = onDismiss,
            modifier = Modifier.testTag(WithdrawDialogTestTags.CANCEL_BUTTON),
        ) {
          Text(stringResource(R.string.dialog_cancel))
        }
      },
      modifier = Modifier.testTag(WithdrawDialogTestTags.DIALOG),
  )
}

/** The text that tells the user what their withdrawal does. */
@get:StringRes
private val WithdrawConsequence.message: Int
  get() =
      when (this) {
        WithdrawConsequence.CANCEL_APPLICATION -> R.string.my_events_withdraw_dialog_pending
        WithdrawConsequence.LEAVE,
        WithdrawConsequence.LEAVE_AS_MANAGER -> R.string.my_events_withdraw_dialog_accepted
      }
