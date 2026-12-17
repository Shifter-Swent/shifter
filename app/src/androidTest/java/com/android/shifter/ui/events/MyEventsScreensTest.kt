// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events

import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kaspersky.kaspresso.testcases.api.testcase.TestCase
import com.swent.shifter.model.Saved
import com.swent.shifter.model.Synced
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.shift.Shift
import com.swent.shifter.model.shift.ShiftRepository
import com.swent.shifter.model.shift.ShiftSlot
import com.swent.shifter.model.sync.TestSyncTimes
import com.swent.shifter.model.team.Team
import com.swent.shifter.ui.events.organizer.OrgaEventsScreen
import com.swent.shifter.ui.events.staff.ChangeShiftsTestTags
import com.swent.shifter.ui.events.staff.ChangeShiftsViewModel
import com.swent.shifter.ui.events.staff.DeletedEventDialogTestTags
import com.swent.shifter.ui.events.staff.StaffEventsScreen
import com.swent.shifter.ui.events.staff.WithdrawDialogTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import io.github.kakaocup.compose.node.element.ComposeScreen
import io.github.kakaocup.compose.node.element.KNode
import java.time.Instant
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

class MyEventsScreen(semanticsProvider: SemanticsNodeInteractionsProvider) :
    ComposeScreen<MyEventsScreen>(semanticsProvider = semanticsProvider) {

  val staffScreen: KNode = onNode { hasTestTag(MyEventsTestTags.STAFF_SCREEN) }
  val organizerScreen: KNode = onNode { hasTestTag(MyEventsTestTags.ORGANIZER_SCREEN) }
  val subtitle: KNode = onNode { hasTestTag(MyEventsTestTags.SUBTITLE) }
  val upcomingTab: KNode = onNode { hasTestTag(MyEventsTestTags.UPCOMING_TAB) }
  val pastTab: KNode = onNode { hasTestTag(MyEventsTestTags.PAST_TAB) }
  val scanQrButton: KNode = onNode { hasTestTag(MyEventsTestTags.SCAN_QR_BUTTON) }
  val createEventButton: KNode = onNode { hasTestTag(MyEventsTestTags.CREATE_EVENT_BUTTON) }

  fun card(id: String): KNode = onNode { hasTestTag(MyEventsTestTags.eventCard(id)) }

  fun action(id: String): KNode = onNode { hasTestTag(MyEventsTestTags.eventAction(id)) }

  fun pill(id: String): KNode = onNode { hasTestTag(MyEventsTestTags.statusPill(id)) }

  fun changeShifts(id: String): KNode = onNode { hasTestTag(MyEventsTestTags.changeShifts(id)) }

  val changeShiftsSheet: KNode = onNode { hasTestTag(ChangeShiftsTestTags.SHEET) }
  val saveShifts: KNode = onNode { hasTestTag(ChangeShiftsTestTags.SAVE) }
}

/**
 * Runs both My Events screens on a device with the real [MyEventsViewModel], fed with the mock-up
 * events. Navigation is not involved: the screens only report the clicks.
 */
@RunWith(AndroidJUnit4::class)
class MyEventsScreensTest : TestCase() {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun staffScreen_deletedEvent_explainsItAndRemovesItsCard() = run {
    val removed = mutableListOf<String>()
    val opened = mutableListOf<String>()
    val deleted =
        EventCardUi(
            id = "gone",
            title = "Closing party",
            dateLabel = "Sat 14 Jun 2025",
            timeLabel = "08:00 – 14:00",
            badge = EventBadge.DELETED,
            footer = EventCardFooter.DELETED,
        )
    val viewModel =
        StaffEventsViewModel(
            { listOf(deleted) },
            EventWithdrawer {},
            { removed += it },
            { null },
            { null },
            TestSyncTimes.freshRepository(),
        )
    composeTestRule.setContent {
      ShifterTheme {
        StaffEventsScreen(
            viewModel = viewModel,
            changeShiftsViewModel = changeShiftsViewModel(InMemoryRequests(request = null)),
            avatarInitial = "J",
            onOpenEvent = { opened += it.id },
            onScanQrClick = {},
            onAvatarClick = {},
        )
      }
    }

    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard("gone")).performClick()
    composeTestRule.onNodeWithTag(DeletedEventDialogTestTags.DIALOG).assertIsDisplayed()
    assertEquals(emptyList<String>(), opened)
    composeTestRule.onNodeWithTag(DeletedEventDialogTestTags.REMOVE_BUTTON).performClick()
    composeTestRule.waitForIdle()

    assertEquals(listOf("gone"), removed)
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard("gone")).assertDoesNotExist()
  }

  @Test
  fun staffScreen_showsItsEventsSwitchesTabsAndReportsActions() = run {
    val withdrawn = mutableListOf<String>()
    val viewModel =
        StaffEventsViewModel(
            SampleMyEvents.staffLoader,
            EventWithdrawer { withdrawn += it },
            {},
            { null },
            { null },
            TestSyncTimes.freshRepository(),
        )
    val changeShifts = changeShiftsViewModel(InMemoryRequests(request = null))
    composeTestRule.setContent {
      ShifterTheme {
        StaffEventsScreen(
            viewModel = viewModel,
            changeShiftsViewModel = changeShifts,
            avatarInitial = "J",
            onOpenEvent = {},
            onScanQrClick = {},
            onAvatarClick = {},
        )
      }
    }

    ComposeScreen.onComposeScreen<MyEventsScreen>(composeTestRule) {
      step("Upcoming shows the confirmed and pending events") {
        staffScreen { assertIsDisplayed() }
        upcomingTab { assertIsSelected() }
        card("city-marathon").assertIsDisplayed()
        card("tech-summit").assertIsDisplayed()
        // The covers make the cards taller: the third one may be below the fold.
        composeTestRule
            .onNodeWithTag(MyEventsTestTags.EVENT_LIST)
            .performScrollToNode(hasTestTag(MyEventsTestTags.eventCard("beach-cleanup")))
        card("beach-cleanup").assertIsDisplayed()
        scanQrButton { assertIsDisplayed() }
      }
      step("Withdraw, once confirmed, goes through the ViewModel and removes the card") {
        // The list was scrolled down to the third card: bring the first one's button back.
        composeTestRule
            .onNodeWithTag(MyEventsTestTags.EVENT_LIST)
            .performScrollToNode(hasTestTag(MyEventsTestTags.eventAction("city-marathon")))
        action("city-marathon").performClick()
        composeTestRule.onNodeWithTag(WithdrawDialogTestTags.CONFIRM_BUTTON).performClick()
        composeTestRule.waitForIdle()
        assertEquals(listOf("city-marathon"), withdrawn)
        card("city-marathon").assertDoesNotExist()
      }
      step("A rejected application shows its badge and no Withdraw") {
        // Below the fold on a small screen: the list only composes the cards it shows.
        composeTestRule
            .onNodeWithTag(MyEventsTestTags.EVENT_LIST)
            .performScrollToNode(hasTestTag(MyEventsTestTags.eventCard("summer-festival")))
        pill("summer-festival").assertTextEquals("Rejected")
        action("summer-festival").assertDoesNotExist()
      }
      step("Past only shows ended events") {
        pastTab { performClick() }
        pastTab { assertIsSelected() }
        card("winter-food-bank").assertIsDisplayed()
        card("beach-cleanup").assertDoesNotExist()
      }
    }
  }

  @Test
  fun organizerScreen_showsItsEventsSwitchesTabsAndReportsActions() = run {
    var createClicks = 0
    val opened = mutableListOf<String>()
    val viewModel = MyEventsViewModel(SampleMyEvents.organizerLoader) { null }
    composeTestRule.setContent {
      ShifterTheme {
        OrgaEventsScreen(
            viewModel = viewModel,
            avatarInitial = "J",
            onOpenEvent = { opened += it.id },
            onCreateEventClick = { createClicks++ },
            onAvatarClick = {},
        )
      }
    }

    ComposeScreen.onComposeScreen<MyEventsScreen>(composeTestRule) {
      step("Upcoming shows the events in preparation and ongoing") {
        organizerScreen { assertIsDisplayed() }
        subtitle { assertTextEquals("Organizer View") }
        card("arts-festival").assertIsDisplayed()
        card("food-drive").assertIsDisplayed()
      }
      step("Past only shows ended events") {
        pastTab { performClick() }
        card("volunteer-fair").assertIsDisplayed()
        card("arts-festival").assertDoesNotExist()
      }
      step("A card has no action link and opens its event") {
        action("volunteer-fair").assertDoesNotExist()
        card("volunteer-fair").performClick()
        assertEquals(listOf("volunteer-fair"), opened)
      }
      step("Create my event reports its clicks") {
        createEventButton { performClick() }
        assertEquals(1, createClicks)
      }
    }
  }

  @Test
  fun changeShifts_onlyOnAPendingCardWithShifts_opensTheSheetAndSaves() = run {
    val pending =
        SampleMyEvents.staff
            .first { it.badge == EventBadge.PENDING_APPROVAL }
            .copy(id = EVENT.id, canChangeShifts = true)
    val confirmed = SampleMyEvents.staff.first { it.badge == EventBadge.CONFIRMED }
    val requests =
        InMemoryRequests(
            request =
                MembershipRequest(
                    userId = UID,
                    teamId = "team-a",
                    availability = listOf(AvailabilitySlot(SHIFT.startAt, SHIFT.endAt)),
                    shiftIds = listOf(SHIFT.id),
                    createdAt = NOW,
                )
        )
    val staff =
        StaffEventsViewModel(
            { listOf(confirmed, pending) },
            {},
            {},
            { null },
            { null },
            TestSyncTimes.freshRepository(),
        )
    val changeShifts = changeShiftsViewModel(requests)
    composeTestRule.setContent {
      ShifterTheme {
        StaffEventsScreen(
            viewModel = staff,
            changeShiftsViewModel = changeShifts,
            avatarInitial = "J",
            onOpenEvent = {},
            onScanQrClick = {},
            onAvatarClick = {},
        )
      }
    }

    ComposeScreen.onComposeScreen<MyEventsScreen>(composeTestRule) {
      step("Only the pending card offers to change its shifts") {
        changeShifts(pending.id).assertIsDisplayed()
        changeShifts(confirmed.id).assertDoesNotExist()
      }
      step("The sheet opens preset to the shifts of the request, and saves them") {
        changeShifts(pending.id).performClick()
        composeTestRule.waitForIdle()
        changeShiftsSheet { assertIsDisplayed() }
        saveShifts { performClick() }
        composeTestRule.waitForIdle()
        changeShiftsSheet { assertDoesNotExist() }
        assertEquals(listOf(listOf(SHIFT.id)), requests.saved)
      }
    }
  }

  private fun changeShiftsViewModel(requests: MembershipRequestRepository) =
      ChangeShiftsViewModel(
          object : EventRepository {
            override suspend fun createEvent(event: Event, teams: List<Team>) = event

            override suspend fun getEvent(eventId: String) = EVENT.takeIf { it.id == eventId }

            override suspend fun getEventByJoinCode(joinCode: String): Event? = null

            override suspend fun getEventsByOrganizer(organizerId: String) = emptyList<Event>()

            override suspend fun deleteEvent(eventId: String) =
                throw UnsupportedOperationException()

            override suspend fun getDeletedEvents(userId: String) =
                throw UnsupportedOperationException()

            override suspend fun removeDeletedEvent(userId: String, eventId: String) =
                throw UnsupportedOperationException()

            override suspend fun removeAllDeletedEvents(userId: String) =
                throw UnsupportedOperationException()
          },
          requests,
          object : ShiftRepository {
            override suspend fun getShifts(eventId: String) = listOf(SHIFT)

            override fun observeShifts(eventId: String) = flowOf(listOf(SHIFT))

            override suspend fun getShiftSlots(eventId: String) = listOf(SHIFT.slot)

            override suspend fun openSlot(eventId: String, slot: ShiftSlot) = SHIFT

            override suspend fun closeSlot(eventId: String, shiftId: String) = Saved(Unit)
          },
          { UID },
          { NOW },
      )

  /**
   * The volunteer's [request], the only one there is, recording the shifts each save sends. The
   * screen asks nothing else of it.
   */
  private class InMemoryRequests(private val request: MembershipRequest?) :
      MembershipRequestRepository {
    val saved = mutableListOf<List<String>>()

    override suspend fun getMembershipRequest(eventId: String, userId: String) = request

    override suspend fun updateShifts(
        eventId: String,
        userId: String,
        shiftIds: List<String>,
        availability: List<AvailabilitySlot>,
    ) {
      saved += shiftIds
    }

    override suspend fun apply(eventId: String, request: MembershipRequest) = request

    override suspend fun accept(
        eventId: String,
        userId: String,
        seen: MembershipRequestStatus?,
    ) = Unit

    override suspend fun reject(
        eventId: String,
        userId: String,
        seen: MembershipRequestStatus?,
    ) = Unit

    override suspend fun undoRejection(eventId: String, userId: String) = Unit

    override suspend fun withdraw(eventId: String, userId: String, notifyManager: Boolean) = Unit

    override suspend fun leaveEveryEvent(userId: String, alsoLeaving: Set<String>) = Unit

    override suspend fun moveToTeam(eventId: String, userId: String, teamId: String) = Unit

    override suspend fun getMembershipRequestsByEId(eventId: String) =
        emptyList<MembershipRequest>()

    override fun observeMembershipRequestsByEId(eventId: String) =
        flowOf(emptyList<MembershipRequest>())

    override suspend fun getMembershipRequestsByUId(userId: String) =
        emptyMap<String, MembershipRequest>()

    override fun observeMembershipRequestsByUId(userId: String) =
        flowOf(Synced(emptyMap<String, MembershipRequest>()))
  }

  private companion object {
    const val UID = "volunteer-1"
    val NOW: Instant = Instant.parse("2026-06-01T10:00:00Z")
    val SHIFT =
        Shift(
            eventId = "summer",
            startAt = Instant.parse("2026-06-20T10:00:00Z"),
            endAt = Instant.parse("2026-06-20T12:00:00Z"),
            createdAt = NOW,
        )
    val EVENT =
        Event(
            id = "summer",
            organizerId = "organizer-1",
            title = "Summer Festival",
            description = "",
            type = EventType.MUSIC,
            startAt = Instant.parse("2026-06-19T17:00:00Z"),
            endAt = Instant.parse("2026-06-21T13:00:00Z"),
            location = EventLocation("Lakeside Park"),
            createdAt = NOW,
        )
  }
}
