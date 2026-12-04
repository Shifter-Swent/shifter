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
import androidx.compose.ui.graphics.vector.ImageVector
import com.swent.shifter.R
import com.swent.shifter.model.event.EventType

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

/** The icon of the type, as the form shows it. */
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
