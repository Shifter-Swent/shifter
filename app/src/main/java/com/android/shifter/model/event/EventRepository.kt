// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

/**
 * Read and write access to the events, independent of any backend.
 *
 * ViewModels depend on this interface and never on an implementation, so the Firestore repository
 * can be replaced by a fake in unit tests.
 *
 * Every method throws an [EventRepositoryException] when the backend fails.
 */
interface EventRepository {

  /**
   * Persists [event] and returns it with the fields the backend assigns, such as its id and join
   * code. When [Event.id] is already set, it is kept, so creating the same event again overwrites
   * it instead of duplicating it.
   */
  suspend fun createEvent(event: Event): Event

  /** Returns the event identified by [eventId], or null when no such event exists. */
  suspend fun getEvent(eventId: String): Event?

  /** Returns the event volunteers join with [joinCode], or null when no event uses that code. */
  suspend fun getEventByJoinCode(joinCode: String): Event?

  /** Returns every event owned by [organizerId], or an empty list when there is none. */
  suspend fun getEventsByOrganizer(organizerId: String): List<Event>

  /**
   * Deletes the event [eventId] with everything under it, as its organizer. It starts by marking
   * the event as being deleted ([Event.deleting]), and an interrupted deletion is completed by
   * calling it again. An event that no longer exists is already deleted, so nothing happens. Anyone
   * but its organizer gets [EventRepositoryException.PermissionDenied].
   */
  suspend fun deleteEvent(eventId: String)
}
