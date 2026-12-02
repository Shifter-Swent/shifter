// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class ShifterThemeTest {

  @get:Rule val compose = createComposeRule()

  @Test
  fun shifterTheme_inDark_providesTheDarkColors() {
    var colors: ShifterColors? = null
    var scheme: ColorScheme? = null
    compose.setContent {
      ShifterTheme(darkTheme = true) {
        colors = MaterialTheme.shifterColors
        scheme = MaterialTheme.colorScheme
      }
    }

    compose.runOnIdle {
      assertEquals(DarkShifterColors, colors)
      assertEquals(md_theme_dark_surface, scheme?.surface)
      // Material's dialogs and pickers draw on it: without it, its default purple.
      assertEquals(md_theme_dark_surfaceContainerHigh, scheme?.surfaceContainerHigh)
    }
  }

  @Test
  fun shifterTheme_inLight_providesTheLightColors() {
    var colors: ShifterColors? = null
    var scheme: ColorScheme? = null
    compose.setContent {
      ShifterTheme(darkTheme = false) {
        colors = MaterialTheme.shifterColors
        scheme = MaterialTheme.colorScheme
      }
    }

    compose.runOnIdle {
      assertEquals(LightShifterColors, colors)
      assertEquals(md_theme_light_surface, scheme?.surface)
      // Material's dialogs and pickers draw on it: without it, its default purple.
      assertEquals(md_theme_light_surfaceContainerHigh, scheme?.surfaceContainerHigh)
    }
  }

  @Test
  @Config(qualifiers = "night")
  fun shifterTheme_followsThePhonesDarkMode() {
    var colors: ShifterColors? = null
    compose.setContent { ShifterTheme { colors = MaterialTheme.shifterColors } }

    compose.runOnIdle { assertEquals(DarkShifterColors, colors) }
  }

  @Test
  @Config(qualifiers = "notnight")
  fun shifterTheme_followsThePhonesLightMode() {
    var colors: ShifterColors? = null
    compose.setContent { ShifterTheme { colors = MaterialTheme.shifterColors } }

    compose.runOnIdle { assertEquals(LightShifterColors, colors) }
  }
}
