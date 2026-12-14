// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

/** In memory, so an emulator kept between two runs carries no deletion from one into the next. */
class TestAccountLocalData : AccountLocalData {

  private val owed = mutableSetOf<String>()
  private val unsynced = mutableMapOf<String, String>()
  private var marks = 0

  override fun pendingDeletions(): Set<String> = owed.toSet()

  override fun startDeletion(uid: String): Boolean {
    owed += uid
    return true
  }

  override suspend fun clear(uid: String) = Unit

  override fun endDeletion(uid: String): Boolean {
    owed -= uid
    return true
  }

  override fun unsyncedAccounts(): Set<String> = unsynced.keys.toSet()

  override fun markUnsynced(uid: String): String = "mark-${++marks}".also { unsynced[uid] = it }

  override fun markSynced(uid: String, mark: String): Boolean {
    if (unsynced[uid] == mark) unsynced -= uid
    return true
  }
}
