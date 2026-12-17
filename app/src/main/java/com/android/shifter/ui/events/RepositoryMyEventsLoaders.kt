// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events

import android.util.Log
import com.swent.shifter.model.Synced
import com.swent.shifter.model.event.DeletedEvent
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.EventRepositoryException
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.team.TeamRepository
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Loads the events the signed-in user organizes, for the organizer view.
 *
 * Offline, the read answers from the cache, which is empty on a new phone. So [cards] asks the
 * server again when it finds no event, and says the empty answer comes from the cache until the
 * server confirms it: offline it cannot, and the answer stays marked as the cache's.
 */
class OrganizerEventsLoader(
    private val eventRepository: EventRepository,
    private val currentUserId: () -> String?,
    private val now: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : MyEventsLoader {

  override suspend fun load(): List<EventCardUi> =
      cardsOf(eventRepository.getEventsByOrganizer(signedInUser(currentUserId)))

  override fun cards(): Flow<Synced<List<EventCardUi>>> = flow {
    val userId = signedInUser(currentUserId)
    val cards = cardsOf(eventRepository.getEventsByOrganizer(userId))
    if (cards.isNotEmpty()) {
      emit(Synced(cards))
      return@flow
    }
    emit(Synced(cards, fromCache = true))
    try {
      emit(Synced(cardsOf(eventRepository.getEventsByOrganizerFromServer(userId))))
    } catch (_: EventRepositoryException.Unavailable) {
      // Offline: the empty answer stays marked as the cache's.
    }
  }

  private fun cardsOf(events: List<Event>): List<EventCardUi> {
    val now = now()
    val zone = zone()
    return events.map { it to it.toOrganizerCard(now, zone) }.inDisplayOrder()
  }
}

/**
 * Loads the events the signed-in user takes part in or applied to, for the staff view.
 *
 * Participation is read from the user's membership requests: an accepted request makes them a
 * volunteer of the event, a pending one shows it as awaiting approval, and a rejected one as
 * rejected, so the volunteer sees the organizer's decision (#603). Pending and rejected requests
 * whose event is over are left out, since the user never took part in it. A pending request that
 * names shifts lets the user change them.
 *
 * The events their organizer deleted show as cards of their own, from the notices left for the user
 * (#802). The notices are read with each build, not followed: one left meanwhile shows at the next.
 * The ones whose event is over are removed in [cleanupScope], which outlives the build, so that
 * waiting for the server never holds the cards back.
 *
 * [cards] follows the requests, so a decision taken while My Events is open shows at once (#739):
 * each change builds the cards again. Changes that come during a build wait for it, and only the
 * last of them is built.
 */
class StaffEventsLoader(
    private val eventRepository: EventRepository,
    private val membershipRequestRepository: MembershipRequestRepository,
    private val teamRepository: TeamRepository,
    private val currentUserId: () -> String?,
    private val now: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val cleanupScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : MyEventsLoader {

  /** The notices whose removal is running, so that a new build does not start it again. */
  private val removing: MutableSet<String> = ConcurrentHashMap.newKeySet()

  override suspend fun load(): List<EventCardUi> = cards().first().value

  override fun cards(): Flow<Synced<List<EventCardUi>>> = flow {
    val userId = signedInUser(currentUserId)
    emitAll(
        membershipRequestRepository
            .observeMembershipRequestsByUId(userId)
            // Some metadata changes, such as a write of this phone confirmed, change neither the
            // requests nor where they come from: no need to read every event again for them.
            .distinctUntilChanged()
            .conflate()
            .map { Synced(cardsOf(it.value, userId), it.fromCache) }
    )
  }

  /** The cards of [requests], the requests of [userId] keyed by event. */
  private suspend fun cardsOf(
      requests: Map<String, MembershipRequest>,
      userId: String,
  ): List<EventCardUi> = coroutineScope {
    val now = now()
    val zone = zone()
    val notices = async { deletedNoticesOf(userId, now) }
    val eventCards =
        requests
            .map { (eventId, request) ->
              async {
                val accepted = request.status == MembershipRequestStatus.ACCEPTED
                // An event deleted since the request was sent has nothing left to show.
                val event =
                    eventRepository.getEvent(eventId)?.takeIf { accepted || !isOver(it, now) }
                // Only someone accepted can manage a team, so the others are not asked about one.
                val manages = event != null && accepted && managesATeam(eventId, userId)
                val pickedShifts = request.shiftIds.isNotEmpty()
                event?.let {
                  it.startAt to it.toStaffCard(request.status, manages, now, zone, pickedShifts)
                }
              }
            }
            .awaitAll()
            .filterNotNull()
    val deleted = notices.await()
    // An interrupted deletion leaves the notice and the event: the notice wins, so the event does
    // not show twice under the same id.
    val noticeIds = deleted.map { it.eventId }.toSet()
    (eventCards.filter { (_, card) -> card.id !in noticeIds } +
            deleted.map { it.startAt to it.toDeletedCard(zone) })
        .inStartOrder()
  }

  /**
   * The notices of the events [userId] was in that their organizer deleted (#802), without the ones
   * whose event is over: those are removed here, since nothing is left to tell the user about them.
   *
   * The notices are not worth losing the cards for: when they cannot be read the list is shown
   * without them, and when an expired one cannot be removed it is only hidden.
   */
  private suspend fun deletedNoticesOf(userId: String, now: Instant): List<DeletedEvent> {
    val (current, expired) =
        try {
          eventRepository.getDeletedEvents(userId).partition { it.endAt.isAfter(now) }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.e(TAG, "Could not read the deleted events", e)
          return emptyList()
        }
    expired.forEach { removeExpired(userId, it.eventId) }
    return current
  }

  /**
   * Removes the expired notice of [eventId] without making the build wait for it: offline, the
   * delete only returns once the server confirmed it, and the cards would wait just as long. The
   * removal goes on in [cleanupScope] and is safe to replay, since the notice is keyed by the
   * event's id. A removal still running is not started a second time by the next build.
   */
  private fun removeExpired(userId: String, eventId: String) {
    if (!removing.add(eventId)) return
    cleanupScope.launch {
      try {
        eventRepository.removeDeletedEvent(userId, eventId)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Could not remove the expired notice of $eventId", e)
      } finally {
        removing.remove(eventId)
      }
    }
  }

  /**
   * Whether [userId] manages a team of [eventId], and false when that cannot be read.
   *
   * The teams are read per event, so one event answering badly would otherwise take the whole list
   * down with it, events that did load included. Falling back to "not a manager" only drops the
   * role label from the card: it grants nothing, since the Overview asks again before showing any
   * attendance. The other way round would be the dangerous one.
   */
  private suspend fun managesATeam(eventId: String, userId: String): Boolean =
      try {
        teamRepository.getTeamsManagedBy(eventId, userId).isNotEmpty()
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        false
      }
}

/** Withdraws the signed-in user from an event, through their membership request. */
class MembershipEventWithdrawer(
    private val membershipRequestRepository: MembershipRequestRepository,
    private val currentUserId: () -> String?,
) : EventWithdrawer {

  override suspend fun withdraw(eventId: String) {
    membershipRequestRepository.withdraw(eventId, signedInUser(currentUserId))
  }
}

/** Removes the notice of a deleted event the signed-in user was in, from their own notices. */
class EventDeletedNoticeRemover(
    private val eventRepository: EventRepository,
    private val currentUserId: () -> String?,
) : DeletedEventRemover {

  override suspend fun remove(eventId: String) {
    eventRepository.removeDeletedEvent(signedInUser(currentUserId), eventId)
  }
}

private const val TAG = "MyEventsLoaders"

private fun signedInUser(currentUserId: () -> String?): String =
    checkNotNull(currentUserId()) { "My Events needs a signed-in user" }
