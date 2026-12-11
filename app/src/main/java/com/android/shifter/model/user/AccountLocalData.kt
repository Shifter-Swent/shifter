// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

/**
 * The files this phone keeps per account, and the deletions it may still owe.
 *
 * A deletion is marked before anything irreversible and forgotten only once [clear] has run, so one
 * the process died in the middle of is found again at the next launch, with or without a session:
 * [clear] needs the uid, not the account.
 */
interface AccountLocalData {

  /** The accounts whose deletion this phone started and has not finished. */
  fun pendingDeletions(): Set<String>

  /**
   * Remembers that the deletion of [uid] started, before anything irreversible, and answers whether
   * the phone kept it. A caller that gets `false` must not go on: a deletion nothing remembers
   * cannot be finished once the process dies.
   */
  fun startDeletion(uid: String): Boolean

  /**
   * Removes the files this phone keeps for [uid] and none of another account's: its notifications,
   * its chat read markers, its sync times and the tutorials it has seen. Firestore's own cache is
   * not one of them and outlives this. Running it again changes nothing, so an interrupted cleanup
   * is simply run once more.
   */
  suspend fun clear(uid: String)

  /** Forgets the deletion of [uid] once [clear] finished, and answers whether the phone kept it. */
  fun endDeletion(uid: String): Boolean
}
