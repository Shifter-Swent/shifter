// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.testing.TestLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.block.FakeBlockRepository
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.chat.ChatMessage
import com.swent.shifter.model.chat.FakeChatRepository
import com.swent.shifter.model.chat.FakeReadMarkerRepository
import com.swent.shifter.model.report.FakeReportRepository
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The chat marks a message as read only while it is on screen: not while the app is in the
 * background, another screen covers it or the user has scrolled up, but once it is back.
 */
@RunWith(AndroidJUnit4::class)
class TeamChatScreenLifecycleTest {
  @get:Rule val compose = createComposeRule()

  private val owner = TestLifecycleOwner(Lifecycle.State.RESUMED)

  private val chat = FakeChatRepository(currentUserId = ME)

  private val markers = FakeReadMarkerRepository()

  private fun storedMarker(): Instant? = runBlocking { markers.lastRead(ME, CHANNEL).first() }

  private fun receive(id: String, sentAt: Instant) =
      chat.add(CHANNEL, ChatMessage(id, OTHER, "Gate B moved", sentAt))

  @Test
  fun newMessage_whileScrolledUp_isMarkedReadOnceTheButtonBringsTheUserDown() {
    (0 until 40).forEach { receive("$it", SENT_AT.plusSeconds(it.toLong())) }
    val viewModel = viewModel()
    show(viewModel)
    compose.waitForIdle()
    val lastRead = SENT_AT.plusSeconds(39)
    assertEquals(lastRead, storedMarker())

    compose.onNodeWithTag(TeamChatTestTags.MESSAGES).performScrollToIndex(0)
    receive("40", LATER)
    compose.waitForIdle()
    assertEquals(lastRead, storedMarker())

    compose.onNodeWithTag(TeamChatTestTags.SCROLL_TO_BOTTOM).performClick()
    compose.waitForIdle()
    assertEquals(LATER, storedMarker())
  }

  @Test
  fun newMessage_whileTheChatIsStopped_isMarkedReadOnceItStartsAgain() {
    receive("1", SENT_AT)
    show(viewModel())
    compose.waitForIdle()
    assertEquals(SENT_AT, storedMarker())

    // The user presses Home, and a teammate posts meanwhile.
    compose.runOnIdle { owner.handleLifecycleEvent(Lifecycle.Event.ON_STOP) }
    receive("2", LATER)
    compose.waitForIdle()
    assertEquals(SENT_AT, storedMarker())

    compose.runOnIdle { owner.handleLifecycleEvent(Lifecycle.Event.ON_START) }
    compose.waitForIdle()
    assertEquals(LATER, storedMarker())
  }

  private fun viewModel() =
      TeamChatViewModel(
          CHANNEL,
          false,
          chat,
          FakeUserRepository(),
          FakeTeamRepository(),
          FakeBlockRepository(),
          FakeReportRepository(currentUserId = ME),
          markers,
      ) {
        ME
      }

  private fun show(viewModel: TeamChatViewModel) = compose.setContent {
    CompositionLocalProvider(LocalLifecycleOwner provides owner) {
      ShifterTheme { TeamChatScreen(viewModel, channelName = "Gate B", eventName = "Festival") }
    }
  }

  private companion object {
    const val ME = "me"
    const val OTHER = "alice"
    val CHANNEL = ChatChannelId.Team("event-1", "team-1")
    val SENT_AT: Instant = Instant.parse("2027-06-20T09:30:00Z")
    val LATER: Instant = SENT_AT.plusSeconds(300)
  }
}
