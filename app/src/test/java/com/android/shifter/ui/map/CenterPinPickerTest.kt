// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.google.maps.android.compose.CameraPositionState
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The picker drawn over a stand-in map, since the native map cannot be dragged from a Compose test:
 * the stand-in has a button to start a drag, one per point a drag can come to rest on, and one for
 * a rest the camera reaches on its own.
 */
@RunWith(AndroidJUnit4::class)
class CenterPinPickerTest {

  @get:Rule val compose = createComposeRule()

  /** The camera the picker opened the map with. */
  private var camera: CameraPositionState? = null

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
          Button(onClick = { onDragEnd(EPFL) }, Modifier.testTag(REST_EPFL)) { Text("EPFL") }
          Button(onClick = { onDragEnd(OUCHY) }, Modifier.testTag(REST_OUCHY)) { Text("Ouchy") }
          Button(onClick = onMapLoaded, Modifier.testTag(LOAD)) { Text("Load") }
        }
      }

  /** The picker with its selection kept here, as a caller would keep it. */
  private fun show(
      initialSelection: GeoPosition? = null,
      initialCenter: GeoPosition? = null,
      onSelect: (GeoPosition) -> Unit = {},
      enabled: Boolean = true,
      map: CenterPinMap = fakeMap(),
  ) {
    compose.setContent {
      var selected by remember { mutableStateOf(initialSelection) }
      ShifterTheme {
        CenterPinPicker(
            selected = selected,
            onSelect = {
              selected = it
              onSelect(it)
            },
            pinLabel = PIN_LABEL,
            modifier = Modifier,
            initialCenter = initialCenter,
            enabled = enabled,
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
  fun opening_withoutASelection_asksToMoveTheMapUnderThePin() {
    show()

    compose
        .onNodeWithTag(CenterPinPickerTestTags.HINT)
        .assertTextEquals("Move the map to put the place under the pin")
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertTextEquals(PIN_LABEL)
    compose.onNodeWithTag(CenterPinPickerTestTags.CROSS).assertDoesNotExist()
  }

  @Test
  fun opening_disabled_doesNotAskToMoveTheMap() {
    show(enabled = false)

    // The form keeps a disabled map from moving, so the line would ask for what cannot be done.
    compose.onNodeWithTag(CenterPinPickerTestTags.HINT).assertDoesNotExist()
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertTextEquals(PIN_LABEL)
  }

  @Test
  fun dragging_showsTheCrossInsteadOfThePinAndTheLine() {
    show()

    compose.onNodeWithTag(DRAG).performClick()
    compose.waitForIdle()

    compose.onNodeWithTag(CenterPinPickerTestTags.CROSS).assertExists()
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertDoesNotExist()
    compose.onNodeWithTag(CenterPinPickerTestTags.HINT).assertDoesNotExist()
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
    show(initialCenter = EPFL)

    assertEquals(EPFL.toLatLng(), camera?.position?.target)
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
                listOf("Map to pick a place. Move it to put the place under the pin."),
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
