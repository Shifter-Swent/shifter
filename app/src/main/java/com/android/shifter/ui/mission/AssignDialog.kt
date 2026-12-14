// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.mission

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.model.mission.MissionOverlapException
import com.swent.shifter.model.mission.MissionRepositoryException
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.ShifterLoadingIndicatorDefaults

/** Test tags of [AssignDialog], the same on every screen that shows it. */
object AssignDialogTestTags {
  const val DIALOG = "AssignDialog"
  const val SAVE = "AssignDialogSave"
  const val CANCEL = "AssignDialogCancel"
  const val ERROR = "AssignDialogError"
  const val OVER_LIMIT = "AssignDialogOverLimit"
  const val OUTSIDE_SHIFTS = "AssignDialogOutsideShifts"
  const val SAVING = "AssignDialogSaving"
}

/**
 * Who is being picked for the mission [missionId], while the dialog is open.
 *
 * @property title the dialog's title.
 * @property limit the most people that can be picked; the caller decides what it counts.
 * @property isSaving whether the picked people are being saved.
 * @property saveFailed whether saving them failed; the selection is kept to try again.
 * @property saveNeedsConnection whether that failure came from the backend being out of reach. It
 *   depends on who saves: the Organizer Overview's save is kept on the phone offline when the phone
 *   holds the mission, and the event too when someone is told of it, so it needs a connection only
 *   when one of them is missing (#1077); the Auto-schedule's save, a transaction, always needs one.
 *   Read only with [saveFailed].
 * @property busyWith the title of the mission someone picked already holds at the same time, when
 *   that refused the save (#784), or null. Read only with [saveFailed].
 * @property busyName the name of the person picked who holds [busyWith], so the organizer knows
 *   whom to unpick; null when it is unknown, e.g. a candidate without a name. Read only with
 *   [busyWith].
 * @property outsideShiftsRefused whether a save was refused as someone newly picked is outside
 *   their shifts, e.g. once the mission moved while the dialog was open.
 */
data class AssignState(
    val missionId: String,
    val title: String,
    val limit: Int,
    val selection: AssigneeSelection,
    val isSaving: Boolean = false,
    val saveFailed: Boolean = false,
    val saveNeedsConnection: Boolean = false,
    val busyWith: String? = null,
    val busyName: String? = null,
    val outsideShiftsRefused: Boolean = false,
) {
  /**
   * Whether more people are picked than [limit], e.g. after the limit was lowered while they were
   * picked: nothing can be saved until some are unpicked. Derived rather than stored, so it holds
   * until the selection fits, however many are unpicked.
   */
  val overLimit: Boolean
    get() = selection.selectedIds.size > limit

  /**
   * This state once saving failed with [cause]: the selection is kept to try again, and the dialog
   * says when it was for want of a connection, or who is busy elsewhere and where.
   */
  fun failedSaving(cause: Exception): AssignState {
    val overlap = cause as? MissionOverlapException
    return copy(
        isSaving = false,
        saveFailed = true,
        saveNeedsConnection = cause is MissionRepositoryException.Unavailable,
        busyWith = overlap?.conflictingMission?.title,
        busyName = selection.candidates.firstOrNull { it.id == overlap?.busyUserId }?.name,
    )
  }
}

/**
 * Picks people for the mission of [assigning]; nothing is saved until Save.
 *
 * Stateless: it shows [assigning] and reports each tap on a candidate through [onToggle], with the
 * candidate's id, a retry of the candidates through [onRetry], Save through [onSave], and Cancel,
 * Back or a tap outside through [onDismiss]. While it saves, none of these closes it and no
 * candidate can be tapped, and Save shows a loading indicator in place of its label, so the tap is
 * seen to be acted on (#1077).
 */
@Composable
internal fun AssignDialog(
    assigning: AssignState,
    onToggle: (String) -> Unit,
    onRetry: () -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
  AlertDialog(
      // A save cannot be taken back: the dialog stays open until it ends.
      onDismissRequest = { if (!assigning.isSaving) onDismiss() },
      modifier = Modifier.testTag(AssignDialogTestTags.DIALOG),
      title = { Text(assigning.title) },
      text = {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          AssigneePicker(
              selection = assigning.selection,
              limit = assigning.limit,
              enabled = !assigning.isSaving,
              onToggle = onToggle,
              onRetry = onRetry,
          )
          // Shown as long as too many are picked, not only after the refused save, so it does not
          // vanish while Save stays off.
          if (assigning.overLimit) {
            Text(
                text =
                    pluralStringResource(
                        R.plurals.assign_dialog_over_limit,
                        assigning.limit,
                        assigning.limit,
                    ),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(AssignDialogTestTags.OVER_LIMIT),
            )
          }
          if (assigning.outsideShiftsRefused) {
            Text(
                text = stringResource(R.string.assign_dialog_outside_shifts),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(AssignDialogTestTags.OUTSIDE_SHIFTS),
            )
          }
          if (assigning.saveFailed) {
            Text(
                text = saveErrorText(assigning),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(AssignDialogTestTags.ERROR),
            )
          }
        }
      },
      confirmButton = {
        TextButton(
            onClick = onSave,
            // Saving before the candidates are loaded could not show who is picked, and too many
            // picked would be refused again.
            enabled =
                !assigning.isSaving &&
                    !assigning.selection.isLoading &&
                    !assigning.selection.loadFailed &&
                    !assigning.overLimit,
            modifier = Modifier.testTag(AssignDialogTestTags.SAVE),
        ) {
          // The theme's primary rather than the button's content color, which is faded while it is
          // disabled.
          if (assigning.isSaving) {
            ShifterLoadingIndicator(
                modifier = Modifier.testTag(AssignDialogTestTags.SAVING),
                contentDescription = stringResource(R.string.assign_dialog_saving),
                size = ShifterLoadingIndicatorDefaults.SmallSize,
            )
          } else {
            Text(stringResource(R.string.assign_dialog_save))
          }
        }
      },
      dismissButton = {
        TextButton(
            onClick = onDismiss,
            enabled = !assigning.isSaving,
            modifier = Modifier.testTag(AssignDialogTestTags.CANCEL),
        ) {
          Text(stringResource(R.string.assign_dialog_cancel))
        }
      },
  )
}

/** Why saving [assigning] failed, naming who is busy and where when it is known (#784). */
@Composable
private fun saveErrorText(assigning: AssignState): String {
  val busyWith = assigning.busyWith
  val busyName = assigning.busyName
  return when {
    busyWith != null && busyName != null ->
        stringResource(R.string.assign_dialog_busy_named, busyName, busyWith)
    busyWith != null -> stringResource(R.string.assign_dialog_busy, busyWith)
    assigning.saveNeedsConnection -> stringResource(R.string.assign_dialog_needs_connection)
    else -> stringResource(R.string.assign_dialog_failed)
  }
}
