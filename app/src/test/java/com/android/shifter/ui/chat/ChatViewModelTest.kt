// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.block.BlockRepositoryException
import com.swent.shifter.model.block.BlockedUser
import com.swent.shifter.model.block.FakeBlockRepository
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.chat.ChatMessage
import com.swent.shifter.model.chat.ChatRepositoryException
import com.swent.shifter.model.chat.ChatRules
import com.swent.shifter.model.chat.FakeChatRepository
import com.swent.shifter.model.chat.FakeReadMarkerRepository
import com.swent.shifter.model.chat.ReadMarkerRepository
import com.swent.shifter.model.report.FakeReportRepository
import com.swent.shifter.model.report.ReportReason
import com.swent.shifter.model.report.ReportRepositoryException
import com.swent.shifter.model.report.ReportRules
import com.swent.shifter.model.report.ReportSubject
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.PublicProfile
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.UserRepositoryException
import com.swent.shifter.utils.MainDispatcherRule
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChatViewModelTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  private val chat = FakeChatRepository(currentUserId = ME, clock = { SENT_AT.plusSeconds(60) })
  private val users =
      FakeUserRepository(listOf(user(ME, "Liam"), user(OTHER, "Alice"), user(NAMELESS, " ")))

  private val profiles = CountingUserRepository(users)

  private val teams = FakeTeamRepository(listOf(team(managerId = OTHER)))

  private val blocks = FakeBlockRepository()

  private val reports = FakeReportRepository(currentUserId = ME)

  private val storedMarkers = FakeReadMarkerRepository()

  private val readMarkers = FailingReadMarkerRepository(storedMarkers)

  /** Whether the phone is known to be offline, as the view models read it. */
  private var knownOffline = false

  private fun viewModel(channel: ChatChannelId = CHANNEL, asOrganizer: Boolean = false) =
      ChatViewModel(
          channel,
          asOrganizer,
          chat,
          profiles,
          teams,
          blocks,
          reports,
          readMarkers,
          connectivity = { knownOffline },
          clock = { OPENED_AT },
      ) {
        ME
      }

  /** The marker of [ME] in [CHANNEL] stored on the phone, read past any failure or gate. */
  private suspend fun storedMarker(): Instant? = storedMarkers.lastRead(ME, CHANNEL).first()

  /** Opens the actions on [messageId], then its report, with [reason] chosen and [details]. */
  private fun ChatViewModel.writeReport(
      messageId: String,
      reason: ReportReason?,
      details: String = "",
  ) {
    openActions(messageId)
    askToReport()
    reason?.let(::onReportReasonChange)
    onReportDetailsChange(details)
  }

  /** The report being written, which the test expects open. */
  private val ChatViewModel.report: MessageAction.Report
    get() = uiState.value.action as MessageAction.Report

  /** Opens the actions on [messageId], then confirms blocking its sender. */
  private fun ChatViewModel.blockSenderOf(messageId: String) {
    openActions(messageId)
    askToBlock()
    block()
  }

  /** A view model of the event's [channel], opened by its organizer, who may announce there. */
  private fun organizerViewModel(channel: ChatChannelId): ChatViewModel {
    chat.announcingChannels = setOf(channel)
    return viewModel(channel, asOrganizer = true)
  }

  /** A view model of the team that [ME] manages, and may announce in. */
  private fun managerViewModel(): ChatViewModel {
    teams.teams[0] = team(managerId = ME)
    chat.announcingChannels = setOf(CHANNEL)
    return viewModel()
  }

  private fun ChatViewModel.announce(text: String) {
    onAnnouncementChange(true)
    onDraftChange(text)
    send()
  }

  private fun receive(
      id: String,
      from: String,
      text: String,
      announcement: Boolean = false,
      channel: ChatChannelId = CHANNEL,
      sentAt: Instant = SENT_AT,
  ) = chat.add(channel, ChatMessage(id, from, text, sentAt, announcement = announcement))

  @Test
  fun generalChannel_showsAndSendsItsOwnMessages() = runTest {
    val general = ChatChannelId.General(EVENT)
    receive("1", OTHER, "Welcome everyone", channel = general)
    receive("2", OTHER, "Bar team only")
    val viewModel = viewModel(general)

    viewModel.onDraftChange("Hello all")
    viewModel.send()

    assertEquals(
        listOf("Welcome everyone", "Hello all"),
        viewModel.uiState.value.messages.map { it.text },
    )
    assertEquals(listOf("Bar team only"), chat.messages(CHANNEL).first().map { it.text })
  }

  @Test
  fun canAnnounce_asTheOrganizerInTheGeneralChannel_isTrue() = runTest {
    assertTrue(organizerViewModel(ChatChannelId.General(EVENT)).uiState.value.canAnnounce)
  }

  @Test
  fun canAnnounce_asTheOrganizerInTheAdminChannel_isTrue() = runTest {
    assertTrue(organizerViewModel(ChatChannelId.Admin(EVENT)).uiState.value.canAnnounce)
  }

  @Test
  fun canAnnounce_asTheOrganizerInATeamChannel_isFalse() = runTest {
    // The rules leave a team's announcements to its manager, not to the organizer.
    assertFalse(viewModel(CHANNEL, asOrganizer = true).uiState.value.canAnnounce)
  }

  @Test
  fun send_organizerAnnouncementInTheGeneralChannel_isSentAsAnAnnouncement() = runTest {
    val general = ChatChannelId.General(EVENT)
    val viewModel = organizerViewModel(general)

    viewModel.announce("Gates open at 9:00")

    assertTrue(viewModel.uiState.value.messages.single().isAnnouncement)
    assertEquals(listOf(true), chat.messages(general).first().map { it.announcement })
  }

  @Test
  fun generalChannel_doesNotOfferToAnnounce_evenToTheTeamManager() = runTest {
    teams.teams[0] = team(managerId = ME)
    val viewModel = viewModel(ChatChannelId.General(EVENT))

    viewModel.announce("Gates open at 9:00")

    assertFalse(viewModel.uiState.value.canAnnounce)
    assertEquals(
        listOf(false),
        chat.messages(ChatChannelId.General(EVENT)).first().map { it.announcement },
    )
  }

  @Test
  fun adminChannel_doesNotOfferToAnnounce_toAManager() = runTest {
    teams.teams[0] = team(managerId = ME)

    assertFalse(viewModel(ChatChannelId.Admin(EVENT)).uiState.value.canAnnounce)
  }

  @Test
  fun send_organizerAnnouncementRefused_keepsTheOptionAndTheText() = runTest {
    val general = ChatChannelId.General(EVENT)
    val viewModel = organizerViewModel(general)
    chat.announcingChannels = emptySet()

    viewModel.announce("Gates open at 9:00")

    val state = viewModel.uiState.value
    assertTrue(state.announcementRefused)
    assertTrue(state.canAnnounce)
    assertTrue(state.asAnnouncement)
    assertEquals("Gates open at 9:00", state.draft)
  }

  @Test
  fun load_showsTheMessagesWithTheirSenders() = runTest {
    receive("1", OTHER, "Hello")
    receive("2", ME, "Hi")

    val state = viewModel().uiState.value

    assertFalse(state.isLoading)
    assertNull(state.error)
    assertEquals(listOf("Hello", "Hi"), state.messages.map { it.text })
    assertEquals(listOf("Alice", "Liam"), state.messages.map { it.senderName })
    assertEquals(listOf(false, true), state.messages.map { it.isMine })
    assertEquals(SENT_AT, state.messages.first().sentAt)
  }

  @Test
  fun load_givesEachMessageTheIdOfItsSender() = runTest {
    receive("1", OTHER, "Hello")
    receive("2", ME, "Hi")
    receive("3", NAMELESS, "Hey")

    val state = viewModel().uiState.value

    assertEquals(listOf(OTHER, ME, NAMELESS), state.messages.map { it.senderId })
  }

  @Test
  fun load_withAnEmptyChannel_showsNoMessages() = runTest {
    val state = viewModel().uiState.value

    assertFalse(state.isLoading)
    assertTrue(state.messages.isEmpty())
  }

  @Test
  fun messages_fromAnotherMember_showUpInRealTime() = runTest {
    val viewModel = viewModel()

    receive("1", OTHER, "Anyone at gate B?")

    assertEquals(listOf("Anyone at gate B?"), viewModel.uiState.value.messages.map { it.text })
  }

  @Test
  fun messages_fromASenderWithoutName_haveNoName() = runTest {
    receive("1", NAMELESS, "Hello")
    receive("2", "unknown-user", "Hey")

    val names = viewModel().uiState.value.messages.map { it.senderName }

    assertEquals(listOf(null, null), names)
  }

  @Test
  fun messages_whenTheProfilesFail_areShownWithoutNames() = runTest {
    users.failure = UserRepositoryException.Unavailable()
    receive("1", OTHER, "Hello")

    val state = viewModel().uiState.value

    assertEquals(listOf("Hello"), state.messages.map { it.text })
    assertNull(state.messages.single().senderName)
  }

  @Test
  fun messages_whileANameIsLoading_stillShowUpInRealTime() = runTest {
    val release = CompletableDeferred<Unit>()
    profiles.release = release
    val viewModel = viewModel()

    receive("1", OTHER, "Hello")
    receive("2", OTHER, "Anyone at gate B?")

    val messages = viewModel.uiState.value.messages
    assertEquals(listOf("Hello", "Anyone at gate B?"), messages.map { it.text })
    assertEquals(listOf(null, null), messages.map { it.senderName })

    release.complete(Unit)

    assertEquals(listOf("Alice", "Alice"), viewModel.uiState.value.messages.map { it.senderName })
  }

  @Test
  fun messages_whenANameFails_readItAgainOnlyOnTheNextLoad() = runTest {
    users.failure = UserRepositoryException.Unavailable()
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()

    receive("2", OTHER, "Anyone at gate B?")

    assertEquals(1, profiles.reads)

    users.failure = null
    viewModel.load()

    assertEquals(2, profiles.reads)
    assertEquals(listOf("Alice", "Alice"), viewModel.uiState.value.messages.map { it.senderName })
  }

  @Test
  fun load_whenUnavailable_showsOffline() = runTest {
    chat.failure = ChatRepositoryException.Unavailable()

    val state = viewModel().uiState.value

    assertFalse(state.isLoading)
    assertEquals(ChatError.OFFLINE, state.error)
  }

  @Test
  fun load_whenItFails_showsTheUnexpectedError() = runTest {
    chat.failure = ChatRepositoryException.Unknown()

    assertEquals(ChatError.UNEXPECTED, viewModel().uiState.value.error)
  }

  @Test
  fun load_whenNotAllowed_showsNotAllowed() = runTest {
    chat.failure = ChatRepositoryException.NotAllowed()

    assertEquals(ChatError.NOT_ALLOWED, viewModel().uiState.value.error)
  }

  @Test
  fun messages_whenAccessIsLost_hideTheMessagesAndShowNotAllowed() = runTest {
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()

    chat.failure = ChatRepositoryException.NotAllowed()

    val state = viewModel.uiState.value
    assertEquals(ChatError.NOT_ALLOWED, state.error)
    assertTrue(state.messages.isEmpty())
  }

  @Test
  fun messages_whenAccessIsLost_hideThePendingMessagesAndBlockSending() = runTest {
    chat.confirmation = CompletableDeferred()
    val viewModel = viewModel()
    viewModel.onDraftChange("On my way")
    viewModel.send()

    chat.failure = ChatRepositoryException.NotAllowed()
    viewModel.onDraftChange("Hello?")

    val state = viewModel.uiState.value
    assertTrue(state.messages.isEmpty())
    assertFalse(state.canSend)
  }

  @Test
  fun load_afterAnError_showsTheMessages() = runTest {
    chat.failure = ChatRepositoryException.Unavailable()
    val viewModel = viewModel()
    chat.failure = null
    receive("1", OTHER, "Hello")

    viewModel.load()

    assertNull(viewModel.uiState.value.error)
    assertEquals(listOf("Hello"), viewModel.uiState.value.messages.map { it.text })
  }

  @Test
  fun canSend_withBlankOrTooLongText_isFalse() {
    val listed = ChatUiState(isLoading = false)
    assertFalse(listed.copy(draft = "   ").canSend)
    assertFalse(listed.copy(draft = "a".repeat(ChatRules.MAX_TEXT_LENGTH + 1)).canSend)
    assertTrue(listed.copy(draft = " ${"a".repeat(ChatRules.MAX_TEXT_LENGTH)} ").canSend)
  }

  @Test
  fun canSend_whileLoadingOrNotAllowed_isFalse() {
    assertFalse(ChatUiState(draft = "Hi", isLoading = true).canSend)
    assertFalse(ChatUiState(draft = "Hi", isLoading = false, error = ChatError.NOT_ALLOWED).canSend)
    assertTrue(ChatUiState(draft = "Hi", isLoading = false, error = ChatError.OFFLINE).canSend)
  }

  @Test
  fun send_withBlankText_sendsNothing() = runTest {
    val viewModel = viewModel()
    viewModel.onDraftChange("   ")

    viewModel.send()

    assertTrue(viewModel.uiState.value.messages.isEmpty())
  }

  @Test
  fun send_online_showsTheMessageAtOnceAsSent() = runTest {
    val viewModel = viewModel()
    viewModel.onDraftChange("  On my way  ")

    viewModel.send()

    val state = viewModel.uiState.value
    assertEquals("", state.draft)
    val message = state.messages.single()
    assertEquals("On my way", message.text)
    assertTrue(message.isMine)
    assertFalse(message.isPending)
  }

  @Test
  fun send_offline_showsTheMessageAsPendingUntilConfirmed() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    chat.confirmation = confirmation
    val viewModel = viewModel()
    viewModel.onDraftChange("On my way")

    viewModel.send()

    assertTrue(viewModel.uiState.value.messages.single().isPending)

    confirmation.complete(Unit)

    assertFalse(viewModel.uiState.value.messages.single().isPending)
  }

  @Test
  fun send_notConfirmedInTime_keepsTheMessagePendingAndDoesNotGiveTheTextBack() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    chat.confirmation = confirmation
    val viewModel = viewModel()
    viewModel.onDraftChange("On my way")
    viewModel.send()

    confirmation.completeExceptionally(ChatRepositoryException.Unavailable())

    // Still queued by the backend: giving the text back would let the user post it twice.
    val state = viewModel.uiState.value
    assertEquals("", state.draft)
    assertFalse(state.sendFailed)
    assertTrue(state.messages.single().isPending)
  }

  @Test
  fun send_notConfirmedInTime_showsTheMessageAsSentOnceDelivered() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    chat.confirmation = confirmation
    val viewModel = viewModel()
    viewModel.onDraftChange("On my way")
    viewModel.send()
    confirmation.completeExceptionally(ChatRepositoryException.Unavailable())

    // The connection is back: the backend gets the message it still had queued.
    chat.confirmPending()

    val state = viewModel.uiState.value
    assertEquals("", state.draft)
    assertFalse(state.messages.single().isPending)
  }

  @Test
  fun send_deliveredAfterGivingUp_doesNotComeBackAsPending() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    chat.confirmation = confirmation
    val viewModel = viewModel()
    viewModel.onDraftChange("On my way")
    viewModel.send()
    confirmation.completeExceptionally(ChatRepositoryException.Unavailable())
    chat.confirmPending()

    // Newer than the message, sent a minute after SENT_AT, and enough that the channel stops
    // listing it.
    val later = SENT_AT.plusSeconds(120)
    repeat(ChatRules.MAX_MESSAGES) { receive("new-$it", OTHER, "Hello", sentAt = later) }

    val messages = viewModel.uiState.value.messages
    assertEquals(ChatRules.MAX_MESSAGES, messages.size)
    assertTrue(messages.none { it.isPending })
  }

  /** #860: the backend refuses, once back online, a message send gave up waiting for. */
  @Test
  fun send_refusedAfterGivingUp_givesTheTextBack() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    chat.confirmation = confirmation
    val viewModel = viewModel()
    viewModel.onDraftChange("On my way")
    viewModel.send()
    confirmation.completeExceptionally(ChatRepositoryException.Unavailable())

    chat.lateAnswer.completeExceptionally(ChatRepositoryException.NotAllowed())

    val state = viewModel.uiState.value
    assertEquals("On my way", state.draft)
    assertTrue(state.sendFailed)
    assertTrue(state.messages.isEmpty())
  }

  @Test
  fun send_refusedAfterAccessLost_givesTheTextBack() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    chat.confirmation = confirmation
    val viewModel = viewModel()
    viewModel.onDraftChange("On my way")
    viewModel.send()
    confirmation.completeExceptionally(ChatRepositoryException.Unavailable())

    // Removed from the team: the channel says so before the backend refuses the message.
    chat.failure = ChatRepositoryException.NotAllowed()
    chat.lateAnswer.completeExceptionally(ChatRepositoryException.NotAllowed())

    val state = viewModel.uiState.value
    assertEquals(ChatError.NOT_ALLOWED, state.error)
    assertEquals("On my way", state.draft)
    assertTrue(state.sendFailed)
  }

  @Test
  fun send_severalRefusedAfterGivingUp_givesAllTheTextsBack() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    chat.confirmation = confirmation
    val viewModel = viewModel()
    for (text in listOf("A", "B", "C")) {
      viewModel.onDraftChange(text)
      viewModel.send()
    }
    confirmation.completeExceptionally(ChatRepositoryException.Unavailable())

    // Removed from the team while offline: the three are refused once back online.
    chat.lateAnswer.completeExceptionally(ChatRepositoryException.NotAllowed())

    val state = viewModel.uiState.value
    assertEquals("A\nB\nC", state.draft)
    assertTrue(state.sendFailed)
    assertTrue(state.messages.isEmpty())
  }

  @Test
  fun send_refusedWhileDraftingAnAnnouncement_addsItAsAMessage() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    chat.confirmation = confirmation
    val viewModel = managerViewModel()
    viewModel.onDraftChange("On my way")
    viewModel.send()
    confirmation.completeExceptionally(ChatRepositoryException.Unavailable())
    viewModel.onAnnouncementChange(true)
    viewModel.onDraftChange("Gates open at 9:00")

    chat.lateAnswer.completeExceptionally(ChatRepositoryException.NotAllowed())

    val state = viewModel.uiState.value
    assertEquals("Gates open at 9:00\nOn my way", state.draft)
    // A normal message is never announced because the draft was.
    assertFalse(state.asAnnouncement)
    assertTrue(state.sendFailed)
  }

  @Test
  fun send_failingOtherwiseAfterGivingUp_givesTheTextBack() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    chat.confirmation = confirmation
    val viewModel = viewModel()
    viewModel.onDraftChange("On my way")
    viewModel.send()
    confirmation.completeExceptionally(ChatRepositoryException.Unavailable())

    chat.lateAnswer.completeExceptionally(ChatRepositoryException.Unknown())

    val state = viewModel.uiState.value
    assertEquals("On my way", state.draft)
    assertTrue(state.sendFailed)
    assertTrue(state.messages.isEmpty())
  }

  @Test
  fun load_withAMessageStillQueued_showsItPendingUntilDelivered() = runTest {
    // Sent offline before the channel was opened again, and still queued.
    chat.add(CHANNEL, ChatMessage("1", ME, "On my way", SENT_AT, pending = true))
    val viewModel = viewModel()

    assertTrue(viewModel.uiState.value.messages.single().isPending)

    chat.confirmPending()

    assertFalse(viewModel.uiState.value.messages.single().isPending)
  }

  @Test
  fun send_refusedOnceConfirmed_removesTheMessageAndGivesTheTextBack() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    chat.confirmation = confirmation
    val viewModel = viewModel()
    viewModel.onDraftChange("On my way")
    viewModel.send()

    confirmation.completeExceptionally(ChatRepositoryException.NotAllowed())

    val state = viewModel.uiState.value
    assertEquals("On my way", state.draft)
    assertTrue(state.sendFailed)
    assertTrue(state.messages.isEmpty())
  }

  @Test
  fun send_offline_withTheSameTextAsAnOlderMessage_marksOnlyTheNewOneAsPending() = runTest {
    receive("old", ME, "OK")
    chat.confirmation = CompletableDeferred()
    val viewModel = viewModel()
    viewModel.onDraftChange("OK")

    viewModel.send()

    assertEquals(listOf(false, true), viewModel.uiState.value.messages.map { it.isPending })
  }

  @Test
  fun send_theSameTextTwiceOffline_showsBothMessages() = runTest {
    chat.confirmation = CompletableDeferred()
    val viewModel = viewModel()
    viewModel.onDraftChange("OK")
    viewModel.send()
    viewModel.onDraftChange("OK")

    viewModel.send()

    // A message being sent is told apart by the ids listed before it, each listed message stands
    // for one of them at most, and the list keys its rows by id: each message needs its own.
    val messages = viewModel.uiState.value.messages
    assertEquals(listOf("OK", "OK"), messages.map { it.text })
    assertEquals(chat.messages(CHANNEL).first().map { it.id }, messages.map { it.id })
  }

  @Test
  fun send_whenItFails_givesTheTextBack() = runTest {
    val viewModel = viewModel()
    chat.failure = ChatRepositoryException.Unknown()
    viewModel.onDraftChange("On my way")

    viewModel.send()

    val state = viewModel.uiState.value
    assertEquals("On my way", state.draft)
    assertTrue(state.sendFailed)
    assertTrue(state.messages.isEmpty())
  }

  @Test
  fun send_whenItFailsWithABlankDraft_givesTheTextBack() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    chat.confirmation = confirmation
    val viewModel = viewModel()
    viewModel.onDraftChange("On my way")
    viewModel.send()
    viewModel.onDraftChange(" ")

    confirmation.completeExceptionally(ChatRepositoryException.NotAllowed())

    assertEquals("On my way", viewModel.uiState.value.draft)
  }

  @Test
  fun onDraftChange_clearsTheSendFailure() = runTest {
    val viewModel = viewModel()
    chat.failure = ChatRepositoryException.Unknown()
    viewModel.onDraftChange("On my way")
    viewModel.send()

    viewModel.onDraftChange("On my way!")

    assertFalse(viewModel.uiState.value.sendFailed)
  }

  @Test
  fun messages_withAnAnnouncement_areMarkedAsAnnouncements() = runTest {
    receive("1", OTHER, "Gates open at 9:00", announcement = true)
    receive("2", OTHER, "Hello")

    val messages = viewModel().uiState.value.messages

    assertEquals(listOf(true, false), messages.map { it.isAnnouncement })
  }

  @Test
  fun messages_removedByTheOrganizer_showAsRemovedWithoutText() = runTest {
    receive("1", OTHER, "Gates open at 9:00", announcement = true)
    receive("2", OTHER, "Hello")
    val viewModel = viewModel()

    chat.remove(CHANNEL, "1")

    val (removed, kept) = viewModel.uiState.value.messages
    assertTrue(removed.isRemoved)
    assertEquals("", removed.text)
    // Its announcement went with its text.
    assertFalse(removed.isAnnouncement)
    assertFalse(kept.isRemoved)
    assertEquals("Hello", kept.text)
  }

  @Test
  fun canAnnounce_asTheTeamManager_isTrue() = runTest {
    assertTrue(managerViewModel().uiState.value.canAnnounce)
  }

  @Test
  fun canAnnounce_asAMember_isFalse() = runTest {
    assertFalse(viewModel().uiState.value.canAnnounce)
  }

  @Test
  fun teamName_inATeamChannel_isTheNameOfTheTeam() = runTest {
    assertEquals("Gate B", viewModel().uiState.value.teamName)
  }

  @Test
  fun teamName_whenTheTeamCannotBeRead_isNull() = runTest {
    teams.failure = TeamRepositoryException.Unavailable()

    assertNull(viewModel().uiState.value.teamName)
  }

  @Test
  fun teamName_inTheGeneralChannel_isNull() = runTest {
    assertNull(viewModel(ChatChannelId.General(EVENT)).uiState.value.teamName)
  }

  @Test
  fun canAnnounce_whenTheTeamCannotBeRead_isFalse() = runTest {
    teams.teams[0] = team(managerId = ME)
    teams.failure = TeamRepositoryException.Unavailable()

    assertFalse(viewModel().uiState.value.canAnnounce)
  }

  @Test
  fun onAnnouncementChange_withoutTheRight_isIgnored() = runTest {
    val viewModel = viewModel()

    viewModel.onAnnouncementChange(true)

    assertFalse(viewModel.uiState.value.asAnnouncement)
  }

  @Test
  fun send_asAnnouncement_sendsAnAnnouncementAndResetsTheOption() = runTest {
    val viewModel = managerViewModel()

    viewModel.announce("Gates open at 9:00")

    val state = viewModel.uiState.value
    assertFalse(state.asAnnouncement)
    assertTrue(state.messages.single().isAnnouncement)
    assertFalse(state.messages.single().isPending)
  }

  @Test
  fun send_withoutTheOption_sendsANormalMessage() = runTest {
    val viewModel = managerViewModel()
    viewModel.onDraftChange("On my way")

    viewModel.send()

    assertFalse(viewModel.uiState.value.messages.single().isAnnouncement)
  }

  @Test
  fun send_offlineAnnouncement_showsItPendingAsAnAnnouncement() = runTest {
    chat.confirmation = CompletableDeferred()
    val viewModel = managerViewModel()

    viewModel.announce("Gates open at 9:00")

    val message = viewModel.uiState.value.messages.single()
    assertTrue(message.isPending)
    assertTrue(message.isAnnouncement)
  }

  @Test
  fun send_announcementRefused_keepsTheTextAndShowsTheRefusal() = runTest {
    val viewModel = managerViewModel()
    chat.announcingChannels = emptySet()

    viewModel.announce("Gates open at 9:00")

    val state = viewModel.uiState.value
    assertEquals("Gates open at 9:00", state.draft)
    assertTrue(state.asAnnouncement)
    assertTrue(state.announcementRefused)
    assertFalse(state.sendFailed)
    assertTrue(state.messages.isEmpty())
  }

  @Test
  fun send_announcementKnownOffline_keepsTheDraftAndSaysItNeedsAConnection() = runTest {
    val viewModel = managerViewModel()
    knownOffline = true

    viewModel.announce("Gates open at 9:00")

    val state = viewModel.uiState.value
    assertEquals("Gates open at 9:00", state.draft)
    assertTrue(state.asAnnouncement)
    assertTrue(state.announcementNeedsConnection)
    assertFalse(state.sendFailed)
    assertFalse(state.isAnnouncing)
    // Never shown as being sent, so it cannot show up for a moment and disappear.
    assertTrue(state.messages.isEmpty())
    assertTrue(chat.messages(CHANNEL).first().isEmpty())
  }

  @Test
  fun send_messageKnownOffline_isStillKeptOnThePhone() = runTest {
    chat.confirmation = CompletableDeferred()
    val viewModel = managerViewModel()
    knownOffline = true

    viewModel.onDraftChange("On my way")
    viewModel.send()

    val state = viewModel.uiState.value
    assertEquals("", state.draft)
    assertFalse(state.announcementNeedsConnection)
    assertTrue(state.messages.single().isPending)
  }

  @Test
  fun send_announcementThatCannotReachTheBackend_givesTheTextBackAndSaysItNeedsAConnection() =
      runTest {
        chat.announcementFailure = ChatRepositoryException.NeedsConnection()
        val viewModel = managerViewModel()

        viewModel.announce("Gates open at 9:00")

        val state = viewModel.uiState.value
        assertEquals("Gates open at 9:00", state.draft)
        assertTrue(state.asAnnouncement)
        assertTrue(state.announcementNeedsConnection)
        assertFalse(state.sendFailed)
        assertFalse(state.announcementRefused)
        assertFalse(state.isAnnouncing)
        assertTrue(state.messages.isEmpty())
      }

  @Test
  fun send_whileAnAnnouncementIsBeingSent_cannotSendAgain() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    chat.confirmation = confirmation
    val viewModel = managerViewModel()
    viewModel.announce("Gates open at 9:00")
    viewModel.onDraftChange("Gates open at 9:00")

    assertTrue(viewModel.uiState.value.isAnnouncing)
    assertFalse(viewModel.uiState.value.canSend)
    viewModel.send()
    assertEquals(1, chat.messages(CHANNEL).first().size)

    confirmation.complete(Unit)

    assertFalse(viewModel.uiState.value.isAnnouncing)
    assertTrue(viewModel.uiState.value.canSend)
  }

  @Test
  fun onDraftChange_afterAnAnnouncementNeedingAConnection_clearsTheMessage() = runTest {
    val viewModel = managerViewModel()
    knownOffline = true
    viewModel.announce("Gates open at 9:00")

    viewModel.onDraftChange("Gates open at 9:30")

    assertFalse(viewModel.uiState.value.announcementNeedsConnection)
  }

  @Test
  fun onAnnouncementChange_afterAnAnnouncementNeedingAConnection_clearsTheMessage() = runTest {
    val viewModel = managerViewModel()
    knownOffline = true
    viewModel.announce("Gates open at 9:00")

    viewModel.onAnnouncementChange(false)

    val state = viewModel.uiState.value
    assertFalse(state.announcementNeedsConnection)
    assertTrue(state.canSend)
  }

  @Test
  fun send_announcementRefusedOnceConfirmed_givesTheTextBack() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    chat.confirmation = confirmation
    val viewModel = managerViewModel()
    viewModel.announce("Gates open at 9:00")

    confirmation.completeExceptionally(ChatRepositoryException.NotAllowed())

    val state = viewModel.uiState.value
    assertEquals("Gates open at 9:00", state.draft)
    assertTrue(state.asAnnouncement)
    assertTrue(state.announcementRefused)
    assertTrue(state.messages.isEmpty())
  }

  @Test
  fun send_announcementRefusedAfterTypingAnother_addsItUnderTheNewDraft() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    chat.confirmation = confirmation
    val viewModel = managerViewModel()
    viewModel.announce("Gates open at 9:00")
    viewModel.onDraftChange("On my way")

    confirmation.completeExceptionally(ChatRepositoryException.NotAllowed())

    val state = viewModel.uiState.value
    assertEquals("On my way\nGates open at 9:00", state.draft)
    assertFalse(state.asAnnouncement)
    assertTrue(state.announcementRefused)
  }

  @Test
  fun send_announcementAndMessageRefusedLate_showBothFailures() = runTest {
    val confirmation = CompletableDeferred<Unit>()
    chat.confirmation = confirmation
    val viewModel = managerViewModel()
    // The message first: nothing can be sent while an announcement is being sent (#823).
    viewModel.onDraftChange("On my way")
    viewModel.send()
    viewModel.announce("Gates open at 9:00")
    confirmation.completeExceptionally(ChatRepositoryException.Unavailable())

    // The manager was replaced while offline: both come back once online.
    chat.lateAnswer.completeExceptionally(ChatRepositoryException.NotAllowed())

    val state = viewModel.uiState.value
    assertEquals("On my way\nGates open at 9:00", state.draft)
    // The normal message is never sent as an announcement with it.
    assertFalse(state.asAnnouncement)
    assertTrue(state.announcementRefused)
    assertTrue(state.sendFailed)
  }

  @Test
  fun send_announcementRefusedToAReplacedManager_hidesTheOption() = runTest {
    val viewModel = managerViewModel()
    // Another manager takes the team over while the channel is open.
    teams.teams[0] = team(managerId = OTHER)
    chat.announcingChannels = emptySet()

    viewModel.announce("Gates open at 9:00")

    val state = viewModel.uiState.value
    assertEquals("Gates open at 9:00", state.draft)
    assertTrue(state.announcementRefused)
    assertFalse(state.canAnnounce)
    assertFalse(state.asAnnouncement)
  }

  @Test
  fun onDraftChange_clearsTheAnnouncementRefusal() = runTest {
    val viewModel = managerViewModel()
    chat.announcingChannels = emptySet()
    viewModel.announce("Gates open at 9:00")

    viewModel.onDraftChange("Gates open at 9:30")

    assertFalse(viewModel.uiState.value.announcementRefused)
  }

  @Test
  fun load_hidesTheMessagesOfThePeopleBlocked_announcementsIncluded() = runTest {
    blocks.add(ME, BlockedUser(OTHER, SENT_AT))
    receive("1", OTHER, "Hello")
    receive("2", ME, "Hi")
    receive("3", NAMELESS, "Hey")
    receive("4", OTHER, "Gates open at 9:00", announcement = true)

    val state = viewModel().uiState.value

    assertEquals(listOf("Hi", "Hey"), state.messages.map { it.text })
  }

  @Test
  fun load_whenThePeopleBlockedCannotBeRead_stillShowsTheMessages() = runTest {
    blocks.failure = BlockRepositoryException.Unavailable()
    receive("1", OTHER, "Hello")

    val state = viewModel().uiState.value

    assertNull(state.error)
    assertEquals(listOf("Hello"), state.messages.map { it.text })
  }

  @Test
  fun load_whenThePeopleBlockedFailLater_keepsHidingThem() = runTest {
    blocks.add(ME, BlockedUser(OTHER, SENT_AT))
    val viewModel = viewModel()

    blocks.failure = BlockRepositoryException.Unknown()
    receive("1", OTHER, "Hello")
    receive("2", NAMELESS, "Hey")

    assertEquals(listOf("Hey"), viewModel.uiState.value.messages.map { it.text })
  }

  @Test
  fun block_afterThePeopleBlockedFailed_stillHidesThenShowsTheSender() = runTest {
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()
    blocks.failure = BlockRepositoryException.Unknown()
    // The list of the people blocked no longer follows them; the backend works again.
    blocks.failure = null

    viewModel.blockSenderOf("1")
    val hidden = viewModel.uiState.value.messages
    viewModel.unblock(OTHER)

    assertEquals(emptyList<ChatMessageItem>(), hidden)
    assertEquals(listOf("Hello"), viewModel.uiState.value.messages.map { it.text })
  }

  @Test
  fun openActions_onSomeoneElsesMessage_opensItsActions() = runTest {
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()

    viewModel.openActions("1")

    val action = viewModel.uiState.value.action
    assertTrue(action is MessageAction.Menu)
    assertEquals("Hello", action?.message?.text)
  }

  @Test
  fun openActions_onTheUsersOwnMessage_opensNothing() = runTest {
    receive("1", ME, "Hi")
    val viewModel = viewModel()

    viewModel.openActions("1")

    assertNull(viewModel.uiState.value.action)
  }

  @Test
  fun openActions_onARemovedMessage_opensNothing() = runTest {
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()
    chat.remove(CHANNEL, "1")

    viewModel.openActions("1")

    assertNull(viewModel.uiState.value.action)
  }

  @Test
  fun remove_whileItsReportIsOpen_closesItAndSendsNothing() = runTest {
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()
    viewModel.openActions("1")
    viewModel.askToReport()
    viewModel.onReportReasonChange(ReportReason.SPAM)

    chat.remove(CHANNEL, "1")
    viewModel.sendReport()

    assertNull(viewModel.uiState.value.action)
    assertNull(viewModel.uiState.value.notice)
    assertTrue(reports.openReports(EVENT).first().isEmpty())
  }

  @Test
  fun dismissAction_closesTheActions() = runTest {
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()
    viewModel.openActions("1")
    viewModel.askToBlock()

    viewModel.dismissAction()

    assertNull(viewModel.uiState.value.action)
    assertTrue(blocks.blocked(ME).first().isEmpty())
  }

  @Test
  fun block_hidesTheSendersMessagesAndTellsTheUser() = runTest {
    receive("1", OTHER, "Hello")
    receive("2", NAMELESS, "Hey")
    receive("3", OTHER, "Anyone at gate B?")
    val viewModel = viewModel()

    viewModel.blockSenderOf("1")

    val state = viewModel.uiState.value
    assertEquals(listOf("Hey"), state.messages.map { it.text })
    assertNull(state.action)
    assertEquals(ChatNotice.Blocked(OTHER, "Alice"), state.notice)
    assertEquals(listOf(OTHER), blocks.blocked(ME).first().map { it.userId })
  }

  @Test
  fun block_whenItFails_keepsTheConfirmationWithTheError() = runTest {
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()
    blocks.failure = BlockRepositoryException.Unknown()

    viewModel.blockSenderOf("1")

    val state = viewModel.uiState.value
    val action = state.action
    assertTrue(action is MessageAction.ConfirmBlock && action.failed)
    assertEquals(listOf("Hello"), state.messages.map { it.text })
    assertNull(state.notice)
  }

  @Test
  fun unblock_showsTheirMessagesAgain() = runTest {
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()
    viewModel.blockSenderOf("1")

    viewModel.unblock(OTHER)

    assertEquals(listOf("Hello"), viewModel.uiState.value.messages.map { it.text })
    assertTrue(blocks.blocked(ME).first().isEmpty())
  }

  @Test
  fun unblock_whenItFails_tellsTheUser() = runTest {
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()
    viewModel.blockSenderOf("1")
    blocks.failure = BlockRepositoryException.Unknown()

    viewModel.unblock(OTHER)

    assertEquals(ChatNotice.UnblockFailed("Alice"), viewModel.uiState.value.notice)
  }

  @Test
  fun actions_closeOnceTheirSenderIsBlockedElsewhere() = runTest {
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()
    viewModel.openActions("1")

    blocks.block(ME, OTHER)

    assertNull(viewModel.uiState.value.action)
  }

  @Test
  fun onNoticeShown_clearsOnlyTheNoticeShown() = runTest {
    receive("1", OTHER, "Hello")
    receive("2", NAMELESS, "Hey")
    val viewModel = viewModel()
    viewModel.blockSenderOf("1")
    val first = checkNotNull(viewModel.uiState.value.notice)
    viewModel.blockSenderOf("2")

    viewModel.onNoticeShown(first)
    assertEquals(ChatNotice.Blocked(NAMELESS, null), viewModel.uiState.value.notice)

    viewModel.onNoticeShown(checkNotNull(viewModel.uiState.value.notice))
    assertNull(viewModel.uiState.value.notice)
  }

  @Test
  fun sendReport_recordsTheMessageAsStored_andThanksTheUser() = runTest {
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()

    viewModel.writeReport("1", ReportReason.HARASSMENT, "  Rude to the volunteers  ")
    viewModel.sendReport()

    val report = reports.openReports(EVENT).first().single()
    assertEquals(ReportSubject.Message(CHANNEL, "1", OTHER, "Hello", SENT_AT), report.subject)
    assertEquals(ME, report.reporterId)
    assertEquals(ReportReason.HARASSMENT, report.reason)
    assertEquals("Rude to the volunteers", report.details)
    val state = viewModel.uiState.value
    assertNull(state.action)
    assertEquals(ChatNotice.ReportSent("1"), state.notice)
    // A report hides nothing: the organizer decides.
    assertEquals(listOf("Hello"), state.messages.map { it.text })
  }

  @Test
  fun sendReport_ofAnAnnouncementWithoutDetails_recordsItInItsChannel() = runTest {
    val general = ChatChannelId.General(EVENT)
    receive("1", OTHER, "Gates open at 9:00", announcement = true, channel = general)
    val viewModel = viewModel(general)

    viewModel.writeReport("1", ReportReason.SPAM, details = "   ")
    viewModel.sendReport()

    val report = reports.openReports(EVENT).first().single()
    assertEquals(general, (report.subject as ReportSubject.Message).channel)
    assertNull(report.details)
  }

  @Test
  fun sendReport_withoutAReason_sendsNothing() = runTest {
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()

    viewModel.writeReport("1", reason = null, details = "Rude")
    viewModel.sendReport()

    assertFalse(viewModel.report.canSend)
    assertTrue(reports.openReports(EVENT).first().isEmpty())
  }

  @Test
  fun sendReport_withDetailsTooLong_sendsNothing_untilTheyFit() = runTest {
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()
    val longest = "a".repeat(ReportRules.MAX_DETAILS_LENGTH)

    viewModel.writeReport("1", ReportReason.OTHER, longest + "a")
    viewModel.sendReport()

    assertFalse(viewModel.report.canSend)
    assertTrue(reports.openReports(EVENT).first().isEmpty())

    // Spaces around them are trimmed, so the longest details fit with them.
    viewModel.onReportDetailsChange(" $longest ")
    viewModel.sendReport()

    assertEquals(longest, reports.openReports(EVENT).first().single().details)
  }

  @Test
  fun sendReport_whenItFails_keepsTheDialogWithTheError_untilTheReportChanges() = runTest {
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()
    reports.failure = ReportRepositoryException.Unknown()

    viewModel.writeReport("1", ReportReason.SPAM, "Ads")
    viewModel.sendReport()

    assertEquals(
        MessageAction.Report(viewModel.report.message, ReportReason.SPAM, "Ads", failed = true),
        viewModel.uiState.value.action,
    )
    assertNull(viewModel.uiState.value.notice)

    viewModel.onReportReasonChange(ReportReason.OTHER)

    assertFalse(viewModel.report.failed)
  }

  @Test
  fun readUpTo_isTheMarkerReadBeforeTheChannelIsMarkedRead() = runTest {
    readMarkers.markRead(ME, CHANNEL, EARLIER)
    readMarkers.readGate = CompletableDeferred()
    // The user's own, so nothing is unread and the chat opens at the bottom.
    receive("1", ME, "Hello")

    val viewModel = viewModel()

    // The messages are shown, but nothing is marked until the marker is read.
    assertEquals(listOf("Hello"), viewModel.uiState.value.messages.map { it.text })
    assertEquals(EARLIER, storedMarker())

    readMarkers.readGate?.complete(Unit)

    assertEquals(EARLIER, viewModel.uiState.value.readUpTo)
    assertEquals(SENT_AT, storedMarker())
  }

  @Test
  fun readUpTo_staysTheSame_afterANewMessage() = runTest {
    readMarkers.markRead(ME, CHANNEL, EARLIER)
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()

    receive("2", OTHER, "Anyone at gate B?", sentAt = LATER)
    viewModel.onBottomVisibleChange(true)

    assertEquals(EARLIER, viewModel.uiState.value.readUpTo)
    assertEquals(LATER, storedMarker())
  }

  @Test
  fun markRead_whenTheChatOpensOnTheDivider_waitsForTheBottomToBeVisible() = runTest {
    readMarkers.markRead(ME, CHANNEL, EARLIER)
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()

    assertEquals(1, viewModel.uiState.value.unreadOnOpen)
    assertEquals(EARLIER, storedMarker())

    viewModel.onBottomVisibleChange(false)

    assertEquals(EARLIER, storedMarker())

    viewModel.onBottomVisibleChange(true)

    assertEquals(SENT_AT, storedMarker())
  }

  @Test
  fun markRead_withTheBottomSaidVisibleBeforeTheDivider_waitsForTheListToSayItAgain() = runTest {
    readMarkers.markRead(ME, CHANNEL, EARLIER)
    readMarkers.readGate = CompletableDeferred()
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()

    // Said at the bottom, before the marker shows that the list moves up to the divider.
    viewModel.onBottomVisibleChange(true)
    readMarkers.readGate?.complete(Unit)

    assertEquals(1, viewModel.uiState.value.unreadOnOpen)
    assertEquals(EARLIER, storedMarker())

    viewModel.onBottomVisibleChange(true)

    assertEquals(SENT_AT, storedMarker())
  }

  @Test
  fun readUpTo_withAChannelNeverRead_isNull() = runTest {
    receive("1", OTHER, "Hello")

    val viewModel = viewModel()

    assertNull(viewModel.uiState.value.readUpTo)
    assertEquals(SENT_AT, storedMarker())
  }

  @Test
  fun readUpTo_whenTheMarkerCannotBeRead_isNullWithNoError() = runTest {
    readMarkers.markRead(ME, CHANNEL, EARLIER)
    readMarkers.readFails = true
    receive("1", OTHER, "Hello")

    val viewModel = viewModel()

    assertNull(viewModel.uiState.value.readUpTo)
    assertNull(viewModel.uiState.value.error)
    assertEquals(listOf("Hello"), viewModel.uiState.value.messages.map { it.text })
  }

  @Test
  fun unreadOnOpen_countsTheMessagesFromOthersAfterTheMarker() = runTest {
    readMarkers.markRead(ME, CHANNEL, EARLIER)
    receive("1", OTHER, "Read already", sentAt = EARLIER.minusSeconds(60))
    receive("2", OTHER, "Hello")
    receive("3", ME, "Hi")
    receive("4", NAMELESS, "Anyone at gate B?", sentAt = SENT_AT.plusSeconds(30))

    val viewModel = viewModel()

    assertEquals(2, viewModel.uiState.value.unreadOnOpen)
  }

  @Test
  fun unreadOnOpen_withAMessageSentBeforeOpeningListedLate_countsIt() = runTest {
    readMarkers.markRead(ME, CHANNEL, EARLIER)
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()

    // As the server lists it after the phone's cache.
    receive("2", NAMELESS, "Anyone at gate B?", sentAt = SENT_AT.plusSeconds(30))

    assertEquals(2, viewModel.uiState.value.unreadOnOpen)
  }

  @Test
  fun unreadOnOpen_withTheMarkerReadAfterTheMessages_isCountedThen() = runTest {
    readMarkers.markRead(ME, CHANNEL, EARLIER)
    readMarkers.readGate = CompletableDeferred()
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()

    assertEquals(0, viewModel.uiState.value.unreadOnOpen)

    readMarkers.readGate?.complete(Unit)

    assertEquals(1, viewModel.uiState.value.unreadOnOpen)
  }

  @Test
  fun unreadOnOpen_staysTheSame_afterANewMessage() = runTest {
    readMarkers.markRead(ME, CHANNEL, EARLIER)
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()

    receive("2", OTHER, "Anyone at gate B?", sentAt = LATER)

    assertEquals(1, viewModel.uiState.value.unreadOnOpen)
  }

  @Test
  fun unreadOnOpen_leavesOutTheMessagesOfPeopleBlocked() = runTest {
    readMarkers.markRead(ME, CHANNEL, EARLIER)
    blocks.block(ME, NAMELESS)
    receive("1", OTHER, "Hello")
    receive("2", NAMELESS, "Spam")

    val viewModel = viewModel()

    assertEquals(1, viewModel.uiState.value.unreadOnOpen)
  }

  @Test
  fun unreadOnOpen_withAChannelNeverRead_isZero() = runTest {
    receive("1", OTHER, "Hello")

    val viewModel = viewModel()

    assertEquals(0, viewModel.uiState.value.unreadOnOpen)
  }

  @Test
  fun unreadOnOpen_afterARetry_leavesOutTheMessagesSentSinceOpening() = runTest {
    readMarkers.markRead(ME, CHANNEL, EARLIER)
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()
    receive("2", OTHER, "Anyone at gate B?", sentAt = LATER)

    viewModel.load()

    assertEquals(1, viewModel.uiState.value.unreadOnOpen)
  }

  @Test
  fun newMessage_whileTheBottomIsHidden_isMarkedReadOnceItIsVisibleAgain() = runTest {
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()

    viewModel.onBottomVisibleChange(false)
    receive("2", OTHER, "Anyone at gate B?", sentAt = LATER)

    assertEquals(SENT_AT, storedMarker())

    viewModel.onBottomVisibleChange(true)

    assertEquals(LATER, storedMarker())
  }

  @Test
  fun newMessage_whileTheChatIsNotShown_isMarkedReadOnceItIsShownAgain() = runTest {
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()

    viewModel.onShownChange(false)
    receive("2", OTHER, "Gate B moved", sentAt = LATER)

    assertEquals(SENT_AT, storedMarker())

    viewModel.onShownChange(true)

    assertEquals(LATER, storedMarker())
  }

  @Test
  fun emptyChannel_marksNothing() = runTest {
    viewModel()

    assertNull(storedMarker())
  }

  @Test
  fun pendingMessage_isNeverUsedAsTheMarker() = runTest {
    chat.confirmation = CompletableDeferred()
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()

    viewModel.onDraftChange("On my way")
    viewModel.send()

    assertTrue(viewModel.uiState.value.messages.last().isPending)
    assertEquals(SENT_AT, storedMarker())

    chat.confirmPending()

    // The fake's clock dates the message a minute after the first one.
    assertEquals(SENT_AT.plusSeconds(60), storedMarker())
  }

  @Test
  fun close_whileTheChannelIsMarkedRead_writesNothing() = runTest {
    readMarkers.markGate = CompletableDeferred()
    receive("1", OTHER, "Hello")
    val store = ViewModelStore()
    ViewModelProvider(store, viewModelFactory { initializer { viewModel() } })[
        ChatViewModel::class.java]

    store.clear()
    readMarkers.markGate?.complete(Unit)

    assertNull(storedMarker())
  }

  @Test
  fun markRead_whenItFails_showsNoError_andTheNextCallMovesTheMarker() = runTest {
    readMarkers.markFails = true
    receive("1", OTHER, "Hello")
    val viewModel = viewModel()

    assertNull(viewModel.uiState.value.error)
    assertEquals(listOf("Hello"), viewModel.uiState.value.messages.map { it.text })
    assertNull(storedMarker())

    readMarkers.markFails = false
    viewModel.onBottomVisibleChange(true)

    assertEquals(SENT_AT, storedMarker())
  }

  private fun team(managerId: String?) =
      Team(
          id = TEAM,
          eventId = EVENT,
          name = "Gate B",
          description = "",
          icon = "",
          managerId = managerId,
          createdAt = SENT_AT,
      )

  private fun user(uid: String, name: String) =
      User(uid = uid, displayName = name, email = "$uid@example.com", createdAt = SENT_AT)

  /** Counts the profile reads, and holds each one until [release] completes, when set. */
  private class CountingUserRepository(private val users: FakeUserRepository) :
      UserRepository by users {
    var reads = 0
    var release: CompletableDeferred<Unit>? = null

    override suspend fun getPublicProfile(uid: String): PublicProfile? {
      reads++
      release?.await()
      return users.getPublicProfile(uid)
    }
  }

  /**
   * A [ReadMarkerRepository] whose reads or writes fail while [readFails] or [markFails] is set,
   * and whose reads and writes wait for [readGate] and [markGate] to complete, when set, like a
   * slow phone.
   */
  private class FailingReadMarkerRepository(private val markers: FakeReadMarkerRepository) :
      ReadMarkerRepository {
    var readFails = false
    var markFails = false
    var readGate: CompletableDeferred<Unit>? = null
    var markGate: CompletableDeferred<Unit>? = null

    override fun lastRead(userId: String, channel: ChatChannelId): Flow<Instant?> = flow {
      readGate?.await()
      if (readFails) throw IOException("Unreadable")
      emitAll(markers.lastRead(userId, channel))
    }

    override suspend fun markRead(userId: String, channel: ChatChannelId, upTo: Instant) {
      markGate?.await()
      if (markFails) throw IOException("Not written")
      markers.markRead(userId, channel, upTo)
    }

    override suspend fun forget(userId: String) = markers.forget(userId)
  }

  private companion object {
    const val EVENT = "event-1"
    const val TEAM = "team-1"
    const val ME = "me"
    const val OTHER = "alice"
    const val NAMELESS = "nameless"
    val CHANNEL = ChatChannelId.Team(EVENT, TEAM)
    val SENT_AT: Instant = Instant.parse("2027-06-20T09:30:00Z")
    val EARLIER: Instant = SENT_AT.minusSeconds(3600)
    val LATER: Instant = SENT_AT.plusSeconds(300)

    /** When the channels are opened: between [SENT_AT] and [LATER]. */
    val OPENED_AT: Instant = SENT_AT.plusSeconds(60)
  }
}
