// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How opaque the aerial photo is over the plan, by [photoOpacity]. */
class PhotoOpacityTest {

  @Test
  fun photoOpacity_belowTheRange_isHidden() {
    assertEquals(0f, photoOpacity(13f, MAP_TAB_ZOOMS))
    assertEquals(0f, photoOpacity(15.8f, MAP_TAB_ZOOMS))
  }

  @Test
  fun photoOpacity_aboveTheRange_isWhole() {
    assertEquals(1f, photoOpacity(16.6f, MAP_TAB_ZOOMS))
    assertEquals(1f, photoOpacity(20f, MAP_TAB_ZOOMS))
  }

  @Test
  fun photoOpacity_withinTheRange_isBetween() {
    val opacity = photoOpacity(16.2f, MAP_TAB_ZOOMS)
    assertTrue("$opacity is not between 0 and 1", opacity > 0f && opacity < 1f)
  }

  // Over 8 zooms, each step is one zoom, so the steps fall on exact values.
  @Test
  fun photoOpacity_withinTheRange_fadesInByEighths() {
    assertEquals(0f, photoOpacity(10.5f, EIGHT_ZOOMS))
    assertEquals(0.125f, photoOpacity(11f, EIGHT_ZOOMS))
    assertEquals(0.125f, photoOpacity(11.9f, EIGHT_ZOOMS))
    assertEquals(0.5f, photoOpacity(14f, EIGHT_ZOOMS))
    assertEquals(0.875f, photoOpacity(17.9f, EIGHT_ZOOMS))
  }

  @Test
  fun photoOpacity_growsWithTheZoom() {
    val opacities = (0..80).map { photoOpacity(15.8f + it * 0.01f, MAP_TAB_ZOOMS) }
    assertEquals(opacities.sorted(), opacities)
  }

  @Test
  fun photoOpacity_overASingleZoom_switchesAtIt() {
    assertEquals(0f, photoOpacity(16f, 16f..16f))
    assertEquals(1f, photoOpacity(16.01f, 16f..16f))
  }

  private companion object {
    val MAP_TAB_ZOOMS = 15.8f..16.6f
    val EIGHT_ZOOMS = 10f..18f
  }
}
