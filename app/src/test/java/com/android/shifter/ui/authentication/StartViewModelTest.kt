// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.authentication

import android.os.Looper
import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.authentication.AuthUser
import com.swent.shifter.model.authentication.FakeAuthRepository
import com.swent.shifter.model.user.AccountLocalData
import com.swent.shifter.model.user.CURRENT_TERMS_VERSION
import com.swent.shifter.model.user.FakeAccountLocalData
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.UserRepositoryException
import io.mockk.coEvery
import io.mockk.mockk
import java.time.Duration
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class StartViewModelTest {

  private val session = FakeAuthRepository(AuthUser(uid = UID, email = null, displayName = null))

  private fun stateRead(
      users: UserRepository,
      auth: FakeAuthRepository = session,
      localData: AccountLocalData = FakeAccountLocalData(),
  ): StartState {
    val viewModel = StartViewModel(auth, users, localData, Dispatchers.Unconfined)
    shadowOf(Looper.getMainLooper()).idle()
    return viewModel.state.value
  }

  @Test
  fun deletion_startedOnThisPhone_keepsTheAccountOutEvenWhenNothingCanBeRead() {
    val unreadable = FakeUserRepository().apply { failure = UserRepositoryException.Unavailable() }

    assertEquals(
        StartState.Deleting,
        stateRead(unreadable, localData = FakeAccountLocalData(pending = setOf(UID))),
    )
  }

  @Test
  fun deletion_knownOnThisPhone_keepsTheAccountOutOnceTheCacheIsCleared() {
    // Offline, with no tombstone left in the cache: only the phone's own record can refuse it.
    val unreadable = FakeUserRepository().apply { failure = UserRepositoryException.Unavailable() }

    assertEquals(
        StartState.Deleting,
        stateRead(unreadable, localData = FakeAccountLocalData(deleted = setOf(UID))),
    )
  }

  @Test
  fun deletion_whenTheKnownDeletionsCannotBeRead_isStillKnownFromTheServer() {
    val unreadable =
        object : AccountLocalData by FakeAccountLocalData() {
          override fun knownDeleted(): Set<String> = error("Unreadable")
        }
    val deleted = FakeUserRepository(listOf(user(UserMode.ORGANIZER)))
    runBlocking { deleted.deleteAccountData(UID) }

    assertEquals(StartState.Deleting, stateRead(deleted, localData = unreadable))
  }

  @Test
  fun deletion_whenThePhoneCannotBeRead_isStillKnownFromTheServer() {
    val unreadable =
        object : AccountLocalData by FakeAccountLocalData() {
          override fun pendingDeletions(): Set<String> = error("Unreadable")
        }
    val deleted = FakeUserRepository(listOf(user(UserMode.ORGANIZER)))
    runBlocking { deleted.deleteAccountData(UID) }

    // Losing the phone's own answer must never silence the server's.
    assertEquals(StartState.Deleting, stateRead(deleted, localData = unreadable))
  }

  @Test
  fun deletion_knownFromTheCache_decidesWithoutWaitingForTheNetwork() {
    // The public profile read never answers, as a slow connection: what the phone holds decides.
    val slow =
        object : UserRepository by FakeUserRepository(listOf(user(UserMode.ORGANIZER))) {
          override suspend fun hasCachedDeletionTombstone(uid: String) = true

          override suspend fun getPublicProfile(uid: String) = awaitCancellation()

          override suspend fun getUser(uid: String) = awaitCancellation()
        }

    // The mode read is cancelled with it, which must not be taken for a failed read.
    assertEquals(StartState.Deleting, stateRead(slow))
  }

  @Test
  fun deletion_whenTheCachedReadHangs_isStillDecidedByTheServer() {
    val users = FakeUserRepository(listOf(user(UserMode.ORGANIZER)))
    runBlocking { users.deleteAccountData(UID) }
    // The phone holds nothing and never answers, which is what CACHE_TIMEOUT_MILLIS is for.
    val hanging =
        object : UserRepository by users {
          override suspend fun hasCachedDeletionTombstone(uid: String): Boolean =
              awaitCancellation()
        }

    val viewModel = StartViewModel(session, hanging, FakeAccountLocalData(), Dispatchers.Unconfined)
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))

    assertEquals(StartState.Deleting, viewModel.state.value)
  }

  @Test
  fun deletion_withATombstone_isNotOverriddenByTheProfileStillInTheCache() {
    // The private profile is gone on the server but still answered from the cache, as Firestore
    // does offline: the tombstone is what decides, so the account never enters the app.
    val users = FakeUserRepository(listOf(user(UserMode.ORGANIZER)))
    runBlocking { users.deleteAccountData(UID) }
    users.users[UID] = user(UserMode.ORGANIZER)

    assertEquals(StartState.Deleting, stateRead(users))
  }

  @Test
  fun deletion_whenTheMarksAreCancelledMidRead_neverLetsTheAccountIn() {
    val cancelled =
        object : AccountLocalData by FakeAccountLocalData() {
          override fun pendingDeletions(): Set<String> =
              throw CancellationException("the screen left")
        }

    // Swallowed into "this phone owes nothing", a cancellation would read as a free account.
    assertEquals(
        StartState.Reading,
        stateRead(FakeUserRepository(listOf(user(UserMode.ORGANIZER))), localData = cancelled),
    )
  }

  @Test
  fun mode_savedOnTheProfile_isTheOneEntered() {
    assertEquals(
        StartState.Enter(UserMode.ORGANIZER),
        stateRead(FakeUserRepository(listOf(user(UserMode.ORGANIZER)))),
    )
  }

  @Test
  fun mode_noModeOrUnreadable_entersVolunteerWithoutWriting() {
    val withoutMode = FakeUserRepository(listOf(user(mode = null)))
    val unreadable = FakeUserRepository().apply { failure = UserRepositoryException.Unavailable() }

    assertEquals(StartState.Enter(UserMode.VOLUNTEER), stateRead(withoutMode))
    assertNull(withoutMode.users.getValue(UID).mode)
    assertEquals(StartState.Enter(UserMode.VOLUNTEER), stateRead(unreadable))
  }

  @Test
  fun terms_olderOrNone_areAskedBeforeEnteringTheMode() {
    // Accepted before the current version, or before the terms were stored.
    val older = FakeUserRepository(listOf(user(UserMode.ORGANIZER, terms = "2026-01")))
    val none = FakeUserRepository(listOf(user(mode = null, terms = null)))

    assertEquals(StartState.AcceptTerms(UserMode.ORGANIZER), stateRead(older))
    assertEquals(StartState.AcceptTerms(UserMode.VOLUNTEER), stateRead(none))
  }

  @Test
  fun terms_newerThanTheCurrentOnes_areNotAskedAgain() {
    // Accepted in a newer version of the app, on another device.
    val newer = FakeUserRepository(listOf(user(UserMode.ORGANIZER, terms = "2099-01")))

    assertEquals(StartState.Enter(UserMode.ORGANIZER), stateRead(newer))
  }

  @Test
  fun mode_noProfile_asksForTheModeWithoutWriting() {
    val users = FakeUserRepository()

    assertEquals(StartState.NoProfile, stateRead(users))
    assertTrue(users.users.isEmpty())
  }

  @Test
  fun mode_profileNotAnswering_entersVolunteerAfterTheTimeout() {
    val users = mockk<UserRepository>()
    coEvery { users.getUser(UID) } coAnswers { awaitCancellation() }
    val viewModel = StartViewModel(session, users, FakeAccountLocalData(), Dispatchers.Unconfined)

    shadowOf(Looper.getMainLooper()).idle()
    assertEquals(StartState.Reading, viewModel.state.value)
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(StartViewModel.READ_TIMEOUT_MILLIS))

    assertEquals(StartState.Enter(UserMode.VOLUNTEER), viewModel.state.value)
  }

  @Test
  fun factory_buildsOnTheGivenRepositories() {
    val built =
        StartViewModel.factory(
                session,
                FakeUserRepository(),
                FakeAccountLocalData(),
                Dispatchers.Unconfined,
            )
            .create(StartViewModel::class.java, CreationExtras.Empty)
    shadowOf(Looper.getMainLooper()).idle()

    assertEquals(StartState.NoProfile, built.state.value)
  }

  @Test
  fun mode_withoutSession_isNeverRead() {
    assertEquals(
        StartState.Reading,
        stateRead(FakeUserRepository(listOf(user(UserMode.ORGANIZER))), FakeAuthRepository()),
    )
  }

  /** A profile with [mode] that accepted [terms]. */
  private fun user(mode: UserMode?, terms: String? = CURRENT_TERMS_VERSION) =
      User(
          uid = UID,
          displayName = "Ada",
          email = "",
          createdAt = Instant.EPOCH,
          mode = mode,
          acceptedTermsVersion = terms,
      )

  private companion object {
    const val UID = "uid-1"
  }
}
