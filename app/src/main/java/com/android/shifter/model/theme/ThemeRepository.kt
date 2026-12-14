// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.theme

import kotlinx.coroutines.flow.StateFlow

/**
 * The theme the app draws itself in, as chosen in Settings, in the order Settings offers them.
 * [SYSTEM], the theme of the phone whichever it is, is the one the app starts with.
 */
enum class ThemeChoice {
  SYSTEM,
  DARK,
  LIGHT,
}

/** Whether the app is dark under this choice, [systemInDarkTheme] being the phone's own mode. */
fun ThemeChoice.isDark(systemInDarkTheme: Boolean): Boolean =
    when (this) {
      ThemeChoice.SYSTEM -> systemInDarkTheme
      ThemeChoice.DARK -> true
      ThemeChoice.LIGHT -> false
    }

/**
 * The theme chosen on this phone, kept there and nowhere else: it belongs to the device rather than
 * to the account, so signing in as somebody else, or deleting the account, leaves it alone.
 * [choice] is the one state the whole app follows, the application root and Settings alike, which
 * is what makes a change show everywhere at once.
 */
interface ThemeRepository {

  /** The theme in use, [ThemeChoice.SYSTEM] until another one is chosen. */
  val choice: StateFlow<ThemeChoice>

  /**
   * Keeps [theme] on the phone and applies it, in that order, so what the app draws and what it
   * reopens with never disagree. Throws when it could not be kept, [choice] then unchanged.
   *
   * Called from the thread the tap arrives on, so an implementation does its blocking work off it,
   * and keeps the themes asked for in the order they were asked for.
   */
  suspend fun choose(theme: ThemeChoice)
}
