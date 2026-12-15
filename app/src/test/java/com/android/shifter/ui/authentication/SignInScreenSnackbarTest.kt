// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.authentication

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.credentials.Credential
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.authentication.AuthUser
import com.swent.shifter.model.authentication.FakeAuthRepository
import com.swent.shifter.model.user.FakeAccountLocalData
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.ui.theme.ShifterTheme
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowToast

/**
 * How [SignInScreen] says how a sign-in ended, with the account picker answering at once. The
 * sign-in itself is tested against the Auth emulator in `androidTest`.
 */
@RunWith(AndroidJUnit4::class)
class SignInScreenSnackbarTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val auth = FakeAuthRepository()
  private val credentialManager = mockk<CredentialManager>()
  private var newAccounts = 0

  init {
    // The picker returns an account at once; whether Firebase accepts it is up to [auth].
    val response = mockk<GetCredentialResponse>()
    every { response.credential } returns mockk<Credential>()
    coEvery { credentialManager.getCredential(any(), any<GetCredentialRequest>()) } returns response
  }

  private fun showSignIn() {
    val viewModel =
        SignInViewModel(auth, FakeUserRepository(), FakeAccountLocalData(), Dispatchers.Unconfined)
    composeTestRule.setContent {
      ShifterTheme {
        SignInScreen(
            authViewModel = viewModel,
            credentialManager = credentialManager,
            onNewAccount = { newAccounts++ },
            onTermsChanged = {},
        )
      }
    }
  }

  @Test
  fun signIn_whenItFails_showsTheSnackbar() {
    auth.signInResult = Result.failure(IllegalStateException("network down"))
    showSignIn()

    composeTestRule.onNodeWithTag(SignInScreenTestTags.LOGIN_BUTTON).performClick()

    // The resolved text, never the exception's, without Retry: the button is right there.
    composeTestRule.onNodeWithText(SIGN_IN_FAILED).assertIsDisplayed()
    composeTestRule.onAllNodesWithText("Retry").assertCountEquals(0)
    composeTestRule.onNodeWithTag(SignInScreenTestTags.LOGIN_BUTTON).assertIsDisplayed()
  }

  @Test
  fun signIn_whenItFailsTwice_showsTheSnackbarAgain() {
    auth.signInResult = Result.failure(IllegalStateException("network down"))
    showSignIn()
    composeTestRule.onNodeWithTag(SignInScreenTestTags.LOGIN_BUTTON).performClick()
    composeTestRule.onNodeWithText(SIGN_IN_FAILED).assertIsDisplayed()

    composeTestRule.onNodeWithTag(SignInScreenTestTags.LOGIN_BUTTON).performClick()

    // The same reason again is a new failure: said again, and only once on screen.
    composeTestRule.onAllNodesWithText(SIGN_IN_FAILED).assertCountEquals(1)
  }

  @Test
  fun signIn_whenItSucceeds_goesOnWithoutAMessage() {
    auth.signInResult = Result.success(AuthUser(uid = "uid-1", email = null, displayName = "Ada"))
    showSignIn()

    composeTestRule.onNodeWithTag(SignInScreenTestTags.LOGIN_BUTTON).performClick()
    composeTestRule.waitForIdle()

    // The next screen shows the user is in: no Toast nor Snackbar says it.
    assertEquals(1, newAccounts)
    composeTestRule.onAllNodesWithText("Signed in.").assertCountEquals(0)
    assertNull(ShadowToast.getTextOfLatestToast())
  }

  private companion object {
    const val SIGN_IN_FAILED = "Sign-in failed. Check your connection and try again."
  }
}
