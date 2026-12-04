// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.report.ReportReason
import com.swent.shifter.model.report.ReportRules
import com.swent.shifter.model.time.formatTime
import com.swent.shifter.ui.theme.shifterColors
import java.time.ZoneId

object MessageActionsTestTags {
  const val SHEET = "messageActionsSheet"
  const val REPORT = "messageActionsReport"
  const val BLOCK = "messageActionsBlock"
}

object ReportDialogTestTags {
  const val DIALOG = "reportDialog"
  const val DETAILS = "reportDialogDetails"
  const val CANCEL = "reportDialogCancel"
  const val SEND = "reportDialogSend"
  const val ERROR = "reportDialogError"

  fun reason(reason: ReportReason) = "reportDialogReason_${reason.name}"
}

object BlockDialogTestTags {
  const val DIALOG = "blockDialog"
  const val CANCEL = "blockDialogCancel"
  const val CONFIRM = "blockDialogConfirm"
  const val ERROR = "blockDialogError"
}

/**
 * What the user does with someone else's message, and with the Snackbar that follows, reported to
 * the ViewModel.
 *
 * @property onOpen called with the id of the message long-pressed.
 * @property onDismiss called when the actions, or the confirmation, are closed without acting.
 * @property onAskToReport called when the user chooses to report the message.
 * @property onReportReasonChange called with the reason the user chooses for the report.
 * @property onReportDetailsChange called with the details the user types for the report.
 * @property onSendReport called when the user sends the report.
 * @property onAskToBlock called when the user chooses to block the sender.
 * @property onBlock called when the user confirms the block.
 * @property onUnblock called with the id of the person just blocked, when the user undoes it.
 * @property onNoticeShown called with a notice once its Snackbar is gone.
 */
class MessageActionCallbacks(
    val onOpen: (messageId: String) -> Unit = {},
    val onDismiss: () -> Unit = {},
    val onAskToReport: () -> Unit = {},
    val onReportReasonChange: (ReportReason) -> Unit = {},
    val onReportDetailsChange: (String) -> Unit = {},
    val onSendReport: () -> Unit = {},
    val onAskToBlock: () -> Unit = {},
    val onBlock: () -> Unit = {},
    val onUnblock: (userId: String) -> Unit = {},
    val onNoticeShown: (ChatNotice) -> Unit = {},
)

/**
 * The sheet of the actions on a message, or what follows the one chosen: the report to write, or
 * the block to confirm.
 *
 * @param eventName the name of the event, whose organizer reviews the reports.
 */
@Composable
internal fun MessageActionOverlay(
    action: MessageAction,
    channelName: String?,
    eventName: String,
    zone: ZoneId,
    callbacks: MessageActionCallbacks,
) {
  when (action) {
    is MessageAction.Menu -> MessageActionsSheet(action.message, channelName, zone, callbacks)
    is MessageAction.Report -> ReportDialog(action, channelName, eventName, zone, callbacks)
    is MessageAction.ConfirmBlock ->
        BlockDialog(
            senderName(action.message),
            failed = action.failed,
            onConfirm = callbacks.onBlock,
            onDismiss = callbacks.onDismiss,
        )
  }
}

/**
 * Figma "Message actions sheet": the message quoted with its sender, channel and time, then what
 * the user can do with it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageActionsSheet(
    message: ChatMessageItem,
    channelName: String?,
    zone: ZoneId,
    callbacks: MessageActionCallbacks,
) {
  val name = senderName(message)
  ModalBottomSheet(
      onDismissRequest = callbacks.onDismiss,
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
      containerColor = MaterialTheme.colorScheme.surfaceContainer,
      modifier = Modifier.testTag(MessageActionsTestTags.SHEET),
  ) {
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      QuotedMessage(message, name, channelName, zone)
      ActionRow(
          icon = Icons.Outlined.Flag,
          title = stringResource(R.string.chat_report_message),
          explanation = stringResource(R.string.chat_report_message_explanation, name),
          onClick = callbacks.onAskToReport,
          modifier = Modifier.testTag(MessageActionsTestTags.REPORT),
      )
      ActionRow(
          icon = Icons.Outlined.Block,
          title = stringResource(R.string.chat_block_sender, name),
          explanation = stringResource(R.string.chat_block_sender_explanation),
          onClick = callbacks.onAskToBlock,
          modifier = Modifier.testTag(MessageActionsTestTags.BLOCK),
          destructive = true,
      )
    }
  }
}

/** The message the actions are about: "Maya · Bar · 14:02" above its first lines. */
@Composable
private fun QuotedMessage(
    message: ChatMessageItem,
    name: String,
    channelName: String?,
    zone: ZoneId,
) {
  val time = message.sentAt?.atZone(zone)?.toLocalTime()?.formatTime()
  Column(
      modifier =
          Modifier.fillMaxWidth()
              .padding(bottom = 6.dp)
              .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
              .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(
        listOfNotNull(name, channelName, time).joinToString(" · "),
        color = MaterialTheme.shifterColors.mutedText,
        style = MaterialTheme.typography.labelSmall,
    )
    Text(
        message.text,
        color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
  }
}

/**
 * Figma "Action": an icon on a tile, then what the action does and what follows from it. A
 * [destructive] action is in the error colors.
 */
@Composable
private fun ActionRow(
    icon: ImageVector,
    title: String,
    explanation: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
) {
  val colors = MaterialTheme.colorScheme
  val tile = if (destructive) colors.errorContainer else colors.outlineVariant
  val tint = if (destructive) colors.error else colors.onSurface
  Row(
      modifier =
          modifier
              .fillMaxWidth()
              .clickable(role = Role.Button, onClick = onClick)
              .padding(horizontal = 4.dp, vertical = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(14.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
        modifier = Modifier.size(40.dp).background(tile, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
      Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(title, color = tint, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
      Text(explanation, color = colors.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp)
    }
  }
}

/**
 * Figma "Report this message": the message quoted, the reasons to choose from, optional details and
 * who reviews the report, then Cancel or Send report, which waits for a reason. Details too long
 * are counted in the error color. When the report [failed][MessageAction.Report.failed], it says so
 * and Send report tries again.
 */
@Composable
private fun ReportDialog(
    report: MessageAction.Report,
    channelName: String?,
    eventName: String,
    zone: ZoneId,
    callbacks: MessageActionCallbacks,
) {
  val name = senderName(report.message)
  val colors = MaterialTheme.colorScheme
  AlertDialog(
      onDismissRequest = callbacks.onDismiss,
      title = { Text(stringResource(R.string.chat_report_title)) },
      text = {
        // Scrolls, so the details stay reachable above the keyboard while the buttons stay put.
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.verticalScroll(rememberScrollState()),
        ) {
          QuotedMessage(report.message, name, channelName, zone)
          Text(
              stringResource(R.string.chat_report_question),
              color = MaterialTheme.shifterColors.mutedText,
              style = MaterialTheme.typography.labelMedium,
          )
          ReportReasons(report.reason, callbacks.onReportReasonChange)
          OutlinedTextField(
              value = report.details,
              onValueChange = callbacks.onReportDetailsChange,
              placeholder = { Text(stringResource(R.string.chat_report_details)) },
              isError = !report.detailsFit,
              supportingText =
                  if (report.detailsFit) null
                  else {
                    {
                      Text(
                          stringResource(
                              R.string.chat_report_details_count,
                              report.details.trim().length,
                              ReportRules.MAX_DETAILS_LENGTH,
                          )
                      )
                    }
                  },
              minLines = 2,
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier.fillMaxWidth().testTag(ReportDialogTestTags.DETAILS),
          )
          Text(
              stringResource(R.string.chat_report_footnote, eventName, name),
              color = MaterialTheme.shifterColors.mutedText,
              style = MaterialTheme.typography.bodySmall,
          )
          if (report.failed) {
            Text(
                stringResource(R.string.chat_report_failed),
                color = colors.error,
                modifier = Modifier.testTag(ReportDialogTestTags.ERROR),
            )
          }
        }
      },
      confirmButton = {
        TextButton(
            onClick = callbacks.onSendReport,
            enabled = report.canSend,
            modifier = Modifier.testTag(ReportDialogTestTags.SEND),
        ) {
          Text(stringResource(R.string.chat_report_send), fontWeight = FontWeight.SemiBold)
        }
      },
      dismissButton = {
        TextButton(
            onClick = callbacks.onDismiss,
            modifier = Modifier.testTag(ReportDialogTestTags.CANCEL),
        ) {
          Text(stringResource(R.string.dialog_cancel))
        }
      },
      modifier = Modifier.testTag(ReportDialogTestTags.DIALOG),
  )
}

/** The reasons to report a message, in the order of [ReportReason], none chosen at first. */
@Composable
private fun ReportReasons(selected: ReportReason?, onSelect: (ReportReason) -> Unit) {
  Column(Modifier.selectableGroup()) {
    ReportReason.entries.forEach { reason ->
      Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier =
              Modifier.fillMaxWidth()
                  .clip(RoundedCornerShape(12.dp))
                  .selectable(
                      selected = reason == selected,
                      role = Role.RadioButton,
                      onClick = { onSelect(reason) },
                  )
                  .padding(vertical = 2.dp)
                  .testTag(ReportDialogTestTags.reason(reason)),
      ) {
        RadioButton(selected = reason == selected, onClick = null)
        Text(
            stringResource(reason.label),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 12.dp),
        )
      }
    }
  }
}

/** How [ReportReason] is named in the report dialog. */
private val ReportReason.label: Int
  get() =
      when (this) {
        ReportReason.HARASSMENT -> R.string.chat_report_reason_harassment
        ReportReason.HATE_SPEECH -> R.string.chat_report_reason_hate_speech
        ReportReason.SPAM -> R.string.chat_report_reason_spam
        ReportReason.ILLEGAL -> R.string.chat_report_reason_illegal
        ReportReason.OTHER -> R.string.chat_report_reason_other
      }

/**
 * Figma "Block Maya?": what blocking [name] does, then Cancel or Block. When the block [failed], it
 * says so and Block tries again.
 */
@Composable
private fun BlockDialog(
    name: String,
    failed: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
  AlertDialog(
      onDismissRequest = onDismiss,
      title = { Text(stringResource(R.string.chat_block_confirm_title, name)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(stringResource(R.string.chat_block_confirm_message))
          if (failed) {
            Text(
                stringResource(R.string.chat_block_failed, name),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag(BlockDialogTestTags.ERROR),
            )
          }
        }
      },
      confirmButton = {
        TextButton(
            onClick = onConfirm,
            colors =
                ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.testTag(BlockDialogTestTags.CONFIRM),
        ) {
          Text(stringResource(R.string.chat_block_confirm), fontWeight = FontWeight.SemiBold)
        }
      },
      dismissButton = {
        TextButton(onClick = onDismiss, modifier = Modifier.testTag(BlockDialogTestTags.CANCEL)) {
          Text(stringResource(R.string.dialog_cancel))
        }
      },
      modifier = Modifier.testTag(BlockDialogTestTags.DIALOG),
  )
}

/** The name of the sender of [message], or "Unnamed member" when it could not be loaded. */
@Composable
private fun senderName(message: ChatMessageItem): String =
    message.senderName ?: stringResource(R.string.chat_unknown_sender)
