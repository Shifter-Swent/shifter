// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.swent.shifter.R
import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.ShownRefusal
import com.swent.shifter.model.WriteKind

/** The test tags of [RefusedWriteSnackbar]. */
object RefusedWriteSnackbarTestTags {
  const val SNACKBAR = "refusedWriteSnackbar"
}

/**
 * Tells the user that the backend refused a change the app had said was kept on the phone (#1058),
 * naming what was not saved when it can. Stateless: it shows [refusal], if any, until the user
 * dismisses it or it times out, then calls [onDismiss] with it, and shows the next one it is given.
 */
@Composable
fun RefusedWriteSnackbar(
    refusal: ShownRefusal?,
    onDismiss: (ShownRefusal) -> Unit,
    modifier: Modifier = Modifier,
) {
  val hostState = remember { SnackbarHostState() }
  val message = refusal?.let { refusedWriteMessage(it.write) }
  val action = stringResource(R.string.refused_write_dismiss)
  val dismiss by rememberUpdatedState(onDismiss)
  // Restarted for each refusal: one taken away, by a sign-out say, cancels its message.
  LaunchedEffect(refusal) {
    if (refusal != null && message != null) {
      // Long, as it comes when the user does not expect it, maybe minutes after the change.
      hostState.showSnackbar(message, actionLabel = action, duration = SnackbarDuration.Long)
      dismiss(refusal)
    }
  }
  SnackbarHost(hostState, modifier.testTag(RefusedWriteSnackbarTestTags.SNACKBAR))
}

/** The message telling that [write] was refused, with its label when there is one. */
@Composable
private fun refusedWriteMessage(write: RefusedWrite): String {
  val named = write.label?.let { label -> write.kind.namedMessage()?.let { label to it } }
  return if (named != null) stringResource(named.second, named.first)
  else stringResource(write.kind.unnamedMessage())
}

/** The message naming what was refused, or null when [WriteKind] never has a label. */
@StringRes
private fun WriteKind.namedMessage(): Int? =
    when (this) {
      WriteKind.MISSION_CREATED -> R.string.refused_write_mission_created
      WriteKind.TEAM_CREATED -> R.string.refused_write_team_created
      WriteKind.TEAM_UPDATED -> R.string.refused_write_team_updated
      WriteKind.MANUAL_CHECK_IN -> R.string.refused_write_manual_check_in
      WriteKind.MISSION_COMPLETED,
      WriteKind.SLOT_CLOSED,
      WriteKind.USER_BLOCKED,
      WriteKind.USER_UNBLOCKED,
      WriteKind.MESSAGE_REPORTED,
      WriteKind.REPORTS_HANDLED,
      WriteKind.MESSAGE_REMOVED,
      WriteKind.SELF_CHECK_IN -> null
    }

/** The message telling what was refused without naming it. */
@StringRes
private fun WriteKind.unnamedMessage(): Int =
    when (this) {
      WriteKind.MISSION_CREATED -> R.string.refused_write_mission_created_unnamed
      WriteKind.MISSION_COMPLETED -> R.string.refused_write_mission_completed
      WriteKind.TEAM_CREATED -> R.string.refused_write_team_created_unnamed
      WriteKind.TEAM_UPDATED -> R.string.refused_write_team_updated_unnamed
      WriteKind.SLOT_CLOSED -> R.string.refused_write_slot_closed
      WriteKind.MANUAL_CHECK_IN -> R.string.refused_write_manual_check_in_unnamed
      WriteKind.USER_BLOCKED -> R.string.refused_write_user_blocked
      WriteKind.USER_UNBLOCKED -> R.string.refused_write_user_unblocked
      WriteKind.MESSAGE_REPORTED -> R.string.refused_write_message_reported
      WriteKind.REPORTS_HANDLED -> R.string.refused_write_reports_handled
      WriteKind.MESSAGE_REMOVED -> R.string.refused_write_message_removed
      WriteKind.SELF_CHECK_IN -> R.string.refused_write_self_check_in
    }
