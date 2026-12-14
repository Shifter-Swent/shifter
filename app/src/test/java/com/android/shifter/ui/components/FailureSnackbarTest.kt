// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FailureSnackbarTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val hostState = SnackbarHostState()
  private var failure by mutableStateOf<ActionFailure<String>?>(null)
  private var shown = 0
  private val retried = mutableListOf<String>()

  /** The failure kept as a ViewModel would: [failure] until the screen reports it shown. */
  private fun setContent(
      withRetry: Boolean = true,
      onRetry: (String) -> Unit = { retried += it },
  ) {
    composeTestRule.setContent {
      ShifterTheme {
        FailureSnackbar(
            failure = failure,
            message = "Could not save ${failure?.target}",
            hostState = hostState,
            onShown = {
              shown++
              failure = null
            },
            onRetry = if (withRetry) onRetry else null,
        )
        SnackbarHost(hostState)
      }
    }
  }

  @Test
  fun noFailure_showsNothing() {
    setContent()

    composeTestRule.runOnIdle {
      assertNull(hostState.currentSnackbarData)
      assertEquals(0, shown)
    }
  }

  @Test
  fun failure_showsTheMessageWithRetry() {
    setContent()

    failure = ActionFailure("a")

    composeTestRule.onNodeWithText("Could not save a").assertIsDisplayed()
    composeTestRule.onNodeWithText(RETRY).assertIsDisplayed()
    composeTestRule.runOnIdle { assertEquals(0, shown) }
  }

  @Test
  fun retry_reportsItShownThenRunsTheActionWithTheFailure() {
    setContent()
    failure = ActionFailure("a")

    composeTestRule.onNodeWithText(RETRY).performClick()

    composeTestRule.runOnIdle {
      assertEquals(1, shown)
      assertEquals(listOf("a"), retried)
    }
    composeTestRule.onNodeWithText("Could not save a").assertDoesNotExist()
  }

  @Test
  fun dismissed_reportsItShownWithoutRetrying() {
    setContent()
    failure = ActionFailure("a")
    composeTestRule.onNodeWithText("Could not save a").assertIsDisplayed()

    composeTestRule.runOnIdle { hostState.currentSnackbarData?.dismiss() }

    composeTestRule.runOnIdle {
      assertEquals(1, shown)
      assertTrue(retried.isEmpty())
    }
  }

  @Test
  fun withoutRetry_showsNoAction() {
    setContent(withRetry = false)

    failure = ActionFailure("a")

    composeTestRule.onNodeWithText("Could not save a").assertIsDisplayed()
    composeTestRule.onAllNodesWithText(RETRY).assertCountEquals(0)
  }

  @Test
  fun notRetryable_showsNoAction() {
    setContent()

    failure = ActionFailure("a", retryable = false)

    composeTestRule.onNodeWithText("Could not save a").assertIsDisplayed()
    composeTestRule.onAllNodesWithText(RETRY).assertCountEquals(0)
  }

  @Test
  fun failureForgotten_dismissesTheSnackbarWithoutRetrying() {
    // E.g. a reload made the action impossible while its Snackbar was shown.
    setContent()
    failure = ActionFailure("a")
    composeTestRule.onNodeWithText(RETRY).assertIsDisplayed()

    failure = null

    composeTestRule.onNodeWithText("Could not save a").assertDoesNotExist()
    composeTestRule.runOnIdle { assertTrue(retried.isEmpty()) }
  }

  @Test
  fun newFailure_replacesTheSnackbarShown() {
    setContent()
    failure = ActionFailure("a")
    composeTestRule.onNodeWithText("Could not save a").assertIsDisplayed()

    failure = ActionFailure("b")

    composeTestRule.onNodeWithText("Could not save b").assertIsDisplayed()
    composeTestRule.onAllNodesWithText("Could not save a").assertCountEquals(0)
  }

  @Test
  fun sameFailureAgain_afterItWasShown_isShownAgain() {
    setContent()
    failure = ActionFailure("a")
    composeTestRule.onNodeWithText(RETRY).performClick()
    composeTestRule.runOnIdle { assertEquals(1, shown) }

    failure = ActionFailure("a")

    composeTestRule.onNodeWithText("Could not save a").assertIsDisplayed()
  }

  @Test
  fun retry_failingAgainAtOnce_showsTheSnackbarAgain() {
    // The action fails again before the next frame, so the screen never sees the null.
    setContent(
        onRetry = {
          retried += it
          failure = ActionFailure(it)
        }
    )
    failure = ActionFailure("a")

    composeTestRule.onNodeWithText(RETRY).performClick()

    composeTestRule.onNodeWithText("Could not save a").assertIsDisplayed()
    composeTestRule.runOnIdle {
      assertEquals(1, shown)
      assertEquals(listOf("a"), retried)
    }
  }

  @Test
  fun timeout_reportsItShownWithoutRetrying() {
    setContent(withRetry = false)
    failure = ActionFailure("a")
    composeTestRule.onNodeWithText("Could not save a").assertIsDisplayed()

    composeTestRule.mainClock.advanceTimeBy(SHORT_DURATION_MILLIS)

    composeTestRule.onNodeWithText("Could not save a").assertDoesNotExist()
    composeTestRule.runOnIdle {
      assertEquals(1, shown)
      assertTrue(retried.isEmpty())
    }
  }

  private companion object {
    const val RETRY = "Retry"
    /** More than a short Snackbar's 4 seconds, its exit animation included. */
    const val SHORT_DURATION_MILLIS = 5_000L
  }
}
