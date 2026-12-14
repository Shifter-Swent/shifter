// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.people

import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.chat.ChatMessage
import com.swent.shifter.model.chat.ChatRepositoryException
import com.swent.shifter.model.chat.FakeChatRepository
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.FakeMembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestRepositoryException
import com.swent.shifter.model.membership.MembershipRequestStatus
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
import io.mockk.mockk
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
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
  private val chat = FakeChatRepository(currentUserId = ORGANIZER)
  private val requests = FakeMembershipRequestRepository()

  private fun viewModel() =
      ReportsViewModel(EVENT, reports, users, teams, chat, requests, currentUserId = { ORGANIZER })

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
    assertTrue(viewModel.uiState.value.notices.isEmpty())
  }

  @Test
  fun dismiss_whenItFails_keepsTheReportAndTellsEachFailure() = runTest {
    reports.add(report("r1", IN_BAR, SAM))
    val viewModel = viewModel()
    // The fake fails every call: the list stops too, which the tab shows with Retry.
    reports.failure = ReportRepositoryException.Unknown()

    viewModel.dismiss(IN_BAR)
    viewModel.dismiss(IN_BAR)

    assertEquals(
        listOf(ReportNotice.DismissFailed, ReportNotice.DismissFailed),
        viewModel.uiState.value.notices.map { it.notice },
    )
    assertTrue(viewModel.uiState.value.loadFailed)
    reports.failure = null
    assertEquals(listOf("r1"), reportsOf().map { it.id })

    viewModel.onNoticeShown()
    assertEquals(
        listOf(ReportNotice.DismissFailed),
        viewModel.uiState.value.notices.map { it.notice },
    )
  }

  @Test
  fun deleteMessage_removesItInItsChannel_andClosesOnlyItsReports() = runTest {
    chat.add(IN_BAR.channel, chatMessage(IN_BAR))
    reports.add(report("r1", IN_BAR, SAM))
    reports.add(report("r2", IN_BAR, LEA))
    reports.add(report("r3", IN_GENERAL, LEA))
    val viewModel = viewModel()

    viewModel.deleteMessage(IN_BAR)

    val inChannel = chat.messages(IN_BAR.channel).first().single()
    assertTrue(inChannel.removed)
    assertEquals("", inChannel.text)
    assertEquals(listOf("r3"), reportsOf().map { it.id })
    assertEquals(listOf(IN_GENERAL), viewModel.uiState.value.messages.map { it.message })
    assertEquals(
        listOf(ReportNotice.MessageDeleted),
        viewModel.uiState.value.notices.map { it.notice },
    )
  }

  @Test
  fun deleteMessage_whenItFails_keepsTheReportOpenAndSaysSo() = runTest {
    chat.add(IN_BAR.channel, chatMessage(IN_BAR))
    reports.add(report("r1", IN_BAR, SAM))
    val viewModel = viewModel()
    chat.failure = ChatRepositoryException.Unknown()

    viewModel.deleteMessage(IN_BAR)

    assertEquals(listOf("r1"), reportsOf().map { it.id })
    val card = viewModel.uiState.value.messages.single()
    assertFalse(card.isHandling)
    assertEquals(
        listOf(ReportNotice.DeleteFailed),
        viewModel.uiState.value.notices.map { it.notice },
    )
  }

  @Test
  fun deleteMessage_whenOnlyClosingTheReportFails_saysTheReportIsStillOpen() = runTest {
    chat.add(IN_BAR.channel, chatMessage(IN_BAR))
    reports.add(report("r1", IN_BAR, SAM))
    val viewModel = viewModel()
    reports.failure = ReportRepositoryException.Unknown()

    viewModel.deleteMessage(IN_BAR)

    assertTrue(chat.messages(IN_BAR.channel).first().single().removed)
    assertFalse(viewModel.uiState.value.messages.single().isHandling)
    assertEquals(
        listOf(ReportNotice.DismissFailed),
        viewModel.uiState.value.notices.map { it.notice },
    )
  }

  @Test
  fun deleteMessage_ofAMessageNotListed_doesNothing() = runTest {
    chat.add(IN_BAR.channel, chatMessage(IN_BAR))
    reports.add(report("r1", IN_BAR, SAM))
    val viewModel = viewModel()

    viewModel.deleteMessage(IN_BAR.copy(messageId = "unknown"))

    assertFalse(chat.messages(IN_BAR.channel).first().single().removed)
    assertEquals(listOf("r1"), reportsOf().map { it.id })
    assertTrue(viewModel.uiState.value.notices.isEmpty())
  }

  @Test
  fun removeSender_rejectsThem_deletesTheMessage_andClosesItsReports() = runTest {
    requests.add(EVENT, request(MAYA, MembershipRequestStatus.ACCEPTED))
    requests.participants[EVENT] = mutableSetOf(MAYA, SAM)
    chat.add(IN_BAR.channel, chatMessage(IN_BAR))
    reports.add(report("r1", IN_BAR, SAM))
    reports.add(report("r2", IN_GENERAL, LEA))
    val viewModel = viewModel()

    viewModel.removeSender(IN_BAR)

    assertEquals(
        MembershipRequestStatus.REJECTED,
        requests.getMembershipRequest(EVENT, MAYA)?.status,
    )
    assertEquals(setOf(SAM), requests.participants[EVENT])
    assertTrue(chat.messages(IN_BAR.channel).first().single().removed)
    assertEquals(listOf("r2"), reportsOf().map { it.id })
    assertEquals(
        listOf(ReportNotice.SenderRemoved("Maya Bernard")),
        viewModel.uiState.value.notices.map { it.notice },
    )
  }

  @Test
  fun removeSender_whenTheRemovalFails_changesNothingAndSaysSo() = runTest {
    requests.add(EVENT, request(MAYA, MembershipRequestStatus.ACCEPTED))
    requests.failure = MembershipRequestRepositoryException.PermissionDenied()
    chat.add(IN_BAR.channel, chatMessage(IN_BAR))
    reports.add(report("r1", IN_BAR, SAM))
    val viewModel = viewModel()

    viewModel.removeSender(IN_BAR)

    requests.failure = null
    assertEquals(
        MembershipRequestStatus.ACCEPTED,
        requests.getMembershipRequest(EVENT, MAYA)?.status,
    )
    assertFalse(chat.messages(IN_BAR.channel).first().single().removed)
    assertEquals(listOf("r1"), reportsOf().map { it.id })
    assertFalse(viewModel.uiState.value.messages.single().isHandling)
    assertEquals(
        listOf(ReportNotice.RemoveFailed("Maya Bernard")),
        viewModel.uiState.value.notices.map { it.notice },
    )
  }

  @Test
  fun removeSender_whenKnownOffline_saysItNeedsAConnectionAtOnce() = runTest {
    requests.add(EVENT, request(MAYA, MembershipRequestStatus.ACCEPTED))
    chat.add(IN_BAR.channel, chatMessage(IN_BAR))
    reports.add(report("r1", IN_BAR, SAM))
    // Neither the read of the request nor the removal is tried offline.
    val untouched =
        object : MembershipRequestRepository by requests {
          override suspend fun getMembershipRequest(eventId: String, userId: String) =
              throw AssertionError("The request was read offline")

          override suspend fun reject(
              eventId: String,
              userId: String,
              seen: MembershipRequestStatus?,
          ) = throw AssertionError("The sender was removed offline")
        }
    val viewModel =
        ReportsViewModel(
            EVENT,
            reports,
            users,
            teams,
            chat,
            untouched,
            currentUserId = { ORGANIZER },
            connectivity = { true },
        )

    viewModel.removeSender(IN_BAR)

    // Apart from the notices, so it is said at once, without Retry.
    val failure = viewModel.uiState.value.removalNeedsConnection
    assertEquals(OfflineRemoval("Maya Bernard"), failure?.target)
    assertFalse(failure?.retryable ?: true)
    assertTrue(viewModel.uiState.value.notices.isEmpty())
    assertFalse(chat.messages(IN_BAR.channel).first().single().removed)
    assertEquals(listOf("r1"), reportsOf().map { it.id })
    assertFalse(viewModel.uiState.value.messages.single().isHandling)

    viewModel.onRemovalNeedsConnectionShown()
    assertNull(viewModel.uiState.value.removalNeedsConnection)
  }

  @Test
  fun removeSender_whenOnlyTheDeletionFails_keepsTheReportToDeleteItAgain() = runTest {
    requests.add(EVENT, request(MAYA, MembershipRequestStatus.ACCEPTED))
    chat.add(IN_BAR.channel, chatMessage(IN_BAR))
    reports.add(report("r1", IN_BAR, SAM))
    val viewModel = viewModel()
    chat.failure = ChatRepositoryException.Unknown()

    viewModel.removeSender(IN_BAR)

    assertEquals(
        MembershipRequestStatus.REJECTED,
        requests.getMembershipRequest(EVENT, MAYA)?.status,
    )
    assertEquals(listOf("r1"), reportsOf().map { it.id })
    assertEquals(
        listOf(ReportNotice.SenderRemoved("Maya Bernard"), ReportNotice.DeleteFailed),
        viewModel.uiState.value.notices.map { it.notice },
    )
  }

  @Test
  fun removeSender_whenOnlyClosingTheReportFails_saysTheReportIsStillOpen() = runTest {
    requests.add(EVENT, request(MAYA, MembershipRequestStatus.ACCEPTED))
    chat.add(IN_BAR.channel, chatMessage(IN_BAR))
    reports.add(report("r1", IN_BAR, SAM))
    val viewModel = viewModel()
    reports.failure = ReportRepositoryException.Unknown()

    viewModel.removeSender(IN_BAR)

    assertEquals(
        MembershipRequestStatus.REJECTED,
        requests.getMembershipRequest(EVENT, MAYA)?.status,
    )
    assertTrue(chat.messages(IN_BAR.channel).first().single().removed)
    assertEquals(
        listOf(ReportNotice.SenderRemoved("Maya Bernard"), ReportNotice.DismissFailed),
        viewModel.uiState.value.notices.map { it.notice },
    )
  }

  @Test
  fun removeSender_ofAPendingApplicant_isNotRemoved_andTheReportStays() = runTest {
    // Only a participant is removed: a pending applicant is not in the event yet.
    requests.add(EVENT, request(MAYA, MembershipRequestStatus.PENDING))
    chat.add(IN_BAR.channel, chatMessage(IN_BAR))
    reports.add(report("r1", IN_BAR, SAM))
    val viewModel = viewModel()

    viewModel.removeSender(IN_BAR)

    assertEquals(
        MembershipRequestStatus.PENDING,
        requests.getMembershipRequest(EVENT, MAYA)?.status,
    )
    assertFalse(chat.messages(IN_BAR.channel).first().single().removed)
    assertEquals(listOf("r1"), reportsOf().map { it.id })
    assertEquals(
        listOf(ReportNotice.SenderGone("Maya Bernard")),
        viewModel.uiState.value.notices.map { it.notice },
    )
  }

  @Test
  fun removeSender_noLongerInTheEvent_isNotRemovedAgain_andTheReportStays() = runTest {
    // Maya withdrew: her request is gone. Léa was removed already.
    val fromLea = IN_GENERAL.copy(senderId = LEA)
    requests.add(EVENT, request(LEA, MembershipRequestStatus.REJECTED))
    reports.add(report("r1", IN_BAR, SAM))
    reports.add(report("r2", fromLea, SAM))
    val viewModel = viewModel()

    viewModel.removeSender(IN_BAR)
    viewModel.removeSender(fromLea)

    assertEquals(setOf("r1", "r2"), reportsOf().map { it.id }.toSet())
    assertEquals(
        listOf(ReportNotice.SenderGone("Maya Bernard"), ReportNotice.SenderGone("Léa Petit")),
        viewModel.uiState.value.notices.map { it.notice },
    )
  }

  @Test
  fun notices_alike_haveIdsOfTheirOwn() = runTest {
    reports.add(report("r1", IN_BAR, SAM))
    val viewModel = viewModel()
    reports.failure = ReportRepositoryException.Unknown()

    viewModel.dismiss(IN_BAR)
    viewModel.dismiss(IN_BAR)

    val ids = viewModel.uiState.value.notices.map { it.id }
    assertEquals(2, ids.distinct().size)
  }

  @Test
  fun removeSender_ofTheOrganizersOwnMessage_isNotOffered_andDoesNothing() = runTest {
    val own = IN_GENERAL.copy(senderId = ORGANIZER)
    requests.add(EVENT, request(ORGANIZER, MembershipRequestStatus.ACCEPTED))
    reports.add(report("r1", own, SAM))
    reports.add(report("r2", IN_BAR, SAM))
    val viewModel = viewModel()

    viewModel.removeSender(own)

    val byMessage = viewModel.uiState.value.messages.associate { it.message to it.canRemoveSender }
    assertEquals(mapOf(own to false, IN_BAR to true), byMessage)
    assertEquals(
        MembershipRequestStatus.ACCEPTED,
        requests.getMembershipRequest(EVENT, ORGANIZER)?.status,
    )
    assertEquals(setOf("r1", "r2"), reportsOf().map { it.id }.toSet())
  }

  @Test
  fun actions_whileTheRemovalRuns_disableTheCard_andAreIgnored() = runTest {
    requests.add(EVENT, request(MAYA, MembershipRequestStatus.ACCEPTED))
    chat.add(IN_BAR.channel, chatMessage(IN_BAR))
    reports.add(report("r1", IN_BAR, SAM))
    val gate = CompletableDeferred<Unit>()
    val slowRequests =
        object : MembershipRequestRepository by requests {
          override suspend fun reject(
              eventId: String,
              userId: String,
              seen: MembershipRequestStatus?,
          ) {
            gate.await()
            requests.reject(eventId, userId)
          }
        }
    val viewModel =
        ReportsViewModel(EVENT, reports, users, teams, chat, slowRequests, { ORGANIZER })

    viewModel.removeSender(IN_BAR)
    assertTrue(viewModel.uiState.value.messages.single().isHandling)
    viewModel.dismiss(IN_BAR)
    viewModel.deleteMessage(IN_BAR)
    viewModel.removeSender(IN_BAR)
    assertFalse(chat.messages(IN_BAR.channel).first().single().removed)
    assertEquals(listOf("r1"), reportsOf().map { it.id })

    gate.complete(Unit)

    assertTrue(viewModel.uiState.value.messages.isEmpty())
    assertEquals(
        listOf(ReportNotice.SenderRemoved("Maya Bernard")),
        viewModel.uiState.value.notices.map { it.notice },
    )
  }

  @Test
  fun factory_buildsAViewModelOfTheEvent() = runTest {
    reports.add(report("r1", IN_BAR, SAM))

    val built =
        ReportsViewModel.factory(
                EVENT,
                RepositoryProvider(
                    authRepository = mockk(),
                    eventRepository = mockk(),
                    userRepository = users,
                    membershipRequestRepository = requests,
                    missionRepository = mockk(),
                    teamRepository = teams,
                    checkInRepository = mockk(),
                    chatRepository = chat,
                    liveLocationRepository = mockk(),
                    notificationInbox = mockk(),
                    shiftRepository = mockk(),
                    blockRepository = mockk(),
                    reportRepository = reports,
                    readMarkerRepository = mockk(),
                    accountLocalData = mockk(),
                    eventCoverRepository = mockk(),
                    syncTimeRepository = mockk(),
                    themeRepository = mockk(),
                    assigneeCandidates = mockk(),
                ),
                currentUserId = { ORGANIZER },
            )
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

  private fun chatMessage(message: ReportSubject.Message) =
      ChatMessage(
          id = message.messageId,
          senderId = message.senderId,
          text = message.text,
          sentAt = message.sentAt,
      )

  private fun request(userId: String, status: MembershipRequestStatus) =
      MembershipRequest(
          userId = userId,
          teamId = BAR.id,
          availability = listOf(AvailabilitySlot(EARLIER, LATER)),
          status = status,
          createdAt = EARLIER,
      )

  private fun user(uid: String, name: String) =
      User(uid = uid, displayName = name, email = "$uid@example.com", createdAt = EARLIER)

  private companion object {
    const val EVENT = "event-1"
    const val MAYA = "maya"
    const val SAM = "sam"
    const val LEA = "lea"
    const val ORGANIZER = "organizer"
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
