// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.chat

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow

/**
 * Sends and observes the messages of the chat channels of an event, each named by a
 * [ChatChannelId]. A channel stays open after the event ends. ViewModels depend on this interface,
 * never on an implementation.
 *
 * Rules every implementation enforces:
 * - Only the members of a channel, given by its [ChatChannelId], can read and send, as they are
 *   now: someone who stops being one, for instance removed from the team, loses access at once.
 * - A message is sent in the name of the signed-in user, and the backend sets [ChatMessage.sentAt],
 *   so nobody can send in someone else's name or backdate a message.
 * - Only the person heading a channel, given by its [ChatChannelId], can send an announcement.
 * - A message is final: it can be neither edited nor deleted, by anyone, nor turned into an
 *   announcement or back. Only the event's organizer can [remove] it, which takes its text away and
 *   leaves the rest in place.
 *
 * Every method throws, or every flow fails with, a [ChatRepositoryException] when the operation
 * fails, except [send] for an invalid text.
 */
interface ChatRepository {

  /**
   * Emits the last [ChatRules.MAX_MESSAGES] messages of [channel], oldest first, then again each
   * time one is sent. Emits an empty list when there are none yet. Offline, the list is read from
   * what this device has cached: opening a channel never read before then emits an empty list too,
   * even if it has messages.
   *
   * A message sent from this device but not confirmed yet, typically offline, is emitted at once,
   * last, with an estimated [ChatMessage.sentAt], and marked [ChatMessage.pending]. It is emitted
   * again once the backend confirms it, placed by the time the backend received it: a message
   * written offline at 10:00 and delivered at 10:30 comes after the ones sent at 10:05.
   *
   * The flow fails with a [ChatRepositoryException.NotAllowed] when the collector may not read the
   * channel. That also ends an observation already running, since the right to read can be lost
   * while it is open: for instance, the collector is removed from the team, or withdraws.
   */
  fun messages(channel: ChatChannelId): Flow<List<ChatMessage>>

  /**
   * Sends [text], trimmed, to [channel], in the signed-in user's name, as an announcement if
   * [announce], and waits for the backend to confirm it, for a bounded time. [messages] already
   * emits the message while this call waits.
   *
   * Returns the backend's answer: already completed when it confirmed the message in time. When
   * this call gives up waiting, typically offline, the message stays queued and goes out once the
   * connection is back: the answer is then still open, and completes once the backend confirms the
   * message, or fails with the [ChatRepositoryException] it was refused with, for instance because
   * the sender was removed from the team in the meantime. A refused message is taken out of
   * [messages] again. Until the answer comes, the message must not be sent again, which would post
   * it twice.
   *
   * An announcement also notifies the channel's members, whom an implementation may read from the
   * backend first: when it cannot read them, nothing is sent, and the failure is not
   * [ChatRepositoryException.Unavailable].
   *
   * @throws IllegalArgumentException if the trimmed text is empty or longer than
   *   [ChatRules.MAX_TEXT_LENGTH]; nothing is sent, whatever the state of the backend.
   * @throws ChatRepositoryException.NotAllowed if the rules above deny it, including an
   *   announcement by someone not heading the channel; the message is taken out of [messages]
   *   again.
   * @throws ChatRepositoryException.Unavailable when the message cannot even be queued for the
   *   backend; nothing is sent. Giving up waiting is not a failure: see the answer above.
   * @throws ChatRepositoryException.Unknown on any other failure.
   */
  suspend fun send(channel: ChatChannelId, text: String, announce: Boolean = false): Deferred<Unit>

  /**
   * Removes the message [messageId] of [channel], as the event's organizer does with a message
   * reported to them: [messages] then emits it [ChatMessage.removed], with no text, at its place,
   * so the channel still shows that something was said there. Removing a message already removed
   * does nothing.
   *
   * Returns once the change is recorded on the phone, without waiting for the backend, so it also
   * works offline. One the backend refuses afterwards, such as from someone who is not the
   * organizer, or of a message that does not exist, is not reported: the message comes back in
   * [messages] as it was.
   *
   * @throws ChatRepositoryException.Unknown for an id no message can have, such as an empty one;
   *   nothing is removed.
   */
  suspend fun remove(channel: ChatChannelId, messageId: String)

  /**
   * Emits the signed-in user's direct conversations in [eventId], the latest message first, then
   * again each time a message is sent in one of them or one is opened. Emits an empty list when
   * there are none: a conversation exists only once its first message was sent, through [send] to a
   * [ChatChannelId.Direct]. Offline, it is read from what this device has cached.
   */
  fun conversations(eventId: String): Flow<List<DirectConversation>>
}
