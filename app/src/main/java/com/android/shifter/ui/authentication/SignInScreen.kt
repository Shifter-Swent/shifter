// Based on Bootcamp authentication material.
// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>

package com.swent.shifter.ui.authentication

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import com.swent.shifter.R
import com.swent.shifter.model.user.UserMode

object SignInScreenTestTags {
  const val APP_NAME = "APP_NAME"
  const val LOGIN_BUTTON = "LOGIN_BUTTON"
  const val LOGIN_TITLE = "LOGIN_TITLE"
  const val LOADING_INDICATOR = "LOADING_INDICATOR"
}

/**
 * The only sign-in, for both modes. [onSignedIn] enters the mode saved on the profile,
 * [onTermsChanged] asks a profile that has not accepted the current terms to accept them before
 * entering its mode, and [onNewAccount] asks a user without a profile to accept the terms, then to
 * choose their mode.
 */
@Composable
fun SignInScreen(
    authViewModel: SignInViewModel,
    credentialManager: CredentialManager = CredentialManager.create(LocalContext.current),
    onSignedIn: (UserMode) -> Unit = {},
    onNewAccount: () -> Unit = {},
    onTermsChanged: (UserMode) -> Unit,
    onDeleting: () -> Unit = {},
) {
  val context = LocalContext.current
  val colors = MaterialTheme.colorScheme
  val uiState by authViewModel.uiState.collectAsState()

  // Show error message if login fails
  LaunchedEffect(uiState.error) {
    uiState.error?.let {
      Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
      authViewModel.clearError()
    }
  }

  // On a successful login, enter the saved mode, or ask for the current terms first, or for the
  // terms and the mode without a profile.
  LaunchedEffect(uiState.signedIn) {
    if (!uiState.signedIn) return@LaunchedEffect
    if (!uiState.deleting)
        Toast.makeText(context, R.string.sign_in_success, Toast.LENGTH_SHORT).show()
    val mode = uiState.signedInAs
    val termsChangedFor = uiState.termsChangedFor
    when {
      uiState.deleting -> onDeleting()
      mode != null -> onSignedIn(mode)
      termsChangedFor != null -> onTermsChanged(termsChangedFor)
      else -> onNewAccount()
    }
    authViewModel.onSignedInHandled()
  }

  Column(
      modifier =
          Modifier.fillMaxSize()
              .background(colors.background)
              .safeDrawingPadding()
              .padding(horizontal = 43.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
  ) {
    Text(
        text = stringResource(R.string.app_name),
        color = colors.onBackground,
        fontSize = 44.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.testTag(SignInScreenTestTags.APP_NAME),
    )
    Spacer(modifier = Modifier.height(32.dp))

    if (uiState.isLoading) {
      CircularProgressIndicator(
          modifier = Modifier.size(48.dp).testTag(SignInScreenTestTags.LOADING_INDICATOR),
          color = colors.primary,
      )
    } else {
      GoogleSignInButton(onSignIn = { authViewModel.signIn(context, credentialManager) })
    }

    Spacer(modifier = Modifier.height(18.dp))

    Text(
        text = stringResource(R.string.sign_in_intro),
        color = colors.secondary,
        fontSize = 14.sp,
        lineHeight = 22.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.testTag(SignInScreenTestTags.LOGIN_TITLE),
    )
  }
}

@Composable
fun GoogleSignInButton(onSignIn: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Button(
      onClick = onSignIn,
      modifier = Modifier.size(334.dp, 58.dp).testTag(SignInScreenTestTags.LOGIN_BUTTON),
      shape = RoundedCornerShape(18.dp),
      colors =
          ButtonDefaults.buttonColors(
              containerColor = colors.primary,
              contentColor = colors.onPrimary,
          ),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Image(
          painter = painterResource(R.drawable.google_icon),
          contentDescription = stringResource(R.string.sign_in_google_logo),
          modifier = Modifier.size(20.dp),
      )
      Spacer(modifier = Modifier.width(12.dp))
      Text(
          text = stringResource(R.string.sign_in_google_button),
          fontSize = 16.sp,
          fontWeight = FontWeight.SemiBold,
      )
    }
  }
}
