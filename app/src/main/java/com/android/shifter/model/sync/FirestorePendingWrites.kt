// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.sync

import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/**
 * The [PendingWrites] of the app, read from [firestore]'s own queue of offline writes, so every
 * write of every repository is covered without any of them reporting it.
 *
 * `waitForPendingWrites` answers once the writes queued for the signed-in user when it is asked are
 * acknowledged, at once when there are none. Firestore cancels it when the user changes (see
 * [com.swent.shifter.model.authentication.FirestoreSessionWrites]), and refuses it once the client
 * is terminated: both give up the wait, so the caller asks again later.
 */
class FirestorePendingWrites(private val firestore: FirebaseFirestore) : PendingWrites {

  override suspend fun awaitSent(): Boolean =
      try {
        firestore.waitForPendingWrites().await()
        true
      } catch (e: CancellationException) {
        // An IllegalStateException too: the caller's own timeout or stop, not a wait given up.
        throw e
      } catch (e: FirebaseFirestoreException) {
        // Only the code: the message could name the user's data.
        Log.i(TAG, "Wait for the pending writes given up: ${e.code}")
        false
      } catch (e: IllegalStateException) {
        Log.w(TAG, "Could not wait for the pending writes", e)
        false
      }

  private companion object {
    const val TAG = "PendingWrites"
  }
}
