// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Celebration
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Park
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.swent.shifter.R
import com.swent.shifter.model.event.EventType
import com.swent.shifter.ui.theme.LocalDarkTheme

/** The name of the type, as the form, the details and the covers show it. */
@get:StringRes
internal val EventType.label: Int
  get() =
      when (this) {
        EventType.MUSIC -> R.string.event_type_music
        EventType.MARKET -> R.string.event_type_market
        EventType.NATURE -> R.string.event_type_nature
        EventType.FOOD -> R.string.event_type_food
        EventType.SPORT -> R.string.event_type_sport
        EventType.PARTY -> R.string.event_type_party
        EventType.OTHER -> R.string.event_type_other
      }

/** The icon of the type, in the form and on its default cover. */
internal val EventType.icon: ImageVector
  get() =
      when (this) {
        EventType.MUSIC -> Icons.Outlined.MusicNote
        EventType.MARKET -> Icons.Outlined.Storefront
        EventType.NATURE -> Icons.Outlined.Park
        EventType.FOOD -> Icons.Outlined.Restaurant
        EventType.SPORT -> Icons.Outlined.EmojiEvents
        EventType.PARTY -> Icons.Outlined.Celebration
        EventType.OTHER -> Icons.Outlined.Category
      }

/**
 * The colors of a type's default cover: its [container] behind, its [accent] for the icon, the
 * rings and the pill, and [onAccent] for the name in the pill.
 */
data class EventTypeColors(val container: Color, val accent: Color, val onAccent: Color)

private val darkInk = Color(0xFF151D27)
private val white = Color(0xFFFFFFFF)

// Music, Market and Nature come from the Figma (Mockup, Event cover), drawn in dark, with dark
// text on every pill: white on the Music blue is below 4.5:1. The other types follow them, and the
// light variants pair a pale container with a darker accent that carries white text.
private fun darkColors(type: EventType): EventTypeColors =
    when (type) {
      EventType.MUSIC -> EventTypeColors(Color(0xFF1A2A4A), Color(0xFF2F80FF), darkInk)
      EventType.MARKET -> EventTypeColors(Color(0xFF33281A), Color(0xFFE8A33D), darkInk)
      EventType.NATURE -> EventTypeColors(Color(0xFF142C26), Color(0xFF4CC38A), darkInk)
      EventType.FOOD -> EventTypeColors(Color(0xFF3A201F), Color(0xFFF07A6A), darkInk)
      EventType.SPORT -> EventTypeColors(Color(0xFF10303A), Color(0xFF38C2D9), darkInk)
      EventType.PARTY -> EventTypeColors(Color(0xFF2E1F3D), Color(0xFFB78AF0), darkInk)
      EventType.OTHER -> EventTypeColors(Color(0xFF1C2A3A), Color(0xFF95A4BB), darkInk)
    }

private fun lightColors(type: EventType): EventTypeColors =
    when (type) {
      EventType.MUSIC -> EventTypeColors(Color(0xFFDCE8FF), Color(0xFF1F6FE0), white)
      EventType.MARKET -> EventTypeColors(Color(0xFFFFF1D6), Color(0xFF985800), white)
      EventType.NATURE -> EventTypeColors(Color(0xFFDDF5EA), Color(0xFF097651), white)
      EventType.FOOD -> EventTypeColors(Color(0xFFFCE4E1), Color(0xFFB5402F), white)
      EventType.SPORT -> EventTypeColors(Color(0xFFD9F3F7), Color(0xFF0F7570), white)
      EventType.PARTY -> EventTypeColors(Color(0xFFEEE4FB), Color(0xFF7246BF), white)
      EventType.OTHER -> EventTypeColors(Color(0xFFE6ECF3), Color(0xFF4F5F75), white)
    }

/** The cover colors of the type in the current theme. */
internal val EventType.colors: EventTypeColors
  @Composable
  @ReadOnlyComposable
  get() = if (LocalDarkTheme.current) darkColors(this) else lightColors(this)
