// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShifterThemeTest {

  @get:Rule val compose = createComposeRule()

  @Test
  fun shifterTheme_providesTheDarkShifterColors() {
    var colors: ShifterColors? = null
    compose.setContent { ShifterTheme { colors = MaterialTheme.shifterColors } }

    compose.runOnIdle { assertEquals(DarkShifterColors, colors) }
  }
}
