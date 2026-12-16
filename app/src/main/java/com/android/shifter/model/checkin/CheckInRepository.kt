// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.checkin

import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * Records and observes the check-ins of the volunteers to their missions. ViewModels depend on this
 * interface, never on an implementation.
 *
 * Rules every implementation enforces:
 * - Only a volunteer in the mission's
 *   [assigneeIds][com.swent.shifter.model.mission.Mission.assigneeIds] can be checked in.
 * - A [CheckInMethod.SELF] check-in is recorded by the volunteer themself; a
 *   [CheckInMethod.MANAGER] check-in by the manager of the mission's team or by the organizer.
 * - There is at most one check-in per volunteer and mission.
 * - A check-in is final: it can be neither modified nor deleted, by anyone, so it stays a reliable
 *   record of who was present.
 * - Only the organizer, the manager of the mission's team and the volunteer themself can read a
 *   check-in.
 *
 * Whether a volunteer is close enough and on time to check in automatically is not decided here:
 * the zone is a circle around the point of the mission's
 * [location][com.swent.shifter.model.mission.Mission.location] (a mission without one, or with a
 * place kept by its address alone, has no automatic check-in).
 *
 * Every method throws, or every flow fails with, a [CheckInRepositoryException] when the operation
 * fails.
 */
interface CheckInRepository {

  /**
   * Checks [userId] in to the mission [missionId] of [eventId] with [method], as having happened at
   * [occurredAt] on this device: when the volunteer arrived, or when the manager tapped. The
   * backend sets [CheckIn.checkedInAt] and [CheckIn.checkedInBy] to the time it receives the
   * check-in and to the signed-in user, so a caller cannot record it in someone else's name.
   * [occurredAt] is kept as [CheckIn.occurredAt], so a check-in made offline keeps its time once
   * synced; it cannot be before the mission's check-in window opens.
   *
   * [volunteerName] names the volunteer when a [CheckInMethod.MANAGER] check-in is refused after
   * its caller stopped waiting, e.g. once the screen that made it is closed: the refusal is then
   * told to the user by the whole app ([com.swent.shifter.model.RefusedWrites]), as no screen is
   * left to say it (#391). Null when the name is not known.
   *
   * @throws CheckInRepositoryException.AlreadyCheckedIn if [userId] is already checked in to the
   *   mission; the existing check-in is left unchanged.
   * @throws CheckInRepositoryException.NotAllowed if the rules above deny it.
   */
  suspend fun checkIn(
      eventId: String,
      missionId: String,
      userId: String,
      method: CheckInMethod,
      occurredAt: Instant,
      volunteerName: String? = null,
  )

  /**
   * Emits every check-in of the mission [missionId] of [eventId], then again each time one is
   * added, for the attendance view. Emits an empty list when nobody is checked in yet.
   *
   * A check-in written on this device but not confirmed yet is emitted as [CheckIn.pending], then
   * again once the backend confirms it, or without it if the backend refuses it.
   */
  fun observeCheckIns(eventId: String, missionId: String): Flow<List<CheckIn>>

  /**
   * The check-ins of the mission [missionId] of [eventId], read once: from the backend when it can
   * be reached, so a check-in made on another phone since is counted, else from what this device
   * has, its check-ins not sent yet included and marked [CheckIn.pending]. Empty when nobody is
   * checked in. Unlike the first value of [observeCheckIns], it is never an older copy kept on the
   * device while the backend can be reached.
   */
  suspend fun getCheckIns(eventId: String, missionId: String): List<CheckIn>

  /**
   * Emits the check-ins of [userId] to every mission of [eventId], then again each time one is
   * added, so Planning can show which missions are done and automatic check-in never tries the same
   * mission twice. Emits an empty list when they have none.
   *
   * A check-in whose write is still pending (offline, or before the backend has set
   * [CheckIn.checkedInAt]) is emitted too, marked [CheckIn.pending] and with an estimated
   * [CheckIn.checkedInAt], so a check-in is never tried twice.
   */
  fun observeMyCheckIns(eventId: String, userId: String): Flow<List<CheckIn>>
}
