// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.tutorial

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.swent.shifter.model.user.UserMode

/**
 * Which modes' tutorial this phone has already opened by itself, so that each opens once: the first
 * time a mode is chosen on this phone, at sign-up or in Settings. Signing in to a saved mode does
 * not open it. Settings replays it whenever asked, whatever is saved here.
 *
 * Kept on the phone rather than on the profile, so nothing is written to Firestore for it: a second
 * account choosing a mode this phone has already shown does not see it again.
 */
class TutorialProgress(private val preferences: SharedPreferences) {

  /** Whether the tutorial of [mode] has already opened by itself on this phone. */
  fun isSeen(mode: UserMode): Boolean = preferences.getBoolean(mode.name, false)

  /** Saves that the tutorial of [mode] has opened, so it does not open by itself again. */
  fun markSeen(mode: UserMode) {
    preferences.edit { putBoolean(mode.name, true) }
  }

  companion object {
    private const val PREFERENCES = "tutorial_progress"

    /** The progress of the app, kept in its own preferences file. */
    fun of(context: Context): TutorialProgress =
        TutorialProgress(context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE))
  }
}
