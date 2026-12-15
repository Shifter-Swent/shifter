// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>

package com.swent.shifter.ui.authentication

import android.content.Context
import androidx.credentials.Credential
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.exceptions.NoCredentialException
import androidx.lifecycle.viewmodel.CreationExtras
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.swent.shifter.R
import com.swent.shifter.model.authentication.AuthUser
import com.swent.shifter.model.authentication.FakeAuthRepository
import com.swent.shifter.model.user.CURRENT_TERMS_VERSION
import com.swent.shifter.model.user.FakeAccountLocalData
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.UserRepositoryException
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SignInViewModelTest {

  private val context = mockk<Context>()
  private val credentialManager = mockk<CredentialManager>()
  private val repository = FakeAuthRepository()
  private val userRepository = FakeUserRepository()
  private val localData = FakeAccountLocalData()
  private val viewModel =
      SignInViewModel(repository, userRepository, localData, Dispatchers.Unconfined)

  // Set up the mock context to return a default web client ID for testing
  init {
    every { context.getString(R.string.default_web_client_id) } returns "web-client-id"
  }

  @Test
  fun signIn_acceptsGoogleAccountDifferentFromDeviceAccount() {
    val newGoogleAccountCredential = mockk<Credential>()
    val user = AuthUser(uid = "uid-1", email = "ada@example.com", displayName = "Ada")
    repository.signInResult = Result.success(user)
    stubCredentialManager(newGoogleAccountCredential)

    viewModel.signIn(context, credentialManager)

    // Wait for the coroutine to complete and the state to be updated
    shadowOf(android.os.Looper.getMainLooper()).idle()

    assertEquals(newGoogleAccountCredential, repository.receivedCredential)
    assertEquals(user, viewModel.uiState.value.user)
    assertTrue(viewModel.uiState.value.error == null)
  }

  @Test
  fun signIn_acceptsAnyGoogleAccountReturnedByCredentialManager() {
    val firstAccountCredential = mockk<Credential>()
    val secondAccountCredential = mockk<Credential>()
    repository.signInResult =
        Result.success(AuthUser(uid = "uid-1", email = null, displayName = null))

    stubCredentialManager(firstAccountCredential)
    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()
    assertEquals(firstAccountCredential, repository.receivedCredential)

    stubCredentialManager(secondAccountCredential)
    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()
    assertEquals(secondAccountCredential, repository.receivedCredential)

    // Verify that the CredentialManager was called twice with the correct request type
    val requests = mutableListOf<GetCredentialRequest>()
    coVerify(exactly = 2) { credentialManager.getCredential(context, capture(requests)) }
    assertTrue(requests.all { it.credentialOptions.single() is GetSignInWithGoogleOption })
  }

  @Test
  fun signIn_success_raisesSignedInEventUntilHandled() {
    val user = AuthUser(uid = "uid-1", email = "ada@example.com", displayName = "Ada")
    repository.signInResult = Result.success(user)
    stubCredentialManager(mockk<Credential>())

    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()
    assertTrue(viewModel.uiState.value.signedIn)

    viewModel.onSignedInHandled()

    // The event is consumed, but the user stays signed in.
    assertFalse(viewModel.uiState.value.signedIn)
    assertEquals(user, viewModel.uiState.value.user)
  }

  @Test
  fun signIn_failure_doesNotRaiseSignedInEvent() {
    repository.signInResult = Result.failure(IllegalStateException("Repository unavailable"))
    stubCredentialManager(mockk<Credential>())

    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    assertFalse(viewModel.uiState.value.signedIn)
  }

  @Test
  fun signIn_repositoryFailure_setsErrorAndClearsUser() {
    val credential = mockk<Credential>()
    repository.signInResult = Result.failure(IllegalStateException("Repository unavailable"))
    stubCredentialManager(credential)

    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    assertEquals(R.string.sign_in_error_failed, viewModel.uiState.value.error?.target)
    assertNull(viewModel.uiState.value.user)
    assertFalse(viewModel.uiState.value.isLoading)
  }

  @Test
  fun signIn_credentialManagerFailure_setsErrorAndClearsLoading() {
    coEvery { credentialManager.getCredential(context, any<GetCredentialRequest>()) } throws
        GetCredentialUnknownException("Credential provider unavailable")

    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    assertEquals(R.string.sign_in_error_failed, viewModel.uiState.value.error?.target)
    assertNull(viewModel.uiState.value.user)
    assertFalse(viewModel.uiState.value.isLoading)
  }

  @Test
  fun onErrorShown_forgetsTheError() {
    coEvery { credentialManager.getCredential(context, any<GetCredentialRequest>()) } throws
        GetCredentialUnknownException("Credential provider unavailable")

    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()
    assertTrue(viewModel.uiState.value.error != null)

    viewModel.onErrorShown()

    assertNull(viewModel.uiState.value.error)
  }

  @Test
  fun signIn_failingTwiceForTheSameReason_reportsEachFailure() {
    coEvery { credentialManager.getCredential(context, any<GetCredentialRequest>()) } throws
        GetCredentialUnknownException("Credential provider unavailable")
    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()
    val first = viewModel.uiState.value.error

    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    // The same reason, but a new failure, so that the screen says it again.
    assertEquals(first?.target, viewModel.uiState.value.error?.target)
    assertNotSame(first, viewModel.uiState.value.error)
  }

  @Test
  fun signIn_userCancellation_clearsLoadingWithoutError() {
    coEvery { credentialManager.getCredential(context, any<GetCredentialRequest>()) } throws
        GetCredentialCancellationException()

    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    assertNull(viewModel.uiState.value.error)
    assertNull(viewModel.uiState.value.user)
    assertFalse(viewModel.uiState.value.isLoading)
  }

  @Test
  fun signIn_noCredential_setsNoAccountErrorAndClearsLoading() {
    coEvery { credentialManager.getCredential(context, any<GetCredentialRequest>()) } throws
        NoCredentialException()

    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    assertEquals(R.string.sign_in_error_no_account, viewModel.uiState.value.error?.target)
    assertNull(viewModel.uiState.value.user)
    assertFalse(viewModel.uiState.value.isLoading)
  }

  @Test
  fun signIn_setsLoadingWhileWaitingForCredentialThenClearsIt() {
    // Use a CompletableDeferred to simulate a long-running credential retrieval
    val credentialResponse = CompletableDeferred<GetCredentialResponse>()
    // Stub the CredentialManager to return the CompletableDeferred when getCredential is called
    coEvery { credentialManager.getCredential(context, any<GetCredentialRequest>()) } coAnswers
        {
          credentialResponse.await()
        }

    // Start the sign-in process
    viewModel.signIn(context, credentialManager)
    assertTrue(viewModel.uiState.value.isLoading)

    // Complete the credential retrieval with a mock credential
    credentialResponse.complete(mockk(relaxed = true))
    shadowOf(android.os.Looper.getMainLooper()).idle()

    assertFalse(viewModel.uiState.value.isLoading)
  }

  @Test
  fun signIn_unexpectedException_setsUnexpectedErrorAndClearsLoading() {
    coEvery { credentialManager.getCredential(context, any<GetCredentialRequest>()) } throws
        IllegalStateException("Play services missing")

    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    assertEquals(R.string.sign_in_error_failed, viewModel.uiState.value.error?.target)
    assertNull(viewModel.uiState.value.user)
    assertFalse(viewModel.uiState.value.isLoading)
  }

  @Test
  fun signIn_coroutineCancellation_doesNotShowError() {
    coEvery { credentialManager.getCredential(context, any<GetCredentialRequest>()) } throws
        CancellationException("ViewModel cleared")

    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    // Coroutine cancellation is not a sign-in error
    assertNull(viewModel.uiState.value.error)
  }

  @Test
  fun signIn_whileAlreadySigningIn_doesNotRequestASecondCredential() {
    val credentialResponse = CompletableDeferred<GetCredentialResponse>()
    coEvery { credentialManager.getCredential(context, any<GetCredentialRequest>()) } coAnswers
        {
          credentialResponse.await()
        }

    // A double tap on the button must not open the account picker twice.
    viewModel.signIn(context, credentialManager)
    viewModel.signIn(context, credentialManager)
    credentialResponse.complete(mockk(relaxed = true))
    shadowOf(android.os.Looper.getMainLooper()).idle()

    coVerify(exactly = 1) { credentialManager.getCredential(context, any<GetCredentialRequest>()) }
  }

  @Test
  fun factory_createsViewModelOnTheGivenRepositories() {
    val credential = mockk<Credential>()
    val user = AuthUser(uid = "uid-1", email = "ada@example.com", displayName = "Ada")
    repository.signInResult = Result.success(user)
    stubCredentialManager(credential)
    val built =
        SignInViewModel.factory(repository, userRepository, localData, Dispatchers.Unconfined)
            .create(SignInViewModel::class.java, CreationExtras.Empty)

    built.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    assertEquals(credential, repository.receivedCredential)
    assertEquals(user, built.uiState.value.user)
  }

  @Test
  fun signIn_newAccount_asksForTheModeWithoutCreatingAProfile() {
    signInAda(viewModel)

    // The profile is created with the mode chosen, on the next screen.
    assertTrue(viewModel.uiState.value.noProfile)
    assertNull(viewModel.uiState.value.signedInAs)
    assertFalse("uid-1" in userRepository.users)
  }

  @Test
  fun signIn_accountWithAMode_entersItWithoutChangingIt() {
    userRepository.users["uid-1"] = ada(mode = UserMode.ORGANIZER)

    signInAda(viewModel)

    assertEquals(UserMode.ORGANIZER, userRepository.users.getValue("uid-1").mode)
    assertEquals(UserMode.ORGANIZER, viewModel.uiState.value.signedInAs)
    assertFalse(viewModel.uiState.value.noProfile)
  }

  @Test
  fun signIn_accountWithOlderTerms_asksForThemBeforeItsMode() {
    userRepository.users["uid-1"] = ada(mode = UserMode.ORGANIZER, terms = "2026-01")

    signInAda(viewModel)

    assertEquals(UserMode.ORGANIZER, viewModel.uiState.value.termsChangedFor)
    assertNull(viewModel.uiState.value.signedInAs)
    assertTrue(viewModel.uiState.value.signedIn)

    viewModel.onSignedInHandled()

    assertNull(viewModel.uiState.value.termsChangedFor)
    assertFalse(viewModel.uiState.value.signedIn)
  }

  @Test
  fun signIn_accountWithoutTerms_asksForThemBeforeVolunteer() {
    // A profile from before the terms were stored, and without a mode.
    userRepository.users["uid-1"] = ada(mode = null, terms = null)

    signInAda(viewModel)

    assertEquals(UserMode.VOLUNTEER, viewModel.uiState.value.termsChangedFor)
  }

  @Test
  fun signIn_accountWithoutAMode_entersVolunteerWithoutAsking() {
    userRepository.users["uid-1"] = ada(mode = null)

    signInAda(viewModel)

    assertEquals(UserMode.VOLUNTEER, viewModel.uiState.value.signedInAs)
    assertFalse(viewModel.uiState.value.noProfile)
  }

  @Test
  fun signIn_profileFailure_signsOutAndShowsError() {
    repository.signInResult =
        Result.success(AuthUser(uid = "uid-1", email = "ada@example.com", displayName = "Ada"))
    userRepository.failure = UserRepositoryException.Unavailable()
    stubCredentialManager(mockk<Credential>())

    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    // A session without a profile must not survive, or the next launch would skip sign-in.
    assertEquals(1, repository.signOutCalls)
    assertNull(repository.currentUser())
    assertEquals(R.string.sign_in_error_profile, viewModel.uiState.value.error?.target)
    assertFalse(viewModel.uiState.value.signedIn)
    assertNull(viewModel.uiState.value.user)
    assertFalse(viewModel.uiState.value.isLoading)
  }

  @Test
  fun signIn_unexpectedProfileFailure_signsOutAndShowsError() {
    repository.signInResult =
        Result.success(AuthUser(uid = "uid-1", email = "ada@example.com", displayName = "Ada"))
    userRepository.failure = IllegalStateException("Mapper bug")
    stubCredentialManager(mockk<Credential>())

    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    // Not only repository errors: any failure must close the session without a profile.
    assertEquals(1, repository.signOutCalls)
    assertNull(repository.currentUser())
    assertEquals(R.string.sign_in_error_profile, viewModel.uiState.value.error?.target)
    assertFalse(viewModel.uiState.value.signedIn)
  }

  @Test
  fun signIn_cancelledDuringProfileCreation_signsOutWithoutError() {
    repository.signInResult =
        Result.success(AuthUser(uid = "uid-1", email = "ada@example.com", displayName = "Ada"))
    userRepository.failure = CancellationException("ViewModel cleared")
    stubCredentialManager(mockk<Credential>())

    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    assertEquals(1, repository.signOutCalls)
    assertNull(repository.currentUser())
    assertNull(viewModel.uiState.value.error)
    assertFalse(viewModel.uiState.value.signedIn)
    assertFalse(viewModel.uiState.value.isLoading)
  }

  @Test
  fun signIn_profileFailureAndSignOutFailure_showsTheProfileError() {
    val user = AuthUser(uid = "uid-1", email = "ada@example.com", displayName = "Ada")
    repository.signInResult = Result.success(user)
    repository.signOutResult = Result.failure(IllegalStateException("Sign-out failed"))
    userRepository.failure = UserRepositoryException.Unavailable()
    stubCredentialManager(mockk<Credential>())

    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    // The session survived, but the user can only sign in again either way: same message, and
    // the failed sign-out is logged.
    assertEquals(user, repository.currentUser())
    assertEquals(R.string.sign_in_error_profile, viewModel.uiState.value.error?.target)
    assertFalse(viewModel.uiState.value.signedIn)
  }

  /** Signs Ada in through [signIn], until the profile is loaded. */
  private fun signInAda(signIn: SignInViewModel) {
    repository.signInResult =
        Result.success(AuthUser(uid = "uid-1", email = "ada@example.com", displayName = "Ada"))
    stubCredentialManager(mockk<Credential>())

    signIn.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()
  }

  /** Ada's profile with [mode], which accepted [terms]. */
  private fun ada(mode: UserMode?, terms: String? = CURRENT_TERMS_VERSION) =
      User(
          uid = "uid-1",
          displayName = "Ada",
          email = "ada@example.com",
          createdAt = Instant.EPOCH,
          mode = mode,
          acceptedTermsVersion = terms,
      )

  @Test
  fun signIn_withATombstonedAccount_offersToFinishTheDeletionInsteadOfOnboarding() {
    val user = AuthUser(uid = "uid-1", email = "ada@example.com", displayName = "Ada")
    repository.signInResult = Result.success(user)
    runBlocking {
      userRepository.getOrCreateUser("uid-1", "Ada", "ada@example.com", CURRENT_TERMS_VERSION)
      userRepository.deleteAccountData("uid-1")
    }
    stubCredentialManager(mockk<Credential>())

    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    assertTrue(viewModel.uiState.value.deleting)
    // The screen navigates on signedIn alone, so a deletion that does not raise it is never shown.
    assertTrue(viewModel.uiState.value.signedIn)
    assertFalse("a tombstone is never a new account", viewModel.uiState.value.noProfile)
  }

  @Test
  fun signIn_whenTheProfileReadReportsADeletion_offersToFinishItInsteadOfSigningOut() {
    val user = AuthUser(uid = "uid-1", email = "ada@example.com", displayName = "Ada")
    repository.signInResult = Result.success(user)
    runBlocking {
      userRepository.getOrCreateUser("uid-1", "Ada", "ada@example.com", CURRENT_TERMS_VERSION)
    }
    // The gate saw no tombstone, and getOrCreateUser is the one that finds it.
    userRepository.getOrCreateFailure = UserRepositoryException.DeletionInProgress()
    stubCredentialManager(mockk<Credential>())

    viewModel.signIn(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    assertTrue(viewModel.uiState.value.deleting)
    assertEquals(0, repository.signOutCalls)
  }

  @Test
  fun init_whenAPhoneOwesACleanupAndNobodyIsSignedIn_clearsIt() {
    val owed = FakeAccountLocalData(pending = setOf("uid-gone"))
    // Only an account this phone already holds a tombstone for is cleared.
    runBlocking {
      userRepository.getOrCreateUser("uid-gone", "Gone", "gone@x.ch", CURRENT_TERMS_VERSION)
      userRepository.deleteAccountData("uid-gone")
    }

    SignInViewModel(FakeAuthRepository(), userRepository, owed, Dispatchers.Unconfined)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    assertEquals(listOf("uid-gone"), owed.cleared)
    // Nothing here proves the account is gone, so the mark stays and the gate keeps working.
    assertEquals(setOf("uid-gone"), owed.pendingDeletions())
  }

  @Test
  fun init_whenThePhoneKnowsTheAccountWasDeleted_clearsItWithoutACachedTombstone() {
    // Firestore's cache was cleared, so only the phone's own record says the account is gone.
    val owed = FakeAccountLocalData(pending = setOf("uid-gone"), deleted = setOf("uid-gone"))

    SignInViewModel(FakeAuthRepository(), userRepository, owed, Dispatchers.Unconfined)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    assertEquals(listOf("uid-gone"), owed.cleared)
    assertEquals(setOf("uid-gone"), owed.pendingDeletions())
  }

  @Test
  fun signIn_whenThePhoneCannotBeCleared_keepsTheMarkAndSignsInAnyway() {
    val owed = FakeAccountLocalData(pending = setOf("uid-gone"))
    owed.clearFailure = IllegalStateException("The file is locked")
    runBlocking {
      userRepository.getOrCreateUser("uid-gone", "Gone", "gone@x.ch", CURRENT_TERMS_VERSION)
      userRepository.deleteAccountData("uid-gone")
    }

    val model = SignInViewModel(repository, userRepository, owed, Dispatchers.Unconfined)
    signInAda(model)

    // A cleanup that fails is logged, never fatal: the mark brings it back at a later launch.
    assertEquals(setOf("uid-gone"), owed.pendingDeletions())
    assertTrue(model.uiState.value.noProfile)
  }

  @Test
  fun init_whenAnotherAccountIsSignedIn_leavesTheOwedCleanupAlone() {
    val owed = FakeAccountLocalData(pending = setOf("uid-gone"))
    val other = AuthUser(uid = "uid-other", email = null, displayName = null)

    SignInViewModel(
        FakeAuthRepository(signedInUser = other),
        userRepository,
        owed,
        Dispatchers.Unconfined,
    )
    shadowOf(android.os.Looper.getMainLooper()).idle()

    assertTrue("another account's data is never cleared", owed.cleared.isEmpty())
    assertEquals(setOf("uid-gone"), owed.pendingDeletions())
  }

  @Test
  fun init_whenThePhoneHoldsNoTombstone_leavesTheOwedCleanupAlone() {
    val owed = FakeAccountLocalData(pending = setOf("uid-whole"))

    SignInViewModel(FakeAuthRepository(), userRepository, owed, Dispatchers.Unconfined)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    // A mark that outlived a deletion which wrote nothing belongs to an account still whole.
    assertTrue("an account with no tombstone keeps its files", owed.cleared.isEmpty())
    assertEquals(setOf("uid-whole"), owed.pendingDeletions())
  }

  @Test
  fun init_whenTheSweepIsCancelled_stopsInsteadOfGoingOn() {
    val owed = FakeAccountLocalData(pending = setOf("uid-gone", "uid-other"))
    val cancelled =
        object : UserRepository by userRepository {
          override suspend fun hasCachedDeletionTombstone(uid: String): Boolean =
              throw CancellationException("the screen left")
        }

    SignInViewModel(FakeAuthRepository(), cancelled, owed, Dispatchers.Unconfined)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    // The cancellation ends the sweep rather than being logged for every account in turn.
    assertTrue(owed.cleared.isEmpty())
  }

  // Helper method to stub the CredentialManager to return a specific credential
  private fun stubCredentialManager(credential: Credential) {
    // Create a mock GetCredentialResponse that returns the provided credential
    val response = mockk<GetCredentialResponse>()
    every { response.credential } returns credential
    // Stub the CredentialManager to return the response when getCredential is called
    coEvery { credentialManager.getCredential(context, any<GetCredentialRequest>()) } returns
        response
  }
}
