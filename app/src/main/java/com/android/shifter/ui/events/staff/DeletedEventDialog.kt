// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events.staff

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swent.shifter.R

object DeletedEventDialogTestTags {
  const val DIALOG = "DeletedEventDialog"
  const val REMOVE_BUTTON = "DeletedEventDialogRemoveButton"
  const val CLOSE_BUTTON = "DeletedEventDialogCloseButton"
}

/**
 * Tells the user that the organizer deleted the event [eventTitle], so there is nothing to open
 * (#802), and offers to remove its card from My events. Stateless: [onRemove] and [onDismiss] only
 * report the choice.
 */
@Composable
fun DeletedEventDialog(eventTitle: String, onRemove: () -> Unit, onDismiss: () -> Unit) {
  AlertDialog(
      onDismissRequest = onDismiss,
      title = { Text(stringResource(R.string.my_events_deleted_dialog_title, eventTitle)) },
      text = { Text(stringResource(R.string.my_events_deleted_dialog_message)) },
      confirmButton = {
        TextButton(
            onClick = onRemove,
            modifier =
                Modifier.heightIn(min = 48.dp).testTag(DeletedEventDialogTestTags.REMOVE_BUTTON),
        ) {
          Text(
              stringResource(R.string.my_events_deleted_dialog_remove),
              fontWeight = FontWeight.SemiBold,
          )
        }
      },
      dismissButton = {
        TextButton(
            onClick = onDismiss,
            modifier =
                Modifier.heightIn(min = 48.dp).testTag(DeletedEventDialogTestTags.CLOSE_BUTTON),
        ) {
          Text(stringResource(R.string.my_events_deleted_dialog_close))
        }
      },
      modifier = Modifier.testTag(DeletedEventDialogTestTags.DIALOG),
  )
}
