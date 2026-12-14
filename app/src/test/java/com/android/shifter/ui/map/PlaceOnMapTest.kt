// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The place section of the two forms over a stand-in picker: the button to remove the point, and
 * what the box does with the touches meant for the map.
 */
@RunWith(AndroidJUnit4::class)
class PlaceOnMapTest {

  @get:Rule val compose = createComposeRule()

  private var removals = 0
  private var mapTaps = 0
  private val touches = mutableListOf<Boolean>()

  /** Whether the stand-in picker is drawn, so a test can take it out mid-touch. */
  private var showsPicker by mutableStateOf(true)

  private fun show(position: GeoPosition?, enabled: Boolean = true) {
    compose.setContent {
      ShifterTheme {
        if (showsPicker) {
          PlaceOnMap(
              position = position,
              onRemove = { removals++ },
              tags = TAGS,
              modifier = Modifier.size(300.dp),
              enabled = enabled,
              onTouchChange = { touches += it },
          ) { map ->
            Box(map) {
              Button(onClick = { mapTaps++ }, Modifier.testTag(MAP_BUTTON)) { Text("Map") }
            }
          }
        }
      }
    }
  }

  @Test
  fun withoutAPlace_offersNothingToRemove() {
    show(position = null)

    compose.onNodeWithTag(TAGS.map).assertExists()
    compose.onNodeWithTag(TAGS.remove).assertDoesNotExist()
  }

  @Test
  fun withAPlace_removeCallsBack() {
    show(position = OUCHY)

    compose.onNodeWithTag(TAGS.remove).assertTextEquals("Remove the place").performClick()

    assertEquals(1, removals)
  }

  @Test
  fun aFingerOnTheMap_isReportedUntilItLifts() {
    show(position = null)

    compose.onNodeWithTag(TAGS.map).performTouchInput { down(center) }
    assertEquals(listOf(true), touches)
    compose.onNodeWithTag(TAGS.map).performTouchInput { moveBy(percentOffset(0f, 0.1f)) }
    compose.onNodeWithTag(TAGS.map).performTouchInput { up() }

    // Reported once each way, however the finger moves in between.
    assertEquals(listOf(true, false), touches)
  }

  @Test
  fun theMapLeaving_midTouch_reportsTheTouchOver() {
    show(position = null)
    compose.onNodeWithTag(TAGS.map).performTouchInput { down(center) }

    showsPicker = false
    compose.waitForIdle()

    // Otherwise the form would hold its scroll for good.
    assertEquals(listOf(true, false), touches)
  }

  @Test
  fun enabled_letsTheMapTakeItsTouches() {
    show(position = null)

    compose.onNodeWithTag(MAP_BUTTON).performClick()

    assertEquals(1, mapTaps)
  }

  @Test
  fun disabled_blocksTheMapAndRemove() {
    show(position = OUCHY, enabled = false)

    compose.onNodeWithTag(MAP_BUTTON).performClick()

    assertEquals(0, mapTaps)
    assertEquals(emptyList<Boolean>(), touches)
    compose.onNodeWithTag(TAGS.remove).assertIsNotEnabled()
  }

  private companion object {
    val TAGS = PlaceOnMapTestTags(map = "map", remove = "remove")
    const val MAP_BUTTON = "mapButton"
    val OUCHY = GeoPosition(46.5069, 6.6266)
  }
}
