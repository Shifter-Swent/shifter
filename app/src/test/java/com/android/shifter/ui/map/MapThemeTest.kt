// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.R
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The style of the map in each theme of the app. */
@RunWith(AndroidJUnit4::class)
class MapThemeTest {

  @get:Rule val compose = createComposeRule()

  @Test
  fun mapStyle_followsTheTheme() {
    val styles = mutableListOf<Int>()
    compose.setContent {
      ShifterTheme(darkTheme = true) { styles += mapStyle() }
      ShifterTheme(darkTheme = false) { styles += mapStyle() }
    }

    compose.runOnIdle { assertEquals(listOf(R.raw.map_style, R.raw.map_style_light), styles) }
  }
}
