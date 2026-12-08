// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.credentials.CredentialManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Where Settings takes the user for each answer of the deletion it starts. */
@RunWith(RobolectricTestRunner::class)
class SettingsRouteDeletionTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val settings = mockk<SettingsViewModel>(relaxed = true)
  private val deletion = mockk<AccountDeletionViewModel>(relaxed = true)
  private val state = MutableStateFlow<AccountDeletionState>(AccountDeletionState.Idle)
  /** False while Settings is away, as when another destination is opened over it. */
  private var visible by mutableStateOf(true)
  private var signedOut = 0
  private var startedDeletion = 0

  init {
    every { settings.uiState } returns MutableStateFlow(SettingsUiState())
    every { deletion.state } returns state
  }

  @Test
  fun route_whileNothingIsBeingDeleted_staysInSettings() {
    setRoute()

    // The ViewModel Settings opens is idle, so opening the screen takes the account nowhere.
    assertEquals(0, startedDeletion)
    assertEquals(0, signedOut)
    composeTestRule.onNodeWithTag(SettingsScreenTestTags.SCREEN).assertExists()
    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.DIALOG).assertDoesNotExist()
  }

  @Test
  fun deleteAccount_opensTheConfirmationAndStartsNothingBeforeIt() {
    setRoute()

    deleteAccount().performClick()

    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.DIALOG).assertExists()
    verify(exactly = 0) { deletion.start(any(), any()) }
  }

  @Test
  fun cancel_closesTheConfirmationWithoutStartingAnything() {
    setRoute()
    deleteAccount().performClick()

    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.CANCEL).performClick()

    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.DIALOG).assertDoesNotExist()
    verify(exactly = 0) { deletion.start(any(), any()) }
    assertEquals(0, signedOut)
  }

  @Test
  fun confirm_startsTheDeletion() {
    setRoute()
    deleteAccount().performClick()

    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.CONFIRM).performClick()

    verify(exactly = 1) { deletion.start(any(), any()) }
  }

  @Test
  fun deletion_onceStarted_leavesSettingsForTheScreenThatFinishesIt() {
    setRoute()
    deleteAccount().performClick()
    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.CONFIRM).performClick()

    // While it runs, Settings closes every other way out of the account.
    state.value = AccountDeletionState.Running
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag(SettingsScreenTestTags.SIGN_OUT_BUTTON).assertIsNotEnabled()
    assertEquals(0, startedDeletion)

    state.value = AccountDeletionState.MustFinish(needsCredential = false)
    composeTestRule.waitForIdle()

    // The account can only finish its deletion from here on, so Settings is not where it stays.
    assertEquals(1, startedDeletion)
    assertEquals(0, signedOut)

    // A server that could not say whether it began is treated the same, never as a free account.
    state.value = AccountDeletionState.Unreachable(needsCredential = false)
    composeTestRule.waitForIdle()
    assertEquals(2, startedDeletion)
  }

  @Test
  fun deletion_leftAtThePicker_closesWithoutAWord() {
    setRoute()
    deleteAccount().performClick()
    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.CONFIRM).performClick()

    // As the ViewModel does: Running while the picker is open, then back where it was.
    state.value = AccountDeletionState.Running
    composeTestRule.waitForIdle()
    state.value = AccountDeletionState.Idle
    composeTestRule.waitForIdle()

    // The user closed the picker themselves: nothing happened, and nothing is said about it.
    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.DIALOG).assertDoesNotExist()
    composeTestRule.onAllNodesWithText(FAILED, substring = true).assertCountEquals(0)
    assertEquals(0, startedDeletion)
    assertEquals(0, signedOut)
  }

  @Test
  fun deletion_thatWroteNothing_saysSoAndKeepsSettings() {
    setRoute()
    deleteAccount().performClick()
    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.CONFIRM).performClick()

    state.value = AccountDeletionState.Failed
    composeTestRule.waitForIdle()

    // Figma "Settings · Deletion failed": the attempt is reported, and the account is still there.
    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.DIALOG).assertDoesNotExist()
    composeTestRule.onNodeWithText(FAILED, substring = true).assertExists()
    assertEquals(0, startedDeletion)
    assertEquals(0, signedOut)
  }

  @Test
  fun deletion_blockedByEventsOfAnAccountAlreadyBeingDeleted_leavesForTheRecovery() {
    setRoute()
    deleteAccount().performClick()
    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.CONFIRM).performClick()

    state.value = AccountDeletionState.OwnsEvents(1, mustFinish = true)
    composeTestRule.waitForIdle()

    // The events still go first, but an account whose deletion started cannot stay in Settings.
    assertEquals(1, startedDeletion)
  }

  @Test
  fun deletion_blockedByEvents_staysInSettingsAndSaysSo() {
    setRoute()
    deleteAccount().performClick()
    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.CONFIRM).performClick()

    state.value = AccountDeletionState.OwnsEvents(2, mustFinish = false)
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.DIALOG).assertExists()
    assertEquals(0, startedDeletion)
    assertEquals(0, signedOut)
  }

  @Test
  fun deletion_thatWroteNothing_isSaidOnceAndThenForgotten() {
    every { deletion.failureShown() } answers { state.value = AccountDeletionState.Idle }
    setRoute()
    deleteAccount().performClick()
    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.CONFIRM).performClick()

    state.value = AccountDeletionState.Failed
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText(RETRY).assertExists()

    // Retry brings the confirmation back rather than closing it.
    composeTestRule.onNodeWithText(RETRY).performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.DIALOG).assertExists()

    // The confirmation survives a recreation, which says nothing of the answered failure.
    recreate()
    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.DIALOG).assertExists()
    composeTestRule.onNodeWithText(FAILED, substring = true).assertDoesNotExist()

    // Closing it leaves nothing to say either.
    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.CANCEL).performClick()
    recreate()
    composeTestRule.onNodeWithText(FAILED, substring = true).assertDoesNotExist()
  }

  @Test
  fun deletion_thatFinished_leavesForTheSignIn() {
    setRoute()
    deleteAccount().performClick()
    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.CONFIRM).performClick()

    state.value = AccountDeletionState.Finished
    composeTestRule.waitForIdle()

    assertEquals(1, signedOut)
    assertEquals(0, startedDeletion)
  }

  private fun deleteAccount() =
      composeTestRule.onNodeWithTag(SettingsScreenTestTags.DELETE_ACCOUNT).performScrollTo()

  private companion object {
    const val FAILED = "Couldn’t delete your account"
    const val RETRY = "Retry"
  }

  private fun setRoute() {
    composeTestRule.setContent {
      val holder = rememberSaveableStateHolder()
      if (visible) {
        holder.SaveableStateProvider("settings") {
          SettingsRoute(
              onBack = {},
              onSignedOut = { signedOut++ },
              onModeChanged = {},
              onOpenBlockedPeople = {},
              onReplayTutorial = {},
              viewModel = settings,
              deletion = deletion,
              onDeletionStarted = { startedDeletion++ },
              credentialManager = mockk<CredentialManager>(relaxed = true),
          )
        }
      }
    }
  }

  /** Leaves Settings and comes back, as a rotation or another destination over it does. */
  private fun recreate() {
    visible = false
    composeTestRule.waitForIdle()
    visible = true
    composeTestRule.waitForIdle()
  }
}
