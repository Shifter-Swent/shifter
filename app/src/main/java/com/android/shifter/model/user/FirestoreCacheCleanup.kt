// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Clears Firestore's cache at launch once a deleted account left it to clear, so the phone keeps
 * none of that account's documents (#999), and loses no write of any other account doing so.
 *
 * The cache is shared by every account and can only be cleared whole, on an instance nobody has
 * started or one that was terminated. So [run] gets the instance before the app does, and clears
 * only when:
 * - some account [left the cache to clear][AccountLocalData.cachesToClear];
 * - no account signed out with writes Firestore may not have sent
 *   ([AccountLocalData.unsyncedAccounts]), as those wait in the cache for its next sign-in;
 * - the account signed in has no write pending, which a launch offline cannot know before
 *   [timeoutMillis], so it then does not clear;
 * - the phone [kept][AccountLocalData.rememberDeleted] every tombstone the cache holds, so the
 *   accounts they name stay refused offline once it is cleared;
 * - once the instance is terminated, its cache holds no write of any account ([queuedWrites]). The
 *   marks and the wait above miss some writes of other accounts (see
 *   [com.swent.shifter.model.authentication.FirestoreSessionWrites]), so this last check is the one
 *   that guarantees no write is lost: the others only spare a termination when it would fail.
 *
 * In any other case nothing is cleared and every mark stays for a later launch: the app runs on the
 * instance as it is, or on a new one once it was terminated. Only the checks before the termination
 * are bounded, by [timeoutMillis]: once the instance is terminated, the rest is waited for, and
 * never cancelled, as a new instance must never open the cache while it is being cleared.
 *
 * @param tombstones the deleted accounts whose tombstone the cache of the given instance holds.
 * @param queuedWrites whether the cache of the given terminated instance holds a write of any
 *   account the backend has not confirmed; a failure counts as yes.
 */
class FirestoreCacheCleanup(
    private val localData: AccountLocalData,
    private val tombstones: suspend (FirebaseFirestore) -> Set<String> = {
      UserRepositoryFirestore(it).cachedDeletionTombstones()
    },
    private val queuedWrites: (FirebaseFirestore) -> Boolean = ::hasQueuedWrites,
    private val timeoutMillis: Long = TIMEOUT_MILLIS,
) {

  /**
   * Clears the cache of the instance [instance] gives when the cleanup is owed and safe, and
   * answers the instance the app must use: [instance] is asked again afterwards, as a terminated
   * instance cannot be used and Firestore then gives a new one. It never throws but for a
   * cancellation.
   */
  suspend fun run(instance: () -> FirebaseFirestore): FirebaseFirestore {
    val owed = localData.cachesToClear()
    if (owed.isEmpty() || localData.unsyncedAccounts().isNotEmpty()) return instance()
    if (clear(instance()) && !localData.cacheCleared(owed)) {
      Log.w(TAG, "The cache was cleared, but the phone still owes it")
    }
    return instance()
  }

  /**
   * Clears [firestore]'s cache if it is safe, and answers whether it did. Once it is terminated,
   * the rest is waited for whatever the time, even by a cancelled caller: a new instance must not
   * open the cache meanwhile.
   */
  private suspend fun clear(firestore: FirebaseFirestore): Boolean {
    try {
      if (!keepTombstones(firestore)) return false
      return withContext(NonCancellable) {
        firestore.terminate().await()
        if (queuedWrites(firestore)) {
          Log.i(TAG, "The cache is not cleared: it still holds a write of another account")
          false
        } else {
          firestore.clearPersistence().await()
          true
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "The cache could not be cleared", e)
      return false
    }
  }

  /**
   * Whether no write of the account signed in is pending and the phone kept every tombstone of the
   * cache, read after the wait: nothing else can write to [firestore] before the app gets it.
   */
  private suspend fun keepTombstones(firestore: FirebaseFirestore): Boolean {
    val cached =
        withTimeoutOrNull(timeoutMillis) {
          firestore.waitForPendingWrites().await()
          tombstones(firestore)
        }
    if (cached == null) {
      Log.i(TAG, "The cache is not cleared: a write may still be pending")
      return false
    }
    if (!localData.rememberDeleted(cached)) {
      Log.w(TAG, "The cache is not cleared: the phone did not keep its tombstones")
      return false
    }
    return true
  }

  private companion object {
    const val TAG = "FirestoreCacheCleanup"

    /**
     * How long the launch waits for the account's pending writes and the cached tombstones: short,
     * as the app's first screen waits on it, and both are local when nothing is pending.
     */
    const val TIMEOUT_MILLIS = 2_000L
  }
}
