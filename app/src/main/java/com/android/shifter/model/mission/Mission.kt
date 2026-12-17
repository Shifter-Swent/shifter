// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.mission

import com.swent.shifter.model.location.GeoPosition
import java.time.Instant

/**
 * A mission of an event: a task with a time slot that needs a number of volunteers, such as sorting
 * the collected food between 14:00 and 15:30.
 *
 * The model stays free of Firebase types so it can be used by ViewModels and tested without a
 * backend.
 *
 * @property id the backend document id, empty until the mission has been created.
 * @property eventId id of the event the mission belongs to.
 * @property teamId id of the event team (shown as "pôle" in the app) the mission is attached to, or
 *   null for "General", the missions attached to no team. Teams are defined by the organizer when
 *   creating the event.
 * @property volunteersNeeded how many people the mission needs.
 * @property startAt when the mission starts, as a time-zone independent instant.
 * @property endAt when the mission ends, as a time-zone independent instant.
 * @property location where the mission takes place, or null for a mission with no fixed place. A
 *   mission with a location is called GeoTimed, whether or not it holds a point.
 * @property assigneeIds ids of the people assigned to the mission, possibly empty.
 * @property createdAt when the mission was first persisted.
 * @property completed whether the mission was closed by hand before its end; see [isCompleted].
 * @property pending whether this phone holds changes to the mission that the backend has not
 *   confirmed yet, e.g. one created offline: they are sent once the connection is back. Only
 *   [MissionRepository.observeMissionsByEvent] says it, as it follows the confirmation; it is never
 *   written.
 */
data class Mission(
    val id: String = "",
    val eventId: String,
    val title: String,
    val description: String,
    val teamId: String? = null,
    val volunteersNeeded: Int,
    val startAt: Instant,
    val endAt: Instant,
    val location: MissionLocation? = null,
    val assigneeIds: List<String> = emptyList(),
    val createdAt: Instant,
    val completed: Boolean = false,
    val pending: Boolean = false,
) {

  /** Whether the mission has a location, which is what makes its slot the team's. */
  val isGeoTimed: Boolean
    get() = location != null

  /**
   * Whether the mission has a point, which is what puts it on the map and lets a volunteer check
   * themself in. A location kept by its address alone has none.
   */
  val hasPoint: Boolean
    get() = location?.position != null

  /**
   * Whether this mission and [other] cannot both be scheduled: they are GeoTimed missions of the
   * same team, in the same event, whose time slots overlap.
   *
   * Adjacent slots, where one mission ends exactly when the other starts, do not overlap. Missions
   * of no team ("General") never conflict, since there is no team whose schedule they would share.
   * A location kept by its address alone counts as any other: a team cannot be in two places at
   * once, whether or not those places are on the map.
   */
  fun conflictsWith(other: Mission): Boolean =
      isGeoTimed &&
          other.isGeoTimed &&
          teamId != null &&
          teamId == other.teamId &&
          eventId == other.eventId &&
          overlaps(other)

  /**
   * Whether the time slots of this mission and [other] overlap, whatever their team or place.
   * Adjacent slots, where one ends exactly when the other starts, do not.
   */
  fun overlaps(other: Mission): Boolean = startAt < other.endAt && other.startAt < endAt

  /**
   * This mission with the values [MissionRepository.updateMission] saves taken from [edited]: its
   * title, description, schedule, location and volunteers needed. Everything else, including the
   * team and the assignees, is kept.
   */
  internal fun withEditableFieldsOf(edited: Mission): Mission =
      copy(
          title = edited.title,
          description = edited.description,
          volunteersNeeded = edited.volunteersNeeded,
          startAt = edited.startAt,
          endAt = edited.endAt,
          location = edited.location,
      )
}

/**
 * Checks what every written [mission] must respect, created or updated, with no stored data needed,
 * so every implementation rejects it the same way, with an [IllegalArgumentException]. Firestore
 * would also reject an empty event id, but with a message that does not say which one.
 */
internal fun requireValidMission(mission: Mission) {
  require(mission.eventId.isNotEmpty()) { "A mission must belong to an event" }
  require(mission.startAt < mission.endAt) { "A mission must end after it starts" }
  require(mission.volunteersNeeded >= 1) { "A mission needs at least one volunteer" }
}

/**
 * Throws [MissionCompletedException] when the [stored] mission is completed at [now], which
 * [MissionRepository.updateMission] refuses to change.
 */
internal fun requireNotCompleted(stored: Mission, now: Instant) {
  if (isCompleted(stored.completed, stored.endAt, now)) throw MissionCompletedException(stored)
}

/**
 * Checks the input of [MissionRepository.createMission] that needs no stored data: a valid
 * [mission], whose assignees are listed once and fit in the volunteers needed.
 *
 * The slot is deliberately not compared to the clock: a mission created already completed, closed
 * by hand or over, keeps the assignees it is written with, so a shift can be recorded after the
 * fact and its volunteers show in the attendance. The `create` rule allows the same (#1122).
 */
internal fun requireValidCreation(mission: Mission) {
  requireValidMission(mission)
  requireDistinctAssignees(mission.assigneeIds)
  require(mission.assigneeIds.size <= mission.volunteersNeeded) {
    "A mission needing ${mission.volunteersNeeded} volunteers cannot have " +
        "${mission.assigneeIds.size} assignees"
  }
}

/**
 * Checks [assigneeIds] lists each person once, for every write of a mission's assignees, created or
 * changed, with an [IllegalArgumentException].
 */
internal fun requireDistinctAssignees(assigneeIds: List<String>) {
  require(assigneeIds.size == assigneeIds.toSet().size) {
    "A mission cannot list the same assignee twice"
  }
}

/**
 * Throws [AssigneesAboveVolunteersException] when [assigneeCount] people do not fit in a mission
 * that needs [volunteersNeeded], which [MissionRepository.updateAssignees] refuses.
 */
internal fun requireRoomInMission(volunteersNeeded: Int, assigneeCount: Int) {
  if (assigneeCount > volunteersNeeded) throw AssigneesAboveVolunteersException(volunteersNeeded)
}

/**
 * The most missions one [MissionRepository.addAssignees] call takes. Its transaction reads them one
 * after another, a round trip each, as the Android SDK reads no batch of documents in a
 * transaction; this keeps that wait bounded, while leaving room for a whole event's proposed
 * schedule.
 */
const val MAX_MISSIONS_PER_ADDITION = 100

/**
 * Checks the input of [MissionRepository.addAssignees] that needs no stored data, with an
 * [IllegalArgumentException]: each mission id names one document of the event's missions, each list
 * names a person once, and at most [MAX_MISSIONS_PER_ADDITION] missions get someone.
 */
internal fun requireValidAdditions(additions: Map<String, List<String>>) {
  additions.keys.forEach { require(isDocumentId(it)) { "Invalid mission id '$it'" } }
  additions.values.forEach { requireDistinctAssignees(it) }
  val missions = additions.values.count { it.isNotEmpty() }
  require(missions <= MAX_MISSIONS_PER_ADDITION) {
    "$missions missions are more than the $MAX_MISSIONS_PER_ADDITION one write takes"
  }
}

/**
 * Whether Firestore takes [id] as a document id. A slash would make it read another document of the
 * path, such as a check-in; the others it refuses only once on the server.
 */
private fun isDocumentId(id: String): Boolean =
    id.isNotEmpty() &&
        '/' !in id &&
        id != "." &&
        id != ".." &&
        !(id.length >= 4 && id.startsWith("__") && id.endsWith("__"))

/**
 * This mission with [userIds] added after its assignees, or null when they are all assigned
 * already, so a write repeated after a lost answer changes nothing rather than failing.
 *
 * Throws [MissionCompletedException] when it is completed at [now], then
 * [AssigneesAboveVolunteersException] when the people do not fit in [Mission.volunteersNeeded].
 */
internal fun Mission.withAdded(userIds: List<String>, now: Instant): Mission? {
  val added = userIds.filter { it !in assigneeIds }
  if (added.isEmpty()) return null
  requireNotCompleted(this, now)
  requireRoomInMission(volunteersNeeded, assigneeIds.size + added.size)
  return copy(assigneeIds = assigneeIds + added)
}

/**
 * Throws [MissionOverlapException] when someone added by [changes], pairs of a stored mission and
 * its version with the people added, would then hold two missions whose slots
 * [overlap][Mission.overlaps] (#784): another mission of [changes], or one of [others], the other
 * missions of the event, those of the call that change nothing included. Every mission counts,
 * General, without a place, past or completed ones included, as in `proposeSchedule`, which never
 * books a volunteer twice.
 *
 * Only the people really added are checked, so a call repeated after it went through, or one
 * listing someone already on the mission, refuses nothing.
 */
internal fun requireFreeAssignees(changes: List<Pair<Mission, Mission>>, others: List<Mission>) {
  val ids = changes.map { (_, updated) -> updated.id }.toSet()
  val held = changes.map { (_, updated) -> updated } + others.filter { it.id !in ids }
  for ((stored, updated) in changes) {
    for (userId in updated.assigneeIds - stored.assigneeIds.toSet()) {
      held
          .firstOrNull { it.id != updated.id && userId in it.assigneeIds && it.overlaps(updated) }
          ?.let { throw MissionOverlapException(it, userId) }
    }
  }
}

/**
 * Checks the input of [MissionRepository.updateMission] that needs no stored data: a valid
 * [mission] that was created. Its assignees are not checked, as an update keeps the stored ones.
 */
internal fun requireValidUpdate(mission: Mission) {
  // The event and the id first, as they say which mission is meant.
  require(mission.eventId.isNotEmpty()) { "A mission must belong to an event" }
  require(mission.id.isNotEmpty()) { "Only a created mission can be updated" }
  requireValidMission(mission)
}

/**
 * Throws [VolunteersBelowAssigneesException] when [edited] needs fewer volunteers than the people
 * already assigned to the [stored] mission.
 */
internal fun requireRoomForAssignees(stored: Mission, edited: Mission) {
  if (edited.volunteersNeeded < stored.assigneeIds.size) {
    throw VolunteersBelowAssigneesException(stored.assigneeIds.size)
  }
}

/**
 * Whether a mission is completed at [now]: it was closed by hand ([completed]), or its end at
 * [endAt] has passed.
 *
 * It takes the values rather than a [Mission] so a screen holding its own model of one reads the
 * same rule.
 */
fun isCompleted(completed: Boolean, endAt: Instant, now: Instant): Boolean =
    completed || now >= endAt

/**
 * Where a mission takes place.
 *
 * As for an event, the point is optional: it is picked on a map, which does not load offline and
 * cannot be used with a screen reader, so a place may be kept by its address alone, and the mission
 * is then shown without a pin and left off the map. It is a [GeoPosition] rather than a Firebase
 * GeoPoint, so the domain model carries no backend dependency.
 *
 * @property address the address shown to the volunteers, never blank.
 * @property position the point the mission takes place at, or null when only its address is known.
 */
data class MissionLocation(val address: String, val position: GeoPosition? = null) {
  init {
    require(address.isNotBlank()) { "Address must not be blank" }
  }
}
