// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.Saved
import com.swent.shifter.ui.mission.MissionSavedOffline
import com.swent.shifter.ui.mission.leaveMissionSavedOffline
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A message left for the screen under the one leaving, said there once (#355). */
@RunWith(AndroidJUnit4::class)
class BackStackSnackbarTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val greeting = BackStackMessage<String>("greeting") { _, name -> "Hello $name" }
  private val handle = SavedStateHandle()
  private val hostState = SnackbarHostState()
  private var shown by mutableStateOf(true)

  /** The receiving screen while [shown], saying [message]. */
  private fun <T : Any> setContent(message: BackStackMessage<T>) {
    composeTestRule.setContent {
      ShifterTheme {
        if (shown) BackStackSnackbar(handle, message, hostState)
        SnackbarHost(hostState)
      }
    }
  }

  private fun setContent() = setContent(greeting)

  @Test
  fun nothingLeft_showsNothing() {
    setContent()

    composeTestRule.runOnIdle { assertNull(hostState.currentSnackbarData) }
  }

  @Test
  fun messageLeft_isSaidWithItsValue() {
    setContent()

    composeTestRule.runOnIdle { handle.putMessage(greeting, "Ada") }

    composeTestRule.onNodeWithText("Hello Ada").assertIsDisplayed()
  }

  @Test
  fun messageLeft_beforeTheScreenShows_isSaidOnceItShows() {
    // As when the sender leaves the message just before going back to the screen.
    handle.putMessage(greeting, "Ada")

    setContent()

    composeTestRule.onNodeWithText("Hello Ada").assertIsDisplayed()
  }

  @Test
  fun returningToTheScreen_doesNotSayItAgain() {
    setContent()
    composeTestRule.runOnIdle { handle.putMessage(greeting, "Ada") }
    composeTestRule.onNodeWithText("Hello Ada").assertIsDisplayed()
    composeTestRule.runOnIdle { hostState.currentSnackbarData?.dismiss() }

    // The screen leaves and comes back, e.g. after a rotation.
    composeTestRule.runOnIdle { shown = false }
    composeTestRule.runOnIdle { shown = true }

    composeTestRule.runOnIdle { assertNull(hostState.currentSnackbarData) }
  }

  @Test
  fun missionSavedOffline_saysItIsKeptOnThePhone() {
    setContent(MissionSavedOffline)

    composeTestRule.runOnIdle { handle.putMessage(MissionSavedOffline, true) }

    composeTestRule.onNodeWithText(SAVED_OFFLINE).assertIsDisplayed()
  }

  @Test
  fun anotherMessage_afterTheFirstIsGone_isSaidToo() {
    setContent()
    composeTestRule.runOnIdle { handle.putMessage(greeting, "Ada") }
    composeTestRule.onNodeWithText("Hello Ada").assertIsDisplayed()
    composeTestRule.runOnIdle { hostState.currentSnackbarData?.dismiss() }

    composeTestRule.runOnIdle { handle.putMessage(greeting, "Grace") }

    composeTestRule.onNodeWithText("Hello Grace").assertIsDisplayed()
  }

  @Test
  fun leaveMissionSavedOffline_whenPending_isSaid() {
    setContent(MissionSavedOffline)

    composeTestRule.runOnIdle { leaveMissionSavedOffline(handle, Saved(Unit, pending = true)) }

    composeTestRule.onNodeWithText(SAVED_OFFLINE).assertIsDisplayed()
  }

  @Test
  fun leaveMissionSavedOffline_whenSent_saysNothing() {
    setContent(MissionSavedOffline)

    composeTestRule.runOnIdle { leaveMissionSavedOffline(handle, Saved(Unit)) }

    composeTestRule.onNodeWithText(SAVED_OFFLINE).assertDoesNotExist()
    composeTestRule.runOnIdle { assertNull(hostState.currentSnackbarData) }
  }

  @Test
  fun leaveMissionSavedOffline_withoutAScreenUnder_doesNothing() {
    // As when the form was opened with nothing under it, e.g. from a deep link.
    leaveMissionSavedOffline(null, Saved(Unit, pending = true))

    assertNull(handle.get<Boolean>(MissionSavedOffline.key))
  }

  private companion object {
    const val SAVED_OFFLINE =
        "Mission saved on this phone. It will be sent once you are back online."
  }
}
