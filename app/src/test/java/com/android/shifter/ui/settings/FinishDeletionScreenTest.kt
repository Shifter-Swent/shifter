// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The only way out of a started deletion: finish it, or sign out. */
@RunWith(RobolectricTestRunner::class)
class FinishDeletionScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun screen_offersToFinishTheDeletionAndToSignOut() {
    var resumed = 0
    show(AccountDeletionState.MustFinish(needsCredential = true), onResume = { resumed++ })

    composeTestRule.onNodeWithTag(FinishDeletionTestTags.RESUME).performClick()

    assertEquals(1, resumed)
    composeTestRule.onNodeWithTag(FinishDeletionTestTags.SIGN_OUT).assertExists()
    // Asked for the account: the other MustFinish does not open the picker and must not say so.
    explanation().assertTextContains("Google", substring = true)
  }

  @Test
  fun screen_whenTheLastAttemptFailed_doesNotPromiseThePicker() {
    show(AccountDeletionState.MustFinish(needsCredential = false))

    explanation().assertTextContains("did not finish", substring = true)
  }

  @Test
  fun screen_whenTheDeletionHasRunLong_saysTheAppMayBeClosed() {
    show(AccountDeletionState.Running)

    composeTestRule.onNodeWithTag(FinishDeletionTestTags.SLOW).assertDoesNotExist()
    composeTestRule.mainClock.advanceTimeBy(11_000L)

    // The deletion is uncancellable and a mark carries it over, so leaving really is safe.
    composeTestRule.onNodeWithTag(FinishDeletionTestTags.SLOW).assertExists()
  }

  @Test
  fun screen_whileDeleting_offersNeitherAgain() {
    show(AccountDeletionState.Running)

    composeTestRule.onNodeWithTag(FinishDeletionTestTags.RESUME).assertDoesNotExist()
    // Signing out mid-deletion would end the session the deletion still needs.
    composeTestRule.onNodeWithTag(FinishDeletionTestTags.SIGN_OUT).assertIsNotEnabled()
  }

  @Test
  fun screen_whenTheServerCannotBeReached_saysSoAndStillOffersToTryAgain() {
    show(AccountDeletionState.Unreachable(needsCredential = true))

    explanation().assertTextContains("connection", substring = true)
    composeTestRule.onNodeWithTag(FinishDeletionTestTags.RESUME).assertExists()
  }

  @Test
  fun screen_whenTheAccountStillOwnsEvents_saysSoAndStillOffersToTryAgain() {
    show(AccountDeletionState.OwnsEvents(count = 2, mustFinish = true))

    // This screen is all the account can reach, so taking Resume away would strand it.
    composeTestRule.onNodeWithTag(FinishDeletionTestTags.RESUME).assertExists()
    composeTestRule.onNodeWithTag(FinishDeletionTestTags.SIGN_OUT).assertExists()
    explanation().assertExists()
  }

  @Test
  fun route_whenTheAccountIsGone_leavesForTheSignIn() {
    var finished = 0
    route(AccountDeletionState.Finished, onFinished = { finished++ })
    assertEquals(1, finished)
  }

  @Test
  fun route_whenNothingWasWritten_givesTheAccountBack() {
    var kept = 0
    route(AccountDeletionState.Failed, onAccountKept = { kept++ })
    assertEquals(1, kept)
  }

  @Test
  fun route_whenEventsRemainAndNothingWasWritten_givesTheAccountBack() {
    var kept = 0
    route(AccountDeletionState.OwnsEvents(2, mustFinish = false), onAccountKept = { kept++ })
    assertEquals(1, kept)
  }

  @Test
  fun route_whenTheDeletionMustBeFinished_staysAndResumesIt() {
    val model = route(AccountDeletionState.OwnsEvents(1, mustFinish = true))

    composeTestRule.onNodeWithTag(FinishDeletionTestTags.RESUME).performClick()
    composeTestRule.onNodeWithTag(FinishDeletionTestTags.SIGN_OUT).performClick()

    verify { model.resume(any(), any()) }
    verify { model.signOut() }
  }

  @Test
  fun route_withoutACredentialManager_buildsOneOfItsOwn() {
    val model = mockk<AccountDeletionViewModel>(relaxed = true)
    every { model.state } returns MutableStateFlow(AccountDeletionState.MustFinish(true))

    composeTestRule.setContent { FinishDeletionRoute(model, onFinished = {}, onAccountKept = {}) }

    composeTestRule.onNodeWithTag(FinishDeletionTestTags.RESUME).assertIsEnabled()
  }

  /** The route on a ViewModel held in [state], so each state's own way out is checked. */
  private fun route(
      state: AccountDeletionState,
      onFinished: () -> Unit = {},
      onAccountKept: () -> Unit = {},
  ): AccountDeletionViewModel {
    val model = mockk<AccountDeletionViewModel>(relaxed = true)
    every { model.state } returns MutableStateFlow(state)
    composeTestRule.setContent {
      FinishDeletionRoute(model, onFinished, onAccountKept, mockk(relaxed = true))
    }
    return model
  }

  private fun explanation() = composeTestRule.onNodeWithTag(FinishDeletionTestTags.EXPLANATION)

  private fun show(
      state: AccountDeletionState,
      onResume: () -> Unit = {},
      onSignOut: () -> Unit = {},
  ) {
    composeTestRule.setContent {
      FinishDeletionScreen(state = state, onResume = onResume, onSignOut = onSignOut)
    }
  }
}
