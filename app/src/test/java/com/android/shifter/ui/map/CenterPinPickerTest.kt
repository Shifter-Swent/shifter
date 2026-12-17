// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.maps.model.CameraPosition
import com.google.maps.android.compose.CameraMoveStartedReason
import com.google.maps.android.compose.CameraPositionState
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The picker drawn over a stand-in map, since the native map cannot be dragged from a Compose test:
 * the stand-in has a button to start a drag, one per point a drag can come to rest on, which moves
 * the camera there as a finger would, and one for a rest the camera reaches on its own.
 */
@RunWith(AndroidJUnit4::class)
class CenterPinPickerTest {

  @get:Rule val compose = createComposeRule()

  /** The camera the picker opened the map with. */
  private var camera: CameraPositionState? = null

  /** The selection, kept here as a caller keeps it, so a test can remove it as Remove does. */
  private lateinit var selection: MutableState<GeoPosition?>

  /** Whether the picker is enabled, which a test turns off as a form does when it saves. */
  private val enabled = mutableStateOf(true)

  /**
   * A stand-in map that reports itself loaded when [loads], as the real one does once it has drawn,
   * and otherwise only once its [LOAD] button is tapped, as it does with no network or no Maps key
   * until the connection is back.
   */
  private fun fakeMap(loads: Boolean = true): CenterPinMap =
      { cameraPositionState, onMapLoaded, onDragStart, onDragEnd ->
        camera = cameraPositionState
        if (loads) LaunchedEffect(Unit) { onMapLoaded() }
        // In a column, so each button is tapped on its own rather than through the one above it.
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
          Button(onClick = onDragStart, Modifier.testTag(DRAG)) { Text("Drag") }
          Button(
              onClick = { cameraPositionState.restOn(EPFL, onDragEnd) },
              Modifier.testTag(REST_EPFL),
          ) {
            Text("EPFL")
          }
          Button(
              onClick = { cameraPositionState.restOn(OUCHY, onDragEnd) },
              Modifier.testTag(REST_OUCHY),
          ) {
            Text("Ouchy")
          }
          Button(onClick = onMapLoaded, Modifier.testTag(LOAD)) { Text("Load") }
        }
      }

  /** Moves the camera to [point], as a drag does, and reports the rest there. */
  private fun CameraPositionState.restOn(point: GeoPosition, onDragEnd: (GeoPosition) -> Unit) {
    position = CameraPosition.fromLatLngZoom(point.toLatLng(), position.zoom)
    onDragEnd(point)
  }

  /** The picker with its selection kept here, as a caller would keep it. */
  private fun show(
      initialSelection: GeoPosition? = null,
      initialCenter: GeoPosition? = null,
      onSelect: (GeoPosition) -> Unit = {},
      enabled: Boolean = true,
      map: CenterPinMap = fakeMap(),
  ) {
    this.enabled.value = enabled
    compose.setContent {
      selection = remember { mutableStateOf(initialSelection) }
      ShifterTheme {
        CenterPinPicker(
            selected = selection.value,
            onSelect = {
              selection.value = it
              onSelect(it)
            },
            pinLabel = PIN_LABEL,
            modifier = Modifier,
            initialCenter = initialCenter,
            enabled = this.enabled.value,
            map = map,
        )
      }
    }
  }

  /** Drags the map and lets it come to rest on the point the [rest] button stands for. */
  private fun drag(rest: String) {
    compose.onNodeWithTag(DRAG).performClick()
    compose.onNodeWithTag(rest).performClick()
    compose.waitForIdle()
  }

  @Test
  fun opening_withoutASelection_asksToMoveTheMapAndShowsNoPin() {
    show()

    compose
        .onNodeWithTag(CenterPinPickerTestTags.HINT)
        .assertTextEquals("Move the map to choose the place")
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertDoesNotExist()
    compose.onNodeWithTag(CenterPinPickerTestTags.CROSS).assertDoesNotExist()
  }

  @Test
  fun opening_disabledWithASelection_showsThePinWithoutTheLine() {
    show(initialSelection = OUCHY, enabled = false)

    // The form keeps a disabled map from moving, so the line would ask for what cannot be done.
    compose.onNodeWithTag(CenterPinPickerTestTags.HINT).assertDoesNotExist()
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertTextEquals(PIN_LABEL)
  }

  @Test
  fun opening_disabledWithoutASelection_showsNothingOnTheMap() {
    show(enabled = false)

    compose.onNodeWithTag(CenterPinPickerTestTags.HINT).assertDoesNotExist()
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertDoesNotExist()
  }

  @Test
  fun dragging_withoutASelection_showsTheCrossInsteadOfTheLine() {
    show()

    compose.onNodeWithTag(DRAG).performClick()
    compose.waitForIdle()

    compose.onNodeWithTag(CenterPinPickerTestTags.CROSS).assertExists()
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertDoesNotExist()
    compose.onNodeWithTag(CenterPinPickerTestTags.HINT).assertDoesNotExist()
  }

  @Test
  fun dragging_withASelection_showsTheCrossInsteadOfThePin() {
    show(initialSelection = OUCHY)
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertTextEquals(PIN_LABEL)
    compose.onNodeWithTag(CenterPinPickerTestTags.CROSS).assertDoesNotExist()

    compose.onNodeWithTag(DRAG).performClick()
    compose.waitForIdle()

    compose.onNodeWithTag(CenterPinPickerTestTags.CROSS).assertExists()
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertDoesNotExist()
  }

  @Test
  fun aDragComingToRest_picksThePointUnderThePin() {
    var chosen: GeoPosition? = null
    show(onSelect = { chosen = it })

    drag(REST_EPFL)

    assertEquals(EPFL, chosen)
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertTextEquals(PIN_LABEL)
    compose.onNodeWithTag(CenterPinPickerTestTags.CROSS).assertDoesNotExist()
    compose.onNodeWithTag(CenterPinPickerTestTags.HINT).assertDoesNotExist()
  }

  @Test
  fun removingTheSelection_hidesThePinUntilTheNextDragPicksAPoint() {
    show(initialSelection = OUCHY)
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertTextEquals(PIN_LABEL)

    // As Remove does.
    selection.value = null
    compose.waitForIdle()
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertDoesNotExist()

    compose.onNodeWithTag(DRAG).performClick()
    compose.waitForIdle()
    compose.onNodeWithTag(CenterPinPickerTestTags.CROSS).assertExists()
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertDoesNotExist()

    compose.onNodeWithTag(REST_EPFL).performClick()
    compose.waitForIdle()
    assertEquals(EPFL, selection.value)
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertTextEquals(PIN_LABEL)
    compose.onNodeWithTag(CenterPinPickerTestTags.CROSS).assertDoesNotExist()
  }

  @Test
  fun aDrag_beforeTheMapLoaded_withoutASelection_showsNoPin() {
    show(map = fakeMap(loads = false))

    drag(REST_EPFL)

    // Nothing was picked, so no pin stands for a place the form does not keep.
    assertNull(selection.value)
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertDoesNotExist()
  }

  @Test
  fun anotherDrag_movesThePoint() {
    var chosen: GeoPosition? = null
    show(onSelect = { chosen = it })

    drag(REST_EPFL)
    drag(REST_OUCHY)

    assertEquals(OUCHY, chosen)
  }

  @Test
  fun theCameraComingToRestOnItsOwn_picksNothing() {
    var chosen: GeoPosition? = null
    show(onSelect = { chosen = it })

    // As the map opens, or once a drag already picked its point.
    compose.onNodeWithTag(REST_EPFL).performClick()
    drag(REST_OUCHY)
    compose.onNodeWithTag(REST_EPFL).performClick()
    compose.waitForIdle()

    assertEquals(OUCHY, chosen)
  }

  @Test
  fun opening_withASelection_opensTheCameraOnItAndPicksNothing() {
    var picks = 0
    show(initialSelection = OUCHY, initialCenter = EPFL, onSelect = { picks++ })

    // The selection wins over the centre the caller suggested, and the line is gone.
    assertEquals(OUCHY.toLatLng(), camera?.position?.target)
    compose.onNodeWithTag(CenterPinPickerTestTags.HINT).assertDoesNotExist()
    assertEquals(0, picks)
  }

  @Test
  fun opening_withOnlyACentre_opensTheCameraThere() {
    // Ouchy rather than EPFL, which is the default place too.
    show(initialCenter = OUCHY)

    assertEquals(OUCHY.toLatLng(), camera?.position?.target)
  }

  @Test
  fun opening_withNothing_opensTheCameraOnTheDefaultPlace() {
    show()

    assertEquals(DEFAULT_CENTER, camera?.position?.target)
  }

  @Test
  fun picker_tellsScreenReadersWhatItIs() {
    show()

    compose
        .onNodeWithTag(CenterPinPickerTestTags.PICKER)
        .assertIsDisplayed()
        .assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ContentDescription,
                listOf("Map to pick a place. Move the map to choose the place."),
            )
        )
  }

  @Test
  fun aDrag_beforeTheMapLoaded_picksNothingAndSaysItIsLoading() {
    var chosen: GeoPosition? = null
    show(onSelect = { chosen = it }, map = fakeMap(loads = false))

    drag(REST_EPFL)

    // A grey map still moves, and its centre is not a place the user saw.
    assertNull(chosen)
    compose
        .onNodeWithTag(CenterPinPickerTestTags.HINT)
        .assertTextEquals("Loading the map… Without a connection, the place can be chosen later.")
  }

  @Test
  fun aDrag_beforeTheMapLoaded_putsTheSelectionBackUnderThePin() {
    var picks = 0
    show(initialSelection = OUCHY, onSelect = { picks++ }, map = fakeMap(loads = false))

    drag(REST_EPFL)
    compose.onNodeWithTag(LOAD).performClick()
    compose.waitForIdle()

    // Once the map shows, the pin stands on the point the form keeps, not where the drag left it.
    assertEquals(0, picks)
    assertEquals(OUCHY, selection.value)
    assertEquals(OUCHY.toLatLng(), camera?.position?.target)
  }

  @Test
  fun aDragComingToRest_afterThePickerWasDisabled_picksNothing() {
    var picks = 0
    show(initialSelection = OUCHY, onSelect = { picks++ })

    // The form starts saving while the camera still settles after the finger left.
    compose.onNodeWithTag(DRAG).performClick()
    enabled.value = false
    compose.waitForIdle()
    compose.onNodeWithTag(REST_EPFL).performClick()
    compose.waitForIdle()

    assertEquals(0, picks)
    assertEquals(OUCHY, selection.value)
    assertEquals(OUCHY.toLatLng(), camera?.position?.target)
  }

  @Test
  fun removingTheSelection_whileTheCameraMoves_isNotUndoneByTheRest() {
    var picks = 0
    show(initialSelection = OUCHY, onSelect = { picks++ })

    compose.onNodeWithTag(DRAG).performClick()
    selection.value = null
    compose.waitForIdle()
    compose.onNodeWithTag(REST_EPFL).performClick()
    compose.waitForIdle()

    assertEquals(0, picks)
    assertNull(selection.value)
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertDoesNotExist()
    compose
        .onNodeWithTag(CenterPinPickerTestTags.HINT)
        .assertTextEquals("Move the map to choose the place")

    // The next drag picks again.
    drag(REST_OUCHY)
    assertEquals(OUCHY, selection.value)
  }

  @Test
  fun reportDrags_reportsTheStartAndTheRestOfAMoveWithTheCentre() {
    val moving = mutableStateOf(false)
    val center = mutableStateOf(EPFL)
    val events = mutableListOf<String>()
    compose.setContent {
      ReportDrags(
          dragged = { moving.value },
          center = { center.value },
          onDragStart = { events += "start" },
          onDragEnd = { events += "end $it" },
      )
    }
    compose.waitForIdle()

    moving.value = true
    compose.waitForIdle()
    center.value = OUCHY
    moving.value = false
    compose.waitForIdle()

    // The first rest is the map opening, which the picker drops as no drag started.
    assertEquals(listOf("end $EPFL", "start", "end $OUCHY"), events)
  }

  @Test
  fun isGestureMove_isTrueOnlyForAMovingCameraAFingerStarted() {
    assertTrue(isGestureMove(true, CameraMoveStartedReason.GESTURE))
    assertFalse(isGestureMove(false, CameraMoveStartedReason.GESTURE))
    CameraMoveStartedReason.entries
        .filter { it != CameraMoveStartedReason.GESTURE }
        .forEach { assertFalse(it.name, isGestureMove(true, it)) }
  }

  @Test
  fun opening_withASelection_onAMapStillLoading_saysItCanBeMovedOnceItShows() {
    show(initialSelection = OUCHY, map = fakeMap(loads = false))

    compose
        .onNodeWithTag(CenterPinPickerTestTags.HINT)
        .assertTextEquals("Place chosen. The map is loading: it can be moved once it shows.")

    compose.onNodeWithTag(LOAD).performClick()
    compose.waitForIdle()

    compose.onNodeWithTag(CenterPinPickerTestTags.HINT).assertDoesNotExist()
  }

  private companion object {
    const val PIN_LABEL = "Event location"
    const val DRAG = "drag"
    const val LOAD = "load"
    const val REST_EPFL = "restEpfl"
    const val REST_OUCHY = "restOuchy"
    val EPFL = GeoPosition(46.5191, 6.5668)
    val OUCHY = GeoPosition(46.5069, 6.6266)
  }
}
