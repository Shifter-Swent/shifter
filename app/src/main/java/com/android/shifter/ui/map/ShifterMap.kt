// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.gms.maps.model.UrlTileProvider
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.GoogleMapComposable
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerComposable
import com.google.maps.android.compose.TileOverlay
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberUpdatedMarkerState
import com.swent.shifter.R
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.ui.theme.LocalDarkTheme
import java.net.URL
import java.util.Locale
import kotlin.math.floor

object ShifterMapTestTags {
  const val MAP = "ShifterMap"
  const val MY_POSITION = "ShifterMapMyPosition"
  const val PHOTO_ATTRIBUTION = "ShifterMapPhotoAttribution"
}

/** EPFL, Lausanne: where the map opens when the caller doesn't move the camera. */
internal val DEFAULT_CENTER = LatLng(46.5191, 6.5668)
internal const val DEFAULT_ZOOM = 13f

/**
 * This position as a Maps `LatLng`, converted at the edge so the rest of the app never sees one.
 */
internal fun GeoPosition.toLatLng() = LatLng(latitude, longitude)

/**
 * This Maps `LatLng` as a position, at the same edge. Maps already keeps a latitude within -90 to
 * 90 and wraps a longitude into -180 to 180, so every point the map gives back is a valid one.
 */
internal fun LatLng.toGeoPosition() = GeoPosition(latitude, longitude)

/**
 * Keeps the user's position above every marker, the caller's own content included, so it stays
 * visible when they are at one.
 */
private const val MY_POSITION_Z_INDEX = 100f

/**
 * The aerial photos of swisstopo (SWISSIMAGE, open data), as Web Mercator tiles: the zoom, then the
 * column and the row. Outside Switzerland there are none, and the plan shows through.
 */
private const val SWISSIMAGE_TILE_URL =
    "https://wmts.geo.admin.ch/1.0.0/ch.swisstopo.swissimage/default/current/3857/%d/%d/%d.jpeg"

/** The size of a swisstopo tile, in pixels. */
private const val PHOTO_TILE_SIZE = 256

/** The closest zoom swisstopo has photos for: the map does not zoom past it while they show. */
private const val PHOTO_MAX_ZOOM = 20f

/** How many steps the photo fades in by over its zooms, so the overlay is redrawn only per step. */
private const val PHOTO_OPACITY_STEPS = 8

/**
 * How opaque the aerial photo is at [zoom] over the plan, in [PHOTO_OPACITY_STEPS] steps: hidden
 * until the first step past the start of [zooms], whole from its end on, and fading in between.
 */
internal fun photoOpacity(zoom: Float, zooms: ClosedFloatingPointRange<Float>): Float =
    when {
      zoom <= zooms.start -> 0f
      zoom >= zooms.endInclusive -> 1f
      else -> {
        val fraction = (zoom - zooms.start) / (zooms.endInclusive - zooms.start)
        floor(fraction * PHOTO_OPACITY_STEPS) / PHOTO_OPACITY_STEPS
      }
    }

/** The style of the map in the current theme: the dark one or the light one. */
@Composable
internal fun mapStyle(): Int =
    if (LocalDarkTheme.current) R.raw.map_style else R.raw.map_style_light

/**
 * Fetches the swisstopo photo of each tile the map asks for. One provider for every map, so an
 * overlay is never re-added for a new one.
 */
private object SwissimageTiles : UrlTileProvider(PHOTO_TILE_SIZE, PHOTO_TILE_SIZE) {
  override fun getTileUrl(x: Int, y: Int, zoom: Int): URL =
      URL(String.format(Locale.ROOT, SWISSIMAGE_TILE_URL, zoom, x, y))
}

/** The callers draw their own controls, such as a recenter button, over the map. */
private val UI_SETTINGS = MapUiSettings(zoomControlsEnabled = false, mapToolbarEnabled = false)

/**
 * A Google map showing [markers]. It knows nothing about missions or events: the caller maps its
 * own data to [MapMarker]s and decides what a tap does through [onMarkerClick].
 *
 * The map and its markers are drawn in the current theme, dark or light. Each marker is the default
 * pin, whose title and info pop up when tapped; a tap centres the camera on the marker, unless
 * [centerOnMarkerClick] is false, which also keeps the pin's info from popping up.
 *
 * [onMapClick] receives the point tapped anywhere but on a marker, which Maps keeps for
 * [onMarkerClick]; it is how a caller lets the user pick a place, as [LocationPicker] does.
 * [onMapLoaded] is called once the map has actually drawn, which it never does with no network or
 * no Maps key, although it keeps taking taps: a caller reading taps waits for it.
 *
 * [myPosition] is the user's position, drawn as a dot above the markers; a tap on it does nothing.
 *
 * [content] draws the caller's own markers, such as a `MarkerComposable` per mission, inside the
 * map. They are drawn by their own z-index, always under the user's dot.
 *
 * With [satelliteZooms], the aerial photos of swisstopo fade in over the plan as the camera zooms
 * across that range, under every marker, and are whole above it; the "© swisstopo" attribution then
 * shows in the top end corner, below [contentPadding]. Where there is no photo, outside Switzerland
 * or offline, the plan shows through. While they can show, the map zooms no closer than the photos
 * go.
 */
@Composable
fun ShifterMap(
    markers: List<MapMarker>,
    onMarkerClick: (MapMarker) -> Unit,
    modifier: Modifier = Modifier,
    myPosition: GeoPosition? = null,
    cameraPositionState: CameraPositionState = rememberCameraPositionState {
      position = CameraPosition.fromLatLngZoom(DEFAULT_CENTER, DEFAULT_ZOOM)
    },
    onMapClick: ((GeoPosition) -> Unit)? = null,
    onMapLoaded: (() -> Unit)? = null,
    centerOnMarkerClick: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(),
    satelliteZooms: ClosedFloatingPointRange<Float>? = null,
    content: @Composable @GoogleMapComposable () -> Unit = {},
) {
  val context = LocalContext.current
  val hasPhotos = satelliteZooms != null
  val style = mapStyle()
  val properties =
      remember(hasPhotos, style) {
        MapProperties(
            mapStyleOptions = MapStyleOptions.loadRawResourceStyle(context, style),
            maxZoomPreference =
                if (hasPhotos) PHOTO_MAX_ZOOM else MapProperties().maxZoomPreference,
        )
      }
  // Read through a derived state, so a zoom recomposes the map only when the photo changes step.
  val opacity by
      remember(satelliteZooms, cameraPositionState) {
        derivedStateOf {
          satelliteZooms?.let { photoOpacity(cameraPositionState.position.zoom, it) } ?: 0f
        }
      }
  val myPositionLabel = stringResource(R.string.map_my_position)
  Box(modifier = modifier.testTag(ShifterMapTestTags.MAP)) {
    // Created again on a new lifecycle: a quick return to the Map tab keeps its screen but hands it
    // the restored entry's lifecycle, while Maps follows only the one it was attached with, which
    // then stops it and leaves it frozen.
    key(LocalLifecycleOwner.current) {
      GoogleMap(
          modifier = Modifier.matchParentSize(),
          cameraPositionState = cameraPositionState,
          properties = properties,
          uiSettings = UI_SETTINGS,
          contentPadding = contentPadding,
          onMapClick = { onMapClick?.invoke(it.toGeoPosition()) },
          onMapLoaded = onMapLoaded,
      ) {
        // Markers are always drawn above a tile overlay. Hidden, it fetches no tile.
        if (satelliteZooms != null) {
          TileOverlay(
              tileProvider = SwissimageTiles,
              transparency = 1f - opacity,
              visible = opacity > 0f,
          )
        }
        markers.forEach { marker ->
          // Keyed so each marker keeps its own state when the list changes.
          key(marker.id) {
            val state = rememberUpdatedMarkerState(marker.position.toLatLng())
            Marker(
                state = state,
                title = marker.title,
                snippet = marker.info,
                onClick = {
                  onMarkerClick(marker)
                  !centerOnMarkerClick
                },
            )
          }
        }
        content()
        myPosition?.let {
          MarkerComposable(
              style,
              state = rememberUpdatedMarkerState(it.toLatLng()),
              contentDescription = myPositionLabel,
              anchor = Offset(0.5f, 0.5f),
              zIndex = MY_POSITION_Z_INDEX,
              onClick = { true },
          ) {
            MyPositionDot()
          }
        }
      }
    }
    if (opacity > 0f) {
      PhotoAttribution(
          Modifier.align(Alignment.TopEnd)
              .padding(
                  top = contentPadding.calculateTopPadding(),
                  end = contentPadding.calculateEndPadding(LocalLayoutDirection.current),
              )
              .padding(8.dp)
      )
    }
  }
}

/** The source of the aerial photos, which swisstopo's terms of use ask to show with them. */
@Composable
private fun PhotoAttribution(modifier: Modifier) {
  Surface(
      modifier = modifier.testTag(ShifterMapTestTags.PHOTO_ATTRIBUTION),
      shape = MaterialTheme.shapes.extraSmall,
      color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.8f),
  ) {
    Text(
        text = stringResource(R.string.map_photo_attribution),
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurface,
    )
  }
}

/** The user's position on the map: a dot with a light ring. */
@Composable
internal fun MyPositionDot() {
  Dot(
      color = MaterialTheme.colorScheme.primary,
      ring = MaterialTheme.colorScheme.onPrimary,
      ringWidth = 3.dp,
      size = 20.dp,
      modifier = Modifier.testTag(ShifterMapTestTags.MY_POSITION),
  )
}

/**
 * A round dot of [size] filled with [color] inside a [ring] of [ringWidth], with [content] in its
 * middle: the user's position, or a person with their initials.
 */
@Composable
internal fun Dot(
    color: Color,
    ring: Color,
    ringWidth: Dp,
    size: Dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {},
) {
  Box(
      modifier =
          modifier
              .size(size)
              .background(ring, CircleShape)
              .padding(ringWidth)
              .background(color, CircleShape),
      contentAlignment = Alignment.Center,
      content = content,
  )
}
