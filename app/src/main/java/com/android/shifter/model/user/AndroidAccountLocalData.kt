// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

import android.annotation.SuppressLint
import android.content.Context
import com.swent.shifter.model.chat.ReadMarkerRepository
import com.swent.shifter.model.notification.deleteNotificationFiles
import com.swent.shifter.model.sync.SyncTimeRepository
import com.swent.shifter.model.tutorial.deleteTutorialProgress
import java.util.UUID
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The [AccountLocalData] of the app: an account's notification files, its chat read markers, its
 * sync times, the tutorials it has seen, the deletions this phone owes and the accounts that signed
 * out unsynced, written with `commit` and only reported kept once the phone confirms the write.
 * Each account has its own key, so the phone merges the keys an editor names and two deletions
 * written at once cannot discard one another, which a stored set would not. The notifications on
 * screen are left to `NotificationsWhileOpen`, which clears them with a session.
 *
 * @param forgetNotifications runs the cleanup with no notification run in flight and refuses that
 *   account's later runs, so one that read before it cannot write the files back.
 */
class AndroidAccountLocalData(
    private val context: Context,
    private val readMarkers: ReadMarkerRepository,
    private val syncTimes: SyncTimeRepository,
    private val forgetNotifications: suspend (String, suspend () -> Unit) -> Unit,
) : AccountLocalData {

  private val deletions = context.getSharedPreferences(DELETIONS_FILE, Context.MODE_PRIVATE)
  private val unsynced = context.getSharedPreferences(UNSYNCED_FILE, Context.MODE_PRIVATE)

  // Read, check, write and undo under the one lock of the one instance the app builds: a deletion
  // may outlive the screen that started it, so two callers never sit between check and write.
  @Synchronized
  override fun pendingDeletions(): Set<String> =
      deletions.all.keys.filter { it.startsWith(PENDING) }.map { it.removePrefix(PENDING) }.toSet()

  // A refused write is undone in memory too, since commit() changes it before it writes: a mark
  // this process can see but the next one cannot is the one state to avoid. Only a mark this call
  // added is undone, so an attempt that fails never drops an obligation already owed.
  @Synchronized
  override fun startDeletion(uid: String): Boolean =
      uid in pendingDeletions() || put(uid, true).also { if (!it) put(uid, false) }

  override suspend fun clear(uid: String) {
    // Bounded: a run holding the lock must not keep an uncancellable cleanup waiting for ever. A
    // cleanup that gives up throws, so the deletion stays marked and a later launch runs it again.
    val cleared =
        withTimeoutOrNull(LOCK_TIMEOUT_MILLIS) {
          var files = false
          // Outside the engine's lock: no notification run touches it.
          val tutorials = deleteTutorialProgress(context, uid)
          syncTimes.forget(uid)
          forgetNotifications(uid) {
            readMarkers.forget(uid)
            files = deleteNotificationFiles(context, uid)
          }
          files && tutorials
        }
    check(cleared == true) { "The phone still holds something of $uid" }
  }

  @Synchronized
  override fun endDeletion(uid: String): Boolean =
      uid !in pendingDeletions() || put(uid, false).also { if (!it) put(uid, true) }

  // The unsynced mark first: the deletion stays owed while the phone still holds it.
  @Synchronized
  override fun finishDeletion(uid: String): Boolean = forgetUnsynced(uid) && endDeletion(uid)

  @Synchronized override fun unsyncedAccounts(): Set<String> = unsynced.all.keys.toSet()

  // A new mark each time, so a confirmation that comes late for an earlier sign-out never forgets
  // the writes of a later one. A refused write is undone in memory, as for a deletion.
  @Synchronized
  override fun markUnsynced(uid: String): String? {
    val previous = unsynced.getString(uid, null)
    val mark = UUID.randomUUID().toString()
    if (putUnsynced(uid, mark)) return mark
    putUnsynced(uid, previous)
    return null
  }

  @Synchronized
  override fun markSynced(uid: String, mark: String): Boolean =
      unsynced.getString(uid, null) != mark ||
          putUnsynced(uid, null).also { if (!it) putUnsynced(uid, mark) }

  /**
   * `commit` is used for its answer, which neither `apply` nor the KTX `edit` gives: a deletion may
   * not go on past a mark the next process will not find.
   */
  @SuppressLint("ApplySharedPref", "UseKtx")
  private fun put(uid: String, owed: Boolean): Boolean {
    val editor = deletions.edit()
    if (owed) editor.putBoolean(PENDING + uid, true) else editor.remove(PENDING + uid)
    return editor.commit()
  }

  /** Forgets any unsynced mark of [uid], undone in memory if the phone refuses, as [put] is. */
  private fun forgetUnsynced(uid: String): Boolean {
    val mark = unsynced.getString(uid, null) ?: return true
    return putUnsynced(uid, null).also { if (!it) putUnsynced(uid, mark) }
  }

  /** Writes [mark] for [uid], or removes it when `null`, with `commit` as [put] does. */
  @SuppressLint("ApplySharedPref", "UseKtx")
  private fun putUnsynced(uid: String, mark: String?): Boolean {
    val editor = unsynced.edit()
    if (mark != null) editor.putString(uid, mark) else editor.remove(uid)
    return editor.commit()
  }

  private companion object {
    const val DELETIONS_FILE = "account_deletion"
    const val PENDING = "pending_"
    const val UNSYNCED_FILE = "account_unsynced"

    /** How long the notification engine is waited for before the cleanup is left for later. */
    const val LOCK_TIMEOUT_MILLIS = 20_000L
  }
}
