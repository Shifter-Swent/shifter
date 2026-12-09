// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.location

import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.EventRepositoryException
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * A team of an event the signed-in user may share their position with, as a volunteer of it or as
 * its manager, or the event's [STAFF_CHANNEL] as its organizer, as [LiveLocationRepository]
 * addresses it, together with the event's period.
 *
 * Whose position it is never appears: a user can only ever write their own.
 *
 * [startAt] and [endAt] are the event's period. A session for this target publishes only within it
 * and stops starting new work at [endAt], rather than waiting for the coordinator's next
 * eligibility refresh; see [LiveLocationSessions.of], which also covers the one write Firestore may
 * still send after the end. They are part of the target's identity, so an event whose period is
 * edited makes a different target and the coordinator restarts its session on the new window.
 */
data class LiveLocationTarget(
    val eventId: String,
    val teamId: String,
    val startAt: Instant,
    val endAt: Instant,
) {

  /** Whether this is the [STAFF_CHANNEL] of its event rather than one of its teams. */
  val isStaffChannel: Boolean
    get() = teamId == STAFF_CHANNEL

  companion object {
    /**
     * The channel where the organizer of an event shares their position, read by the event's
     * managers (#889), used in place of a team id: the organizer belongs to no team. No team has
     * this id: teams get Firestore's 20-character ids, and `firestore.rules` refuse a team created
     * under it.
     */
    const val STAFF_CHANNEL = "staff"
  }
}

/**
 * Where the signed-in user may share their position, which is half of the sharing: it reads nothing
 * from the device and writes nothing, so a [LiveLocationPublisher] session per target is the
 * caller's job.
 *
 * Consent is not part of it, being read elsewhere and passed to [LiveLocationPublisher.publish]:
 * the targets are the same whether sharing is on or off, and a session starting with it off still
 * has a position to take out.
 */
fun interface LiveLocationTargets {

  /**
   * The pairs eligible at the moment of the call, without duplicates, empty when there is none.
   *
   * **A snapshot, not a subscription**: an event starting or ending, a request accepted, a
   * volunteer moved between teams or appointed manager all change the answer, and none of it is
   * reported here. Refreshing it, and ending the sessions of the targets that drop out, is the
   * coordinator's job.
   *
   * **A stale snapshot is no permission to go on publishing.** `firestore.rules` are wider than
   * this resolver, accepting a position until an hour after the event ends, so a session kept past
   * eligibility may well keep succeeding and track a volunteer whose event is over.
   */
  suspend fun eligible(): List<LiveLocationTarget>
}

/**
 * The eligible targets read from the repositories: the teams the signed-in user belongs to or
 * manages, in the events they were accepted into, and the [LiveLocationTarget.STAFF_CHANNEL] of the
 * events they organize, while those events are running.
 *
 * Each condition comes from the one place that can answer it:
 * - **The event**, from an accepted [com.swent.shifter.model.membership.MembershipRequest]: a
 *   volunteer cannot list the participants of an event, so their own request is the only record of
 *   staffing it.
 * - **The team**, from [TeamRepository.getTeamsOfMember] and [TeamRepository.getTeamsManagedBy],
 *   never from
 *   [MembershipRequest.teamId][com.swent.shifter.model.membership.MembershipRequest.teamId], which
 *   records what they applied to and an organizer may have changed since. `firestore.rules` check
 *   the membership or the management itself, so anything else would offer targets whose writes are
 *   refused. A user in several teams of one event gets one target per team.
 * - **The period**, from [Event.startAt] and [Event.endAt], the two fields the rules check.
 *   [Event.status] is deliberately ignored, as the rules ignore it, so an organizer who forgets to
 *   mark their event ongoing does not stop their volunteers being located. The hour of margin the
 *   rules allow on each side is not taken: sharing starts with the event, never before it.
 *
 * **The teams they lead as well as the ones they staff** (#888). A manager is never a member of the
 * team they lead, so its manager's position is accepted by the rules on
 * [managerId][com.swent.shifter.model.team.Team.managerId] rather than on the members: the team's
 * volunteers and the event's other managers read it. A manager is appointed among the accepted
 * volunteers, so their own accepted request still names the event. A document where the two overlap
 * gives one target, not two.
 *
 * **The staff channel of the events they organize** (#889). An organizer belongs to no team, so
 * they share in their event's [LiveLocationTarget.STAFF_CHANNEL], which the event's managers read.
 * Their events come from [EventRepository.getEventsByOrganizer], the [Event.organizerId] the rules
 * check, with the same period as the teams. An organizer who also staffs another organizer's event
 * gets the targets of both.
 *
 * An event or a team deleted since the request was sent simply has no target: Firestore keeps the
 * request under the deleted event.
 *
 * @param currentUserId the signed-in user's id, or null when nobody is signed in.
 * @param now the clock telling which events are running, replaceable in tests.
 */
class RepositoryLiveLocationTargets(
    private val eventRepository: EventRepository,
    private val membershipRequestRepository: MembershipRequestRepository,
    private val teamRepository: TeamRepository,
    private val currentUserId: () -> String?,
    private val now: () -> Instant = Instant::now,
) : LiveLocationTargets {

  /**
   * Reads the accepted requests, then each event and its teams in parallel, and meanwhile the
   * events the user organizes.
   *
   * A failure to read the requests propagates: there is no list of events to work from at all, and
   * the caller decides whether to try again. A failure to read the organized events only loses the
   * staff channels, as one event does its own teams in [targetsIn].
   */
  override suspend fun eligible(): List<LiveLocationTarget> = coroutineScope {
    val userId = currentUserId() ?: return@coroutineScope emptyList()
    val now = now()
    val organized = async { staffChannelsOf(userId, now) }
    val staffed =
        membershipRequestRepository
            .getMembershipRequestsByUId(userId)
            .filterValues { it.status == MembershipRequestStatus.ACCEPTED }
            .map { (eventId, _) -> async { targetsIn(eventId, userId, now) } }
            .awaitAll()
            .flatten()
    (staffed + organized.await())
        // Guards against the same pair arriving twice, which two sessions would publish twice over:
        // a backend answering a team twice, or a team listing its manager among its members.
        .distinct()
  }

  /**
   * The staff channels of the events [userId] organizes that are running at [now], and none when
   * those events cannot be read. As in [targetsIn], only the repository's own failures are
   * swallowed.
   */
  private suspend fun staffChannelsOf(userId: String, now: Instant): List<LiveLocationTarget> {
    val events =
        try {
          eventRepository.getEventsByOrganizer(userId)
        } catch (_: EventRepositoryException) {
          emptyList()
        }
    return events
        .filter { it.isRunning(now) }
        .map { LiveLocationTarget(it.id, LiveLocationTarget.STAFF_CHANNEL, it.startAt, it.endAt) }
  }

  /**
   * The teams of [eventId] that [userId] staffs or manages, which they may share their position
   * with at [now], and none when the event cannot be read.
   *
   * Each event is read on its own, so one answering badly loses its own targets instead of taking
   * the whole list down with it. A failure is therefore indistinguishable from ineligibility: an
   * event briefly unreadable, offline for a moment, drops out of the result and comes back on a
   * later call, so a caller must not read its absence as the event having ended. The same holds
   * within an event for its two queries of teams: one failing loses only its own teams, so a query
   * about the teams a user manages never stops their sessions as a volunteer, nor the converse.
   *
   * Only the two repositories' own failures are swallowed, so cancellation propagates, and so does
   * a programming error - a blank id reaching a query, say - rather than passing for a volunteer
   * who happens to be ineligible.
   */
  private suspend fun targetsIn(
      eventId: String,
      userId: String,
      now: Instant,
  ): List<LiveLocationTarget> {
    val event =
        try {
          eventRepository.getEvent(eventId)
        } catch (_: EventRepositoryException) {
          null
        }
    if (event == null || !event.isRunning(now)) return emptyList()
    return coroutineScope {
      listOf(
              async { teamsOrNone { teamRepository.getTeamsOfMember(eventId, userId) } },
              async { teamsOrNone { teamRepository.getTeamsManagedBy(eventId, userId) } },
          )
          .awaitAll()
          .flatten()
    }
        .map { LiveLocationTarget(eventId, it.id, event.startAt, event.endAt) }
  }

  /** The teams [query] reads, or none when the team repository fails. */
  private suspend fun teamsOrNone(query: suspend () -> List<Team>): List<Team> =
      try {
        query()
      } catch (_: TeamRepositoryException) {
        emptyList()
      }
}

/**
 * Whether the event is in progress at [now], both bounds included, as `firestore.rules` read it
 * from the same two fields. An event ending before it starts is never running.
 */
private fun Event.isRunning(now: Instant): Boolean = now in startAt..endAt
