// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.authentication

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.user.UserMode

/**
 * Asks a new user to confirm [mode] before their profile is created with it, reminding them that
 * Settings changes it later. Stateless: [onConfirm] and [onDismiss] only report the choice.
 */
@Composable
fun ModeConfirmationDialog(mode: UserMode, onConfirm: () -> Unit, onDismiss: () -> Unit) {
  AlertDialog(
      onDismissRequest = onDismiss,
      title = {
        Text(
            stringResource(
                when (mode) {
                  UserMode.VOLUNTEER -> R.string.choose_mode_confirm_volunteer_title
                  UserMode.ORGANIZER -> R.string.choose_mode_confirm_organizer_title
                }
            )
        )
      },
      text = { CanBeChangedNote() },
      confirmButton = {
        TextButton(onClick = onConfirm, modifier = Modifier.testTag(ChooseModeTestTags.CONFIRM)) {
          Text(stringResource(R.string.choose_mode_confirm))
        }
      },
      dismissButton = {
        TextButton(onClick = onDismiss, modifier = Modifier.testTag(ChooseModeTestTags.CANCEL)) {
          Text(stringResource(R.string.choose_mode_cancel))
        }
      },
      modifier = Modifier.testTag(ChooseModeTestTags.CONFIRM_DIALOG),
  )
}

/** Says the mode is not final: Settings changes it any time. */
@Composable
private fun CanBeChangedNote() {
  val colors = MaterialTheme.colorScheme
  Row(
      modifier =
          Modifier.fillMaxWidth()
              .background(colors.surfaceVariant, RoundedCornerShape(8.dp))
              .padding(horizontal = 12.dp, vertical = 10.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
        Icons.Filled.ChatBubble,
        contentDescription = null,
        tint = colors.onSurfaceVariant,
        modifier = Modifier.size(16.dp),
    )
    Text(
        stringResource(R.string.choose_mode_confirm_can_change),
        color = colors.onSurfaceVariant,
        fontSize = 12.sp,
    )
  }
}
