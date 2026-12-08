// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.people

import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.report.FakeReportRepository
import com.swent.shifter.model.report.Report
import com.swent.shifter.model.report.ReportReason
import com.swent.shifter.model.report.ReportRepositoryException
import com.swent.shifter.model.report.ReportSubject
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.user.DELETED_NAME
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserRepositoryException
import com.swent.shifter.utils.MainDispatcherRule
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ReportsViewModelTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  private val reports = FakeReportRepository(currentUserId = SAM, clock = { LATER })
  private val users =
      FakeUserRepository(
          listOf(user(MAYA, "Maya Bernard"), user(SAM, "Sam Dupont"), user(LEA, "Léa Petit"))
      )
  private val teams = FakeTeamRepository(listOf(BAR))

  private fun viewModel() = ReportsViewModel(EVENT, reports, users, teams)

  @Test
  fun load_showsEachReportWithTheNames_mostRecentFirst() = runTest {
    reports.add(report("r1", IN_BAR, SAM, ReportReason.HARASSMENT, "Mocks the newcomers", EARLIER))
    reports.add(report("r2", IN_GENERAL, LEA, ReportReason.SPAM, at = LATER))
    reports.add(report("r3", IN_BAR.copy(channel = ChatChannelId.Team("other", "bar")), LEA))

    val state = viewModel().uiState.value

    assertFalse(state.isLoading)
    assertFalse(state.loadFailed)
    assertEquals(
        listOf(
            ReportedMessage(
                IN_GENERAL,
                senderName = "Maya Bernard",
                teamName = null,
                reports = listOf(ReportEntry("r2", "Léa Petit", ReportReason.SPAM, null, LATER)),
            ),
            ReportedMessage(
                IN_BAR,
                senderName = "Maya Bernard",
                teamName = "Bar",
                reports =
                    listOf(
                        ReportEntry(
                            "r1",
                            "Sam Dupont",
                            ReportReason.HARASSMENT,
                            "Mocks the newcomers",
                            EARLIER,
                        )
                    ),
            ),
        ),
        state.messages,
    )
  }

  @Test
  fun load_groupsTheReportsOfOneMessage_withTheMostGivenReasonFirst() = runTest {
    reports.add(report("r1", IN_BAR, SAM, ReportReason.SPAM, at = EARLIER))
    reports.add(report("r2", IN_BAR, LEA, ReportReason.HARASSMENT, at = LATER))
    reports.add(report("r3", IN_BAR, "tom", ReportReason.SPAM, at = EARLIER.plusSeconds(1)))

    val messages = viewModel().uiState.value.messages

    assertEquals(1, messages.size)
    val message = messages.single()
    assertEquals(MESSAGE_ID, message.messageId)
    assertEquals(listOf("r2", "r3", "r1"), message.reports.map { it.id })
    assertEquals(LATER, message.lastReportedAt)
    assertEquals(listOf(ReportReason.SPAM, ReportReason.HARASSMENT), message.reasons)
  }

  @Test
  fun load_withReasonsGivenAsOften_putsTheMostRecentFirst() = runTest {
    reports.add(report("r1", IN_BAR, SAM, ReportReason.SPAM, at = EARLIER))
    reports.add(report("r2", IN_BAR, LEA, ReportReason.ILLEGAL, at = LATER))

    val message = viewModel().uiState.value.messages.single()

    assertEquals(listOf(ReportReason.ILLEGAL, ReportReason.SPAM), message.reasons)
  }

  @Test
  fun load_withoutNamesOrTeam_leavesThemOut() = runTest {
    reports.add(report("r1", IN_ADMIN.copy(senderId = "gone"), "nobody"))
    reports.add(
        report("r2", IN_BAR.copy(messageId = "m2", channel = ChatChannelId.Team(EVENT, "gone")))
    )

    val messages = viewModel().uiState.value.messages

    assertEquals(listOf(null, null), messages.map { it.teamName })
    assertNull(messages.first { it.messageId == "m1" }.senderName)
    assertNull(messages.first { it.messageId == "m1" }.reports.single().reporterName)
  }

  @Test
  fun load_whenNamesOrTeamsCannotBeRead_listsTheReportsAndReadsThemOnTheNextChange() = runTest {
    users.failure = UserRepositoryException.Unavailable()
    teams.failure = TeamRepositoryException.Unknown()
    reports.add(report("r1", IN_BAR, SAM))
    val viewModel = viewModel()
    val first = viewModel.uiState.value.messages.single()
    assertFalse(viewModel.uiState.value.loadFailed)
    assertNull(first.senderName)
    assertNull(first.teamName)

    users.failure = null
    teams.failure = null
    reports.add(report("r2", IN_GENERAL, LEA))

    val bar = viewModel.uiState.value.messages.first { it.messageId == MESSAGE_ID }
    assertEquals("Maya Bernard", bar.senderName)
    assertEquals("Sam Dupont", bar.reports.single().reporterName)
    assertEquals("Bar", bar.teamName)
  }

  @Test
  fun load_withNoReports_showsAnEmptyList() = runTest {
    val state = viewModel().uiState.value

    assertFalse(state.isLoading)
    assertTrue(state.messages.isEmpty())
  }

  @Test
  fun load_whenTheReportsFail_showsTheErrorUntilARetryReadsThem() = runTest {
    reports.add(report("r1", IN_BAR, SAM))
    reports.failure = ReportRepositoryException.NotAllowed()
    val viewModel = viewModel()
    assertTrue(viewModel.uiState.value.loadFailed)
    assertFalse(viewModel.uiState.value.isLoading)

    reports.failure = null
    viewModel.load()

    val state = viewModel.uiState.value
    assertFalse(state.loadFailed)
    assertEquals(listOf(MESSAGE_ID), state.messages.map { it.messageId })
  }

  @Test
  fun load_again_readsTheNamesAgain() = runTest {
    reports.add(report("r1", IN_BAR, SAM))
    val viewModel = viewModel()
    users.deleteAccountData(MAYA)
    teams.updateTeam(EVENT, BAR.id, name = "Main bar", description = "", icon = "")

    viewModel.load()

    val message = viewModel.uiState.value.messages.single()
    assertEquals(DELETED_NAME, message.senderName)
    assertEquals("Main bar", message.teamName)
  }

  @Test
  fun load_whenRefusedWhileListening_clearsTheReports() = runTest {
    reports.add(report("r1", IN_BAR, SAM))
    val viewModel = viewModel()

    reports.failure = ReportRepositoryException.NotAllowed()

    assertTrue(viewModel.uiState.value.loadFailed)
    assertTrue(viewModel.uiState.value.messages.isEmpty())
  }

  @Test
  fun load_whenUnavailableWhileListening_keepsTheReportsShown() = runTest {
    reports.add(report("r1", IN_BAR, SAM))
    val viewModel = viewModel()

    reports.failure = ReportRepositoryException.Unavailable()

    assertTrue(viewModel.uiState.value.loadFailed)
    assertEquals(listOf(IN_BAR), viewModel.uiState.value.messages.map { it.message })
  }

  @Test
  fun reports_madeWhileTheTabIsOpen_showUpInRealTime() = runTest {
    reports.add(report("r1", IN_BAR, LEA, at = EARLIER))
    val viewModel = viewModel()

    reports.report(IN_BAR, ReportReason.SPAM, "Ads")

    val message = viewModel.uiState.value.messages.single()
    assertEquals("Bar", message.teamName)
    assertEquals(
        listOf(
            ReportEntry(reportsOf().first().id, "Sam Dupont", ReportReason.SPAM, "Ads", LATER),
            ReportEntry("r1", "Léa Petit", ReportReason.SPAM, null, EARLIER),
        ),
        message.reports,
    )
  }

  @Test
  fun dismiss_handlesEveryReportOfTheMessage_andLeavesTheOthers() = runTest {
    reports.add(report("r1", IN_BAR, SAM))
    reports.add(report("r2", IN_BAR, LEA))
    reports.add(report("r3", IN_GENERAL, LEA))
    val viewModel = viewModel()

    viewModel.dismiss(IN_BAR)

    assertEquals(listOf("m1"), viewModel.uiState.value.messages.map { it.messageId })
    assertEquals(listOf("r3"), reportsOf().map { it.id })
  }

  @Test
  fun dismiss_ofAMessageWhoseIdIsAlsoUsedInAnotherChannel_leavesTheOther() = runTest {
    val sameIdInGeneral = IN_GENERAL.copy(messageId = MESSAGE_ID)
    reports.add(report("r1", IN_BAR, SAM))
    reports.add(report("r2", sameIdInGeneral, LEA))
    val viewModel = viewModel()

    viewModel.dismiss(sameIdInGeneral)

    assertEquals(listOf(IN_BAR), viewModel.uiState.value.messages.map { it.message })
    assertEquals(listOf("r1"), reportsOf().map { it.id })
  }

  @Test
  fun dismiss_ofAMessageNotListed_doesNothing() = runTest {
    reports.add(report("r1", IN_BAR, SAM))
    val viewModel = viewModel()

    viewModel.dismiss(IN_BAR.copy(messageId = "unknown"))

    assertEquals(listOf("r1"), reportsOf().map { it.id })
    assertEquals(0, viewModel.uiState.value.dismissFailures)
  }

  @Test
  fun dismiss_whenItFails_keepsTheReportAndCountsEachFailure() = runTest {
    reports.add(report("r1", IN_BAR, SAM))
    val viewModel = viewModel()
    // The fake fails every call: the list stops too, which the tab shows with Retry.
    reports.failure = ReportRepositoryException.Unknown()

    viewModel.dismiss(IN_BAR)
    viewModel.dismiss(IN_BAR)

    assertEquals(2, viewModel.uiState.value.dismissFailures)
    assertTrue(viewModel.uiState.value.loadFailed)
    reports.failure = null
    assertEquals(listOf("r1"), reportsOf().map { it.id })

    viewModel.onDismissErrorShown()
    assertEquals(0, viewModel.uiState.value.dismissFailures)
  }

  @Test
  fun factory_buildsAViewModelOfTheEvent() = runTest {
    reports.add(report("r1", IN_BAR, SAM))

    val built =
        ReportsViewModel.factory(EVENT, reports, users, teams)
            .create(ReportsViewModel::class.java, CreationExtras.Empty)

    assertEquals(listOf(MESSAGE_ID), built.uiState.value.messages.map { it.messageId })
  }

  private suspend fun reportsOf(): List<Report> = reports.openReports(EVENT).first()

  private fun report(
      id: String,
      message: ReportSubject.Message,
      reporterId: String = SAM,
      reason: ReportReason = ReportReason.SPAM,
      details: String? = null,
      at: Instant = EARLIER,
  ) = Report(id, message, reporterId, reason, details, at)

  private fun user(uid: String, name: String) =
      User(uid = uid, displayName = name, email = "$uid@example.com", createdAt = EARLIER)

  private companion object {
    const val EVENT = "event-1"
    const val MAYA = "maya"
    const val SAM = "sam"
    const val LEA = "lea"
    const val MESSAGE_ID = "m0"
    val EARLIER: Instant = Instant.parse("2027-06-20T09:30:00Z")
    val LATER: Instant = Instant.parse("2027-06-20T11:30:00Z")
    val BAR =
        Team(
            id = "bar",
            eventId = EVENT,
            name = "Bar",
            description = "",
            icon = "",
            createdAt = EARLIER,
        )
    val IN_BAR =
        ReportSubject.Message(
            ChatChannelId.Team(EVENT, "bar"),
            MESSAGE_ID,
            MAYA,
            "Ice is running low at the bar",
            EARLIER,
        )
    val IN_GENERAL =
        ReportSubject.Message(
            ChatChannelId.General(EVENT),
            "m1",
            MAYA,
            "Free festival tickets",
            EARLIER,
        )
    val IN_ADMIN = IN_GENERAL.copy(channel = ChatChannelId.Admin(EVENT))
  }
}
