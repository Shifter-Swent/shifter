// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.ui.theme

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import com.swent.shifter.model.theme.ThemeChoice
import com.swent.shifter.model.theme.isDark

private val DarkColorScheme =
    darkColorScheme(
        primary = md_theme_dark_primary,
        onPrimary = md_theme_dark_onPrimary,
        primaryContainer = md_theme_dark_primaryContainer,
        onPrimaryContainer = md_theme_dark_onPrimaryContainer,
        secondary = md_theme_dark_secondary,
        onSecondary = md_theme_dark_onSecondary,
        secondaryContainer = md_theme_dark_secondaryContainer,
        onSecondaryContainer = md_theme_dark_onSecondaryContainer,
        tertiary = md_theme_dark_tertiary,
        onTertiary = md_theme_dark_onTertiary,
        tertiaryContainer = md_theme_dark_tertiaryContainer,
        onTertiaryContainer = md_theme_dark_onTertiaryContainer,
        error = md_theme_dark_error,
        onError = md_theme_dark_onError,
        errorContainer = md_theme_dark_errorContainer,
        onErrorContainer = md_theme_dark_onErrorContainer,
        outline = md_theme_dark_outline,
        background = md_theme_dark_background,
        onBackground = md_theme_dark_onBackground,
        surface = md_theme_dark_surface,
        onSurface = md_theme_dark_onSurface,
        surfaceVariant = md_theme_dark_surfaceVariant,
        onSurfaceVariant = md_theme_dark_onSurfaceVariant,
        surfaceContainer = md_theme_dark_surfaceContainer,
        surfaceContainerLowest = md_theme_dark_surfaceContainerLowest,
        surfaceContainerLow = md_theme_dark_surfaceContainerLow,
        surfaceContainerHigh = md_theme_dark_surfaceContainerHigh,
        surfaceContainerHighest = md_theme_dark_surfaceContainerHighest,
        surfaceDim = md_theme_dark_surfaceDim,
        surfaceBright = md_theme_dark_surfaceBright,
        inverseSurface = md_theme_dark_inverseSurface,
        inverseOnSurface = md_theme_dark_inverseOnSurface,
        inversePrimary = md_theme_dark_inversePrimary,
        surfaceTint = md_theme_dark_surfaceTint,
        outlineVariant = md_theme_dark_outlineVariant,
        scrim = md_theme_dark_scrim,
    )

private val LightColorScheme =
    lightColorScheme(
        primary = md_theme_light_primary,
        onPrimary = md_theme_light_onPrimary,
        primaryContainer = md_theme_light_primaryContainer,
        onPrimaryContainer = md_theme_light_onPrimaryContainer,
        secondary = md_theme_light_secondary,
        onSecondary = md_theme_light_onSecondary,
        secondaryContainer = md_theme_light_secondaryContainer,
        onSecondaryContainer = md_theme_light_onSecondaryContainer,
        tertiary = md_theme_light_tertiary,
        onTertiary = md_theme_light_onTertiary,
        tertiaryContainer = md_theme_light_tertiaryContainer,
        onTertiaryContainer = md_theme_light_onTertiaryContainer,
        error = md_theme_light_error,
        onError = md_theme_light_onError,
        errorContainer = md_theme_light_errorContainer,
        onErrorContainer = md_theme_light_onErrorContainer,
        outline = md_theme_light_outline,
        background = md_theme_light_background,
        onBackground = md_theme_light_onBackground,
        surface = md_theme_light_surface,
        onSurface = md_theme_light_onSurface,
        surfaceVariant = md_theme_light_surfaceVariant,
        onSurfaceVariant = md_theme_light_onSurfaceVariant,
        surfaceContainer = md_theme_light_surfaceContainer,
        surfaceContainerLowest = md_theme_light_surfaceContainerLowest,
        surfaceContainerLow = md_theme_light_surfaceContainerLow,
        surfaceContainerHigh = md_theme_light_surfaceContainerHigh,
        surfaceContainerHighest = md_theme_light_surfaceContainerHighest,
        surfaceDim = md_theme_light_surfaceDim,
        surfaceBright = md_theme_light_surfaceBright,
        inverseSurface = md_theme_light_inverseSurface,
        inverseOnSurface = md_theme_light_inverseOnSurface,
        inversePrimary = md_theme_light_inversePrimary,
        surfaceTint = md_theme_light_surfaceTint,
        outlineVariant = md_theme_light_outlineVariant,
        scrim = md_theme_light_scrim,
    )

/**
 * The app's theme, light or dark like the phone, with every text in Satoshi ([ShifterTypography])
 * and Shifter's own colors in [MaterialTheme.shifterColors]. The system bars are set up once by
 * [enableShifterEdgeToEdge], which this overload leaves alone.
 */
@Composable
fun ShifterTheme(content: @Composable () -> Unit) {
  ShifterTheme(darkTheme = isSystemInDarkTheme(), content = content)
}

/**
 * The app's theme under [choice]: dark, light, or the phone's own mode. Everything the theme
 * reaches follows a new choice at once, the colors, [LocalDarkTheme] and the system bars alike,
 * without the activity being recreated, so no screen loses what it holds.
 *
 * The bars belong to the window rather than to the composition, so they are set from an effect
 * keyed on the theme and the activity: once the composition is applied, before the frame is drawn,
 * and again only when [choice] or the phone's mode moves. There is nothing to undo when it leaves,
 * since the next activity sets them for itself. Outside an activity, as in a `@Preview`, only the
 * colors change.
 */
@Composable
fun ShifterTheme(choice: ThemeChoice, content: @Composable () -> Unit) {
  val darkTheme = choice.isDark(isSystemInDarkTheme())
  val activity = LocalActivity.current as? ComponentActivity
  DisposableEffect(activity, darkTheme) {
    activity?.enableShifterEdgeToEdge(darkTheme)
    onDispose {}
  }
  ShifterTheme(darkTheme = darkTheme, content = content)
}

/**
 * Whether the current [ShifterTheme] is dark, for what is not a color, such as the style of the
 * map. It is the theme's, not the phone's: a preview or a part drawn in the dark theme sees `true`.
 * Outside a [ShifterTheme], `true`, like the dark colors of `LocalShifterColors`.
 */
val LocalDarkTheme = staticCompositionLocalOf { true }

/** The app's theme, dark if [darkTheme] and light otherwise, whatever the phone's mode. */
@Composable
internal fun ShifterTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
  val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
  val shifterColors = if (darkTheme) DarkShifterColors else LightShifterColors

  CompositionLocalProvider(
      LocalShifterColors provides shifterColors,
      LocalDarkTheme provides darkTheme,
  ) {
    MaterialTheme(colorScheme = colorScheme, typography = ShifterTypography, content = content)
  }
}
