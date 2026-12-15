// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.firebase

import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.firestore.FirebaseFirestoreException
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.tasks.await
import org.junit.Assert.assertTrue

/**
 * An account a test created on the Auth emulator: its [uid], its [email] for a profile that needs
 * it, and the [credential] that signs it back in, so a test can switch between several people of
 * the same event.
 */
data class Account(val uid: String, val email: String, val credential: AuthCredential)

/** The password of every [Account]: the emulator holds nothing real. */
private const val PASSWORD = "test-password-123"

/**
 * Creates an email account on the Auth emulator and leaves it signed in. [emailPrefix] starts its
 * email (e.g. `team-chat-…@example.test`), so an account left in the emulator tells which test made
 * it.
 */
suspend fun createTestAccount(emailPrefix: String): Account {
  val auth = FirestoreEmulator.auth
  val email = "$emailPrefix-${UUID.randomUUID()}@example.test"
  val user =
      checkNotNull(
          auth
              .signInForFirestore { auth.createUserWithEmailAndPassword(email, PASSWORD).await() }
              .user
      )
  return Account(user.uid, email, EmailAuthProvider.getCredential(email, PASSWORD))
}

/** Signs [account] back in, and returns once Firestore writes as it. */
suspend fun signIn(account: Account) {
  val auth = FirestoreEmulator.auth
  auth.signInForFirestore { auth.signInWithCredential(account.credential).await() }
}

/**
 * Fails unless [block] fails because `firestore.rules` refuse it. [case] names what was refused in
 * the failure, for a test that checks several cases in a loop; the call runs as a [step], so an
 * [emulatorTest] timeout names it. A cancellation is rethrown rather than caught as the failure, so
 * that timeout is not reported as a wrong denial.
 */
suspend fun assertDenied(case: String = "", block: suspend () -> Unit) {
  val failure =
      try {
        step("denied call", block)
        null
      } catch (e: CancellationException) {
        throw e
      } catch (e: Throwable) {
        e
      }
  val prefix = if (case.isEmpty()) "" else "$case: "
  assertTrue(
      "${prefix}Expected permission denial, got $failure",
      failure is FirebaseFirestoreException &&
          failure.code == FirebaseFirestoreException.Code.PERMISSION_DENIED,
  )
}
