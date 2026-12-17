// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Codex (GPT-6) <codex@openai.com>
package com.swent.shifter.ui.chat

import com.swent.shifter.model.block.BlockRepositoryException
import com.swent.shifter.model.block.BlockedUser
import com.swent.shifter.model.block.FakeBlockRepository
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.chat.ChatMessage
import com.swent.shifter.model.chat.ChatRepository
import com.swent.shifter.model.chat.ChatRepositoryException
import com.swent.shifter.model.chat.FakeChatRepository
import com.swent.shifter.model.chat.FakeReadMarkerRepository
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.PublicProfile
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.UserRepositoryException
import com.swent.shifter.utils.MainDispatcherRule
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChatChannelsViewModelTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  private val teams =
      FakeTeamRepository(
          listOf(
              team("bar", "Bar", memberIds = listOf(ME)),
              team("kitchen", "kitchen", managerId = ME),
              team("security", "Security", memberIds = listOf(OTHER)),
              team("elsewhere", "Elsewhere", eventId = "other-event", memberIds = listOf(ME)),
          )
      )

  private val chat = FakeChatRepository(currentUserId = OTHER, clock = { Instant.EPOCH })
  private val users =
      FakeUserRepository(
          listOf(
              User(OTHER, "Sam", "sam@example.com"),
              User(ME, "Me", "me@example.com"),
          )
      )
  private val readMarkers = FakeReadMarkerRepository()
  private val blocks = FakeBlockRepository()

  /** Makes the messages of the Bar channel fail once [brokenBar] is set and one is emitted. */
  private val brokenBar = MutableStateFlow(false)
  private val heldBar = MutableStateFlow(false)

  private val chatWithBrokenBar =
      object : ChatRepository by chat {
        override fun messages(channel: ChatChannelId): Flow<List<ChatMessage>> =
            chat
                .messages(channel)
                .onStart { if (channel == BAR) heldBar.first { !it } }
                .onEach {
                  if (channel == BAR && brokenBar.value) throw ChatRepositoryException.NotAllowed()
                }
                .onStart {
                  listeners.merge(channel, 1, Int::plus)
                  subscriptions.merge(channel, 1, Int::plus)
                }
                .onCompletion { listeners.merge(channel, -1, Int::plus) }
      }

  /** How many times the messages of each channel are listened to now. */
  private val listeners = mutableMapOf<ChatChannelId, Int>()

  /** How many times each channel has started listening, including completed subscriptions. */
  private val subscriptions = mutableMapOf<ChatChannelId, Int>()

  /** When set, [slowTeams] answers only once it completes. */
  private var teamsHeld: CompletableDeferred<Unit>? = null
  private val slowTeams =
      object : TeamRepository by teams {
        override suspend fun getTeamsOfMember(eventId: String, userId: String): List<Team> {
          teamsHeld?.await()
          return teams.getTeamsOfMember(eventId, userId)
        }
      }

  private fun TestScope.viewModel(
      asOrganizer: Boolean = false,
      userId: String? = ME,
      teamsRead: TeamRepository = teams,
  ) = shown(unshownViewModel(asOrganizer, userId, teamsRead))

  private fun unshownViewModel(
      asOrganizer: Boolean = false,
      userId: String? = ME,
      teamsRead: TeamRepository = teams,
  ) =
      ChatChannelsViewModel(
          EVENT,
          asOrganizer,
          teamsRead,
          chatWithBrokenBar,
          users,
          readMarkers,
          blocks,
      ) {
        userId
      }

  private fun TestScope.shown(viewModel: ChatChannelsViewModel) = viewModel.also {
    startCollecting(it)
  }

  private fun TestScope.startCollecting(viewModel: ChatChannelsViewModel): Job =
      backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
        viewModel.uiState.collect {}
      }

  private fun barActivity(viewModel: ChatChannelsViewModel) =
      viewModel.uiState.value.channels.first { it.teamId == "bar" }.activity

  private fun say(channel: ChatChannelId, text: String, from: String = OTHER, at: Long = 10) {
    chat.add(channel, ChatMessage("$channel-$at-$text", from, text, Instant.ofEpochSecond(at)))
  }

  @Test
  fun load_asVolunteer_listsTheTeamsIBelongToOrManage() = runTest {
    val state = viewModel().uiState.value

    assertFalse(state.isLoading)
    assertNull(state.error)
    assertEquals(listOf("bar", "kitchen"), state.channels.map { it.teamId })
    assertEquals(ChatChannel("bar", "Bar", "truck"), state.channels.first())
  }

  @Test
  fun load_asMemberAndManagerOfATeam_listsItOnce() = runTest {
    val team = team("bar", "Bar", managerId = ME, memberIds = listOf(ME))
    val viewModel = viewModelOf(team)

    assertEquals(listOf("bar"), viewModel.uiState.value.channels.map { it.teamId })
  }

  @Test
  fun load_asOrganizer_listsEveryTeamOfTheEventByName() = runTest {
    val state = viewModel(asOrganizer = true).uiState.value

    assertTrue(state.asOrganizer)
    assertEquals(listOf("Bar", "kitchen", "Security"), state.channels.map { it.name })
    assertTrue(state.showsAdmin)
  }

  @Test
  fun load_withoutTeam_listsNoChannel() = runTest {
    val state = viewModel(userId = "newcomer").uiState.value

    assertFalse(state.isLoading)
    assertNull(state.error)
    assertTrue(state.channels.isEmpty())
  }

  @Test
  fun load_asOrganizerWithoutUserId_listsEveryTeamOfTheEvent() = runTest {
    val state = viewModel(asOrganizer = true, userId = null).uiState.value

    assertNull(state.error)
    assertEquals(listOf("Bar", "kitchen", "Security"), state.channels.map { it.name })
  }

  @Test
  fun load_asVolunteerWithoutUserId_showsTheUnexpectedError() = runTest {
    val state = viewModel(userId = null).uiState.value

    assertFalse(state.isLoading)
    assertEquals(ChatError.UNEXPECTED, state.error)
    assertTrue(state.channels.isEmpty())
  }

  @Test
  fun load_asManager_showsTheAdminChannel() = runTest {
    assertTrue(viewModel().uiState.value.showsAdmin)
  }

  @Test
  fun load_asMemberManagingNoTeam_hidesTheAdminChannel() = runTest {
    val state = viewModel(userId = OTHER).uiState.value

    // Their only team channel is listed, not opened: the list always shows the general channel.
    assertEquals(listOf("security"), state.channels.map { it.teamId })
    assertFalse(state.showsAdmin)
  }

  @Test
  fun load_asManagerOfAnotherEventOnly_hidesTheAdminChannel() = runTest {
    val team = team("bar", "Bar", eventId = "other-event", managerId = ME)
    val viewModel = viewModelOf(team)

    assertFalse(viewModel.uiState.value.showsAdmin)
  }

  @Test
  fun load_asOrganizerOfAnEventWithoutTeam_showsTheAdminChannel() = runTest {
    val viewModel =
        shown(
            ChatChannelsViewModel(
                EVENT,
                true,
                FakeTeamRepository(emptyList()),
                chat,
                users,
                readMarkers,
                blocks,
            ) {
              ME
            }
        )

    assertTrue(viewModel.uiState.value.channels.isEmpty())
    assertTrue(viewModel.uiState.value.showsAdmin)
  }

  @Test
  fun load_offline_showsTheOfflineError() = runTest {
    teams.failure = TeamRepositoryException.Unavailable()

    val state = viewModel().uiState.value

    assertFalse(state.isLoading)
    assertEquals(ChatError.OFFLINE, state.error)
  }

  @Test
  fun load_withAnotherFailure_showsTheUnexpectedError() = runTest {
    teams.failure = TeamRepositoryException.Unknown()

    assertEquals(ChatError.UNEXPECTED, viewModel().uiState.value.error)
  }

  @Test
  fun load_afterAnError_listsTheChannels() = runTest {
    teams.failure = TeamRepositoryException.Unavailable()
    val viewModel = viewModel()
    teams.failure = null

    viewModel.load()

    assertNull(viewModel.uiState.value.error)
    assertEquals(2, viewModel.uiState.value.channels.size)
  }

  @Test
  fun load_afterAnError_showsItsProgressInPlaceOfTheError() = runTest {
    say(GENERAL, "Welcome", at = 1)
    teams.failure = TeamRepositoryException.Unavailable()
    val viewModel = viewModel(teamsRead = slowTeams)
    teams.failure = null
    teamsHeld = CompletableDeferred()

    viewModel.load()

    val state = viewModel.uiState.value
    assertTrue(state.isLoading)
    assertNull(state.error)
    assertEquals("Welcome", state.general.lastMessage)
  }

  @Test
  fun load_failingAfterASuccess_keepsTheChannels() = runTest {
    say(BAR, "Bring the cooler", at = 1)
    val viewModel = viewModel()
    val before = viewModel.uiState.value
    teams.failure = TeamRepositoryException.Unavailable()

    viewModel.load()

    assertEquals(listOf("bar", "kitchen"), before.channels.map { it.teamId })
    assertEquals(before, viewModel.uiState.value)
  }

  @Test
  fun load_again_keepsTheListUntilTheNewOneIsRead() = runTest {
    say(BAR, "Bring the cooler", at = 1)
    val viewModel = viewModel(teamsRead = slowTeams)
    val before = viewModel.uiState.value
    teams.addMember(EVENT, "security", ME)
    teamsHeld = CompletableDeferred()

    viewModel.load()

    assertEquals(before, viewModel.uiState.value)

    teamsHeld?.complete(Unit)

    val after = viewModel.uiState.value
    assertEquals(listOf("bar", "kitchen", "security"), after.channels.map { it.teamId })
    assertEquals(before.channels, after.channels.take(2))
  }

  @Test
  fun load_afterTheManagerWasReplaced_takesTheAdminChannelAndItsActivityOut() = runTest {
    say(ADMIN, "Budget is set", at = 1)
    val viewModel = viewModel()
    assertEquals("Budget is set", viewModel.uiState.value.admin.lastMessage)

    teams.setManager(EVENT, "kitchen", OTHER)
    viewModel.load()
    say(ADMIN, "Two more at the bar", at = 2)

    assertFalse(viewModel.uiState.value.showsAdmin)
    assertEquals(ChannelActivity(), viewModel.uiState.value.admin)
    assertEquals(0, listeners.getValue(ADMIN))
  }

  @Test
  fun load_again_listensToEachChannelShownOnce() = runTest {
    val viewModel = viewModel()
    val initialSubscriptions = subscriptions.toMap()
    teams.teams.removeAll { it.id == "bar" }

    viewModel.load()

    assertEquals(
        mapOf(GENERAL to 1, ADMIN to 1, KITCHEN to 1),
        listeners.filterValues { it > 0 },
    )
    assertEquals(initialSubscriptions, subscriptions)
  }

  private fun TestScope.viewModelOf(team: Team) =
      shown(
          ChatChannelsViewModel(
              EVENT,
              false,
              FakeTeamRepository(listOf(team)),
              chat,
              users,
              readMarkers,
              blocks,
          ) {
            ME
          }
      )

  @Test
  fun activity_ofEachChannel_carriesItsLastMessageAndUnreadCount() = runTest {
    say(GENERAL, "Welcome", at = 1)
    say(GENERAL, "Doors open", at = 2)
    say(ADMIN, "Budget is set", at = 3)
    say(BAR, "Bring the cooler", at = 4)
    say(BAR, "Thanks", from = ME, at = 5)

    val state = viewModel().uiState.value

    assertEquals(
        ChannelActivity("Doors open", "Sam", Instant.ofEpochSecond(2), unread = 2),
        state.general,
    )
    assertEquals(
        ChannelActivity("Budget is set", "Sam", Instant.ofEpochSecond(3), unread = 1),
        state.admin,
    )
    // The last message of the channel is the user's own: it shows, but only the other one counts.
    assertEquals(
        ChannelActivity("Thanks", "Me", Instant.ofEpochSecond(5), unread = 1),
        state.channels.first { it.teamId == "bar" }.activity,
    )
    assertEquals(ChannelActivity(), state.channels.first { it.teamId == "kitchen" }.activity)
  }

  @Test
  fun activity_ofTheGeneralChannel_doesNotWaitForTheTeams() = runTest {
    say(GENERAL, "Welcome", at = 1)
    teamsHeld = CompletableDeferred()

    val state = viewModel(teamsRead = slowTeams).uiState.value

    assertTrue(state.isLoading)
    assertEquals("Welcome", state.general.lastMessage)
  }

  @Test
  fun activity_ofTheGeneralChannel_staysLiveWhenTheTeamsCannotBeRead() = runTest {
    teams.failure = TeamRepositoryException.Unavailable()
    val viewModel = viewModel()

    say(GENERAL, "Welcome", at = 1)

    assertEquals(ChatError.OFFLINE, viewModel.uiState.value.error)
    assertEquals("Welcome", viewModel.uiState.value.general.lastMessage)
  }

  @Test
  fun activity_withoutMessage_isEmpty() = runTest {
    assertEquals(ChannelActivity(), viewModel().uiState.value.general)
  }

  @Test
  fun activity_whenAMessageIsSent_updatesTheChannel() = runTest {
    val viewModel = viewModel()

    chat.send(BAR, "Hello team")

    val activity = viewModel.uiState.value.channels.first { it.teamId == "bar" }.activity
    assertEquals("Hello team", activity.lastMessage)
    assertEquals("Sam", activity.lastSender)
    assertEquals(1, activity.unread)
    assertEquals(ChannelActivity(), viewModel.uiState.value.general)
  }

  @Test
  fun activity_onceTheChannelIsRead_goesBackToZero() = runTest {
    say(BAR, "One", at = 1)
    say(BAR, "Two", at = 2)
    val viewModel = viewModel()
    assertEquals(2, viewModel.uiState.value.channels.first { it.teamId == "bar" }.activity.unread)

    readMarkers.markRead(ME, BAR, Instant.ofEpochSecond(2))

    val activity = viewModel.uiState.value.channels.first { it.teamId == "bar" }.activity
    assertEquals(0, activity.unread)
    assertEquals("Two", activity.lastMessage)
  }

  @Test
  fun activity_ofARemovedLastMessage_isMarkedRemovedAndNotCounted() = runTest {
    say(GENERAL, "Oops", at = 1)
    say(GENERAL, "Secret", at = 2)
    chat.remove(GENERAL, "$GENERAL-2-Secret")

    val general = viewModel().uiState.value.general

    assertEquals(ChannelActivity("", "Sam", Instant.ofEpochSecond(2), 1, removed = true), general)
  }

  @Test
  fun activity_ofAFailingChannel_isEmptyAndTheOthersStay() = runTest {
    say(GENERAL, "Welcome", at = 1)
    say(BAR, "Bring the cooler", at = 2)
    val viewModel = viewModel()
    assertEquals(1, viewModel.uiState.value.channels.first { it.teamId == "bar" }.activity.unread)

    brokenBar.value = true
    say(BAR, "Another", at = 3)

    val state = viewModel.uiState.value
    // The count already loaded goes with the preview, since the row shows no count without one.
    assertEquals(ChannelActivity(), state.channels.first { it.teamId == "bar" }.activity)
    assertEquals(ChannelActivity("Welcome", "Sam", Instant.ofEpochSecond(1), 1), state.general)
    assertNull(state.error)
    assertEquals(2, state.channels.size)
    // runTest runs the pending tasks once the test ends: a channel still failing would be tried
    // again every few seconds of virtual time, without end.
    brokenBar.value = false
  }

  @Test
  fun activity_whenTheSenderNameCannotBeRead_showsTheMessageWithoutIt() = runTest {
    say(GENERAL, "Welcome", at = 1)
    users.failure = UserRepositoryException.Unavailable()

    val general = viewModel().uiState.value.general

    assertEquals("Welcome", general.lastMessage)
    assertNull(general.lastSender)
    assertEquals(1, general.unread)
  }

  @Test
  fun activity_asOrganizerWithoutUserId_isNotLoaded() = runTest {
    say(GENERAL, "Welcome", at = 1)

    val state = viewModel(asOrganizer = true, userId = null).uiState.value

    assertEquals(ChannelActivity(), state.general)
    assertTrue(state.channels.all { it.activity == ChannelActivity() })
  }

  @Test
  fun activity_forAVolunteer_leavesTheAdminChannelEmpty() = runTest {
    say(ADMIN, "Budget is set", at = 1)

    assertEquals(ChannelActivity(), viewModel(userId = OTHER).uiState.value.admin)
  }

  @Test
  fun activity_whenTheLastMessageIsFromABlockedSender_showsTheOneBefore() = runTest {
    blocks.add(ME, BlockedUser(TROLL, Instant.EPOCH))
    say(BAR, "Bring the cooler", at = 1)
    say(BAR, "Spam", from = TROLL, at = 2)

    val activity = barActivity(viewModel())

    assertEquals(ChannelActivity("Bring the cooler", "Sam", Instant.ofEpochSecond(1), 1), activity)
  }

  @Test
  fun activity_whenTheSenderIsBlocked_dropsTheirMessages() = runTest {
    say(BAR, "Bring the cooler", at = 1)
    say(BAR, "Spam", from = TROLL, at = 2)
    val viewModel = viewModel()
    assertEquals("Spam", barActivity(viewModel).lastMessage)

    blocks.block(ME, TROLL)

    assertEquals(
        ChannelActivity("Bring the cooler", "Sam", Instant.ofEpochSecond(1), 1),
        barActivity(viewModel),
    )
  }

  @Test
  fun activity_whenTheBlocksCannotBeRead_keepsTheLastOnesKnown() = runTest {
    blocks.add(ME, BlockedUser(TROLL, Instant.EPOCH))
    say(BAR, "Bring the cooler", at = 1)
    val viewModel = viewModel()

    blocks.failure = BlockRepositoryException.Unavailable()
    say(BAR, "Spam", from = TROLL, at = 2)

    assertEquals(
        ChannelActivity("Bring the cooler", "Sam", Instant.ofEpochSecond(1), 1),
        barActivity(viewModel),
    )
  }

  @Test
  fun activity_ofAChannelThatFailsOnce_comesBackWithTheNextMessage() = runTest {
    say(BAR, "Bring the cooler", at = 1)
    val viewModel = viewModel()
    brokenBar.value = true
    say(BAR, "Another", at = 2)
    assertEquals(ChannelActivity(), barActivity(viewModel))

    brokenBar.value = false
    advanceUntilIdle()
    say(BAR, "Back", at = 3)

    assertEquals(
        ChannelActivity("Back", "Sam", Instant.ofEpochSecond(3), 3),
        barActivity(viewModel),
    )
  }

  @Test
  fun activity_readsOnlyTheNameOfTheSenderShown() = runTest {
    val asked = mutableListOf<String>()
    val countingUsers =
        object : UserRepository by users {
          override suspend fun getPublicProfile(uid: String): PublicProfile? {
            asked += uid
            return users.getPublicProfile(uid)
          }
        }
    blocks.add(ME, BlockedUser(TROLL, Instant.EPOCH))
    say(GENERAL, "Hello", from = ME, at = 1)
    say(GENERAL, "Welcome", at = 2)
    say(GENERAL, "Spam", from = TROLL, at = 3)

    val viewModel =
        shown(
            ChatChannelsViewModel(EVENT, false, teams, chat, countingUsers, readMarkers, blocks) {
              ME
            }
        )

    assertEquals("Sam", viewModel.uiState.value.general.lastSender)
    assertEquals(listOf(OTHER), asked)
  }

  @Test
  fun activity_whenTheSenderNameFailed_readsItAgainWithTheNextMessage() = runTest {
    users.failure = UserRepositoryException.Unavailable()
    say(GENERAL, "Welcome", at = 1)
    val viewModel = viewModel()
    assertNull(viewModel.uiState.value.general.lastSender)

    users.failure = null
    say(GENERAL, "Doors open", at = 2)

    assertEquals("Sam", viewModel.uiState.value.general.lastSender)
  }

  @Test
  fun activity_whileTheSenderNameIsRead_showsTheMessageThenTheName() = runTest {
    val profileRead = CompletableDeferred<Unit>()
    val slowUsers =
        object : UserRepository by users {
          override suspend fun getPublicProfile(uid: String): PublicProfile? {
            profileRead.await()
            return users.getPublicProfile(uid)
          }
        }
    say(GENERAL, "Welcome", at = 1)
    val viewModel =
        shown(
            ChatChannelsViewModel(EVENT, false, teams, chat, slowUsers, readMarkers, blocks) { ME }
        )
    assertEquals(
        ChannelActivity("Welcome", null, Instant.ofEpochSecond(1), 1),
        viewModel.uiState.value.general,
    )

    profileRead.complete(Unit)

    assertEquals("Sam", viewModel.uiState.value.general.lastSender)
  }

  @Test
  fun load_again_keepsTheActivityLive() = runTest {
    val viewModel = viewModel()
    viewModel.load()

    chat.send(BAR, "Hello")

    assertEquals(
        "Hello",
        viewModel.uiState.value.channels.first { it.teamId == "bar" }.activity.lastMessage,
    )
  }

  @Test
  fun uiState_withoutCollector_listensToNoChannel() = runTest {
    val viewModel = unshownViewModel()
    assertEquals(0, listeners.values.sum())

    val collecting = startCollecting(viewModel)
    // The general, admin, Bar and kitchen channels.
    assertEquals(4, listeners.values.sum())

    collecting.cancel()
    advanceTimeBy(STOP_DELAY - 1)
    // Still listened to, so a rotation does not listen to every channel again.
    assertEquals(4, listeners.values.sum())
    advanceTimeBy(2)
    assertEquals(0, listeners.values.sum())
  }

  @Test
  fun uiState_collectedAgain_showsAndUpdatesTheActivity() = runTest {
    say(BAR, "Bring the cooler", at = 1)
    val viewModel = unshownViewModel()
    startCollecting(viewModel).cancel()
    advanceTimeBy(STOP_DELAY + 1)
    say(BAR, "While away", at = 2)

    startCollecting(viewModel)

    assertEquals(4, listeners.values.sum())
    assertEquals(
        ChannelActivity("While away", "Sam", Instant.ofEpochSecond(2), 2),
        barActivity(viewModel),
    )
    say(BAR, "Back", at = 3)
    assertEquals(
        ChannelActivity("Back", "Sam", Instant.ofEpochSecond(3), 3),
        barActivity(viewModel),
    )
  }

  @Test
  fun uiState_collectedAgain_keepsTheLastActivityUntilTheMessagesAnswer() = runTest {
    say(BAR, "Bring the cooler", at = 1)
    val viewModel = unshownViewModel()
    startCollecting(viewModel).cancel()
    advanceTimeBy(STOP_DELAY + 1)
    heldBar.value = true

    startCollecting(viewModel)

    val shown = ChannelActivity("Bring the cooler", "Sam", Instant.ofEpochSecond(1), 1)
    assertEquals(shown, barActivity(viewModel))
    say(BAR, "Back", at = 2)
    assertEquals(shown, barActivity(viewModel))
    heldBar.value = false
    assertEquals("Back", barActivity(viewModel).lastMessage)
  }

  private fun team(
      id: String,
      name: String,
      eventId: String = EVENT,
      managerId: String? = null,
      memberIds: List<String> = emptyList(),
  ) =
      Team(
          id = id,
          eventId = eventId,
          name = name,
          description = "",
          icon = "truck",
          managerId = managerId,
          memberIds = memberIds,
          createdAt = Instant.EPOCH,
      )

  private companion object {
    const val EVENT = "event-1"
    const val ME = "me"
    const val OTHER = "other"
    const val TROLL = "troll"
    val GENERAL = ChatChannelId.General(EVENT)
    val ADMIN = ChatChannelId.Admin(EVENT)
    val BAR = ChatChannelId.Team(EVENT, "bar")
    val KITCHEN = ChatChannelId.Team(EVENT, "kitchen")
    const val STOP_DELAY = 5_000L
  }
}
