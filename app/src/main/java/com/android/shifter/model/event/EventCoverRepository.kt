// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

/**
 * Stores the cover photos of the events, independent of any backend.
 *
 * A cover is uploaded while the event is being created, before its document exists, so it is
 * identified by the event's id, taken from [EventRepository.newEventId], and owned by the user who
 * uploads it, its organizer. The event records that it has one in [Event.hasCover].
 *
 * Every method throws an [EventCoverRepositoryException] when the backend fails.
 */
interface EventCoverRepository {

  /**
   * Stores [image], a JPEG of 1 to [MAX_COVER_BYTES] bytes, as the cover of the event [eventId]
   * organized by the signed-in user, replacing the one it had.
   *
   * It waits for the backend to confirm the upload: offline, it gives up after about half a minute
   * with [EventCoverRepositoryException.Unavailable], since the event it goes with is not created
   * offline either. Nobody signed in, a user whose account is being deleted, an event of someone
   * else, or an event being deleted gets [EventCoverRepositoryException.PermissionDenied].
   */
  suspend fun upload(eventId: String, image: ByteArray)

  /**
   * The JPEG of the cover of the event [eventId], or null when it has none.
   *
   * Online it reads the server, so each call downloads the whole JPEG: a caller showing covers in a
   * list should keep them (e.g. in memory by event id) rather than call it on every display, to
   * stay within the free tier's outbound transfer.
   */
  suspend fun getCover(eventId: String): ByteArray?

  /**
   * Deletes the cover of the event [eventId]. A cover that does not exist is already deleted, so
   * nothing happens. Anyone but its organizer gets
   * [EventCoverRepositoryException.PermissionDenied].
   */
  suspend fun delete(eventId: String)

  /**
   * Deletes the covers [organizerId] uploaded for events that do not exist, for the deletion of
   * their account (#923): a cover is uploaded before its event is created, so a creation that fails
   * or is given up leaves one that nothing else ever deletes. A cover whose event exists is kept.
   *
   * [organizerId] must be the signed-in user: anyone else gets
   * [EventCoverRepositoryException.PermissionDenied]. A cover already gone is skipped, so calling
   * it again after it stopped halfway finishes the job. Offline, it fails or waits for the
   * connection like the other sweeps of an account deletion.
   */
  suspend fun deleteOrphans(organizerId: String)

  companion object {
    /**
     * The largest cover stored, as `firestore.rules` check: a cover is a JPEG of at most 1600 px,
     * which weighs 150 to 350 KB, and a Firestore document holds at most 1 MiB.
     */
    const val MAX_COVER_BYTES = 700_000
  }
}
