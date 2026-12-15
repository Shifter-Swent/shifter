// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.legal

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.shifter.R
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LegalPageRowTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  /** The links the row asked to open, or [failure] thrown, as when no app can open them. */
  private class RecordingUriHandler(val failure: Exception? = null) : UriHandler {
    val opened = mutableListOf<String>()

    override fun openUri(uri: String) {
      failure?.let { throw it }
      opened += uri
    }
  }

  /** The Snackbar of the screen the row is on, as a `Scaffold` would show it. */
  private val hostState = SnackbarHostState()

  private fun showRow(page: LegalPage, uriHandler: UriHandler) {
    composeTestRule.setContent {
      ShifterTheme {
        CompositionLocalProvider(LocalUriHandler provides uriHandler) {
          Column {
            LegalPageRow(page, hostState, modifier = Modifier.testTag(ROW))
            SnackbarHost(hostState)
          }
        }
      }
    }
  }

  @Test
  fun display_showsTheTitleTheSummaryAndTheClickLabel() {
    showRow(LegalPage.TERMS_OF_USE, RecordingUriHandler())

    composeTestRule
        .onNodeWithText(context.getString(R.string.legal_terms_of_use))
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithText(context.getString(R.string.legal_terms_of_use_summary))
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(ROW)
        .assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button) and
                SemanticsMatcher("opens in the browser") {
                  it.config.getOrNull(SemanticsActions.OnClick)?.label ==
                      context.getString(R.string.legal_opens_in_browser)
                }
        )
  }

  @Test
  fun aTap_opensThePageInTheBrowser() {
    val uriHandler = RecordingUriHandler()
    showRow(LegalPage.PRIVACY_POLICY, uriHandler)

    composeTestRule.onNodeWithTag(ROW).performClick()

    assertEquals(listOf("https://shifter-swent.github.io/shifter/privacy.html"), uriHandler.opened)
  }

  /** The URLs are those the Pages workflow publishes `site/` at: a typo would open a 404. */
  @Test
  fun eachPage_opensItsPublishedUrl() {
    assertEquals(
        "https://shifter-swent.github.io/shifter/privacy.html",
        LegalPage.PRIVACY_POLICY.url,
    )
    assertEquals("https://shifter-swent.github.io/shifter/terms.html", LegalPage.TERMS_OF_USE.url)
  }

  @Test
  fun open_whenNoAppCanOpenThePage_showsTheSnackbar() {
    showRow(LegalPage.TERMS_OF_USE, RecordingUriHandler(IllegalArgumentException("no browser")))

    composeTestRule.onNodeWithTag(ROW).performClick()

    // Said instead of crashing, without Retry: tapping again would fail the same way.
    composeTestRule
        .onNodeWithText(context.getString(R.string.legal_cannot_open))
        .assertIsDisplayed()
    composeTestRule.onAllNodesWithText(context.getString(R.string.retry)).assertCountEquals(0)
  }

  @Test
  fun open_whenTheDeviceForbidsIt_showsTheSnackbar() {
    showRow(LegalPage.PRIVACY_POLICY, RecordingUriHandler(SecurityException("blocked by policy")))

    composeTestRule.onNodeWithTag(ROW).performClick()

    composeTestRule
        .onNodeWithText(context.getString(R.string.legal_cannot_open))
        .assertIsDisplayed()
  }

  @Test
  fun open_failingTwice_showsOneSnackbar() {
    showRow(LegalPage.TERMS_OF_USE, RecordingUriHandler(IllegalArgumentException("no browser")))

    composeTestRule.onNodeWithTag(ROW).performClick()
    composeTestRule.onNodeWithTag(ROW).performClick()

    // One at a time: the second replaces the first rather than queuing behind it.
    composeTestRule
        .onAllNodesWithText(context.getString(R.string.legal_cannot_open))
        .assertCountEquals(1)
  }

  private companion object {
    const val ROW = "row"
  }
}
