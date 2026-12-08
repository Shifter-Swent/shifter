// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.chat

import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * Remembers, on this phone, how far each user has read each chat channel: the read marker. Nobody
 * else sees it and the app has no "seen by", so it is never sent to the backend. ViewModels depend
 * on this interface, never on an implementation.
 *
 * A marker is the [ChatMessage.sentAt] of the last message read, which the backend sets, never a
 * time read from the phone's clock: a phone whose clock is wrong still counts the unread messages
 * right (see [countUnread]). A [ChatMessage.pending] message only has an estimated `sentAt`, so it
 * is never used as a marker.
 *
 * The markers are kept apart per user and per channel: another account signed in on the same phone
 * starts with no marker.
 */
interface ReadMarkerRepository {

  /**
   * Emits the marker of [userId] in [channel], then again each time it moves; `null` while they
   * have never read the channel on this phone.
   */
  fun lastRead(userId: String, channel: ChatChannelId): Flow<Instant?>

  /**
   * Moves the marker of [userId] in [channel] to [upTo], the [ChatMessage.sentAt] of the last
   * message they read, confirmed by the backend. The marker never moves back: an [upTo] that is not
   * after the stored marker is ignored.
   */
  suspend fun markRead(userId: String, channel: ChatChannelId, upTo: Instant)

  /** Forgets every marker of [userId], and of nobody else, when their account is deleted. */
  suspend fun forget(userId: String)
}
