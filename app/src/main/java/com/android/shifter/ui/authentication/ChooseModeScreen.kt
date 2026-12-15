// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.authentication

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.ui.components.FailureSnackbar
import com.swent.shifter.ui.components.ShifterLoadingIndicator

object ChooseModeTestTags {
  const val SCREEN = "chooseModeScreen"
  const val TITLE = "chooseModeTitle"
  const val VOLUNTEER = "chooseModeVolunteer"
  const val ORGANIZER = "chooseModeOrganizer"
  const val SAVING = "chooseModeSaving"
  const val CONFIRM_DIALOG = "chooseModeConfirmDialog"
  const val CONFIRM = "chooseModeConfirm"
  const val CANCEL = "chooseModeCancel"
}

/**
 * Asks a new user whether they are a Volunteer or an Organizer and to confirm it, then
 * [onModeChosen] enters the mode saved on the profile [viewModel] creates.
 *
 * A profile that could not be created is said in the screen's Snackbar, whose Retry saves the mode
 * already confirmed again, without asking. The user stays here, signed in, and may pick another
 * mode instead. A refusal has no Retry: the user is signed out once it is said, back to sign-in.
 */
@Composable
fun ChooseModeScreen(
    viewModel: ChooseModeViewModel,
    onModeChosen: (UserMode) -> Unit,
    onDeleting: () -> Unit = {},
) {
  val colors = MaterialTheme.colorScheme
  val uiState by viewModel.uiState.collectAsState()
  val snackbarHostState = remember { SnackbarHostState() }

  LaunchedEffect(uiState.entered) {
    uiState.entered?.let { mode ->
      onModeChosen(mode)
      viewModel.onEnteredHandled()
    }
  }
  LaunchedEffect(uiState.deleting) { if (uiState.deleting) onDeleting() }
  FailureSnackbar(
      failure = uiState.saveFailure,
      message =
          stringResource(
              if (uiState.saveFailure?.retryable == false) R.string.choose_mode_error_refused
              else R.string.choose_mode_error_profile
          ),
      hostState = snackbarHostState,
      onShown = viewModel::onErrorShown,
      onRetry = viewModel::save,
  )

  Scaffold(
      containerColor = colors.background,
      // Clear of the keyboard and the cutouts too, not only of the system bars.
      contentWindowInsets = WindowInsets.safeDrawing,
      snackbarHost = { SnackbarHost(snackbarHostState) },
  ) { padding ->
    Column(
        modifier =
            Modifier.fillMaxSize()
                .padding(padding)
                .padding(horizontal = 43.dp)
                .testTag(ChooseModeTestTags.SCREEN),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
      Text(
          text = stringResource(R.string.choose_mode_title),
          color = colors.onBackground,
          fontSize = 28.sp,
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center,
          modifier = Modifier.testTag(ChooseModeTestTags.TITLE),
      )
      Spacer(modifier = Modifier.height(12.dp))
      Text(
          text = stringResource(R.string.choose_mode_explanation),
          color = colors.secondary,
          fontSize = 14.sp,
          lineHeight = 22.sp,
          textAlign = TextAlign.Center,
      )
      Spacer(modifier = Modifier.height(32.dp))

      if (uiState.saving) {
        ShifterLoadingIndicator(modifier = Modifier.testTag(ChooseModeTestTags.SAVING))
      } else {
        Button(
            onClick = { viewModel.select(UserMode.VOLUNTEER) },
            modifier = Modifier.fillMaxWidth().height(58.dp).testTag(ChooseModeTestTags.VOLUNTEER),
            shape = RoundedCornerShape(18.dp),
        ) {
          Text(stringResource(R.string.choose_mode_volunteer), fontSize = 16.sp)
        }
        Spacer(modifier = Modifier.height(16.dp))
        OutlinedButton(
            onClick = { viewModel.select(UserMode.ORGANIZER) },
            modifier = Modifier.fillMaxWidth().height(58.dp).testTag(ChooseModeTestTags.ORGANIZER),
            shape = RoundedCornerShape(18.dp),
        ) {
          Text(stringResource(R.string.choose_mode_organizer), fontSize = 16.sp)
        }
      }
    }
  }

  uiState.confirming?.let { mode ->
    ModeConfirmationDialog(mode, onConfirm = viewModel::confirm, onDismiss = viewModel::cancel)
  }
}
