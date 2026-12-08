// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

/**
 * Stores the cover photos of the events, independent of any backend.
 *
 * A cover is uploaded while the event is being created, before its document exists, so it is
 * identified by the event's id, taken from [EventRepository.newEventId], and by its organizer, the
 * user who uploads it.
 *
 * Every method throws an [EventCoverRepositoryException] when the backend fails.
 */
interface EventCoverRepository {

  /**
   * Stores [image], a JPEG, as the cover of the event [eventId] organized by the signed-in user,
   * replacing the one it had, and returns the URL it is downloaded from, to put in
   * [Event.imageUrl].
   *
   * Unlike a Firestore write, an upload is not queued while offline: it retries for about half a
   * minute, then fails with [EventCoverRepositoryException.Unavailable]. Nobody signed in gets
   * [EventCoverRepositoryException.PermissionDenied]. Cancelling the caller cancels the upload.
   */
  suspend fun upload(eventId: String, image: ByteArray): String

  /**
   * Deletes the cover of the event [eventId] organized by [organizerId]. A cover that does not
   * exist is already deleted, so nothing happens. Anyone but [organizerId] gets
   * [EventCoverRepositoryException.PermissionDenied].
   */
  suspend fun delete(eventId: String, organizerId: String)
}
