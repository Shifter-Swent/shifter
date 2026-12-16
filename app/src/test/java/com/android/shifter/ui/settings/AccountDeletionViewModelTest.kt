// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import android.content.Context
import androidx.credentials.Credential
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialUnknownException
import com.swent.shifter.R
import com.swent.shifter.model.authentication.AuthRepository
import com.swent.shifter.model.authentication.AuthUser
import com.swent.shifter.model.authentication.FakeAuthRepository
import com.swent.shifter.model.authentication.RecentLoginRequiredException
import com.swent.shifter.model.user.AccountDeletion
import com.swent.shifter.model.user.AccountLocalData
import com.swent.shifter.model.user.FakeAccountLocalData
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.UserRepositoryException
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * What the deletion adds over the repositories it calls: the order, what each failure leaves the
 * user able to do, and the mark on the phone that outlives the process.
 */
@RunWith(RobolectricTestRunner::class)
class AccountDeletionViewModelTest {

  private val context = mockk<Context>()
  private val credentialManager = mockk<CredentialManager>()
  private val auth = FakeAuthRepository(signedInUser = ACCOUNT)
  private val users = FakeUserRepository(listOf(PROFILE))
  private val accountDeletion = mockk<AccountDeletion>()
  private val localData = FakeAccountLocalData(pending = setOf(UID))
  /** Shared by the ViewModels of one test, as the process-wide one is in production. */
  private val beingDeleted = mutableSetOf<String>()
  private val viewModel = viewModelWith()

  init {
    every { context.getString(R.string.default_web_client_id) } returns "web-client-id"
    auth.reauthenticateResult = Result.success(ACCOUNT)
    stubCredential(mockk<Credential>())
    // The state this screen is opened in: the deletion started and the server holds its tombstone.
    runBlocking { users.deleteAccountData(UID) }
  }

  @Test
  fun resume_deletesTheDataThenThePhoneThenTheAccount() {
    // No mark to begin with, so the one seen below can only have been written by the deletion.
    val unmarked = FakeAccountLocalData()
    unmarked.markUnsynced(UID)
    // The cache holds another account's tombstone and not this one's, which it may have evicted.
    val cache =
        object : UserRepository by users {
          override suspend fun cachedDeletionTombstones(): Set<String> = setOf(OTHER)
        }
    val model = viewModelWith(users = cache, localData = unmarked)
    // Read as the first irreversible write runs, and asserted outside: an assertion thrown in
    // there would be caught as a failed deletion instead of failing this test.
    var markedWhileDeleting: Set<String>? = null
    coEvery { accountDeletion.delete(UID) } coAnswers
        {
          markedWhileDeleting = unmarked.pendingDeletions()
        }

    resume(model)

    // The mark a later launch recovers from was on the phone before the data was touched, rather
    // than written once the deletion had succeeded.
    assertEquals(setOf(UID), markedWhileDeleting)
    assertEquals(AccountDeletionState.Finished, model.state.value)
    coVerify(exactly = 1) { accountDeletion.delete(UID) }
    assertNull("the authentication account is gone", auth.currentUser())
    assertEquals(listOf(UID), unmarked.cleared)
    // Deleting the account ended its session, so no other account can be signed out instead.
    assertEquals(0, auth.signOutCalls)
    assertTrue("the deletion is no longer owed", unmarked.pendingDeletions().isEmpty())
    assertTrue("nobody can send what it left", unmarked.unsyncedAccounts().isEmpty())
    // The tombstones the cache holds are kept before the cache is left to clear, and the account
    // itself whether or not its own is cached.
    assertEquals(setOf(UID, OTHER), unmarked.knownDeleted())
    assertEquals(setOf(UID), unmarked.cachesToClear())
  }

  @Test
  fun resume_whenTheCachedTombstonesCannotBeRead_keepsTheAccountAndStillOwesTheCleanup() {
    coEvery { accountDeletion.delete(UID) } returns Unit
    users.cachedTombstonesFailure = UserRepositoryException.Unknown(IllegalStateException("Disk"))

    resume()

    // The account is gone all the same, and kept as deleted; the cleanup, still owed, keeps what
    // the cache holds before it clears.
    assertEquals(AccountDeletionState.Finished, viewModel.state.value)
    assertTrue(localData.pendingDeletions().isEmpty())
    assertEquals(setOf(UID), localData.knownDeleted())
    assertEquals(setOf(UID), localData.cachesToClear())
  }

  @Test
  fun resume_whenTheCachedTombstonesNeverAnswer_keepsTheAccountAndStillOwesTheCleanup() {
    coEvery { accountDeletion.delete(UID) } returns Unit
    val hanging =
        object : UserRepository by users {
          override suspend fun cachedDeletionTombstones(): Set<String> = awaitCancellation()
        }

    onVirtualTime(repository = hanging) {
      it.resume(context, credentialManager)
      advanceUntilIdle()

      // The wait gives up, and the deletion is finished all the same, its cleanup still owed.
      assertEquals(AccountDeletionState.Finished, it.state.value)
      assertTrue(localData.pendingDeletions().isEmpty())
      assertEquals(setOf(UID), localData.knownDeleted())
      assertEquals(setOf(UID), localData.cachesToClear())
    }
  }

  @Test
  fun resume_whenThePhoneWillNotKeepTheTombstones_stillOwesTheCleanup() {
    coEvery { accountDeletion.delete(UID) } returns Unit
    localData.remembersDeleted = false

    resume()

    // A failure here never gives the cleanup up: it keeps the tombstones itself before it clears.
    assertEquals(AccountDeletionState.Finished, viewModel.state.value)
    assertTrue(localData.pendingDeletions().isEmpty())
    assertTrue(localData.knownDeleted().isEmpty())
    assertEquals(setOf(UID), localData.cachesToClear())
  }

  @Test
  fun resume_whenTheAccountIsNotProvedAgain_deletesNothing() {
    auth.reauthenticateResult = Result.failure(IllegalStateException("Another account"))

    resume()

    assertEquals(AccountDeletionState.MustFinish(needsCredential = true), viewModel.state.value)
    coVerify(exactly = 0) { accountDeletion.delete(any()) }
    assertEquals("a failed proof never drops the mark", setOf(UID), localData.pendingDeletions())
  }

  @Test
  fun resume_whenTheCredentialIsRefused_deletesNothing() {
    coEvery { credentialManager.getCredential(context, any<GetCredentialRequest>()) } throws
        GetCredentialCancellationException()

    resume()

    assertEquals(AccountDeletionState.MustFinish(needsCredential = true), viewModel.state.value)
    coVerify(exactly = 0) { accountDeletion.delete(any()) }
  }

  @Test
  fun resume_whenTheServerHoldsNoTombstone_keepsTheAccountAndDropsTheMark() {
    // A mark can outlive a deletion that never wrote anything; finishing it would then destroy an
    // account nobody deleted, so the server is asked before anything is touched.
    val whole = FakeUserRepository(listOf(PROFILE))
    val model = viewModelWith(users = whole)
    coEvery { accountDeletion.delete(any()) } returns Unit
    localData.markUnsynced(UID)

    resume(model)

    assertEquals(AccountDeletionState.Failed, model.state.value)
    coVerify(exactly = 0) { accountDeletion.delete(any()) }
    assertEquals(ACCOUNT, auth.currentUser())
    assertEquals("the account can still send it", setOf(UID), localData.unsyncedAccounts())
    assertTrue("the mark the server contradicts is dropped", localData.pendingDeletions().isEmpty())
  }

  @Test
  fun resume_whenTheDeletionCannotBeConfirmed_keepsTheAccountOut() {
    coEvery { accountDeletion.delete(any()) } returns Unit
    // The server cannot be reached, so whether the deletion started cannot be confirmed.
    users.failure = UserRepositoryException.Unavailable()

    resume()

    assertEquals(AccountDeletionState.Unreachable(needsCredential = true), viewModel.state.value)
    coVerify(exactly = 0) { accountDeletion.delete(any()) }
    assertEquals("an unconfirmed deletion stays owed", setOf(UID), localData.pendingDeletions())
  }

  @Test
  fun resume_whenTheDeletionIsConfirmed_offersOnlyToFinishIt() {
    coEvery { accountDeletion.delete(UID) } throws UserRepositoryException.Unavailable()

    resume()

    assertEquals(AccountDeletionState.MustFinish(needsCredential = false), viewModel.state.value)
    assertEquals(setOf(UID), localData.pendingDeletions())
  }

  @Test
  fun resume_whenTheAccountStillOwnsEventsAndNothingIsWritten_saysSoAndKeepsIt() {
    coEvery { accountDeletion.delete(UID) } throws
        UserRepositoryException.OwnsEvents(listOf("e1", "e2"), alreadyStarted = false)
    localData.markUnsynced(UID)

    resume()

    assertEquals(AccountDeletionState.OwnsEvents(2, mustFinish = false), viewModel.state.value)
    assertTrue(localData.pendingDeletions().isEmpty())
    assertEquals("the account can still send it", setOf(UID), localData.unsyncedAccounts())
  }

  @Test
  fun resume_whenTheAccountStillOwnsEventsAfterItStarted_cannotBeKept() {
    coEvery { accountDeletion.delete(UID) } throws
        UserRepositoryException.OwnsEvents(listOf("e1"), alreadyStarted = true)

    resume()

    assertEquals(AccountDeletionState.OwnsEvents(1, mustFinish = true), viewModel.state.value)
    assertEquals(setOf(UID), localData.pendingDeletions())

    // Resumed from here once the association has deleted the events: the account was proved
    // for the attempt before, so no picker opens again.
    resume()

    assertEquals(AccountDeletionState.OwnsEvents(1, mustFinish = true), viewModel.state.value)
    coVerify(exactly = 1) { credentialManager.getCredential(context, any<GetCredentialRequest>()) }
  }

  @Test
  fun resume_whenTheAuthenticationGrewTooOld_asksForTheAccountAgain() {
    coEvery { accountDeletion.delete(UID) } returns Unit
    auth.deleteAccountResult = Result.failure(RecentLoginRequiredException())

    resume()

    assertEquals(AccountDeletionState.MustFinish(needsCredential = true), viewModel.state.value)
    assertEquals(setOf(UID), localData.pendingDeletions())
    assertEquals(
        "the phone went first, so the account is left to retry",
        listOf(UID),
        localData.cleared,
    )
  }

  @Test
  fun resume_whenTheAccountCannotBeDeleted_triesAgainWithoutAskingForTheAccount() {
    coEvery { accountDeletion.delete(UID) } returns Unit
    auth.deleteAccountResult = Result.failure(IllegalStateException("Backend unreachable"))

    resume()

    assertEquals(AccountDeletionState.MustFinish(needsCredential = false), viewModel.state.value)
    // The outcome is unknown, so the deletion stays owed and the account is left to retry.
    assertEquals(setOf(UID), localData.pendingDeletions())
    assertEquals(listOf(UID), localData.cleared)
  }

  @Test
  fun resume_whenThePhoneWillNotForgetTheMark_stillReportsWhatTheServerDid() {
    coEvery { accountDeletion.delete(UID) } throws
        UserRepositoryException.OwnsEvents(listOf("e1"), alreadyStarted = false)
    localData.endsDeletions = false

    resume()

    // The server's answer is what the user is told; a mark the phone kept is found at a launch.
    assertEquals(AccountDeletionState.OwnsEvents(1, mustFinish = false), viewModel.state.value)
    assertEquals(setOf(UID), localData.pendingDeletions())
  }

  @Test
  fun resume_whenThePhoneCannotBeCleared_keepsTheAccountToResumeWith() {
    coEvery { accountDeletion.delete(UID) } returns Unit
    localData.clearFailure = IllegalStateException("The file is locked")

    resume()

    // The account outlives the failure, so the deletion can still be finished.
    assertEquals(AccountDeletionState.MustFinish(needsCredential = false), viewModel.state.value)
    assertEquals(ACCOUNT, auth.currentUser())
    assertEquals(setOf(UID), localData.pendingDeletions())
  }

  @Test
  fun resume_whenThePhoneWillNotKeepTheMark_startsNothing() {
    localData.marksDeletions = false
    coEvery { accountDeletion.delete(any()) } returns Unit

    resume()

    // A deletion nothing remembers could not be finished after the process dies.
    coVerify(exactly = 0) { accountDeletion.delete(any()) }
    assertEquals(ACCOUNT, auth.currentUser())
  }

  @Test
  fun resume_whileOneIsRunning_startsOnlyOne() {
    val held = CompletableDeferred<Unit>()
    coEvery { accountDeletion.delete(UID) } coAnswers { held.await() }

    resume()
    assertEquals(AccountDeletionState.Running, viewModel.state.value)
    resume()
    held.complete(Unit)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    coVerify(exactly = 1) { accountDeletion.delete(UID) }
  }

  @Test
  fun resume_whenTheDeletionFailedAndWroteNothing_givesTheAccountBack() {
    coEvery { accountDeletion.delete(UID) } throws UserRepositoryException.Unavailable()
    // The tombstone this screen was opened on, then the server's answer once the deletion failed:
    // nothing is there, so nothing was written and the account is whole.
    val server = mockk<UserRepository>()
    coEvery { server.hasDeletionTombstone(UID) } returnsMany listOf(true, false)
    val model = viewModelWith(users = server)
    localData.markUnsynced(UID)

    resume(model)

    assertEquals(AccountDeletionState.Failed, model.state.value)
    assertTrue("the mark the server contradicts is dropped", localData.pendingDeletions().isEmpty())
    assertEquals("the account can still send it", setOf(UID), localData.unsyncedAccounts())
  }

  @Test
  fun resume_whenCancelled_isNeverTakenForAFailedDeletion() {
    coEvery { accountDeletion.delete(UID) } throws CancellationException("The screen is gone")

    resume()

    // Reported as nothing: a cancellation says nothing about what the server did.
    coVerify(exactly = 1) { accountDeletion.delete(UID) }
    assertEquals(AccountDeletionState.Running, viewModel.state.value)
  }

  @Test
  fun signOut_closesTheSession() {
    viewModel.signOut()

    assertNull(auth.currentUser())
  }

  @Test
  fun resume_afterAnUnreachableServer_asksForNoAccountItDidNotNeed() {
    // A failure that needs no credential, then a server that cannot be reached.
    coEvery { accountDeletion.delete(UID) } throws UserRepositoryException.Unavailable()
    resume()
    users.failure = UserRepositoryException.Unavailable()
    resume()
    assertEquals(AccountDeletionState.Unreachable(needsCredential = false), viewModel.state.value)

    users.failure = null
    resume()

    // Once, for the first attempt: Unreachable carried that no proof was needed after it.
    coVerify(exactly = 1) { credentialManager.getCredential(context, any<GetCredentialRequest>()) }
  }

  @Test
  fun resume_whenTheAccountIsRefusedAfterAnUnreachableServer_dropsTheStaleFailure() {
    users.failure = UserRepositoryException.Unavailable()
    resume()
    assertEquals(AccountDeletionState.Unreachable(needsCredential = true), viewModel.state.value)

    users.failure = null
    coEvery { credentialManager.getCredential(context, any<GetCredentialRequest>()) } throws
        GetCredentialCancellationException()
    resume()

    // The server answered this time, so the account is owed a proof, not an old network error.
    assertEquals(AccountDeletionState.MustFinish(needsCredential = true), viewModel.state.value)
  }

  @Test
  fun resume_whenTheDataDeletionNeverAnswers_leavesItOwedAndTheAccountWhole() = onVirtualTime {
    coEvery { accountDeletion.delete(UID) } coAnswers { awaitCancellation() }

    it.resume(context, credentialManager)
    advanceUntilIdle()

    // The wait stopped; the writes did not, so the deletion is owed rather than failed.
    assertEquals(AccountDeletionState.MustFinish(needsCredential = false), it.state.value)
    assertEquals(setOf(UID), localData.pendingDeletions())
    assertEquals("the authentication account is untouched", ACCOUNT, auth.currentUser())
    assertTrue("the phone keeps its files", localData.cleared.isEmpty())
  }

  @Test
  fun resume_whenTheAuthDeletionNeverAnswers_leavesItOwedWithTheAccountThere() {
    coEvery { accountDeletion.delete(UID) } returns Unit
    val hung =
        object : AuthRepository by auth {
          override suspend fun deleteAccount(uid: String): Result<Unit> = awaitCancellation()
        }

    onVirtualTime(hung) {
      it.resume(context, credentialManager)
      advanceUntilIdle()

      assertEquals(AccountDeletionState.MustFinish(needsCredential = false), it.state.value)
      assertEquals(setOf(UID), localData.pendingDeletions())
      assertEquals("the phone went first", listOf(UID), localData.cleared)
    }
  }

  @Test
  fun resume_withoutASession_doesNothing() {
    auth.endSession()
    coEvery { accountDeletion.delete(any()) } returns Unit

    resume()

    coVerify(exactly = 0) { accountDeletion.delete(any()) }
    assertFalse(viewModel.state.value is AccountDeletionState.Running)
  }

  @Test
  fun start_deletesTheDataThenThePhoneThenTheAccount() {
    val phone = FakeAccountLocalData()
    var markedWhileDeleting: Set<String>? = null
    coEvery { accountDeletion.delete(UID) } coAnswers
        {
          markedWhileDeleting = phone.pendingDeletions()
        }

    val model = start(phone = phone)

    // The mark a later launch recovers from was written before anything was destroyed.
    assertEquals(setOf(UID), markedWhileDeleting)
    assertEquals(AccountDeletionState.Finished, model.state.value)
    assertNull("the authentication account is gone", auth.currentUser())
    assertEquals("the phone went before the account", listOf(UID), phone.cleared)
    assertTrue("the deletion is no longer owed", phone.pendingDeletions().isEmpty())
  }

  @Test
  fun start_whenThePickerIsLeftAlone_changesNothing() {
    coEvery { credentialManager.getCredential(context, any<GetCredentialRequest>()) } throws
        GetCredentialCancellationException()
    val phone = FakeAccountLocalData()

    val model = start(phone = phone)

    // A picker closed by hand is not a failure either: there is nothing to tell the user.
    assertEquals(AccountDeletionState.Idle, model.state.value)
    coVerify(exactly = 0) { accountDeletion.delete(any()) }
    assertTrue("nothing is owed", phone.pendingDeletions().isEmpty())
    assertEquals(ACCOUNT, auth.currentUser())
  }

  @Test
  fun start_whenAnotherAccountIsProved_changesNothing() {
    auth.reauthenticateResult =
        Result.success(AuthUser(uid = "uid-other", email = null, displayName = null))
    val phone = FakeAccountLocalData()

    val model = start(phone = phone)

    // The account signed in was never proved, so nothing of it may be deleted.
    assertEquals(AccountDeletionState.Failed, model.state.value)
    coVerify(exactly = 0) { accountDeletion.delete(any()) }
    assertTrue("nothing is owed", phone.pendingDeletions().isEmpty())
    assertEquals(ACCOUNT, auth.currentUser())
  }

  @Test
  fun start_whenTheAccountStillOwnsEvents_keepsItAndSaysSo() {
    coEvery { accountDeletion.delete(UID) } throws
        UserRepositoryException.OwnsEvents(listOf("event-1", "event-2"), alreadyStarted = false)
    val phone = FakeAccountLocalData()

    val model = start(phone = phone)

    assertEquals(AccountDeletionState.OwnsEvents(2, mustFinish = false), model.state.value)
    // Nothing was written, so the account goes on being used until its events are gone.
    assertTrue("nothing is owed", phone.pendingDeletions().isEmpty())
    assertEquals(ACCOUNT, auth.currentUser())
  }

  @Test
  fun start_whenTheDataCannotBeDeletedAndTheServerSaysSo_keepsTheAccount() {
    coEvery { accountDeletion.delete(UID) } throws UserRepositoryException.Unknown()
    val phone = FakeAccountLocalData()

    // The server holds no tombstone, which is the only proof that nothing was written.
    val model = start(phone = phone)

    assertEquals(AccountDeletionState.Failed, model.state.value)
    assertTrue("nothing is owed", phone.pendingDeletions().isEmpty())
    assertEquals(ACCOUNT, auth.currentUser())
  }

  @Test
  fun start_whenThePhoneCannotMarkIt_keepsTheAccount() {
    val phone = FakeAccountLocalData().apply { marksDeletions = false }
    coEvery { accountDeletion.delete(UID) } returns Unit

    val model = start(phone = phone)

    // A deletion nothing remembers could not be finished, so none is started: the account stays.
    assertEquals(AccountDeletionState.Failed, model.state.value)
    coVerify(exactly = 0) { accountDeletion.delete(any()) }
    assertEquals(ACCOUNT, auth.currentUser())
  }

  @Test
  fun start_whileOneRuns_startsNoSecond() {
    val running = CompletableDeferred<Unit>()
    coEvery { accountDeletion.delete(UID) } coAnswers { running.await() }
    val model = start()

    model.start(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    coVerify(exactly = 1) { accountDeletion.delete(UID) }
    assertEquals(AccountDeletionState.Running, model.state.value)
    // Only a failure is forgotten: a deletion under way is left where it is.
    model.failureShown()
    assertEquals(AccountDeletionState.Running, model.state.value)
    running.complete(Unit)
  }

  @Test
  fun start_withoutASession_doesNothing() {
    auth.endSession()
    coEvery { accountDeletion.delete(any()) } returns Unit

    val model =
        viewModelWith(
            users = FakeUserRepository(listOf(PROFILE)),
            localData = FakeAccountLocalData(),
        )

    model.start(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    coVerify(exactly = 0) { accountDeletion.delete(any()) }
    assertFalse(model.state.value is AccountDeletionState.Running)
  }

  /** A deletion started from Settings: the account is whole, with no tombstone on the server. */
  private fun start(
      phone: FakeAccountLocalData = FakeAccountLocalData()
  ): AccountDeletionViewModel {
    val model =
        viewModelWith(
            users = FakeUserRepository(listOf(PROFILE)),
            localData = phone,
            initial = AccountDeletionState.Idle,
        )
    model.start(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()
    return model
  }

  @Test
  fun start_whenTheCredentialCannotBeRead_saysSo() {
    coEvery { credentialManager.getCredential(context, any<GetCredentialRequest>()) } throws
        GetCredentialUnknownException()
    val phone = FakeAccountLocalData()

    val model = start(phone = phone)

    // Not the user's doing: the attempt failed, and the screen says so instead of closing silently.
    assertEquals(AccountDeletionState.Failed, model.state.value)
    coVerify(exactly = 0) { accountDeletion.delete(any()) }
    assertEquals(ACCOUNT, auth.currentUser())
    // Said once: the screen forgets it, so coming back never reports it again.
    model.failureShown()
    assertEquals(AccountDeletionState.Idle, model.state.value)
  }

  @Test
  fun resume_whileTheSameAccountIsBeingDeleted_startsNoSecond() {
    val phone = FakeAccountLocalData()
    val firstRun = CompletableDeferred<Unit>()
    coEvery { accountDeletion.delete(UID) } coAnswers { firstRun.await() }
    val fromSettings = viewModelWith(localData = phone, initial = AccountDeletionState.Idle)
    fromSettings.start(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    // A recreation sends the restored session to the screen that finishes a deletion, which builds
    // a ViewModel of its own while the first one runs on uncancellable.
    val fromRecovery = viewModelWith(localData = phone)
    resume(fromRecovery)

    coVerify(exactly = 1) { accountDeletion.delete(UID) }
    // Refused before anything is read or proved, so the proof it still owes is kept.
    assertEquals(AccountDeletionState.MustFinish(needsCredential = true), fromRecovery.state.value)

    firstRun.complete(Unit)
    shadowOf(android.os.Looper.getMainLooper()).idle()

    // The one deletion finished, and nothing marked the phone again behind it.
    assertEquals(AccountDeletionState.Finished, fromSettings.state.value)
    assertTrue("the deletion is no longer owed", phone.pendingDeletions().isEmpty())
  }

  @Test
  fun resume_whileTheSameAccountIsBeingDeleted_keepsWhatThePhoneOwes() {
    val phone = FakeAccountLocalData()
    val firstRun = CompletableDeferred<Unit>()
    coEvery { accountDeletion.delete(UID) } coAnswers { firstRun.await() }
    start(phone = phone)

    // No tombstone on the server yet, as between the mark and the commit that writes one.
    var reads = 0
    val whole =
        object : UserRepository by FakeUserRepository(listOf(PROFILE)) {
          override suspend fun hasDeletionTombstone(uid: String): Boolean {
            reads++
            return false
          }
        }
    resume(viewModelWith(users = whole, localData = phone))

    // Read inside the guard, so a refused resume never answers from a read that is already stale.
    assertEquals("the server is not read at all", 0, reads)
    // A tombstone still on its way is not an absence: the mark the deletion needs stays.
    assertEquals(setOf(UID), phone.pendingDeletions())
    firstRun.complete(Unit)
    shadowOf(android.os.Looper.getMainLooper()).idle()
  }

  @Test
  fun resume_whenTheSessionEndedMidWay_marksThePhoneNoMore() {
    // Another deletion of the same account ends, and signs out, as the server is read here.
    val endsTheSession =
        object : UserRepository by users {
          override suspend fun hasDeletionTombstone(uid: String): Boolean {
            auth.endSession()
            return true
          }
        }
    coEvery { accountDeletion.delete(any()) } returns Unit

    // A deletion that needs no new proof: nothing else reads the account before the mark.
    resume(
        viewModelWith(
            users = endsTheSession,
            initial = AccountDeletionState.MustFinish(needsCredential = false),
        )
    )

    coVerify(exactly = 0) { accountDeletion.delete(any()) }
    assertEquals(setOf(UID), localData.pendingDeletions())
  }

  /** A ViewModel on this test's own guard, so nothing of one test refuses another's deletion. */
  private fun viewModelWith(
      users: UserRepository = this.users,
      localData: AccountLocalData = this.localData,
      initial: AccountDeletionState = AccountDeletionState.MustFinish(true),
      auth: AuthRepository = this.auth,
      dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
  ) =
      AccountDeletionViewModel(
          auth,
          users,
          accountDeletion,
          localData,
          dispatcher,
          initial,
          beingDeleted,
      )

  private fun resume(viewModel: AccountDeletionViewModel = this.viewModel) {
    viewModel.resume(context, credentialManager)
    shadowOf(android.os.Looper.getMainLooper()).idle()
  }

  /**
   * Runs [body] with the main thread and the file work on one test scheduler, so the deletion's
   * minute-long timeouts pass in virtual time instead of being waited out.
   */
  @OptIn(ExperimentalCoroutinesApi::class)
  private fun onVirtualTime(
      session: AuthRepository = auth,
      repository: UserRepository = users,
      body: suspend TestScope.(AccountDeletionViewModel) -> Unit,
  ) {
    val clock = StandardTestDispatcher()
    Dispatchers.setMain(clock)
    try {
      runTest(clock) { body(viewModelWith(auth = session, users = repository, dispatcher = clock)) }
    } finally {
      Dispatchers.resetMain()
    }
  }

  private fun stubCredential(credential: Credential) {
    val response = mockk<GetCredentialResponse>()
    every { response.credential } returns credential
    coEvery { credentialManager.getCredential(context, any<GetCredentialRequest>()) } returns
        response
  }

  private companion object {
    const val UID = "uid-1"
    const val OTHER = "uid-2"
    val ACCOUNT = AuthUser(uid = UID, email = "ada@example.com", displayName = "Ada")
    val PROFILE = User(uid = UID, displayName = "Ada", email = "ada@example.com")
  }
}
