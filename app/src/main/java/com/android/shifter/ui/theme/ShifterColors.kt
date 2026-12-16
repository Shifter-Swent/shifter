// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Shifter's own colors, the ones Material's color scheme has no role for. They come from the theme
 * like the color scheme, read with [MaterialTheme.shifterColors], so they can change with it. Each
 * field has the name of its variable in the Figma ("Shifter colors" collection, `shifterColors/…`).
 */
@Immutable
data class ShifterColors(
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val inputBackground: Color,
    val mutedText: Color,
    /** Muted text on the primary blue, such as the time of the user's own message. */
    val onPrimaryMuted: Color,
    /** Text that is there but has nothing behind it, such as a day without missions. */
    val dimmedText: Color,
    val tabInactive: Color,
    val divider: Color,
    val avatarBackground: Color,
    val signoutOutline: Color,
    /**
     * Behind a menu floating over a card: a step above it in the dark theme, and the card's own
     * white in the light one, where nothing sits above white and a faint shadow lifts it instead.
     */
    val menuBackground: Color,
    val locationIconBackground: Color,
    /** The location icon of Settings, on [locationIconBackground]. */
    val locationIcon: Color,
    // The week grid of shifts: its own tones, darker than the surfaces, so a grid of dozens of
    // cells stays readable. A slot the volunteers already chose uses primaryContainer, and the line
    // between two cells divider.
    val shiftOpen: Color,
    val shiftClosed: Color,
    /** A slot the organizer can still open, a shade above a closed one so the "+" invites a tap. */
    val shiftOpenable: Color,
    /** The line inside a block of slots that carries on past a cell, fainter than a grid line. */
    val shiftJoin: Color,
    val onShiftLocked: Color,
    /** The background of a channel, a shade darker than the surface so its bubbles stand out. */
    val chatBackground: Color,
    // Announcements: the warning amber for the author, an amber card that keeps the usual text
    // readable on it, a faint amber for its border, and a dimmed amber for the time.
    val announcement: Color,
    /** An icon or text on [announcement]. */
    val onAnnouncement: Color,
    val announcementContainer: Color,
    val announcementBorder: Color,
    val announcementMuted: Color,
    val onAnnouncementContainer: Color,
    // The tints of the chat, one per team or person, soft enough to carry dark text as an avatar or
    // a tile. Their strong variant is the same tint as a name or an icon on the surface.
    val chatTintPink: Color,
    val chatTintGreen: Color,
    val chatTintBlue: Color,
    val chatTintAmber: Color,
    val chatTintPurple: Color,
    val chatTintTeal: Color,
    val chatTintPinkStrong: Color,
    val chatTintGreenStrong: Color,
    val chatTintBlueStrong: Color,
    val chatTintAmberStrong: Color,
    val chatTintPurpleStrong: Color,
    val chatTintTealStrong: Color,
    /** The initial on a chat tint, in an avatar. */
    val onChatTint: Color,
    // The default covers of the event types: a container behind each cover, and an accent for its
    // icon, its rings and its pill, carrying [onCoverAccent].
    val coverMusic: Color,
    val coverMarket: Color,
    val coverNature: Color,
    val coverFood: Color,
    val coverSport: Color,
    val coverParty: Color,
    val coverOther: Color,
    val coverMusicAccent: Color,
    val coverMarketAccent: Color,
    val coverNatureAccent: Color,
    val coverFoodAccent: Color,
    val coverSportAccent: Color,
    val coverPartyAccent: Color,
    val coverOtherAccent: Color,
    /** The name of the type in a cover's pill, on every cover accent. */
    val onCoverAccent: Color,
    /**
     * Behind the buttons drawn over a cover photo ("Change", the bin): dark in both themes, so they
     * read on any photo, light or dark.
     */
    val photoActionBackground: Color,
    /** The label and icon of the buttons on [photoActionBackground]. */
    val onPhotoAction: Color,
)

private val chatTintPink = Color(0xFFF4B4B4)
private val chatTintGreen = Color(0xFFB5E3A8)
private val chatTintBlue = Color(0xFFAFC6F7)
private val chatTintAmber = Color(0xFFF2D28C)
private val chatTintPurple = Color(0xFFD3B8F2)
private val chatTintTeal = Color(0xFF9EDCDC)

/** The dark text on the pastel chat tints, the same in both themes. */
private val chatInk = Color(0xFF151D27)

/** The amber of warnings, shared in dark by the announcements. */
private val amber = Color(0xFFF5A623)

/** The app's own colors in the dark theme. */
val DarkShifterColors =
    ShifterColors(
        success = Color(0xFF34D399),
        successContainer = Color(0xFF0D3D24),
        warning = amber,
        warningContainer = Color(0xFF2A2000),
        inputBackground = Color(0xFF101722),
        mutedText = Color(0xFF6B85A1),
        onPrimaryMuted = Color(0xB3D6E6FF),
        dimmedText = Color(0xFF3D4F66),
        tabInactive = Color(0xFF4A5E78),
        divider = Color(0xFF2A3547),
        avatarBackground = Color(0xFF2F3E55),
        signoutOutline = Color(0xFF493044),
        menuBackground = md_theme_dark_surfaceContainerHigh,
        locationIconBackground = Color(0xFF203452),
        locationIcon = Color(0xFF9FC9FF),
        shiftOpen = Color(0xFF1C365E),
        shiftClosed = Color(0xFF18212D),
        shiftOpenable = Color(0xFF1A2433),
        shiftJoin = Color(0xFF15294A),
        onShiftLocked = Color(0xFFCFE0FF),
        chatBackground = Color(0xFF10171F),
        announcement = amber,
        onAnnouncement = md_theme_dark_surface,
        announcementContainer = Color(0xFF342C1C),
        announcementBorder = amber.copy(alpha = 0.15f),
        announcementMuted = Color(0xFFA8916A),
        onAnnouncementContainer = Color(0xFFF7F9FF),
        chatTintPink = chatTintPink,
        chatTintGreen = chatTintGreen,
        chatTintBlue = chatTintBlue,
        chatTintAmber = chatTintAmber,
        chatTintPurple = chatTintPurple,
        chatTintTeal = chatTintTeal,
        // On the dark surface, the soft tints already read well as a name.
        chatTintPinkStrong = chatTintPink,
        chatTintGreenStrong = chatTintGreen,
        chatTintBlueStrong = chatTintBlue,
        chatTintAmberStrong = chatTintAmber,
        chatTintPurpleStrong = chatTintPurple,
        chatTintTealStrong = chatTintTeal,
        onChatTint = chatInk,
        // Music, Market and Nature come from the Figma (Mockup, Event cover), the others follow.
        // Dark text on every accent: white on the Music blue is below 4.5:1.
        coverMusic = Color(0xFF1A2A4A),
        coverMarket = Color(0xFF33281A),
        coverNature = Color(0xFF142C26),
        coverFood = Color(0xFF3A201F),
        coverSport = Color(0xFF10303A),
        coverParty = Color(0xFF2E1F3D),
        coverOther = Color(0xFF283A52),
        coverMusicAccent = Color(0xFF2F80FF),
        coverMarketAccent = Color(0xFFE8A33D),
        coverNatureAccent = Color(0xFF4CC38A),
        coverFoodAccent = Color(0xFFF07A6A),
        coverSportAccent = Color(0xFF38C2D9),
        coverPartyAccent = Color(0xFFB78AF0),
        coverOtherAccent = Color(0xFF95A4BB),
        onCoverAccent = md_theme_dark_surface,
        photoActionBackground = Color(0x99000000),
        onPhotoAction = Color(0xFFFFFFFF),
    )

/** The amber of warnings in light, darker so it reads on a light surface and on its containers. */
private val lightAmber = Color(0xFF985800)

/**
 * The app's own colors in the light theme. The chat keeps its pastel tints behind dark text, and
 * its names and icons take a darker strong variant, readable on the light surface.
 */
val LightShifterColors =
    ShifterColors(
        success = Color(0xFF097651),
        successContainer = Color(0xFFDDF5EA),
        warning = lightAmber,
        warningContainer = Color(0xFFFFF1D6),
        inputBackground = Color(0xFFEEF2F7),
        mutedText = Color(0xFF5F7086),
        onPrimaryMuted = Color(0xBFFFFFFF),
        dimmedText = Color(0xFFA6B2C2),
        tabInactive = Color(0xFF7D8CA1),
        divider = Color(0xFFDDE3EB),
        avatarBackground = Color(0xFFDCE3EC),
        signoutOutline = Color(0xFFE8B4BE),
        menuBackground = md_theme_light_surfaceContainer,
        locationIconBackground = Color(0xFFDCE8FF),
        locationIcon = md_theme_light_primary,
        shiftOpen = Color(0xFFCFE0FF),
        shiftClosed = Color(0xFFEEF1F5),
        shiftOpenable = Color(0xFFE4E9F0),
        shiftJoin = Color(0xFFB7CEF5),
        onShiftLocked = Color(0xFF123A78),
        chatBackground = Color(0xFFEEF2F7),
        announcement = lightAmber,
        onAnnouncement = Color(0xFFFFFFFF),
        announcementContainer = Color(0xFFFFF4DE),
        announcementBorder = amber.copy(alpha = 0.35f),
        announcementMuted = Color(0xFF7A5A1E),
        onAnnouncementContainer = md_theme_light_onSurface,
        chatTintPink = chatTintPink,
        chatTintGreen = chatTintGreen,
        chatTintBlue = chatTintBlue,
        chatTintAmber = chatTintAmber,
        chatTintPurple = chatTintPurple,
        chatTintTeal = chatTintTeal,
        chatTintPinkStrong = Color(0xFFB83A62),
        chatTintGreenStrong = Color(0xFF2B7A3A),
        chatTintBlueStrong = Color(0xFF2F5BBE),
        chatTintAmberStrong = Color(0xFF8A5E00),
        chatTintPurpleStrong = Color(0xFF7246BF),
        chatTintTealStrong = Color(0xFF0F7570),
        onChatTint = chatInk,
        // A pale container and a darker accent that carries white text.
        coverMusic = Color(0xFFDCE8FF),
        coverMarket = Color(0xFFFFF1D6),
        coverNature = Color(0xFFDDF5EA),
        coverFood = Color(0xFFFCE4E1),
        coverSport = Color(0xFFD9F3F7),
        coverParty = Color(0xFFEEE4FB),
        coverOther = Color(0xFFD3DCE7),
        coverMusicAccent = Color(0xFF1F6FE0),
        coverMarketAccent = Color(0xFF985800),
        coverNatureAccent = Color(0xFF097651),
        coverFoodAccent = Color(0xFFB5402F),
        coverSportAccent = Color(0xFF0F7570),
        coverPartyAccent = Color(0xFF7246BF),
        coverOtherAccent = Color(0xFF4F5F75),
        onCoverAccent = Color(0xFFFFFFFF),
        photoActionBackground = Color(0x99000000),
        onPhotoAction = Color(0xFFFFFFFF),
    )

/** The [ShifterColors] of the theme around, dark outside a [ShifterTheme]. */
val LocalShifterColors = staticCompositionLocalOf { DarkShifterColors }

/** Shifter's own colors in the current theme, next to [MaterialTheme.colorScheme]. */
val MaterialTheme.shifterColors: ShifterColors
  @Composable @ReadOnlyComposable get() = LocalShifterColors.current
