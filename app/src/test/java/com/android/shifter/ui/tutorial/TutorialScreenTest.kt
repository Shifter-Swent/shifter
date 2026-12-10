// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.tutorial

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.R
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

  private fun setScreen(mode: UserMode, darkTheme: Boolean = false) {
    composeTestRule.setContent {
      ShifterTheme(darkTheme = darkTheme) { TutorialScreen(mode = mode, onDone = { done++ }) }
    }
  }

  /** Lets the clock run past one step of the illustration and its fade. */
  private fun nextStep() {
    composeTestRule.mainClock.advanceTimeBy(STEP_AND_FADE_MILLIS)
    composeTestRule.waitForIdle()
  }

  private fun string(id: Int, vararg args: Any) = composeTestRule.activity.getString(id, *args)

  private fun next(times: Int) =
      repeat(times) {
        composeTestRule.onNodeWithTag(TutorialTestTags.NEXT).performClick()
        composeTestRule.waitForIdle()
      }

  @Test
  fun volunteer_opensOnHowToJoinAnEvent() {
    setScreen(UserMode.VOLUNTEER)

    composeTestRule
        .onNodeWithText(string(R.string.tutorial_volunteer_join_title))
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(TutorialTestTags.ROLE)
        .assertTextEquals(string(R.string.tutorial_role_volunteer))
    composeTestRule
        .onNode(hasContentDescription(string(R.string.tutorial_page_of, 1, 5)))
        .assertExists()
  }

  @Test
  fun next_turnsThePage() {
    setScreen(UserMode.VOLUNTEER)

    next(1)

    composeTestRule
        .onNodeWithText(string(R.string.tutorial_volunteer_answer_title))
        .assertIsDisplayed()
    composeTestRule
        .onNode(hasContentDescription(string(R.string.tutorial_page_of, 2, 5)))
        .assertExists()
    assertEquals(0, done)
  }

  @Test
  fun swipe_turnsThePageToo() {
    setScreen(UserMode.ORGANIZER)

    composeTestRule.onNodeWithTag(TutorialTestTags.page(0)).performTouchInput { swipeLeft() }
    composeTestRule.waitForIdle()

    composeTestRule
        .onNodeWithText(string(R.string.tutorial_organizer_missions_title))
        .assertIsDisplayed()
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

    composeTestRule
        .onNodeWithText(string(R.string.tutorial_volunteer_manager_title))
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(TutorialTestTags.ROLE)
        .assertTextEquals(string(R.string.tutorial_role_manager))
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
    composeTestRule
        .onNodeWithText(string(R.string.tutorial_organizer_create_title))
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(TutorialTestTags.ROLE)
        .assertTextEquals(string(R.string.tutorial_role_organizer))

    next(4)

    composeTestRule
        .onNodeWithText(string(R.string.tutorial_organizer_chat_title))
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(TutorialTestTags.ROLE)
        .assertTextEquals(string(R.string.tutorial_role_organizer))
    composeTestRule.onNodeWithTag(TutorialTestTags.GET_STARTED).assertIsDisplayed()
  }

  @Test
  fun illustration_showsItsStepsInALoop() {
    composeTestRule.mainClock.autoAdvance = false
    setScreen(UserMode.VOLUNTEER)
    composeTestRule.onNodeWithTag(TutorialTestTags.step(0)).assertIsDisplayed()

    nextStep()
    composeTestRule.onNodeWithTag(TutorialTestTags.step(1)).assertIsDisplayed()
    composeTestRule.onNodeWithTag(TutorialTestTags.step(0)).assertDoesNotExist()

    // The first page has 4 steps: after the last, the first comes back.
    repeat(3) { nextStep() }
    composeTestRule.onNodeWithTag(TutorialTestTags.step(0)).assertIsDisplayed()
  }

  @Test
  fun illustration_ofThePageNotTurnedToYet_waitsOnItsFirstStep() {
    composeTestRule.mainClock.autoAdvance = false
    setScreen(UserMode.VOLUNTEER)

    // The finger holds the next page partly in view, for longer than a step.
    composeTestRule.onNodeWithTag(TutorialTestTags.page(0)).performTouchInput {
      down(center)
      moveBy(Offset(-width * 0.3f, 0f))
    }
    nextStep()

    composeTestRule
        .onNode(
            hasTestTag(TutorialTestTags.step(0)) and
                hasAnyAncestor(hasTestTag(TutorialTestTags.page(1)))
        )
        .assertExists()
  }

  @Test
  fun illustration_inTheDarkTheme_showsItsStepsToo() {
    composeTestRule.mainClock.autoAdvance = false
    setScreen(UserMode.ORGANIZER, darkTheme = true)
    composeTestRule.onNodeWithTag(TutorialTestTags.step(0)).assertIsDisplayed()

    nextStep()

    composeTestRule.onNodeWithTag(TutorialTestTags.step(1)).assertIsDisplayed()
  }

  @Test
  fun illustrations_labelEachOfTheirSteps() {
    UserMode.entries.flatMap(::tutorialPages).forEach { page ->
      val labels = composeTestRule.activity.resources.getStringArray(page.labels)
      assertEquals(string(page.title), page.steps.size, labels.size)
    }
  }

  private companion object {
    // Past a 2 s step and its 0.3 s fade; 4 × 2400 = 9600 ms stays before the 5th change at 10 s.
    const val STEP_AND_FADE_MILLIS = 2_400L
  }
}
