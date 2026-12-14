// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.firebase

import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.firestore.FirebaseFirestoreException
import java.util.UUID
import kotlinx.coroutines.tasks.await
import org.junit.Assert.assertTrue

/**
 * An account a test created on the Auth emulator: its [uid], and the [credential] that signs it
 * back in, so a test can switch between several people of the same event.
 */
data class TestAccount(val uid: String, val credential: AuthCredential)

/** The password of every [TestAccount]: the emulator holds nothing real. */
private const val PASSWORD = "test-password-123"

/**
 * Creates an email account on the Auth emulator and leaves it signed in. [emailPrefix] starts its
 * email (e.g. `team-chat-…@example.test`), so an account left in the emulator tells which test made
 * it.
 */
suspend fun createTestAccount(emailPrefix: String): TestAccount {
  val auth = FirestoreEmulator.auth
  val email = "$emailPrefix-${UUID.randomUUID()}@example.test"
  val user =
      checkNotNull(
          auth
              .signInForFirestore { auth.createUserWithEmailAndPassword(email, PASSWORD).await() }
              .user
      )
  return TestAccount(user.uid, EmailAuthProvider.getCredential(email, PASSWORD))
}

/** Signs [account] back in, and returns once Firestore writes as it. */
suspend fun signIn(account: TestAccount) {
  val auth = FirestoreEmulator.auth
  auth.signInForFirestore { auth.signInWithCredential(account.credential).await() }
}

/** Fails unless [block] fails because `firestore.rules` refuse it. */
suspend fun assertDenied(block: suspend () -> Unit) {
  val failure = runCatching { block() }.exceptionOrNull()
  assertTrue(
      "Expected permission denial, got $failure",
      failure is FirebaseFirestoreException &&
          failure.code == FirebaseFirestoreException.Code.PERMISSION_DENIED,
  )
}
