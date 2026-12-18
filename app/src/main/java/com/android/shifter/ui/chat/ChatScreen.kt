// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.swent.shifter.R
import com.swent.shifter.ui.components.ErrorMessage
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.theme.shifterColors
import java.time.LocalDate
import java.time.ZoneId

object ChatTestTags {
  const val LOADING = "chatLoading"
  const val ERROR = "chatError"
  const val RETRY_BUTTON = "chatRetryButton"
  const val EMPTY = "chatEmpty"
  const val MESSAGES = "chatMessages"
  const val INPUT = "chatInput"
  const val SEND_BUTTON = "chatSendButton"
  const val SEND_FAILED = "chatSendFailed"
  const val ANNOUNCEMENT_TOGGLE = "chatAnnouncementToggle"
  const val ANNOUNCEMENT_REFUSED = "chatAnnouncementRefused"
  const val ANNOUNCEMENT_NEEDS_CONNECTION = "chatAnnouncementNeedsConnection"
  const val NOTICE = "chatNotice"
  const val STICKY_ANNOUNCEMENT = "chatStickyAnnouncement"
  const val SCROLL_TO_BOTTOM = "chatScrollToBottom"
  const val SCROLL_TO_BOTTOM_COUNT = "chatScrollToBottomCount"
  const val UNREAD_DIVIDER = "chatUnreadDivider"

  fun message(id: String) = "chatMessage_$id"

  fun pending(id: String) = "chatMessagePending_$id"

  fun announcementTag(id: String) = "chatAnnouncementTag_$id"

  fun removedMessage(id: String) = "chatRemovedMessage_$id"

  fun day(day: LocalDate) = "chatDay_$day"
}

/**
 * A channel of an event, a team's, General or Admin, loaded and sent to by [viewModel], which it
 * tells whether the chat is on screen: from when it starts until it stops, in the background or
 * under another screen.
 *
 * @param channelName the name of the channel, as its bar shows it, quoted with a message whose
 *   actions are open.
 * @param eventName the name of the event, whose organizer reviews the reports.
 */
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    channelName: String,
    eventName: String,
    modifier: Modifier = Modifier,
) {
  val uiState by viewModel.uiState.collectAsState()
  LifecycleStartEffect(viewModel) {
    viewModel.onShownChange(true)
    onStopOrDispose { viewModel.onShownChange(false) }
  }
  ChatContent(
      state = uiState,
      onDraftChange = viewModel::onDraftChange,
      onSend = viewModel::send,
      onRetry = viewModel::load,
      onAnnouncementChange = viewModel::onAnnouncementChange,
      eventName = eventName,
      onBottomVisibleChange = viewModel::onBottomVisibleChange,
      modifier = modifier,
      actions =
          MessageActionCallbacks(
              onOpen = viewModel::openActions,
              onDismiss = viewModel::dismissAction,
              onAskToReport = viewModel::askToReport,
              onReportReasonChange = viewModel::onReportReasonChange,
              onReportDetailsChange = viewModel::onReportDetailsChange,
              onSendReport = viewModel::sendReport,
              onAskToBlock = viewModel::askToBlock,
              onBlock = viewModel::block,
              onUnblock = viewModel::unblock,
              onNoticeShown = viewModel::onNoticeShown,
          ),
      channelName = channelName,
  )
}

/**
 * The messages of a channel, oldest at the top, above the field to write a new one. The field stays
 * above the keyboard, and the latest message stays in view when the keyboard opens or a message
 * arrives, unless the user has scrolled up to read older ones: a round button then brings them back
 * down, with the number of new messages from others.
 *
 * A long press on someone else's message opens its actions, and what follows is confirmed in a
 * Snackbar above the field.
 *
 * @param onAnnouncementChange called when the user chooses whether to send the draft as an
 *   announcement, an option shown only to those who [may][ChatUiState.canAnnounce].
 * @param eventName the name of the event, whose organizer reviews the reports.
 * @param onBottomVisibleChange called with whether the bottom of the messages is visible, when they
 *   show and then each time it changes, so they are marked as read only once seen.
 * @param actions what the user does with someone else's message, and with the Snackbar after.
 * @param channelName the name of the channel, quoted with a message whose actions are open.
 * @param zone the time zone the times are shown in, replaceable in tests.
 * @param today the day whose chip reads "Today", replaceable in tests.
 */
@Composable
fun ChatContent(
    state: ChatUiState,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onRetry: () -> Unit,
    onAnnouncementChange: (Boolean) -> Unit,
    eventName: String,
    modifier: Modifier = Modifier,
    onBottomVisibleChange: (visible: Boolean) -> Unit = {},
    actions: MessageActionCallbacks = MessageActionCallbacks(),
    channelName: String? = null,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
) {
  // Messages the ViewModel still has stay shown through a reload or an error, so a message sent
  // meanwhile is seen as pending rather than typed, and posted, again. Lost access hides them.
  val keepsMessages = state.messages.isNotEmpty() && state.error != ChatError.NOT_ALLOWED
  val snackbarHostState = remember { SnackbarHostState() }
  NoticeEffect(state.notice, snackbarHostState, actions)
  Column(
      modifier =
          modifier.fillMaxSize().background(MaterialTheme.shifterColors.chatBackground).imePadding()
  ) {
    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
      when {
        keepsMessages ->
            ChatMessageList(
                state.messages,
                zone,
                today,
                readUpTo = state.readUpTo,
                unreadCount = state.unreadOnOpen,
                onLongPress = actions.onOpen,
                onBottomVisibleChange = onBottomVisibleChange,
            )
        state.isLoading ->
            ShifterLoadingIndicator(modifier = Modifier.testTag(ChatTestTags.LOADING))
        state.error != null -> LoadError(state.error, onRetry)
        else ->
            Text(
                text = stringResource(R.string.chat_empty),
                color = MaterialTheme.shifterColors.mutedText,
                modifier = Modifier.testTag(ChatTestTags.EMPTY),
            )
      }
      SnackbarHost(
          snackbarHostState,
          modifier = Modifier.align(Alignment.BottomCenter).testTag(ChatTestTags.NOTICE),
      )
    }
    if (keepsMessages && state.error != null) ErrorBanner(state.error, onRetry)
    if (state.sendFailed) SendError(R.string.chat_send_failed, ChatTestTags.SEND_FAILED)
    if (state.announcementRefused) {
      SendError(R.string.chat_announcement_refused, ChatTestTags.ANNOUNCEMENT_REFUSED)
    }
    if (state.announcementNeedsConnection) {
      SendError(
          R.string.chat_announcement_needs_connection,
          ChatTestTags.ANNOUNCEMENT_NEEDS_CONNECTION,
      )
    }
    ChatComposer(state, onDraftChange, onSend, onAnnouncementChange)
  }
  state.action?.let { MessageActionOverlay(it, channelName, eventName, zone, actions) }
}

/**
 * Shows [notice] once in a Snackbar, then reports it shown. A block offers to undo it, for long
 * enough to reach the button.
 */
@Composable
private fun NoticeEffect(
    notice: ChatNotice?,
    hostState: SnackbarHostState,
    actions: MessageActionCallbacks,
) {
  if (notice == null) return
  val name = notice.name ?: stringResource(R.string.chat_unknown_sender)
  val text =
      when (notice) {
        is ChatNotice.Blocked -> stringResource(R.string.chat_blocked, name)
        is ChatNotice.UnblockFailed -> stringResource(R.string.chat_unblock_failed, name)
        is ChatNotice.ReportSent -> stringResource(R.string.chat_report_sent)
      }
  val undo = stringResource(R.string.chat_undo)
  LaunchedEffect(notice) {
    val blocked = notice as? ChatNotice.Blocked
    val result =
        hostState.showSnackbar(
            text,
            actionLabel = undo.takeIf { blocked != null },
            duration = if (blocked != null) SnackbarDuration.Long else SnackbarDuration.Short,
        )
    if (blocked != null && result == SnackbarResult.ActionPerformed) {
      actions.onUnblock(blocked.userId)
    }
    actions.onNoticeShown(notice)
  }
}

/** The error in place of the messages, when there are none to show. */
@Composable
private fun LoadError(error: ChatError, onRetry: () -> Unit) =
    ErrorMessage(
        message = stringResource(error.messageRes),
        testTag = ChatTestTags.ERROR,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        // Retrying does not give access back: only reopening the channel once let in again does.
        onRetry = onRetry.takeIf { error != ChatError.NOT_ALLOWED },
        retryTestTag = ChatTestTags.RETRY_BUTTON,
    )

/** The error above the field, when the messages already shown are kept. */
@Composable
private fun ErrorBanner(error: ChatError, onRetry: () -> Unit) {
  Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
        text = stringResource(error.messageRes),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.weight(1f).testTag(ChatTestTags.ERROR),
    )
    RetryButton(onRetry)
  }
}

@Composable
private fun RetryButton(onRetry: () -> Unit) {
  TextButton(onClick = onRetry, modifier = Modifier.testTag(ChatTestTags.RETRY_BUTTON)) {
    Text(stringResource(R.string.retry), fontWeight = FontWeight.SemiBold)
  }
}

private val ChatError.messageRes: Int
  get() =
      when (this) {
        ChatError.OFFLINE -> R.string.chat_error_offline
        ChatError.NOT_ALLOWED -> R.string.chat_error_not_allowed
        ChatError.UNEXPECTED -> R.string.chat_error_unexpected
      }
