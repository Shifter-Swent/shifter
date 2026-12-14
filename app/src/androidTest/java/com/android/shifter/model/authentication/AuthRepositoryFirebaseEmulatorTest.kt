// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.authentication

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.swent.shifter.firebase.AuthEmulator
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.step
import com.swent.shifter.model.user.TestAccountLocalData
import com.swent.shifter.model.user.UserRepositoryException
import com.swent.shifter.model.user.UserRepositoryFirestore
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Integration tests for [AuthRepositoryFirebase], running the real Firebase Auth SDK and the
 * production [DefaultGoogleSignInHelper] against the Auth emulator through [AuthEmulator].
 *
 * Only Credential Manager is bypassed: each test builds the [GoogleIdTokenCredential] it would have
 * returned, around an unsigned token of a fake Google account.
 *
 * Isolation: every test signs in with fresh random Google accounts, and the emulator's accounts are
 * wiped before and after each test so no session or user leaks from one test into the next.
 */
@RunWith(AndroidJUnit4::class)
class AuthRepositoryFirebaseEmulatorTest {

  private val auth = AuthEmulator.auth
  private val repository =
      AuthRepositoryFirebase(
          auth,
          FirestoreSessionWrites(FirestoreEmulator.firestore, TestAccountLocalData()),
          DefaultGoogleSignInHelper(),
      )

  @Before
  fun setUp() {
    auth.signOut()
    AuthEmulator.clearAccounts()
  }

  @After
  fun tearDown() {
    auth.signOut()
    AuthEmulator.clearAccounts()
  }

  @Test
  fun signInWithGoogle_signsInAFirebaseUserBuiltFromTheGoogleAccount() = emulatorTest {
    val email = uniqueEmail()

    val user = repository.signInWithGoogle(googleCredential(uniqueSubject(), email)).getOrThrow()

    assertEquals(email, user.email)
    assertEquals(DISPLAY_NAME, user.displayName)
    val currentUser = auth.currentUser
    assertEquals("the session must be the signed-in user", user.uid, currentUser?.uid)
    assertTrue(
        "the user must be linked to the Google provider",
        currentUser!!.providerData.any { it.providerId == GOOGLE_PROVIDER_ID },
    )
  }

  @Test
  fun signInWithGoogle_returnsTheSameUserForTheSameGoogleAccount() = emulatorTest {
    val subject = uniqueSubject()
    val email = uniqueEmail()

    val first = repository.signInWithGoogle(googleCredential(subject, email)).getOrThrow()
    repository.signOut().getOrThrow()
    val second = repository.signInWithGoogle(googleCredential(subject, email)).getOrThrow()

    // A returning volunteer must find their account, not get a fresh empty one.
    assertEquals(first.uid, second.uid)
  }

  @Test
  fun signInWithGoogle_createsDistinctUsersForDistinctGoogleAccounts() = emulatorTest {
    val first =
        repository.signInWithGoogle(googleCredential(uniqueSubject(), uniqueEmail())).getOrThrow()
    repository.signOut().getOrThrow()
    val second =
        repository.signInWithGoogle(googleCredential(uniqueSubject(), uniqueEmail())).getOrThrow()

    assertNotEquals(first.uid, second.uid)
  }

  @Test
  fun signInWithGoogle_afterAnotherAccount_letsTheNewUserReadTheirProfileAtOnce() =
      emulatorTest(timeoutMillis = 120_000) {
        val accounts = List(2) { googleCredential(uniqueSubject(), uniqueEmail()) }
        val users = UserRepositoryFirestore(FirestoreEmulator.firestore)
        // Like two people taking turns on one phone. The rules let only its owner read a profile,
        // so a read Firestore still sends as the previous session is refused (#872). The race is
        // rare, so the test repeats the switch.
        coroutineScope {
          var previousSession: Job? = null
          repeat(SWITCHES) { switch ->
            // On the main thread, as SignInViewModel does: the read then starts as soon as the
            // sign-in completes, possibly before Auth has told Firestore about the new user.
            val user =
                step("sign-in and profile read $switch") {
                  withContext(Dispatchers.Main.immediate) {
                    val user =
                        repository.signInWithGoogle(accounts[switch % accounts.size]).getOrThrow()
                    assertNull(users.getUser(user.uid))
                    user
                  }
                }
            previousSession?.cancel()
            previousSession = followProfileUntilRefused(users, user.uid)
            repository.signOut().getOrThrow()
          }
          previousSession?.cancel()
        }
      }

  /**
   * Follows the profile of [uid] as Settings does until the user signs out, so Firestore's watch
   * stream is still open when the next account signs in. Returns once the server has answered, and
   * ends quietly when the sign-out gets the listener refused. Any other failure, or one before the
   * server answered, fails the test.
   */
  private suspend fun CoroutineScope.followProfileUntilRefused(
      users: UserRepositoryFirestore,
      uid: String,
  ): Job {
    val listening = CompletableDeferred<Unit>()
    val job = launch {
      users
          .observeDisabledNotifications(uid)
          .onEach { listening.complete(Unit) }
          .catch { e ->
            val refusedOnceSignedOut =
                listening.isCompleted && e is UserRepositoryException.PermissionDenied
            if (!refusedOnceSignedOut) throw e
          }
          .collect {}
    }
    step("profile listener") { listening.await() }
    return job
  }

  @Test
  fun currentUser_returnsTheSignedInUserUntilSignOut() = emulatorTest {
    assertNull("no session before sign-in", repository.currentUser())

    val user =
        repository.signInWithGoogle(googleCredential(uniqueSubject(), uniqueEmail())).getOrThrow()
    assertEquals(user, repository.currentUser())

    repository.signOut().getOrThrow()
    assertNull(repository.currentUser())
  }

  @Test
  fun signOut_clearsTheCurrentSession() = emulatorTest {
    repository.signInWithGoogle(googleCredential(uniqueSubject(), uniqueEmail())).getOrThrow()

    val result = repository.signOut()

    assertTrue(result.isSuccess)
    assertNull(auth.currentUser)
  }

  @Test
  fun authState_emitsTheCurrentSessionOnCollection() = emulatorTest {
    assertNull("no session before sign-in", repository.authState.first())

    val user =
        repository.signInWithGoogle(googleCredential(uniqueSubject(), uniqueEmail())).getOrThrow()

    assertEquals(user, repository.authState.first())
  }

  @Test
  fun authState_emitsNullWhenTheSessionEndsWhileCollecting() = emulatorTest {
    val user =
        repository.signInWithGoogle(googleCredential(uniqueSubject(), uniqueEmail())).getOrThrow()
    val states = mutableListOf<AuthUser?>()

    // End the session from outside the repository once the listener has reported it.
    repository.authState
        .onEach { states += it }
        .onEach { if (it != null) auth.signOut() }
        .first { it == null }

    assertEquals(listOf(user, null), states)
  }

  @Test
  fun authState_emitsNullOnceTheSdkFindsTheAccountDeletedOnTheServer() = emulatorTest {
    val user =
        repository.signInWithGoogle(googleCredential(uniqueSubject(), uniqueEmail())).getOrThrow()

    AuthEmulator.clearAccounts()

    // Not known on the device until the SDK asks the server.
    assertEquals(user, repository.authState.first())
    // In production the SDK's own token refresh finds the account gone and signs out (checked on
    // 2026-10-14), but the emulator answers that refresh with another error, which the SDK does not
    // treat as a deleted account. A reload gets the same answer from both, so it stands in here.
    assertTrue(runCatching { auth.currentUser!!.reload().await() }.isFailure)
    assertNull(repository.authState.first())
  }

  @Test
  fun reauthenticateWithGoogle_withTheSignedInAccount_provesItAndKeepsTheSession() = emulatorTest {
    val subject = uniqueSubject()
    val email = uniqueEmail()
    val user = repository.signInWithGoogle(googleCredential(subject, email)).getOrThrow()

    val result = repository.reauthenticateWithGoogle(googleCredential(subject, email))

    assertEquals("the account proved is the signed-in one", user.uid, result.getOrNull()?.uid)
    assertEquals("the session must be the same account", user.uid, auth.currentUser?.uid)
  }

  @Test
  fun reauthenticateWithGoogle_withAnotherGoogleAccount_failsAndKeepsTheSession() = emulatorTest {
    // An account that has used the app before, as the one the picker offers next to the signed-in
    // one: it resolves to a user of its own, which is what the reauthentication must refuse.
    val other = googleCredential(uniqueSubject(), uniqueEmail())
    repository.signInWithGoogle(other).getOrThrow()
    repository.signOut().getOrThrow()
    val user =
        repository.signInWithGoogle(googleCredential(uniqueSubject(), uniqueEmail())).getOrThrow()

    val result = repository.reauthenticateWithGoogle(other)

    assertTrue(result.isFailure)
    assertEquals("the session must be untouched", user.uid, auth.currentUser?.uid)
  }

  @Test
  fun reauthenticateWithGoogle_withAGoogleAccountNewToTheApp_failsAndKeepsTheSession() =
      emulatorTest {
        val user =
            repository
                .signInWithGoogle(googleCredential(uniqueSubject(), uniqueEmail()))
                .getOrThrow()

        // The likeliest slip of the account picker: a Google account that never opened Shifter.
        val result =
            repository.reauthenticateWithGoogle(googleCredential(uniqueSubject(), uniqueEmail()))

        assertTrue("an account new to the app must not prove the session", result.isFailure)
        assertEquals("the session must be untouched", user.uid, auth.currentUser?.uid)
      }

  @Test
  fun deleteAccount_endsTheSessionAndLeavesNoAccountToSignInAs() = emulatorTest {
    val subject = uniqueSubject()
    val email = uniqueEmail()
    val user = repository.signInWithGoogle(googleCredential(subject, email)).getOrThrow()

    val result = repository.deleteAccount(user.uid)

    assertTrue("Got ${result.exceptionOrNull()}", result.isSuccess)
    assertNull("deleting the account must end its session", auth.currentUser)
    // The same Google account signs in again as a new user, with nothing of the deleted one.
    val again = repository.signInWithGoogle(googleCredential(subject, email)).getOrThrow()
    assertNotEquals(user.uid, again.uid)
  }

  /** The credential Credential Manager returns after the user picked the given Google account. */
  private fun googleCredential(subject: String, email: String) =
      GoogleIdTokenCredential.Builder()
          .setId(email)
          .setIdToken(AuthEmulator.fakeGoogleIdToken(subject, email, DISPLAY_NAME))
          .build()

  private fun uniqueSubject(): String = "google-" + UUID.randomUUID()

  private fun uniqueEmail(): String = "volunteer-${UUID.randomUUID()}@example.com"

  private companion object {
    const val DISPLAY_NAME = "Test Volunteer"
    const val GOOGLE_PROVIDER_ID = "google.com"

    /** Enough account switches to hit a race that one switch rarely does. */
    const val SWITCHES = 30
  }
}
