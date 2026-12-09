// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the user is told before an irreversible deletion, and what they may do at each step. */
@RunWith(RobolectricTestRunner::class)
class DeleteAccountDialogTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun dialog_saysWhatGoesAndWhatStaysBeforeAnythingIsDeleted() {
    show(state = AccountDeletionState.Idle)

    // The policy of #688: what is deleted, what is kept pseudonymous, and the proof it will ask.
    text("Your profile and your choices").assertExists()
    text("Your applications and unfinished mission assignments").assertExists()
    text("Your position and your notifications").assertExists()
    text("under “Deleted user”").assertExists()
    text("You’ll confirm with your Google account.").assertExists()
    confirm().assertIsEnabled()
  }

  @Test
  fun confirm_reportsTheDeletionTheUserAsksFor() {
    var confirmed = 0
    show(state = AccountDeletionState.Idle, onConfirm = { confirmed++ })

    confirm().performClick()

    assertEquals(1, confirmed)
  }

  @Test
  fun cancel_closesWithoutDeletingAnything() {
    var dismissed = 0
    show(state = AccountDeletionState.Idle, onDismiss = { dismissed++ })

    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.CANCEL).performClick()

    assertEquals(1, dismissed)
  }

  @Test
  fun dialog_whileDeleting_offersNeitherAgain() {
    show(state = AccountDeletionState.Running)

    // Neither a second deletion nor a way to leave: the deletion runs on whatever the screen does.
    confirm().assertIsNotEnabled()
    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.CANCEL).assertIsNotEnabled()
  }

  @Test
  fun dialog_whenTheAccountStillOwnsEvents_asksForThemFirst() {
    show(state = AccountDeletionState.OwnsEvents(2, mustFinish = false))

    composeTestRule
        .onNodeWithTag(DeleteAccountDialogTestTags.ORGANIZED_EVENTS)
        .assertTextContains("You organize 2 events", substring = true)
    // Only closing is left: the events are deleted from their own screen first.
    confirm().assertIsNotEnabled()
    composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.CANCEL).assertIsEnabled()
  }

  private fun text(substring: String) = composeTestRule.onNodeWithText(substring, substring = true)

  private fun confirm() = composeTestRule.onNodeWithTag(DeleteAccountDialogTestTags.CONFIRM)

  private fun show(
      state: AccountDeletionState,
      onConfirm: () -> Unit = {},
      onDismiss: () -> Unit = {},
  ) {
    composeTestRule.setContent { DeleteAccountDialog(state, onConfirm, onDismiss) }
  }
}
