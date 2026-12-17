// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import android.content.res.Resources
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.Marker
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.MarkerComposable
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberUpdatedMarkerState
import com.swent.shifter.R
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.location.LocationStatus
import com.swent.shifter.ui.components.ErrorMessage
import com.swent.shifter.ui.components.OfflineNotice
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.location.LocationPermissionGate
import com.swent.shifter.ui.location.LocationReason
import kotlinx.coroutines.launch

object MapScreenTestTags {
  const val SCREEN = "MapScreen"
  const val LOADING = "MapLoading"
  const val ERROR = "MapError"
  const val RETRY_BUTTON = "MapRetryButton"
  const val NO_MISSIONS = "MapNoMissions"
  const val RECENTER_BUTTON = "MapRecenterButton"
  const val CENTER_ON_ME_BUTTON = "MapCenterOnMeButton"
  const val STALE_PERSON = "MapStalePerson"
  const val PERSON_NAME = "MapPersonName"
  const val LOCATION_GATE = "MapLocationGate"
  const val PEOPLE_UNREADABLE = "MapPeopleUnreadable"
  const val STATUS_BAR_SCRIM = "MapStatusBarScrim"

  /** The dot of the person [userId]. */
  fun person(userId: String) = "MapPerson_$userId"

  /** The chip of [role] over the map: on while its people are shown, off once hidden. */
  fun roleFilter(role: PersonRole) = "MapRoleFilter_${role.name}"

  /** How many people of [role] share their position, on its chip. */
  fun roleFilterCount(role: PersonRole) = "MapRoleFilterCount_${role.name}"
}

/** Zoom the camera opens at once the event is loaded: close enough to tell missions apart. */
private const val EVENT_ZOOM = 15f

/** The least zoom the camera follows a selected mission at: close enough to see around it. */
private const val MISSION_ZOOM = 16f

/** How long the camera takes to follow the selected mission. */
private const val FOLLOW_MILLIS = 450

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

/** The opacity of the veil behind the status bar at its top: the map still shows through. */
private const val SCRIM_ALPHA = 0.8f

/**
 * The Map tab of an event: its missions on a map, driven by [viewModel]. See [MapContent] for
 * [contentPadding] and [onContact].
 */
@Composable
fun MapScreen(
    viewModel: MapViewModel,
    onContact: (ChatChannelId) -> Unit,
    contentPadding: PaddingValues = PaddingValues(),
) {
  // With the lifecycle, so the phases of the missions stop following the clock in the background.
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  // With the lifecycle, so the GPS stops when the app goes to the background.
  val myPosition by viewModel.myPosition.collectAsStateWithLifecycle()
  // Stops following the people's positions while the app is in the background.
  val people by viewModel.shownPeople.collectAsStateWithLifecycle()
  val selectedPerson by viewModel.selectedPerson.collectAsStateWithLifecycle()
  val roleFilters by viewModel.roleFilters.collectAsStateWithLifecycle()
  val peopleUnreadable by viewModel.peopleUnreadable.collectAsStateWithLifecycle()
  val locationStatus by viewModel.locationStatus.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  MapContent(
      uiState = uiState,
      onMarkerClick = viewModel::selectMarker,
      onCloseCard = viewModel::clearSelection,
      onPersonClick = viewModel::selectPerson,
      onContact = onContact,
      onRetry = viewModel::load,
      onFocusShown = viewModel::focusShown,
      myPosition = myPosition,
      people = people,
      selectedPerson = selectedPerson,
      peopleUnreadable = peopleUnreadable,
      roleFilters = roleFilters,
      onToggleRole = viewModel::toggleRole,
      onToggleManagerView = viewModel::toggleManagerView,
      locationStatus = locationStatus,
      onRefreshLocation = viewModel::refreshLocation,
      contentPadding = contentPadding,
      onDirections = rememberDirections(snackbarHostState),
      snackbarHostState = snackbarHostState,
  )
}

/**
 * Stateless map screen: a map of the event's missions, filling the screen.
 *
 * @param myPosition where the user is, shown on the map with a button that centers on them; null
 *   shows neither.
 * @param onFocusShown called once the camera was sent to [MapUiState.focus]; the move itself may
 *   wait for the map to be ready.
 * @param people the people of the user's map audience who share their position, each a dot with
 *   their initials above the missions' pins. A tap on one centres the map on them and opens their
 *   card, through [onPersonClick]; zoomed in to the street, every other name shows under its dot.
 * @param onPersonClick called with the id of the person whose dot was tapped.
 * @param onContact opens the chat channel of the [selectedPerson], from the Contact button of their
 *   card (#887).
 * @param selectedPerson the person whose card rises from the bottom, in place of a mission's or of
 *   the error and "no missions" cards, and closes through [onCloseCard] like it; their dot stays
 *   circled, without the label their card repeats.
 * @param peopleUnreadable whether the positions of [people] cannot be read right now: an
 *   [OfflineNotice] over the top of the map says so, under the [LocationPermissionGate] if any, as
 *   they may be out of date, or gone from the map with nobody to say why.
 * @param roleFilters a chip per role of the people followed, over the top of the map, under the
 *   [LocationPermissionGate] when it shows; none draws no row.
 * @param onToggleRole called with the role of the chip tapped, to hide or show its people.
 * @param locationStatus whether the user's position can be read: until it is
 *   [LocationStatus.GRANTED], a compact [LocationPermissionGate] over the top of the map asks for
 *   it, and the map's own controls move below it. Null, for a map that locates nobody, asks for
 *   nothing.
 * @param onRefreshLocation reads [locationStatus] again, after the permission dialog and each time
 *   the screen resumes.
 * @param cameraPositionState the camera of the map, which tests pass to check where it points.
 * @param contentPadding the space taken by the bars around the screen. The map runs behind the top
 *   and the bottom ones, while its controls, its cards, the notices and chips over its top and its
 *   logo stay clear of them.
 * @param onDirections asks for the walking route to a mission, from the Directions button of its
 *   card (#879).
 * @param snackbarHostState where the screen's messages show, above the card, such as a route no app
 *   can show.
 *
 * The card of [MapUiState.selectedMission] rises from the bottom, and the camera follows it. Pulled
 * down, or with a tap on the map away from the markers, it closes through [onCloseCard].
 */
@Composable
fun MapContent(
    uiState: MapUiState,
    onMarkerClick: (MapMarker) -> Unit,
    onCloseCard: () -> Unit,
    onContact: (ChatChannelId) -> Unit,
    onRetry: () -> Unit,
    onFocusShown: () -> Unit = {},
    myPosition: GeoPosition? = null,
    people: List<MapPerson> = emptyList(),
    onPersonClick: (String) -> Unit = {},
    selectedPerson: SelectedPerson? = null,
    peopleUnreadable: Boolean = false,
    roleFilters: List<RoleFilter> = emptyList(),
    onToggleRole: (PersonRole) -> Unit = {},
    onToggleManagerView: () -> Unit = {},
    locationStatus: LocationStatus? = null,
    onRefreshLocation: () -> Unit = {},
    cameraPositionState: CameraPositionState = rememberCameraPositionState {
      position = CameraPosition.fromLatLngZoom(DEFAULT_CENTER, DEFAULT_ZOOM)
    },
    contentPadding: PaddingValues = PaddingValues(),
    onDirections: (MissionPin) -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
  val topPadding = contentPadding.calculateTopPadding()
  val bottomPadding = contentPadding.calculateBottomPadding()
  Box(modifier = Modifier.fillMaxSize().testTag(MapScreenTestTags.SCREEN)) {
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
    FollowSelection(uiState.selected, uiState.focus, cameraPositionState)
    val showGate = locationStatus != null && locationStatus != LocationStatus.GRANTED
    val showOverlay =
        showGate || peopleUnreadable || roleFilters.isNotEmpty() || uiState.isOrganizer
    // The height of the gate, the notice and the chips, so the map's own controls, such as its
    // compass, stay below them.
    var overlayHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    val style = mapStyle()
    // Read through a derived state, so the map is composed again only when the zoom crosses
    // the threshold, not at each frame of a pinch.
    val namesShown by
        remember(cameraPositionState) {
          derivedStateOf { showsAllNames(cameraPositionState.position.zoom) }
        }
    ShifterMap(
        markers = emptyList(),
        onMarkerClick = {},
        modifier = Modifier.fillMaxSize(),
        // A tap away from the markers closes the card.
        onMapClick = { onCloseCard() },
        myPosition = myPosition,
        cameraPositionState = cameraPositionState,
        contentPadding =
            PaddingValues(
                top = topPadding + if (showOverlay) overlayHeight else 0.dp,
                bottom = bottomPadding,
            ),
        satelliteZooms = SATELLITE_ZOOMS,
    ) {
      val stacks =
          remember(uiState.missions, uiState.selected?.id) {
            pinStacks(uiState.missions, uiState.selected?.id)
          }
      stacks.forEach { stack ->
        val pin = stack.top
        val hidden = stack.others.size
        // Keyed so each pin keeps its own state when the missions change phase or order.
        key(pin.marker.id) {
          val isSelected = pin.marker.id == uiState.selected?.id
          // Drawn once into a bitmap, redrawn only when the pin, its selection, the missions it
          // hides or the theme changes.
          MarkerComposable(
              pin,
              isSelected,
              hidden,
              style,
              state = rememberUpdatedMarkerState(stack.position.toLatLng()),
              // Not a title, which Maps would pop up in its own window over the pin.
              contentDescription = missionPinDescription(pin, hidden),
              zIndex = pin.zIndex(isSelected),
              onClick = {
                onMarkerClick(pin.marker)
                // Lets the map centre the camera on the pin.
                false
              },
          ) {
            MissionPinMarker(pin, isSelected, hidden)
          }
        }
      }
      people.forEach { person ->
        key(person.userId) {
          val isSelected = person.userId == uiState.selectedPersonId
          val position = person.position.toLatLng()
          // A tap on the dot or the label selects them, and lets the map centre the camera on
          // them.
          val select = { _: Marker ->
            onPersonClick(person.userId)
            false
          }
          // Redrawn when the person or their selection changes, their age included. Not with
          // the theme: the dot keeps the dark theme's colours.
          MarkerComposable(
              person,
              isSelected,
              state = rememberUpdatedMarkerState(position),
              contentDescription = personDescription(person),
              // Centred on their position, as the user's own dot is.
              anchor = Offset(0.5f, 0.5f),
              zIndex = personZIndex(isSelected),
              onClick = select,
          ) {
            PersonDot(person, isSelected)
          }
          // The selected person's name is on their card.
          if (namesShown && !isSelected) {
            // Its own marker, anchored by its top on the same place: the dot keeps its centre
            // on the position whatever the length of the name.
            MarkerComposable(
                person,
                isSelected,
                state = rememberUpdatedMarkerState(position),
                // The dot's, so TalkBack never lands on an unnamed marker beside it.
                contentDescription = personDescription(person),
                anchor = Offset(0.5f, 0f),
                zIndex = personZIndex(isSelected) - LABEL_BELOW_DOT,
                onClick = select,
            ) {
              PersonLabel(person)
            }
          }
        }
      }
    }
    StatusBarScrim(Modifier.align(Alignment.TopCenter))
    if (showOverlay) {
      Column(
          modifier =
              Modifier.align(Alignment.TopCenter)
                  .padding(top = topPadding)
                  .fillMaxWidth()
                  .onSizeChanged { overlayHeight = with(density) { it.height.toDp() } },
          horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        if (showGate) {
          LocationPermissionGate(
              status = locationStatus,
              onRefreshStatus = onRefreshLocation,
              modifier = Modifier.padding(16.dp).testTag(MapScreenTestTags.LOCATION_GATE),
              reason = LocationReason.MAP,
              compact = true,
          )
        }
        if (peopleUnreadable) {
          OfflineNotice(
              text = stringResource(R.string.map_people_unreadable),
              modifier =
                  Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                      .testTag(MapScreenTestTags.PEOPLE_UNREADABLE),
          )
        }
        // Under the gate, which asks for something, and the notice, which says why people may be
        // missing; the chips only sort what the map shows.
        // BOTA demo only: the organizer's switch to the Stage manager's view.
        if (uiState.isOrganizer) {
          FilterChip(
              selected = uiState.managerView,
              onClick = onToggleManagerView,
              label = { Text("Manager view") },
              leadingIcon =
                  if (uiState.managerView) {
                    { Icon(Icons.Filled.Check, contentDescription = null) }
                  } else null,
              colors =
                  FilterChipDefaults.filterChipColors(
                      containerColor = MaterialTheme.colorScheme.surfaceContainer
                  ),
              modifier = Modifier.align(Alignment.Start).padding(horizontal = 16.dp),
          )
        }
        if (roleFilters.isNotEmpty()) {
          // As wide as its chips, up to the screen's width, and at its start: the rest of the
          // strip, which its scroll would otherwise take, is left to the map's pans and taps.
          RoleFilters(roleFilters, onToggleRole, Modifier.align(Alignment.Start))
        }
      }
    }
    if (uiState.isLoading) {
      ShifterLoadingIndicator(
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
        // A single card at a time: the person's replaces these while it is up.
        uiState.isLoading || selectedPerson != null -> Unit
        uiState.error != null -> ErrorCard(uiState.error, onRetry, overlay)
        uiState.markers.isEmpty() ->
            MapCard(overlay.testTag(MapScreenTestTags.NO_MISSIONS)) {
              Text(stringResource(R.string.map_no_missions))
            }
      }
      // Only while a message shows: an empty host, 0 dp high, would still take a gap of the
      // column, raising the buttons above the card.
      if (snackbarHostState.currentSnackbarData != null) {
        SnackbarHost(snackbarHostState, modifier = Modifier.fillMaxWidth())
      }
      SelectedMissionSheet(uiState, onCloseCard, onMarkerClick, onDirections)
      SelectedPersonSheet(selectedPerson, onCloseCard, onContact)
    }
  }
}

/**
 * Moves the camera to each newly [selected] mission, zoomed to at least [MISSION_ZOOM]. A mission
 * opened from elsewhere, with a [focus], is already brought there by it. A selection kept while the
 * tab was away comes back before the map is ready, so it sets the camera's position, which the map
 * takes once ready, rather than animating it: Maps may not even be initialized then, and a
 * [CameraUpdateFactory] update would throw.
 */
@Composable
private fun FollowSelection(
    selected: MapMarker?,
    focus: GeoPosition?,
    cameraPositionState: CameraPositionState,
) {
  LaunchedEffect(selected?.id) {
    if (selected == null || focus != null) return@LaunchedEffect
    val zoom = maxOf(cameraPositionState.position.zoom, MISSION_ZOOM)
    val target = selected.position.toLatLng()
    if (cameraPositionState.projection == null) {
      cameraPositionState.position = CameraPosition.fromLatLngZoom(target, zoom)
    } else {
      cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(target, zoom), FOLLOW_MILLIS)
    }
  }
}

/**
 * The cards of the missions, opened on [MapUiState.selectedMission], rising from the bottom and
 * sliding away when they are closed; hidden while the map loads or shows an error. A swipe to
 * another mission selects it with [onSelect], as a tap on its pin would. Their hours are in
 * [MapUiState.zone], like the pins'. They open compact, and whether they are expanded is kept here,
 * one state for every page, so a swipe to another mission keeps the card as it was: a visual state,
 * not the ViewModel's.
 */
@Composable
private fun SelectedMissionSheet(
    uiState: MapUiState,
    onClose: () -> Unit,
    onSelect: (MapMarker) -> Unit,
    onDirections: (MissionPin) -> Unit,
) {
  val selectedMission =
      uiState.selectedMission.takeIf { !uiState.isLoading && uiState.error == null }
  // New each time the sheet opens, even on the same mission again while it slides away, so it
  // starts at its place, not pulled down nor faded by the last gesture. Not with each selection:
  // a swipe to another mission keeps the pager where it is.
  val selection = remember(selectedMission != null) { Any() }
  AnimatedVisibility(
      visible = selectedMission != null,
      enter = slideInVertically { it } + fadeIn(),
      exit = slideOutVertically { it } + fadeOut(),
  ) {
    // Kept while the card slides away, so it leaves with the mission it showed.
    val shown = remember { mutableStateOf(selectedMission?.let { it to selection }) }
    if (selectedMission != null) shown.value = selectedMission to selection
    shown.value?.let { (pin, opened) ->
      key(opened) {
        // Folded each time the sheet opens, as the state is made again with its key; not saved, as
        // the key is a new object after a rotation anyway.
        var expanded by remember { mutableStateOf(false) }
        MissionSheet(
            missions = uiState.missions,
            selected = pin,
            now = uiState.now,
            onDismiss = onClose,
            onSelect = { onSelect(it.marker) },
            zone = uiState.zone,
            expanded = expanded,
            onExpandedChange = { expanded = it },
            onDirections = onDirections,
        )
      }
    }
  }
}

/**
 * The card of the [selected] person, rising from the bottom and sliding away when it is closed
 * through [onClose], whose Contact button opens their channel through [onContact]. Their position
 * does not depend on the event's load, so it shows even while the map loads or fails to, in place
 * of the error card until it is closed.
 */
@Composable
private fun SelectedPersonSheet(
    selected: SelectedPerson?,
    onClose: () -> Unit,
    onContact: (ChatChannelId) -> Unit,
) {
  // New each time the sheet opens, so it starts at its place, not pulled down by the last gesture.
  val opened = remember(selected != null) { Any() }
  AnimatedVisibility(
      visible = selected != null,
      enter = slideInVertically { it } + fadeIn(),
      exit = slideOutVertically { it } + fadeOut(),
  ) {
    // Kept while the card slides away, so it leaves with the person it showed.
    val shown = remember { mutableStateOf(selected) }
    if (selected != null) shown.value = selected
    shown.value?.let { key(opened) { PersonSheet(it, onDismiss = onClose, onContact = onContact) } }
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

/** Below the people, so a pin never hides one. */
// BOTA demo only: 11 rather than 1, so the pins (11 to 15) show over the people (10), and under
// the person tapped (20).
private const val MISSIONS_Z_INDEX = 11f

/**
 * Above every pin, so a person at their mission stays visible: their dot, centred on the place,
 * covers only the pin's pointer and the bottom of its bubble, below its text. Below the user's own
 * position.
 */
private const val PEOPLE_Z_INDEX = 10f

/** The selected person over the others, so their dot and name are never hidden by another dot. */
private const val SELECTED_PERSON_Z_INDEX = 20f

/** How far below its dot a label is drawn: over the pins and the other labels' gaps, under dots. */
private const val LABEL_BELOW_DOT = 0.5f

/** The least zoom every person's name shows at, not only the tapped one's: the street. */
// BOTA demo only: never, so the names of a crowded building do not pile up. A tap still shows the
// person's card, with their name.
private const val NAMES_ZOOM = Float.POSITIVE_INFINITY

private fun personZIndex(selected: Boolean): Float =
    if (selected) SELECTED_PERSON_Z_INDEX else PEOPLE_Z_INDEX

/**
 * Whether the camera's [zoom] is close enough for every person's name to show under their dot:
 * further out, names would cover one another and the pins, so only the tapped one shows.
 */
internal fun showsAllNames(zoom: Float): Boolean = zoom >= NAMES_ZOOM

/** The selected pin on top, then the live and the next ones, the past ones underneath. */
private fun MissionPin.zIndex(selected: Boolean): Float =
    MISSIONS_Z_INDEX +
        if (selected) {
          4f
        } else {
          when (phase) {
            MissionPhase.LIVE -> 3f
            MissionPhase.NEXT -> 2f
            MissionPhase.UPCOMING -> 1f
            MissionPhase.PAST -> 0f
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

@Composable
private fun ErrorCard(error: MapError, onRetry: () -> Unit, modifier: Modifier) {
  val message =
      when (error) {
        MapError.EVENT_NOT_FOUND -> R.string.map_error_not_found
        MapError.OFFLINE -> R.string.map_error_offline
        MapError.UNEXPECTED -> R.string.map_error_unexpected
      }
  MapCard(modifier) {
    ErrorMessage(
        message = stringResource(message),
        testTag = MapScreenTestTags.ERROR,
        // An event that no longer exists will not come back, so only the other errors retry.
        onRetry = onRetry.takeIf { error != MapError.EVENT_NOT_FOUND },
        retryTestTag = MapScreenTestTags.RETRY_BUTTON,
    )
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

/**
 * A veil of the theme's surface behind the status bar, fading out downwards, so its icons stay
 * readable over the map's photos, whose trees and roofs are as dark as the icons of the light
 * theme.
 */
@Composable
private fun StatusBarScrim(modifier: Modifier) {
  val surface = MaterialTheme.colorScheme.surface
  Box(
      modifier =
          modifier
              .fillMaxWidth()
              .windowInsetsTopHeight(WindowInsets.statusBars)
              .background(
                  Brush.verticalGradient(
                      listOf(surface.copy(alpha = SCRIM_ALPHA), Color.Transparent)
                  )
              )
              .testTag(MapScreenTestTags.STATUS_BAR_SCRIM)
  )
}
