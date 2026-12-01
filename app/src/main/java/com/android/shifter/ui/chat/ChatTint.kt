// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.swent.shifter.ui.theme.ShifterColors

/**
 * The tint of a team or a member in the chat: [soft] behind dark text (an avatar, a channel's
 * tile), [strong] for the same tint as a name or an icon on the surface.
 */
internal data class ChatTint(val soft: Color, val strong: Color)

/** The tints of the chat in these colors, in a fixed order. */
internal fun ShifterColors.chatTints(): List<ChatTint> =
    listOf(
        ChatTint(chatTintPink, chatTintPinkStrong),
        ChatTint(chatTintGreen, chatTintGreenStrong),
        ChatTint(chatTintBlue, chatTintBlueStrong),
        ChatTint(chatTintAmber, chatTintAmberStrong),
        ChatTint(chatTintPurple, chatTintPurpleStrong),
        ChatTint(chatTintTeal, chatTintTealStrong),
    )

/**
 * The tint of [key] (a team id or a member's user id), always the same for the same key, so a team
 * or a person keeps their color from one screen and one day to the next. An id rather than a name,
 * so two members with the same name get their own tint, and a renamed one keeps theirs.
 */
internal fun ShifterColors.chatTint(key: String): ChatTint =
    chatTints().let { it[Math.floorMod(key.hashCode(), it.size)] }

/** The background of a tile tinted [tint]: the tint, faint on the [surface]. */
internal fun tileBackground(surface: Color, tint: Color): Color = lerp(surface, tint, 0.18f)
