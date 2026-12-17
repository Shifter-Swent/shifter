// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.model.membership.FakeMembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestRepositoryException
import com.swent.shifter.model.shift.FakeShiftRepository
import com.swent.shifter.model.sync.FakeSyncTimeRepository
import com.swent.shifter.ui.components.ActionFailure
import com.swent.shifter.ui.components.OfflineNoticeTestTags
import com.swent.shifter.ui.components.isIndeterminateSpinner
import com.swent.shifter.ui.components.time.formatLastSynced
import com.swent.shifter.ui.events.staff.ChangeShiftsViewModel
import com.swent.shifter.ui.events.staff.DeletedEventDialogTestTags
import com.swent.shifter.ui.events.staff.StaffEventsContent
import com.swent.shifter.ui.events.staff.StaffEventsScreen
import com.swent.shifter.ui.events.staff.WithdrawDialogTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class StaffEventsContentTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val upcoming = SampleMyEvents.staff.filter { it.badge != EventBadge.ENDED }
  private val past = SampleMyEvents.staff.filter { it.badge == EventBadge.ENDED }

  private val withdrawn = mutableListOf<String>()
  private val removedDeleted = mutableListOf<String>()
  private val opened = mutableListOf<EventCardUi>()
  private var scanQrClicks = 0
  private var avatarClicks = 0
  private var refreshes = 0
  private val changedShifts = mutableListOf<String>()
  private var errorsShown = 0

  /** The state shown, which a test changes as the ViewModel would. */
  private var shown by mutableStateOf(MyEventsUiState())

  private fun setContent(initial: MyEventsUiState) {
    shown = initial
    composeTestRule.setContent { Content() }
  }

  @Composable
  private fun Content() {
    ShifterTheme {
      StaffEventsContent(
          state = shown,
          avatarInitial = "J",
          onTabSelected = { shown = shown.copy(selectedTab = it) },
          onWithdraw = { withdrawn += it },
          onOpenEvent = { opened += it },
          onScanQrClick = { scanQrClicks++ },
          onAvatarClick = { avatarClicks++ },
          onRefresh = { refreshes++ },
          onChangeShifts = { changedShifts += it },
          onRemoveDeleted = { removedDeleted += it },
          onErrorShown = {
            errorsShown++
            shown = shown.copy(failedWithdrawal = null, failedRemoval = null)
          },
      )
    }
  }

  /** The screen driven by [viewModel], with a Change my shifts sheet of its own. */
  private fun setScreen(viewModel: StaffEventsViewModel) {
    val changeShifts =
        ChangeShiftsViewModel(
            FakeEventRepository(),
            FakeMembershipRequestRepository(),
            FakeShiftRepository(),
            { "volunteer" },
        )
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
  }

  @Test
  fun withdrawing_disablesWithdrawOnThatCardOnly() {
    val (pending, other) = upcoming.filter { it.canWithdraw }.take(2)
    setContent(
        MyEventsUiState(upcoming = listOf(pending, other), withdrawingIds = setOf(pending.id))
    )

    composeTestRule
        .onNodeWithTag(MyEventsTestTags.eventAction(pending.id))
        .assertIsNotEnabled()
        .assertContentDescriptionEquals("Withdrawing…")
    composeTestRule
        .onNodeWithTag(MyEventsTestTags.eventAction(other.id))
        .assertIsEnabled()
        .assertTextEquals("Withdraw")
  }

  @Test
  fun withdraw_whenItFails_showsTheSnackbar() {
    setContent(
        MyEventsUiState(upcoming = upcoming, failedWithdrawal = ActionFailure("city-marathon"))
    )

    composeTestRule.onNodeWithText(WITHDRAW_FAILED).assertIsDisplayed()
    composeTestRule.onNodeWithText(RETRY).assertIsDisplayed()
    // The card stays, to withdraw from it again.
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard("city-marathon")).assertExists()
  }

  @Test
  fun withdraw_refused_showsTheSnackbarWithoutRetry() {
    setContent(
        MyEventsUiState(
            upcoming = upcoming,
            failedWithdrawal = ActionFailure("city-marathon", retryable = false),
        )
    )

    composeTestRule.onNodeWithText(WITHDRAW_FAILED).assertIsDisplayed()
    composeTestRule.onNodeWithText(RETRY).assertDoesNotExist()
  }

  @Test
  fun retry_runsTheWithdrawAgain() {
    setContent(
        MyEventsUiState(upcoming = upcoming, failedWithdrawal = ActionFailure("city-marathon"))
    )

    composeTestRule.onNodeWithText(RETRY).performClick()

    composeTestRule.runOnIdle {
      assertEquals(listOf("city-marathon"), withdrawn)
      assertEquals(1, errorsShown)
    }
    composeTestRule.onNodeWithText(WITHDRAW_FAILED).assertDoesNotExist()
  }

  @Test
  @Config(qualifiers = "w360dp-h720dp")
  fun pull_onTheEventList_refreshes() {
    setContent(MyEventsUiState(upcoming = upcoming, past = past))

    composeTestRule.onNodeWithTag(MyEventsTestTags.EVENT_LIST).performTouchInput { swipeDown() }

    composeTestRule.runOnIdle { assertEquals(1, refreshes) }
  }

  @Test
  @Config(qualifiers = "w360dp-h720dp")
  fun pull_onTheEmptyState_refreshes() {
    setContent(MyEventsUiState())

    composeTestRule.onNodeWithTag(MyEventsTestTags.EMPTY_STATE).assertIsDisplayed()
    // From the middle of the screen, inside the message's list, to its bottom.
    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).performTouchInput {
      swipeDown(startY = centerY, endY = bottom)
    }

    composeTestRule.runOnIdle { assertEquals(1, refreshes) }
  }

  @Test
  @Config(qualifiers = "w360dp-h720dp")
  fun pull_onTheScreen_reloadsTheEvents() {
    var loads = 0
    val viewModel =
        StaffEventsViewModel(
            loader = {
              loads++
              upcoming
            },
            withdrawer = {},
            deletedEventRemover = {},
            covers = { null },
            currentUserId = { null },
            syncTimes = FakeSyncTimeRepository(),
        )
    setScreen(viewModel)
    composeTestRule.waitForIdle()
    assertEquals(1, loads)

    composeTestRule.onNodeWithTag(MyEventsTestTags.EVENT_LIST).performTouchInput { swipeDown() }
    composeTestRule.waitForIdle()

    composeTestRule.runOnIdle { assertEquals(2, loads) }
  }

  @Test
  @Config(qualifiers = "w360dp-h720dp")
  fun retry_whenTheWithdrawFailsAgain_showsTheSnackbarAgain() {
    val leaving = upcoming.first { it.badge != EventBadge.REJECTED }
    val requests = mutableListOf<String>()
    // Fails at once, without suspending, as an offline backend may.
    val viewModel =
        StaffEventsViewModel(
            loader = { upcoming },
            withdrawer = {
              requests += it
              throw MembershipRequestRepositoryException.Unavailable()
            },
            deletedEventRemover = {},
            covers = { null },
            currentUserId = { null },
            syncTimes = FakeSyncTimeRepository(),
        )
    setScreen(viewModel)

    composeTestRule.onNodeWithTag(MyEventsTestTags.eventAction(leaving.id)).performClick()
    // Withdraw asks first (#796); Retry does not ask again, as the user already confirmed.
    composeTestRule.onNodeWithTag(WithdrawDialogTestTags.CONFIRM_BUTTON).performClick()
    composeTestRule.onNodeWithText(WITHDRAW_FAILED).assertIsDisplayed()
    composeTestRule.onNodeWithText(RETRY).performClick()

    composeTestRule.onNodeWithText(WITHDRAW_FAILED).assertIsDisplayed()
    composeTestRule.runOnIdle { assertEquals(listOf(leaving.id, leaving.id), requests) }
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard(leaving.id)).assertExists()
  }

  private fun lastSynced() =
      composeTestRule.onNodeWithTag(OfflineNoticeTestTags.LAST_SYNCED, useUnmergedTree = true)

  @Test
  fun offline_afterASync_saysWhenTheEventsLastSynced() {
    val syncedAt = Instant.now().minus(Duration.ofMinutes(20))
    setContent(MyEventsUiState(upcoming = upcoming, offline = true, lastSyncedAt = syncedAt))

    composeTestRule.onNodeWithTag(MyEventsTestTags.OFFLINE_NOTICE).assertIsDisplayed()
    val resources = ApplicationProvider.getApplicationContext<Context>().resources
    lastSynced()
        .assertTextEquals(
            formatLastSynced(resources, syncedAt, Instant.now(), ZoneId.systemDefault())
        )
    // The cards stay under the notice.
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard(upcoming.first().id)).assertExists()
  }

  @Test
  fun offline_neverSynced_saysNoTime() {
    setContent(MyEventsUiState(upcoming = upcoming, offline = true))

    composeTestRule.onNodeWithTag(MyEventsTestTags.OFFLINE_NOTICE).assertIsDisplayed()
    lastSynced().assertDoesNotExist()
  }

  @Test
  fun online_showsNoNotice() {
    setContent(MyEventsUiState(upcoming = upcoming, lastSyncedAt = Instant.now()))

    composeTestRule.onNodeWithTag(MyEventsTestTags.OFFLINE_NOTICE).assertDoesNotExist()
    lastSynced().assertDoesNotExist()
  }

  @Test
  fun reloading_withCards_keepsThemWithoutASpinner() {
    // An automatic reload, e.g. on coming back: only a pull shows the spinner.
    setContent(MyEventsUiState(upcoming = upcoming, isLoading = true))

    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard(upcoming.first().id)).assertExists()
    composeTestRule.onAllNodes(isIndeterminateSpinner).assertCountEquals(0)
  }

  @Test
  fun loading_withoutCards_showsOnlyTheCentredSpinner() {
    setContent(MyEventsUiState(isLoading = true))

    composeTestRule.onNodeWithTag(MyEventsTestTags.LOADING).assertIsDisplayed()
    composeTestRule.onAllNodes(isIndeterminateSpinner).assertCountEquals(1)
  }

  @Test
  @OptIn(ExperimentalTestApi::class)
  fun refreshAction_onACard_refreshes() {
    setContent(MyEventsUiState(upcoming = upcoming))

    // A card that opens is focused as a whole; one awaiting approval, by its title.
    composeTestRule
        .onNodeWithTag(MyEventsTestTags.eventCard("city-marathon"), useUnmergedTree = true)
        .performCustomAccessibilityActionWithLabel("Refresh")
    val pending = upcoming.first { it.id == "beach-cleanup" }
    composeTestRule
        .onNodeWithText(pending.title, useUnmergedTree = true)
        .performCustomAccessibilityActionWithLabel("Refresh")

    composeTestRule.runOnIdle { assertEquals(2, refreshes) }
  }

  @Test
  fun failedReload_keepsTheCardsWithTheError() {
    setContent(MyEventsUiState(upcoming = upcoming, loadFailed = true))

    composeTestRule.onNodeWithTag(MyEventsTestTags.ERROR).assertIsDisplayed()
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard(upcoming.first().id)).assertExists()
  }

  /** Scrolls the list to the card [id], which the taller cards with a cover may push off screen. */
  private fun scrollToCard(id: String) {
    composeTestRule
        .onNodeWithTag(MyEventsTestTags.EVENT_LIST)
        .performScrollToNode(hasTestTag(MyEventsTestTags.eventCard(id)))
  }

  @Test
  fun opening_showsTheHeaderAndTheUpcomingCards() {
    setContent(MyEventsUiState(upcoming = upcoming, past = past))

    composeTestRule.onNodeWithTag(MyEventsTestTags.TITLE).assertTextEquals("My Events")
    composeTestRule.onNodeWithTag(MyEventsTestTags.SUBTITLE).assertDoesNotExist()
    composeTestRule.onNodeWithTag(MyEventsTestTags.UPCOMING_TAB).assertIsSelected()
    upcoming.forEach {
      scrollToCard(it.id)
      composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard(it.id)).assertExists()
    }
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard(past.first().id)).assertDoesNotExist()
  }

  @Test
  fun cards_showTheirStatusAndRole() {
    setContent(MyEventsUiState(upcoming = upcoming))

    composeTestRule
        .onNodeWithTag(MyEventsTestTags.statusPill("city-marathon"))
        .assertTextEquals("Confirmed")
    roleOf("city-marathon").assertIsDisplayed()
    scrollToCard("beach-cleanup")
    composeTestRule
        .onNodeWithTag(MyEventsTestTags.statusPill("beach-cleanup"))
        .assertTextEquals("Pending")
        .assertIsDisplayed()
    roleOf("beach-cleanup").assertIsDisplayed()
    scrollToCard("summer-festival")
    composeTestRule
        .onNodeWithTag(MyEventsTestTags.statusPill("summer-festival"))
        .assertTextEquals("Rejected")
    roleOf("summer-festival").assertDoesNotExist()
  }

  /** The role "Volunteer" on the card [id]. */
  private fun roleOf(id: String) =
      composeTestRule.onNode(
          hasText("Volunteer") and hasAnyAncestor(hasTestTag(MyEventsTestTags.eventCard(id)))
      )

  @Test
  fun lastCard_staysAboveTheFloatingButtons() {
    setContent(MyEventsUiState(upcoming = upcoming))

    composeTestRule
        .onNodeWithTag(MyEventsTestTags.EVENT_LIST)
        .performScrollToIndex(upcoming.lastIndex)

    val lastCard =
        composeTestRule
            .onNodeWithTag(MyEventsTestTags.eventCard(upcoming.last().id))
            .getBoundsInRoot()
    val button = composeTestRule.onNodeWithTag(MyEventsTestTags.SCAN_QR_BUTTON).getBoundsInRoot()
    assertTrue(
        "the last card (bottom ${lastCard.bottom}) must end above the button (top ${button.top})",
        lastCard.bottom <= button.top,
    )
  }

  /**
   * Taps Withdraw on the card of [id] through its click action: scrolled into view, a card's button
   * may sit under the floating buttons, which would take a touch.
   */
  private fun tapWithdraw(id: String) {
    composeTestRule
        .onNodeWithTag(MyEventsTestTags.EVENT_LIST)
        .performScrollToNode(hasTestTag(MyEventsTestTags.eventAction(id)))
    composeTestRule
        .onNodeWithTag(MyEventsTestTags.eventAction(id))
        .performSemanticsAction(SemanticsActions.OnClick)
  }

  private fun dialog() = composeTestRule.onNodeWithTag(WithdrawDialogTestTags.DIALOG)

  private fun confirm() =
      composeTestRule.onNodeWithTag(WithdrawDialogTestTags.CONFIRM_BUTTON).performClick()

  @Test
  fun withdraw_asksFirstWithoutWithdrawingNorOpeningTheEvent() {
    setContent(MyEventsUiState(upcoming = upcoming))

    composeTestRule
        .onNodeWithTag(MyEventsTestTags.eventAction("city-marathon"))
        .assertTextEquals("Withdraw")
        .performClick()

    dialog().assertIsDisplayed()
    composeTestRule.onNodeWithText("Withdraw from City Marathon 2025?").assertIsDisplayed()
    assertEquals(emptyList<String>(), withdrawn)
    assertEquals(emptyList<EventCardUi>(), opened)
  }

  @Test
  fun confirmingTheWithdrawal_reportsTheEventIdOnceAndCloses() {
    setContent(MyEventsUiState(upcoming = upcoming))
    tapWithdraw("city-marathon")

    confirm()

    assertEquals(listOf("city-marathon"), withdrawn)
    dialog().assertDoesNotExist()
    assertEquals(emptyList<EventCardUi>(), opened)
  }

  @Test
  fun cancellingTheWithdrawal_withdrawsNothing() {
    setContent(MyEventsUiState(upcoming = upcoming))
    tapWithdraw("city-marathon")

    composeTestRule.onNodeWithTag(WithdrawDialogTestTags.CANCEL_BUTTON).performClick()

    dialog().assertDoesNotExist()
    assertEquals(emptyList<String>(), withdrawn)
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard("city-marathon")).assertExists()
  }

  @Test
  fun withdrawDialog_saysWhatWithdrawingDoes() {
    val manager = upcoming.first { it.id == "city-marathon" }.copy(footer = EventCardFooter.MANAGER)
    setContent(MyEventsUiState(upcoming = upcoming))

    tapWithdraw("beach-cleanup")
    composeTestRule.onNodeWithText(PENDING, substring = true).assertIsDisplayed()
    composeTestRule.onNodeWithTag(WithdrawDialogTestTags.CANCEL_BUTTON).performClick()

    tapWithdraw("city-marathon")
    composeTestRule.onNodeWithText(ACCEPTED, substring = true).assertIsDisplayed()
    composeTestRule.onNodeWithText(MANAGER, substring = true).assertDoesNotExist()

    shown = shown.copy(upcoming = listOf(manager) + upcoming.drop(1))
    composeTestRule.onNodeWithText(MANAGER, substring = true).assertIsDisplayed()
  }

  @Test
  fun anApplicationAcceptedWhileAsking_saysWhatLeavingDoes() {
    setContent(MyEventsUiState(upcoming = upcoming))
    tapWithdraw("beach-cleanup")

    shown = shown.copy(upcoming = upcoming.map(::accepted))

    composeTestRule.onNodeWithText(ACCEPTED, substring = true).assertIsDisplayed()
    confirm()
    assertEquals(listOf("beach-cleanup"), withdrawn)
  }

  @Test
  fun anApplicationRejectedWhileAsking_closesTheQuestion() {
    setContent(MyEventsUiState(upcoming = upcoming))
    tapWithdraw("beach-cleanup")

    shown = shown.copy(upcoming = upcoming.map(::rejected))

    dialog().assertDoesNotExist()
    assertEquals(emptyList<String>(), withdrawn)
    // Accepted later, it does not ask again by itself.
    shown = shown.copy(upcoming = upcoming.map(::accepted))
    dialog().assertDoesNotExist()
  }

  @Test
  fun aCardGoneWhileLoading_keepsTheQuestionUntilTheCardsAreKnown() {
    setContent(MyEventsUiState(upcoming = upcoming))
    tapWithdraw("beach-cleanup")

    shown = MyEventsUiState(isLoading = true)
    dialog().assertDoesNotExist()
    shown = MyEventsUiState(upcoming = upcoming)

    dialog().assertIsDisplayed()
  }

  @Test
  fun withdrawDialog_survivesAConfigurationChange() {
    shown = MyEventsUiState(upcoming = upcoming)
    val restorer = StateRestorationTester(composeTestRule)
    restorer.setContent { Content() }
    tapWithdraw("city-marathon")

    restorer.emulateSavedInstanceStateRestore()

    dialog().assertIsDisplayed()
    confirm()
    assertEquals(listOf("city-marathon"), withdrawn)
  }

  private fun accepted(card: EventCardUi) =
      if (card.id == "beach-cleanup")
          card.copy(badge = EventBadge.CONFIRMED, footer = EventCardFooter.VOLUNTEER)
      else card

  private fun rejected(card: EventCardUi) =
      if (card.id == "beach-cleanup")
          card.copy(badge = EventBadge.REJECTED, footer = EventCardFooter.DECLINED)
      else card

  @Test
  fun card_ofAnAcceptedEvent_opensIt() {
    setContent(MyEventsUiState(upcoming = upcoming, past = past))

    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard("city-marathon")).performClick()
    composeTestRule.onNodeWithTag(MyEventsTestTags.PAST_TAB).performClick()
    // An event that is over stays readable once it is listed.
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard(past.first().id)).performClick()

    // Each card passes its event, name included, for the top bar of its tabs.
    assertEquals(listOf(upcoming.first { it.id == "city-marathon" }, past.first()), opened)
    assertEquals(emptyList<String>(), withdrawn)
  }

  @Test
  fun card_awaitingApproval_doesNotOpenTheEvent() {
    setContent(MyEventsUiState(upcoming = upcoming))

    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard("beach-cleanup")).performClick()

    assertEquals(emptyList<EventCardUi>(), opened)
  }

  @Test
  fun card_ofARejectedApplication_showsItsBadgeWithoutWithdrawNorOpening() {
    setContent(MyEventsUiState(upcoming = upcoming))
    scrollToCard("summer-festival")

    composeTestRule
        .onNodeWithTag(MyEventsTestTags.statusPill("summer-festival"))
        .assertTextEquals("Rejected")
    composeTestRule
        .onNodeWithTag(MyEventsTestTags.eventAction("summer-festival"))
        .assertDoesNotExist()
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard("summer-festival")).performClick()

    assertEquals(emptyList<EventCardUi>(), opened)
  }

  @Test
  fun pastTab_showsEndedEventsWithoutWithdraw() {
    setContent(MyEventsUiState(upcoming = upcoming, past = past))

    composeTestRule.onNodeWithTag(MyEventsTestTags.PAST_TAB).performClick()

    composeTestRule.onNodeWithTag(MyEventsTestTags.PAST_TAB).assertIsSelected()
    val ended = past.first().id
    composeTestRule.onNodeWithTag(MyEventsTestTags.statusPill(ended)).assertTextEquals("Ended")
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventAction(ended)).assertDoesNotExist()
  }

  @Test
  fun floatingButtonsAndAvatar_reportClicks() {
    setContent(MyEventsUiState(upcoming = upcoming))

    composeTestRule.onNodeWithTag(MyEventsTestTags.SCAN_QR_BUTTON).performClick()
    composeTestRule.onNodeWithTag(MyEventsTestTags.AVATAR).performClick()

    assertEquals(1, scanQrClicks)
    assertEquals(1, avatarClicks)
  }

  @Test
  fun noEventAtAll_tellsHowToJoinOne_andThePastTabStaysPlain() {
    setContent(MyEventsUiState())

    composeTestRule
        .onNodeWithTag(MyEventsTestTags.EMPTY_STATE)
        .assertTextEquals(
            "No events yet",
            "Ask the organizer for the join code or QR code of their event, then tap the + " +
                "button below to join it.",
        )
    composeTestRule.onNodeWithTag(MyEventsTestTags.PAST_TAB).performClick()
    composeTestRule.onNodeWithTag(MyEventsTestTags.EMPTY_STATE).assertTextEquals("No past events")
  }

  @Test
  fun noEventInTheCache_saysSoWithoutTheHint() {
    // Offline on a new phone, the cache may only miss the user's events.
    setContent(MyEventsUiState(fromCache = true))

    composeTestRule
        .onNodeWithTag(MyEventsTestTags.EMPTY_STATE)
        .assertTextEquals("No upcoming events")
  }

  @Test
  fun noUpcomingEvent_butPastOnes_saysSoWithoutTheHint() {
    setContent(MyEventsUiState(past = past))

    composeTestRule
        .onNodeWithTag(MyEventsTestTags.EMPTY_STATE)
        .assertTextEquals("No upcoming events")
  }

  @Test
  @OptIn(ExperimentalTestApi::class)
  fun refreshAction_onTheHint_refreshes() {
    setContent(MyEventsUiState())

    composeTestRule
        .onNodeWithTag(MyEventsTestTags.EMPTY_STATE)
        .performCustomAccessibilityActionWithLabel("Refresh")

    composeTestRule.runOnIdle { assertEquals(1, refreshes) }
  }

  // ── Change my shifts (#601) ──

  private val pendingWithShifts =
      upcoming.first { it.badge == EventBadge.PENDING_APPROVAL }.copy(canChangeShifts = true)

  @Test
  fun changeShifts_onAPendingCardWithShifts_reportsItsEvent() {
    setContent(MyEventsUiState(upcoming = listOf(pendingWithShifts)))

    composeTestRule
        .onNodeWithTag(MyEventsTestTags.changeShifts(pendingWithShifts.id))
        .assertIsDisplayed()
        .assertContentDescriptionEquals("Change my shifts")
        .performClick()

    composeTestRule.runOnIdle {
      assertEquals(listOf(pendingWithShifts.id), changedShifts)
      assertTrue(withdrawn.isEmpty())
    }
  }

  @Test
  fun changeShifts_onAPendingCardWithoutShifts_isHidden() {
    val withoutShifts = pendingWithShifts.copy(canChangeShifts = false)
    setContent(MyEventsUiState(upcoming = listOf(withoutShifts)))

    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard(withoutShifts.id)).assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(MyEventsTestTags.changeShifts(withoutShifts.id))
        .assertDoesNotExist()
  }

  @Test
  fun changeShifts_onceTheApplicationIsAnswered_isHidden() {
    // A card keeps its flag when it is answered or over: the badge alone hides the button.
    val confirmed = pendingWithShifts.copy(badge = EventBadge.CONFIRMED)
    val rejected = pendingWithShifts.copy(id = "rejected", badge = EventBadge.REJECTED)
    val ended = pendingWithShifts.copy(id = "ended", badge = EventBadge.ENDED)
    setContent(MyEventsUiState(upcoming = listOf(confirmed, rejected), past = listOf(ended)))

    composeTestRule.onNodeWithTag(MyEventsTestTags.changeShifts(confirmed.id)).assertDoesNotExist()
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard(rejected.id)).assertIsDisplayed()
    composeTestRule.onNodeWithTag(MyEventsTestTags.changeShifts(rejected.id)).assertDoesNotExist()
    composeTestRule.onNodeWithTag(MyEventsTestTags.PAST_TAB).performClick()
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard(ended.id)).assertIsDisplayed()
    composeTestRule.onNodeWithTag(MyEventsTestTags.changeShifts(ended.id)).assertDoesNotExist()
  }

  private val deletedCard =
      EventCardUi(
          id = "gone",
          title = "Closing party",
          dateLabel = "Sat 14 Jun 2025",
          timeLabel = "08:00 – 14:00",
          badge = EventBadge.DELETED,
          footer = EventCardFooter.DELETED,
      )

  private fun deletedDialog() = composeTestRule.onNodeWithTag(DeletedEventDialogTestTags.DIALOG)

  private fun tapDeletedCard() =
      composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard("gone")).performClick()

  @Test
  fun deletedCard_whenTapped_explainsWithoutOpeningTheEvent() {
    setContent(MyEventsUiState(upcoming = listOf(deletedCard)))

    tapDeletedCard()

    deletedDialog().assertIsDisplayed()
    composeTestRule.onNodeWithText("Closing party was deleted").assertIsDisplayed()
    assertEquals(emptyList<EventCardUi>(), opened)
    assertEquals(emptyList<String>(), removedDeleted)
  }

  @Test
  fun deletedCard_hasNoWithdrawAction() {
    setContent(MyEventsUiState(upcoming = listOf(deletedCard)))

    composeTestRule.onNodeWithTag(MyEventsTestTags.eventAction("gone")).assertDoesNotExist()
  }

  @Test
  fun removingTheDeletedEvent_reportsItsIdOnceAndCloses() {
    setContent(MyEventsUiState(upcoming = listOf(deletedCard)))
    tapDeletedCard()

    composeTestRule.onNodeWithTag(DeletedEventDialogTestTags.REMOVE_BUTTON).performClick()

    assertEquals(listOf("gone"), removedDeleted)
    deletedDialog().assertDoesNotExist()
  }

  @Test
  fun closingTheDeletedEventDialog_removesNothingAndKeepsTheCard() {
    setContent(MyEventsUiState(upcoming = listOf(deletedCard)))
    tapDeletedCard()

    composeTestRule.onNodeWithTag(DeletedEventDialogTestTags.CLOSE_BUTTON).performClick()

    deletedDialog().assertDoesNotExist()
    assertEquals(emptyList<String>(), removedDeleted)
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard("gone")).assertExists()
  }

  @Test
  fun deletedEventDialog_whenTheCardGoes_closes() {
    setContent(MyEventsUiState(upcoming = listOf(deletedCard)))
    tapDeletedCard()

    shown = shown.copy(upcoming = emptyList())

    deletedDialog().assertDoesNotExist()
  }

  @Test
  fun removal_whenItFails_showsTheSnackbarAndRetriesWithoutAsking() {
    setContent(
        MyEventsUiState(upcoming = listOf(deletedCard), failedRemoval = ActionFailure("gone"))
    )

    composeTestRule.onNodeWithText(REMOVE_FAILED).assertIsDisplayed()
    composeTestRule.onNodeWithText(RETRY).performClick()

    assertEquals(listOf("gone"), removedDeleted)
    deletedDialog().assertDoesNotExist()
  }

  private companion object {
    const val REMOVE_FAILED = "Could not remove the event"
    const val WITHDRAW_FAILED = "Could not withdraw from the event"
    const val RETRY = "Retry"
    const val PENDING = "Your application is cancelled"
    const val ACCEPTED = "You leave the event and your team"
    const val MANAGER = "Your team is left without a manager."
  }
}
