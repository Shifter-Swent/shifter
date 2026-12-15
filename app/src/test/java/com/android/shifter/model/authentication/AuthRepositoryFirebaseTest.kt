// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>

package com.swent.shifter.model.authentication

import android.os.Bundle
import androidx.credentials.Credential
import androidx.credentials.CustomCredential
import com.google.android.gms.tasks.Tasks
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseUser
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AuthRepositoryFirebaseTest {

  private val auth = mockk<FirebaseAuth>()
  private val helper = mockk<GoogleSignInHelper>()
  /** The accounts marked before a sign-out, in order; [refusesMarks] makes the phone refuse. */
  private val marked = mutableListOf<String>()
  private var refusesMarks = false
  private val sessionWrites = SessionWrites { uid ->
    check(!refusesMarks) { "The phone could not mark the account" }
    marked += uid
  }
  private val repository = AuthRepositoryFirebase(auth, sessionWrites, helper)

  @Test
  fun signInWithGoogle_rejectsUnsupportedCredential() = runBlocking {
    val result = repository.signInWithGoogle(mockk<Credential>())

    assertTrue(result.isFailure)
    assertEquals("Unsupported Google credential", result.exceptionOrNull()?.message)
  }

  @Test
  fun signInWithGoogle_returnsAuthenticatedUserMappedToAuthUser() = runBlocking {
    registerIdTokenListeners()
    signInWith(signedInUser())

    val result = repository.signInWithGoogle(googleCredential())

    assertTrue(result.isSuccess)
    assertEquals(AUTH_USER, result.getOrNull())
  }

  @Test
  fun signInWithGoogle_returnsFirebaseFailure() = runBlocking {
    val credential = googleCredential()
    val failure = IllegalStateException("Firebase unavailable")

    every { helper.extractIdTokenCredential(any()) } throws failure

    val result = repository.signInWithGoogle(credential)

    // Test that the repository catches the exception and returns a failure result
    assertTrue(result.isFailure)
    assertEquals(failure, result.exceptionOrNull())
  }

  @Test
  fun signInWithGoogle_rethrowsCancellation() {
    val cancellation = CancellationException("Sign-in cancelled")
    every { helper.extractIdTokenCredential(any()) } throws cancellation

    // Cancellation must propagate instead of being wrapped in a failure result
    val thrown =
        assertThrows(CancellationException::class.java) {
          runBlocking { repository.signInWithGoogle(googleCredential()) }
        }
    assertEquals(cancellation, thrown)
  }

  @Test
  fun signInWithGoogle_failsWhenFirebaseReturnsNoUser() = runBlocking {
    val credential = googleCredential()
    val authCredential = mockk<AuthCredential>()
    val authResult = mockk<AuthResult>()
    val googleIdToken = mockk<GoogleIdTokenCredential>()

    every { helper.extractIdTokenCredential(any()) } returns googleIdToken
    every { googleIdToken.idToken } returns "id-token"
    every { helper.toFirebaseCredential("id-token") } returns authCredential
    every { auth.signInWithCredential(authCredential) } returns Tasks.forResult(authResult)
    every { authResult.user } returns null
    registerIdTokenListeners()

    val result = repository.signInWithGoogle(credential)

    assertTrue(result.isFailure)
    assertEquals(
        "Firebase returned no authenticated user",
        result.exceptionOrNull()?.message,
    )
  }

  @Test
  fun signInWithGoogle_returnsOnlyOnceTheNewUserIsNotified() = runBlocking {
    registerIdTokenListeners()
    signInWith(signedInUser(), notifies = false)

    val signingIn =
        async(Dispatchers.Unconfined) { repository.signInWithGoogle(googleCredential()) }

    assertFalse("Firestore has not learned about the new user yet", signingIn.isCompleted)
    idTokenListener.captured.onIdTokenChanged(auth)
    assertEquals(AUTH_USER, signingIn.await().getOrNull())
    verify(exactly = 1) { auth.removeIdTokenListener(idTokenListener.captured) }
  }

  @Test
  fun signInWithGoogle_withoutTheNotification_returnsAfterTheTimeout() = runTest {
    registerIdTokenListeners()
    signInWith(signedInUser(), notifies = false)

    val result = repository.signInWithGoogle(googleCredential())

    assertEquals(AUTH_USER, result.getOrNull())
    assertEquals("it waits for the notification first", 5_000L, currentTime)
  }

  @Test
  fun signInWithGoogle_whenTheRegistrationCallComesLate_stillWaitsForTheSignInNotification() =
      runTest {
        every { auth.currentUser } returns null
        // Firebase has not called the listener on registration yet: the call comes once signed in.
        every { auth.addIdTokenListener(capture(idTokenListener)) } just runs
        every { auth.removeIdTokenListener(any<FirebaseAuth.IdTokenListener>()) } just runs
        signInWith(signedInUser(), notifies = false)

        val signingIn = async { repository.signInWithGoogle(googleCredential()) }
        // The wait for the registration call gives up, and the sign-in goes on.
        advanceTimeBy(5_001)
        // The late registration call reads the new user, but it is not the sign-in's notification.
        idTokenListener.captured.onIdTokenChanged(auth)
        runCurrent()
        assertFalse("still waiting for the sign-in's notification", signingIn.isCompleted)

        idTokenListener.captured.onIdTokenChanged(auth)
        assertEquals(AUTH_USER, signingIn.await().getOrNull())
        assertTrue("returned before the second wait timed out", currentTime < 10_000)
      }

  @Test
  fun signInWithGoogle_asTheUserAlreadySignedIn_doesNotWait() = runTest {
    val user = signedInUser()
    registerIdTokenListeners(signedIn = user)
    signInWith(user, notifies = false)

    val result = repository.signInWithGoogle(googleCredential())

    // The user does not change, so no notification follows: none is awaited.
    assertEquals(AUTH_USER, result.getOrNull())
    assertEquals(0L, currentTime)
  }

  @Test
  fun currentUser_mapsTheRestoredFirebaseUser() {
    val user = mockk<FirebaseUser>()
    every { auth.currentUser } returns user
    every { user.uid } returns "uid-1"
    every { user.email } returns "ada@example.com"
    every { user.displayName } returns "Ada"

    assertEquals(
        AuthUser(uid = "uid-1", email = "ada@example.com", displayName = "Ada"),
        repository.currentUser(),
    )
  }

  @Test
  fun currentUser_isNullWithoutASession() {
    every { auth.currentUser } returns null

    assertNull(repository.currentUser())
  }

  @Test
  fun authState_relaysEachListenerCallThenRemovesTheListener() = runBlocking {
    val user = mockk<FirebaseUser>()
    every { user.uid } returns "uid-1"
    every { user.email } returns "ada@example.com"
    every { user.displayName } returns "Ada"
    val listener = slot<FirebaseAuth.AuthStateListener>()
    // Like Firebase, call the listener on registration, then once more as the session ends.
    every { auth.addAuthStateListener(capture(listener)) } answers
        {
          every { auth.currentUser } returns user
          listener.captured.onAuthStateChanged(auth)
          every { auth.currentUser } returns null
          listener.captured.onAuthStateChanged(auth)
        }
    every { auth.removeAuthStateListener(any()) } just runs

    val states = repository.authState.take(2).toList()

    assertEquals(
        listOf(AuthUser(uid = "uid-1", email = "ada@example.com", displayName = "Ada"), null),
        states,
    )
    verify(exactly = 1) { auth.removeAuthStateListener(listener.captured) }
  }

  @Test
  fun authState_whenASessionIsReportedTwice_emitsItOnce() = runBlocking {
    val user = mockk<FirebaseUser>()
    every { user.uid } returns "uid-1"
    every { user.email } returns "ada@example.com"
    every { user.displayName } returns "Ada"
    val listener = slot<FirebaseAuth.AuthStateListener>()
    // Like Firebase when the listener is added during a sign-in: the session is reported twice.
    every { auth.addAuthStateListener(capture(listener)) } answers
        {
          every { auth.currentUser } returns user
          listener.captured.onAuthStateChanged(auth)
          listener.captured.onAuthStateChanged(auth)
          every { auth.currentUser } returns null
          listener.captured.onAuthStateChanged(auth)
        }
    every { auth.removeAuthStateListener(any()) } just runs

    val states = repository.authState.take(2).toList()

    assertEquals(
        listOf(AuthUser(uid = "uid-1", email = "ada@example.com", displayName = "Ada"), null),
        states,
    )
  }

  @Test
  fun signOut_returnsSuccessAndDelegatesToFirebase() {
    every { auth.currentUser } returns null
    every { auth.signOut() } just runs

    val result = repository.signOut()

    assertTrue(result.isSuccess)
    verify(exactly = 1) { auth.signOut() }
  }

  @Test
  fun signOut_returnsFailureWhenFirebaseThrows() {
    val failure = IllegalStateException("Sign-out failed")
    every { auth.currentUser } returns null
    every { auth.signOut() } throws failure

    val result = repository.signOut()

    assertFalse(result.isSuccess)
    assertEquals(failure, result.exceptionOrNull())
  }

  @Test
  fun signOut_marksTheSignedInAccountBeforeTheSessionEnds() {
    val user = signedInUser()
    every { auth.currentUser } returns user
    // Signed in still when Firebase is asked to sign out: the mark came first.
    every { auth.signOut() } answers { assertEquals(listOf(AUTH_USER.uid), marked) }

    val result = repository.signOut()

    assertTrue(result.isSuccess)
    verify(exactly = 1) { auth.signOut() }
  }

  @Test
  fun signOut_whenThePhoneRefusesTheMark_failsAndStaysSignedIn() {
    refusesMarks = true
    val user = signedInUser()
    every { auth.currentUser } returns user

    val result = repository.signOut()

    assertTrue(result.isFailure)
    verify(exactly = 0) { auth.signOut() }
  }

  @Test
  fun signOut_withoutASession_marksNothing() {
    every { auth.currentUser } returns null
    every { auth.signOut() } just runs

    repository.signOut()

    assertTrue(marked.isEmpty())
  }

  @Test
  fun reauthenticateWithGoogle_rejectsUnsupportedCredential() = runBlocking {
    val result = repository.reauthenticateWithGoogle(mockk<Credential>())

    assertTrue(result.isFailure)
    assertEquals("Unsupported Google credential", result.exceptionOrNull()?.message)
  }

  @Test
  fun reauthenticateWithGoogle_authenticatesTheSignedInUserWithoutSigningIn() = runBlocking {
    val user = signedInUser()
    val authCredential = mockk<AuthCredential>()
    every { auth.currentUser } returns user
    convertsCredentialTo(authCredential)
    every { user.reauthenticate(authCredential) } returns Tasks.forResult(null)

    val result = repository.reauthenticateWithGoogle(googleCredential())

    assertEquals(AUTH_USER, result.getOrNull())
    verify(exactly = 1) { user.reauthenticate(authCredential) }
    // Signing in would hand the session to whichever account the credential names.
    verify(exactly = 0) { auth.signInWithCredential(any()) }
  }

  @Test
  fun reauthenticateWithGoogle_withoutASession_fails() = runBlocking {
    every { auth.currentUser } returns null

    val result = repository.reauthenticateWithGoogle(googleCredential())

    assertEquals("No signed-in user to reauthenticate", result.exceptionOrNull()?.message)
  }

  @Test
  fun reauthenticateWithGoogle_whenFirebaseRefusesTheCredential_returnsItsFailure() = runBlocking {
    // What Firebase answers for a credential that is not the signed-in account's.
    val user = signedInUser()
    val authCredential = mockk<AuthCredential>()
    val failure = IllegalStateException("The credential is another user's")
    every { auth.currentUser } returns user
    convertsCredentialTo(authCredential)
    every { user.reauthenticate(authCredential) } returns Tasks.forException(failure)

    val result = repository.reauthenticateWithGoogle(googleCredential())

    assertEquals(failure, result.exceptionOrNull())
  }

  @Test
  fun reauthenticateWithGoogle_whenTheSessionChangedMeanwhile_fails() = runBlocking {
    val user = signedInUser()
    val authCredential = mockk<AuthCredential>()
    every { auth.currentUser } returns user
    convertsCredentialTo(authCredential)
    // The session ends while Firebase answers, as it does when the account is disabled.
    every { user.reauthenticate(authCredential) } answers
        {
          every { auth.currentUser } returns null
          Tasks.forResult(null)
        }

    val result = repository.reauthenticateWithGoogle(googleCredential())

    assertEquals("The session changed while reauthenticating", result.exceptionOrNull()?.message)
  }

  @Test
  fun reauthenticateWithGoogle_rethrowsCancellation() {
    val cancellation = CancellationException("Reauthentication cancelled")
    every { auth.currentUser } returns signedInUser()
    every { helper.extractIdTokenCredential(any()) } throws cancellation

    val thrown =
        assertThrows(CancellationException::class.java) {
          runBlocking { repository.reauthenticateWithGoogle(googleCredential()) }
        }
    assertEquals(cancellation, thrown)
  }

  @Test
  fun deleteAccount_deletesTheSignedInAccount() = runBlocking {
    val user = signedInUser()
    every { auth.currentUser } returns user
    every { user.delete() } returns Tasks.forResult(null)

    val result = repository.deleteAccount(AUTH_USER.uid)

    assertTrue(result.isSuccess)
    verify(exactly = 1) { user.delete() }
  }

  @Test
  fun deleteAccount_withAnotherUid_deletesNothing() = runBlocking {
    val user = signedInUser()
    every { auth.currentUser } returns user

    val result = repository.deleteAccount("another-uid")

    assertEquals(
        "The account to delete is not the signed-in one",
        result.exceptionOrNull()?.message,
    )
    verify(exactly = 0) { user.delete() }
  }

  @Test
  fun deleteAccount_withoutASession_deletesNothing() = runBlocking {
    every { auth.currentUser } returns null

    val result = repository.deleteAccount(AUTH_USER.uid)

    assertEquals("No signed-in account to delete", result.exceptionOrNull()?.message)
  }

  @Test
  fun deleteAccount_whenTheAuthenticationIsTooOld_wrapsTheFailure() = runBlocking {
    val user = signedInUser()
    val failure =
        FirebaseAuthRecentLoginRequiredException(
            "ERROR_REQUIRES_RECENT_LOGIN",
            "This operation is sensitive and requires recent authentication.",
        )
    every { auth.currentUser } returns user
    every { user.delete() } returns Tasks.forException(failure)

    val result = repository.deleteAccount(AUTH_USER.uid)

    assertTrue(result.exceptionOrNull() is RecentLoginRequiredException)
    assertEquals(failure, result.exceptionOrNull()?.cause)
  }

  @Test
  fun deleteAccount_rethrowsCancellation() {
    val cancellation = CancellationException("Deletion cancelled")
    val user = signedInUser()
    every { auth.currentUser } returns user
    every { user.delete() } throws cancellation

    val thrown =
        assertThrows(CancellationException::class.java) {
          runBlocking { repository.deleteAccount(AUTH_USER.uid) }
        }
    assertEquals(cancellation, thrown)
  }

  /** The id token listener the repository registered, once [registerIdTokenListeners] is set. */
  private val idTokenListener = slot<FirebaseAuth.IdTokenListener>()

  /**
   * Like Firebase, calls each id token listener on registration with the current user, [signedIn].
   */
  private fun registerIdTokenListeners(signedIn: FirebaseUser? = null) {
    every { auth.currentUser } returns signedIn
    every { auth.addIdTokenListener(capture(idTokenListener)) } answers
        {
          idTokenListener.captured.onIdTokenChanged(auth)
        }
    every { auth.removeIdTokenListener(any<FirebaseAuth.IdTokenListener>()) } just runs
  }

  /**
   * Makes the helper turn the test credential into [authCredential], as the production one does.
   */
  private fun convertsCredentialTo(authCredential: AuthCredential) {
    val googleIdToken = mockk<GoogleIdTokenCredential>()
    every { helper.extractIdTokenCredential(any()) } returns googleIdToken
    every { googleIdToken.idToken } returns "id-token"
    every { helper.toFirebaseCredential("id-token") } returns authCredential
  }

  /** A Firebase user mapping to [AUTH_USER]. */
  private fun signedInUser(): FirebaseUser {
    val user = mockk<FirebaseUser>()
    every { user.uid } returns AUTH_USER.uid
    every { user.email } returns AUTH_USER.email
    every { user.displayName } returns AUTH_USER.displayName
    return user
  }

  /**
   * Makes the Google sign-in succeed as [user], who is then the current user. Like Firebase, it
   * then notifies the id token listener, unless [notifies] is false for the test to do it.
   */
  private fun signInWith(user: FirebaseUser, notifies: Boolean = true) {
    val authCredential = mockk<AuthCredential>()
    val authResult = mockk<AuthResult>()
    convertsCredentialTo(authCredential)
    every { authResult.user } returns user
    every { auth.signInWithCredential(authCredential) } answers
        {
          every { auth.currentUser } returns user
          if (notifies) idTokenListener.captured.onIdTokenChanged(auth)
          Tasks.forResult(authResult)
        }
  }

  // Helper function to create a mock Google credential for testing.
  private fun googleCredential(): CustomCredential =
      CustomCredential(TYPE_GOOGLE_ID_TOKEN_CREDENTIAL, Bundle())

  private companion object {
    val AUTH_USER = AuthUser(uid = "uid-1", email = "ada@example.com", displayName = "Ada")
  }
}
