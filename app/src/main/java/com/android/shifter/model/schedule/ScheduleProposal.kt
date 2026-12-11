// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.schedule

import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.isCompleted
import java.time.Duration
import java.time.Instant

/**
 * A stretch of time a volunteer can work, such as one of the shifts they chose.
 *
 * @property start when the slot starts.
 * @property end when the slot ends, strictly after [start].
 */
data class TimeSlot(val start: Instant, val end: Instant) {
  init {
    require(start < end) { "A time slot must end after it starts" }
  }

  /** Whether all the time from [from] to [to] is within this slot. */
  fun covers(from: Instant, to: Instant): Boolean = start <= from && to <= end
}

/** The slot from [start] to [end], or null when it does not end after it starts. */
fun timeSlotOrNull(start: Instant, end: Instant): TimeSlot? =
    if (start < end) TimeSlot(start, end) else null

/**
 * Whether someone free during these slots is free during all of [slot]: slots that touch or overlap
 * count as one, as in [proposeSchedule].
 */
fun List<TimeSlot>.cover(slot: TimeSlot): Boolean =
    merged(this).any { it.covers(slot.start, slot.end) }

/**
 * A volunteer the schedule can propose for missions.
 *
 * @property userId id of the volunteer's `/users` document, unique among the candidates; it also
 *   breaks the ties between volunteers with as many hours.
 * @property teamIds ids of the teams of the event the volunteer belongs to.
 * @property slots when the volunteer can work, taken from their request's availability, the slots
 *   of the shifts they chose (see [scheduleCandidates]), in any order. Slots that touch or overlap
 *   may be listed separately.
 */
data class ScheduleCandidate(
    val userId: String,
    val teamIds: Set<String>,
    val slots: List<TimeSlot>,
)

/**
 * What [proposeSchedule] suggests on top of the current assignments; accepting it only adds people,
 * it never replaces anyone.
 *
 * @property proposed for each mission id, the ids of the volunteers proposed in addition to its
 *   assignees, in the order they were chosen. A mission with nobody proposed is left out.
 * @property unfilled for each mission id, how many spots are still empty once the proposed
 *   volunteers are added. A mission with no empty spot is left out.
 */
data class ScheduleProposal(
    val proposed: Map<String, List<String>> = emptyMap(),
    val unfilled: Map<String, Int> = emptyMap(),
)

/**
 * Proposes volunteers among the [candidates] for the empty spots of the [missions] of an event.
 *
 * The missions are gone through by [Mission.startAt], then by [Mission.id] for those that start at
 * the same time, so the result does not depend on the order of [missions]. A mission completed at
 * [now] (see [isCompleted]) is skipped. A mission already started, from its start included, gets
 * nobody, but its empty spots still go to [ScheduleProposal.unfilled], so the organizer can finish
 * it by hand. A mission with more assignees than it needs is left out, and keeps them all.
 *
 * A candidate is proposed for an upcoming mission only if:
 * - they belong to the mission's team: General missions (no team) are never filled, so their empty
 *   spots always go to [ScheduleProposal.unfilled];
 * - the union of their slots covers the whole mission, slots that touch or overlap being merged;
 * - no mission they are assigned to, General ones included, or proposed for in this run, overlaps
 *   it. Two missions that only touch, one ending when the other starts, do not overlap. Every
 *   mission counts, with or without a team or a place, unlike [Mission.conflictsWith], and past or
 *   completed ones too, so a volunteer is never booked twice;
 * - they are not already assigned to it.
 *
 * Among the candidates of a mission, the one with the fewest hours, assigned and proposed across
 * the [missions], goes first, and a tie goes to the smallest [ScheduleCandidate.userId]. The hours
 * of a mission are its planned length, from [Mission.startAt] to [Mission.endAt], past and
 * completed missions included. Nobody is ever removed from a mission: the spots still empty go to
 * [ScheduleProposal.unfilled]. Running it again once the proposal is accepted proposes nobody new.
 *
 * @param now the current time, passed in so the tests can fix it.
 * @throws IllegalArgumentException when two [candidates] have the same [ScheduleCandidate.userId],
 *   since one volunteer would then be proposed twice.
 */
fun proposeSchedule(
    missions: List<Mission>,
    candidates: List<ScheduleCandidate>,
    now: Instant,
): ScheduleProposal {
  require(candidates.map { it.userId }.toSet().size == candidates.size) {
    "Each candidate must have a distinct userId"
  }
  val loads = candidates.map { candidate -> Load(candidate, missions) }
  val proposed = mutableMapOf<String, List<String>>()
  val unfilled = mutableMapOf<String, Int>()
  for (mission in missions.sortedWith(compareBy({ it.startAt }, { it.id }))) {
    var open = mission.volunteersNeeded - mission.assigneeIds.size
    if (isCompleted(mission.completed, mission.endAt, now) || open <= 0) continue
    if (now < mission.startAt && mission.teamId != null) {
      val chosen =
          loads
              .filter { it.canTake(mission) }
              .sortedWith(compareBy({ it.seconds }, { it.candidate.userId }))
              .take(open)
      chosen.forEach { it.take(mission) }
      if (chosen.isNotEmpty()) proposed[mission.id] = chosen.map { it.candidate.userId }
      open -= chosen.size
    }
    if (open > 0) unfilled[mission.id] = open
  }
  return ScheduleProposal(proposed, unfilled)
}

/**
 * A candidate and the missions they hold in this run, the ones they are assigned to or proposed
 * for.
 */
private class Load(val candidate: ScheduleCandidate, missions: List<Mission>) {
  private val held = missions.filter { candidate.userId in it.assigneeIds }.toMutableList()

  private val free = merged(candidate.slots)

  /** The hours held, in seconds, kept up to date by [take] so a sort reads it without a sum. */
  var seconds: Long = held.sumOf { it.lengthInSeconds() }
    private set

  /** Holds [mission] too, as proposed in this run. */
  fun take(mission: Mission) {
    held += mission
    seconds += mission.lengthInSeconds()
  }

  fun canTake(mission: Mission): Boolean =
      mission.teamId in candidate.teamIds &&
          candidate.userId !in mission.assigneeIds &&
          free.any { it.covers(mission.startAt, mission.endAt) } &&
          held.none { it.overlaps(mission) }
}

/** The planned length of this mission, past or completed alike. */
private fun Mission.lengthInSeconds(): Long = Duration.between(startAt, endAt).seconds

/**
 * [slots] in order of start, the ones that touch or overlap merged into one: "Sat 10–12" and "Sat
 * 12–14" give "Sat 10–14".
 */
fun merged(slots: List<TimeSlot>): List<TimeSlot> {
  val result = mutableListOf<TimeSlot>()
  for (slot in slots.sortedBy { it.start }) {
    val last = result.lastOrNull()
    if (last != null && slot.start <= last.end) {
      result[result.lastIndex] = TimeSlot(last.start, maxOf(last.end, slot.end))
    } else {
      result += slot
    }
  }
  return result
}
