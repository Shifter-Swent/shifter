// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.legal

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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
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
import org.robolectric.shadows.ShadowToast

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

  private fun showRow(page: LegalPage, uriHandler: UriHandler) {
    composeTestRule.setContent {
      ShifterTheme {
        CompositionLocalProvider(LocalUriHandler provides uriHandler) {
          LegalPageRow(page, modifier = Modifier.testTag(ROW))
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
  fun aTapWithoutAnAppToOpenThePage_saysSoInsteadOfCrashing() {
    showRow(LegalPage.TERMS_OF_USE, RecordingUriHandler(IllegalArgumentException("no browser")))

    composeTestRule.onNodeWithTag(ROW).performClick()

    assertEquals(context.getString(R.string.legal_cannot_open), ShadowToast.getTextOfLatestToast())
  }

  @Test
  fun aTapOnARestrictedDevice_saysSoInsteadOfCrashing() {
    showRow(LegalPage.PRIVACY_POLICY, RecordingUriHandler(SecurityException("blocked by policy")))

    composeTestRule.onNodeWithTag(ROW).performClick()

    assertEquals(context.getString(R.string.legal_cannot_open), ShadowToast.getTextOfLatestToast())
  }

  private companion object {
    const val ROW = "row"
  }
}
