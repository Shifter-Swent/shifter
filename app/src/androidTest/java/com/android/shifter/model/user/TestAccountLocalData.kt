// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

/**
 * In memory, so an emulator kept between two runs carries no deletion from one into the next.
 * Synchronized, as Firestore answers a wait on the main thread while a test reads on its own.
 */
class TestAccountLocalData : AccountLocalData {

  private val owed = mutableSetOf<String>()
  private val unsynced = mutableMapOf<String, String>()
  private val caches = mutableSetOf<String>()
  private val known = mutableSetOf<String>()
  private var marks = 0

  override fun pendingDeletions(): Set<String> = owed.toSet()

  override fun startDeletion(uid: String): Boolean {
    owed += uid
    return true
  }

  override suspend fun clear(uid: String) = Unit

  @Synchronized
  override fun endDeletion(uid: String): Boolean {
    owed -= uid
    return true
  }

  @Synchronized
  override fun finishDeletion(uid: String): Boolean {
    unsynced -= uid
    caches += uid
    return endDeletion(uid)
  }

  @Synchronized override fun cachesToClear(): Set<String> = caches.toSet()

  @Synchronized
  override fun cacheCleared(uids: Set<String>): Boolean {
    caches -= uids
    return true
  }

  @Synchronized override fun knownDeleted(): Set<String> = known.toSet()

  @Synchronized
  override fun rememberDeleted(uids: Set<String>): Boolean {
    known += uids
    return true
  }

  @Synchronized override fun unsyncedAccounts(): Set<String> = unsynced.keys.toSet()

  @Synchronized
  override fun markUnsynced(uid: String): String = "mark-${++marks}".also { unsynced[uid] = it }

  @Synchronized
  override fun markSynced(uid: String, mark: String): Boolean {
    if (unsynced[uid] == mark) unsynced -= uid
    return true
  }
}
