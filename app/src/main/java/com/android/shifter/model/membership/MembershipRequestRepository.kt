// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.swent.shifter.model.membership

import com.swent.shifter.model.Synced
import kotlinx.coroutines.flow.Flow

/**
 * Access to the requests volunteers send to join an event. ViewModels depend on this interface,
 * never on an implementation.
 *
 * A volunteer has at most one request per event, identified by their user id.
 *
 * A Firestore-backed implementation puts the volunteer of a request in the `volunteerIds` of each
 * of its [MembershipRequest.shiftIds] when it applies or changes the shifts, and takes them out
 * when it rejects or withdraws, finding those shifts by their volunteers as well. A rejection
 * undone or reversed puts them back in those that have not started (#200). The rules cannot require
 * both sides to be written together, so another client may leave them apart. A request chooses at
 * most 490 shifts. The in-memory fakes do not model the shifts.
 *
 * Every method throws a [MembershipRequestRepositoryException] when the operation fails.
 */
interface MembershipRequestRepository {

  /**
   * Applies to [eventId]: sends [request] as a [MembershipRequestStatus.PENDING] request, and
   * returns it with its id set to [MembershipRequest.userId].
   *
   * If the volunteer already applied to this event, that request is returned unchanged: a second
   * tap never resets an accepted or rejected request to pending.
   *
   * A Firestore-backed implementation puts the volunteer in each of [MembershipRequest.shiftIds] in
   * the same write. If one of those shifts was closed since the volunteer chose it, nothing is sent
   * and it fails with [MembershipRequestRepositoryException.ShiftClosed]; one that has started is
   * denied by the rules with [MembershipRequestRepositoryException.PermissionDenied]. More than 490
   * shifts are refused with an [IllegalArgumentException].
   */
  suspend fun apply(eventId: String, request: MembershipRequest): MembershipRequest

  /**
   * Marks the request from [userId] for [eventId] as [MembershipRequestStatus.ACCEPTED] and adds
   * the user, without duplicates, to the event participants and to the members of the team they
   * applied to ([MembershipRequest.teamId]), atomically. A request of no team (#1083) adds them to
   * the participants alone: they are in no team until [moveToTeam] puts them in one. Fails with
   * [MembershipRequestRepositoryException.Unknown] if the request or the team it names does not
   * exist. Security rules may instead deny the operation with
   * [MembershipRequestRepositoryException.PermissionDenied].
   *
   * A Firestore-backed implementation drops an APPLICATION_DECIDED (ACCEPTED) in the volunteer's
   * inbox in the same write, unless the request was accepted already or the event has no title,
   * sent by the signed-in user: without one, it fails with
   * [MembershipRequestRepositoryException.PermissionDenied] before writing anything. Accepting a
   * rejected request puts the volunteer back in their shifts, as [undoRejection] does.
   *
   * With [seen], the status the organizer decided on, a request whose status is now neither [seen]
   * nor accepted fails with [MembershipRequestRepositoryException.Conflict], writing nothing, so
   * two concurrent decisions cannot both succeed (#200). A request accepted already is accepted
   * again without effect, so a call retried after a lost answer still succeeds. Without [seen], the
   * request is accepted whatever its status.
   */
  suspend fun accept(eventId: String, userId: String, seen: MembershipRequestStatus? = null)

  /**
   * Marks the request from [userId] for [eventId] as [MembershipRequestStatus.REJECTED] and removes
   * the user from the event participants and from the members of the team they applied to, if any,
   * atomically, without deleting the request. A manager who is rejected leaves their team without a
   * manager in the same write. Other participants are preserved; if the participants document is
   * absent, an empty list is created. A team deleted since the request was sent is left alone, so
   * the request can still be rejected. Fails with [MembershipRequestRepositoryException.Unknown] if
   * the request does not exist. Security rules may instead deny the operation with
   * [MembershipRequestRepositoryException.PermissionDenied].
   *
   * A Firestore-backed implementation also deletes the position [userId] shared with that team, in
   * the same transaction (#305), whenever the team is still there to leave, and takes them out of
   * their shifts, skipping those that are gone. Those shifts are read in the transaction, so a
   * volunteer joining one at the same time makes it run again. The in-memory fakes do not model it.
   * It also drops an APPLICATION_DECIDED (REJECTED) in the volunteer's inbox, unless the request
   * was rejected already, as [accept] does.
   *
   * With [seen], a request whose status is now neither [seen] nor rejected fails with
   * [MembershipRequestRepositoryException.Conflict], writing nothing, as in [accept].
   */
  suspend fun reject(eventId: String, userId: String, seen: MembershipRequestStatus? = null)

  /**
   * Undoes the rejection of the request from [userId] for [eventId] (#200): it is
   * [MembershipRequestStatus.PENDING] again, as when it was sent, so the organizer can decide it
   * anew. The volunteer stays out of the participants and of their team until accepted.
   *
   * Only the organizer can undo a rejection, while the event runs and the team of the request, if
   * any (#1083), exists and is not being deleted: security rules deny it otherwise with
   * [MembershipRequestRepositoryException.PermissionDenied]. A request pending already is left as
   * it is, so a call retried after a lost answer still succeeds. One accepted meanwhile fails with
   * [MembershipRequestRepositoryException.Conflict] and a missing one with
   * [MembershipRequestRepositoryException.Unknown], writing nothing.
   *
   * A Firestore-backed implementation puts the volunteer back, in the same transaction, in the
   * shifts their request lists that still exist and start in more than five minutes, the margin for
   * a device clock behind the server's. The in-memory fakes do not model the shifts.
   */
  suspend fun undoRejection(eventId: String, userId: String)

  /**
   * Withdraws [userId] from [eventId]: deletes their request and removes them from the event
   * participants and from their team atomically, so they can apply again later. A manager who
   * withdraws leaves their team without a manager in the same write. Withdrawing without a request
   * does nothing. Only the volunteer themself can withdraw, and only from a pending or accepted
   * request: security rules deny anyone else, and a rejected request, with
   * [MembershipRequestRepositoryException.PermissionDenied], so a rejection cannot be undone by
   * applying again.
   *
   * A Firestore-backed implementation also deletes the position [userId] shared with that team, in
   * the same transaction (#305). Only an accepted request of a team names one to leave: withdrawing
   * a pending one, or one of no team (#1083), has no team, and so no position, to take out. It also
   * takes them out of their shifts, skipping those that are gone, read in the transaction as in
   * [reject]. It also tells the manager of the team they really leave, unless [notifyManager] is
   * false: an account being deleted withdraws from every event, and naming it in a manager's inbox
   * would copy there what the deletion is removing. The in-memory fakes model none of this.
   */
  suspend fun withdraw(eventId: String, userId: String, notifyManager: Boolean = true)

  /**
   * Takes [userId] out of every event they are still part of, for an account deletion, telling
   * nobody: a departure would copy the name being deleted into a manager's inbox. The events are
   * the ones their requests name, plus [alsoLeaving], reached only through a mission their
   * attendance preserves, from `MissionRepository.assignedMissionEvents`, read before this. The
   * missions themselves are left after it, since a check-in needs the volunteer to still be a
   * participant.
   *
   * Each event is left in one commit: the request deleted whatever its status, the participants,
   * every team of it they are in or manage, the positions shared with those teams, their chosen
   * shifts and their entry in the event's manager index. An event with nothing left to take is left
   * alone, so running this again finishes a sweep that stopped halfway. The requests are read from
   * the server, with this device's queued writes settled first.
   *
   * @throws MembershipRequestRepositoryException.PermissionDenied when [userId] is not the
   *   signed-in user, or when the backend refuses: only an account being deleted may do this.
   * @throws MembershipRequestRepositoryException when an event cannot be read or left. Every event
   *   is tried: the ones that can be left are, and the first refusal is reported once they have all
   *   been. So running it again finishes what was only interrupted, while an event the backend
   *   keeps refusing keeps failing the call, alone.
   */
  suspend fun leaveEveryEvent(userId: String, alsoLeaving: Set<String> = emptySet())

  /**
   * Moves [userId], an accepted volunteer of [eventId], into the team [teamId], in one write: they
   * leave the team their request names, when it still exists, and the missions of that team they
   * are assigned to that are neither completed nor over, so the missions they already worked keep
   * their attendance. A volunteer of no team (#1083) leaves neither a team nor a mission, so they
   * stay on the General missions they were given. Their request names [teamId] from then on, so a
   * later withdrawal leaves the new team. When their request names [teamId] already, they are only
   * put back among its members if they are missing from them, e.g. after a member was removed from
   * the team directly.
   *
   * Only the organizer can move a volunteer: security rules deny anyone else with
   * [MembershipRequestRepositoryException.PermissionDenied]. A request that is missing or not
   * accepted, a volunteer who manages their team, a [teamId] that does not exist, or a request that
   * changed team during the move are reported as [MembershipRequestRepositoryException.Unknown].
   * Trying again does not help a manager: callers do not offer the move to one, whose management is
   * taken away first. [teamId] must not be blank.
   *
   * A Firestore-backed implementation also deletes the position [userId] shared with the team they
   * leave. The in-memory fakes do not model it, nor the missions.
   */
  suspend fun moveToTeam(eventId: String, userId: String, teamId: String)

  /**
   * Replaces the chosen shifts of the request from [userId] for [eventId] with [shiftIds], and its
   * availability with [availability], the slots of those shifts joined back to back, as the caller
   * computes them for [apply]. [availability] must not be empty.
   *
   * Only the volunteer themself can change their shifts, and only while the request is
   * [MembershipRequestStatus.PENDING]: a request that is missing, accepted or rejected is refused
   * with [MembershipRequestRepositoryException.Unknown], and a chosen shift closed since the
   * volunteer chose it with [MembershipRequestRepositoryException.ShiftClosed]. Security rules deny
   * with [MembershipRequestRepositoryException.PermissionDenied] anyone else, a new shift that has
   * started, and a change once the event has ended or while the team is being deleted. More than
   * 490 [shiftIds] are refused with an [IllegalArgumentException].
   *
   * A Firestore-backed implementation moves the volunteer between the shifts in the same write,
   * skipping a shift they leave that no longer exists. A shift they keep is not written: if the
   * organizer took them out of it, they stay out, as it may have started.
   */
  suspend fun updateShifts(
      eventId: String,
      userId: String,
      shiftIds: List<String>,
      availability: List<AvailabilitySlot>,
  )

  /**
   * Returns the request from [userId] for [eventId], or null if they have not applied. Only the
   * volunteer themself and the event organizer can read it: security rules deny anyone else with
   * [MembershipRequestRepositoryException.PermissionDenied].
   */
  suspend fun getMembershipRequest(eventId: String, userId: String): MembershipRequest?

  /**
   * Returns all requests for [eventId], or an empty list if there are none. A request that cannot
   * be read is left out, so one malformed document, e.g. with a `shiftIds` that is not a list of
   * strings, does not hide the others from the organizer.
   *
   * With Firestore's default persistent cache, an offline query may return cached data, including
   * an empty or stale list, rather than throwing
   * [MembershipRequestRepositoryException.Unavailable].
   */
  suspend fun getMembershipRequestsByEId(eventId: String): List<MembershipRequest>

  /**
   * Emits the requests [getMembershipRequestsByEId] returns, then again each time one is sent,
   * decided, withdrawn or changed, so the organizer sees them without reloading. A request that
   * cannot be read is left out the same way. A backend failure ends the flow with a
   * [MembershipRequestRepositoryException].
   */
  fun observeMembershipRequestsByEId(eventId: String): Flow<List<MembershipRequest>>

  /**
   * Returns all requests from [userId] across events, keyed by the parent event ID, or an empty map
   * if there are none. Each request's document ID remains the user ID.
   *
   * With Firestore's default persistent cache, an offline query may return cached data, including
   * an empty or stale map, rather than throwing [MembershipRequestRepositoryException.Unavailable].
   */
  suspend fun getMembershipRequestsByUId(userId: String): Map<String, MembershipRequest>

  /**
   * Emits the requests from [userId], keyed by event, then again each time one is sent, decided,
   * withdrawn or changed, so the volunteer sees the organizer's decision without reloading (#739).
   * Offline, they come from the cache, marked [Synced.fromCache], which may miss requests never
   * read on this phone, and come again once the backend confirms them, changed or not. Unlike
   * [getMembershipRequestsByUId], a request that cannot be read, or that belongs to no event, is
   * left out rather than failing, so the listener never ends on one. A backend failure ends the
   * flow with a [MembershipRequestRepositoryException], and only [userId] themself may follow their
   * requests.
   */
  fun observeMembershipRequestsByUId(userId: String): Flow<Synced<Map<String, MembershipRequest>>>
}
