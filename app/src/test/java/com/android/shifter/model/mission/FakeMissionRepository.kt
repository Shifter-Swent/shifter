// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.mission

import com.swent.shifter.model.Saved
import com.swent.shifter.model.Synced
import com.swent.shifter.model.notification.FakeNotificationInbox
import com.swent.shifter.model.notification.NotificationData
import com.swent.shifter.model.notification.NotificationKind
import java.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update

/**
 * In-memory [MissionRepository] for unit tests: a mission is created under its own id when it has
 * one, which a second creation overwrites like the real repository, or else under an id assigned in
 * creation order, and setting [failure] makes every call throw it, to exercise error handling.
 * Setting [offline] makes [createMission], [updateAssignees] and [markCompleted] keep their write
 * as pending, like Firestore offline. Like the real repository, it refuses a mission that conflicts
 * with one already created, and [clock] tells it, as the real one, whether a mission is past its
 * end.
 *
 * [addAssignees], [updateAssignees] and [updateMission] deliver their notifications to [inbox], as
 * sent by [senderId], the signed-in user of the real repository, with the title [eventTitle] gives,
 * which the real one reads on the event. Having no events and nobody signed in, it never fails with
 * NotFound for a missing event nor with PermissionDenied, as the real one may.
 */
class FakeMissionRepository(
    private val clock: Clock = Clock.systemUTC(),
    val inbox: FakeNotificationInbox = FakeNotificationInbox(),
    private val senderId: String = "organizer-1",
    private val eventTitle: (eventId: String) -> String = { "Event $it" },
) : MissionRepository {

  /** A flow, so that each write reaches the observers like a Firestore listener. */
  private val state = MutableStateFlow<List<Mission>>(emptyList())

  private val missions: List<Mission>
    get() = state.value

  /** Every mission created so far, in creation order. */
  val created: List<Mission>
    get() = missions

  /** A flow, so that a failure set while a flow is observed ends it, like a Firestore listener. */
  private val failures = MutableStateFlow<Exception?>(null)

  var failure: Exception?
    get() = failures.value
    set(value) {
      failures.value = value
    }

  /**
   * Whether [createMission] answers the mission as kept on the phone, unconfirmed by the backend,
   * and stores it [Mission.pending], so the observers see it waiting to be synced. Nothing confirms
   * it later: a mission stored offline stays pending, even once this is set back to false. The same
   * goes for [updateAssignees] and [markCompleted].
   */
  var offline: Boolean = false

  private val cacheOnly = MutableStateFlow(false)

  /**
   * Whether [observeMissionsAssignedTo] reads its missions from the cache, like Firestore offline;
   * set back to false, the missions are emitted again as confirmed, like Firestore back online.
   */
  var fromCache: Boolean
    get() = cacheOnly.value
    set(value) {
      cacheOnly.value = value
    }

  private val eventCacheOnly = MutableStateFlow(false)

  /** Whether [observeMissionsByEvent] reads the missions of an event from the cache, as offline. */
  var eventMissionsFromCache: Boolean
    get() = eventCacheOnly.value
    set(value) {
      eventCacheOnly.value = value
    }

  override suspend fun createMission(mission: Mission): Saved<Mission> {
    failure?.let { throw it }
    requireValidCreation(mission)
    missions
        .firstOrNull { it.id != mission.id && mission.conflictsWith(it) }
        ?.let { throw MissionOverlapException(it) }
    val written = mission.copy(id = mission.id.ifBlank { "mission-${missions.size + 1}" })
    // Stored as a listener sees it, while the answer is what was written, like the real one.
    val stored = written.copy(pending = offline)
    state.update { all -> all.filterNot { it.id == stored.id } + stored }
    return Saved(written, pending = offline)
  }

  override suspend fun getMission(eventId: String, missionId: String): Mission? {
    failure?.let { throw it }
    return missions.firstOrNull { it.eventId == eventId && it.id == missionId }
  }

  override suspend fun getMissionsByEvent(eventId: String): List<Mission> {
    failure?.let { throw it }
    return missions.filter { it.eventId == eventId }
  }

  override fun observeMissionsByEvent(eventId: String): Flow<Synced<List<Mission>>> =
      combine(state, failures, eventCacheOnly) { all, failure, cached ->
            failure?.let { throw it }
            Synced(all.filter { it.eventId == eventId }, cached)
          }
          // A change to another event's missions leaves them as they are: not emitted, like a
          // Firestore listener that only sees its own query.
          .distinctUntilChanged()

  /** Filters the stored missions, where the Firestore repository queries on the team id. */
  override suspend fun getMissionsByTeams(eventId: String, teamIds: Set<String>): List<Mission> {
    failure?.let { throw it }
    return missions.filter { it.eventId == eventId && it.teamId != null && it.teamId in teamIds }
  }

  override suspend fun getMissionsAssignedTo(userId: String): List<Mission> {
    failure?.let { throw it }
    return missions.assignedTo(userId)
  }

  override suspend fun assignedMissionEvents(userId: String): Set<String> {
    failure?.let { throw it }
    return missions.assignedTo(userId).map { it.eventId }.toSet()
  }

  /**
   * Leaves the missions that record nothing of [userId]: not completed and still to end. The fakes
   * do not model the check-ins, so a caller that needs one preserved marks the mission completed.
   */
  override suspend fun leaveAssignedMissions(userId: String) {
    failure?.let { throw it }
    state.update { all ->
      all.map { mission ->
        if (
            userId in mission.assigneeIds &&
                !mission.completed &&
                mission.endAt.isAfter(clock.instant())
        )
            mission.copy(assigneeIds = mission.assigneeIds - userId)
        else mission
      }
    }
  }

  override fun observeMissionsAssignedTo(userId: String): Flow<AssignedMissions> =
      combine(state, failures, cacheOnly) { all, failure, fromCache ->
            failure?.let { throw it }
            AssignedMissions(all.assignedTo(userId), fromCache)
          }
          // A change to someone else's missions leaves the list as is: not emitted, like a
          // Firestore listener that only sees its own query.
          .distinctUntilChanged()

  override suspend fun updateAssignees(
      eventId: String,
      missionId: String,
      assigneeIds: List<String>,
  ): Saved<Unit> {
    failure?.let { throw it }
    requireDistinctAssignees(assigneeIds)
    val index = missions.indexOfFirst { it.eventId == eventId && it.id == missionId }
    if (index < 0) throw MissionRepositoryException.NotFound()
    val mission = missions[index]
    requireRoomInMission(mission.volunteersNeeded, assigneeIds.size)
    val updated = mission.copy(assigneeIds = assigneeIds)
    replace(index, updated.copy(pending = mission.pending || offline))
    // As the real one, a completed mission tells nobody.
    val changes =
        if (isCompleted(mission.completed, mission.endAt, clock.instant())) emptyList()
        else listOf(mission to updated)
    deliverAssigned(eventId, NotificationData.Value.ADDED, missionsByAddedPerson(changes))
    deliverAssigned(eventId, NotificationData.Value.REMOVED, missionsByRemovedPerson(changes))
    return Saved(Unit, pending = offline)
  }

  /**
   * Checks everything before changing anything, in the order of the real repository, then writes
   * the missions in one update and delivers the notifications, so a failure leaves both untouched.
   */
  override suspend fun addAssignees(eventId: String, additions: Map<String, List<String>>) {
    failure?.let { throw it }
    requireValidAdditions(additions)
    val wanted = additions.filterValues { it.isNotEmpty() }
    if (wanted.isEmpty()) return
    val stored =
        wanted.keys.map { id ->
          missions.firstOrNull { it.eventId == eventId && it.id == id }
              ?: throw MissionRepositoryException.NotFound()
        }
    val now = clock.instant()
    val changes = stored.mapNotNull { mission ->
      mission.withAdded(wanted.getValue(mission.id), now)?.let { mission to it }
    }
    requireFreeAssignees(changes, missions.filter { it.eventId == eventId })
    val updated = changes.associate { (_, mission) -> mission.id to mission }
    // Ids are unique across events here, as each mission gets the next number.
    state.update { all -> all.map { updated[it.id] ?: it } }
    deliverAssigned(eventId, NotificationData.Value.ADDED, missionsByAddedPerson(changes))
  }

  /** One MISSION_ASSIGNED of [change] per person of [missionsByPerson], as the real one writes. */
  private fun deliverAssigned(
      eventId: String,
      change: String,
      missionsByPerson: Map<String, List<Mission>>,
  ) {
    for ((userId, missions) in missionsByPerson) {
      inbox.deliver(
          listOf(userId),
          NotificationKind.MISSION_ASSIGNED,
          eventId,
          eventTitle(eventId),
          senderId,
          missionAssignedData(change, missions),
      )
    }
  }

  override suspend fun updateMission(mission: Mission) {
    failure?.let { throw it }
    requireValidUpdate(mission)
    val index = missions.indexOfFirst { it.eventId == mission.eventId && it.id == mission.id }
    if (index < 0) throw MissionRepositoryException.NotFound()
    val stored = missions[index]
    requireNotCompleted(stored, clock.instant())
    val updated = stored.withEditableFieldsOf(mission)
    missions
        .firstOrNull { it.id != mission.id && updated.conflictsWith(it) }
        ?.let { throw MissionOverlapException(it) }
    requireRoomForAssignees(stored, mission)
    replace(index, updated)
    missionChangedData(stored, updated)?.let { data ->
      inbox.deliver(
          stored.assigneeIds,
          NotificationKind.MISSION_CHANGED,
          mission.eventId,
          eventTitle(mission.eventId),
          senderId,
          data,
      )
    }
  }

  override suspend fun markCompleted(eventId: String, missionId: String): Saved<Unit> {
    failure?.let { throw it }
    val index = missions.indexOfFirst { it.eventId == eventId && it.id == missionId }
    if (index < 0) throw MissionRepositoryException.NotFound()
    replace(index, missions[index].copy(completed = true, pending = offline))
    return Saved(Unit, pending = offline)
  }

  /** Stores [mission] at [index], through [state] so the observers see the change. */
  private fun replace(index: Int, mission: Mission) {
    state.update { all -> all.toMutableList().also { it[index] = mission } }
  }

  private fun List<Mission>.assignedTo(userId: String) = filter {
    userId in it.assigneeIds
  }
      .sortedBy { it.startAt }
}
