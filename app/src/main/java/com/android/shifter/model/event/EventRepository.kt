// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import com.swent.shifter.model.team.Team
import java.util.UUID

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
   * Returns a fresh id for an event not created yet, which [createEvent] then uses as [Event.id].
   * It lets something be stored under the event's id before the event exists, such as its cover
   * ([EventCoverRepository]). It needs no connection.
   *
   * An implementation with no backend of its own draws a random UUID.
   */
  fun newEventId(): String = UUID.randomUUID().toString()

  /**
   * Persists [event] with its [teams] and returns it with the fields the backend assigns, such as
   * its id and join code. When [Event.id] is already set, it is kept, so creating the same event
   * again overwrites it instead of duplicating it.
   *
   * The event, its join code and its teams, each with its public card, are written in one commit
   * (#415): a failure writes none of them, so an organizer never leaves an event without the teams
   * they set up. Each team is written under [Team.id] and under the event, whatever its
   * [Team.eventId], so a retry writes it again in the same place.
   *
   * Throws [IllegalArgumentException] when there are more than [MAX_NEW_TEAMS] teams, or when one
   * has a blank id, a manager or members: a team gets those once the event exists.
   */
  suspend fun createEvent(event: Event, teams: List<Team> = emptyList()): Event

  /** Returns the event identified by [eventId], or null when no such event exists. */
  suspend fun getEvent(eventId: String): Event?

  /** Returns the event volunteers join with [joinCode], or null when no event uses that code. */
  suspend fun getEventByJoinCode(joinCode: String): Event?

  /** Returns every event owned by [organizerId], or an empty list when there is none. */
  suspend fun getEventsByOrganizer(organizerId: String): List<Event>

  /**
   * The same, read from the server, for the account deletion that refuses to run while the user
   * still owns an event: the phone's cache may be stale or empty, and a missed event would be left
   * with an organizer nobody can reach.
   *
   * How it ends offline depends on what this device still holds. With no write of its own waiting,
   * it fails with [EventRepositoryException.Unavailable] as soon as the server cannot be reached.
   * With one waiting — an event deletion made offline, say — it does not return until the backend
   * has taken that write: until then the answer would hide an event this device only believes it
   * deleted. Giving a deletion a timeout, or the user a way to cancel it, is therefore the caller's
   * job.
   *
   * An implementation with no backend of its own answers like [getEventsByOrganizer].
   */
  suspend fun getEventsByOrganizerFromServer(organizerId: String): List<Event> =
      getEventsByOrganizer(organizerId)

  /**
   * Deletes the event [eventId] with everything under it, as its organizer. It starts by marking
   * the event as being deleted ([Event.deleting]), and an interrupted deletion is completed by
   * calling it again. An event that no longer exists is already deleted, so nothing happens. Anyone
   * but its organizer gets [EventRepositoryException.PermissionDenied].
   */
  suspend fun deleteEvent(eventId: String)

  /**
   * The notices the deletion of an event left to [userId], in no order: one for each event that was
   * deleted while it was not over and the user was in or had applied to. Offline, it answers from
   * what the phone has cached.
   */
  suspend fun getDeletedEvents(userId: String): List<DeletedEvent>

  /**
   * Deletes the notice of [eventId] from [userId]'s events, as the user does once they have seen
   * it. A notice already gone is not an error.
   */
  suspend fun removeDeletedEvent(userId: String, eventId: String)

  /**
   * Deletes every notice [userId] holds, for the deletion of their account: it reads them from the
   * server and waits for each delete, so a failure is reported rather than left behind.
   */
  suspend fun removeAllDeletedEvents(userId: String)

  companion object {
    /**
     * The most teams [createEvent] writes with the event. The rules of each team and of its card
     * read the other after the commit, and those of the commit the event, before and after it, and
     * the organizer's profile, out of the 20 documents a commit may read: 8 teams read 16, and 19
     * in all. The emulator does not enforce it, so this is a precaution for the production rules.
     */
    const val MAX_NEW_TEAMS = 8

    /** Checks that [teams] may be written with a new event, as [createEvent] says. */
    fun requireNewTeams(teams: List<Team>) {
      require(teams.size <= MAX_NEW_TEAMS) { "At most $MAX_NEW_TEAMS teams come with a new event" }
      require(teams.all { it.id.isNotBlank() && it.managerId == null && it.memberIds.isEmpty() }) {
        "A team created with its event has an id, and neither manager nor members"
      }
    }
  }
}
