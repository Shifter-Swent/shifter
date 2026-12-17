// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import com.swent.shifter.model.team.Team
import kotlinx.coroutines.awaitCancellation

/**
 * In-memory [EventRepository] for unit tests.
 *
 * @property failure when set, every call throws it, to simulate a backend error.
 * @property unconfirmedWrites when true, [createEvent] stores the event but never returns, like
 *   Firestore offline: the write is queued locally and never confirmed by the server.
 */
class FakeEventRepository(
    var failure: Exception? = null,
    var unconfirmedWrites: Boolean = false,
) : EventRepository {

  /** Every event persisted so far, in creation order. */
  val events = mutableListOf<Event>()

  /**
   * The teams written with each event, by its id, as the last [createEvent] of that event wrote
   * them: a failed one writes neither the event nor its teams.
   */
  val teams = mutableMapOf<String, List<Team>>()

  /** How many times [createEvent] was called, failed ones included. */
  var createCalls = 0
    private set

  override suspend fun createEvent(event: Event, teams: List<Team>): Event {
    createCalls++
    EventRepository.requireNewTeams(teams)
    failure?.let { throw it }
    val persisted =
        event.copy(
            id = event.id.ifEmpty { "event-${events.size + 1}" },
            joinCode = "CODE${events.size + 1}",
        )
    events.removeAll { it.id == persisted.id }
    events += persisted
    this.teams[persisted.id] = teams.map { it.copy(eventId = persisted.id) }
    if (unconfirmedWrites) awaitCancellation()
    return persisted
  }

  override suspend fun getEvent(eventId: String): Event? {
    failure?.let { throw it }
    return events.firstOrNull { it.id == eventId }
  }

  override suspend fun getEventByJoinCode(joinCode: String): Event? {
    failure?.let { throw it }
    return events.firstOrNull { it.joinCode == joinCode }
  }

  override suspend fun getEventsByOrganizer(organizerId: String): List<Event> {
    failure?.let { throw it }
    return events.filter { it.organizerId == organizerId }
  }

  override suspend fun deleteEvent(eventId: String) {
    failure?.let { throw it }
    events.removeAll { it.id == eventId }
  }

  /** The notices per user, in the order they were left. */
  val deletedEvents = mutableMapOf<String, MutableList<DeletedEvent>>()

  override suspend fun getDeletedEvents(userId: String): List<DeletedEvent> {
    failure?.let { throw it }
    return deletedEvents[userId].orEmpty()
  }

  override suspend fun removeDeletedEvent(userId: String, eventId: String) {
    failure?.let { throw it }
    deletedEvents[userId]?.removeAll { it.eventId == eventId }
  }

  override suspend fun removeAllDeletedEvents(userId: String) {
    failure?.let { throw it }
    deletedEvents.remove(userId)
  }
}
