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
 * Each wait is bounded by [FIRESTORE_SWITCH_TIMEOUT_MILLIS], so a notification that never comes
 * cannot block the sign-in: the result is then returned as if nothing was awaited, which is logged.
 */
suspend fun <T> FirebaseAuth.signInForFirestore(signIn: suspend () -> T): T {
  val notified = MutableStateFlow<List<String?>>(emptyList())
  val listener = FirebaseAuth.IdTokenListener { auth ->
    notified.update { it + auth.currentUser?.uid }
  }
  addIdTokenListener(listener)
  try {
    // The first call reports the state at registration: it must not be taken for the sign-in's.
    val registration = withinTimeout("registration") { notified.first { it.isNotEmpty() } }
    val result = signIn()
    val uid = currentUser?.uid
    // Without a user, or as the same user again, nothing changes for Firestore: nothing to wait
    // for.
    if (registration != null && uid != null && uid != registration.last()) {
      withinTimeout("sign-in") { notified.first { uid in it.drop(registration.size) } }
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
