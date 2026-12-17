// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events.staff

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.FakeMembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.shift.FakeShiftRepository
import com.swent.shifter.model.shift.Shift
import com.swent.shifter.model.sync.FakeSyncTimeRepository
import com.swent.shifter.ui.components.shifts.ShiftGridTestTags
import com.swent.shifter.ui.event.ShiftPicking
import com.swent.shifter.ui.events.EventBadge
import com.swent.shifter.ui.events.EventCardFooter
import com.swent.shifter.ui.events.EventCardUi
import com.swent.shifter.ui.events.MyEventsLoader
import com.swent.shifter.ui.events.MyEventsTestTags
import com.swent.shifter.ui.events.StaffEventsViewModel
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.TimeZone
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h800dp")
class ChangeShiftsSheetTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val friday18 = shift("2026-06-19T18:00:00Z")
  private val saturday10 = shift("2026-06-20T10:00:00Z")
  private val picked = mutableListOf<String>()
  private var saves = 0
  private var cancels = 0
  private var retries = 0
  private var loads = 0
  private val defaultTimeZone = TimeZone.getDefault()

  private fun setContent(state: ChangeShiftsUiState) {
    composeTestRule.setContent {
      ShifterTheme {
        ChangeShiftsContent(
            state = state,
            onShiftPicked = { picked += it },
            onSave = { saves++ },
            onCancel = { cancels++ },
            onRetry = { retries++ },
            zone = ZoneOffset.UTC,
        )
      }
    }
  }

  private fun loaded(vararg pickedShifts: Shift) =
      ChangeShiftsUiState(
          eventId = EVENT.id,
          event = EVENT,
          shiftPicking =
              ShiftPicking(
                  listOf(friday18.slot, saturday10.slot),
                  pickedShifts.map(Shift::id).toSet(),
              ),
      )

  @Test
  fun loaded_showsTheEventTheSummaryAndSaves() {
    setContent(loaded(friday18, saturday10))

    composeTestRule
        .onNodeWithTag(ChangeShiftsTestTags.TITLE)
        .assertTextEquals("Your shifts at Summer Festival")
    composeTestRule
        .onNodeWithTag(ChangeShiftsTestTags.SUMMARY)
        .assertTextEquals("2 shifts picked: Fri 18–20, Sat 10–12")
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SAVE).assertIsEnabled().performClick()
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.CANCEL).performClick()

    assertEquals(1, saves)
    assertEquals(1, cancels)
  }

  @Test
  fun slot_tapped_reportsItsShift() {
    setContent(loaded(friday18))

    composeTestRule
        .onNodeWithTag(ShiftGridTestTags.slot(LocalDate.of(2026, 6, 19), 18))
        .performClick()

    assertEquals(listOf(friday18.id), picked)
  }

  @Test
  fun noShiftPicked_asksForOneAndCannotSave() {
    setContent(loaded())

    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.PICK_A_SHIFT).assertIsDisplayed()
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SUMMARY).assertDoesNotExist()
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SAVE).assertIsNotEnabled()
  }

  @Test
  fun loading_showsTheSpinnerAndCannotSave() {
    setContent(ChangeShiftsUiState(eventId = EVENT.id, isLoading = true))

    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.LOADING).assertIsDisplayed()
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.TITLE).assertTextEquals("Your shifts")
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SAVE).assertIsNotEnabled()
  }

  @Test
  fun saveFailure_keepsTheGridWithTheMessage() {
    setContent(loaded(friday18).copy(error = ChangeShiftsError.SAVE_FAILED))

    composeTestRule
        .onNodeWithTag(ChangeShiftsTestTags.ERROR)
        .assertTextEquals("Could not save your shifts. Please try again.")
    composeTestRule.onNodeWithTag(ShiftGridTestTags.GRID).assertIsDisplayed()
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SAVE).assertIsEnabled()
  }

  @Test
  fun loadFailure_offersToTryAgainInsteadOfSaving() {
    setContent(ChangeShiftsUiState(eventId = EVENT.id, error = ChangeShiftsError.LOAD_FAILED))

    composeTestRule
        .onNodeWithTag(ChangeShiftsTestTags.ERROR)
        .assertTextEquals("Could not load your shifts. Please try again.")
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SAVE).assertDoesNotExist()
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.RETRY).assertIsEnabled().performClick()

    assertEquals(1, retries)
  }

  @Test
  fun finalError_hidesTheLineSayingTheShiftsCanChange() {
    setContent(ChangeShiftsUiState(eventId = EVENT.id, error = ChangeShiftsError.EVENT_ENDED))

    composeTestRule
        .onNodeWithTag(ChangeShiftsTestTags.ERROR)
        .assertTextEquals("The event has ended: your shifts can no longer change.")
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SUBTITLE).assertDoesNotExist()
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.RETRY).assertDoesNotExist()
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SAVE).assertIsNotEnabled()
  }

  @Test
  fun noShifts_saysThereIsNothingToPick() {
    setContent(ChangeShiftsUiState(eventId = EVENT.id, error = ChangeShiftsError.NO_SHIFTS))

    composeTestRule
        .onNodeWithTag(ChangeShiftsTestTags.ERROR)
        .assertTextEquals("This event has no shifts to pick.")
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SAVE).assertIsNotEnabled()
  }

  @Test
  fun shiftClosed_asksToCheckAndSaveAgain() {
    setContent(loaded(friday18).copy(error = ChangeShiftsError.SHIFT_CLOSED))

    composeTestRule
        .onNodeWithTag(ChangeShiftsTestTags.ERROR)
        .assertTextEquals(
            "The organizer just closed a shift you picked. Check your shifts and save again."
        )
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SAVE).assertIsEnabled()
  }

  @Test
  fun offline_saysSo() {
    setContent(loaded(friday18).copy(error = ChangeShiftsError.OFFLINE))

    composeTestRule
        .onNodeWithTag(ChangeShiftsTestTags.ERROR)
        .assertTextEquals(
            "You are offline: your shifts could not be saved. Try again once connected."
        )
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SUBTITLE).assertIsDisplayed()
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SAVE).assertIsEnabled()
  }

  @Test
  fun saving_disablesBothButtons() {
    setContent(loaded(friday18).copy(isSaving = true))

    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SAVE).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.CANCEL).assertIsNotEnabled()
  }

  @Test
  fun changeShifts_onTheScreen_opensTheSheetAndSaves() {
    val requests = FakeMembershipRequestRepository()
    requests.add(EVENT.id, request(MembershipRequestStatus.PENDING))
    setScreen(requests)

    composeTestRule.onNodeWithTag(MyEventsTestTags.changeShifts(EVENT.id)).performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SHEET).assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(ShiftGridTestTags.slot(LocalDate.of(2026, 6, 20), 10))
        .performClick()
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SAVE).performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SHEET).assertDoesNotExist()
    val saved = runBlocking { requests.getMembershipRequest(EVENT.id, UID) }
    assertEquals(listOf(friday18.id, saturday10.id), saved?.shiftIds)
  }

  @Test
  fun changeShifts_onceAnswered_cannotSaveAndReloadsTheCardsOnCancel() {
    val requests = FakeMembershipRequestRepository()
    requests.add(EVENT.id, request(MembershipRequestStatus.ACCEPTED))
    setScreen(requests)
    val loadsBefore = loads

    composeTestRule.onNodeWithTag(MyEventsTestTags.changeShifts(EVENT.id)).performClick()
    composeTestRule.waitForIdle()
    composeTestRule
        .onNodeWithTag(ChangeShiftsTestTags.ERROR)
        .assertTextEquals(
            "The organizer has answered your application: your shifts can no longer change."
        )
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SAVE).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.CANCEL).assertIsEnabled().performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag(ChangeShiftsTestTags.SHEET).assertDoesNotExist()
    assertEquals(loadsBefore + 1, loads)
  }

  /** My Events with one pending card whose shifts can change, and the sheet over it. */
  private fun setScreen(requests: FakeMembershipRequestRepository) {
    val card =
        EventCardUi(
            id = EVENT.id,
            title = EVENT.title,
            dateLabel = "Fri 19 Jun 2026",
            timeLabel = "17:00 – 13:00",
            badge = EventBadge.PENDING_APPROVAL,
            footer = EventCardFooter.AWAITING_APPROVAL,
            canChangeShifts = true,
        )
    val changeShifts =
        ChangeShiftsViewModel(
            FakeEventRepository().apply { events += EVENT },
            requests,
            FakeShiftRepository(listOf(friday18, saturday10)),
            { UID },
            { NOW },
        )
    val staff =
        StaffEventsViewModel(
            MyEventsLoader {
              loads++
              listOf(card)
            },
            {},
            {},
            { null },
            { UID },
            FakeSyncTimeRepository(),
        )
    // The sheet reads the slots in the phone's zone.
    TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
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
    composeTestRule.waitForIdle()
  }

  private fun request(status: MembershipRequestStatus) =
      MembershipRequest(
          userId = UID,
          teamId = "team-a",
          availability = listOf(AvailabilitySlot(friday18.startAt, friday18.endAt)),
          shiftIds = listOf(friday18.id),
          status = status,
          createdAt = NOW,
      )

  @After fun restoreTimeZone() = TimeZone.setDefault(defaultTimeZone)

  private fun shift(startAt: String): Shift {
    val start = Instant.parse(startAt)
    return Shift(
        eventId = EVENT.id,
        startAt = start,
        endAt = start.plusSeconds(7_200),
        createdAt = NOW,
    )
  }

  private companion object {
    const val UID = "volunteer-1"
    val NOW: Instant = Instant.parse("2026-06-01T10:00:00Z")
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
