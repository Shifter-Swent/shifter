// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.firebase

import com.google.firebase.auth.FirebaseAuth
import com.swent.shifter.model.authentication.signInForFirestore as signInForFirestoreInTheApp

/**
 * Runs [signIn] and returns its result once Firestore has switched to the signed-in user, as the
 * app's own [signInForFirestoreInTheApp] does, in a step an [emulatorTest] timeout names. A sign-in
 * that leaves nobody signed in fails at once.
 */
suspend fun <T> FirebaseAuth.signInForFirestore(signIn: suspend () -> T): T =
    step("sign-in") {
      signInForFirestoreInTheApp(signIn).also {
        checkNotNull(currentUser) { "signing in left no user signed in" }
      }
    }
