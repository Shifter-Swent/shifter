// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.maps.model.CameraPosition
import com.google.maps.android.compose.CameraMoveStartedReason
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.rememberCameraPositionState
import com.swent.shifter.R
import com.swent.shifter.model.location.GeoPosition

object CenterPinPickerTestTags {
  const val PICKER = "CenterPinPicker"
  const val HINT = "CenterPinPickerHint"
  const val PIN = "CenterPinPickerPin"
  const val CROSS = "CenterPinPickerCross"
}

/** The zoom the picker opens at on a point: close enough to place it within a few metres. */
private const val PICKER_ZOOM = 16f

/** How far an X arm leans: cos 45°, so the cross is a square's diagonals. */
private const val DIAGONAL = 0.7071f

/**
 * Draws the map of a [CenterPinPicker] in [cameraPositionState], calls [onMapLoaded] once it has
 * drawn, and reports the moves a finger makes: [onDragStart] as one starts, [onDragEnd] with the
 * centre of the map once it comes to rest. The picker draws a [ShifterMap] by default; a test
 * passes a stand-in that reports drags itself, since the native map cannot be dragged from a
 * Compose test, and one that never calls [onMapLoaded] stands for a map that never loads.
 */
internal typealias CenterPinMap =
    @Composable
    (
        cameraPositionState: CameraPositionState,
        onMapLoaded: () -> Unit,
        onDragStart: () -> Unit,
        onDragEnd: (GeoPosition) -> Unit,
    ) -> Unit

/**
 * A map to pick a place on, as Google Maps does: the map moves under its centre. While a finger
 * moves it, a thin X marks the centre; at rest, a pin saying [pinLabel] stands with its tip on the
 * point [selected], and nothing marks the centre while no point is selected, as once it is removed.
 * Each drag that comes to rest calls [onSelect] with the point under the pin, which the caller
 * passes back as [selected]; the camera moving on its own, as the map opens, picks nothing. It
 * knows nothing about events or missions, and keeps no selection of its own.
 *
 * A drag that comes to rest while the picker cannot pick (the map not drawn yet, or [enabled]
 * turned false as the form saves) is dropped, and the camera goes back to [selected], so the pin
 * never shows a point other than the one kept. A drag during which [selected] is removed is dropped
 * too, and the removal stands.
 *
 * The map opens on [selected], or else on [initialCenter], or else on the app's default place, and
 * is not moved by a later change of [selected]: show it once the initial value is known. Until a
 * point is picked, a line on the map says what to do, unless [enabled] is false: the caller then
 * keeps the map from moving, so the line would ask for what cannot be done.
 *
 * A map cannot be used with a screen reader, and stays grey with no network or no Maps key while
 * still moving, so a form offering it keeps the place optional, as the event and the mission forms
 * do (#747). Until the map reports that it has drawn, its drags pick nothing, as its centre is not
 * a place the user saw, and the line says so.
 */
@Composable
fun CenterPinPicker(
    selected: GeoPosition?,
    onSelect: (GeoPosition) -> Unit,
    pinLabel: String,
    modifier: Modifier = Modifier,
    initialCenter: GeoPosition? = null,
    enabled: Boolean = true,
) {
  CenterPinPicker(selected, onSelect, pinLabel, modifier, initialCenter, enabled) {
      cameraPositionState,
      onMapLoaded,
      onDragStart,
      onDragEnd ->
    ShifterMap(
        markers = emptyList(),
        onMarkerClick = {},
        modifier = Modifier.fillMaxSize(),
        cameraPositionState = cameraPositionState,
        onMapLoaded = onMapLoaded,
        centerOnMarkerClick = false,
    )
    ReportDrags(
        dragged = {
          isGestureMove(cameraPositionState.isMoving, cameraPositionState.cameraMoveStartedReason)
        },
        center = { cameraPositionState.position.target.toGeoPosition() },
        onDragStart = onDragStart,
        onDragEnd = onDragEnd,
    )
  }
}

/** The [CenterPinPicker] drawing [map], which a test replaces with a stand-in it can drag. */
@Composable
internal fun CenterPinPicker(
    selected: GeoPosition?,
    onSelect: (GeoPosition) -> Unit,
    pinLabel: String,
    modifier: Modifier,
    initialCenter: GeoPosition?,
    enabled: Boolean,
    map: CenterPinMap,
) {
  val currentOnSelect by rememberUpdatedState(onSelect)
  val currentSelected by rememberUpdatedState(selected)
  val currentEnabled by rememberUpdatedState(enabled)
  val cameraPositionState = rememberCameraPositionState {
    val center = selected ?: initialCenter
    position =
        if (center == null) CameraPosition.fromLatLngZoom(DEFAULT_CENTER, DEFAULT_ZOOM)
        else CameraPosition.fromLatLngZoom(center.toLatLng(), PICKER_ZOOM)
  }
  var isMapLoaded by remember { mutableStateOf(false) }
  var dragging by remember { mutableStateOf(false) }
  // The selection as the drag started, to tell a removal made while the camera still moved.
  var selectedAtDragStart by remember { mutableStateOf<GeoPosition?>(null) }
  val description = stringResource(R.string.map_center_pin_description)
  Box(
      modifier =
          modifier.testTag(CenterPinPickerTestTags.PICKER).semantics {
            contentDescription = description
          }
  ) {
    val onDragStart = {
      dragging = true
      selectedAtDragStart = currentSelected
    }
    map(cameraPositionState, { isMapLoaded = true }, onDragStart) { center ->
      // Only the end of a drag picks, never a rest the camera reached on its own.
      if (dragging) {
        dragging = false
        when {
          currentSelected != selectedAtDragStart -> Unit // Removed meanwhile: the removal stands.
          isMapLoaded && currentEnabled -> currentOnSelect(center)
          else -> currentSelected?.let { cameraPositionState.moveTo(it) }
        }
      }
    }
    CenterPin(
        moving = dragging,
        hasPoint = selected != null,
        label = pinLabel,
        modifier = Modifier.align(Alignment.Center),
    )
    hintFor(selected, isMapLoaded, asksToMove = enabled && !dragging)?.let { hint ->
      PickerHint(hint, Modifier.align(Alignment.TopCenter))
    }
  }
}

/** Puts [point] back under the pin, at the zoom the camera has, without animating. */
private fun CameraPositionState.moveTo(point: GeoPosition) {
  position = CameraPosition.fromLatLngZoom(point.toLatLng(), position.zoom)
}

/**
 * Whether the camera is moving because of a finger: [isMoving] and started by a [reason] gesture.
 */
internal fun isGestureMove(isMoving: Boolean, reason: CameraMoveStartedReason): Boolean =
    isMoving && reason == CameraMoveStartedReason.GESTURE

/**
 * Reports to [onDragStart] when [dragged] turns true, and to [onDragEnd] with the [center] of the
 * map when it turns false. Its first value, false, is reported too, as a rest the picker drops
 * since no drag started. Both are read as snapshot state, so the real map passes its camera's and a
 * test passes its own.
 */
@Composable
internal fun ReportDrags(
    dragged: () -> Boolean,
    center: () -> GeoPosition,
    onDragStart: () -> Unit,
    onDragEnd: (GeoPosition) -> Unit,
) {
  val start by rememberUpdatedState(onDragStart)
  val end by rememberUpdatedState(onDragEnd)
  val isDragged by rememberUpdatedState(dragged)
  val currentCenter by rememberUpdatedState(center)
  LaunchedEffect(Unit) {
    snapshotFlow { isDragged() }.collect { if (it) start() else end(currentCenter()) }
  }
}

/**
 * The line over the map: what to do until a point is picked, when [asksToMove], or why nothing can
 * be picked while the map loads. None while a point is picked on a drawn map.
 */
@StringRes
private fun hintFor(selected: GeoPosition?, isMapLoaded: Boolean, asksToMove: Boolean): Int? =
    when {
      !isMapLoaded && selected != null -> R.string.map_picker_selected_loading
      !isMapLoaded -> R.string.map_picker_loading
      selected == null && asksToMove -> R.string.map_center_pin_hint
      else -> null
    }

/** A line over the map. A plain box rather than a `Surface`, which would take the drags on it. */
@Composable
private fun PickerHint(@StringRes text: Int, modifier: Modifier) {
  Box(
      modifier
          .padding(12.dp)
          .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
  ) {
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier =
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag(CenterPinPickerTestTags.HINT),
    )
  }
}

/**
 * What marks the centre of the map, the point picked. While [moving], a thin X, light enough to see
 * the streets through; at rest, when [hasPoint], the map's own pin saying [label], its tip on the
 * point, dropping in from just above. At rest with no point, nothing: a pin would show a place the
 * form does not keep.
 */
@Composable
private fun CenterPin(moving: Boolean, hasPoint: Boolean, label: String, modifier: Modifier) {
  Box(modifier) {
    AnimatedVisibility(
        visible = moving,
        enter = fadeIn(tween(120)),
        exit = fadeOut(tween(90)),
        modifier = Modifier.align(Alignment.Center),
    ) {
      DiagonalCross()
    }
    AnimatedVisibility(
        visible = !moving && hasPoint,
        enter =
            fadeIn(tween(160)) +
                slideInVertically(spring(dampingRatio = 0.5f, stiffness = 600f)) { -it / 3 },
        exit = fadeOut(tween(90)),
        // Lifted by half its height, so its tip, its bottom, is on the centre of the map.
        modifier =
            Modifier.align(Alignment.Center).layout { measurable, constraints ->
              val pin = measurable.measure(constraints)
              layout(pin.width, pin.height) { pin.place(0, -pin.height / 2) }
            },
    ) {
      LocationPin(label)
    }
  }
}

/** A thin X, its arms clear of the centre so the point under it stays visible. */
@Composable
private fun DiagonalCross() {
  val ink = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
  Canvas(Modifier.size(22.dp).testTag(CenterPinPickerTestTags.CROSS)) {
    val arm = size.minDimension / 2
    val gap = 3.dp.toPx()
    listOf(1f to 1f, 1f to -1f, -1f to 1f, -1f to -1f).forEach { (dx, dy) ->
      drawLine(
          ink,
          Offset(center.x + dx * gap * DIAGONAL, center.y + dy * gap * DIAGONAL),
          Offset(center.x + dx * arm * DIAGONAL, center.y + dy * arm * DIAGONAL),
          strokeWidth = 1.5.dp.toPx(),
          cap = StrokeCap.Round,
      )
    }
  }
}

/** The bubble and pointer of the mission pins, saying [label]. */
@Composable
private fun LocationPin(label: String) {
  val colors = MaterialTheme.colorScheme
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Text(
        text = label,
        color = colors.onPrimary,
        fontSize = 13.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            Modifier.testTag(CenterPinPickerTestTags.PIN)
                .background(colors.primary, SquircleShape(13.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp),
    )
    Pointer(colors.primary)
  }
}
