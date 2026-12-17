// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.block.FakeBlockRepository
import com.swent.shifter.model.chat.ChannelKind
import com.swent.shifter.model.chat.FakeChatRepository
import com.swent.shifter.model.chat.FakeReadMarkerRepository
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatChannelsContentTest {

  @get:Rule val composeTestRule = createComposeRule()

  /** The channels opened, as their kind, team id (for a team's channel) and name. */
  private val opened = mutableListOf<Triple<ChannelKind, String?, String>>()
  private var retries = 0

  private val open: OpenChannel = { kind, teamId, name -> opened += Triple(kind, teamId, name) }

  private fun setContent(state: ChatChannelsUiState) {
    composeTestRule.setContent {
      ShifterTheme {
        ChatChannelsContent(
            state = state,
            onOpenChannel = open,
            onRetry = { retries++ },
            zone = ZoneOffset.UTC,
            today = TODAY,
        )
      }
    }
  }

  private fun tag(tag: String) = composeTestRule.onNodeWithTag(tag)

  /** A node inside a row, which the row merges into its own. */
  private fun inner(tag: String) = composeTestRule.onNodeWithTag(tag, useUnmergedTree = true)

  /** The list with the Bar channel only, whose last message has [activity]. */
  private fun setBar(activity: ChannelActivity) {
    setContent(
        ChatChannelsUiState(
            channels = listOf(ChatChannel("bar", "Bar", "wine", activity)),
            isLoading = false,
        )
    )
  }

  /** The label of the unread badge tagged [tag], which TalkBack skips. */
  private fun badge(tag: String) = inner(tag).onChild()

  /** Whether TalkBack reads a node's state as [state]. */
  private fun stateIs(state: String) =
      SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state)

  /** The test tags of the rows of the list, in their order. */
  private fun rows(): List<String?> =
      tag(ChatChannelsTestTags.LIST).fetchSemanticsNode().children.map {
        it.config.getOrNull(SemanticsProperties.TestTag)
      }

  @Test
  fun loading_showsTheSpinnerUnderTheTeams_andOpensTheGeneralChannel() {
    setContent(ChatChannelsUiState())

    tag(ChatChannelsTestTags.LOADING).assertIsDisplayed()
    tag(ChatChannelsTestTags.TEAMS_HEADER).assertIsDisplayed()
    tag(ChatChannelsTestTags.EMPTY).assertDoesNotExist()
    tag(ChatChannelsTestTags.ADMIN).assertDoesNotExist()

    tag(ChatChannelsTestTags.GENERAL).assertIsDisplayed().performClick()

    assertEquals(listOf(Triple(ChannelKind.GENERAL, null, "General")), opened)
  }

  @Test
  fun error_keepsTheGeneralChannelWithItsLastMessage() {
    setContent(
        ChatChannelsUiState(
            general = ChannelActivity("Doors open", "Sam", Instant.EPOCH),
            isLoading = false,
            error = ChatError.OFFLINE,
        )
    )

    tag(ChatChannelsTestTags.TEAMS_HEADER).assertIsDisplayed()
    tag(ChatChannelsTestTags.EMPTY).assertDoesNotExist()
    inner(ChatChannelsTestTags.preview(ChatChannelsTestTags.GENERAL))
        .assertTextEquals("Sam: Doors open")

    tag(ChatChannelsTestTags.GENERAL).performClick()

    assertEquals(listOf(Triple(ChannelKind.GENERAL, null, "General")), opened)
  }

  @Test
  fun channel_click_opensIt() {
    setContent(ChatChannelsUiState(channels = CHANNELS, isLoading = false))

    composeTestRule.onNodeWithText("Bar").assertIsDisplayed()
    tag(ChatChannelsTestTags.channel("kitchen")).assertIsDisplayed().performClick()

    assertEquals(listOf(Triple(ChannelKind.TEAM, "kitchen", "Kitchen")), opened)
  }

  @Test
  fun list_asVolunteer_groupsTheEventChannelsAboveTheirTeam() {
    setContent(ChatChannelsUiState(channels = CHANNELS.take(1), isLoading = false))

    composeTestRule.onNodeWithText("Chat").assertIsDisplayed()
    composeTestRule.onNodeWithText("Event").assertIsDisplayed()
    composeTestRule.onNodeWithText("Your team").assertIsDisplayed()
    assertEquals(
        listOf(
            ChatChannelsTestTags.TITLE,
            ChatChannelsTestTags.EVENT_HEADER,
            ChatChannelsTestTags.GENERAL,
            ChatChannelsTestTags.TEAMS_HEADER,
            ChatChannelsTestTags.channel("bar"),
        ),
        rows(),
    )

    tag(ChatChannelsTestTags.GENERAL).assertIsDisplayed().performClick()

    assertEquals(listOf(Triple(ChannelKind.GENERAL, null, "General")), opened)
  }

  @Test
  fun list_asOrganizer_showsTheAdminChannelAndTheTeams() {
    setContent(
        ChatChannelsUiState(
            asOrganizer = true,
            channels = CHANNELS,
            showsAdmin = true,
            isLoading = false,
        )
    )

    composeTestRule.onNodeWithText("Teams").assertIsDisplayed()
    assertEquals(
        listOf(
            ChatChannelsTestTags.TITLE,
            ChatChannelsTestTags.EVENT_HEADER,
            ChatChannelsTestTags.GENERAL,
            ChatChannelsTestTags.ADMIN,
            ChatChannelsTestTags.TEAMS_HEADER,
            ChatChannelsTestTags.channel("bar"),
            ChatChannelsTestTags.channel("kitchen"),
        ),
        rows(),
    )

    tag(ChatChannelsTestTags.ADMIN).assertIsDisplayed().performClick()

    assertEquals(listOf(Triple(ChannelKind.ADMIN, null, "Admin")), opened)
  }

  @Test
  fun list_asManagerOfOneTeam_headsItAsTheirs() {
    setContent(
        ChatChannelsUiState(channels = CHANNELS.take(1), showsAdmin = true, isLoading = false)
    )

    tag(ChatChannelsTestTags.ADMIN).assertIsDisplayed()
    composeTestRule.onNodeWithText("Your team").assertIsDisplayed()
    composeTestRule.onNodeWithText("Teams").assertDoesNotExist()
  }

  @Test
  fun list_inSeveralTeams_headsThemInThePlural() {
    setContent(ChatChannelsUiState(channels = CHANNELS, showsAdmin = true, isLoading = false))

    composeTestRule.onNodeWithText("Your teams").assertIsDisplayed()
    composeTestRule.onNodeWithText("Your team").assertDoesNotExist()
  }

  @Test
  fun admin_whenNotShown_isNotListed() {
    setContent(ChatChannelsUiState(channels = CHANNELS, isLoading = false))

    tag(ChatChannelsTestTags.GENERAL).assertIsDisplayed()
    tag(ChatChannelsTestTags.ADMIN).assertDoesNotExist()
  }

  @Test
  fun noTeamChannel_asVolunteer_showsACardSayingWhy() {
    setContent(ChatChannelsUiState(isLoading = false))

    tag(ChatChannelsTestTags.GENERAL).assertIsDisplayed()
    assertEquals(
        listOf(
            ChatChannelsTestTags.TITLE,
            ChatChannelsTestTags.EVENT_HEADER,
            ChatChannelsTestTags.GENERAL,
            ChatChannelsTestTags.TEAMS_HEADER,
            ChatChannelsTestTags.EMPTY,
        ),
        rows(),
    )
    tag(ChatChannelsTestTags.EMPTY)
        .assertIsDisplayed()
        .assertTextContains("No team yet")
        .assertTextContains(
            "Your team's channel shows up here once the organizer accepts you into a team."
        )
  }

  @Test
  fun noTeamChannel_asOrganizer_showsACardSayingTheEventHasNoTeam() {
    setContent(ChatChannelsUiState(asOrganizer = true, showsAdmin = true, isLoading = false))

    tag(ChatChannelsTestTags.GENERAL).assertIsDisplayed()
    tag(ChatChannelsTestTags.EMPTY)
        .assertIsDisplayed()
        .assertTextContains("No teams yet")
        .assertTextContains(
            "This event has no team yet. Each team you create gets its own channel."
        )
  }

  @Test
  fun error_retry_callsOnRetry() {
    setContent(ChatChannelsUiState(isLoading = false, error = ChatError.OFFLINE))

    tag(ChatChannelsTestTags.ERROR).assertIsDisplayed()
    tag(ChatChannelsTestTags.RETRY_BUTTON).performClick()

    assertEquals(1, retries)
  }

  @Test
  fun error_unexpected_saysTheTeamChannelsCouldNotBeLoaded() {
    setContent(ChatChannelsUiState(isLoading = false, error = ChatError.UNEXPECTED))

    composeTestRule.onNodeWithText("The team channels could not be loaded.").assertIsDisplayed()
  }

  @Test
  fun screen_withASingleTeamChannel_listsItWithoutOpeningIt() {
    val viewModel =
        ChatChannelsViewModel(
            EVENT,
            asOrganizer = false,
            FakeTeamRepository(listOf(BAR)),
            FakeChatRepository(),
            FakeUserRepository(),
            FakeReadMarkerRepository(),
            FakeBlockRepository(),
        ) {
          ME
        }
    composeTestRule.setContent {
      ShifterTheme { ChatChannelsScreen(viewModel, onOpenChannel = open) }
    }

    tag(ChatChannelsTestTags.GENERAL).assertIsDisplayed()
    composeTestRule.waitForIdle()
    assertEquals(emptyList<Triple<ChannelKind, String?, String>>(), opened)

    tag(ChatChannelsTestTags.channel("bar")).performClick()

    assertEquals(listOf(Triple(ChannelKind.TEAM, "bar", "Bar")), opened)
  }

  @Test
  fun preview_showsTheSenderAndTheMessageWithTheTimeToday() {
    setBar(ChannelActivity("Bring the big cooler", "Sam", TODAY_AT_14_08))

    inner(ChatChannelsTestTags.preview(BAR_ROW)).assertTextEquals("Sam: Bring the big cooler")
    inner(ChatChannelsTestTags.time(BAR_ROW)).assertTextEquals("14:08")
  }

  @Test
  fun preview_withoutSender_showsTheMessageAlone() {
    setBar(ChannelActivity("Doors open at 18:00", lastSentAt = TODAY_AT_14_08))

    inner(ChatChannelsTestTags.preview(BAR_ROW)).assertTextEquals("Doors open at 18:00")
  }

  @Test
  fun preview_withBlankSender_showsTheMessageAlone() {
    setBar(ChannelActivity("Doors open at 18:00", " ", TODAY_AT_14_08))

    inner(ChatChannelsTestTags.preview(BAR_ROW)).assertTextEquals("Doors open at 18:00")
  }

  @Test
  fun time_ofYesterday_saysYesterday() {
    setBar(ChannelActivity("See you", "Sam", TODAY_AT_14_08.minus(Duration.ofDays(1))))

    inner(ChatChannelsTestTags.time(BAR_ROW)).assertTextEquals("Yesterday")
  }

  @Test
  fun time_ofTomorrow_showsTheTime() {
    setBar(ChannelActivity("See you", "Sam", Instant.parse("2026-07-22T00:01:00Z")))

    inner(ChatChannelsTestTags.time(BAR_ROW)).assertTextEquals("00:01")
  }

  @Test
  fun time_ofAnEarlierDay_showsTheDate() {
    setBar(ChannelActivity("See you", "Sam", Instant.parse("2026-07-15T09:00:00Z")))

    inner(ChatChannelsTestTags.time(BAR_ROW)).assertTextEquals("15 Jul")
  }

  @Test
  fun time_ofAnEarlierYear_showsTheYear() {
    setBar(ChannelActivity("See you", "Sam", Instant.parse("2025-12-30T09:00:00Z")))

    inner(ChatChannelsTestTags.time(BAR_ROW)).assertTextEquals("30 Dec 2025")
  }

  @Test
  fun badge_showsTheUnreadCount() {
    setBar(ChannelActivity("Bring the big cooler", "Sam", TODAY_AT_14_08, unread = 3))

    badge(ChatChannelsTestTags.unread(BAR_ROW)).assertTextEquals("3")
    tag(BAR_ROW).assert(stateIs("3 unread messages"))
  }

  @Test
  fun badge_pastNinetyNine_says99Plus() {
    setBar(ChannelActivity("Bring the big cooler", "Sam", TODAY_AT_14_08, unread = 120))

    badge(ChatChannelsTestTags.unread(BAR_ROW)).assertTextEquals("99+")
    tag(BAR_ROW).assert(stateIs("120 unread messages"))
  }

  @Test
  fun row_withUnreadMessages_isReadWithItsNameMessageAndCount() {
    setBar(ChannelActivity("Bring the big cooler", "Sam", TODAY_AT_14_08, unread = 120))

    tag(BAR_ROW)
        .assertTextEquals("Bar", "14:08", "Sam: Bring the big cooler")
        .assert(stateIs("120 unread messages"))
        .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
  }

  @Test
  fun badge_withNothingUnread_isNotShown() {
    setBar(ChannelActivity("Bring the big cooler", "Sam", TODAY_AT_14_08, unread = 0))

    inner(ChatChannelsTestTags.preview(BAR_ROW)).assertIsDisplayed()
    inner(ChatChannelsTestTags.unread(BAR_ROW)).assertDoesNotExist()
    tag(BAR_ROW).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
  }

  @Test
  fun preview_ofARemovedMessage_showsTheRemovedText() {
    setBar(ChannelActivity("", "Sam", TODAY_AT_14_08, unread = 1, removed = true))

    inner(ChatChannelsTestTags.preview(BAR_ROW)).assertTextEquals("Sam: Message deleted")
  }

  @Test
  fun row_withNoMessage_showsOnlyTheName() {
    setBar(ChannelActivity(unread = 2))

    composeTestRule.onNodeWithText("Bar").assertIsDisplayed()
    inner(ChatChannelsTestTags.preview(BAR_ROW)).assertDoesNotExist()
    inner(ChatChannelsTestTags.time(BAR_ROW)).assertDoesNotExist()
    inner(ChatChannelsTestTags.unread(BAR_ROW)).assertDoesNotExist()
    tag(BAR_ROW).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
  }

  @Test
  fun eventChannels_showTheirOwnActivity() {
    setContent(
        ChatChannelsUiState(
            showsAdmin = true,
            general = ChannelActivity("Welcome all", "Alex", TODAY_AT_14_08, unread = 1),
            admin = ChannelActivity("Budget is set", "Kim", TODAY_AT_14_08),
            isLoading = false,
        )
    )

    inner(ChatChannelsTestTags.preview(ChatChannelsTestTags.GENERAL))
        .assertTextEquals("Alex: Welcome all")
    badge(ChatChannelsTestTags.unread(ChatChannelsTestTags.GENERAL)).assertTextEquals("1")
    inner(ChatChannelsTestTags.preview(ChatChannelsTestTags.ADMIN))
        .assertTextEquals("Kim: Budget is set")
    inner(ChatChannelsTestTags.unread(ChatChannelsTestTags.ADMIN)).assertDoesNotExist()
  }

  private companion object {
    const val EVENT = "event-1"
    const val ME = "me"
    val TODAY: LocalDate = LocalDate.of(2026, 7, 21)
    val TODAY_AT_14_08: Instant = Instant.parse("2026-07-21T14:08:00Z")
    val BAR_ROW = ChatChannelsTestTags.channel("bar")
    val CHANNELS = listOf(ChatChannel("bar", "Bar", "wine"), ChatChannel("kitchen", "Kitchen", ""))
    val BAR =
        Team(
            id = "bar",
            eventId = EVENT,
            name = "Bar",
            description = "",
            icon = "wine",
            memberIds = listOf(ME),
            createdAt = Instant.EPOCH,
        )
  }
}
