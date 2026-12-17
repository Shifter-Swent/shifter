// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.Synced
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestRepositoryException
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.shift.FakeShiftRepository
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.ui.components.BackStackSnackbar
import com.swent.shifter.ui.components.StepFlowSheetTestTags
import com.swent.shifter.ui.components.putMessage
import com.swent.shifter.ui.events.MyEventsTestTags
import com.swent.shifter.ui.events.MyEventsUiState
import com.swent.shifter.ui.events.staff.StaffEventsContent
import com.swent.shifter.ui.navigation.NavigationTestTags
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The whole join flow on the real screen and view model, with in-memory repositories: a wrong code
 * shows an error, the right one opens the step sheet on the event, the volunteer picks a team on
 * the next step and Apply sends the request for it. Once sent, the request leads back to My Events
 * with a confirmation; a failed one stays on the event. Closing the sheet asks before leaving the
 * application, then leaves for My Events (#1223), as the back button of the code step does.
 */
@RunWith(AndroidJUnit4::class)
class JoinEventFlowTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private val sentRequests = mutableListOf<Pair<String, MembershipRequest>>()

  /** What sending a request throws, or null to send it. */
  private var applyFailure: Exception? = null

  /** What sending a request waits for before it ends, or null to end at once. */
  private var applyGate: CompletableDeferred<Unit>? = null

  /** The navigation of [showMyEventsThenJoin], to come back to My Events. */
  private lateinit var navController: NavHostController

  private val events =
      object : EventRepository {
        override suspend fun getEventByJoinCode(joinCode: String) = EVENT.takeIf {
          joinCode == EVENT.joinCode
        }

        override suspend fun createEvent(event: Event, teams: List<Team>) = error("unused")

        override suspend fun getEvent(eventId: String) = error("unused")

        override suspend fun getEventsByOrganizer(organizerId: String) = error("unused")

        override suspend fun deleteEvent(eventId: String) = error("unused")

        override suspend fun getDeletedEvents(userId: String) = error("unused")

        override suspend fun removeDeletedEvent(userId: String, eventId: String) = error("unused")

        override suspend fun removeAllDeletedEvents(userId: String) = error("unused")
      }

  private val requests =
      object : MembershipRequestRepository {
        override suspend fun apply(eventId: String, request: MembershipRequest): MembershipRequest {
          applyGate?.await()
          applyFailure?.let { throw it }
          return request.also { sentRequests += eventId to it }
        }

        override suspend fun accept(
            eventId: String,
            userId: String,
            seen: MembershipRequestStatus?,
        ): Unit = error("unused")

        override suspend fun reject(
            eventId: String,
            userId: String,
            seen: MembershipRequestStatus?,
        ): Unit = error("unused")

        override suspend fun undoRejection(eventId: String, userId: String): Unit = error("unused")

        override suspend fun withdraw(
            eventId: String,
            userId: String,
            notifyManager: Boolean,
        ): Unit = error("unused")

        override suspend fun leaveEveryEvent(userId: String, alsoLeaving: Set<String>): Unit =
            error("unused")

        override suspend fun moveToTeam(eventId: String, userId: String, teamId: String): Unit =
            error("unused")

        override suspend fun updateShifts(
            eventId: String,
            userId: String,
            shiftIds: List<String>,
            availability: List<AvailabilitySlot>,
        ): Unit = error("unused")

        override suspend fun getMembershipRequest(eventId: String, userId: String) =
            sentRequests
                .singleOrNull { (sentTo, request) -> sentTo == eventId && request.userId == userId }
                ?.second

        override suspend fun getMembershipRequestsByEId(eventId: String): List<MembershipRequest> =
            error("unused")

        override fun observeMembershipRequestsByEId(
            eventId: String
        ): Flow<List<MembershipRequest>> = error("unused")

        override suspend fun getMembershipRequestsByUId(
            userId: String
        ): Map<String, MembershipRequest> = error("unused")

        // A request found again by its code is followed: nothing changes it here.
        override fun observeMembershipRequestsByUId(
            userId: String
        ): Flow<Synced<Map<String, MembershipRequest>>> = emptyFlow()
      }

  @Test
  fun joining_withWrongThenRightCode_showsAnErrorThenLetsTheVolunteerApply() {
    val teams = FakeTeamRepository(listOf(TEAM))
    val viewModel =
        JoinEventViewModel(
            events,
            requests,
            teams,
            FakeShiftRepository(),
            { "volunteer-1" },
            { Instant.ofEpochSecond(600) },
        )
    composeTestRule.setContent { JoinEventScreen(viewModel, onLeave = {}, onRequestSent = {}) }

    typeCodeAndFind("WRNG23")
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.ERROR_MESSAGE)
        .assertTextEquals("No event uses this code")
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).assertDoesNotExist()

    // A code typed in lower case shows, and is found, in upper case.
    typeCodeAndFind(EVENT.joinCode.lowercase()) {
      EVENT.joinCode.forEachIndexed { index, char ->
        composeTestRule
            .onNodeWithTag(JoinEventScreenTestTags.codeBox(index), useUnmergedTree = true)
            .assertTextEquals(char.toString())
      }
    }
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.EVENT_TITLE).assertTextEquals("Lakeside")
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.ERROR_MESSAGE).assertDoesNotExist()
    composeTestRule.onNodeWithTag(EventDetailsTestTags.VENUE).assertTextEquals("Lausanne")

    // Closing the sheet asks first: keeping on applying stays on the event.
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).performClick()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.KEEP_EDITING).performClick()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.EVENT_TITLE).assertIsDisplayed()

    // Apply, on Team selection after the details, waits for a team to be picked.
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).performClick()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.teamOption(TEAM.id)).performClick()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).performClick()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLIED_MESSAGE).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).assertDoesNotExist()
    assertEquals(listOf(EVENT.id), sentRequests.map { it.first })
    assertEquals("volunteer-1", sentRequests.single().second.userId)
    assertEquals(TEAM.id, sentRequests.single().second.teamId)
  }

  @Test
  fun scanQrCode_opensTheScan() {
    val viewModel =
        JoinEventViewModel(
            events,
            requests,
            FakeTeamRepository(listOf(TEAM)),
            FakeShiftRepository(),
            { "volunteer-1" },
            { Instant.ofEpochSecond(600) },
        )
    var scans = 0
    composeTestRule.setContent {
      JoinEventScreen(viewModel, onLeave = {}, onScanQrCode = { scans++ }, onRequestSent = {})
    }

    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.SCAN_BUTTON)
        .performScrollTo()
        .performClick()

    assertEquals(1, scans)
  }

  @Test
  fun back_onTheCodeStep_returnsToMyEvents() {
    showMyEventsThenJoin()

    composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()

    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD).assertDoesNotExist()
  }

  @Test
  fun applying_goesBackToMyEventsWithTheConfirmation() {
    showMyEventsThenJoin()

    findEventAndApply()

    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertIsDisplayed()
    composeTestRule.onNodeWithText("Request sent to Lakeside").assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.EVENT_TITLE).assertDoesNotExist()
    assertEquals(1, sentRequests.size)
  }

  @Test
  fun applying_whenSendingFails_staysOnTheEventWithTheError() {
    applyFailure = MembershipRequestRepositoryException.Unavailable()
    showMyEventsThenJoin()

    findEventAndApply()

    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.ERROR_MESSAGE)
        .assertTextEquals("You are offline, try again later")
    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertDoesNotExist()
    composeTestRule.onNodeWithText("Request sent to Lakeside").assertDoesNotExist()
    // Once the request has failed, the sheet can be closed again (#1206), asking first.
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).assertIsEnabled().performClick()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertIsDisplayed()
  }

  @Test
  fun applying_whileTheRequestIsSent_keepsTheSheetOpenUntilItFails() {
    val gate = CompletableDeferred<Unit>().also { applyGate = it }
    applyFailure = MembershipRequestRepositoryException.Unavailable()
    showMyEventsThenJoin()

    findEventAndApply()

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.SHEET).assertIsDisplayed()

    composeTestRule.runOnIdle { gate.complete(Unit) }
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.ERROR_MESSAGE)
        .assertTextEquals("You are offline, try again later")
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).assertIsEnabled().performClick()

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertIsDisplayed()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CONFIRM_CLOSE).performClick()
    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertIsDisplayed()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.SHEET).assertDoesNotExist()
  }

  @Test
  fun comingBackToMyEvents_afterTheConfirmation_doesNotShowItAgain() {
    showMyEventsThenJoin()
    findEventAndApply()
    composeTestRule.onNodeWithText("Request sent to Lakeside").assertIsDisplayed()

    composeTestRule.onNodeWithTag(MyEventsTestTags.SCAN_QR_BUTTON).performClick()
    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertDoesNotExist()
    composeTestRule.runOnUiThread { navController.popBackStack() }

    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertIsDisplayed()
    composeTestRule.onNodeWithText("Request sent to Lakeside").assertDoesNotExist()
  }

  @Test
  fun deviceBack_onTeamSelection_returnsToTheEventDetailsWithoutAsking() {
    showMyEventsThenJoin()
    typeCodeAndFind(EVENT.joinCode)
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).performClick()

    pressBack()

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.EVENT_TITLE).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.teamOption(TEAM.id)).assertDoesNotExist()
  }

  @Test
  fun deviceBack_onEventDetails_asksThenLeaveReturnsToMyEvents() {
    showMyEventsThenJoin()
    typeCodeAndFind(EVENT.joinCode)

    pressBack()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertIsDisplayed()
    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertDoesNotExist()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CONFIRM_CLOSE).performClick()

    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD).assertDoesNotExist()
    assertEquals(0, sentRequests.size)
  }

  @Test
  fun keepApplying_onTeamSelection_keepsTheStepAndTheTeamPicked() {
    showMyEventsThenJoin()
    typeCodeAndFind(EVENT.joinCode)
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).performClick()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.teamOption(TEAM.id)).performClick()

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).performClick()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.KEEP_EDITING).performClick()

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.teamOption(TEAM.id)).assertIsSelected()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).performClick()
    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertIsDisplayed()
    assertEquals(TEAM.id, sentRequests.single().second.teamId)
  }

  @Test
  fun leave_afterTheCloseButton_returnsToMyEvents() {
    showMyEventsThenJoin()
    typeCodeAndFind(EVENT.joinCode)

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).performClick()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CONFIRM_CLOSE).performClick()

    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertIsDisplayed()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.SHEET).assertDoesNotExist()
  }

  /** Presses the device's Back, which the join screen's `BackHandler` takes before the NavHost. */
  private fun pressBack() {
    // Like Espresso, let the last action settle so the screen's BackHandler is registered.
    composeTestRule.waitForIdle()
    composeTestRule.runOnUiThread {
      composeTestRule.activity.onBackPressedDispatcher.onBackPressed()
    }
  }

  /**
   * Shows My Events, wired to the join screen as in `ShifterNavHost`, and opens the join screen
   * with its Scan QR button.
   */
  private fun showMyEventsThenJoin() {
    val viewModel =
        JoinEventViewModel(
            events,
            requests,
            FakeTeamRepository(listOf(TEAM)),
            FakeShiftRepository(),
            { "volunteer-1" },
            { Instant.ofEpochSecond(600) },
        )
    composeTestRule.setContent {
      navController = rememberNavController()
      NavHost(navController, startDestination = MY_EVENTS) {
        composable(MY_EVENTS) { entry ->
          val snackbarHostState = remember { SnackbarHostState() }
          BackStackSnackbar(entry.savedStateHandle, RequestSent, snackbarHostState)
          StaffEventsContent(
              state = MyEventsUiState(),
              avatarInitial = "V",
              onTabSelected = {},
              onWithdraw = {},
              onOpenEvent = {},
              onScanQrClick = { navController.navigate(JOIN) },
              onAvatarClick = {},
              snackbarHostState = snackbarHostState,
          )
        }
        composable(JOIN) {
          JoinEventScreen(
              viewModel,
              onLeave = { navController.popBackStack(MY_EVENTS, inclusive = false) },
          ) { eventTitle ->
            navController
                .getBackStackEntry(MY_EVENTS)
                .savedStateHandle
                .putMessage(RequestSent, eventTitle)
            navController.popBackStack(MY_EVENTS, inclusive = false)
          }
        }
      }
    }
    composeTestRule.onNodeWithTag(MyEventsTestTags.SCAN_QR_BUTTON).performClick()
  }

  private fun findEventAndApply() {
    typeCodeAndFind(EVENT.joinCode)
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).performClick()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.teamOption(TEAM.id)).performClick()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).performClick()
  }

  /** Types [code], runs [beforeFind] to check what the screen shows, then clicks Find. */
  private fun typeCodeAndFind(code: String, beforeFind: () -> Unit = {}) {
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD)
        .performTextReplacement(code)
    beforeFind()
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.FIND_BUTTON)
        .performScrollTo()
        .performClick()
  }

  private companion object {
    const val MY_EVENTS = "myEvents"
    const val JOIN = "join"
    val EVENT =
        Event(
            id = "event-1",
            organizerId = "organizer-1",
            title = "Lakeside",
            description = "A festival by the lake.",
            type = EventType.MUSIC,
            startAt = Instant.ofEpochSecond(1_000),
            endAt = Instant.ofEpochSecond(2_000),
            location = EventLocation("Lausanne"),
            joinCode = "ABC234",
            createdAt = Instant.ofEpochSecond(500),
        )
    val TEAM =
        Team(
            id = "team-a",
            eventId = EVENT.id,
            name = "Welcome",
            description = "Greet the festival-goers.",
            icon = "star",
            createdAt = Instant.ofEpochSecond(500),
        )
  }
}
