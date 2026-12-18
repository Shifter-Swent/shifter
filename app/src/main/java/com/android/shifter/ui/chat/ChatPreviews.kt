// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import java.time.ZoneOffset

// Previews of the chat screen, kept apart from the screen itself: they are tooling the IDE renders
// and no test ever runs, so coverage is told to leave this file alone.

@Composable
private fun PreviewHost(state: ChatUiState) {
  ShifterTheme {
    Box(modifier = Modifier.background(MaterialTheme.colorScheme.background)) {
      ChatContent(
          state = state,
          onDraftChange = {},
          onSend = {},
          onRetry = {},
          onAnnouncementChange = {},
          eventName = "Summer Festival",
          zone = ZoneOffset.UTC,
      )
    }
  }
}

private fun at(time: String): Instant = Instant.parse("2025-06-14T$time:00Z")

private val MESSAGES =
    listOf(
        ChatMessageItem(
            "1",
            "Morning all! Briefing at the volunteer tent.",
            senderId = "alice",
            senderName = "Alice",
            at("07:45"),
            false,
        ),
        ChatMessageItem(
            "6",
            "Bring your badge.",
            senderId = "alice",
            senderName = "Alice",
            at("07:45"),
            false,
        ),
        ChatMessageItem(
            "2",
            "On my way, 5 min.",
            senderId = "liam",
            senderName = "Liam",
            at("07:52"),
            isMine = true,
        ),
        ChatMessageItem(
            "5",
            "Gates open at 9:00. Everyone at their station by 8:45.",
            senderId = "alice",
            senderName = "Alice",
            at("08:00"),
            false,
            isAnnouncement = true,
        ),
        ChatMessageItem(
            "3",
            "Can someone bring extra cups to station A?",
            senderId = "unnamed",
            senderName = null,
            at("08:10"),
            false,
        ),
        ChatMessageItem(
            "4",
            "I'll take them.",
            senderId = "liam",
            senderName = "Liam",
            sentAt = null,
            isMine = true,
            isPending = true,
        ),
    )

@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, heightDp = 640)
@Preview(name = "Light", uiMode = Configuration.UI_MODE_NIGHT_NO, heightDp = 640)
@Composable
private fun ChatPreview() {
  PreviewHost(ChatUiState(isLoading = false, messages = MESSAGES, draft = "See you there"))
}

@Preview(showBackground = true, backgroundColor = 0xFF151D27, heightDp = 640)
@Composable
private fun ChatEmptyPreview() {
  PreviewHost(ChatUiState(isLoading = false))
}

@Preview(showBackground = true, backgroundColor = 0xFF151D27, heightDp = 640)
@Composable
private fun ChatSendFailedPreview() {
  PreviewHost(
      ChatUiState(
          isLoading = false,
          messages = MESSAGES.take(3),
          draft = "I'll take them.",
          sendFailed = true,
      )
  )
}

@Preview(showBackground = true, backgroundColor = 0xFF151D27, heightDp = 640)
@Composable
private fun ChatOfflinePreview() {
  PreviewHost(ChatUiState(isLoading = false, error = ChatError.OFFLINE))
}

@Preview(showBackground = true, backgroundColor = 0xFF151D27, heightDp = 640)
@Composable
private fun ChatNotAllowedPreview() {
  PreviewHost(ChatUiState(isLoading = false, error = ChatError.NOT_ALLOWED))
}

@Preview(showBackground = true, backgroundColor = 0xFF151D27, heightDp = 640)
@Composable
private fun ChatAnnouncingPreview() {
  PreviewHost(
      ChatUiState(
          isLoading = false,
          messages = MESSAGES,
          draft = "Lunch break at noon",
          canAnnounce = true,
          asAnnouncement = true,
      )
  )
}

@Preview(showBackground = true, backgroundColor = 0xFF151D27, heightDp = 640)
@Composable
private fun ChatAnnouncementRefusedPreview() {
  PreviewHost(
      ChatUiState(
          isLoading = false,
          messages = MESSAGES,
          draft = "Lunch break at noon",
          canAnnounce = true,
          asAnnouncement = true,
          announcementRefused = true,
      )
  )
}

@Preview(showBackground = true, backgroundColor = 0xFF151D27, heightDp = 640)
@Composable
private fun ChatAnnouncementNeedsConnectionPreview() {
  PreviewHost(
      ChatUiState(
          isLoading = false,
          messages = MESSAGES,
          draft = "Lunch break at noon",
          canAnnounce = true,
          asAnnouncement = true,
          announcementNeedsConnection = true,
      )
  )
}

@Preview(name = "Unread, dark", uiMode = Configuration.UI_MODE_NIGHT_YES, heightDp = 640)
@Preview(name = "Unread, light", uiMode = Configuration.UI_MODE_NIGHT_NO, heightDp = 640)
@Composable
private fun ChatUnreadPreview() {
  PreviewHost(
      ChatUiState(
          isLoading = false,
          messages = MESSAGES,
          readUpTo = at("07:50"),
          unreadOnOpen = 2,
      )
  )
}
