// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.membership

import java.time.Instant

/**
 * A volunteer's application to take part in an event, stored under the event they applied to.
 *
 * The event is not a property: it is the parent document of the request. The volunteer and the team
 * they picked are referenced by id alone; copying their profiles here would go stale the moment
 * they change them.
 *
 * @property id the backend document id, empty until the request has been created.
 * @property teamId the team of the event the volunteer applies to, or null for none (#1083). A
 *   volunteer belongs to at most one team per event, so they apply to one at most, and accepting
 *   the request makes them a member of it. Accepting a request of no team makes them a participant
 *   of the event alone, until the organizer moves them into a team.
 * @property availability when the volunteer can work. Never empty: an organizer needs at least one
 *   declared time window before the request can be scheduled. With shifts, it is the slots of the
 *   chosen shifts, joined back to back.
 * @property shiftIds ids of the shifts of the event the volunteer chose (see `Shift`), empty when
 *   they chose none, e.g. for an event without shifts or a request sent before shifts existed.
 */
data class MembershipRequest(
    val id: String = "",
    val userId: String,
    val teamId: String?,
    val availability: List<AvailabilitySlot>,
    val shiftIds: List<String> = emptyList(),
    val status: MembershipRequestStatus = MembershipRequestStatus.PENDING,
    val createdAt: Instant,
) {
  init {
    require(teamId == null || teamId.isNotBlank()) {
      "MembershipRequest must name its team by a non-blank id, or name none"
    }
    require(availability.isNotEmpty()) {
      "MembershipRequest must contain at least one availability slot"
    }
  }
}

/** A stretch of time a volunteer declared themselves available for. */
data class AvailabilitySlot(val startAt: Instant, val endAt: Instant)

/** Where a [MembershipRequest] stands: an organizer accepts it or rejects it. */
enum class MembershipRequestStatus {
  PENDING,
  ACCEPTED,
  REJECTED,
}
