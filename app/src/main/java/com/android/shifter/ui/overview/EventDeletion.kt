// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.overview

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.ShifterLoadingIndicatorDefaults
import com.swent.shifter.ui.theme.shifterColors

/** The opacity Material gives to the content of a disabled control. */
private const val DISABLED_ALPHA = 0.38f

/** The test tags of the dialogs of an event's deletion. */
object DeleteEventDialogTestTags {
  /** The confirmation, also shown while the event is being deleted. */
  const val DIALOG = "DeleteEventDialog"
  /** The failure that deleted nothing, with Try again and Cancel. */
  const val FAILED_DIALOG = "DeleteEventFailedDialog"
  /** "Yes, delete it", then "Try again" in the failure dialog. */
  const val CONFIRM_BUTTON = "DeleteEventDialogConfirmButton"
  /** "No, keep it", then "Cancel" in the failure dialog. */
  const val CANCEL_BUTTON = "DeleteEventDialogCancelButton"
  /** Says that deleting needs a connection, in the confirmation, while the phone is offline. */
  const val OFFLINE_MESSAGE = "DeleteEventDialogOfflineMessage"
  /** Says that the deletion takes longer than expected, while it is being deleted. */
  const val SLOW_MESSAGE = "DeleteEventDialogSlowMessage"
  /** "Back to my events", in place of "No, keep it" once the deletion is slow. */
  const val LEAVE_BUTTON = "DeleteEventDialogLeaveButton"
}

/**
 * Whether the deletion did not finish, so that only finishing it is left to the organizer: the
 * Overview gives way to the page that finishes it, the top bar drops its menu, and the bottom bar
 * goes, so that no other tab of the event can be opened.
 */
val EventDeletion.isUnfinished: Boolean
  get() =
      this == EventDeletion.UNFINISHED ||
          this == EventDeletion.FINISHING ||
          this == EventDeletion.STILL_UNFINISHED

/**
 * Whether the Overview, its dialogs and the top bar's menu are gone: the deletion did not finish,
 * or it is done and the app leaves the event, whose screen stays drawn during the exit animation.
 */
val EventDeletion.hidesTheOverview: Boolean
  get() = isUnfinished || this == EventDeletion.DELETED

/**
 * The "⋮" menu of the top bar, with "Delete the event". Stateless but for its own open state:
 * [onDelete] only reports the choice, and the confirmation is up to the screen. The bar draws its
 * bubble, so the icon takes the bubble's content color, like the back button's.
 */
@Composable
fun DeleteEventMenu(onDelete: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  var expanded by remember { mutableStateOf(false) }
  // The menu opens under the button, so both share a box.
  Box {
    IconButton(
        onClick = { expanded = true },
        modifier = Modifier.testTag(OrganizerOverviewScreenTestTags.MENU_BUTTON),
    ) {
      Icon(
          imageVector = Icons.Filled.MoreVert,
          contentDescription = stringResource(R.string.event_deletion_menu),
      )
    }
    // The surface, border and shadow of the bubbles, as in the Figma.
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = { expanded = false },
        shape = MaterialTheme.shapes.medium,
        containerColor = colors.surfaceContainer,
        tonalElevation = 0.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, colors.outline),
    ) {
      DropdownMenuItem(
          text = { Text(stringResource(R.string.event_deletion_menu_delete)) },
          onClick = {
            expanded = false
            onDelete()
          },
          leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
          colors =
              MenuDefaults.itemColors(textColor = colors.error, leadingIconColor = colors.error),
          modifier = Modifier.testTag(OrganizerOverviewScreenTestTags.DELETE_EVENT_ITEM),
      )
    }
  }
}

/**
 * The dialog of the deletion of the event [eventTitle], for the states [EventDeletion.CONFIRMING]
 * and [EventDeletion.DELETING] (the confirmation, which cannot be closed once confirmed) and
 * [EventDeletion.NOT_DELETED] (nothing was deleted: try again or cancel). It draws nothing in the
 * other states.
 *
 * @param slow whether the deletion lasts longer than expected: the dialog says it goes on in the
 *   background and offers [onLeave] in place of "No, keep it", which is disabled meanwhile.
 * @param offline whether the phone is offline: the confirmation says that deleting needs a
 *   connection and disables "Yes, delete it".
 * @param onConfirm called by "Yes, delete it" and by "Try again".
 * @param onKeep called by "No, keep it", by "Cancel", and when the dialog is dismissed.
 * @param onLeave called by "Back to my events", which leaves the deletion running.
 * @param membersWillBeTold whether the confirmation adds that the members will see the event was
 *   deleted (#802), which an event that is over does not leave them.
 */
@Composable
fun DeleteEventDialog(
    eventTitle: String,
    deletion: EventDeletion,
    slow: Boolean,
    offline: Boolean,
    onConfirm: () -> Unit,
    onKeep: () -> Unit,
    onLeave: () -> Unit,
    membersWillBeTold: Boolean = false,
) {
  when (deletion) {
    EventDeletion.CONFIRMING,
    EventDeletion.DELETING ->
        ConfirmDeletionDialog(
            eventTitle,
            deleting = deletion == EventDeletion.DELETING,
            slow = slow,
            offline = offline,
            membersWillBeTold = membersWillBeTold,
            onConfirm,
            onKeep,
            onLeave,
        )
    EventDeletion.NOT_DELETED -> DeletionFailedDialog(onConfirm, onKeep)
    else -> Unit
  }
}

@Composable
private fun ConfirmDeletionDialog(
    eventTitle: String,
    deleting: Boolean,
    slow: Boolean,
    offline: Boolean,
    membersWillBeTold: Boolean,
    onConfirm: () -> Unit,
    onKeep: () -> Unit,
    onLeave: () -> Unit,
) {
  AlertDialog(
      // Once confirmed, the deletion cannot be called off: neither back nor a tap outside closes
      // the dialog until it ends.
      onDismissRequest = { if (!deleting) onKeep() },
      icon = {
        Icon(
            Icons.Filled.Warning,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
        )
      },
      title = { Text(stringResource(R.string.event_deletion_confirm_title, eventTitle)) },
      text = { ConfirmationText(deleting, slow, offline, membersWillBeTold) },
      confirmButton = {
        DestructiveButton(
            text = stringResource(R.string.event_deletion_confirm),
            onClick = onConfirm,
            enabled = !deleting && !offline,
        )
      },
      dismissButton = {
        if (deleting && slow) {
          LeaveButton(onLeave, DeleteEventDialogTestTags.LEAVE_BUTTON)
        } else {
          KeepButton(
              text = stringResource(R.string.event_deletion_keep),
              onClick = onKeep,
              enabled = !deleting,
          )
        }
      },
      modifier = Modifier.testTag(DeleteEventDialogTestTags.DIALOG),
  )
}

/**
 * What goes with the event, then what the members will see when [membersWillBeTold], with its
 * "can't be undone" in bold; "Deleting…" once confirmed, then that it takes longer than expected;
 * before, that deleting needs a connection while offline.
 */
@Composable
private fun ConfirmationText(
    deleting: Boolean,
    slow: Boolean,
    offline: Boolean,
    membersWillBeTold: Boolean,
) {
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(
        buildAnnotatedString {
          append(stringResource(R.string.event_deletion_confirm_message))
          append(" ")
          if (membersWillBeTold) {
            append(stringResource(R.string.event_deletion_confirm_members_told))
            append(" ")
          }
          withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
            append(stringResource(R.string.event_deletion_confirm_irreversible))
          }
        }
    )
    if (deleting) {
      Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        // The text next to it says what runs, and is what screen readers announce.
        ShifterLoadingIndicator(
            contentDescription = null,
            size = ShifterLoadingIndicatorDefaults.SmallSize,
        )
        // Said by screen readers as it appears, as the focus stays on the disabled button.
        Text(
            stringResource(R.string.event_deletion_deleting),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
      }
      if (slow) SlowDeletionMessage(Modifier.testTag(DeleteEventDialogTestTags.SLOW_MESSAGE))
    } else if (offline) {
      Text(
          stringResource(R.string.event_deletion_needs_connection),
          color = MaterialTheme.colorScheme.error,
          // Said by screen readers as it appears, as the focus stays on the dialog's title.
          modifier =
              Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                  .testTag(DeleteEventDialogTestTags.OFFLINE_MESSAGE),
      )
    }
  }
}

/** Says that a deletion takes longer than expected, and goes on if the organizer leaves. */
@Composable
private fun SlowDeletionMessage(
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
) {
  Text(
      stringResource(R.string.event_deletion_slow),
      style = MaterialTheme.typography.bodyMedium,
      color = color,
      textAlign = textAlign,
      // Said by screen readers as it appears, as the focus stays on the disabled button.
      modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
  )
}

/** The button that leaves a slow deletion running and goes back to the organizer's events. */
@Composable
private fun LeaveButton(onClick: () -> Unit, testTag: String) {
  TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp).testTag(testTag)) {
    Text(stringResource(R.string.event_deletion_leave))
  }
}

@Composable
private fun DeletionFailedDialog(onTryAgain: () -> Unit, onCancel: () -> Unit) {
  AlertDialog(
      onDismissRequest = onCancel,
      title = { Text(stringResource(R.string.event_deletion_failed_title)) },
      text = { Text(stringResource(R.string.event_deletion_failed_message)) },
      confirmButton = {
        DestructiveButton(
            text = stringResource(R.string.retry),
            onClick = onTryAgain,
        )
      },
      dismissButton = {
        KeepButton(text = stringResource(R.string.dialog_cancel), onClick = onCancel)
      },
      modifier = Modifier.testTag(DeleteEventDialogTestTags.FAILED_DIALOG),
  )
}

/** The filled button of a deletion, in the error colors. */
@Composable
private fun DestructiveButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
  Button(
      onClick = onClick,
      enabled = enabled,
      colors =
          ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.error,
              contentColor = MaterialTheme.colorScheme.onError,
          ),
      modifier = Modifier.heightIn(min = 48.dp).testTag(DeleteEventDialogTestTags.CONFIRM_BUTTON),
  ) {
    Text(text, fontWeight = FontWeight.SemiBold)
  }
}

/** The button that leaves the event as it is. */
@Composable
private fun KeepButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
  TextButton(
      onClick = onClick,
      enabled = enabled,
      modifier = Modifier.heightIn(min = 48.dp).testTag(DeleteEventDialogTestTags.CANCEL_BUTTON),
  ) {
    Text(text)
  }
}

/**
 * Replaces the Overview of an event whose deletion did not finish: part of it may be gone, so the
 * only action left is to finish deleting it. While [EventDeletion.FINISHING] the button is disabled
 * with a spinner, and once [slow] a line says it takes longer than expected, with [onLeave] to go
 * back to the events and leave it running; after [EventDeletion.STILL_UNFINISHED] a line says it
 * failed again. Until the connection is known to work ([canFinish]) the button is disabled, so
 * there is never a try in vain: a line says that the connection is being checked, or, once
 * [offline], that finishing needs one, with [onLeave] as there is nothing to wait for. The lines
 * below the button keep their room whatever they say, so that nothing on the page jumps.
 */
@Composable
fun DeletionUnfinishedPage(
    deletion: EventDeletion,
    slow: Boolean,
    canFinish: Boolean,
    offline: Boolean,
    onFinish: () -> Unit,
    onLeave: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val finishing = deletion == EventDeletion.FINISHING
  val blocked = !canFinish && !finishing
  Column(
      modifier =
          Modifier.fillMaxSize()
              .verticalScroll(rememberScrollState())
              .padding(horizontal = 24.dp, vertical = 32.dp)
              .testTag(OrganizerOverviewScreenTestTags.DELETION_UNFINISHED),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
  ) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(72.dp).background(colors.errorContainer, CircleShape),
    ) {
      Icon(
          Icons.Outlined.Delete,
          contentDescription = null,
          tint = colors.onErrorContainer,
          modifier = Modifier.size(32.dp),
      )
    }
    Text(
        text = stringResource(R.string.event_deletion_unfinished_title),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = colors.onSurface,
        textAlign = TextAlign.Center,
    )
    Text(
        text = stringResource(R.string.event_deletion_unfinished_message),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.shifterColors.mutedText,
        textAlign = TextAlign.Center,
    )
    if (deletion == EventDeletion.STILL_UNFINISHED) {
      Text(
          text = stringResource(R.string.event_deletion_still_unfinished),
          style = MaterialTheme.typography.bodySmall,
          color = colors.error,
          textAlign = TextAlign.Center,
          // Said by screen readers as it appears, as the button is where the organizer's focus is.
          modifier =
              Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                  .testTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_ERROR),
      )
    }
    FinishDeletionButton(finishing, blocked, onFinish)
    val leavable = (finishing && slow) || (blocked && offline)
    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
      when {
        finishing && slow ->
            SlowDeletionMessage(
                Modifier.testTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_SLOW),
                color = MaterialTheme.shifterColors.mutedText,
                textAlign = TextAlign.Center,
            )
        blocked -> FinishStatusMessage(needsConnection = offline)
      }
    }
    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
      if (leavable) {
        LeaveButton(onLeave, OrganizerOverviewScreenTestTags.FINISH_DELETION_LEAVE_BUTTON)
      }
    }
  }
}

/**
 * Says why the button is disabled: that the connection is being checked, or, in the error color,
 * that finishing needs one.
 */
@Composable
private fun FinishStatusMessage(needsConnection: Boolean) {
  Text(
      text =
          stringResource(
              if (needsConnection) R.string.event_deletion_finish_needs_connection
              else R.string.event_deletion_finish_checking
          ),
      style = MaterialTheme.typography.bodySmall,
      color =
          if (needsConnection) MaterialTheme.colorScheme.error
          else MaterialTheme.shifterColors.mutedText,
      textAlign = TextAlign.Center,
      // Said by screen readers as it appears, as the button is where the organizer's focus is.
      modifier =
          Modifier.semantics { liveRegion = LiveRegionMode.Polite }
              .testTag(
                  if (needsConnection) OrganizerOverviewScreenTestTags.FINISH_DELETION_OFFLINE
                  else OrganizerOverviewScreenTestTags.FINISH_DELETION_CHECKING
              ),
  )
}

@Composable
private fun FinishDeletionButton(finishing: Boolean, blocked: Boolean, onClick: () -> Unit) {
  val error = MaterialTheme.colorScheme.error
  // Finishing keeps the button's color, as the spinner says it works; blocked, it looks disabled.
  val shown = if (blocked) error.copy(alpha = DISABLED_ALPHA) else error
  OutlinedButton(
      onClick = onClick,
      enabled = !finishing && !blocked,
      colors =
          ButtonDefaults.outlinedButtonColors(contentColor = error, disabledContentColor = shown),
      border = BorderStroke(1.dp, shown),
      modifier =
          Modifier.heightIn(min = 48.dp)
              .testTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_BUTTON),
  ) {
    if (finishing) {
      // The button's text already says the deletion is being finished.
      ShifterLoadingIndicator(
          contentDescription = null,
          size = ShifterLoadingIndicatorDefaults.SmallSize,
          color = error,
      )
    }
    Text(
        text =
            stringResource(
                if (finishing) R.string.event_deletion_finishing else R.string.event_deletion_finish
            ),
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = if (finishing) 8.dp else 0.dp),
    )
  }
}
