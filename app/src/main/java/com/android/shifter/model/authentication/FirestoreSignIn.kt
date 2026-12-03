// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.authentication

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/** How long a sign-in waits for Firestore to learn about the new user before going on anyway. */
private const val FIRESTORE_SWITCH_TIMEOUT_MILLIS = 5_000L

private const val TAG = "FirestoreSignIn"

/**
 * Runs [signIn] and returns its result once Firestore has switched to the signed-in user.
 *
 * Firestore learns about a new user asynchronously. A call made right after a sign-in can therefore
 * still be sent as the previous session: a read the rules keep to its owner is refused (#872), and
 * a write is queued under the previous user until they sign in again (#264). Firebase Auth notifies
 * Firestore before the public id token listeners, so once such a listener sees the new user, any
 * later Firestore call is ordered after the switch. That order is not documented:
 * `FirestoreSignInTest` would catch a change in it on an SDK upgrade.
 *
 * Firebase calls a listener once on registration, with the user signed in when that call runs, and
 * posts that call before any later notification. A registration call that comes late, once signed
 * in, reports the new user too: it is never taken for the sign-in's notification, which is only
 * looked for among the calls after it.
 *
 * Each wait is bounded by [FIRESTORE_SWITCH_TIMEOUT_MILLIS], so a notification that never comes
 * cannot block the sign-in. Without the registration call in time, the sign-in goes on and still
 * waits for its own notification. Without that one, the result is returned anyway, which is logged.
 */
suspend fun <T> FirebaseAuth.signInForFirestore(signIn: suspend () -> T): T {
  val notified = MutableStateFlow<List<String?>>(emptyList())
  val listener = FirebaseAuth.IdTokenListener { auth ->
    notified.update { it + auth.currentUser?.uid }
  }
  addIdTokenListener(listener)
  try {
    val registration = withinTimeout("registration") { notified.first { it.isNotEmpty() } }
    // The calls before the sign-in's notification: the registration one, even if it is still to
    // come.
    val before = registration?.size ?: 1
    val previous = currentUser?.uid
    val result = signIn()
    val uid = currentUser?.uid
    // Without a user, or as the same user again, nothing changes for Firestore: nothing to wait
    // for.
    if (uid != null && uid != previous) {
      withinTimeout("sign-in") { notified.first { uid in it.drop(before) } }
    }
    return result
  } finally {
    removeIdTokenListener(listener)
  }
}

/** Runs [block] within [FIRESTORE_SWITCH_TIMEOUT_MILLIS], logging and returning null otherwise. */
private suspend fun <T> withinTimeout(notification: String, block: suspend () -> T): T? =
    withTimeoutOrNull(FIRESTORE_SWITCH_TIMEOUT_MILLIS) { block() }
        ?: null.also { Log.w(TAG, "No $notification notification from Firebase Auth, going on") }
