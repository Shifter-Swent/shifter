// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

/**
 * In-memory [AccountLocalData] for the ViewModel tests, owing [pending] and the cleanups of
 * [cachesOwed]: [cleared] records the accounts whose data was removed, so a test can check one
 * deletion left the others alone.
 */
class FakeAccountLocalData(
    pending: Set<String> = emptySet(),
    deleted: Set<String> = emptySet(),
    cachesOwed: Set<String> = emptySet(),
) : AccountLocalData {

  private val owed = pending.toMutableSet()
  private val caches = cachesOwed.toMutableSet()
  private val known = deleted.toMutableSet()

  /** When false, the phone forgets no cleanup owed, as a failed `commit` does. */
  var forgetsCaches = true

  /** When false, the phone keeps no deleted account, as a failed `commit` does. */
  var remembersDeleted = true

  /** The accounts [clear] was called for, in order. */
  val cleared = mutableListOf<String>()

  /** When set, [clear] fails with it, as a phone that could not be written to. */
  var clearFailure: Exception? = null

  /** When false, the phone keeps no mark, as a failed `commit` does. */
  var marksDeletions = true

  /** When false, the phone forgets no mark, as a failed `commit` does. */
  var endsDeletions = true

  /** When false, the phone keeps no unsynced mark, as a failed `commit` does. */
  var marksUnsynced = true

  /** When false, the phone forgets no unsynced mark, as a failed `commit` does. */
  var forgetsUnsynced = true

  private val unsynced = mutableMapOf<String, String>()
  private var marks = 0

  override fun pendingDeletions(): Set<String> = owed.toSet()

  override fun startDeletion(uid: String): Boolean {
    if (!marksDeletions) return false
    owed += uid
    return true
  }

  override suspend fun clear(uid: String) {
    clearFailure?.let { throw it }
    cleared += uid
  }

  override fun endDeletion(uid: String): Boolean {
    if (!endsDeletions) return false
    owed -= uid
    return true
  }

  override fun finishDeletion(uid: String): Boolean {
    if (!endsDeletions) return false
    unsynced -= uid
    caches += uid
    return endDeletion(uid)
  }

  override fun cachesToClear(): Set<String> = caches.toSet()

  override fun cacheCleared(uids: Set<String>): Boolean {
    if (!forgetsCaches) return false
    caches -= uids
    return true
  }

  override fun knownDeleted(): Set<String> = known.toSet()

  override fun rememberDeleted(uids: Set<String>): Boolean {
    if (!remembersDeleted) return false
    known += uids
    return true
  }

  override fun unsyncedAccounts(): Set<String> = unsynced.keys.toSet()

  override fun markUnsynced(uid: String): String? {
    if (!marksUnsynced) return null
    return "mark-${++marks}".also { unsynced[uid] = it }
  }

  override fun markSynced(uid: String, mark: String): Boolean {
    if (unsynced[uid] != mark) return true
    if (!forgetsUnsynced) return false
    unsynced -= uid
    return true
  }
}
