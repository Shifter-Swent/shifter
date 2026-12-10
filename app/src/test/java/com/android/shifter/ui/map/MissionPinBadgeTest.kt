// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** The "+N" badge of a pin that stands for several missions, and what TalkBack reads for it. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MissionPinBadgeTest {

  @get:Rule val compose = createComposeRule()

  private val pin =
      MissionPin(
          marker = MapMarker("m1", GeoPosition(46.519, 6.569), "Water"),
          phase = MissionPhase.UPCOMING,
          startTime = "10:00",
          endTime = "12:00",
          startAt = Instant.EPOCH,
          endAt = Instant.EPOCH,
          isAssigned = false,
      )

  private fun show(hidden: Int, selected: Boolean = false) = compose.setContent {
    ShifterTheme { MissionPinMarker(pin, selected, hidden) }
  }

  @Test
  fun badge_withOneHiddenMission_saysPlusOne() {
    show(hidden = 1)

    compose.onNodeWithTag(MapPinTestTags.PIN_BADGE).assertIsDisplayed().assertTextEquals("+1")
  }

  @Test
  fun badge_withSeveralHiddenMissions_countsThem() {
    show(hidden = 3)

    compose.onNodeWithTag(MapPinTestTags.PIN_BADGE).assertTextEquals("+3")
  }

  @Test
  fun badge_onASelectedPin_isStillShown() {
    show(hidden = 2, selected = true)

    compose.onNodeWithTag(MapPinTestTags.PIN_BADGE).assertTextEquals("+2")
  }

  @Test
  fun badge_withNoHiddenMission_isNotShown() {
    show(hidden = 0)

    compose.onNodeWithTag(MapPinTestTags.PIN_BADGE).assertDoesNotExist()
  }

  @Test
  fun pin_onlyWithABadge_makesRoomForIt() {
    var hidden by mutableIntStateOf(0)
    compose.setContent { ShifterTheme { MissionPinMarker(pin, selected = false, hidden) } }
    val node = compose.onNodeWithTag(MapPinTestTags.missionPin(MissionPhase.UPCOMING))
    val alone = node.getUnclippedBoundsInRoot()

    hidden = 1
    compose.waitForIdle()
    val stacked = node.getUnclippedBoundsInRoot()

    // The badge's room is above the bubble and on both its sides, so a pin without one taps no
    // wider.
    assertEquals(alone.height + 10.dp, stacked.height)
    assertEquals(alone.width + 20.dp, stacked.width)
  }

  @Test
  fun description_withHiddenMissions_countsThem() {
    var description = ""
    compose.setContent { ShifterTheme { description = missionPinDescription(pin, hidden = 2) } }

    compose.runOnIdle {
      assertEquals("Water, from 10:00 to 12:00, and 2 more at this place", description)
    }
  }

  @Test
  fun description_withNoHiddenMission_isUnchanged() {
    var description = ""
    compose.setContent { ShifterTheme { description = missionPinDescription(pin) } }

    compose.runOnIdle { assertEquals("Water, from 10:00 to 12:00", description) }
  }
}
