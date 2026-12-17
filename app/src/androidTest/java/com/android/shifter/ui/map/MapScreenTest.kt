// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeWithVelocity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.rememberCameraPositionState
import com.swent.shifter.R
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.location.LocationStatus
import com.swent.shifter.ui.components.nowcard.NowCardTestTags
import com.swent.shifter.ui.location.LocationPermissionTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import com.swent.shifter.ui.theme.shifterColors
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MapScreenTest {
  @get:Rule val compose = createComposeRule()

  private var closes = 0
  private var retries = 0
  private var refreshes = 0
  private val contacted = mutableListOf<ChatChannelId>()

  /** The state [setContent] shows, which a test may change afterwards. */
  private var shownState by mutableStateOf(MapUiState())

  /** The person whose card [setContent] shows, which a test may change afterwards. */
  private var shownPerson by mutableStateOf<SelectedPerson?>(null)

  private fun setContent(
      uiState: MapUiState,
      people: List<MapPerson> = emptyList(),
      myPosition: GeoPosition? = null,
      locationStatus: LocationStatus? = null,
      selectedPerson: SelectedPerson? = null,
      peopleUnreadable: Boolean = false,
  ) {
    shownState = uiState
    shownPerson = selectedPerson
    compose.setContent {
      ShifterTheme {
        MapContent(
            uiState = shownState,
            onMarkerClick = {},
            onCloseCard = {
              closes++
              shownState = shownState.copy(selected = null, selectedPersonId = null)
              shownPerson = null
            },
            onContact = { contacted += it },
            onRetry = { retries++ },
            myPosition = myPosition,
            people = people,
            selectedPerson = shownPerson,
            peopleUnreadable = peopleUnreadable,
            locationStatus = locationStatus,
            onRefreshLocation = { refreshes++ },
        )
      }
    }
  }

  @Test
  fun loaded_showsTheMap() {
    setContent(LOADED)

    compose.onNodeWithTag(ShifterMapTestTags.MAP).assertIsDisplayed()
    compose.onNodeWithTag(MapScreenTestTags.NO_MISSIONS).assertDoesNotExist()
  }

  @Test
  fun locationDenied_showsTheGateOverTheMapAndRefreshesTheStatus() {
    setContent(LOADED, locationStatus = LocationStatus.DENIED)

    compose.onNodeWithTag(MapScreenTestTags.LOCATION_GATE).assertIsDisplayed()
    // Its action depends on the device's real permissions, which other tests may have granted.
    compose.onNodeWithTag(LocationPermissionTestTags.ACTION).assertIsDisplayed()
    compose.onNodeWithTag(ShifterMapTestTags.MAP).assertIsDisplayed()
    compose.waitForIdle()
    assertTrue(refreshes > 0)
  }

  @Test
  fun locationOff_offersToTurnItOnWithTheMapsMessage() {
    setContent(LOADED, locationStatus = LocationStatus.LOCATION_OFF)

    compose.onNodeWithTag(MapScreenTestTags.LOCATION_GATE).assertIsDisplayed()
    compose.onNodeWithText("the map cannot show you", substring = true).assertIsDisplayed()
    compose.onNodeWithText("checked in", substring = true).assertDoesNotExist()
    compose.onNodeWithText("Turn on location").assertIsDisplayed()
  }

  @Test
  fun roleFilters_showUnderTheGate_andATapReportsTheRole() {
    val toggled = mutableListOf<PersonRole>()
    compose.setContent {
      ShifterTheme {
        MapContent(
            uiState = LOADED,
            onMarkerClick = {},
            onCloseCard = {},
            onContact = {},
            onRetry = {},
            roleFilters = listOf(RoleFilter(PersonRole.VOLUNTEER, 3, shown = true)),
            onToggleRole = { toggled += it },
            locationStatus = LocationStatus.DENIED,
        )
      }
    }

    val gate = compose.onNodeWithTag(MapScreenTestTags.LOCATION_GATE).getUnclippedBoundsInRoot()
    val chip = MapScreenTestTags.roleFilter(PersonRole.VOLUNTEER)
    val chips = compose.onNodeWithTag(chip).getUnclippedBoundsInRoot()
    // The gate asks for something; the chips only sort what the map shows, so they come after it.
    assertTrue(chips.top >= gate.bottom)
    compose.onNodeWithTag(chip).performClick()
    assertEquals(listOf(PersonRole.VOLUNTEER), toggled)
  }

  @Test
  fun locationGranted_showsNoGate() {
    setContent(LOADED, locationStatus = LocationStatus.GRANTED)

    compose.onNodeWithTag(MapScreenTestTags.LOCATION_GATE).assertDoesNotExist()
  }

  @Test
  fun noLocationStatus_showsNoGate() {
    setContent(LOADED, locationStatus = null)

    compose.onNodeWithTag(MapScreenTestTags.LOCATION_GATE).assertDoesNotExist()
  }

  @Test
  fun peopleUnreadable_saysThePositionsCannotBeRead() {
    setContent(LOADED, locationStatus = LocationStatus.DENIED, peopleUnreadable = true)

    val text =
        InstrumentationRegistry.getInstrumentation()
            .targetContext
            .getString(R.string.map_people_unreadable)
    compose.onNodeWithTag(MapScreenTestTags.PEOPLE_UNREADABLE).assertIsDisplayed()
    compose.onNodeWithText(text).assertIsDisplayed()
    // Under the gate, which stays.
    compose.onNodeWithTag(MapScreenTestTags.LOCATION_GATE).assertIsDisplayed()
  }

  @Test
  fun peopleReadable_showsNoNotice() {
    setContent(LOADED)

    compose.onNodeWithTag(MapScreenTestTags.PEOPLE_UNREADABLE).assertDoesNotExist()
  }

  @Test
  fun locationGranted_hidesTheGateAndShowsTheUser() {
    var status by mutableStateOf(LocationStatus.DENIED)
    var position by mutableStateOf<GeoPosition?>(null)
    compose.setContent {
      ShifterTheme {
        MapContent(
            uiState = LOADED,
            onMarkerClick = {},
            onCloseCard = {},
            onContact = {},
            onRetry = {},
            myPosition = position,
            locationStatus = status,
        )
      }
    }
    compose.onNodeWithTag(MapScreenTestTags.LOCATION_GATE).assertIsDisplayed()
    compose.onNodeWithTag(MapScreenTestTags.CENTER_ON_ME_BUTTON).assertDoesNotExist()

    status = LocationStatus.GRANTED
    position = ME

    compose.onNodeWithTag(MapScreenTestTags.LOCATION_GATE).assertDoesNotExist()
    compose.onNodeWithTag(MapScreenTestTags.CENTER_ON_ME_BUTTON).assertIsDisplayed()
  }

  @Test
  fun loading_showsTheSpinnerWithNothingToRecenterOn() {
    setContent(MapUiState())

    compose.onNodeWithTag(MapScreenTestTags.LOADING).assertIsDisplayed()
    compose.onNodeWithTag(MapScreenTestTags.RECENTER_BUTTON).assertDoesNotExist()
  }

  @Test
  fun contentPadding_keepsTheRecenterButtonAboveTheBar() {
    val barHeight = 100.dp
    compose.setContent {
      ShifterTheme {
        MapContent(
            uiState = LOADED,
            onMarkerClick = {},
            onCloseCard = {},
            onContact = {},
            onRetry = {},
            contentPadding = PaddingValues(bottom = barHeight),
        )
      }
    }

    val screen = compose.onNodeWithTag(MapScreenTestTags.SCREEN).getUnclippedBoundsInRoot()
    val button = compose.onNodeWithTag(MapScreenTestTags.RECENTER_BUTTON).getUnclippedBoundsInRoot()

    assertTrue(button.bottom <= screen.bottom - barHeight)
  }

  @Test
  fun contentPadding_runsTheMapBehindTheTopBarAndKeepsTheGateBelowIt() {
    val barHeight = 100.dp
    compose.setContent {
      ShifterTheme {
        MapContent(
            uiState = LOADED,
            onMarkerClick = {},
            onCloseCard = {},
            onContact = {},
            onRetry = {},
            locationStatus = LocationStatus.DENIED,
            contentPadding = PaddingValues(top = barHeight),
        )
      }
    }

    val screen = compose.onNodeWithTag(MapScreenTestTags.SCREEN).getUnclippedBoundsInRoot()
    val map = compose.onNodeWithTag(ShifterMapTestTags.MAP).getUnclippedBoundsInRoot()
    val gate = compose.onNodeWithTag(MapScreenTestTags.LOCATION_GATE).getUnclippedBoundsInRoot()

    assertEquals(screen.top, map.top)
    assertTrue(gate.top >= screen.top + barHeight)
  }

  @Test
  fun statusBar_isVeiledAcrossTheTopOfTheMap() {
    lateinit var view: View
    compose.setContent {
      view = LocalView.current
      ShifterTheme {
        MapContent(
            uiState = LOADED,
            onMarkerClick = {},
            onCloseCard = {},
            onContact = {},
            onRetry = {},
        )
      }
    }
    // A test window has no status bar of its own: one of 24 dp is given to the screen.
    val statusBar = 24.dp
    compose.runOnUiThread {
      val height = with(Density(view.context)) { statusBar.roundToPx() }
      val insets =
          WindowInsetsCompat.Builder()
              .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, height, 0, 0))
              .build()
      ViewCompat.dispatchApplyWindowInsets(view, insets)
    }
    compose.waitForIdle()

    val screen = compose.onNodeWithTag(MapScreenTestTags.SCREEN).getUnclippedBoundsInRoot()
    val scrim = compose.onNodeWithTag(MapScreenTestTags.STATUS_BAR_SCRIM).getUnclippedBoundsInRoot()

    assertEquals(screen.top, scrim.top)
    assertEquals(statusBar.value, (scrim.bottom - scrim.top).value, 0.5f)
    assertEquals(screen.left, scrim.left)
    assertEquals(screen.right, scrim.right)
  }

  @Test
  fun loading_withMyPosition_waitsForTheEventToOfferTheButtons() {
    setContent(MapUiState(), myPosition = ME)

    compose.onNodeWithTag(MapScreenTestTags.LOADING).assertIsDisplayed()
    compose.onNodeWithTag(MapScreenTestTags.CENTER_ON_ME_BUTTON).assertDoesNotExist()
    compose.onNodeWithTag(MapScreenTestTags.RECENTER_BUTTON).assertDoesNotExist()
  }

  @Test
  fun eventNotFound_withMyPosition_offersNoButton() {
    setContent(MapUiState(isLoading = false, error = MapError.EVENT_NOT_FOUND), myPosition = ME)

    compose.onNodeWithTag(MapScreenTestTags.ERROR).assertIsDisplayed()
    compose.onNodeWithTag(MapScreenTestTags.CENTER_ON_ME_BUTTON).assertDoesNotExist()
    compose.onNodeWithTag(MapScreenTestTags.RECENTER_BUTTON).assertDoesNotExist()
  }

  @Test
  fun centerOnMeButton_centersOnTheUser() {
    val camera = setContentWithCamera(myPosition = ME)

    compose
        .onNodeWithTag(MapScreenTestTags.CENTER_ON_ME_BUTTON)
        .assertContentDescriptionEquals("Center on your position")
        .performClick()

    compose.waitUntilCentred(camera, ME, zoom = 15f)
  }

  @Test
  fun centerOnMeButton_withoutACenter_centersOnTheUser() {
    val camera = setContentWithCamera(myPosition = ME, uiState = NO_CENTER)

    // No center to come back to, so only the user's button.
    compose.onNodeWithTag(MapScreenTestTags.RECENTER_BUTTON).assertDoesNotExist()
    compose.onNodeWithTag(MapScreenTestTags.CENTER_ON_ME_BUTTON).performClick()

    compose.waitUntilCentred(camera, ME, zoom = 15f)
  }

  @Test
  fun reloading_anEventWithACenter_keepsBothButtons() {
    // Guards against showing the user's button on a plain !isLoading, which would hide it here.
    setContent(LOADED.copy(isLoading = true), myPosition = ME)

    compose.onNodeWithTag(MapScreenTestTags.CENTER_ON_ME_BUTTON).assertIsDisplayed()
    compose.onNodeWithTag(MapScreenTestTags.RECENTER_BUTTON).assertIsDisplayed()
  }

  @Test
  fun offline_withoutACenter_offersNoButton() {
    setContent(NO_CENTER.copy(error = MapError.OFFLINE), myPosition = ME)

    compose.onNodeWithTag(MapScreenTestTags.ERROR).assertIsDisplayed()
    compose.onNodeWithTag(MapScreenTestTags.CENTER_ON_ME_BUTTON).assertDoesNotExist()
    compose.onNodeWithTag(MapScreenTestTags.RECENTER_BUTTON).assertDoesNotExist()
  }

  @Test
  fun recenterButton_withMyPosition_stillGoesBackToTheEvent() {
    val camera = setContentWithCamera(myPosition = ME)

    compose
        .onNodeWithTag(MapScreenTestTags.RECENTER_BUTTON)
        .assertContentDescriptionEquals("Center on the event")
        .performClick()

    compose.waitUntilCentred(camera, EVENT, zoom = 15f)
  }

  @Test
  fun recenterButton_withoutMyPosition_centersOnTheEventAlone() {
    val camera = setContentWithCamera(myPosition = null)

    compose.onNodeWithTag(MapScreenTestTags.CENTER_ON_ME_BUTTON).assertDoesNotExist()
    compose.onNodeWithTag(MapScreenTestTags.RECENTER_BUTTON).performClick()

    compose.waitUntilCentred(camera, EVENT, zoom = 15f)
  }

  @Test
  fun centerOnMeButton_onceCentred_zoomsInOnTheUser() {
    // Parked there by a move rather than by a first tap, whose animation the map reports frame by
    // frame: a second tap could read a camera not yet at rest and the test would be flaky.
    val camera = setContentWithCamera(myPosition = ME, start = cameraAt(ME, 15f))

    tapAndWait(MapScreenTestTags.CENTER_ON_ME_BUTTON, camera, ME, zoom = 16.5f)
  }

  @Test
  fun centerOnMeButton_onceCentred_stopsZoomingInAt19() {
    val camera = setContentWithCamera(myPosition = ME, start = cameraAt(ME, 18f))

    // 18 + 1.5 would pass the limit.
    tapAndWait(MapScreenTestTags.CENTER_ON_ME_BUTTON, camera, ME, zoom = 19f)
  }

  @Test
  fun centerOnMeButton_afterTheUserWalkedAFewMeters_stillZoomsIn() {
    lateinit var camera: CameraPositionState
    var myPosition by mutableStateOf(ME)
    compose.setContent {
      ShifterTheme {
        camera = rememberCameraPositionState()
        MapContent(
            uiState = LOADED,
            onMarkerClick = {},
            onCloseCard = {},
            onContact = {},
            onRetry = {},
            myPosition = myPosition,
            cameraPositionState = camera,
        )
      }
    }
    awaitTheMap(camera, cameraAt(ME, 15f))

    // About 22 m to the north, within the margin of a centred camera.
    val walked = GeoPosition(ME.latitude + 0.0002, ME.longitude)
    compose.runOnIdle { myPosition = walked }

    tapAndWait(MapScreenTestTags.CENTER_ON_ME_BUTTON, camera, walked, zoom = 16.5f)
  }

  @Test
  fun recenterButton_onceCentred_zoomsInOnTheEvent() {
    val camera = setContentWithCamera(myPosition = null)
    // The map opens on the event at this zoom, so the camera is parked away first, then moved back
    // there: a move, as for the user's button, so the tap reads a camera at rest.
    parkTheCamera(camera, cameraAt(EVENT, 15f))

    tapAndWait(MapScreenTestTags.RECENTER_BUTTON, camera, EVENT, zoom = 16.5f)
  }

  @Test
  fun recenterButton_onceCentred_stopsZoomingInAt19() {
    val camera = setContentWithCamera(myPosition = null, start = cameraAt(EVENT, 18f))

    // 18 + 1.5 would pass the limit.
    tapAndWait(MapScreenTestTags.RECENTER_BUTTON, camera, EVENT, zoom = 19f)
  }

  @Test
  fun recenterButton_afterCentringOnTheUser_centresOnTheEventAtTheEventZoom() {
    val camera = setContentWithCamera(myPosition = ME, start = cameraAt(ME, 16.5f))

    tapAndWait(MapScreenTestTags.RECENTER_BUTTON, camera, EVENT, zoom = 15f)
  }

  /** Taps the button of [tag], then waits for the camera to rest on [target] at [zoom]. */
  private fun tapAndWait(
      tag: String,
      camera: CameraPositionState,
      target: GeoPosition,
      zoom: Float,
  ) {
    compose.onNodeWithTag(tag).performClick()
    compose.waitUntilCentred(camera, target, zoom)
  }

  /**
   * Waits for the camera to rest on [target] at [zoom], so the next tap sees it still. Once the map
   * is bound, only its own listeners update the state's position, so a camera seen on [target] is
   * the map's report. Generous, since the emulators of the CI draw the map in software.
   */
  private fun ComposeContentTestRule.waitUntilCentred(
      camera: CameraPositionState,
      target: GeoPosition,
      zoom: Float,
  ) {
    try {
      waitUntil(timeoutMillis = 20_000) { !camera.isMoving && camera.position.isAt(target, zoom) }
    } catch (e: ComposeTimeoutException) {
      throw AssertionError(
          "Expected $target at zoom $zoom, camera at ${camera.position}, moving=${camera.isMoving}",
          e,
      )
    }
  }

  /**
   * Waits for the map to be bound, then parks its camera at [start] and waits for the map to report
   * it. Until the map has drawn, the state still shows the camera it had before the map, so a tap
   * would read a stale camera, and an animation started then can be dropped.
   */
  private fun awaitTheMap(camera: CameraPositionState, start: CameraPosition) {
    // The projection is read on the main thread, as every call to the map must be.
    compose.waitUntil(timeoutMillis = 20_000) {
      compose.runOnUiThread { camera.projection != null }
    }
    parkTheCamera(camera, start)
  }

  /**
   * Moves the camera of the bound map to [start] and waits for the map to report it. A move jumps
   * there, so the map reports no position on the way, unlike an animation.
   */
  private fun parkTheCamera(camera: CameraPositionState, start: CameraPosition) {
    val target = start.target.toGeoPosition()
    compose.runOnIdle {
      // Else the camera the state had before the map would pass for the map's report.
      check(!camera.position.isAt(target, start.zoom)) {
        "Start the camera away from ${camera.position}, where it opens"
      }
      camera.move(CameraUpdateFactory.newCameraPosition(start))
    }
    compose.waitUntilCentred(camera, target, start.zoom)
  }

  private fun CameraPosition.isAt(point: GeoPosition, zoom: Float) =
      this.target.isNear(point) && abs(this.zoom - zoom) < 0.01f

  private fun cameraAt(position: GeoPosition, zoom: Float) =
      CameraPosition.fromLatLngZoom(position.toLatLng(), zoom)

  /**
   * Shows the map of [uiState], loaded by default, with [myPosition], once the map is ready, its
   * camera parked at [start]: by default away from where the buttons go, and at another zoom, so
   * the first tap is seen to set it.
   */
  private fun setContentWithCamera(
      myPosition: GeoPosition?,
      start: CameraPosition = AWAY,
      uiState: MapUiState = LOADED,
  ): CameraPositionState {
    lateinit var camera: CameraPositionState
    compose.setContent {
      ShifterTheme {
        camera = rememberCameraPositionState()
        MapContent(
            uiState = uiState,
            onMarkerClick = {},
            onCloseCard = {},
            onContact = {},
            onRetry = {},
            myPosition = myPosition,
            cameraPositionState = camera,
        )
      }
    }
    awaitTheMap(camera, start)
    return camera
  }

  @Test
  fun focus_movesTheCameraToTheMissionOnce() {
    lateinit var camera: CameraPositionState
    var shown = 0
    compose.setContent {
      ShifterTheme {
        camera = rememberCameraPositionState()
        MapContent(
            uiState = LOADED.copy(selected = WATER, focus = FOCUS),
            onMarkerClick = {},
            onCloseCard = {},
            onContact = {},
            onRetry = {},
            onFocusShown = { shown++ },
            cameraPositionState = camera,
        )
      }
    }

    // The move waits for the map, which may be ready after the effect ran.
    compose.waitUntil(timeoutMillis = 5_000) { camera.position.target.isNear(FOCUS) }
    compose.waitForIdle()
    assertEquals(1, shown)
  }

  @Test
  fun focus_onAMapAlreadyShown_movesTheCameraToTheMission() {
    lateinit var camera: CameraPositionState
    var uiState by mutableStateOf(LOADED)
    compose.setContent {
      ShifterTheme {
        camera = rememberCameraPositionState()
        MapContent(
            uiState = uiState,
            onMarkerClick = {},
            onCloseCard = {},
            onContact = {},
            onRetry = {},
            onFocusShown = { uiState = uiState.copy(focus = null) },
            cameraPositionState = camera,
        )
      }
    }
    compose.waitUntil(timeoutMillis = 5_000) { camera.position.target.isNear(LOADED.center!!) }

    // "View on map" with the Map tab already open.
    compose.runOnIdle { uiState = uiState.copy(selected = WATER, focus = FOCUS) }

    compose.waitUntil(timeoutMillis = 5_000) { camera.position.target.isNear(FOCUS) }
  }

  // Markers are drawn into bitmaps inside the native map, which Compose tests can't reach, so the
  // pins are checked on their own.
  @Test
  fun missionPin_ofEachPhase_isFilledWithItsPhasesColour() {
    lateinit var expected: Map<MissionPhase, Color>
    compose.setContent {
      ShifterTheme {
        val colors = MaterialTheme.colorScheme
        expected =
            mapOf(
                MissionPhase.LIVE to MaterialTheme.shifterColors.success,
                MissionPhase.NEXT to colors.primary,
                MissionPhase.UPCOMING to colors.outline,
                MissionPhase.PAST to colors.surfaceVariant,
            )
        Column { MissionPhase.entries.forEach { MissionPinMarker(pin(it), selected = false) } }
      }
    }

    MissionPhase.entries.forEach {
      val pixels =
          compose.onNodeWithTag(MapPinTestTags.missionPin(it)).captureToImage().toPixelMap()
      // The middle of the bubble's top edge: inside its padding, clear of the text and the corners.
      assertEquals(expected.getValue(it), pixels[pixels.width / 2, 2])
    }
  }

  @Test
  fun missionPin_unselected_showsWhenItStartsWithoutItsTitle() {
    compose.setContent {
      ShifterTheme {
        Column {
          MissionPinMarker(pin(MissionPhase.NEXT), selected = false)
          MissionPinMarker(pin(MissionPhase.LIVE), selected = false)
        }
      }
    }

    compose
        .onNode(
            hasText("10:00") and
                hasAnyAncestor(hasTestTag(MapPinTestTags.missionPin(MissionPhase.NEXT)))
        )
        .assertIsDisplayed()
    compose
        .onNode(
            hasText("Live") and
                hasAnyAncestor(hasTestTag(MapPinTestTags.missionPin(MissionPhase.LIVE)))
        )
        .assertIsDisplayed()
    compose.onNodeWithTag(MapPinTestTags.PIN_TITLE).assertDoesNotExist()
    compose.onNodeWithText("Water").assertDoesNotExist()
  }

  @Test
  fun missionPin_selected_showsItsTitleAndHours() {
    compose.setContent {
      ShifterTheme { MissionPinMarker(pin(MissionPhase.UPCOMING), selected = true) }
    }

    compose.onNodeWithTag(MapPinTestTags.PIN_TITLE).assertTextEquals("Water")
    compose.onNodeWithText("10:00–11:00").assertIsDisplayed()
  }

  @Test
  fun missionPin_ofTheUsersOwnMission_carriesAPerson() {
    compose.setContent {
      ShifterTheme {
        Column {
          MissionPinMarker(pin(MissionPhase.NEXT), selected = false)
          MissionPinMarker(pin(MissionPhase.UPCOMING, isAssigned = false), selected = false)
        }
      }
    }

    compose.onAllNodes(hasTestTag(MapPinTestTags.PIN_ASSIGNED)).assertCountEquals(1)
    compose
        .onNode(
            hasTestTag(MapPinTestTags.PIN_ASSIGNED) and
                hasAnyAncestor(hasTestTag(MapPinTestTags.missionPin(MissionPhase.NEXT)))
        )
        .assertExists()
  }

  @Test
  fun missionPin_live_carriesAPersonOnlyOnTheUsersOwn() {
    compose.setContent {
      ShifterTheme {
        Column {
          MissionPinMarker(pin(MissionPhase.LIVE), selected = false)
          MissionPinMarker(pin(MissionPhase.LIVE, isAssigned = false), selected = false)
        }
      }
    }

    // Both still say they are live; only the user's own carries the person.
    compose.onAllNodesWithText("Live").assertCountEquals(2)
    compose.onAllNodes(hasTestTag(MapPinTestTags.PIN_ASSIGNED)).assertCountEquals(1)
  }

  @Test
  fun missionPinDescription_readsThePhaseTheHoursAndWhetherItIsTheUsers() {
    val descriptions = mutableListOf<String>()
    compose.setContent {
      ShifterTheme {
        descriptions.clear()
        descriptions += missionPinDescription(pin(MissionPhase.LIVE))
        descriptions += missionPinDescription(pin(MissionPhase.NEXT))
        descriptions += missionPinDescription(pin(MissionPhase.UPCOMING, isAssigned = false))
        descriptions += missionPinDescription(pin(MissionPhase.PAST, isAssigned = false))
      }
    }

    compose.runOnIdle {
      assertEquals(
          listOf(
              "Water, live until 11:00, your mission",
              "Water, from 10:00 to 11:00, your mission",
              "Water, from 10:00 to 11:00",
              "Water, over",
          ),
          descriptions,
      )
    }
  }

  // The pins themselves are drawn inside the native map, out of the tests' reach: this checks the
  // screen still shows with them and their card.
  @Test
  fun loaded_withMissionsOfEachPhase_showsTheMap() {
    val pins = MissionPhase.entries.map { pin(it) }
    setContent(LOADED.copy(missions = pins, selected = pins.first().marker))

    compose.onNodeWithTag(ShifterMapTestTags.MAP).assertIsDisplayed()
    compose.onNodeWithTag(MissionSheetTestTags.SHEET).assertIsDisplayed()
  }

  // Two missions at one place make one pin, drawn inside the native map too: this checks the screen
  // still shows with it, and the card of the mission selected under the stack.
  @Test
  fun loaded_withTwoMissionsAtOnePlace_showsTheMapAndTheSelectedCard() {
    val sharing = WATER_PIN.copy(marker = CLEANUP.copy(position = WATER.position))
    setContent(LOADED.copy(missions = listOf(WATER_PIN, sharing), selected = sharing.marker))

    compose.onNodeWithTag(ShifterMapTestTags.MAP).assertIsDisplayed()
    compose.onNodeWithTag(MissionSheetTestTags.TITLE).assertTextEquals("Cleanup")
  }

  private fun pin(phase: MissionPhase, isAssigned: Boolean = true) =
      MissionPin(
          marker = WATER.copy(id = "mission-${phase.name}"),
          phase = phase,
          startTime = "10:00",
          endTime = "11:00",
          startAt = DAY.plusSeconds(10 * 3600L),
          endAt = DAY.plusSeconds(11 * 3600L),
          isAssigned = isAssigned,
      )

  @Test
  fun selectingAMission_raisesItsCard() {
    setContent(LOADED)
    compose.onNodeWithTag(MissionSheetTestTags.SHEET).assertDoesNotExist()

    setSelected(WATER)

    compose.onNodeWithTag(MissionSheetTestTags.SHEET).assertIsDisplayed()
    compose.onNodeWithTag(MissionSheetTestTags.TITLE).assertTextEquals("Water")
  }

  @Test
  fun selectingAMission_opensItsCardCompactAndATapExpandsIt() {
    setContent(LOADED)

    setSelected(WATER)

    compose.onNodeWithTag(MissionSheetTestTags.DETAILS).assertDoesNotExist()
    compose.onNodeWithTag(MissionSheetTestTags.TITLE).performClick()
    compose.onNodeWithTag(MissionSheetTestTags.DETAILS).assertIsDisplayed()
  }

  @Test
  fun reopeningTheCard_opensItCompactAgain() {
    setContent(LOADED.copy(selected = WATER))
    compose.onNodeWithTag(MissionSheetTestTags.TITLE).performClick()
    compose.onNodeWithTag(MissionSheetTestTags.DETAILS).assertIsDisplayed()

    compose.runOnIdle { shownState = shownState.copy(selected = null) }
    compose.onNodeWithTag(MissionSheetTestTags.SHEET).assertDoesNotExist()
    setSelected(WATER)

    compose.onNodeWithTag(MissionSheetTestTags.SHEET).assertIsDisplayed()
    compose.onNodeWithTag(MissionSheetTestTags.DETAILS).assertDoesNotExist()
  }

  @Test
  fun swipingTheCardDown_closesIt() {
    setContent(LOADED.copy(selected = WATER))

    compose.onNodeWithTag(MissionSheetTestTags.SHEET).performTouchInput { swipeDown() }

    compose.runOnIdle { assertEquals(1, closes) }
    // It slides away with its mission, then leaves.
    compose.onNodeWithTag(MissionSheetTestTags.SHEET).assertDoesNotExist()
  }

  @Test
  fun selectedMission_givesItsHoursInTheMapsZone() {
    setContent(LOADED.copy(selected = WATER, zone = ZoneId.of("Asia/Tokyo")))

    // 10:00 UTC, as the pins give it in the same zone.
    compose.onNodeWithTag(NowCardTestTags.HEADLINE).assertTextEquals("At 19:00")
  }

  @Test
  fun reselectingTheMissionWhileItsCardSlidesAway_raisesItAtItsPlace() {
    reselectWhileSliding(WATER)

    compose.onNodeWithTag(MissionSheetTestTags.TITLE).assertTextEquals("Water")
  }

  @Test
  fun selectingAnotherMissionWhileTheCardSlidesAway_raisesItsCardAtItsPlace() {
    reselectWhileSliding(CLEANUP)

    compose.onNodeWithTag(MissionSheetTestTags.TITLE).assertTextEquals("Cleanup")
  }

  /**
   * Swipes the card of [WATER] away, selects [marker] while it slides, and checks its card rises
   * back to where the first one rested, not left where the swipe let go of it.
   */
  private fun reselectWhileSliding(marker: MapMarker) {
    setContent(
        LOADED.copy(
            selected = WATER,
            markers = listOf(WATER, CLEANUP),
            missions = listOf(WATER_PIN, CLEANUP_PIN),
        )
    )
    val sheet = compose.onNodeWithTag(MissionSheetTestTags.SHEET)
    val rest = sheet.getUnclippedBoundsInRoot().top
    compose.mainClock.autoAdvance = false
    sheet.performTouchInput { swipeDown() }
    // Closed, and partway out.
    compose.mainClock.advanceTimeBy(100)
    compose.runOnUiThread { shownState = shownState.copy(selected = marker) }
    compose.mainClock.autoAdvance = true
    compose.waitForIdle()

    assertEquals(1, closes)
    assertEquals(rest.value, sheet.getUnclippedBoundsInRoot().top.value, 0.5f)
  }

  @Test
  fun flingingTheCardDown_closesItBeforeItsDistance() {
    setContent(LOADED.copy(selected = WATER))

    compose.onNodeWithTag(MissionSheetTestTags.SHEET).performTouchInput {
      // Well short of the distance, but let go fast.
      swipeWithVelocity(
          start = Offset(centerX, top + 10f),
          end = Offset(centerX, top + 70f),
          endVelocity = 3_000f,
      )
    }

    compose.runOnIdle { assertEquals(1, closes) }
  }

  @Test
  fun selectedMission_overAnError_showsTheErrorAlone() {
    setContent(LOADED.copy(selected = WATER, error = MapError.OFFLINE))

    compose.onNodeWithTag(MapScreenTestTags.ERROR).assertIsDisplayed()
    compose.onNodeWithTag(MissionSheetTestTags.SHEET).assertDoesNotExist()
  }

  @Test
  fun tappingTheEmptyMap_closesTheCard() {
    val camera = showOnTheMap(LOADED)
    setSelected(WATER)
    // The map only reports taps once it is ready: the camera following the card shows it.
    compose.waitUntilCentred(camera, WATER.position, FOLLOW_ZOOM)

    // Near the top corner, away from the mission's marker in the middle and the card below.
    compose.onNodeWithTag(ShifterMapTestTags.MAP).performTouchInput {
      click(topLeft + Offset(40f, 40f))
    }

    compose.waitUntil(timeoutMillis = 20_000) { closes > 0 }
    compose.onNodeWithTag(MissionSheetTestTags.SHEET).assertDoesNotExist()
  }

  @Test
  fun selectingAMission_movesTheCameraToIt() {
    val camera = showOnTheMap(LOADED)

    setSelected(WATER)

    compose.waitUntilCentred(camera, WATER.position, FOLLOW_ZOOM)
  }

  /** Shows [uiState] like [setContent], on a map that is ready, its camera parked [AWAY]. */
  private fun showOnTheMap(uiState: MapUiState): CameraPositionState {
    lateinit var camera: CameraPositionState
    shownState = uiState
    compose.setContent {
      ShifterTheme {
        camera = rememberCameraPositionState()
        MapContent(
            uiState = shownState,
            onMarkerClick = {},
            onCloseCard = {
              closes++
              shownState = shownState.copy(selected = null)
            },
            onContact = {},
            onRetry = {},
            cameraPositionState = camera,
        )
      }
    }
    awaitTheMap(camera, AWAY)
    return camera
  }

  /** Shows [LOADED] with [marker] selected, as a tap on its pin does. */
  @Test
  fun selectedMission_withoutAMessage_keepsTheButtonsOneGapAboveItsCard() {
    setContent(LOADED)
    setSelected(WATER)

    val button = compose.onNodeWithTag(MapScreenTestTags.RECENTER_BUTTON).getUnclippedBoundsInRoot()
    val card = compose.onNodeWithTag(MissionSheetTestTags.SHEET).getUnclippedBoundsInRoot()

    // The column's 12 dp between them, with no second gap for an empty message host.
    assertEquals(12f, (card.top - button.bottom).value, 0.5f)
  }

  @Test
  fun message_showsBetweenTheButtonsAndTheCard() {
    val messages = SnackbarHostState()
    lateinit var scope: CoroutineScope
    shownState = LOADED.copy(selected = WATER)
    compose.setContent {
      scope = rememberCoroutineScope()
      ShifterTheme {
        MapContent(
            uiState = shownState,
            onMarkerClick = {},
            onCloseCard = {},
            onContact = {},
            onRetry = {},
            snackbarHostState = messages,
        )
      }
    }

    compose.runOnIdle { scope.launch { messages.showSnackbar("No app can show the route") } }

    val button = compose.onNodeWithTag(MapScreenTestTags.RECENTER_BUTTON).getUnclippedBoundsInRoot()
    val message = compose.onNodeWithText("No app can show the route").getUnclippedBoundsInRoot()
    val card = compose.onNodeWithTag(MissionSheetTestTags.SHEET).getUnclippedBoundsInRoot()
    assertTrue("under the buttons", message.top >= button.bottom)
    assertTrue("above the card", message.bottom <= card.top)
  }

  private fun setSelected(marker: MapMarker) {
    compose.runOnIdle { shownState = shownState.copy(selected = marker) }
  }

  @Test
  fun noMissionWithAPlace_saysSo() {
    setContent(LOADED.copy(markers = emptyList()))

    compose.onNodeWithTag(MapScreenTestTags.NO_MISSIONS).assertIsDisplayed()
  }

  @Test
  fun error_offersToRetry() {
    setContent(LOADED.copy(error = MapError.OFFLINE))

    compose.onNodeWithTag(MapScreenTestTags.ERROR).assertIsDisplayed()
    compose.onNodeWithTag(MapScreenTestTags.RETRY_BUTTON).performClick()
    assertEquals(1, retries)
  }

  @Test
  fun missingEvent_isNotRetried() {
    setContent(MapUiState(isLoading = false, error = MapError.EVENT_NOT_FOUND))

    compose.onNodeWithTag(MapScreenTestTags.ERROR).assertIsDisplayed()
    compose.onNodeWithTag(MapScreenTestTags.RETRY_BUTTON).assertDoesNotExist()
  }

  private fun LatLng.isNear(point: GeoPosition) =
      abs(latitude - point.latitude) < 1e-4 && abs(longitude - point.longitude) < 1e-4

  @Test
  fun volunteerAge_fromAnHour_countsWholeHours() {
    assertEquals("59 min", age(59))
    assertEquals("1 h", age(60))
    // Rounded down: the position is at least that old.
    assertEquals("2 h", age(179))
  }

  private fun age(minutesAgo: Long) =
      volunteerAge(
          InstrumentationRegistry.getInstrumentation().targetContext.resources,
          minutesAgo,
      )

  // The dots are drawn into bitmaps inside the native map: this checks the map takes people at a
  // mission's place, the dots themselves are checked in PersonDotTest.
  @Test
  fun loaded_withPeopleAtAMission_showsTheMapWithoutAnyCard() {
    setContent(
        LOADED.copy(missions = listOf(pin(MissionPhase.LIVE))),
        people =
            listOf(
                MapPerson(
                    "alice",
                    PersonRole.VOLUNTEER,
                    "Alice",
                    WATER.position,
                    minutesAgo = 2,
                    isStale = false,
                    channel = ADMIN,
                ),
                MapPerson(
                    "bob",
                    PersonRole.MANAGER,
                    null,
                    HERE,
                    minutesAgo = 12,
                    isStale = true,
                    channel = ADMIN,
                ),
            ),
    )

    compose.onNodeWithTag(ShifterMapTestTags.MAP).assertIsDisplayed()
    compose.onNodeWithTag(MissionSheetTestTags.SHEET).assertDoesNotExist()
    compose.onNodeWithTag(MapScreenTestTags.ERROR).assertDoesNotExist()
  }

  // The label is drawn into a bitmap inside the native map too: this checks the map takes the
  // selected person, the label itself is checked in PersonDotTest.
  @Test
  fun loaded_withAPersonSelected_showsTheMapWithoutAnyCard() {
    setContent(
        LOADED.copy(selectedPersonId = "alice"),
        people =
            listOf(
                MapPerson(
                    "alice",
                    PersonRole.VOLUNTEER,
                    "Alice",
                    WATER.position,
                    minutesAgo = 2,
                    isStale = false,
                    channel = ADMIN,
                )
            ),
    )

    compose.onNodeWithTag(ShifterMapTestTags.MAP).assertIsDisplayed()
    compose.onNodeWithTag(MissionSheetTestTags.SHEET).assertDoesNotExist()
  }

  @Test
  fun selectingAPerson_raisesTheirCard() {
    setContent(LOADED, people = listOf(ALICE))
    compose.onNodeWithTag(PersonSheetTestTags.SHEET).assertDoesNotExist()

    shownState = LOADED.copy(selectedPersonId = ALICE.userId)
    shownPerson = SelectedPerson(ALICE, distanceMeters = 120.0)

    compose.onNodeWithTag(PersonSheetTestTags.SHEET).assertIsDisplayed()
    compose.onNodeWithTag(PersonSheetTestTags.NAME).assertTextEquals("Alice")
    compose.onNodeWithTag(PersonSheetTestTags.DISTANCE).assertTextEquals("120 m away")
    compose.onNodeWithTag(MissionSheetTestTags.SHEET).assertDoesNotExist()
  }

  @Test
  fun contactOnThePersonsCard_opensTheirChannel() {
    setContent(
        LOADED.copy(selectedPersonId = ALICE.userId),
        people = listOf(ALICE),
        selectedPerson = SelectedPerson(ALICE, distanceMeters = null),
    )

    compose.onNodeWithTag(PersonSheetTestTags.CONTACT).performClick()

    compose.runOnIdle { assertEquals(listOf(ADMIN), contacted) }
  }

  @Test
  fun swipingThePersonsCardDown_closesIt() {
    setContent(
        LOADED.copy(selectedPersonId = ALICE.userId),
        people = listOf(ALICE),
        selectedPerson = SelectedPerson(ALICE, distanceMeters = null),
    )

    compose.onNodeWithTag(PersonSheetTestTags.SHEET).performTouchInput { swipeDown() }

    compose.runOnIdle { assertEquals(1, closes) }
    // It slides away with its person, then leaves.
    compose.onNodeWithTag(PersonSheetTestTags.SHEET).assertDoesNotExist()
  }

  @Test
  fun selectedPerson_whileTheMapLoads_keepsTheirCard() {
    setContent(
        MapUiState(selectedPersonId = ALICE.userId),
        people = listOf(ALICE),
        selectedPerson = SelectedPerson(ALICE, distanceMeters = null),
    )

    compose.onNodeWithTag(PersonSheetTestTags.SHEET).assertIsDisplayed()
  }

  @Test
  fun selectedPerson_withoutMissions_replacesTheNoMissionsCardUntilClosed() {
    setContent(
        LOADED.copy(markers = emptyList(), selectedPersonId = ALICE.userId),
        people = listOf(ALICE),
        selectedPerson = SelectedPerson(ALICE, distanceMeters = null),
    )

    compose.onNodeWithTag(PersonSheetTestTags.SHEET).assertIsDisplayed()
    compose.onNodeWithTag(MapScreenTestTags.NO_MISSIONS).assertDoesNotExist()

    compose.onNodeWithTag(PersonSheetTestTags.SHEET).performTouchInput { swipeDown() }

    compose.onNodeWithTag(MapScreenTestTags.NO_MISSIONS).assertIsDisplayed()
  }

  @Test
  fun selectedPerson_whenTheMapFailed_replacesTheErrorCard() {
    setContent(
        MapUiState(isLoading = false, error = MapError.OFFLINE, selectedPersonId = ALICE.userId),
        people = listOf(ALICE),
        selectedPerson = SelectedPerson(ALICE, distanceMeters = null),
    )

    compose.onNodeWithTag(PersonSheetTestTags.SHEET).assertIsDisplayed()
    compose.onNodeWithTag(MapScreenTestTags.ERROR).assertDoesNotExist()
  }

  private companion object {
    val HERE = GeoPosition(46.52, 6.57)
    val ADMIN = ChatChannelId.Admin("event-1")
    val ALICE =
        MapPerson(
            "alice",
            PersonRole.VOLUNTEER,
            "Alice",
            HERE,
            minutesAgo = 2,
            isStale = false,
            channel = ADMIN,
        )
    /** The user, far enough from the event for the camera to tell them apart. */
    val ME = GeoPosition(46.53, 6.60)
    val WATER = MapMarker("mission-1", GeoPosition(46.519, 6.569), "Water", "10:00–11:00 · Stand")
    /** Away from the center the camera opens on. */
    val FOCUS = GeoPosition(46.53, 6.58)
    /** Far from the event and the user, at another zoom than the buttons'. */
    val AWAY: CameraPosition = CameraPosition.fromLatLngZoom(LatLng(0.0, 0.0), 10f)
    /** The zoom the camera follows a mission at from [AWAY]: the least the card zooms to. */
    const val FOLLOW_ZOOM = 16f
    /** Where the loaded event centres the map. */
    val EVENT = GeoPosition(46.52, 6.57)
    val DAY: Instant = Instant.parse("2026-06-01T00:00:00Z")
    val WATER_PIN =
        MissionPin(
            marker = WATER,
            phase = MissionPhase.UPCOMING,
            startTime = "10:00",
            endTime = "11:00",
            startAt = DAY.plusSeconds(10 * 3600L),
            endAt = DAY.plusSeconds(11 * 3600L),
            isAssigned = false,
        )
    val CLEANUP =
        MapMarker("mission-2", GeoPosition(46.521, 6.571), "Cleanup", "10:00–11:00 · Gate")
    val CLEANUP_PIN = WATER_PIN.copy(marker = CLEANUP)
    val LOADED =
        MapUiState(
            center = EVENT,
            markers = listOf(WATER),
            missions = listOf(WATER_PIN),
            now = DAY.plusSeconds(8 * 3600L),
            isLoading = false,
        )
    /** An event with an address alone: no venue position and no located mission. */
    val NO_CENTER = MapUiState(isLoading = false)
  }
}
