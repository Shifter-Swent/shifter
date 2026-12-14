// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.theme

import android.content.Context
import android.content.SharedPreferences
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The [ThemeRepository] of the app, in the SharedPreferences file [preferences], as
 * `TutorialProgress` keeps the tutorials seen. The file is read once, when this is built, so the
 * application root knows the theme before its first frame: read later, it would draw the phone's
 * theme first and switch in front of the user. The app passes the file of [of]; a test passes one
 * of its own, or preferences that cannot write, and may write them on a dispatcher of its own.
 */
class SharedPreferencesThemeRepository(
    private val preferences: SharedPreferences,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ThemeRepository {

  /** Held while the file is written and the theme applied, so the two always end up agreeing. */
  private val writing = Mutex()

  private val state = MutableStateFlow(stored())

  override val choice: StateFlow<ThemeChoice> = state.asStateFlow()

  /**
   * Writes [theme] to the file, then applies it, both under one lock, so the file and the theme
   * being drawn never disagree. The lock is taken on the caller's thread, before the write is
   * handed to the IO dispatcher: handed over first, two taps made in a row would race for it on a
   * pool of threads, and the earlier one could win. Nothing here can be cancelled, so a change
   * waiting for the lock is written too rather than dropped, and the theme asked for last is the
   * one kept; the wait is bounded by the taps already made, one file write each.
   *
   * `commit` rather than `apply`, since a failure has to be told. It answers `false` instead of
   * throwing, and leaves what it could not write in the preferences' own memory, which is why the
   * file is read once in [stored] and never again: the next start reads it and finds the theme that
   * really was kept. The KTX `edit` is left alone for the same reason: it throws away what `commit`
   * answers, which is the very failure to be told of.
   */
  @Suppress("UseKtx")
  override suspend fun choose(theme: ThemeChoice) =
      withContext(NonCancellable) {
        writing.withLock {
          withContext(io) {
            if (!preferences.edit().putString(KEY, theme.name).commit()) {
              throw IOException("Could not keep the theme on this phone")
            }
            state.value = theme
          }
        }
      }

  /** The theme in the file, [ThemeChoice.SYSTEM] when none was kept or the name is unknown. */
  private fun stored(): ThemeChoice {
    val name = preferences.getString(KEY, null)
    return ThemeChoice.entries.firstOrNull { it.name == name } ?: ThemeChoice.SYSTEM
  }

  companion object {
    /** The file of the app, which holds nothing of the account, so no sign-out empties it. */
    private const val FILE = "theme"

    private const val KEY = "choice"

    /** The repository of the app, on the file of [context]'s application. */
    fun of(context: Context): SharedPreferencesThemeRepository =
        SharedPreferencesThemeRepository(
            context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        )
  }
}
