// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.user

/**
 * In-memory [AccountLocalData] for the ViewModel tests, owing [pending]: [cleared] records the
 * accounts whose data was removed, so a test can check one deletion left the others alone.
 */
class FakeAccountLocalData(pending: Set<String> = emptySet()) : AccountLocalData {

  private val owed = pending.toMutableSet()

  /** The accounts [clear] was called for, in order. */
  val cleared = mutableListOf<String>()

  /** When set, [clear] fails with it, as a phone that could not be written to. */
  var clearFailure: Exception? = null

  /** When false, the phone keeps no mark, as a failed `commit` does. */
  var marksDeletions = true

  /** When false, the phone forgets no mark, as a failed `commit` does. */
  var endsDeletions = true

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
}
