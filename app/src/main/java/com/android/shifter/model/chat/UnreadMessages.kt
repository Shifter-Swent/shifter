// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.chat

import com.swent.shifter.model.block.BlockRepository
import java.time.Instant

/**
 * Counts the messages of [messages] that [userId] has not read: those sent by others after
 * [lastRead], the marker of a [ReadMarkerRepository]. With no marker, every message from others
 * counts.
 *
 * The user's own messages never count, nor those of the people in [blockedIds], which the chat
 * hides from them (#693), nor a [ChatMessage.removed] one, which only says a message was deleted
 * (#694). A [ChatMessage.pending] message was sent from this phone, so it is already one of the
 * user's own: it is left out as well only as a safeguard. As [ChatRepository.messages] emits the
 * last [ChatRules.MAX_MESSAGES] messages only, the count is at most that many.
 *
 * @param blockedIds the ids of the people [userId] blocked, from [BlockRepository.blocked]
 */
fun countUnread(
    messages: List<ChatMessage>,
    userId: String,
    lastRead: Instant?,
    blockedIds: Set<String>,
): Int = messages.count { message ->
  message.senderId != userId &&
      message.senderId !in blockedIds &&
      !message.removed &&
      !message.pending &&
      (lastRead == null || message.sentAt.isAfter(lastRead))
}
