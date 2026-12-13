// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.theme.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
  fun shifterTheme_tellsWhetherItIsDark() {
    val dark = mutableListOf<Boolean>()
    compose.setContent {
      ShifterTheme(darkTheme = true) { dark += LocalDarkTheme.current }
      ShifterTheme(darkTheme = false) { dark += LocalDarkTheme.current }
    }

    compose.runOnIdle { assertEquals(listOf(true, false), dark) }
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

  @Test
  @Config(qualifiers = "night")
  fun shifterTheme_withThePhoneInDarkMode_isDarkUntilTheLightThemeIsChosen() {
    // Each instance is only equal to itself, so one of them means the screen was kept across the
    // change rather than built again.
    val remembered = mutableSetOf<Any>()

    assertFollows(ThemeChoice.SYSTEM, DarkShifterColors, ThemeChoice.LIGHT, LightShifterColors) {
      remembered += remember { Any() }
    }

    assertEquals(1, remembered.size)
  }

  @Test
  @Config(qualifiers = "notnight")
  fun shifterTheme_withThePhoneInLightMode_isLightUntilTheDarkThemeIsChosen() {
    assertFollows(ThemeChoice.SYSTEM, LightShifterColors, ThemeChoice.DARK, DarkShifterColors)
  }

  /**
   * Draws [content] under [first], whose colors must be [firstColors], then under [then], whose
   * colors must be [thenColors] without the theme being built again. [LocalDarkTheme] follows both,
   * which is what carries the theme to what is not a color, such as the style of the map.
   */
  private fun assertFollows(
      first: ThemeChoice,
      firstColors: ShifterColors,
      then: ThemeChoice,
      thenColors: ShifterColors,
      content: @Composable () -> Unit = {},
  ) {
    var choice by mutableStateOf(first)
    var colors: ShifterColors? = null
    var dark: Boolean? = null
    compose.setContent {
      ShifterTheme(choice) {
        colors = MaterialTheme.shifterColors
        dark = LocalDarkTheme.current
        content()
      }
    }
    compose.runOnIdle {
      assertEquals(firstColors, colors)
      assertEquals(firstColors == DarkShifterColors, dark)
    }

    compose.runOnUiThread { choice = then }

    compose.runOnIdle {
      assertEquals(thenColors, colors)
      assertEquals(thenColors == DarkShifterColors, dark)
    }
  }

  /**
   * Secondary text sits on the screen, on the cards and in the dialogs: 4.5:1 on each (WCAG AA).
   */
  @Test
  fun lightMutedText_isReadableOnEverySurface() {
    listOf(
            md_theme_light_surface,
            md_theme_light_surfaceContainer,
            md_theme_light_surfaceContainerHigh,
        )
        .forEach { surface ->
          val ratio = contrast(LightShifterColors.mutedText, surface)
          assertTrue("$ratio on $surface", ratio >= 4.5f)
        }
  }

  @Test
  fun locationIcon_standsOutOnItsBackgroundInBothThemes() {
    listOf(DarkShifterColors, LightShifterColors).forEach { colors ->
      val ratio = contrast(colors.locationIcon, colors.locationIconBackground)
      assertTrue("$ratio", ratio >= 3f)
    }
  }

  @Test
  fun darkLocationIcon_staysAsReadableAsBeforeTheLightTheme() {
    // The drawable's light blue was 7.33:1 here; the primary blue would drop it to 3.38:1.
    val ratio = contrast(DarkShifterColors.locationIcon, DarkShifterColors.locationIconBackground)
    assertTrue("$ratio", ratio >= 4.5f)
  }

  private fun contrast(a: Color, b: Color): Float {
    val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
    return (light + 0.05f) / (dark + 0.05f)
  }
}
