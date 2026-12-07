// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.location

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.swent.shifter.model.location.LocationStatus
import com.swent.shifter.ui.permission.hasPermission
import com.swent.shifter.ui.permission.openAppSettings

/**
 * Asks for the precise location permission and shows a [LocationPermissionCard] until [status] is
 * [LocationStatus.GRANTED]. The screen's ViewModel gives the provider's [status] and forwards
 * [onRefreshStatus] to it, so this composable never touches the model.
 *
 * @param onRefreshStatus called after the permission dialog and each time the screen resumes, so a
 *   change made in the settings is seen when the user comes back.
 * @param reason what the location is for, which the card's messages explain.
 * @param compact shows the smaller card, for a screen where it goes over other content.
 */
@Composable
fun LocationPermissionGate(
    status: LocationStatus,
    onRefreshStatus: () -> Unit,
    modifier: Modifier = Modifier,
    reason: LocationReason = LocationReason.CHECK_IN,
    compact: Boolean = false,
) {
  val context = LocalContext.current
  val activity = LocalActivity.current
  val currentOnRefreshStatus by rememberUpdatedState(onRefreshStatus)
  var requested by rememberSaveable { mutableStateOf(false) }
  // Read again after the dialog and on each resume: granting the approximate location in the
  // settings leaves the status denied, and refusing for good only turns the rationale off, so
  // nothing else would show the change (#750).
  var approximateGranted by remember { mutableStateOf(context.hasApproximateLocation()) }
  var rationale by remember(activity) { mutableStateOf(activity.preciseRationale()) }
  fun readPermissions() {
    approximateGranted = context.hasApproximateLocation()
    rationale = activity.preciseRationale()
    currentOnRefreshStatus()
  }
  // Whether the dialog was shown with only the approximate location granted: the card tries it
  // once before sending the user to the settings, as Android does not say whether it still shows.
  // Saved, so a recomposition or a rotation while the dialog is open keeps what it was asked for.
  var askingForPrecise by rememberSaveable { mutableStateOf(false) }
  var preciseRequested by rememberSaveable { mutableStateOf(false) }
  val launcher =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        requested = true
        // Set once answered, so the card does not offer the settings while the dialog is open.
        preciseRequested = preciseRequested || askingForPrecise
        readPermissions()
      }
  LifecycleResumeEffect(Unit) {
    readPermissions()
    onPauseOrDispose {}
  }

  val access =
      locationAccess(
          status = status,
          requested = requested,
          shouldShowRationale = rationale,
          approximateGranted = approximateGranted,
          preciseRequested = preciseRequested,
      )
  LocationPermissionCard(
      access = access,
      // Android 12+ ignores a request for the precise location without the approximate one.
      onRequest = {
        askingForPrecise = approximateGranted
        launcher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            )
        )
      },
      onOpenAppSettings = { context.openAppSettings() },
      onOpenLocationSettings = {
        // Some custom ROMs have no location settings screen: the app settings still help.
        try {
          context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        } catch (_: ActivityNotFoundException) {
          context.openAppSettings()
        }
      },
      modifier = modifier,
      reason = reason,
      compact = compact,
  )
}

internal fun Context.hasApproximateLocation() =
    hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)

/** Whether the approximate location is granted but not the precise one (#850). */
internal fun Context.hasOnlyApproximateLocation() =
    hasApproximateLocation() && !hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)

/** Whether Android would still show the dialog for the precise location; false without activity. */
private fun Activity?.preciseRationale() =
    this != null &&
        ActivityCompat.shouldShowRequestPermissionRationale(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION,
        )
