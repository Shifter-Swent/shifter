// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

/**
 * The files this phone keeps per account, the deletions it may still owe, and the accounts that
 * signed out with writes Firestore may not have sent.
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

  /**
   * Forgets the deletion of [uid], and answers whether the phone kept that. Used when the deletion
   * is given up while the authentication account still exists, so its [unsynced][markUnsynced] mark
   * stays: the account can still sign in to send what it left.
   */
  fun endDeletion(uid: String): Boolean

  /**
   * Forgets the deletion of [uid] once [clear] finished and its authentication account is gone, and
   * answers whether the phone kept it. Its [unsynced][markUnsynced] mark goes with it: nobody can
   * sign in as the account again to send what it left, so the mark would otherwise stay for ever.
   */
  fun finishDeletion(uid: String): Boolean

  /**
   * The accounts that signed out of this phone while Firestore may still hold writes of theirs it
   * has not sent. Firestore keeps such writes until the account signs in again, in a cache shared
   * by every account, so clearing that cache would lose them (#999).
   */
  fun unsyncedAccounts(): Set<String>

  /**
   * Remembers, before [uid] signs out, that Firestore may still hold writes of theirs, and answers
   * the new mark, or `null` when the phone did not keep it. A caller that gets `null` must not sign
   * out: nothing would then tell those writes are there.
   */
  fun markUnsynced(uid: String): String?

  /**
   * Forgets the mark of [uid] once Firestore has sent every write made before it, and answers
   * whether the phone kept that. Only [mark] itself is forgotten: a newer one, taken at a later
   * sign-out, is still owed.
   */
  fun markSynced(uid: String, mark: String): Boolean
}
