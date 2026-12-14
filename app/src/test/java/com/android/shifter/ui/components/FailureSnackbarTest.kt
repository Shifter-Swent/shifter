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
  private var failure by mutableStateOf<String?>(null)
  private var shown = 0
  private val retried = mutableListOf<String>()

  /** The failure kept as a ViewModel would: [failure] until the screen reports it shown. */
  private fun setContent(withRetry: Boolean = true) {
    composeTestRule.setContent {
      ShifterTheme {
        FailureSnackbar(
            failure = failure,
            message = "Could not save $failure",
            hostState = hostState,
            onShown = {
              shown++
              failure = null
            },
            onRetry = if (withRetry) ({ retried += it }) else null,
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

    failure = "a"

    composeTestRule.onNodeWithText("Could not save a").assertIsDisplayed()
    composeTestRule.onNodeWithText(RETRY).assertIsDisplayed()
    composeTestRule.runOnIdle { assertEquals(0, shown) }
  }

  @Test
  fun retry_reportsItShownThenRunsTheActionWithTheFailure() {
    setContent()
    failure = "a"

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
    failure = "a"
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

    failure = "a"

    composeTestRule.onNodeWithText("Could not save a").assertIsDisplayed()
    composeTestRule.onAllNodesWithText(RETRY).assertCountEquals(0)
  }

  @Test
  fun newFailure_replacesTheSnackbarShown() {
    setContent()
    failure = "a"
    composeTestRule.onNodeWithText("Could not save a").assertIsDisplayed()

    failure = "b"

    composeTestRule.onNodeWithText("Could not save b").assertIsDisplayed()
    composeTestRule.onAllNodesWithText("Could not save a").assertCountEquals(0)
  }

  @Test
  fun sameFailureAgain_afterItWasShown_isShownAgain() {
    setContent()
    failure = "a"
    composeTestRule.onNodeWithText(RETRY).performClick()
    composeTestRule.runOnIdle { assertEquals(1, shown) }

    failure = "a"

    composeTestRule.onNodeWithText("Could not save a").assertIsDisplayed()
  }

  private companion object {
    const val RETRY = "Retry"
  }
}
