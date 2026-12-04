// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.authentication

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.authentication.AuthUser
import com.swent.shifter.model.authentication.FakeAuthRepository
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.UserRepositoryException
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowToast

@RunWith(AndroidJUnit4::class)
class ChooseModeScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val auth = FakeAuthRepository(AuthUser(uid = UID, email = null, displayName = "Ada"))

  private var entered: UserMode? = null

  private fun showChoice(users: UserRepository = FakeUserRepository()) {
    val viewModel = ChooseModeViewModel(auth, users)
    composeTestRule.setContent { ChooseModeScreen(viewModel, onModeChosen = { entered = it }) }
  }

  /** Taps [modeTag] and confirms it. */
  private fun chooseAndConfirm(modeTag: String) {
    composeTestRule.onNodeWithTag(modeTag).performClick()
    composeTestRule.onNodeWithTag(ChooseModeTestTags.CONFIRM).performClick()
  }

  @Test
  fun tappingVolunteer_saysWhatItGivesWithoutEnteringIt() {
    val users = FakeUserRepository()
    showChoice(users)

    composeTestRule.onNodeWithTag(ChooseModeTestTags.VOLUNTEER).performClick()

    composeTestRule.onNodeWithTag(ChooseModeTestTags.CONFIRM_DIALOG).assertIsDisplayed()
    composeTestRule.onNodeWithText("Join as a volunteer?").assertIsDisplayed()
    composeTestRule.onNodeWithText("As a volunteer, you:").assertIsDisplayed()
    composeTestRule.onNodeWithText("Join events with their code").assertIsDisplayed()
    composeTestRule.onNodeWithText("Apply to the shifts you can work").assertIsDisplayed()
    composeTestRule.onNodeWithText("Get your missions and your planning").assertIsDisplayed()
    composeTestRule.onNodeWithText("You can switch mode any time in Settings.").assertIsDisplayed()
    assertNull(entered)
    assertTrue(users.users.isEmpty())
  }

  @Test
  fun tappingOrganizer_saysWhatOrganizingGives() {
    showChoice()

    composeTestRule.onNodeWithTag(ChooseModeTestTags.ORGANIZER).performClick()

    composeTestRule.onNodeWithText("Organize events?").assertIsDisplayed()
    composeTestRule.onNodeWithText("As an organizer, you:").assertIsDisplayed()
    composeTestRule.onNodeWithText("Create events and their teams").assertIsDisplayed()
    composeTestRule.onNodeWithText("Review who applies").assertIsDisplayed()
    composeTestRule.onNodeWithText("Plan the missions and the schedule").assertIsDisplayed()
  }

  @Test
  fun cancel_goesBackToTheChoiceWithoutSaving() {
    val users = FakeUserRepository()
    showChoice(users)
    composeTestRule.onNodeWithTag(ChooseModeTestTags.ORGANIZER).performClick()

    composeTestRule.onNodeWithTag(ChooseModeTestTags.CANCEL).performClick()

    composeTestRule.onNodeWithTag(ChooseModeTestTags.CONFIRM_DIALOG).assertDoesNotExist()
    composeTestRule.onNodeWithTag(ChooseModeTestTags.ORGANIZER).assertIsDisplayed()
    composeTestRule.onNodeWithTag(ChooseModeTestTags.VOLUNTEER).assertIsDisplayed()
    assertNull(entered)
    assertTrue(users.users.isEmpty())
  }

  @Test
  fun cancel_thenTheOtherMode_entersTheOther() {
    showChoice()
    composeTestRule.onNodeWithTag(ChooseModeTestTags.ORGANIZER).performClick()
    composeTestRule.onNodeWithTag(ChooseModeTestTags.CANCEL).performClick()

    chooseAndConfirm(ChooseModeTestTags.VOLUNTEER)
    composeTestRule.waitForIdle()

    assertEquals(UserMode.VOLUNTEER, entered)
  }

  @Test
  fun choice_showsTheQuestionAndBothModes() {
    showChoice()

    composeTestRule
        .onNodeWithTag(ChooseModeTestTags.TITLE)
        .assertTextEquals("How will you use Shifter?")
    composeTestRule.onNodeWithTag(ChooseModeTestTags.VOLUNTEER).assertIsDisplayed()
    composeTestRule.onNodeWithTag(ChooseModeTestTags.ORGANIZER).assertIsDisplayed()
  }

  @Test
  fun organizer_entersOrganizer() {
    showChoice()

    chooseAndConfirm(ChooseModeTestTags.ORGANIZER)
    composeTestRule.waitForIdle()

    assertEquals(UserMode.ORGANIZER, entered)
  }

  @Test
  fun chosen_keepsTheSpinnerWhileLeaving() {
    showChoice()

    chooseAndConfirm(ChooseModeTestTags.ORGANIZER)
    composeTestRule.waitForIdle()

    // The mode is entered, but the choices do not come back during the transition.
    assertEquals(UserMode.ORGANIZER, entered)
    composeTestRule.onNodeWithTag(ChooseModeTestTags.SAVING).assertIsDisplayed()
    composeTestRule.onNodeWithTag(ChooseModeTestTags.VOLUNTEER).assertDoesNotExist()
  }

  @Test
  fun volunteer_entersVolunteer() {
    showChoice()

    chooseAndConfirm(ChooseModeTestTags.VOLUNTEER)
    composeTestRule.waitForIdle()

    assertEquals(UserMode.VOLUNTEER, entered)
  }

  @Test
  fun saving_showsTheSpinnerInsteadOfTheModes() {
    val users = mockk<UserRepository>()
    coEvery { users.getOrCreateUser(UID, any(), any(), any(), any()) } coAnswers
        {
          awaitCancellation()
        }
    showChoice(users)

    chooseAndConfirm(ChooseModeTestTags.ORGANIZER)

    // The confirmation closes for the spinner.
    composeTestRule.onNodeWithTag(ChooseModeTestTags.CONFIRM_DIALOG).assertDoesNotExist()
    composeTestRule.onNodeWithTag(ChooseModeTestTags.SAVING).assertIsDisplayed()
    composeTestRule.onNodeWithTag(ChooseModeTestTags.ORGANIZER).assertDoesNotExist()
    assertNull(entered)
  }

  @Test
  fun failure_signsOutWithoutEntering() {
    showChoice(FakeUserRepository().apply { failure = UserRepositoryException.Unavailable() })

    chooseAndConfirm(ChooseModeTestTags.ORGANIZER)
    composeTestRule.waitForIdle()

    // The resolved text, never the exception's.
    assertEquals(
        "Couldn't create your profile. Check your connection and sign in again.",
        ShadowToast.getTextOfLatestToast(),
    )
    assertEquals(1, auth.signOutCalls)
    assertNull(entered)
  }

  private companion object {
    const val UID = "uid-1"
  }
}
