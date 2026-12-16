// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import com.swent.shifter.model.chat.ReadMarkerRepository
import com.swent.shifter.model.notification.deleteNotificationFiles
import com.swent.shifter.model.sync.SyncTimeRepository
import com.swent.shifter.model.tutorial.deleteTutorialProgress
import java.util.UUID
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The [AccountLocalData] of the app: an account's notification files, its chat read markers, its
 * sync times, the tutorials it has seen, the deletions this phone owes, the caches they left to
 * clear, the accounts it knows were deleted and the accounts that signed out unsynced, written with
 * `commit` and only reported kept once the phone confirms the write. Each account has its own key,
 * so the phone merges the keys an editor names and two deletions written at once cannot discard one
 * another, which a stored set would not. The notifications on screen are left to
 * `NotificationsWhileOpen`, which clears them with a session.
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
  @Synchronized override fun pendingDeletions(): Set<String> = withPrefix(PENDING)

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

  // The unsynced mark first: the deletion stays owed while the phone still holds it. Then one
  // write forgets the deletion and marks the cache, so the phone never holds one without the other.
  @Synchronized
  override fun finishDeletion(uid: String): Boolean {
    if (!forgetUnsynced(uid)) return false
    val owed = uid in pendingDeletions()
    val marked = deletions.contains(CACHE + uid)
    val finished = commitDeletions {
      remove(PENDING + uid)
      putBoolean(CACHE + uid, true)
    }
    if (finished) return true
    // Undone in memory, as for a start: only what this call changed is put back.
    commitDeletions {
      if (owed) putBoolean(PENDING + uid, true)
      if (!marked) remove(CACHE + uid)
    }
    return false
  }

  @Synchronized override fun cachesToClear(): Set<String> = withPrefix(CACHE)

  // Undone in memory if refused, as for a start: only the marks this call removed are put back.
  @Synchronized
  override fun cacheCleared(uids: Set<String>): Boolean {
    val removed = uids intersect cachesToClear()
    if (removed.isEmpty()) return true
    if (commitDeletions { removed.forEach { remove(CACHE + it) } }) return true
    commitDeletions { removed.forEach { putBoolean(CACHE + it, true) } }
    return false
  }

  @Synchronized override fun knownDeleted(): Set<String> = withPrefix(DELETED)

  @Synchronized
  override fun rememberDeleted(uids: Set<String>): Boolean {
    val added = uids - knownDeleted()
    if (added.isEmpty()) return true
    if (commitDeletions { added.forEach { putBoolean(DELETED + it, true) } }) return true
    commitDeletions { added.forEach { remove(DELETED + it) } }
    return false
  }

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
  private fun put(uid: String, owed: Boolean): Boolean = commitDeletions {
    if (owed) putBoolean(PENDING + uid, true) else remove(PENDING + uid)
  }

  /** The accounts named by the keys of the deletions file that start with [prefix]. */
  private fun withPrefix(prefix: String): Set<String> =
      deletions.all.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet()

  /** Writes [change] to the deletions file in one `commit`, with its answer, as [put] needs. */
  @SuppressLint("ApplySharedPref", "UseKtx")
  private fun commitDeletions(change: SharedPreferences.Editor.() -> Unit): Boolean =
      deletions.edit().apply(change).commit()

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
    const val CACHE = "cache_"
    const val DELETED = "deleted_"
    const val UNSYNCED_FILE = "account_unsynced"

    /** How long the notification engine is waited for before the cleanup is left for later. */
    const val LOCK_TIMEOUT_MILLIS = 20_000L
  }
}
