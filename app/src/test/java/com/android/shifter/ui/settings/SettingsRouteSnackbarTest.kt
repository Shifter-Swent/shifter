// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.credentials.CredentialManager
import com.swent.shifter.ui.components.ActionFailure
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What Settings says in its Snackbar, other than a failed deletion (see SettingsRouteDeletionTest).
 */
@RunWith(RobolectricTestRunner::class)
class SettingsRouteSnackbarTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val settings = mockk<SettingsViewModel>(relaxed = true)
  private val deletion = mockk<AccountDeletionViewModel>(relaxed = true)
  private val uiState = MutableStateFlow(SettingsUiState())
  private val credentialManager = mockk<CredentialManager>(relaxed = true)
  private val deletionState = MutableStateFlow<AccountDeletionState>(AccountDeletionState.Idle)

  /** Fails to open any link, as a phone without a browser does. */
  private val noBrowser =
      object : UriHandler {
        override fun openUri(uri: String) {
          throw IllegalArgumentException("no browser")
        }
      }

  private val opensNothing =
      object : UriHandler {
        override fun openUri(uri: String) {
          // Settings is not left for a browser in these tests.
        }
      }

  init {
    every { settings.uiState } returns uiState
    every { deletion.state } returns deletionState
    // As the ViewModel does: the failure is forgotten once said.
    every { settings.onErrorShown() } answers
        {
          uiState.value = uiState.value.copy(signOutFailure = null)
        }
  }

  @Test
  fun signOut_whenItFails_showsTheSnackbar() {
    setRoute()

    uiState.value = SettingsUiState(signOutFailure = ActionFailure(Unit))

    composeTestRule.onNodeWithText(SIGN_OUT_FAILED).assertIsDisplayed()
    composeTestRule.onNodeWithText(RETRY).assertIsDisplayed()
    // Settings stays, to sign out again.
    composeTestRule.onNodeWithTag(SettingsScreenTestTags.SIGN_OUT_BUTTON).assertExists()
  }

  @Test
  fun retry_runsTheSignOutAgain() {
    setRoute()
    uiState.value = SettingsUiState(signOutFailure = ActionFailure(Unit))

    composeTestRule.onNodeWithText(RETRY).performClick()
    composeTestRule.waitForIdle()

    verifyOrder {
      settings.onErrorShown()
      settings.signOut(credentialManager)
    }
    composeTestRule.onNodeWithText(SIGN_OUT_FAILED).assertDoesNotExist()
  }

  @Test
  fun retry_whileLocationSharingIsSaved_doesNotSignOut() {
    setRoute()
    uiState.value =
        SettingsUiState(signOutFailure = ActionFailure(Unit), savingLocationSharing = true)

    composeTestRule.onNodeWithText(RETRY).performClick()
    composeTestRule.waitForIdle()

    // As the Sign out button, disabled meanwhile.
    verify(exactly = 0) { settings.signOut(any()) }
  }

  @Test
  fun retry_whileTheAccountIsDeleted_doesNotSignOut() {
    deletionState.value = AccountDeletionState.Running
    setRoute()
    uiState.value = SettingsUiState(signOutFailure = ActionFailure(Unit))

    composeTestRule.onNodeWithText(RETRY).performClick()
    composeTestRule.waitForIdle()

    verify(exactly = 0) { settings.signOut(any()) }
  }

  @Test
  fun signOut_whenItFailsTwice_showsTheSnackbarAgain() {
    setRoute()
    uiState.value = SettingsUiState(signOutFailure = ActionFailure(Unit))
    composeTestRule.onNodeWithText(RETRY).performClick()
    composeTestRule.waitForIdle()

    uiState.value = SettingsUiState(signOutFailure = ActionFailure(Unit))

    composeTestRule.onNodeWithText(SIGN_OUT_FAILED).assertIsDisplayed()
    verify(exactly = 1) { settings.onErrorShown() }
  }

  @Test
  fun open_whenNoAppCanOpenThePage_showsTheSnackbar() {
    setRoute(uriHandler = noBrowser)

    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.PRIVACY_POLICY)
        .performScrollTo()
        .performClick()

    composeTestRule.onNodeWithText(CANNOT_OPEN).assertIsDisplayed()
  }

  /** Shows Settings, whose links open through [uriHandler]; by default they open nowhere. */
  private fun setRoute(uriHandler: UriHandler = opensNothing) {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalUriHandler provides uriHandler) {
        SettingsRoute(
            onBack = {},
            onSignedOut = {},
            onModeChanged = {},
            onOpenBlockedPeople = {},
            onReplayTutorial = {},
            viewModel = settings,
            deletion = deletion,
            onDeletionStarted = {},
            credentialManager = credentialManager,
        )
      }
    }
  }

  private companion object {
    const val SIGN_OUT_FAILED = "Could not sign out"
    const val RETRY = "Retry"
    const val CANNOT_OPEN = "No app on this phone can open the page."
  }
}
