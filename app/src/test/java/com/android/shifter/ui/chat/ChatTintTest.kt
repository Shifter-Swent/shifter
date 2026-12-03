// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.swent.shifter.ui.theme.DarkShifterColors
import com.swent.shifter.ui.theme.LightShifterColors
import com.swent.shifter.ui.theme.ShifterColors
import com.swent.shifter.ui.theme.md_theme_dark_surface
import com.swent.shifter.ui.theme.md_theme_light_surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTintTest {

  private val tints = DarkShifterColors.chatTints().map { it.soft }

  // "polygenelubricants" hashes to Int.MIN_VALUE, the edge case of a negative hash.
  private val names =
      listOf("Alice", "Bob", "Chloé", "team_42", "", "Ünïcødé 🎉", "polygenelubricants")

  @Test
  fun chatTint_sameName_givesTheSameTint() {
    names.forEach {
      assertEquals(
          it,
          DarkShifterColors.chatTint(it),
          DarkShifterColors.chatTint(String(it.toCharArray())),
      )
    }
  }

  @Test
  fun chatTint_isOneOfTheChatTints() {
    names.forEach {
      assertTrue(it, DarkShifterColors.chatTint(it) in DarkShifterColors.chatTints())
    }
  }

  @Test
  fun tileBackground_isDarkerThanItsTint() {
    tints.forEach {
      assertTrue("$it", tileBackground(md_theme_dark_surface, it).luminance() < it.luminance())
    }
  }

  // ChatChannelsScreen draws the icon in strong on the tile of soft: the pair that must stay
  // readable, even where the two differ.
  @Test
  fun tileBackground_keepsTheStrongTintReadableOnIt() {
    assertStrongTintsReadable(DarkShifterColors, md_theme_dark_surface)
  }

  @Test
  fun tileBackground_keepsTheStrongTintReadableOnIt_inLight() {
    assertStrongTintsReadable(LightShifterColors, md_theme_light_surface)
  }

  private fun assertStrongTintsReadable(colors: ShifterColors, surface: Color) {
    colors.chatTints().forEach {
      val strong = it.strong.luminance() + 0.05f
      val tile = tileBackground(surface, it.soft).luminance() + 0.05f
      val contrast = maxOf(strong, tile) / minOf(strong, tile)
      assertTrue("$it: $contrast", contrast >= 3f)
    }
  }
}
