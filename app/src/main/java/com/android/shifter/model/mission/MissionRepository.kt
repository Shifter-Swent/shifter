// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.swent.shifter.model.mission

import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.Saved
import com.swent.shifter.model.Synced
import kotlinx.coroutines.flow.Flow

/**
 * Read and write access to the missions of the events, independent of any backend.
 *
 * ViewModels depend on this interface and never on an implementation, so the Firestore repository
 * can be replaced by a fake in unit tests.
 *
 * Every method throws a [MissionRepositoryException] when the backend fails, and an
 * [IllegalArgumentException] for invalid input.
 */
interface MissionRepository {

  /**
   * Persists [mission] under its event and returns it as stored, under [Mission.id] when it is set,
   * so a retry of the same mission writes it again rather than adding a second one, or else under
   * an id the backend assigns. Offline, it is kept on the phone and returned [Saved.pending], to be
   * sent once the connection is back. A mission the backend refuses then is reported, with its
   * title, to [RefusedWrites] (#1058).
   *
   * A mission already stored under that id is overwritten whole, its assignees and creation time
   * included: this is never the way to edit a mission, which [updateMission] does.
   *
   * @throws MissionOverlapException when [mission] [conflictsWith][Mission.conflictsWith] a mission
   *   of the same event; nothing is written then.
   * @throws IllegalArgumentException when [mission] has no event, does not end after it starts,
   *   needs fewer than one volunteer, or when [Mission.assigneeIds] lists someone twice or holds
   *   more people than [Mission.volunteersNeeded]; nothing is read or written then.
   */
  suspend fun createMission(mission: Mission): Saved<Mission>

  /**
   * Returns the mission identified by [missionId] in the event [eventId], or null when that event
   * has no such mission.
   */
  suspend fun getMission(eventId: String, missionId: String): Mission?

  /** Returns every mission of the event [eventId], or an empty list when there is none. */
  suspend fun getMissionsByEvent(eventId: String): List<Mission>

  /**
   * Follows the missions of the event [eventId], as [getMissionsByEvent] reads them, emitting them
   * again on every change. Offline, they come from the cache, marked [Synced.fromCache], and come
   * again once the backend confirms them, changed or not. A mission written on this phone is
   * [Mission.pending] until the backend confirms it, then comes again. A failure, or a malformed
   * mission, ends the flow with a [MissionRepositoryException].
   */
  fun observeMissionsByEvent(eventId: String): Flow<Synced<List<Mission>>>

  /**
   * Returns the missions of the event [eventId] attached to one of [teamIds], in no particular
   * order, or an empty list when [teamIds] is empty or none of those teams has a mission.
   *
   * The "General" missions, attached to no team, are never among them: a team manager reads the
   * missions of their teams with this, where the organizer reads them all with
   * [getMissionsByEvent].
   */
  suspend fun getMissionsByTeams(eventId: String, teamIds: Set<String>): List<Mission>

  /**
   * Returns every mission, across all events, whose [Mission.assigneeIds] contains [userId],
   * earliest [Mission.startAt] first, or an empty list when they have none. Each mission carries
   * its [Mission.eventId], so a caller interested in one event filters on it. A mission that does
   * not match the schema is left out, so it cannot hide the missions of the other events.
   */
  suspend fun getMissionsAssignedTo(userId: String): List<Mission>

  /**
   * Emits the missions [getMissionsAssignedTo] returns, then again each time one is assigned to
   * [userId], unassigned or changed, so automatic check-in follows assignments made while it runs.
   * Offline, they come from the phone's cache ([AssignedMissions.fromCache]), and are emitted again
   * once the backend confirms them, even unchanged. A backend failure ends the flow with a
   * [MissionRepositoryException].
   */
  fun observeMissionsAssignedTo(userId: String): Flow<AssignedMissions>

  /**
   * The ids of the events holding a mission [userId] is assigned to, read from the server so an
   * account deletion finds an event it takes part in without a membership request. A mission this
   * app cannot map counts too: only the assignment is read here.
   *
   * @throws MissionRepositoryException when the missions cannot be read, offline included.
   */
  suspend fun assignedMissionEvents(userId: String): Set<String>

  /**
   * Takes [userId] out of the `assigneeIds` of each of their missions that records nothing of them:
   * not completed, its end still ahead, and holding no check-in of theirs. One that records their
   * attendance keeps them among its assignees, pseudonymously, and no check-in is ever deleted.
   * Each mission is read again in its own transaction, with the check-in that would preserve it, so
   * one completed, checked in to or already left meanwhile is left alone.
   *
   * Call [assignedMissionEvents] before leaving the events of the deletion and this after: a
   * mission freed here is no longer found, so its event would never be left. A mission deleted or
   * unassigned meanwhile can no longer be read once the participation is gone, which fails the
   * call; running it again finds that mission no more.
   *
   * @throws MissionRepositoryException.PermissionDenied when [userId] is not the signed-in user, or
   *   when the backend refuses: only an account being deleted may do this.
   * @throws MissionRepositoryException when a mission cannot be read or written. Every mission is
   *   tried: the ones that can be left are, and the first refusal is reported once they have all
   *   been. So running it again finishes what was only interrupted, while a mission the backend
   *   keeps refusing keeps failing the call, alone.
   */
  suspend fun leaveAssignedMissions(userId: String)

  /**
   * Replaces the [Mission.assigneeIds] of the mission identified by [missionId] in the event
   * [eventId] with [assigneeIds], in the given order. An empty list leaves the mission with nobody
   * assigned.
   *
   * In the same write, each person added gets a
   * [com.swent.shifter.model.notification.NotificationKind.MISSION_ASSIGNED] (ADDED) and each
   * person removed one (REMOVED), except the signed-in user, who is not told about their own
   * action. The event is read only when someone is told. A [completed][isCompleted] mission tells
   * nobody: once it is over, changing its assignees only records who was really there.
   *
   * Offline, the change is kept on the phone and returned [Saved.pending], to be sent once the
   * connection is back, and [observeMissionsByEvent] shows the mission [Mission.pending] meanwhile
   * (#1077). The checks below are then made on the mission as the phone last read it; the backend
   * checks the limit and the completion again, and a refusal it sends after the call returned is
   * not reported (#1058).
   *
   * Nothing is written when one of these errors is thrown.
   *
   * @throws IllegalArgumentException when [assigneeIds] lists someone twice; nothing is read then.
   * @throws MissionRepositoryException.PermissionDenied when nobody is signed in, or when the
   *   backend refuses the write, e.g. from a manager adding someone outside their team, or anyone
   *   adding someone to a mission completed by the server's clock (#753): only removing assignees
   *   is allowed then.
   * @throws MissionRepositoryException.NotFound when the mission does not exist, or the event when
   *   someone is told.
   * @throws MissionRepositoryException.Unavailable when offline the phone does not hold the
   *   mission, or the event when someone is told, so nothing can be checked.
   * @throws AssigneesAboveVolunteersException when [assigneeIds] holds more people than the stored
   *   mission's [Mission.volunteersNeeded].
   * @throws IllegalStateException when the stored mission is malformed, or the stored event when
   *   someone is told, e.g. an event without a title.
   */
  suspend fun updateAssignees(
      eventId: String,
      missionId: String,
      assigneeIds: List<String>,
  ): Saved<Unit>

  /**
   * Adds, for each mission id of [additions] in the event [eventId], the people it lists after the
   * mission's assignees, as one write: every mission is changed or none is. Someone already
   * assigned is left as they are, so a mission with nobody new is not changed at all, and repeating
   * a call that went through changes nothing.
   *
   * In the same write, each person added to at least one mission gets one
   * [com.swent.shifter.model.notification.NotificationKind.MISSION_ASSIGNED] listing all their new
   * missions, except the signed-in user, who is not told about their own action. Nothing is read or
   * written when [additions] lists nobody.
   *
   * The checks run in this order, so every implementation reports the same error first. Nothing is
   * written when one fails.
   *
   * @throws IllegalArgumentException when a mission id is not one Firestore accepts (empty, with a
   *   `/`, `.`, `..` or `__…__`), a list names someone twice, or more than 100 missions get
   *   someone; nothing is read then.
   * @throws MissionRepositoryException.PermissionDenied when nobody is signed in, or when the
   *   backend refuses the write, e.g. to someone who is not the event's organizer.
   * @throws MissionRepositoryException.NotFound when the event or one of the missions does not
   *   exist.
   * @throws MissionCompletedException when a mission someone is added to is
   *   [completed][isCompleted]. The missions are checked one after the other in the order of
   *   [additions], each for this then for the next error.
   * @throws AssigneesAboveVolunteersException when the people of a mission no longer fit in its
   *   stored [Mission.volunteersNeeded].
   * @throws MissionOverlapException once every mission passed the checks above, when someone added
   *   would hold two missions of the event whose slots [overlap][Mission.overlaps], one of this
   *   call or one they already hold, whatever its team, place or completion (#784). A mission that
   *   only touches does not count. A Firestore-backed implementation finds the missions they hold
   *   before its transaction, which cannot query, and reads them again in it, so one they left
   *   meanwhile is not counted; one put in their way in between can go unseen.
   * @throws IllegalStateException when the stored event or a stored mission is malformed, e.g. an
   *   event without a title.
   */
  suspend fun addAssignees(eventId: String, additions: Map<String, List<String>>)

  /**
   * Saves the [Mission.title], [Mission.description], [Mission.startAt], [Mission.endAt],
   * [Mission.location] and [Mission.volunteersNeeded] of [mission] on the existing mission
   * identified by its [Mission.eventId] and [Mission.id]. Its team, assignees, creation time and
   * completion are kept as stored, whatever [mission] holds. Volunteers already checked in keep
   * their check-in.
   *
   * When the time or the place changes, each assignee gets a
   * [com.swent.shifter.model.notification.NotificationKind.MISSION_CHANGED] in the same write,
   * except the signed-in user, who is not told about their own action. The event is read only when
   * someone is told.
   *
   * The checks run in this order, so every implementation reports the same error first. Nothing is
   * written when one fails.
   *
   * @throws IllegalArgumentException when [Mission.id] or [Mission.eventId] is empty, the slot does
   *   not end after it starts, or [Mission.volunteersNeeded] is below 1.
   * @throws MissionRepositoryException.PermissionDenied when nobody is signed in, or when the
   *   backend refuses the write, e.g. from the manager of another team.
   * @throws MissionRepositoryException.NotFound when the mission does not exist, or, after every
   *   check below, the event when someone is told.
   * @throws MissionCompletedException when the stored mission is [completed][isCompleted], closed
   *   by hand or past its end.
   * @throws MissionOverlapException when the new values make the mission
   *   [conflict][Mission.conflictsWith] with another mission of its stored team.
   * @throws VolunteersBelowAssigneesException when [Mission.volunteersNeeded] is lower than the
   *   number of people already assigned.
   * @throws IllegalStateException when the stored mission is malformed, or the stored event when
   *   someone is told, e.g. an event without a title.
   */
  suspend fun updateMission(mission: Mission)

  /**
   * Closes the mission identified by [missionId] in the event [eventId] before its end, which
   * cannot be undone.
   *
   * Throws [MissionRepositoryException.NotFound] when the backend answers that the mission does not
   * exist. It waits a bounded time for the backend (#181): offline, the completion is
   * [Saved.pending], kept on the phone and sent once the connection is back, and
   * [observeMissionsByEvent] shows the mission completed and [Mission.pending] meanwhile. A
   * completion the backend refuses then is rolled back from the phone's cache, the listener shows
   * the mission open again, and the refusal is reported to [RefusedWrites] (#1058).
   */
  suspend fun markCompleted(eventId: String, missionId: String): Saved<Unit>
}
