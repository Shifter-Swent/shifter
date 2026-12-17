// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events

import com.swent.shifter.model.Synced
import com.swent.shifter.model.event.DeletedEvent
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.EventRepositoryException
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.FakeMembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepositoryException
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepositoryException
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepositoryMyEventsLoadersTest {

  private val now = Instant.parse("2025-06-01T10:00:00Z")
  private val zone = ZoneId.of("Europe/Paris")
  private val events = FakeEventRepository()
  private val requests = FakeMembershipRequestRepository()
  private val teams = FakeTeamRepository()

  private val upcoming = testEvent(id = "upcoming")
  private val past =
      testEvent(id = "past", startAt = "2025-05-01T08:00:00Z", endAt = "2025-05-01T10:00:00Z")

  private fun organizerLoader(userId: String? = "organizer") =
      OrganizerEventsLoader(events, { userId }, { now }, { zone })

  /** The expired notices are removed in the test's background scope, run with [runCurrent]. */
  private fun TestScope.staffLoader(
      userId: String? = "volunteer",
      repository: EventRepository = events,
  ) = StaffEventsLoader(repository, requests, teams, { userId }, { now }, { zone }, backgroundScope)

  private fun request(status: MembershipRequestStatus) =
      MembershipRequest(
          id = "volunteer",
          userId = "volunteer",
          teamId = "bar",
          availability = listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(3600))),
          status = status,
          createdAt = Instant.EPOCH,
      )

  @Test
  fun organizer_loadsOnlyTheEventsOfTheSignedInUser() = runTest {
    events.events += listOf(past, upcoming, testEvent(id = "other").copy(organizerId = "someone"))

    val cards = organizerLoader().load()

    assertEquals(listOf("upcoming", "past"), cards.map { it.id })
    assertEquals(listOf(EventBadge.IN_PREPARATION, EventBadge.ENDED), cards.map { it.badge })
    assertTrue(cards.all { it.footer == EventCardFooter.ORGANIZER })
  }

  /** [events] as the organizer's phone holds them: none in its cache, all on the server. */
  private fun emptyCache(server: suspend () -> List<Event> = { events.events }) =
      object : EventRepository by events {
        override suspend fun getEventsByOrganizer(organizerId: String) = emptyList<Event>()

        override suspend fun getEventsByOrganizerFromServer(organizerId: String) = server()
      }

  @Test
  fun organizerCards_withEvents_areNotMarkedAsTheCaches() = runTest {
    events.events += upcoming

    val cards = organizerLoader().cards().toList()

    assertEquals(listOf(Synced(organizerLoader().load())), cards)
  }

  @Test
  fun organizerCards_emptyCache_showItThenWhatTheServerHolds() = runTest {
    events.events += upcoming
    val loader = OrganizerEventsLoader(emptyCache(), { "organizer" }, { now }, { zone })

    val cards = loader.cards().toList()

    assertEquals(Synced(emptyList<EventCardUi>(), fromCache = true), cards.first())
    assertEquals(listOf("upcoming"), cards.last().value.map { it.id })
    assertFalse(cards.last().fromCache)
  }

  @Test
  fun organizerCards_emptyCache_serverConfirmsNone_areNoLongerTheCaches() = runTest {
    val loader = OrganizerEventsLoader(emptyCache(), { "organizer" }, { now }, { zone })

    val cards = loader.cards().toList()

    assertEquals(
        listOf(Synced(emptyList<EventCardUi>(), fromCache = true), Synced(emptyList())),
        cards,
    )
  }

  @Test
  fun organizerCards_emptyCache_offline_stayMarkedAsTheCaches() = runTest {
    val offline =
        emptyCache(server = { throw EventRepositoryException.Unavailable(Exception("offline")) })
    val loader = OrganizerEventsLoader(offline, { "organizer" }, { now }, { zone })

    val cards = loader.cards().toList()

    assertEquals(listOf(Synced(emptyList<EventCardUi>(), fromCache = true)), cards)
  }

  @Test
  fun staffCards_requestsFromTheCache_areMarkedAsTheCaches() = runTest {
    events.events += upcoming
    requests.add("upcoming", request(MembershipRequestStatus.ACCEPTED))
    requests.requestsFromCache = true

    val cards = staffLoader().cards().first()

    assertTrue(cards.fromCache)
    assertEquals(listOf("upcoming"), cards.value.map { it.id })
  }

  @Test
  fun staff_showsAcceptedPendingAndRejectedEvents() = runTest {
    events.events += listOf(upcoming, past, testEvent(id = "pending"), testEvent(id = "rejected"))
    requests.add("upcoming", request(MembershipRequestStatus.ACCEPTED))
    requests.add("past", request(MembershipRequestStatus.ACCEPTED))
    requests.add("pending", request(MembershipRequestStatus.PENDING))
    requests.add("rejected", request(MembershipRequestStatus.REJECTED))

    val cards = staffLoader().load().associate { it.id to it.badge }

    assertEquals(
        mapOf(
            "upcoming" to EventBadge.CONFIRMED,
            "pending" to EventBadge.PENDING_APPROVAL,
            "rejected" to EventBadge.REJECTED,
            "past" to EventBadge.ENDED,
        ),
        cards,
    )
  }

  @Test
  fun staffCards_requestDecidedWhileFollowed_showsEachDecision() = runTest {
    events.events += upcoming
    requests.add("upcoming", request(MembershipRequestStatus.PENDING))
    val badges = mutableListOf<EventBadge>()

    // Decides the request once the pending card is shown, then rejects it once accepted.
    staffLoader()
        .cards()
        .map { cards -> cards.value.single().badge }
        .onEach { badge ->
          badges += badge
          when (badge) {
            EventBadge.PENDING_APPROVAL -> requests.accept("upcoming", "volunteer")
            EventBadge.CONFIRMED -> requests.reject("upcoming", "volunteer")
            else -> Unit
          }
        }
        .first { it == EventBadge.REJECTED }

    assertEquals(
        listOf(EventBadge.PENDING_APPROVAL, EventBadge.CONFIRMED, EventBadge.REJECTED),
        badges,
    )
  }

  @Test
  fun staff_namesTheRoleOfEachAcceptedEventAndAsksNothingForTheOthers() = runTest {
    events.events += listOf(upcoming, past, testEvent(id = "pending"))
    requests.add("upcoming", request(MembershipRequestStatus.ACCEPTED))
    requests.add("past", request(MembershipRequestStatus.ACCEPTED))
    requests.add("pending", request(MembershipRequestStatus.PENDING))
    // They manage a team of the event that is over, and none of the one to come.
    teams.teams +=
        Team(
            id = "bar",
            eventId = "past",
            name = "Bar",
            description = "",
            icon = "wine",
            managerId = "volunteer",
            createdAt = now,
        )

    val cards = staffLoader().load().associate { it.id to it.footer }

    assertEquals(
        mapOf(
            "upcoming" to EventCardFooter.VOLUNTEER,
            // Managing a team is still their role on an event that is over.
            "past" to EventCardFooter.MANAGER,
            "pending" to EventCardFooter.AWAITING_APPROVAL,
        ),
        cards,
    )
  }

  @Test
  fun staff_whenTheTeamsCannotBeRead_stillListsTheEventsWithoutTheRole() = runTest {
    events.events += listOf(upcoming, past)
    requests.add("upcoming", request(MembershipRequestStatus.ACCEPTED))
    requests.add("past", request(MembershipRequestStatus.ACCEPTED))
    teams.failure = TeamRepositoryException.Unavailable()

    val cards = staffLoader().load()

    // The events did load, so they are listed; only the role they are labelled with is lost.
    assertEquals(listOf("upcoming", "past"), cards.map { it.id })
    assertEquals(listOf(EventBadge.CONFIRMED, EventBadge.ENDED), cards.map { it.badge })
    assertTrue(cards.all { it.footer == EventCardFooter.VOLUNTEER })
  }

  @Test
  fun staff_whenTheTeamReadIsCancelled_cancelsTheLoad() = runTest {
    events.events += upcoming
    requests.add("upcoming", request(MembershipRequestStatus.ACCEPTED))
    // Cancellation is not a failure to fall back from: it must carry on up.
    teams.failure = CancellationException("cancelled")

    val failure = runCatching { staffLoader().load() }.exceptionOrNull()

    assertTrue("got $failure", failure is CancellationException)
  }

  @Test
  fun staff_withOnlyAPendingRequest_asksForNoTeamAtAll() = runTest {
    events.events += testEvent(id = "pending")
    requests.add("pending", request(MembershipRequestStatus.PENDING))
    // A query would throw this: nobody awaiting approval manages a team yet.
    teams.failure = TeamRepositoryException.Unavailable()

    val cards = staffLoader().load()

    assertEquals(listOf(EventCardFooter.AWAITING_APPROVAL), cards.map { it.footer })
  }

  @Test
  fun staff_letsOnlyAPendingRequestWithShiftsChangeThem() = runTest {
    events.events += testEvent(id = "pending-shifts")
    events.events += testEvent(id = "pending-whole-event")
    events.events += testEvent(id = "accepted-shifts")
    events.events += testEvent(id = "rejected-shifts")
    val withShifts = { status: MembershipRequestStatus ->
      request(status).copy(shiftIds = listOf("shift-1"))
    }
    requests.add("pending-shifts", withShifts(MembershipRequestStatus.PENDING))
    requests.add("pending-whole-event", request(MembershipRequestStatus.PENDING))
    requests.add("accepted-shifts", withShifts(MembershipRequestStatus.ACCEPTED))
    requests.add("rejected-shifts", withShifts(MembershipRequestStatus.REJECTED))

    val cards = staffLoader().load().associate { it.id to it.canChangeShifts }

    assertEquals(
        mapOf(
            "pending-shifts" to true,
            "pending-whole-event" to false,
            "accepted-shifts" to false,
            "rejected-shifts" to false,
        ),
        cards,
    )
  }

  @Test
  fun staff_withARejectedRequest_saysTheOrganizerDeclinedIt() = runTest {
    events.events += testEvent(id = "rejected")
    requests.add("rejected", request(MembershipRequestStatus.REJECTED))
    // A query would throw this: someone rejected manages no team.
    teams.failure = TeamRepositoryException.Unavailable()

    val card = staffLoader().load().single()

    assertEquals(EventBadge.REJECTED, card.badge)
    assertEquals(EventCardFooter.DECLINED, card.footer)
  }

  @Test
  fun staff_leavesOutPendingAndRejectedRequestsOfOverEventsAndDeletedEvents() = runTest {
    events.events += listOf(past, past.copy(id = "pastRejected"))
    requests.add("past", request(MembershipRequestStatus.PENDING))
    requests.add("pastRejected", request(MembershipRequestStatus.REJECTED))
    requests.add("deleted", request(MembershipRequestStatus.ACCEPTED))

    assertEquals(emptyList<EventCardUi>(), staffLoader().load())
  }

  @Test
  fun staff_withoutRequestsLoadsNoEvent() = runTest {
    requests.add("upcoming", request(MembershipRequestStatus.ACCEPTED).copy(userId = "someone"))

    assertEquals(emptyList<EventCardUi>(), staffLoader().load())
  }

  private fun notice(
      id: String = "deleted",
      endAt: String = "2025-06-14T12:00:00Z",
  ) =
      DeletedEvent(
          eventId = id,
          title = "Closing party",
          startAt = Instant.parse("2025-06-14T06:00:00Z"),
          endAt = Instant.parse(endAt),
      )

  private fun leaveNotices(vararg notices: DeletedEvent) {
    events.deletedEvents["volunteer"] = notices.toMutableList()
  }

  @Test
  fun staff_showsTheEventsTheirOrganizerDeleted() = runTest {
    events.events += upcoming
    requests.add("upcoming", request(MembershipRequestStatus.ACCEPTED))
    leaveNotices(notice())

    val cards = staffLoader().load()

    assertEquals(listOf("upcoming", "deleted"), cards.map { it.id })
    assertEquals(EventBadge.DELETED, cards.last().badge)
    assertEquals("Closing party", cards.last().title)
  }

  @Test
  fun staff_withoutAnyRequest_stillShowsTheDeletedEvents() = runTest {
    leaveNotices(notice())

    assertEquals(listOf("deleted"), staffLoader().load().map { it.id })
  }

  @Test
  fun staff_whenTheEventIsStillThere_showsOnlyTheNotice() = runTest {
    // A deletion interrupted half way leaves the notice and the event.
    events.events += upcoming.copy(id = "deleted")
    requests.add("deleted", request(MembershipRequestStatus.ACCEPTED))
    leaveNotices(notice())

    val card = staffLoader().load().single()

    assertEquals(EventBadge.DELETED, card.badge)
  }

  @Test
  fun staff_withAnExpiredNotice_hidesAndRemovesIt() = runTest {
    leaveNotices(notice("expired", endAt = "2025-06-01T10:00:00Z"), notice("current"))

    val cards = staffLoader().load()
    runCurrent()

    assertEquals(listOf("current"), cards.map { it.id })
    assertEquals(listOf("current"), events.deletedEvents["volunteer"]?.map { it.eventId })
  }

  @Test
  fun staff_whenTheRemovalOfAnExpiredNoticeNeverReturns_stillShowsTheOtherCards() = runTest {
    // Offline, a delete only returns once the server confirmed it.
    events.events += upcoming
    requests.add("upcoming", request(MembershipRequestStatus.ACCEPTED))
    leaveNotices(notice("expired", endAt = "2025-06-01T10:00:00Z"), notice("current"))
    val removals = mutableListOf<String>()
    val hanging =
        object : EventRepository by events {
          override suspend fun removeDeletedEvent(userId: String, eventId: String) {
            removals += eventId
            awaitCancellation()
          }
        }

    val loader = staffLoader(repository = hanging)
    val cards = loader.load()
    runCurrent()
    loader.load()
    runCurrent()

    assertEquals(listOf("upcoming", "current"), cards.map { it.id })
    // A second build does not start the removal again while the first one is running.
    assertEquals(listOf("expired"), removals)
  }

  @Test
  fun staff_whenAnExpiredNoticeCannotBeRemoved_stillShowsTheList() = runTest {
    events.events += upcoming
    requests.add("upcoming", request(MembershipRequestStatus.ACCEPTED))
    leaveNotices(notice("expired", endAt = "2025-06-01T10:00:00Z"), notice("current"))
    val failing =
        object : EventRepository by events {
          override suspend fun removeDeletedEvent(userId: String, eventId: String) =
              throw EventRepositoryException.Unavailable(Exception("offline"))
        }

    val cards = staffLoader(repository = failing).load()
    runCurrent()

    assertEquals(listOf("upcoming", "current"), cards.map { it.id })
  }

  @Test
  fun staff_whenTheNoticesCannotBeRead_stillShowsTheEvents() = runTest {
    events.events += upcoming
    requests.add("upcoming", request(MembershipRequestStatus.ACCEPTED))
    val failing =
        object : EventRepository by events {
          override suspend fun getDeletedEvents(userId: String): List<DeletedEvent> =
              throw EventRepositoryException.Unavailable(Exception("offline"))
        }

    val cards = staffLoader(repository = failing).load()

    assertEquals(listOf("upcoming"), cards.map { it.id })
  }

  @Test
  fun staff_whenTheNoticeReadIsCancelled_cancelsTheLoad() = runTest {
    val cancelling =
        object : EventRepository by events {
          override suspend fun getDeletedEvents(userId: String): List<DeletedEvent> =
              throw CancellationException("cancelled")
        }

    val failure = runCatching { staffLoader(repository = cancelling).load() }.exceptionOrNull()

    assertTrue("got $failure", failure is CancellationException)
  }

  @Test
  fun loaders_failWithoutASignedInUserAndQueryNothing() = runTest {
    // A query would throw these instead of the expected IllegalStateException.
    events.failure = EventRepositoryException.Unavailable(RuntimeException("queried"))
    requests.failure = MembershipRequestRepositoryException.Unavailable()

    val organizerError = runCatching { organizerLoader(null).load() }.exceptionOrNull()
    val staffError = runCatching { staffLoader(null).load() }.exceptionOrNull()

    assertTrue(organizerError is IllegalStateException)
    assertTrue(staffError is IllegalStateException)
  }

  @Test
  fun loaders_letRepositoryErrorsThroughForTheViewModelToReport() = runTest {
    events.failure = EventRepositoryException.Unavailable(RuntimeException("offline"))
    requests.add("upcoming", request(MembershipRequestStatus.ACCEPTED))

    val organizerError = runCatching { organizerLoader().load() }.exceptionOrNull()
    val staffError = runCatching { staffLoader().load() }.exceptionOrNull()

    // Coroutines may rethrow a copy of the exception, so only its type is checked.
    assertTrue(organizerError is EventRepositoryException.Unavailable)
    assertTrue(staffError is EventRepositoryException.Unavailable)
  }

  @Test
  fun withdrawer_withdrawsTheSignedInUserFromTheEvent() = runTest {
    requests.add("upcoming", request(MembershipRequestStatus.ACCEPTED))
    requests.participants["upcoming"] = mutableSetOf("volunteer", "other")

    MembershipEventWithdrawer(requests) { "volunteer" }.withdraw("upcoming")

    assertEquals(
        emptyMap<String, MembershipRequest>(),
        requests.getMembershipRequestsByUId("volunteer"),
    )
    assertEquals(setOf("other"), requests.participants["upcoming"])
  }

  @Test
  fun noticeRemover_removesTheNoticeOfTheSignedInUser() = runTest {
    leaveNotices(notice("deleted"), notice("other"))
    events.deletedEvents["someone"] = mutableListOf(notice("deleted"))

    EventDeletedNoticeRemover(events) { "volunteer" }.remove("deleted")

    assertEquals(listOf("other"), events.deletedEvents["volunteer"]?.map { it.eventId })
    assertEquals(listOf("deleted"), events.deletedEvents["someone"]?.map { it.eventId })
  }

  @Test
  fun noticeRemover_failsWithoutASignedInUserAndRemovesNothing() = runTest {
    leaveNotices(notice("deleted"))

    val error = runCatching { EventDeletedNoticeRemover(events) { null }.remove("deleted") }

    assertTrue(error.exceptionOrNull() is IllegalStateException)
    assertEquals(listOf("deleted"), events.deletedEvents["volunteer"]?.map { it.eventId })
  }

  @Test
  fun withdrawer_failsWithoutASignedInUserAndWithdrawsNobody() = runTest {
    requests.add("upcoming", request(MembershipRequestStatus.ACCEPTED))

    val error = runCatching { MembershipEventWithdrawer(requests) { null }.withdraw("upcoming") }

    assertTrue(error.exceptionOrNull() is IllegalStateException)
    assertEquals(setOf("upcoming"), requests.getMembershipRequestsByUId("volunteer").keys)
  }
}
