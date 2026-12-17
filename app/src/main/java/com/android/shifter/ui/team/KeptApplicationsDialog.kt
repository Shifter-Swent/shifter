// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.team

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.swent.shifter.R

object KeptApplicationsDialogTestTags {
  const val DIALOG = "KeptApplicationsDialog"
  const val OK_BUTTON = "KeptApplicationsDialogOkButton"
}

/**
 * Tells the organizer, right after a team's deletion, that its pending applications were kept
 * without a team (#581). Stateless: [onDismiss] only reports that it was seen.
 */
@Composable
fun KeptApplicationsDialog(kept: KeptApplications, onDismiss: () -> Unit) {
  AlertDialog(
      onDismissRequest = onDismiss,
      title = { Text(stringResource(R.string.team_setup_kept_applications_title)) },
      text = {
        Text(
            pluralStringResource(
                R.plurals.team_setup_kept_applications_message,
                kept.count,
                kept.count,
                kept.teamName,
            )
        )
      },
      confirmButton = {
        TextButton(
            onClick = onDismiss,
            modifier = Modifier.testTag(KeptApplicationsDialogTestTags.OK_BUTTON),
        ) {
          Text(
              stringResource(R.string.team_setup_kept_applications_ok),
              fontWeight = FontWeight.SemiBold,
          )
        }
      },
      modifier = Modifier.testTag(KeptApplicationsDialogTestTags.DIALOG),
  )
}
