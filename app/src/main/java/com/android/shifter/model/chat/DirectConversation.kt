// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.chat

/**
 * One direct conversation of the signed-in user in an event, as the list of conversations shows it
 * (#403): the other person and the last message, whoever sent it. A conversation only exists once a
 * message was sent in it, so it always has one.
 *
 * @property channel the conversation, to open it with [ChatRepository.messages].
 * @property lastMessage the latest message, whose [ChatMessage.sentAt] orders the list.
 */
data class DirectConversation(val channel: ChatChannelId.Direct, val lastMessage: ChatMessage)
