// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import com.swent.shifter.R
import com.swent.shifter.model.location.GeoPosition
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * The link of the walking route from where the user is to [destination], in Google Maps' universal
 * form: the Maps app opens it when installed, the browser otherwise (#879). The coordinates are
 * written with a dot whatever the phone's language, which a French locale would write with a comma.
 */
private fun directionsUrl(destination: GeoPosition): String =
    String.format(
        Locale.ROOT,
        "https://www.google.com/maps/dir/?api=1&destination=%.6f,%.6f&travelmode=walking",
        destination.latitude,
        destination.longitude,
    )

/**
 * What the Directions button of a mission's card does: opens the walking route to the mission in a
 * maps app, through [LocalUriHandler]. When no app can show it, or a device policy forbids opening
 * one, [snackbarHostState] says so rather than nothing happening.
 */
@Composable
fun rememberDirections(snackbarHostState: SnackbarHostState): (MissionPin) -> Unit {
  val uriHandler = LocalUriHandler.current
  val scope = rememberCoroutineScope()
  val cannotShowTheRoute = stringResource(R.string.map_card_directions_error)
  return remember(uriHandler, snackbarHostState, scope, cannotShowTheRoute) {
    { pin ->
      if (!uriHandler.openDirections(pin.marker.position)) {
        scope.launch { snackbarHostState.showSnackbar(cannotShowTheRoute) }
      }
    }
  }
}

/** Opens the walking route to [destination], and answers whether it could. */
private fun UriHandler.openDirections(destination: GeoPosition): Boolean =
    try {
      openUri(directionsUrl(destination))
      true
    } catch (_: IllegalArgumentException) {
      // AndroidUriHandler reports a link no app can open this way.
      false
    } catch (_: SecurityException) {
      // A work profile or a device policy can forbid opening another app.
      false
    }
