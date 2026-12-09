// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.event.EventType
import com.swent.shifter.ui.theme.DarkShifterColors
import com.swent.shifter.ui.theme.LightShifterColors
import com.swent.shifter.ui.theme.ShifterTheme
import com.swent.shifter.ui.theme.md_theme_dark_onSurface
import com.swent.shifter.ui.theme.md_theme_light_onSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EventCoverTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun cover_namesItsTypeInThePill() {
    composeTestRule.setContent {
      ShifterTheme { EventCover(EventType.MUSIC, pillModifier = Modifier.testTag(PILL)) }
    }

    composeTestRule.onNodeWithTag(PILL).assertTextEquals("Music").assertIsDisplayed()
  }

  @Test
  fun eventCover_differsForEveryTypeInBothThemes() {
    listOf(DarkShifterColors, LightShifterColors).forEach { theme ->
      val covers = EventType.entries.map { theme.eventCover(it) }
      assertEquals(EventType.entries.size, covers.map { it.container }.distinct().size)
      assertEquals(EventType.entries.size, covers.map { it.accent }.distinct().size)
    }
  }

  @Test
  fun eventCover_pillTextReachesAAContrastOnItsAccent() {
    listOf(DarkShifterColors, LightShifterColors).forEach { theme ->
      EventType.entries.forEach {
        val cover = theme.eventCover(it)
        val ratio = contrast(cover.onAccent, cover.accent)
        assertTrue("$it: $ratio:1 is below 4.5:1", ratio >= 4.5f)
      }
    }
  }

  @Test
  fun eventCover_titleReachesAAContrastOnItsCover() {
    listOf(
            DarkShifterColors to md_theme_dark_onSurface,
            LightShifterColors to md_theme_light_onSurface,
        )
        .forEach { (theme, title) ->
          EventType.entries.forEach {
            val ratio = contrast(title, theme.eventCover(it).container)
            assertTrue("$it: $ratio:1 is below 4.5:1", ratio >= 4.5f)
          }
        }
  }

  /** The WCAG contrast ratio between two opaque colors. */
  private fun contrast(a: Color, b: Color): Float {
    val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
    return (light + 0.05f) / (dark + 0.05f)
  }

  private companion object {
    const val PILL = "pill"
  }
}
