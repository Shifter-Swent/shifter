// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.scan

import android.Manifest
import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.swent.shifter.model.scan.ScanError
import com.swent.shifter.ui.permission.hasPermission
import com.swent.shifter.ui.permission.openAppSettings

/**
 * Shows [camera] once the camera can be used, and a [ScanFallback] that leads to the typed code
 * otherwise. It works like `LocationPermissionGate`: it asks for the permission when it opens,
 * reads it again after the dialog and each time the screen resumes, so a permission granted in the
 * settings brings the camera back.
 *
 * Once the scanner reports an [error], the gate keeps the fallback until it leaves: the error goes
 * back to null when the preview leaves, which would otherwise bring the camera back and fail again.
 *
 * @param error the scanner's `QrScanner.error`, collected by the screen.
 * @param onEnterCode goes back to the typed code.
 * @param overlay drawn over what the gate shows, e.g. a top bar, told whether the camera is shown.
 * @param camera the camera preview, e.g. `QrScanner.Preview`.
 */
@Composable
fun CameraGate(
    error: ScanError?,
    onEnterCode: () -> Unit,
    modifier: Modifier = Modifier,
    overlay: @Composable (cameraShown: Boolean) -> Unit = {},
    camera: @Composable () -> Unit,
) {
  val context = LocalContext.current
  val activity = LocalActivity.current
  var granted by remember { mutableStateOf(context.hasPermission(Manifest.permission.CAMERA)) }
  // Kept in a state, read with the permission: a refusal for good only turns the rationale off,
  // which nothing else would recompose the gate for (#868).
  var rationale by remember(activity) { mutableStateOf(activity.cameraRationale()) }
  fun readPermission() {
    granted = context.hasPermission(Manifest.permission.CAMERA)
    rationale = activity.cameraRationale()
  }
  var requested by rememberSaveable { mutableStateOf(false) }
  val launcher =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        requested = true
        readPermission()
      }
  LifecycleResumeEffect(Unit) {
    readPermission()
    onPauseOrDispose {}
  }
  LaunchedEffect(Unit) { if (!granted && !requested) launcher.launch(Manifest.permission.CAMERA) }

  var cameraFailed by remember { mutableStateOf(false) }
  LaunchedEffect(error) { if (error != null) cameraFailed = true }
  val access =
      cameraAccess(granted = granted, requested = requested, shouldShowRationale = rationale)
  val cameraShown = access == CameraAccess.GRANTED && !cameraFailed && error == null
  Box(modifier.fillMaxSize()) {
    when {
      // The system dialog is open: nothing to show yet, and no fallback that flashes.
      access == CameraAccess.NOT_REQUESTED ->
          Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
      access != CameraAccess.GRANTED ->
          ScanFallback(
              reason = ScanFallbackReason.PERMISSION_REFUSED,
              onEnterCode = onEnterCode,
              onAllowCamera = {
                if (access == CameraAccess.DENIED) launcher.launch(Manifest.permission.CAMERA)
                else context.openAppSettings()
              },
          )
      !cameraShown ->
          ScanFallback(
              reason = ScanFallbackReason.CAMERA_ERROR,
              onEnterCode = onEnterCode,
              onAllowCamera = {},
          )
      else -> Box(Modifier.fillMaxSize()) { camera() }
    }
    overlay(cameraShown)
  }
}

/**
 * Whether Android would still show the camera's permission dialog with a rationale; false without
 * an activity.
 */
private fun Activity?.cameraRationale() =
    this != null &&
        ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.CAMERA)
