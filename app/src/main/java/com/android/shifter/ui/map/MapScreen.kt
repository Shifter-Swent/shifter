// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import android.content.res.Resources
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.rememberCameraPositionState
import com.swent.shifter.R
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.location.LocationStatus
import com.swent.shifter.ui.location.LocationPermissionGate
import com.swent.shifter.ui.location.LocationReason
import com.swent.shifter.ui.theme.shifterColors
import kotlinx.coroutines.launch

object MapScreenTestTags {
  const val SCREEN = "MapScreen"
  const val VENUE = "MapVenue"
  const val LOADING = "MapLoading"
  const val ERROR = "MapError"
  const val RETRY_BUTTON = "MapRetryButton"
  const val NO_MISSIONS = "MapNoMissions"
  const val MISSION_CARD = "MapMissionCard"
  const val CLOSE_CARD_BUTTON = "MapCloseCardButton"
  const val RECENTER_BUTTON = "MapRecenterButton"
  const val CENTER_ON_ME_BUTTON = "MapCenterOnMeButton"
  const val VOLUNTEER = "MapVolunteer"
  const val STALE_VOLUNTEER = "MapStaleVolunteer"
  const val LOCATION_GATE = "MapLocationGate"
}

/** Starts the id of a volunteer's marker, which keeps it apart from the missions' ids. */
private const val VOLUNTEER_MARKER_PREFIX = "volunteer-"

/** Zoom the camera opens at once the event is loaded: close enough to tell missions apart. */
private const val EVENT_ZOOM = 15f

/**
 * The zooms over which the aerial photos fade in over the plan: from just past [EVENT_ZOOM], so the
 * event opens on the plan, to where a volunteer looks for the stands and the entrances.
 */
private val SATELLITE_ZOOMS = 15.8f..16.6f

/**
 * How close the camera must already be to a recenter button's target for a tap to zoom instead: a
 * walking user's position moves a little between two taps.
 */
private const val CENTRED_WITHIN_METERS = 25.0

/** How much a tap on a recenter button zooms in once centred. */
private const val ZOOM_STEP = 1.5f

/** How far a recenter button zooms in: the street. A camera pinched closer stays where it is. */
private const val MAX_ZOOM = 19f

/**
 * The Map tab of an event: its missions on a map, driven by [viewModel]. See [MapContent] for
 * [contentPadding].
 */
@Composable
fun MapScreen(
    viewModel: MapViewModel,
    contentPadding: PaddingValues = PaddingValues(),
) {
  // With the lifecycle, so the phases of the missions stop following the clock in the background.
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  // With the lifecycle, so the GPS stops when the app goes to the background.
  val myPosition by viewModel.myPosition.collectAsStateWithLifecycle()
  // Stops following the volunteers' positions while the app is in the background.
  val volunteers by viewModel.volunteers.collectAsStateWithLifecycle()
  val locationStatus by viewModel.locationStatus.collectAsStateWithLifecycle()
  MapContent(
      uiState = uiState,
      onMarkerClick = viewModel::selectMarker,
      onCloseCard = viewModel::clearSelection,
      onRetry = viewModel::load,
      onFocusShown = viewModel::focusShown,
      myPosition = myPosition,
      volunteers = volunteers,
      locationStatus = locationStatus,
      onRefreshLocation = viewModel::refreshLocation,
      contentPadding = contentPadding,
  )
}

/**
 * Stateless map screen: the event's venue above a map of its missions.
 *
 * @param myPosition where the user is, shown on the map with a button that centers on them; null
 *   shows neither.
 * @param onFocusShown called once the camera was sent to [MapUiState.focus]; the move itself may
 *   wait for the map to be ready.
 * @param volunteers the volunteers of the manager's teams who share their position, drawn apart
 *   from the missions. A tap on one only centres the map on them.
 * @param locationStatus whether the user's position can be read: until it is
 *   [LocationStatus.GRANTED], a compact [LocationPermissionGate] over the top of the map asks for
 *   it, and the map's own controls move below it. Null, for a map that locates nobody, asks for
 *   nothing.
 * @param onRefreshLocation reads [locationStatus] again, after the permission dialog and each time
 *   the screen resumes.
 * @param cameraPositionState the camera of the map, which tests pass to check where it points.
 * @param contentPadding the space taken by the bars around the screen. The map runs behind the
 *   bottom one, while its controls, its cards and its logo stay above it.
 */
@Composable
fun MapContent(
    uiState: MapUiState,
    onMarkerClick: (MapMarker) -> Unit,
    onCloseCard: () -> Unit,
    onRetry: () -> Unit,
    onFocusShown: () -> Unit = {},
    myPosition: GeoPosition? = null,
    volunteers: List<VolunteerPin> = emptyList(),
    locationStatus: LocationStatus? = null,
    onRefreshLocation: () -> Unit = {},
    cameraPositionState: CameraPositionState = rememberCameraPositionState {
      position = CameraPosition.fromLatLngZoom(DEFAULT_CENTER, DEFAULT_ZOOM)
    },
    contentPadding: PaddingValues = PaddingValues(),
) {
  val bottomPadding = contentPadding.calculateBottomPadding()
  Column(
      modifier =
          Modifier.fillMaxSize()
              .padding(top = contentPadding.calculateTopPadding())
              .testTag(MapScreenTestTags.SCREEN)
  ) {
    if (uiState.venue.isNotEmpty()) {
      Column(
          modifier =
              Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                  .testTag(MapScreenTestTags.VENUE)
      ) {
        Text(
            text = uiState.venue,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = stringResource(R.string.map_venue_caption),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      LaunchedEffect(uiState.center) {
        uiState.center?.let {
          cameraPositionState.position = CameraPosition.fromLatLngZoom(it.toLatLng(), EVENT_ZOOM)
        }
      }
      // A mission opened from elsewhere, such as the now card, is brought to the middle once. A
      // move rather than an animation: the Map tab often opens at that moment, before the map is
      // ready, and an animation can then be cancelled and leave the camera where it was. A move
      // waits for the map. Declared after the effect of the center, so it comes last.
      LaunchedEffect(uiState.focus) {
        uiState.focus?.let {
          cameraPositionState.move(CameraUpdateFactory.newLatLng(it.toLatLng()))
          onFocusShown()
        }
      }
      val current = uiState.current
      val currentCaption = current?.let {
        if (it.phase == MissionPhase.LIVE) {
          stringResource(R.string.map_ongoing_mission, it.endTime)
        } else {
          stringResource(R.string.map_next_mission, it.startTime)
        }
      }
      val resources = LocalResources.current
      // Each volunteer's marker, with whether their position is stale, rebuilt only when the
      // volunteers change. The age is part of the marker, so its drawing is redone when it changes.
      val volunteerMarkers =
          remember(volunteers, resources) {
            volunteers.associate {
              MapMarker(
                  id = VOLUNTEER_MARKER_PREFIX + it.userId,
                  position = it.position,
                  title = it.name ?: resources.getString(R.string.map_volunteer_unknown),
                  info = volunteerAge(resources, it.minutesAgo),
              ) to it.isStale
            }
          }
      val showGate = locationStatus != null && locationStatus != LocationStatus.GRANTED
      // The gate's height, so the map's own controls, such as its compass, stay below it.
      var gateHeight by remember { mutableStateOf(0.dp) }
      val density = LocalDensity.current
      ShifterMap(
          markers =
              uiState.markers.map {
                if (it.id == current?.marker?.id) {
                  it.copy(caption = currentCaption, highlighted = true)
                } else {
                  it
                }
              } + volunteerMarkers.keys,
          onMarkerClick = { if (it !in volunteerMarkers) onMarkerClick(it) },
          modifier = Modifier.fillMaxSize(),
          myPosition = myPosition,
          cameraPositionState = cameraPositionState,
          contentPadding =
              PaddingValues(top = if (showGate) gateHeight else 0.dp, bottom = bottomPadding),
          markerContent = {
            val isStale = volunteerMarkers[it]
            if (isStale != null) VolunteerLabel(it, isStale) else MissionLabel(it)
          },
          satelliteZooms = SATELLITE_ZOOMS,
      )
      if (showGate) {
        LocationPermissionGate(
            status = locationStatus,
            onRefreshStatus = onRefreshLocation,
            modifier =
                Modifier.align(Alignment.TopCenter)
                    .onSizeChanged { gateHeight = with(density) { it.height.toDp() } }
                    .padding(16.dp)
                    .testTag(MapScreenTestTags.LOCATION_GATE),
            reason = LocationReason.MAP,
            compact = true,
        )
      }
      if (uiState.isLoading) {
        CircularProgressIndicator(
            modifier = Modifier.align(Alignment.Center).testTag(MapScreenTestTags.LOADING)
        )
      }
      Column(
          modifier =
              Modifier.align(Alignment.BottomCenter)
                  .padding(bottom = bottomPadding)
                  .padding(16.dp)
                  .fillMaxWidth(),
          horizontalAlignment = Alignment.End,
          verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        val scope = rememberCoroutineScope()
        // A first tap centres on the target; a tap once centred on it zooms in, up to the street.
        val goTo = { target: GeoPosition ->
          scope.launch {
            val zoom =
                recenterZoom(
                    camera = cameraPositionState.position,
                    isMoving = cameraPositionState.isMoving,
                    target = target,
                )
            cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(target.toLatLng(), zoom))
          }
        }
        // The user once the event is loaded, or its center kept from a previous load: before, the
        // opening move would undo a tap. Not after a failed load either: offline, a successful
        // Retry may bring a center whose opening move would undo it, and a missing event leaves a
        // dead map. The event when it has a center.
        val center = uiState.center
        val offersCenterOnMe = center != null || (!uiState.isLoading && uiState.error == null)
        if (offersCenterOnMe) {
          myPosition?.let {
            MapButton(
                icon = Icons.Outlined.MyLocation,
                description = stringResource(R.string.map_center_on_me),
                testTag = MapScreenTestTags.CENTER_ON_ME_BUTTON,
                onClick = { goTo(it) },
            )
          }
        }
        center?.let {
          MapButton(
              icon = Icons.Outlined.Place,
              description = stringResource(R.string.map_recenter),
              testTag = MapScreenTestTags.RECENTER_BUTTON,
              onClick = { goTo(it) },
          )
        }
        val overlay = Modifier.fillMaxWidth()
        when {
          uiState.isLoading -> Unit
          uiState.error != null -> ErrorCard(uiState.error, onRetry, overlay)
          uiState.selected != null -> MissionCard(uiState.selected, onCloseCard, overlay)
          uiState.markers.isEmpty() ->
              MapCard(overlay.testTag(MapScreenTestTags.NO_MISSIONS)) {
                Text(stringResource(R.string.map_no_missions))
              }
        }
      }
    }
  }
}

/**
 * The zoom a tap on a recenter button sends the camera to, on [target]: when the still [camera] is
 * already centred on it, [EVENT_ZOOM] if it is further out, else one [ZOOM_STEP] closer, up to
 * [MAX_ZOOM] and never out; otherwise [EVENT_ZOOM].
 */
internal fun recenterZoom(camera: CameraPosition, isMoving: Boolean, target: GeoPosition): Float {
  val centred =
      !isMoving && camera.target.toGeoPosition().distanceTo(target) < CENTRED_WITHIN_METERS
  return when {
    !centred || camera.zoom < EVENT_ZOOM -> EVENT_ZOOM
    // Never below the current zoom, so a camera pinched past the limit is not zoomed out.
    else -> maxOf(camera.zoom, (camera.zoom + ZOOM_STEP).coerceAtMost(MAX_ZOOM))
  }
}

/**
 * A mission as drawn on the map: a card with its name and hours above a pin. A [MapMarker.caption]
 * is shown above the name, and a [MapMarker.highlighted] marker, such as the next mission, has its
 * card and pin in the accent colour.
 */
@Composable
internal fun MissionLabel(marker: MapMarker) {
  val accent =
      if (marker.highlighted) MaterialTheme.shifterColors.warning
      else MaterialTheme.colorScheme.primary
  Column(
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border =
            BorderStroke(
                1.dp,
                if (marker.highlighted) accent else MaterialTheme.colorScheme.outline,
            ),
    ) {
      Column(
          modifier = Modifier.widthIn(max = 200.dp).padding(horizontal = 10.dp, vertical = 6.dp)
      ) {
        marker.caption?.let {
          Text(
              text = it,
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.SemiBold,
              color = accent,
          )
        }
        Text(
            text = marker.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        marker.info?.let {
          Text(
              text = it,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
          )
        }
      }
    }
    Icon(
        Icons.Filled.LocationOn,
        contentDescription = null,
        tint = accent,
        modifier = Modifier.size(32.dp),
    )
  }
}

/**
 * How long ago a volunteer's position was measured, as the map says it: in minutes for the first
 * hour, then in whole hours, so an old position stays short to read.
 */
internal fun volunteerAge(resources: Resources, minutesAgo: Long): String =
    when {
      minutesAgo == 0L -> resources.getString(R.string.map_volunteer_just_now)
      minutesAgo < MINUTES_PER_HOUR -> {
        val minutes = minutesAgo.toInt()
        resources.getQuantityString(R.plurals.map_volunteer_minutes_ago, minutes, minutes)
      }
      else -> {
        val hours = (minutesAgo / MINUTES_PER_HOUR).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        resources.getQuantityString(R.plurals.map_volunteer_hours_ago, hours, hours)
      }
    }

private const val MINUTES_PER_HOUR = 60L

/**
 * A volunteer as drawn on the map: a small dot on their position, with their name and how old the
 * position is in one line above it, smaller than the missions' cards so many volunteers fit. The
 * map anchors it by its bottom centre, so the dot sits on the position. A [isStale] position is
 * greyed out, the dot left hollow, since the volunteer may have moved since.
 */
@Composable
internal fun VolunteerLabel(marker: MapMarker, isStale: Boolean) {
  val accent =
      if (isStale) MaterialTheme.shifterColors.mutedText else MaterialTheme.shifterColors.success
  Column(
      modifier =
          Modifier.testTag(
              if (isStale) MapScreenTestTags.STALE_VOLUNTEER else MapScreenTestTags.VOLUNTEER
          ),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Surface(
        shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
      Text(
          text = listOfNotNull(marker.title, marker.info).joinToString(" · "),
          modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp).widthIn(max = 140.dp),
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.SemiBold,
          color =
              if (isStale) MaterialTheme.colorScheme.onSurfaceVariant
              else MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
      )
    }
    Box(
        modifier =
            Modifier.padding(top = 2.dp)
                .size(12.dp)
                .border(2.dp, accent, CircleShape)
                .then(if (isStale) Modifier else Modifier.background(accent, CircleShape))
    )
  }
}

/**
 * Moves the camera to the user when [onUser], with the "my location" icon; otherwise back to where
 * the map opened, the venue or the first mission, with a pin, so the icon never promises the user's
 * position the map does not know.
 */
@Composable
private fun MapButton(
    icon: ImageVector,
    description: String,
    testTag: String,
    onClick: () -> Unit,
) {
  Surface(
      onClick = onClick,
      shape = MaterialTheme.shapes.medium,
      color = MaterialTheme.colorScheme.surfaceContainer,
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
      modifier = Modifier.size(48.dp).testTag(testTag),
  ) {
    Box(contentAlignment = Alignment.Center) {
      Icon(icon, contentDescription = description, tint = MaterialTheme.colorScheme.primary)
    }
  }
}

/** The tapped mission: its name, then its hours and address. */
@Composable
private fun MissionCard(marker: MapMarker, onClose: () -> Unit, modifier: Modifier) {
  MapCard(modifier.testTag(MapScreenTestTags.MISSION_CARD)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = marker.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        marker.info?.let {
          Text(
              text = it,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      TextButton(
          onClick = onClose,
          modifier = Modifier.testTag(MapScreenTestTags.CLOSE_CARD_BUTTON),
      ) {
        Text(stringResource(R.string.map_close))
      }
    }
  }
}

@Composable
private fun ErrorCard(error: MapError, onRetry: () -> Unit, modifier: Modifier) {
  val message =
      when (error) {
        MapError.EVENT_NOT_FOUND -> R.string.map_error_not_found
        MapError.OFFLINE -> R.string.map_error_offline
        MapError.UNEXPECTED -> R.string.map_error_unexpected
      }
  MapCard(modifier.testTag(MapScreenTestTags.ERROR)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
          text = stringResource(message),
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.weight(1f),
      )
      // An event that no longer exists will not come back, so only the other errors retry.
      if (error != MapError.EVENT_NOT_FOUND) {
        TextButton(
            onClick = onRetry,
            modifier = Modifier.testTag(MapScreenTestTags.RETRY_BUTTON),
        ) {
          Text(stringResource(R.string.map_retry))
        }
      }
    }
  }
}

/** A card floating over the bottom of the map. */
@Composable
private fun MapCard(modifier: Modifier, content: @Composable () -> Unit) {
  Surface(
      modifier = modifier,
      shape = MaterialTheme.shapes.medium,
      color = MaterialTheme.colorScheme.surface,
      tonalElevation = 2.dp,
      shadowElevation = 4.dp,
  ) {
    Box(modifier = Modifier.padding(16.dp)) { content() }
  }
}
