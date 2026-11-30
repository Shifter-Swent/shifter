// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.chat

import java.time.Instant

/**
 * Counts the messages of [messages] that [userId] has not read: those sent by others after
 * [lastRead], the marker of a [ReadMarkerRepository]. With no marker, every message from others
 * counts.
 *
 * The user's own messages never count, nor a [ChatMessage.pending] one, which was sent from this
 * phone. As [ChatRepository.messages] emits the last [ChatRules.MAX_MESSAGES] messages only, the
 * count is at most that many.
 */
fun countUnread(messages: List<ChatMessage>, userId: String, lastRead: Instant?): Int =
    messages.count { message ->
      message.senderId != userId &&
          !message.pending &&
          (lastRead == null || message.sentAt.isAfter(lastRead))
    }
