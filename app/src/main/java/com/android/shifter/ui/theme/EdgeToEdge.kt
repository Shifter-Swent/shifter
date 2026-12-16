// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.ui.theme

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge

/**
 * Draws [this] activity behind the system bars, which become transparent, with light icons over a
 * dark theme and dark icons over a light one, like the app. Each screen keeps its content clear of
 * the bars with the window insets. Called before `setContent`, then again whenever the theme moves.
 *
 * @param darkTheme the theme the bars are drawn over, or `null` for the phone's own mode, which the
 *   app follows until another theme is chosen.
 */
fun ComponentActivity.enableShifterEdgeToEdge(darkTheme: Boolean? = null) {
  val style =
      when (darkTheme) {
        null -> SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
        true -> SystemBarStyle.dark(Color.TRANSPARENT)
        false -> SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
      }
  enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
}
