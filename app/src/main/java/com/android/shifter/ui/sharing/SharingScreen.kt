// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.sharing

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.ui.components.ErrorMessage
import com.swent.shifter.ui.components.JOIN_CODE_PLACEHOLDER
import com.swent.shifter.ui.components.JoinCodeCard
import com.swent.shifter.ui.components.JoinCodeCardSize
import com.swent.shifter.ui.components.JoinCodeCardTestTags
import com.swent.shifter.ui.components.JoinCodeUnavailableCard
import com.swent.shifter.ui.components.QrCodeImage
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.rememberCopyJoinCode
import com.swent.shifter.ui.event.EventCreatedError
import com.swent.shifter.ui.event.EventCreatedUiState
import com.swent.shifter.ui.event.EventCreatedViewModel
import com.swent.shifter.ui.theme.shifter_qrLight
import java.io.IOException
import kotlinx.coroutines.launch

object SharingScreenTestTags {
  const val SCREEN = "SharingScreen"
  const val QR_CODE = "SharingQrCode"
  const val LOADING_INDICATOR = "SharingLoadingIndicator"
  const val LOAD_ERROR = "SharingLoadError"
  const val JOIN_CODE = JoinCodeCardTestTags.CODE
  const val COPY_BUTTON = JoinCodeCardTestTags.COPY_BUTTON
  const val UNAVAILABLE = JoinCodeCardTestTags.UNAVAILABLE
  const val RETRY_BUTTON = JoinCodeCardTestTags.RETRY_BUTTON
  const val SHARE_BUTTON = "SharingShareCodeButton"
  const val EXPORT_BUTTON = "SharingExportQrButton"
  const val SNACKBAR = "SharingSnackbar"
}

/**
 * The Sharing tab of the organizer's event: its QR code, its join code to copy, and the buttons to
 * share them, so volunteers can join at any time, not only right after the event was created.
 *
 * @param sharer sends the code to another app when the organizer taps Share, and its QR code as an
 *   image when they tap Export.
 */
@Composable
fun SharingScreen(viewModel: EventCreatedViewModel, sharer: EventSharer) {
  val state by viewModel.uiState.collectAsState()
  SharingContent(
      state = state,
      onShare = sharer::share,
      onExport = sharer::shareImage,
      onRetry = viewModel::retry,
  )
}

/**
 * Stateless content of [SharingScreen]: renders [state] and reports every interaction. The copy of
 * the code is done here, as it concerns the clipboard and no ViewModel.
 *
 * @param onShare called with the event's name and its code when the organizer taps Share.
 * @param onExport called with the same when they tap Export, to send the QR code as an image; an
 *   [IOException] it throws is reported in a snackbar. Export stays disabled until it returns.
 */
@Composable
fun SharingContent(
    state: EventCreatedUiState,
    onShare: (eventTitle: String, joinCode: String) -> Unit,
    onExport: suspend (eventTitle: String, joinCode: String) -> Unit,
    onRetry: () -> Unit,
) {
  val snackbarHostState = remember { SnackbarHostState() }
  val copyJoinCode = rememberCopyJoinCode(snackbarHostState)
  val scope = rememberCoroutineScope()
  val exportFailed = stringResource(R.string.sharing_export_failed)
  // Set before the launch, so a second tap in the same frame finds it: two exports would write the
  // same file at once and could share a cut image.
  var exporting by remember { mutableStateOf(false) }
  val export = {
    exporting = true
    scope.launch {
      val failed =
          try {
            onExport(state.eventTitle, state.joinCode)
            false
          } catch (_: IOException) {
            true
          } finally {
            // Before the snackbar, which suspends until it is gone.
            exporting = false
          }
      if (failed) {
        snackbarHostState.currentSnackbarData?.dismiss()
        snackbarHostState.showSnackbar(exportFailed)
      }
    }
  }
  val ready = !state.isLoading && state.error == null
  BoxWithConstraints(Modifier.fillMaxSize().testTag(SharingScreenTestTags.SCREEN)) {
    Column(
        // At least as tall as the page, so the buttons sit at its bottom, yet scrolls on a short
        // screen rather than hiding them.
        modifier =
            Modifier.verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(horizontal = 16.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        QrCodeSquare(state, ready)
        Text(
            text = stringResource(R.string.sharing_hint),
            style = MaterialTheme.typography.bodySmall,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        when {
          state.isLoading ->
              JoinCodeCard(
                  joinCode = JOIN_CODE_PLACEHOLDER,
                  onCopy = {},
                  size = JoinCodeCardSize.Compact,
                  copyEnabled = false,
              )
          state.error == null ->
              JoinCodeCard(
                  joinCode = state.joinCode,
                  onCopy = { copyJoinCode(state.joinCode) },
                  size = JoinCodeCardSize.Compact,
              )
          // Only a connection problem can be fixed by trying again; any other error shows no card,
          // only the message below saying why.
          state.error == EventCreatedError.OFFLINE -> JoinCodeUnavailableCard(onRetry)
        }
        // The shared message of a failed load (#1195). It never offers Retry of its own: offline,
        // the card above already does, so the screen has one; otherwise trying again cannot help.
        state.error?.let { error ->
          ErrorMessage(
              message = stringResource(error.message),
              testTag = SharingScreenTestTags.LOAD_ERROR,
              modifier = Modifier.fillMaxWidth(),
          )
        }
      }
      Column(modifier = Modifier.padding(top = 16.dp)) {
        // Above the buttons, as in the Figma, so "Code copied" never covers them.
        SnackbarHost(
            snackbarHostState,
            modifier = Modifier.testTag(SharingScreenTestTags.SNACKBAR),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
              onClick = { onShare(state.eventTitle, state.joinCode) },
              enabled = ready,
              shape = MaterialTheme.shapes.medium,
              modifier =
                  Modifier.fillMaxWidth().height(48.dp).testTag(SharingScreenTestTags.SHARE_BUTTON),
          ) {
            ButtonLabel(Icons.Outlined.Share, R.string.sharing_share_code)
          }
          FilledTonalButton(
              onClick = { export() },
              enabled = ready && !exporting,
              shape = MaterialTheme.shapes.medium,
              colors =
                  ButtonDefaults.filledTonalButtonColors(
                      containerColor = MaterialTheme.colorScheme.surfaceContainer
                  ),
              modifier =
                  Modifier.fillMaxWidth()
                      .height(48.dp)
                      .testTag(SharingScreenTestTags.EXPORT_BUTTON),
          ) {
            ButtonLabel(Icons.Outlined.Image, R.string.sharing_export_qr)
          }
        }
      }
    }
  }
}

/**
 * The QR code on a light square, which scanners need whatever the theme. The square keeps its size
 * while the code loads or cannot be read, so nothing below it moves.
 */
@Composable
private fun QrCodeSquare(state: EventCreatedUiState, ready: Boolean) {
  Box(
      modifier =
          Modifier.size(272.dp)
              .clip(MaterialTheme.shapes.large)
              .background(shifter_qrLight)
              .padding(16.dp),
      contentAlignment = Alignment.Center,
  ) {
    when {
      // QrCodeImage cannot draw an empty code, which an event has until the backend assigns one.
      ready && state.joinCode.isNotEmpty() ->
          QrCodeImage(
              state.joinCode,
              Modifier.fillMaxSize().testTag(SharingScreenTestTags.QR_CODE),
          )
      state.isLoading ->
          ShifterLoadingIndicator(
              modifier = Modifier.testTag(SharingScreenTestTags.LOADING_INDICATOR)
          )
    }
  }
}

@Composable
private fun ButtonLabel(icon: ImageVector, @StringRes text: Int) {
  Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
  Text(
      text = stringResource(text),
      style = MaterialTheme.typography.labelLarge,
      fontWeight = FontWeight.SemiBold,
      modifier = Modifier.padding(start = 8.dp),
  )
}

/** Why the code cannot be shown, in words the organizer can act on. */
@get:StringRes
private val EventCreatedError.message: Int
  get() =
      when (this) {
        EventCreatedError.OFFLINE -> R.string.event_created_error_offline
        EventCreatedError.NOT_FOUND -> R.string.sharing_error_not_found
        EventCreatedError.UNEXPECTED -> R.string.event_created_error_unexpected
      }
