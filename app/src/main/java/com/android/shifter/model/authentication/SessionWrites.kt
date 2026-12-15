// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.authentication

import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import com.swent.shifter.model.user.AccountLocalData

/**
 * Keeps track, across sessions, of the accounts whose writes Firestore may still hold on this
 * phone, so that its cache is never cleared under them (#999). [AuthRepositoryFirebase] calls it
 * before every sign-out it makes.
 */
fun interface SessionWrites {

  /**
   * Called while [uid] is still signed in, right before its sign-out. Throws when the phone could
   * not remember the account, which must then stay signed in.
   */
  fun beforeSignOut(uid: String)
}

/**
 * The [SessionWrites] of the app. A sign-out first marks the account in [localData], then asks
 * [firestore] to wait for its pending writes, and only forgets the mark once they are all sent.
 *
 * Firestore keeps a write it could not send in a queue of the user who made it, sent only while
 * that user is signed in. `waitForPendingWrites` answers at once when that queue is empty, and its
 * task is cancelled when the user changes: asked before the sign-out, it therefore succeeds only if
 * the account leaves nothing behind. Whatever it misses, such as a process that dies before it
 * answers, keeps the mark, which is the safe side.
 *
 * Nothing is asked at a sign-in: Firestore may still run as the previous user then, whose empty
 * queue would forget the mark too early. The account's next sign-out takes a new mark, whose wait
 * covers the writes of every earlier session too, and that wait forgets only its own mark: one that
 * answers late cannot forget a newer mark, taken at a later sign-out.
 *
 * The marks are a hint, not a proof that the cache holds nothing of anyone, so the cache cleanup
 * of #999 must not clear it on their absence alone:
 * - `waitForPendingWrites` covers only the writes queued when it is asked. One queued after it and
 *   before the session changes, by the notification worker for instance, can stay behind a mark
 *   already forgotten.
 * - Only the sign-outs of [AuthRepositoryFirebase] are marked. One the SDK makes itself, such as a
 *   revoked session, and those made before this version was installed, leave no mark.
 */
class FirestoreSessionWrites(
    private val firestore: FirebaseFirestore,
    private val localData: AccountLocalData,
) : SessionWrites {

  override fun beforeSignOut(uid: String) {
    // Kept before the wait is asked for, so no answer can come before the mark it would forget.
    val mark = checkNotNull(localData.markUnsynced(uid)) { "The phone could not mark the account" }
    // Once the mark is kept, the sign-out goes on whatever the wait does: a wait that cannot even
    // start only keeps the mark, the safe side, as one cancelled by the sign-out does.
    val wait =
        try {
          firestore.waitForPendingWrites()
        } catch (e: IllegalStateException) {
          Log.w(TAG, "Could not wait for the pending writes", e)
          return
        }
    wait
        .addOnSuccessListener {
          if (!localData.markSynced(uid, mark)) Log.w(TAG, "The phone kept a mark already sent")
        }
        // Expected at a sign-out with writes still queued: the mark stays, which is the point.
        .addOnFailureListener { Log.i(TAG, "Writes not confirmed before the session changed", it) }
  }

  private companion object {
    const val TAG = "SessionWrites"
  }
}
