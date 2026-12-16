// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.people

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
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
import com.swent.shifter.ui.components.ActionFailure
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
  private val deleted = mutableListOf<ReportSubject.Message>()
  private val removed = mutableListOf<ReportSubject.Message>()
  private val actions =
      ReportActions(
          onDismiss = { dismissed += it },
          onDeleteMessage = { deleted += it },
          onRemoveSender = { removed += it },
      )
  private var retries = 0
  private var noticesShown = 0
  // Changed by a test to show the screen update.
  private var peopleReports by mutableStateOf(ReportsUiState())

  private var peopleParticipants by mutableStateOf(ParticipantsUiState())

  // Changed by a test to show the tab update.
  private var tabState by mutableStateOf(ReportsUiState())

  private fun setTab(state: ReportsUiState) {
    tabState = state
    composeTestRule.setContent {
      ShifterTheme {
        ReportsTab(
            state = tabState,
            eventTitle = "Summer Festival",
            actions = actions,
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
            participants = peopleParticipants,
            onReloadParticipants = {},
            onAppointManager = { _, _ -> },
            onRemoveManager = {},
            onMoveToTeam = { _, _ -> },
            eventTitle = "Summer Festival",
            onManagerChangeFailureShown = {
              peopleParticipants = peopleParticipants.copy(managerChangeFailure = null)
            },
            onSelectTeam = {},
            clock = FakeMinuteClock(),
            reports = peopleReports,
            reportsCallbacks =
                ReportsCallbacks(
                    actions = actions,
                    onNoticeShown = {
                      noticesShown++
                      peopleReports = peopleReports.copy(notices = peopleReports.notices.drop(1))
                    },
                    onRemovalNeedsConnectionShown = {
                      peopleReports = peopleReports.copy(removalNeedsConnection = null)
                    },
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
    setPeopleScreen(ReportsUiState(isLoading = false, notices = queued(ReportNotice.DismissFailed)))
    composeTestRule.mainClock.advanceTimeBy(500)

    text("The report could not be dismissed, try again").assertIsDisplayed()
    assertEquals(0, noticesShown)
    // The short duration of a Snackbar.
    composeTestRule.mainClock.advanceTimeBy(5_000)

    composeTestRule.runOnIdle { assertEquals(1, noticesShown) }
  }

  @Test
  fun peopleScreen_aNoticeQueuedWhileOneIsShown_isToldAfterIt() {
    val dismissFailed = "The report could not be dismissed, try again"
    composeTestRule.mainClock.autoAdvance = false
    setPeopleScreen(ReportsUiState(isLoading = false, notices = queued(ReportNotice.DismissFailed)))
    composeTestRule.mainClock.advanceTimeBy(3_000)

    // A second notice alike, with its own id, queued after the one shown.
    peopleReports =
        peopleReports.copy(
            notices = peopleReports.notices + QueuedNotice(1, ReportNotice.DismissFailed)
        )
    // The clock is held, so the change is sent to the composition by hand.
    Snapshot.sendApplyNotifications()
    // The first Snackbar is not restarted: it closes on time.
    composeTestRule.mainClock.advanceTimeBy(2_000)
    composeTestRule.runOnIdle { assertEquals(1, noticesShown) }

    // The ViewModel drops it, which shows the second one.
    peopleReports = peopleReports.copy(notices = peopleReports.notices.drop(1))
    Snapshot.sendApplyNotifications()
    composeTestRule.mainClock.advanceTimeBy(500)
    text(dismissFailed).assertIsDisplayed()
    composeTestRule.mainClock.advanceTimeBy(5_000)

    composeTestRule.runOnIdle { assertEquals(2, noticesShown) }
  }

  @Test
  fun deleteMessage_deletesItsMessage() {
    showMessages(reported(IN_BAR, entry("r1", "Sam Dupont")))

    composeTestRule
        .onNode(hasContentDescription("Delete Maya Bernard's message"))
        .assertIsDisplayed()
    tag(ReportsTabTestTags.deleteMessage(IN_BAR.messageId)).performClick()

    assertEquals(listOf(IN_BAR), deleted)
    assertEquals(emptyList<ReportSubject.Message>(), dismissed)
  }

  @Test
  fun removeMember_asksFirst_andRemovesOnceConfirmed() {
    showMessages(reported(IN_BAR, entry("r1", "Sam Dupont")))

    tag(ReportsTabTestTags.removeMember(IN_BAR.messageId))
        .assert(hasText("Remove Maya Bernard from the event"))
        .performClick()

    tag(RemoveMemberDialogTestTags.DIALOG).assertIsDisplayed()
    text("Remove Maya Bernard from Summer Festival?").assertIsDisplayed()
    assertEquals(emptyList<ReportSubject.Message>(), removed)
    tag(RemoveMemberDialogTestTags.CONFIRM).performClick()

    assertEquals(listOf(IN_BAR), removed)
    tag(RemoveMemberDialogTestTags.DIALOG).assertDoesNotExist()
  }

  @Test
  fun removeMember_cancelled_removesNobody() {
    showMessages(reported(IN_BAR, entry("r1", "Sam Dupont")))

    tag(ReportsTabTestTags.removeMember(IN_BAR.messageId)).performClick()
    tag(RemoveMemberDialogTestTags.CANCEL).performClick()

    tag(RemoveMemberDialogTestTags.DIALOG).assertDoesNotExist()
    assertEquals(emptyList<ReportSubject.Message>(), removed)
  }

  @Test
  fun removeMember_ofAReportHandledMeanwhile_closesTheQuestion() {
    showMessages(reported(IN_BAR, entry("r1", "Sam Dupont")))
    tag(ReportsTabTestTags.removeMember(IN_BAR.messageId)).performClick()

    tabState = ReportsUiState(isLoading = false)

    tag(RemoveMemberDialogTestTags.DIALOG).assertDoesNotExist()
    tag(ReportsTabTestTags.EMPTY).assertIsDisplayed()
    // Reported again: the question is not asked again by itself.
    tabState = ReportsUiState(listOf(reported(IN_BAR, entry("r2", "Léa Petit"))), isLoading = false)
    tag(ReportsTabTestTags.card(IN_BAR.messageId)).assertIsDisplayed()
    tag(RemoveMemberDialogTestTags.DIALOG).assertDoesNotExist()
  }

  @Test
  fun theOrganizersOwnMessage_cannotRemoveThem() {
    showMessages(reported(IN_BAR, entry("r1", "Sam Dupont"), canRemoveSender = false))

    tag(ReportsTabTestTags.removeMember(IN_BAR.messageId)).assertDoesNotExist()
    tag(ReportsTabTestTags.deleteMessage(IN_BAR.messageId)).assertIsEnabled()
  }

  @Test
  fun aReportBeingHandled_disablesItsActions() {
    showMessages(reported(IN_BAR, entry("r1", "Sam Dupont"), isHandling = true))

    tag(ReportsTabTestTags.dismiss(IN_BAR.messageId)).assertIsNotEnabled()
    tag(ReportsTabTestTags.deleteMessage(IN_BAR.messageId)).assertIsNotEnabled()
    tag(ReportsTabTestTags.removeMember(IN_BAR.messageId)).assertIsNotEnabled()
  }

  @Test
  fun peopleScreen_tellsEachNotice_inTurn() {
    composeTestRule.mainClock.autoAdvance = false
    setPeopleScreen(
        ReportsUiState(
            isLoading = false,
            notices =
                queued(
                    ReportNotice.MessageDeleted,
                    ReportNotice.SenderRemoved("Maya Bernard"),
                    ReportNotice.DeleteFailed,
                    ReportNotice.RemoveFailed(null),
                    ReportNotice.SenderGone("Maya Bernard"),
                ),
        )
    )
    val expected =
        listOf(
            "Message deleted. Report closed.",
            "Maya Bernard removed from the event. Report closed.",
            "The message could not be deleted, try again",
            "Unnamed member could not be removed from the event, try again",
            "Maya Bernard is no longer in the event. You can still delete their message.",
        )

    expected.forEachIndexed { shown, notice ->
      composeTestRule.mainClock.advanceTimeBy(500)
      text(notice).assertIsDisplayed()
      // The short duration of a Snackbar.
      composeTestRule.mainClock.advanceTimeBy(5_000)
      composeTestRule.runOnIdle { assertEquals(shown + 1, noticesShown) }
    }
  }

  @Test
  fun peopleScreen_removalNeedsConnection_whileANoticeShows_isSaidAtOnceThenTheNoticeAgain() {
    composeTestRule.mainClock.autoAdvance = false
    setPeopleScreen(
        ReportsUiState(isLoading = false, notices = queued(ReportNotice.MessageDeleted))
    )
    composeTestRule.mainClock.advanceTimeBy(500)
    text(DELETED).assertIsDisplayed()

    peopleReports =
        peopleReports.copy(
            removalNeedsConnection = ActionFailure(OfflineRemoval("Maya Bernard"), false)
        )
    Snapshot.sendApplyNotifications()
    // Within a second (#1107), in place of the notice, which was not told yet.
    composeTestRule.mainClock.advanceTimeBy(900)
    text(REMOVAL_NEEDS_CONNECTION).assertIsDisplayed()
    text(DELETED).assertDoesNotExist()
    composeTestRule.runOnIdle { assertEquals(0, noticesShown) }

    // Once it is said, the notice comes back, whole.
    composeTestRule.mainClock.advanceTimeBy(5_000)
    text(DELETED).assertIsDisplayed()
    composeTestRule.mainClock.advanceTimeBy(5_000)
    composeTestRule.runOnIdle { assertEquals(1, noticesShown) }
  }

  @Test
  fun peopleScreen_offlineManagerChange_whileANoticeShows_isSaidAtOnce() {
    composeTestRule.mainClock.autoAdvance = false
    setPeopleScreen(
        ReportsUiState(isLoading = false, notices = queued(ReportNotice.MessageDeleted))
    )
    composeTestRule.mainClock.advanceTimeBy(500)
    text(DELETED).assertIsDisplayed()

    val failed = FailedManagerChange("bar", "bob", needsConnection = true)
    peopleParticipants =
        peopleParticipants.copy(managerChangeFailure = ActionFailure(failed, retryable = false))
    Snapshot.sendApplyNotifications()
    composeTestRule.mainClock.advanceTimeBy(900)

    text(MANAGER_NEEDS_CONNECTION).assertIsDisplayed()
    text(DELETED).assertDoesNotExist()
    // The notice is told once the failure was said, not lost.
    composeTestRule.mainClock.advanceTimeBy(5_000)
    text(DELETED).assertIsDisplayed()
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

  private fun queued(vararg notices: ReportNotice) = notices.mapIndexed { id, notice ->
    QueuedNotice(id.toLong(), notice)
  }

  private fun reported(
      message: ReportSubject.Message,
      vararg reports: ReportEntry,
      senderName: String? = "Maya Bernard",
      teamName: String? = "Bar",
      canRemoveSender: Boolean = true,
      isHandling: Boolean = false,
  ) = ReportedMessage(message, senderName, teamName, reports.toList(), canRemoveSender, isHandling)

  private fun entry(
      id: String,
      reporterName: String?,
      reason: ReportReason = ReportReason.HARASSMENT,
      details: String? = null,
      at: Instant = NOW.minus(Duration.ofHours(2)),
  ) = ReportEntry(id, reporterName, reason, details, at)

  private companion object {
    const val EVENT = "event-1"
    const val DELETED = "Message deleted. Report closed."
    const val REMOVAL_NEEDS_CONNECTION = "Removing Maya Bernard from the event needs a connection"
    const val MANAGER_NEEDS_CONNECTION = "Changing a team's manager needs a connection"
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
