// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.ui.theme

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.WindowCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.theme.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class EdgeToEdgeTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private fun showTheApp() {
    composeTestRule.runOnUiThread { composeTestRule.activity.enableShifterEdgeToEdge() }
    composeTestRule.setContent { ShifterTheme {} }
    composeTestRule.waitForIdle()
  }

  private fun lightBars(): Boolean {
    val window = composeTestRule.activity.window
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    assertEquals(
        "the status and navigation bars disagree",
        controller.isAppearanceLightStatusBars,
        controller.isAppearanceLightNavigationBars,
    )
    return controller.isAppearanceLightStatusBars
  }

  @Suppress("DEPRECATION")
  @Test
  fun enableShifterEdgeToEdge_makesTheSystemBarsTransparent() {
    showTheApp()

    val window = composeTestRule.activity.window
    assertEquals(Color.TRANSPARENT, window.statusBarColor)
    assertEquals(Color.TRANSPARENT, window.navigationBarColor)
  }

  @Test
  @Config(qualifiers = "notnight")
  fun enableShifterEdgeToEdge_withTheSystemInLightMode_makesTheIconsDark() {
    showTheApp()

    val window = composeTestRule.activity.window
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    assertTrue(controller.isAppearanceLightStatusBars)
    assertTrue(controller.isAppearanceLightNavigationBars)
  }

  @Test
  @Config(qualifiers = "night")
  fun enableShifterEdgeToEdge_withTheSystemInDarkMode_keepsTheIconsLight() {
    showTheApp()

    val window = composeTestRule.activity.window
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    assertFalse(controller.isAppearanceLightStatusBars)
    assertFalse(controller.isAppearanceLightNavigationBars)
  }

  @Test
  @Config(qualifiers = "night")
  fun shifterTheme_setsTheIconsFromTheThemeChosenAndMovesThemWithIt() {
    var choice by mutableStateOf(ThemeChoice.SYSTEM)
    // Set the other way round first, so only applying the theme itself can undo it.
    composeTestRule.runOnUiThread {
      composeTestRule.activity.enableShifterEdgeToEdge(darkTheme = false)
    }
    composeTestRule.setContent { ShifterTheme(choice) {} }
    composeTestRule.waitForIdle()
    assertFalse(lightBars())

    composeTestRule.runOnUiThread { choice = ThemeChoice.LIGHT }
    composeTestRule.waitForIdle()

    assertTrue(lightBars())
  }

  @Test
  @Config(qualifiers = "notnight")
  fun shifterTheme_withTheDarkThemeChosen_keepsTheIconsLight() {
    composeTestRule.runOnUiThread { composeTestRule.activity.enableShifterEdgeToEdge() }
    composeTestRule.setContent { ShifterTheme(ThemeChoice.DARK) {} }
    composeTestRule.waitForIdle()

    assertFalse(lightBars())
  }
}
