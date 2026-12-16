// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ErrorMessageTest {

  @get:Rule val compose = createComposeRule()

  private var retries = 0

  private fun show(
      withRetry: Boolean = true,
      retrying: Boolean = false,
      retryEnabled: Boolean = true,
  ) {
    compose.setContent {
      ShifterTheme {
        ErrorMessage(
            message = MESSAGE,
            testTag = TAG,
            onRetry = if (withRetry) ({ retries++ }) else null,
            retryTestTag = RETRY_TAG,
            retrying = retrying,
            retryEnabled = retryEnabled,
        )
      }
    }
  }

  @Test
  fun errorMessage_showsTheMessageWithItsTag() {
    show()

    compose.onNodeWithTag(TAG).assertIsDisplayed().assertTextEquals(MESSAGE)
  }

  @Test
  fun errorMessage_withRetry_callsOnRetry() {
    show()

    compose
        .onNodeWithTag(RETRY_TAG)
        .assertIsEnabled()
        .assertHasClickAction()
        .assertHeightIsAtLeast(48.dp)
        .assertTextEquals("Retry")
        .performClick()

    assertEquals(1, retries)
  }

  @Test
  fun errorMessage_withoutRetry_showsNoButton() {
    show(withRetry = false)

    compose.onNodeWithTag(TAG).assertIsDisplayed()
    compose.onNodeWithTag(RETRY_TAG).assertDoesNotExist()
    compose.onNodeWithText("Retry").assertDoesNotExist()
  }

  @Test
  fun errorMessage_whileRetrying_showsTheSpinnerAndDisablesTheButton() {
    show(retrying = true)

    compose.onNodeWithTag(RETRY_TAG).assertIsNotEnabled()
    compose.onNodeWithContentDescription("Loading").assertIsDisplayed()
    compose.onNodeWithText("Retry").assertDoesNotExist()
  }

  @Test
  fun errorMessage_retryDisabled_doesNotCallOnRetry() {
    show(retryEnabled = false)

    compose.onNodeWithTag(RETRY_TAG).assertIsNotEnabled().performClick()

    assertEquals(0, retries)
  }

  private companion object {
    const val MESSAGE = "The list could not be loaded. Check your connection, then try again."
    const val TAG = "error"
    const val RETRY_TAG = "retry"
  }
}
