// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.swent.shifter.R
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import kotlinx.coroutines.delay

object FinishDeletionTestTags {
  const val SCREEN = "FinishDeletionScreen"
  const val EXPLANATION = "FinishDeletionExplanation"
  const val SLOW = "FinishDeletionSlow"
  const val RESUME = "FinishDeletionResume"
  const val SIGN_OUT = "FinishDeletionSignOut"
}

private const val SLOW_MILLIS = 10_000L // Before the screen says the app may be closed.

/**
 * The only screen an account whose deletion started can reach: it finishes the deletion, or signs
 * out, and never opens the app. An organizer who still owns events has the association delete them
 * first, and finishes here once they are gone.
 */
@Composable
fun FinishDeletionRoute(
    viewModel: AccountDeletionViewModel,
    onFinished: () -> Unit,
    onAccountKept: () -> Unit,
    credentialManager: CredentialManager = CredentialManager.create(LocalContext.current),
) {
  val context = LocalContext.current
  val state by viewModel.state.collectAsState()

  LaunchedEffect(state) {
    when (val current = state) {
      is AccountDeletionState.Finished -> onFinished()
      // The server says nothing was written, so the account is whole and may be used again.
      is AccountDeletionState.Failed -> onAccountKept()
      is AccountDeletionState.OwnsEvents -> if (!current.mustFinish) onAccountKept()
      else -> Unit
    }
  }

  FinishDeletionScreen(
      state = state,
      onResume = { viewModel.resume(context, credentialManager) },
      onSignOut = viewModel::signOut,
  )
}

@Composable
fun FinishDeletionScreen(
    state: AccountDeletionState,
    onResume: () -> Unit,
    onSignOut: () -> Unit,
) {
  Column(
      modifier =
          Modifier.fillMaxSize()
              .background(MaterialTheme.colorScheme.background)
              .testTag(FinishDeletionTestTags.SCREEN)
              .safeDrawingPadding()
              .padding(24.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
        text = stringResource(R.string.finish_deletion_title),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(
        text = explanation(state),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.testTag(FinishDeletionTestTags.EXPLANATION),
    )
    if (state is AccountDeletionState.Running) {
      ShifterLoadingIndicator()
      // Running covers the server read and the picker too, which closing the app does stop, so
      // the message promises only what holds throughout: the deletion itself is never lost.
      val slow by
          produceState(false) {
            delay(SLOW_MILLIS)
            value = true
          }
      if (slow) {
        Text(
            stringResource(R.string.finish_deletion_slow),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag(FinishDeletionTestTags.SLOW),
        )
      }
    } else {
      // Offered to an organizer who still owns events too: once the association has deleted
      // them, this is the only way to finish.
      Button(onClick = onResume, modifier = Modifier.testTag(FinishDeletionTestTags.RESUME)) {
        Text(stringResource(R.string.finish_deletion_resume))
      }
    }
    TextButton(
        onClick = onSignOut,
        enabled = state !is AccountDeletionState.Running,
        modifier = Modifier.testTag(FinishDeletionTestTags.SIGN_OUT),
    ) {
      Text(stringResource(R.string.finish_deletion_sign_out))
    }
  }
}

@Composable
private fun explanation(state: AccountDeletionState): String =
    when (state) {
      is AccountDeletionState.OwnsEvents ->
          pluralStringResource(R.plurals.finish_deletion_owns_events, state.count, state.count)
      is AccountDeletionState.Running -> stringResource(R.string.finish_deletion_running)
      is AccountDeletionState.Unreachable -> stringResource(R.string.finish_deletion_unreachable)
      // Only one of the two opens the Google picker, so only it may promise the account.
      is AccountDeletionState.MustFinish ->
          stringResource(
              if (state.needsCredential) R.string.finish_deletion_explanation
              else R.string.finish_deletion_retry
          )
      else -> stringResource(R.string.finish_deletion_explanation)
    }
