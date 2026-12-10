// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.tutorial

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.swent.shifter.model.user.UserMode

/**
 * Which modes' tutorial this phone has already opened by itself for each account, so that each
 * opens once: the first time the account chooses a mode, at sign-up or in Settings. Signing in to a
 * saved mode does not open it. Settings replays it whenever asked, whatever is saved here.
 *
 * Kept on the phone, one file per account, rather than on the profile, so nothing is written to
 * Firestore for it: an account choosing the mode again on another phone sees it there again.
 */
class TutorialProgress(private val context: Context) {

  /** Whether the tutorial of [mode] has already opened by itself for [userId] on this phone. */
  fun isSeen(userId: String, mode: UserMode): Boolean =
      preferences(userId).getBoolean(mode.name, false)

  /** Saves that the tutorial of [mode] has opened for [userId], so it opens by itself only once. */
  fun markSeen(userId: String, mode: UserMode) {
    preferences(userId).edit { putBoolean(mode.name, true) }
  }

  private fun preferences(userId: String): SharedPreferences =
      context.getSharedPreferences(fileOf(userId), Context.MODE_PRIVATE)
}

/**
 * Deletes the tutorial progress of [userId], and of nobody else, when their account is gone, and
 * answers whether the phone holds nothing of it any more.
 */
internal fun deleteTutorialProgress(context: Context, userId: String): Boolean =
    context.deleteSharedPreferences(fileOf(userId))

/** The preferences file of [userId]: each account has its own, so accounts never mix. */
private fun fileOf(userId: String) = "tutorial_progress_$userId"
