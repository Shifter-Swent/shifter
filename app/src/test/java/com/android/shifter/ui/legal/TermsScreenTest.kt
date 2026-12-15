// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.legal

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.authentication.AuthUser
import com.swent.shifter.model.authentication.FakeAuthRepository
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TermsScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val auth = FakeAuthRepository(AuthUser(uid = "uid-1", email = null, displayName = "Ada"))
  private val opened = mutableListOf<String>()
  private var acceptedCalls = 0

  /**
   * Shows the terms, where opening a page throws [openFailure] when given, as without a browser.
   */
  private fun showTerms(hasProfile: Boolean, openFailure: Exception? = null) {
    val viewModel = TermsViewModel(auth, FakeUserRepository(), hasProfile)
    val uriHandler =
        object : UriHandler {
          override fun openUri(uri: String) {
            openFailure?.let { throw it }
            opened += uri
          }
        }
    composeTestRule.setContent {
      ShifterTheme {
        CompositionLocalProvider(LocalUriHandler provides uriHandler) {
          TermsScreen(viewModel, onAccepted = { acceptedCalls++ })
        }
      }
    }
  }

  @Test
  fun display_showsTheTitleBothTextsAndTheActions() {
    showTerms(hasProfile = false)

    composeTestRule.onNodeWithText("Before you start").assertIsDisplayed()
    composeTestRule.onNodeWithText("Privacy policy").assertIsDisplayed()
    composeTestRule.onNodeWithText("Terms of use").assertIsDisplayed()
    composeTestRule.onNodeWithText("If they change, you’ll be asked again.").assertIsDisplayed()
    composeTestRule.onNodeWithTag(TermsScreenTestTags.ACCEPT).assertIsDisplayed()
    composeTestRule.onNodeWithTag(TermsScreenTestTags.SIGN_OUT).assertIsDisplayed()
  }

  @Test
  fun title_isAHeading() {
    showTerms(hasProfile = false)

    composeTestRule.onNodeWithText("Before you start").assert(isHeading())
  }

  @Test
  fun withAProfile_saysTheTermsHaveChanged() {
    showTerms(hasProfile = true)

    composeTestRule.onNodeWithText("Our terms have changed").assert(isHeading())
    composeTestRule.onNodeWithText("Before you start").assertDoesNotExist()
  }

  @Test
  fun eachRow_opensItsOwnText() {
    showTerms(hasProfile = false)

    composeTestRule
        .onNodeWithTag(TermsScreenTestTags.PRIVACY_POLICY)
        .performScrollTo()
        .performClick()
    composeTestRule.onNodeWithTag(TermsScreenTestTags.TERMS_OF_USE).performScrollTo().performClick()

    assertEquals(listOf(LegalPage.PRIVACY_POLICY.url, LegalPage.TERMS_OF_USE.url), opened)
  }

  @Test
  fun open_whenNoAppCanOpenThePage_showsTheSnackbar() {
    showTerms(hasProfile = false, openFailure = IllegalArgumentException("no browser"))

    composeTestRule.onNodeWithTag(TermsScreenTestTags.TERMS_OF_USE).performScrollTo().performClick()

    // In the Snackbar of the screen, which keeps the texts and both actions.
    composeTestRule.onNodeWithText("No app on this phone can open the page.").assertIsDisplayed()
    composeTestRule.onNodeWithTag(TermsScreenTestTags.ACCEPT).assertIsDisplayed()
  }

  @Test
  fun accept_goesOnOnce() {
    showTerms(hasProfile = false)

    composeTestRule.onNodeWithTag(TermsScreenTestTags.ACCEPT).performClick()
    composeTestRule.waitForIdle()

    assertEquals(1, acceptedCalls)
    // Both actions are off while the screen leaves, so nothing happens twice.
    composeTestRule.onNodeWithTag(TermsScreenTestTags.ACCEPT).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(TermsScreenTestTags.SIGN_OUT).assertIsNotEnabled()
  }

  @Test
  fun signOut_endsTheSessionWithoutGoingOn() {
    showTerms(hasProfile = false)

    composeTestRule.onNodeWithTag(TermsScreenTestTags.SIGN_OUT).performClick()
    composeTestRule.waitForIdle()

    assertEquals(1, auth.signOutCalls)
    assertEquals(0, acceptedCalls)
  }
}
