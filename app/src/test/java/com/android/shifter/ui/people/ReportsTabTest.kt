// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.people

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.report.ReportReason
import com.swent.shifter.model.report.ReportSubject
import com.swent.shifter.model.time.FakeMinuteClock
import com.swent.shifter.ui.membership.MembershipRequestUIState
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReportsTabTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val dismissed = mutableListOf<ReportSubject.Message>()
  private var retries = 0
  private var dismissErrorsShown = 0
  // Changed by a test to show the screen update.
  private var peopleReports by mutableStateOf(ReportsUiState())

  private fun setTab(state: ReportsUiState) {
    composeTestRule.setContent {
      ShifterTheme {
        ReportsTab(
            state = state,
            eventTitle = "Summer Festival",
            onDismiss = { dismissed += it },
            onRetry = { retries++ },
            zone = ZoneOffset.UTC,
            now = NOW,
        )
      }
    }
  }

  private fun showMessages(vararg messages: ReportedMessage) =
      setTab(ReportsUiState(messages = messages.toList(), isLoading = false))

  private fun setPeopleScreen(state: ReportsUiState) {
    peopleReports = state
    composeTestRule.setContent {
      ShifterTheme {
        PeopleScreen(
            uiState = MembershipRequestUIState(isLoading = false),
            onAccept = {},
            onReject = {},
            onRetry = {},
            participants = ParticipantsUiState(),
            onReloadParticipants = {},
            onAppointManager = { _, _ -> },
            onRemoveManager = {},
            onMoveToTeam = { _, _ -> },
            eventTitle = "Summer Festival",
            onBack = {},
            onNavigate = {},
            onManagerChangeFailureShown = {},
            onSelectTeam = {},
            clock = FakeMinuteClock(),
            reports = peopleReports,
            reportsCallbacks =
                ReportsCallbacks(
                    onDismiss = { dismissed += it },
                    onDismissErrorShown = { dismissErrorsShown++ },
                ),
        )
      }
    }
  }

  private fun tag(tag: String) = composeTestRule.onNodeWithTag(tag)

  private fun text(text: String) = composeTestRule.onNodeWithText(text)

  @Test
  fun loading_showsTheSpinner() {
    setTab(ReportsUiState(isLoading = true))

    tag(ReportsTabTestTags.LOADING).assertIsDisplayed()
  }

  @Test
  fun loadFailed_showsTheErrorWithARetry() {
    setTab(ReportsUiState(isLoading = false, loadFailed = true))

    tag(ReportsTabTestTags.LOAD_FAILED).assertIsDisplayed()
    tag(ReportsTabTestTags.RETRY).performClick()

    assertEquals(1, retries)
  }

  @Test
  fun loadFailed_withReportsShown_keepsThemUnderTheError() {
    setTab(
        ReportsUiState(
            messages = listOf(reported(IN_BAR, entry("r1", "Sam Dupont"))),
            isLoading = false,
            loadFailed = true,
        )
    )

    tag(ReportsTabTestTags.LOAD_FAILED).assertIsDisplayed()
    tag(ReportsTabTestTags.dismiss(IN_BAR.messageId)).performClick()
    tag(ReportsTabTestTags.RETRY).performClick()

    assertEquals(listOf(IN_BAR), dismissed)
    assertEquals(1, retries)
  }

  @Test
  fun loading_withReportsShown_keepsThemWithoutTheSpinner() {
    setTab(
        ReportsUiState(
            messages = listOf(reported(IN_BAR, entry("r1", "Sam Dupont"))),
            isLoading = true,
        )
    )

    tag(ReportsTabTestTags.card(IN_BAR.messageId)).assertIsDisplayed()
    tag(ReportsTabTestTags.LOADING).assertDoesNotExist()
  }

  @Test
  fun noReports_saysWhatShowsUpHere() {
    setTab(ReportsUiState(isLoading = false))

    tag(ReportsTabTestTags.EMPTY).assertIsDisplayed()
    text("No reports").assertIsDisplayed()
    text("When someone reports a message of Summer Festival, it shows up here.").assertIsDisplayed()
  }

  @Test
  fun aReport_showsTheMessageWhyAndByWhom() {
    showMessages(reported(IN_BAR, entry("r1", "Sam Dupont", details = "She mocks newcomers")))

    tag(ReportsTabTestTags.card(IN_BAR.messageId)).assertIsDisplayed()
    text("Harassment").assertIsDisplayed()
    text("2 h ago").assertIsDisplayed()
    text("Maya Bernard · Bar · 09:30").assertIsDisplayed()
    text("Ice is running low at the bar").assertIsDisplayed()
    text("Reported by Sam Dupont: “She mocks newcomers”").assertIsDisplayed()
    text("1 report").assertDoesNotExist()
  }

  @Test
  fun aMessageReportedSeveralTimes_countsThemAndNamesTheLastReporter() {
    showMessages(
        reported(
            IN_GENERAL,
            entry("r3", "Léa Petit", ReportReason.SPAM, at = NOW.minusSeconds(30)),
            entry("r2", null, ReportReason.SPAM, details = "Ads"),
            entry("r1", "Tom", ReportReason.ILLEGAL),
        )
    )

    text("Spam").assertIsDisplayed()
    text("Illegal").assertIsDisplayed()
    text("3 reports").assertIsDisplayed()
    text("Just now").assertIsDisplayed()
    text("Maya Bernard · General · 09:30").assertIsDisplayed()
    text("Reported by Léa Petit and 2 others.").assertIsDisplayed()
  }

  @Test
  fun eachReason_hasItsLabel() {
    showMessages(
        reported(
            IN_BAR,
            entry("r1", "Sam", ReportReason.HATE_SPEECH),
            entry("r2", "Léa", ReportReason.OTHER),
        )
    )

    text("Hate speech").assertIsDisplayed()
    text("Other").assertIsDisplayed()
    text("Reported by Sam and 1 other.").assertIsDisplayed()
  }

  @Test
  fun twoMessagesWithTheSameIdInTwoChannels_showBoth() {
    val inGeneral = IN_BAR.copy(channel = ChatChannelId.General(EVENT), text = "Same id elsewhere")
    showMessages(reported(IN_BAR, entry("r1", "Sam")), reported(inGeneral, entry("r2", "Léa")))

    text("Ice is running low at the bar").assertIsDisplayed()
    text("Same id elsewhere").assertIsDisplayed()
  }

  @Test
  fun aReport_withoutNamesOrDetails_saysSo() {
    showMessages(
        reported(
            IN_ADMIN.copy(sentAt = NOW.minus(Duration.ofDays(2))),
            entry("r1", null, at = NOW.minus(Duration.ofDays(2))),
            senderName = null,
        ),
        reported(
            IN_BAR.copy(messageId = "m2"),
            entry("r2", "Sam Dupont", at = NOW.minus(Duration.ofMinutes(12))),
            teamName = null,
        ),
    )

    text("Unnamed member · Admin · 18 Jun 11:30").assertIsDisplayed()
    text("Reported by Unnamed member.").assertIsDisplayed()
    text("18 Jun").assertIsDisplayed()
    text("Maya Bernard · Deleted team · 09:30").assertIsDisplayed()
    text("12 min ago").assertIsDisplayed()
  }

  @Test
  fun dismiss_dismissesTheReportsOfItsMessage() {
    showMessages(reported(IN_BAR, entry("r1", "Sam Dupont")))

    composeTestRule
        .onNode(hasContentDescription("Dismiss the report of Maya Bernard's message"))
        .assertIsDisplayed()
    tag(ReportsTabTestTags.dismiss(IN_BAR.messageId)).performClick()

    assertEquals(listOf(IN_BAR), dismissed)
  }

  @Test
  fun peopleScreen_reportsTab_countsTheMessagesAndShowsThem() {
    setPeopleScreen(
        ReportsUiState(
            messages =
                listOf(
                    reported(IN_BAR, entry("r1", "Sam Dupont")),
                    reported(IN_GENERAL, entry("r2", "Léa Petit"), entry("r3", "Tom")),
                ),
            isLoading = false,
        )
    )

    tag(PeopleScreenTestTags.REPORTS_TAB)
        .assert(hasText("Reports"))
        .assert(hasContentDescription("2 messages reported"))
    tag(PeopleScreenTestTags.REPORTS_TAB).performClick().assertIsSelected()
    tag(ReportsTabTestTags.dismiss(IN_BAR.messageId)).performClick()

    assertEquals(listOf(IN_BAR), dismissed)
  }

  @Test
  fun peopleScreen_whenADismissalFails_saysSoOnce() {
    // Held, so the Snackbar cannot time out before it is checked.
    composeTestRule.mainClock.autoAdvance = false
    setPeopleScreen(ReportsUiState(isLoading = false, dismissFailures = 1))
    composeTestRule.mainClock.advanceTimeBy(500)

    text("The report could not be dismissed, try again").assertIsDisplayed()
    assertEquals(0, dismissErrorsShown)
    // The short duration of a Snackbar.
    composeTestRule.mainClock.advanceTimeBy(5_000)

    composeTestRule.runOnIdle { assertEquals(1, dismissErrorsShown) }
  }

  @Test
  fun peopleScreen_whenAnotherDismissalFailsWhileToldOfOne_saysSoAgain() {
    composeTestRule.mainClock.autoAdvance = false
    setPeopleScreen(ReportsUiState(isLoading = false, dismissFailures = 1))
    composeTestRule.mainClock.advanceTimeBy(3_000)

    peopleReports = peopleReports.copy(dismissFailures = 2)
    // The clock is held, so the change is sent to the composition by hand.
    Snapshot.sendApplyNotifications()
    // Past the time the first Snackbar would have closed: the second one is still shown.
    composeTestRule.mainClock.advanceTimeBy(3_000)

    text("The report could not be dismissed, try again").assertIsDisplayed()
    assertEquals(0, dismissErrorsShown)
    composeTestRule.mainClock.advanceTimeBy(5_000)

    composeTestRule.runOnIdle { assertEquals(1, dismissErrorsShown) }
  }

  @Test
  fun peopleScreen_withoutReports_showsNoBadge() {
    setPeopleScreen(ReportsUiState(isLoading = false))

    tag(PeopleScreenTestTags.REPORTS_TAB).performClick()

    tag(ReportsTabTestTags.EMPTY).assertIsDisplayed()
    tag(PeopleScreenTestTags.REPORTS_TAB)
        .assert(hasContentDescription("0 messages reported").not())
        .assert(hasText("0").not())
  }

  private fun reported(
      message: ReportSubject.Message,
      vararg reports: ReportEntry,
      senderName: String? = "Maya Bernard",
      teamName: String? = "Bar",
  ) = ReportedMessage(message, senderName, teamName, reports.toList())

  private fun entry(
      id: String,
      reporterName: String?,
      reason: ReportReason = ReportReason.HARASSMENT,
      details: String? = null,
      at: Instant = NOW.minus(Duration.ofHours(2)),
  ) = ReportEntry(id, reporterName, reason, details, at)

  private companion object {
    const val EVENT = "event-1"
    val NOW: Instant = Instant.parse("2027-06-20T11:30:00Z")
    val IN_BAR =
        ReportSubject.Message(
            ChatChannelId.Team(EVENT, "bar"),
            "m0",
            "maya",
            "Ice is running low at the bar",
            Instant.parse("2027-06-20T09:30:00Z"),
        )
    val IN_GENERAL = IN_BAR.copy(channel = ChatChannelId.General(EVENT), messageId = "m1")
    val IN_ADMIN = IN_BAR.copy(channel = ChatChannelId.Admin(EVENT), messageId = "m3")
  }
}
