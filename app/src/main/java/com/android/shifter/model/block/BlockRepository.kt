// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.block

import kotlinx.coroutines.flow.Flow

/**
 * The people each user blocked. A block holds for the whole app: the chat hides the messages of the
 * people a user blocked in every channel (#693), a blocked teammate no longer reads the user's live
 * position unless the user manages their team, and no screen tells the person blocked. ViewModels
 * depend on this interface, never on an implementation.
 *
 * Rules every implementation enforces:
 * - Only a user reads and changes their own list: a read of it by anyone else is refused, the
 *   person blocked included, and no screen shows them the block. They can still infer one from
 *   Firestore directly: the position a block hides is refused, where a position never shared comes
 *   back as an absent document (see `docs/firestore-schema.md`).
 * - Nobody blocks themself.
 * - A block is recorded with the backend's time, never the phone's.
 *
 * [block] and [unblock] are recorded on the phone at once, without waiting for the backend, so they
 * never block offline: [blocked] shows the change right away, and the backend gets it once the
 * phone is back online, even after the app was closed. Both can be repeated: blocking someone
 * already blocked, or unblocking someone who is not, leaves one block or none.
 *
 * [blocked] fails with, and [block] and [unblock] throw, a [BlockRepositoryException] when the
 * operation fails, except for blocking oneself.
 */
interface BlockRepository {

  /**
   * Emits the people [userId] blocked, the most recent block first, then again each time the list
   * changes. Emits an empty list when there are none. Offline, the list is read from what this
   * device has cached, and a block made on this phone is emitted at once, with an estimated
   * [BlockedUser.blockedAt].
   *
   * The flow fails with a [BlockRepositoryException.NotAllowed] when the collector is not [userId],
   * offline too: that is checked before anything is read, even from the cache.
   */
  fun blocked(userId: String): Flow<List<BlockedUser>>

  /**
   * Blocks [blockedId] for [userId], who must be the signed-in user. Blocking someone again only
   * renews [BlockedUser.blockedAt].
   *
   * Returns once the block is recorded on the phone, without waiting for the backend. A block the
   * backend refuses afterwards, such as one in someone else's list, is not thrown: it is taken out
   * of [blocked] again, and told to the user through
   * [RefusedWrites][com.swent.shifter.model.RefusedWrites].
   *
   * @throws IllegalArgumentException if [blockedId] is [userId]; nothing is recorded.
   * @throws BlockRepositoryException.Unknown for an id no user can have, such as an empty one.
   */
  suspend fun block(userId: String, blockedId: String)

  /**
   * Unblocks [blockedId] for [userId], who must be the signed-in user: their messages show again.
   * Unblocking someone who is not blocked changes nothing.
   *
   * Returns once the change is recorded on the phone, without waiting for the backend. One the
   * backend refuses afterwards is not thrown: the block comes back in [blocked], and the refusal is
   * told to the user through [RefusedWrites][com.swent.shifter.model.RefusedWrites].
   *
   * @throws BlockRepositoryException.Unknown for an id no user can have, such as an empty one.
   */
  suspend fun unblock(userId: String, blockedId: String)

  /**
   * Unblocks everyone [userId] blocked, who must be the signed-in user. Unlike [unblock] it reads
   * from the server and waits for every delete, so an account being deleted leaves no list behind.
   * It settles what this device has not had confirmed first, so an [unblock] the backend may yet
   * refuse cannot hide a block from the sweep, then empties what the backend holds.
   *
   * @throws BlockRepositoryException when the list cannot be read, offline with nothing queued
   *   included, or when a delete is refused; some of it may already be gone, and calling it again
   *   finishes the job. A sweep that has any write to send, or that loses the network after the
   *   read, does not return until it reconnects; one timed out or cancelled leaves it unknown
   *   whether its writes settled, as they are sent all the same. A caller that resumes one confirms
   *   from the server, never from [blocked], which reads the cache and already shows deletes the
   *   backend may never have seen.
   */
  suspend fun deleteAll(userId: String)
}
