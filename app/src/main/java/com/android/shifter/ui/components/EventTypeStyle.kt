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
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.swent.shifter.R
import com.swent.shifter.model.event.EventType
import com.swent.shifter.ui.theme.ShifterColors
import com.swent.shifter.ui.theme.shifterColors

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

/** The cover colors of [type] in these colors, the theme's. */
internal fun ShifterColors.eventCover(type: EventType): EventTypeColors =
    when (type) {
      EventType.MUSIC -> EventTypeColors(coverMusic, coverMusicAccent, onCoverAccent)
      EventType.MARKET -> EventTypeColors(coverMarket, coverMarketAccent, onCoverAccent)
      EventType.NATURE -> EventTypeColors(coverNature, coverNatureAccent, onCoverAccent)
      EventType.FOOD -> EventTypeColors(coverFood, coverFoodAccent, onCoverAccent)
      EventType.SPORT -> EventTypeColors(coverSport, coverSportAccent, onCoverAccent)
      EventType.PARTY -> EventTypeColors(coverParty, coverPartyAccent, onCoverAccent)
      EventType.OTHER -> EventTypeColors(coverOther, coverOtherAccent, onCoverAccent)
    }

/** The cover colors of the type in the current theme. */
internal val EventType.colors: EventTypeColors
  @Composable @ReadOnlyComposable get() = MaterialTheme.shifterColors.eventCover(this)
