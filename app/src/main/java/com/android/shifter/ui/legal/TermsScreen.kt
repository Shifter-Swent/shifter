// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.legal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.ui.theme.shifterColors

object TermsScreenTestTags {
  const val SCREEN = "termsScreen"
  const val PRIVACY_POLICY = "termsPrivacyPolicy"
  const val TERMS_OF_USE = "termsTermsOfUse"
  const val ACCEPT = "termsAccept"
  const val SIGN_OUT = "termsSignOut"
}

/**
 * Figma "Before you start", or "Our terms have changed" for a user who accepted an older version:
 * [onAccepted] goes on once the user accepts the terms.
 */
@Composable
fun TermsScreen(viewModel: TermsViewModel, onAccepted: () -> Unit) {
  val uiState by viewModel.uiState.collectAsState()
  LaunchedEffect(uiState.accepted) {
    if (uiState.accepted) {
      onAccepted()
      viewModel.onAcceptedHandled()
    }
  }
  TermsContent(
      updated = uiState.updated,
      leaving = uiState.leaving,
      onAccept = viewModel::accept,
      onSignOut = viewModel::signOut,
  )
}

/**
 * The texts to read, then "I accept" and "Sign out" at the bottom. The texts scroll, so the buttons
 * stay reachable in landscape and with a large font. The title says when the terms are [updated]. A
 * page that cannot be opened is said in the Snackbar of [snackbarHostState].
 */
@Composable
internal fun TermsContent(
    updated: Boolean,
    leaving: Boolean,
    onAccept: () -> Unit,
    onSignOut: () -> Unit,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
  val colors = MaterialTheme.colorScheme
  Scaffold(
      containerColor = colors.surface,
      // Clear of the keyboard and the cutouts too, not only of the system bars.
      contentWindowInsets = WindowInsets.safeDrawing,
      snackbarHost = { SnackbarHost(snackbarHostState) },
  ) { padding ->
    Column(modifier = Modifier.padding(padding).fillMaxSize().testTag(TermsScreenTestTags.SCREEN)) {
      Column(
          modifier =
              Modifier.weight(1f)
                  .verticalScroll(rememberScrollState())
                  .padding(start = 24.dp, end = 24.dp, top = 56.dp, bottom = 16.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        Box(
            modifier =
                Modifier.size(64.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
          Icon(
              imageVector = Icons.Filled.VerifiedUser,
              contentDescription = null,
              tint = colors.primary,
              modifier = Modifier.size(32.dp),
          )
        }
        Text(
            text =
                stringResource(if (updated) R.string.terms_title_updated else R.string.terms_title),
            color = colors.onSurface,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            // TalkBack users can jump to it, as to the title of a top bar.
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.terms_explanation),
            color = colors.onSurfaceVariant,
            fontSize = 15.sp,
            lineHeight = 18.sp,
        )
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(colors.surfaceContainer),
        ) {
          LegalPageRow(
              LegalPage.PRIVACY_POLICY,
              snackbarHostState = snackbarHostState,
              modifier = Modifier.testTag(TermsScreenTestTags.PRIVACY_POLICY),
          )
          HorizontalDivider(
              modifier = Modifier.padding(horizontal = 14.dp),
              color = colors.outlineVariant,
          )
          LegalPageRow(
              LegalPage.TERMS_OF_USE,
              snackbarHostState = snackbarHostState,
              modifier = Modifier.testTag(TermsScreenTestTags.TERMS_OF_USE),
          )
        }
        Text(
            text = stringResource(R.string.terms_asked_again),
            color = MaterialTheme.shifterColors.mutedText,
            fontSize = 12.sp,
        )
      }
      Column(
          modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Button(
            onClick = onAccept,
            enabled = !leaving,
            modifier = Modifier.fillMaxWidth().height(50.dp).testTag(TermsScreenTestTags.ACCEPT),
            shape = RoundedCornerShape(16.dp),
        ) {
          Text(
              stringResource(R.string.terms_accept),
              fontSize = 15.sp,
              fontWeight = FontWeight.SemiBold,
          )
        }
        TextButton(
            onClick = onSignOut,
            enabled = !leaving,
            modifier = Modifier.testTag(TermsScreenTestTags.SIGN_OUT),
        ) {
          Text(
              stringResource(R.string.terms_sign_out),
              color = MaterialTheme.shifterColors.mutedText,
              fontSize = 14.sp,
              fontWeight = FontWeight.SemiBold,
          )
        }
      }
    }
  }
}
