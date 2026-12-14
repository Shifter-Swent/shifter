// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.mission

import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.schedule.TimeSlot
import com.swent.shifter.model.schedule.cover
import com.swent.shifter.model.shift.Shift
import com.swent.shifter.model.shift.ShiftRepository
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.displayNames

/**
 * Someone who may be assigned to a mission.
 *
 * @property name their display name, or null when it cannot be shown.
 * @property shifts the slots of the shifts they are in, empty when they chose none, or null when
 *   the event has no shifts: they can then be picked at any time.
 */
data class AssigneeOption(val id: String, val name: String?, val shifts: List<TimeSlot>?) {

  /** Whether they cannot work a mission during [slot], which their shifts do not cover. */
  fun isOutsideShifts(slot: TimeSlot): Boolean = shifts?.cover(slot) == false
}

/** Finds who may be assigned to a mission. */
fun interface AssigneeCandidates {

  /**
   * Returns who may be assigned to a mission of the team [teamId] of the event [eventId], or of
   * "General" when [teamId] is null, sorted by name.
   */
  suspend fun load(eventId: String, teamId: String?): List<AssigneeOption>
}

/**
 * [AssigneeCandidates] read from the repositories: the members of the team, or the accepted
 * participants of the event for a "General" mission. Only the organizer creates General missions,
 * and only they may read every membership request of the event.
 *
 * Their shifts are read from the event's shifts rather than from their requests, which a manager
 * may not read. A name that cannot be read leaves the person without a name rather than failing the
 * whole list.
 */
class RepositoryAssigneeCandidates(
    private val teamRepository: TeamRepository,
    private val membershipRequestRepository: MembershipRequestRepository,
    private val shiftRepository: ShiftRepository,
    private val userRepository: UserRepository,
) : AssigneeCandidates {

  override suspend fun load(eventId: String, teamId: String?): List<AssigneeOption> {
    val ids =
        if (teamId == null) {
          membershipRequestRepository
              .getMembershipRequestsByEId(eventId)
              .filter { it.status == MembershipRequestStatus.ACCEPTED }
              .map { it.userId }
        } else {
          teamRepository.getTeam(eventId, teamId)?.memberIds.orEmpty()
        }
    val shifts = shiftRepository.getShifts(eventId)
    val names = userRepository.displayNames(ids)
    return ids.distinct()
        .map { AssigneeOption(it, names[it], shifts.chosenBy(it)) }
        .sortedWith(compareBy(nullsLast()) { it.name?.lowercase() })
  }

  /**
   * The slots [userId] chose among these shifts, or null when there are none: in an event without
   * shifts, anyone can work at any time, but in one with shifts, someone who chose none cannot
   * work, as in the proposed schedule.
   */
  private fun List<Shift>.chosenBy(userId: String): List<TimeSlot>? =
      if (isEmpty()) null
      else filter { userId in it.volunteerIds }.map { TimeSlot(it.startAt, it.endAt) }
}
