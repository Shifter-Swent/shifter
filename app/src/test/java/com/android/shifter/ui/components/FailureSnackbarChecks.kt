// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame

/**
 * What the tests of a screen check of its [FailureSnackbar] (#355): the Snackbar saying [message]
 * with Retry, and Retry running the action again, shared by the screens that use it.
 *
 * @param failure reads the failure the screen's ViewModel keeps, to tell a new one from the last.
 */
class FailureSnackbarChecks(
    private val rule: ComposeContentTestRule,
    private val message: String,
    private val failure: () -> ActionFailure<*>?,
) {

  /** The Snackbar says [message] and offers Retry. */
  fun assertShown() {
    rule.onNodeWithText(message).assertIsDisplayed()
    rule.onNodeWithText(RETRY).assertIsDisplayed()
  }

  /** The Snackbar is gone, e.g. once Retry saved. */
  fun assertGone() {
    rule.onNodeWithText(message).assertDoesNotExist()
  }

  /** Taps Retry on the Snackbar shown. */
  fun retry() {
    rule.onNodeWithText(RETRY).performClick()
  }

  /** Retries while the action still fails: a new failure is kept, and said again. */
  fun retryAndAssertShownAgain() {
    val first = rule.runOnIdle { failure() }
    retry()
    rule.onNodeWithText(message).assertIsDisplayed()
    rule.runOnIdle {
      val again = failure()
      assertNotNull(again)
      assertNotSame(first, again)
    }
  }

  private companion object {
    const val RETRY = "Retry"
  }
}
