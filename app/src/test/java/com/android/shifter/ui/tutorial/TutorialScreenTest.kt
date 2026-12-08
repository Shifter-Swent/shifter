// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.tutorial

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TutorialScreenTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private var done = 0

  private fun setScreen(mode: UserMode) {
    composeTestRule.setContent { ShifterTheme { TutorialScreen(mode = mode, onDone = { done++ }) } }
  }

  private fun next(times: Int) =
      repeat(times) {
        composeTestRule.onNodeWithTag(TutorialTestTags.NEXT).performClick()
        composeTestRule.waitForIdle()
      }

  @Test
  fun volunteer_opensOnHowToJoinAnEvent() {
    setScreen(UserMode.VOLUNTEER)

    composeTestRule.onNodeWithText("Join an event").assertIsDisplayed()
    composeTestRule.onNodeWithTag(TutorialTestTags.ROLE).assertTextEquals("Volunteer")
    composeTestRule.onNode(hasContentDescription("Page 1 of 5")).assertExists()
  }

  @Test
  fun next_turnsThePage() {
    setScreen(UserMode.VOLUNTEER)

    next(1)

    composeTestRule.onNodeWithText("Wait for the answer").assertIsDisplayed()
    composeTestRule.onNode(hasContentDescription("Page 2 of 5")).assertExists()
    assertEquals(0, done)
  }

  @Test
  fun swipe_turnsThePageToo() {
    setScreen(UserMode.ORGANIZER)

    composeTestRule.onNodeWithTag(TutorialTestTags.page(0)).performTouchInput { swipeLeft() }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithText("Teams and missions").assertIsDisplayed()
  }

  @Test
  fun systemBack_endsTheTutorial() {
    setScreen(UserMode.VOLUNTEER)
    next(1)

    composeTestRule.runOnUiThread {
      composeTestRule.activity.onBackPressedDispatcher.onBackPressed()
    }

    assertEquals(1, done)
  }

  @Test
  fun skip_endsTheTutorial() {
    setScreen(UserMode.VOLUNTEER)

    composeTestRule.onNodeWithTag(TutorialTestTags.SKIP).performClick()

    assertEquals(1, done)
  }

  @Test
  fun volunteer_endsWithWhatAManagerDoes_thenGetStartedEndsIt() {
    setScreen(UserMode.VOLUNTEER)

    next(4)

    composeTestRule.onNodeWithText("If you lead a team").assertIsDisplayed()
    composeTestRule.onNodeWithTag(TutorialTestTags.ROLE).assertTextEquals("Manager")
    // On the last page, Get started replaces Next, and Skip is gone.
    composeTestRule.onNodeWithTag(TutorialTestTags.NEXT).assertDoesNotExist()
    composeTestRule.onNodeWithTag(TutorialTestTags.SKIP).assertDoesNotExist()
    assertEquals(0, done)
    composeTestRule.onNodeWithTag(TutorialTestTags.GET_STARTED).performClick()
    assertEquals(1, done)
  }

  @Test
  fun organizer_goesFromCreatingTheEventToTheChat() {
    setScreen(UserMode.ORGANIZER)
    composeTestRule.onNodeWithText("Create your event").assertIsDisplayed()
    composeTestRule.onNodeWithTag(TutorialTestTags.ROLE).assertTextEquals("Organizer")

    next(4)

    composeTestRule.onNodeWithText("Stay in touch").assertIsDisplayed()
    composeTestRule.onNodeWithTag(TutorialTestTags.ROLE).assertTextEquals("Organizer")
    composeTestRule.onNodeWithTag(TutorialTestTags.GET_STARTED).assertIsDisplayed()
  }
}
