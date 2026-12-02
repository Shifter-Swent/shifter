// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.notification

import kotlinx.coroutines.flow.Flow

/**
 * The reading side of a user's inbox: what is waiting for them, until their phone has handled it.
 * Only its owner reads it. The writing side is no repository: each action adds its notification in
 * its own transaction or batch, so the two can never disagree.
 *
 * [pending] throws a [NotificationInboxException] when the inbox cannot be read, and
 * [observePending] ends with that error: whoever runs it retries later rather than losing the
 * notifications. [remove] only throws when it cannot even record the removal, see there.
 */
interface NotificationInbox {

  /**
   * The notifications waiting for [userId], oldest first. One this app cannot read, of a kind it
   * does not know or malformed, is left out rather than failing the others.
   */
  suspend fun pending(userId: String): List<InboxNotification>

  /**
   * [pending] as it changes, for as long as the app is open: it emits the current list at once,
   * then again each time a notification arrives or is removed.
   */
  fun observePending(userId: String): Flow<List<InboxNotification>>

  /**
   * Removes the notifications [ids] of [userId] once handled; an id already gone is ignored. It
   * returns once the removal is recorded on the phone, without waiting for the server, so it never
   * blocks offline: the removal reaches the server when the phone is back online.
   *
   * It throws a [NotificationInboxException] only when the removal cannot be recorded at all, and
   * then removes nothing. A removal the backend refuses afterwards, such as one in someone else's
   * inbox, is not reported: the notification comes back in [pending] and [observePending].
   */
  suspend fun remove(userId: String, ids: Collection<String>)

  /**
   * Empties the inbox of [userId], who must be the signed-in user. Unlike [remove] it reads from
   * the server and waits for every delete, and it deletes the notifications this app cannot read
   * rather than skipping them, so an account being deleted leaves none of them behind. It settles
   * what this device has not had confirmed first, so a [remove] the backend may yet refuse cannot
   * hide a notification from the sweep, then empties what the backend holds: one written during or
   * after the sweep stays, for the administrative cleanup.
   *
   * @throws NotificationInboxException when the inbox cannot be read, offline with nothing queued
   *   included, or when a delete is refused; some of it may already be gone, and calling it again
   *   finishes the job. A sweep that has any write to send, or that loses the network after the
   *   read, does not return until it reconnects; one timed out or cancelled leaves it unknown
   *   whether its writes settled, as they are sent all the same. A caller that resumes one confirms
   *   from the server, never from [pending], which reads the cache and already shows deletes the
   *   backend may never have seen.
   */
  suspend fun deleteAll(userId: String)
}
