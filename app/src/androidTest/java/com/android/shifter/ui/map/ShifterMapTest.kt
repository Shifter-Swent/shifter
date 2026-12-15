// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.maps.model.CameraPosition
import com.google.maps.android.compose.rememberCameraPositionState
import com.swent.shifter.model.location.GeoPosition
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShifterMapTest {
  @get:Rule val compose = createComposeRule()

  // Tapping a marker happens inside the native map view, which Compose tests can't reach. The
  // missions screen will test what a tap does through its ViewModel.
  @Test
  fun map_isDisplayedWithMarkers() {
    val markers =
        listOf(
            MapMarker("epfl", GeoPosition(46.5191, 6.5668), "EPFL", "Rolex Learning Center"),
            MapMarker("ouchy", GeoPosition(46.5069, 6.6266), "Ouchy"),
        )

    compose.setContent {
      ShifterMap(markers = markers, onMarkerClick = {}, modifier = Modifier.fillMaxSize())
    }

    compose.onNodeWithTag(ShifterMapTestTags.MAP).assertIsDisplayed()
  }

  // The picker's behaviour is covered over a stand-in map by CenterPinPickerTest; this only checks
  // that it draws the real one, with its pin at rest.
  @Test
  fun centerPinPicker_drawsTheRealMap() {
    compose.setContent {
      CenterPinPicker(
          selected = GeoPosition(46.5191, 6.5668),
          onSelect = {},
          pinLabel = "Event location",
          modifier = Modifier.fillMaxSize(),
      )
    }

    compose.onNodeWithTag(ShifterMapTestTags.MAP).assertIsDisplayed()
    compose.onNodeWithTag(CenterPinPickerTestTags.PIN).assertIsDisplayed()
  }

  @Test
  fun map_isDisplayedWithMyPosition() {
    compose.setContent {
      ShifterMap(
          markers = emptyList(),
          onMarkerClick = {},
          modifier = Modifier.fillMaxSize(),
          myPosition = GeoPosition(46.5191, 6.5668),
      )
    }

    compose.onNodeWithTag(ShifterMapTestTags.MAP).assertIsDisplayed()
  }

  // Markers are drawn into bitmaps inside the native map, which Compose tests can't reach, so the
  // dot is checked on its own.
  @Test
  fun myPositionDot_isDisplayed() {
    compose.setContent { MyPositionDot() }

    compose.onNodeWithTag(ShifterMapTestTags.MY_POSITION).assertIsDisplayed()
  }

  /** The map at [zoom] on EPFL, with the photos of the Map tab unless [satelliteZooms] is null. */
  private fun showMapAt(
      zoom: Float,
      satelliteZooms: ClosedFloatingPointRange<Float>? = 15.8f..16.6f,
  ) {
    compose.setContent {
      ShifterMap(
          markers = emptyList(),
          onMarkerClick = {},
          modifier = Modifier.fillMaxSize(),
          cameraPositionState =
              rememberCameraPositionState {
                position = CameraPosition.fromLatLngZoom(DEFAULT_CENTER, zoom)
              },
          satelliteZooms = satelliteZooms,
      )
    }
  }

  @Test
  fun zoomedIn_showsThePhotoAttribution() {
    showMapAt(zoom = 17f)

    compose.onNodeWithTag(ShifterMapTestTags.PHOTO_ATTRIBUTION).assertIsDisplayed()
    compose.onNodeWithText("© swisstopo").assertIsDisplayed()
  }

  @Test
  fun fadingIn_showsThePhotoAttribution() {
    showMapAt(zoom = 16.2f)

    compose.onNodeWithTag(ShifterMapTestTags.PHOTO_ATTRIBUTION).assertIsDisplayed()
  }

  @Test
  fun zoomedOut_hidesThePhotoAttribution() {
    showMapAt(zoom = 15f)

    compose.onNodeWithTag(ShifterMapTestTags.MAP).assertIsDisplayed()
    compose.onNodeWithTag(ShifterMapTestTags.PHOTO_ATTRIBUTION).assertDoesNotExist()
  }

  @Test
  fun withoutPhotos_hidesThePhotoAttribution() {
    showMapAt(zoom = 17f, satelliteZooms = null)

    compose.onNodeWithTag(ShifterMapTestTags.MAP).assertIsDisplayed()
    compose.onNodeWithTag(ShifterMapTestTags.PHOTO_ATTRIBUTION).assertDoesNotExist()
  }
}
