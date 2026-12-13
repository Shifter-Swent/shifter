// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Fable 5.1 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import android.os.Looper
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.exceptions.ClearCredentialUnknownException
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.authentication.AuthUser
import com.swent.shifter.model.authentication.FakeAuthRepository
import com.swent.shifter.model.location.LocalSharingConsent
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.FakeMembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.notification.NotificationKind
import com.swent.shifter.model.sync.FakeSyncTimeRepository
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.theme.FakeThemeRepository
import com.swent.shifter.model.theme.ThemeChoice
import com.swent.shifter.model.user.FakeAccountLocalData
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.UserRepositoryException
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SettingsViewModelTest {

  private val repository = FakeAuthRepository(AuthUser(UID, "ada@example.com", "Ada"))
  private val users = FakeUserRepository(listOf(User(UID, "Ada", "ada@example.com")))
  private val requests = FakeMembershipRequestRepository()
  private val teams = FakeTeamRepository()
  private val consent = LocalSharingConsent()
  private val themes = FakeThemeRepository()
  private val credentialManager = mockk<CredentialManager>()
  private val viewModel by lazy {
    SettingsViewModel(repository, users, requests, teams, UserMode.VOLUNTEER, consent, themes)
  }

  init {
    coEvery { credentialManager.clearCredentialState(any<ClearCredentialStateRequest>()) } just runs
  }

  @Test
  fun signOut_clearsTheSessionAndTheCredentialsThenReportsIt() {
    viewModel.signOut(credentialManager)
    idle()

    assertEquals(1, repository.signOutCalls)
    coVerify(exactly = 1) {
      credentialManager.clearCredentialState(any<ClearCredentialStateRequest>())
    }
    assertTrue(viewModel.uiState.value.signedOut)
    assertNull(viewModel.uiState.value.signOutFailure)
  }

  @Test
  fun signOut_onFirebaseFailure_staysSignedInAndKeepsTheCredentials() {
    repository.signOutResult = Result.failure(IllegalStateException("Network down"))

    viewModel.signOut(credentialManager)
    idle()

    coVerify(exactly = 0) {
      credentialManager.clearCredentialState(any<ClearCredentialStateRequest>())
    }
    assertFalse(viewModel.uiState.value.signedOut)
    // The exception's text is technical: the screen says its own message.
    assertNotNull(viewModel.uiState.value.signOutFailure)
  }

  @Test
  fun signOut_failingTwice_reportsEachFailure() {
    repository.signOutResult = Result.failure(IllegalStateException("Network down"))
    viewModel.signOut(credentialManager)
    idle()
    val first = viewModel.uiState.value.signOutFailure

    viewModel.signOut(credentialManager)
    idle()

    // A new failure, so that the screen says the second one too.
    assertNotNull(first)
    assertNotSame(first, viewModel.uiState.value.signOutFailure)
  }

  @Test
  fun signOut_whenClearingTheCredentialsFails_stillReportsTheSignOut() {
    coEvery { credentialManager.clearCredentialState(any<ClearCredentialStateRequest>()) } throws
        ClearCredentialUnknownException("Provider unavailable")

    viewModel.signOut(credentialManager)
    idle()

    assertTrue(viewModel.uiState.value.signedOut)
    assertNull(viewModel.uiState.value.signOutFailure)
  }

  @Test
  fun signOut_clearsTheCredentialsEvenIfTheScreenIsLeftMeanwhile() {
    // The auth-state listener leaves Settings as soon as Firebase signs out, which clears this
    // ViewModel while Credential Manager is still working.
    val clearing = CompletableDeferred<Unit>()
    var cleared = false
    coEvery { credentialManager.clearCredentialState(any<ClearCredentialStateRequest>()) } coAnswers
        {
          clearing.await()
          cleared = true
        }
    val store = ViewModelStore()
    val leftViewModel =
        ViewModelProvider(store, SettingsViewModel.factory(repositories(), UserMode.VOLUNTEER))[
            SettingsViewModel::class.java]

    leftViewModel.signOut(credentialManager)
    idle()
    store.clear()
    clearing.complete(Unit)
    idle()

    assertTrue(cleared)
  }

  @Test
  fun onSignedOutHandled_resetsTheEvent() {
    viewModel.signOut(credentialManager)
    idle()

    viewModel.onSignedOutHandled()

    assertFalse(viewModel.uiState.value.signedOut)
  }

  @Test
  fun onErrorShown_forgetsTheFailedSignOut() {
    repository.signOutResult = Result.failure(IllegalStateException("Network down"))
    viewModel.signOut(credentialManager)
    idle()

    viewModel.onErrorShown()

    assertNull(viewModel.uiState.value.signOutFailure)
  }

  @Test
  fun factory_createsViewModelOnTheGivenRepository() {
    val built =
        SettingsViewModel.factory(repositories(), UserMode.VOLUNTEER)
            .create(SettingsViewModel::class.java, CreationExtras.Empty)

    built.signOut(credentialManager)
    idle()

    assertEquals(1, repository.signOutCalls)
    assertTrue(built.uiState.value.signedOut)
  }

  @Test
  fun changeMode_savesTheOtherModeThenReportsIt() {
    viewModel.changeMode()
    idle()

    assertEquals(UserMode.ORGANIZER, users.users.getValue(UID).mode)
    assertEquals(UserMode.ORGANIZER, viewModel.uiState.value.modeChanged)
    assertTrue(viewModel.uiState.value.changingMode)
  }

  @Test
  fun changeMode_fromOrganizer_switchesToVolunteer() {
    users.users[UID] = User(UID, "Ada", "ada@example.com", mode = UserMode.ORGANIZER)
    val organizer =
        SettingsViewModel(repository, users, requests, teams, UserMode.ORGANIZER, consent, themes)

    organizer.changeMode()
    idle()

    assertEquals(UserMode.VOLUNTEER, users.users.getValue(UID).mode)
    assertEquals(UserMode.VOLUNTEER, organizer.uiState.value.modeChanged)
  }

  @Test
  fun changeMode_withoutAnswer_reportsTheOtherModeAtOnce() {
    // Offline, Firestore keeps the write on the phone, but the server never answers.
    val offline = mockk<UserRepository>()
    coEvery { offline.setMode(UID, any()) } coAnswers { awaitCancellation() }
    every { offline.observeDisabledNotifications(UID) } returns emptyFlow()

    UserMode.entries.forEach { from ->
      val waiting = SettingsViewModel(repository, offline, requests, teams, from, consent, themes)

      waiting.changeMode()
      idle()

      val to = UserMode.entries.single { it != from }
      assertEquals(to, waiting.uiState.value.modeChanged)
      coVerify(exactly = 1) { offline.setMode(UID, to) }
    }
  }

  @Test
  fun changeMode_whenTheWriteFails_stillReportsTheOtherMode() {
    // The server's refusal comes once Settings has left for the new mode: it is only logged.
    users.failure = UserRepositoryException.PermissionDenied()

    viewModel.changeMode()
    idle()

    assertEquals(UserMode.ORGANIZER, viewModel.uiState.value.modeChanged)
  }

  @Test
  fun changeMode_whenSettingsLeavesAtOnce_stillSavesTheMode() {
    // Entering the new mode clears the back stack, and so this ViewModel, as soon as it is told.
    // A test dispatcher queues what viewModelScope launches, where the main looper runs it inline:
    // a write merely launched would be cancelled by the clear before it starts.
    val dispatcher = StandardTestDispatcher()
    Dispatchers.setMain(dispatcher)
    try {
      val store = ViewModelStore()
      val leaving =
          ViewModelProvider(store, SettingsViewModel.factory(repositories(), UserMode.VOLUNTEER))[
              SettingsViewModel::class.java]

      leaving.changeMode()
      store.clear()
      dispatcher.scheduler.advanceUntilIdle()

      assertEquals(UserMode.ORGANIZER, users.users.getValue(UID).mode)
    } finally {
      Dispatchers.resetMain()
    }
  }

  @Test
  fun changeMode_tappedTwice_changesTheModeOnce() {
    viewModel.changeMode()
    idle()
    viewModel.onModeChangeHandled()

    viewModel.changeMode()
    idle()

    assertNull(viewModel.uiState.value.modeChanged)
  }

  @Test
  fun onModeChangeHandled_resetsTheEvent() {
    viewModel.changeMode()
    idle()

    viewModel.onModeChangeHandled()

    assertNull(viewModel.uiState.value.modeChanged)
  }

  @Test
  fun locationSharing_isReadFromTheProfile() {
    users.users[UID] = users.users.getValue(UID).copy(locationSharingEnabled = true)

    idle(viewModel)

    assertEquals(true, viewModel.uiState.value.locationSharing)
    assertNull(viewModel.uiState.value.locationSharingNotice)
  }

  @Test
  fun locationSharing_whenTheProfileCannotBeRead_staysUnknownAndSaysSo() {
    users.failure = UserRepositoryException.Unavailable()

    idle(viewModel)
    viewModel.setLocationSharing(true)
    idle()

    // Unknown, so the switch cannot be used: turning it on would overwrite a setting never read.
    assertNull(viewModel.uiState.value.locationSharing)
    assertEquals(LocationSharingNotice.LOAD_FAILED, viewModel.uiState.value.locationSharingNotice)
  }

  @Test
  fun locationSharing_withoutProfile_saysItCouldNotBeLoaded() {
    users.users.clear()

    idle(viewModel)

    assertNull(viewModel.uiState.value.locationSharing)
    assertEquals(LocationSharingNotice.LOAD_FAILED, viewModel.uiState.value.locationSharingNotice)
  }

  @Test
  fun setLocationSharing_on_savesItWithoutRemovingAnything() {
    idle(viewModel)

    viewModel.setLocationSharing(true)
    idle()

    assertTrue(users.users.getValue(UID).locationSharingEnabled)
    assertEquals(true, viewModel.uiState.value.locationSharing)
    assertFalse(viewModel.uiState.value.savingLocationSharing)
    assertEquals(emptyList<Team>(), users.positionsRemovedFrom)
  }

  @Test
  fun setLocationSharing_off_removesThePositionInEveryTeamOfTheAcceptedEvents() {
    users.users[UID] = users.users.getValue(UID).copy(locationSharingEnabled = true)
    request("event-1", MembershipRequestStatus.ACCEPTED)
    request("event-2", MembershipRequestStatus.ACCEPTED)
    request("event-3", MembershipRequestStatus.PENDING)
    val bar = team("event-1", "bar", listOf(UID))
    val gate = team("event-2", "gate", listOf(UID, "other"))
    team("event-2", "kitchen", listOf("other"))
    team("event-3", "parking", listOf(UID))
    idle(viewModel)

    viewModel.setLocationSharing(false)
    idle()

    assertFalse(users.users.getValue(UID).locationSharingEnabled)
    assertEquals(setOf(bar, gate), users.positionsRemovedFrom.toSet())
    assertEquals(false, viewModel.uiState.value.locationSharing)
  }

  @Test
  fun setLocationSharing_off_alsoRemovesThePositionInTheTeamsTheyManage() {
    users.users[UID] = users.users.getValue(UID).copy(locationSharingEnabled = true)
    request("event-1", MembershipRequestStatus.ACCEPTED)
    val bar = team("event-1", "bar", listOf(UID))
    val gate = team("event-1", "gate", listOf("other"), managerId = UID)
    team("event-1", "kitchen", listOf("other"), managerId = "someone-else")
    idle(viewModel)

    viewModel.setLocationSharing(false)
    idle()

    assertEquals(setOf(bar, gate), users.positionsRemovedFrom.toSet())
    assertEquals(2, users.positionsRemovedFrom.size)
  }

  @Test
  fun setLocationSharing_whenTheTeamsCannotBeRead_savesNothingAndGoesBack() {
    users.users[UID] = users.users.getValue(UID).copy(locationSharingEnabled = true)
    request("event-1", MembershipRequestStatus.ACCEPTED)
    teams.failure = IllegalStateException("Network down")
    idle(viewModel)

    viewModel.setLocationSharing(false)
    idle()

    // Turning it off without removing the positions would leave the manager seeing one.
    assertTrue(users.users.getValue(UID).locationSharingEnabled)
    assertEquals(true, viewModel.uiState.value.locationSharing)
    assertEquals(LocationSharingNotice.SAVE_FAILED, viewModel.uiState.value.locationSharingNotice)
  }

  @Test
  fun setLocationSharing_whenRefused_switchesBackAndSaysSo() {
    idle(viewModel)
    users.failure = UserRepositoryException.PermissionDenied()

    viewModel.setLocationSharing(true)
    idle()

    assertEquals(false, viewModel.uiState.value.locationSharing)
    assertFalse(viewModel.uiState.value.savingLocationSharing)
    assertEquals(LocationSharingNotice.SAVE_FAILED, viewModel.uiState.value.locationSharingNotice)
  }

  @Test
  fun setLocationSharing_whileSaving_movesTheSwitchAndIgnoresAnotherChange() {
    users.unconfirmedWrite = CompletableDeferred()
    idle(viewModel)

    viewModel.setLocationSharing(true)
    idle()
    viewModel.setLocationSharing(false)
    idle()

    assertEquals(true, viewModel.uiState.value.locationSharing)
    assertTrue(viewModel.uiState.value.savingLocationSharing)
    users.unconfirmedWrite?.complete(Unit)
    idle()
    assertFalse(viewModel.uiState.value.savingLocationSharing)
    assertTrue(users.users.getValue(UID).locationSharingEnabled)
  }

  @Test
  fun setLocationSharing_unconfirmed_keepsTheChangeAndSaysItIsSavedOffline() {
    users.unconfirmedWrite = CompletableDeferred()
    idle(viewModel)

    viewModel.setLocationSharing(true)
    shadowOf(Looper.getMainLooper())
        .idleFor(Duration.ofMillis(SettingsViewModel.SAVE_TIMEOUT_MILLIS + 1))

    assertEquals(true, viewModel.uiState.value.locationSharing)
    assertFalse(viewModel.uiState.value.savingLocationSharing)
    assertEquals(LocationSharingNotice.SAVED_OFFLINE, viewModel.uiState.value.locationSharingNotice)
  }

  @Test
  fun setLocationSharing_off_isSavedEvenIfSettingsIsLeftWhileReadingTheTeams() {
    users.users[UID] = users.users.getValue(UID).copy(locationSharingEnabled = true)
    request("event-1", MembershipRequestStatus.ACCEPTED)
    val bar = team("event-1", "bar", listOf(UID))
    val reading = CompletableDeferred<Unit>()
    val slowTeams = mockk<TeamRepository>()
    coEvery { slowTeams.getTeamsOfMember("event-1", UID) } coAnswers
        {
          reading.await()
          listOf(bar)
        }
    coEvery { slowTeams.getTeamsManagedBy("event-1", UID) } returns emptyList()
    val store = ViewModelStore()
    val leftViewModel =
        ViewModelProvider(
            store,
            viewModelFactory {
              initializer {
                SettingsViewModel(
                    repository,
                    users,
                    requests,
                    slowTeams,
                    UserMode.VOLUNTEER,
                    consent,
                    themes,
                )
              }
            },
        )[SettingsViewModel::class.java]
    idle()

    leftViewModel.setLocationSharing(false)
    idle()
    store.clear()
    reading.complete(Unit)
    idle()

    assertFalse(users.users.getValue(UID).locationSharingEnabled)
    assertEquals(listOf(bar), users.positionsRemovedFrom)
  }

  @Test
  fun setLocationSharing_whenSignedOut_doesNothing() {
    idle(viewModel)
    repository.signOut()

    viewModel.setLocationSharing(true)
    idle()

    assertFalse(viewModel.uiState.value.savingLocationSharing)
    assertFalse(users.users.getValue(UID).locationSharingEnabled)
  }

  @Test
  fun notifications_areReadThenFollowChangesFromAnotherPhone() {
    runBlocking { users.setNotificationEnabled(UID, NotificationKind.ANNOUNCEMENT, false) }
    idle(viewModel)
    assertEquals(
        setOf(NotificationKind.ANNOUNCEMENT),
        viewModel.uiState.value.disabledNotifications,
    )

    runBlocking { users.setNotificationEnabled(UID, NotificationKind.TEAM_CHANGED, false) }
    idle()

    val both = setOf(NotificationKind.ANNOUNCEMENT, NotificationKind.TEAM_CHANGED)
    assertEquals(both, viewModel.uiState.value.disabledNotifications)
    assertNull(viewModel.uiState.value.notificationsNotice)
  }

  @Test
  fun notifications_whenTheObservationFails_saySoAndTryAgain() {
    users.observeNotificationsFailure = UserRepositoryException.Unavailable()
    idle(viewModel)
    assertNull(viewModel.uiState.value.disabledNotifications)
    assertEquals(NotificationsNotice.LOAD_FAILED, viewModel.uiState.value.notificationsNotice)
    assertNull(viewModel.uiState.value.notificationsNoticeKind)

    users.observeNotificationsFailure = null
    shadowOf(Looper.getMainLooper())
        .idleFor(Duration.ofMillis(SettingsViewModel.RETRY_DELAY_MILLIS))

    assertEquals(emptySet<NotificationKind>(), viewModel.uiState.value.disabledNotifications)
    assertNull(viewModel.uiState.value.notificationsNotice)
  }

  @Test
  fun notifications_whenRefused_saySoWithoutTryingAgain() {
    users.observeNotificationsFailure = UserRepositoryException.PermissionDenied()
    idle(viewModel)
    assertEquals(NotificationsNotice.LOAD_FAILED, viewModel.uiState.value.notificationsNotice)

    users.observeNotificationsFailure = null
    shadowOf(Looper.getMainLooper())
        .idleFor(Duration.ofMillis(SettingsViewModel.RETRY_DELAY_MILLIS))

    assertNull(viewModel.uiState.value.disabledNotifications)
  }

  @Test
  fun notifications_withoutAnswer_sayTheyCouldNotBeLoaded() {
    // Offline, on a phone that never read the profile, the observation stays silent.
    val offline = mockk<UserRepository>()
    every { offline.observeDisabledNotifications(UID) } returns
        flow<Set<NotificationKind>> { awaitCancellation() }
    val waiting =
        SettingsViewModel(repository, offline, requests, teams, UserMode.VOLUNTEER, consent, themes)

    idle(waiting)
    assertNull(waiting.uiState.value.notificationsNotice)
    shadowOf(Looper.getMainLooper())
        .idleFor(Duration.ofMillis(SettingsViewModel.LOAD_TIMEOUT_MILLIS))

    assertNull(waiting.uiState.value.disabledNotifications)
    assertEquals(NotificationsNotice.LOAD_FAILED, waiting.uiState.value.notificationsNotice)
  }

  @Test
  fun notifications_whenTheObservationEndsOnceRead_areDisabledAndSaySo() {
    // A malformed field read after a first value ends the observation for good.
    val malformed = CompletableDeferred<Unit>()
    val ending = mockk<UserRepository>()
    every { ending.observeDisabledNotifications(UID) } returns
        flow<Set<NotificationKind>> {
          emit(emptySet())
          malformed.await()
          throw UserRepositoryException.Unknown()
        }
    coEvery { ending.setNotificationEnabled(UID, any(), any()) } throws
        UserRepositoryException.PermissionDenied()
    val ended =
        SettingsViewModel(repository, ending, requests, teams, UserMode.VOLUNTEER, consent, themes)
    idle(ended)
    ended.setNotificationEnabled(NotificationKind.ANNOUNCEMENT, false)
    idle()
    assertEquals(NotificationKind.ANNOUNCEMENT, ended.uiState.value.notificationsNoticeKind)

    malformed.complete(Unit)
    idle()

    val state = ended.uiState.value
    assertNull(state.disabledNotifications)
    assertEquals(NotificationsNotice.LOAD_FAILED, state.notificationsNotice)
    assertNull(state.notificationsNoticeKind)
  }

  @Test
  fun notifications_whenTheConnectionIsLostOnceRead_areDisabledUntilReadAgain() {
    val lost = CompletableDeferred<Unit>()
    var observations = 0
    val flaky = mockk<UserRepository>()
    every { flaky.observeDisabledNotifications(UID) } returns
        flow<Set<NotificationKind>> {
          emit(setOf(NotificationKind.ANNOUNCEMENT))
          if (observations++ > 0) awaitCancellation()
          lost.await()
          throw UserRepositoryException.Unavailable()
        }
    val observing =
        SettingsViewModel(repository, flaky, requests, teams, UserMode.VOLUNTEER, consent, themes)
    idle(observing)

    lost.complete(Unit)
    idle()
    assertNull(observing.uiState.value.disabledNotifications)
    assertEquals(NotificationsNotice.LOAD_FAILED, observing.uiState.value.notificationsNotice)

    shadowOf(Looper.getMainLooper())
        .idleFor(Duration.ofMillis(SettingsViewModel.RETRY_DELAY_MILLIS))

    assertEquals(
        setOf(NotificationKind.ANNOUNCEMENT),
        observing.uiState.value.disabledNotifications,
    )
    assertNull(observing.uiState.value.notificationsNotice)
  }

  @Test
  fun setNotificationEnabled_off_appliesAtOnceWithoutWaiting() {
    // Offline: the server does not answer, yet the change already applies on this phone.
    val serverAnswer = CompletableDeferred<Unit>()
    users.unconfirmedWrite = serverAnswer
    idle(viewModel)

    val announcement = setOf(NotificationKind.ANNOUNCEMENT)
    viewModel.setNotificationEnabled(NotificationKind.ANNOUNCEMENT, false)
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))
    assertEquals(announcement, viewModel.uiState.value.disabledNotifications)
    assertNull(viewModel.uiState.value.notificationsNotice)

    serverAnswer.complete(Unit)
    idle()

    assertEquals(announcement, viewModel.uiState.value.disabledNotifications)
    assertEquals(announcement, runBlocking { users.observeDisabledNotifications(UID).first() })
  }

  @Test
  fun setNotificationEnabled_whileSaving_keepsTheLastChoice() {
    val serverAnswer = CompletableDeferred<Unit>()
    users.unconfirmedWrite = serverAnswer
    idle(viewModel)

    viewModel.setNotificationEnabled(NotificationKind.ANNOUNCEMENT, false)
    viewModel.setNotificationEnabled(NotificationKind.ANNOUNCEMENT, true)
    idle()
    assertEquals(emptySet<NotificationKind>(), viewModel.uiState.value.disabledNotifications)

    serverAnswer.complete(Unit)
    idle()

    assertEquals(emptySet<NotificationKind>(), viewModel.uiState.value.disabledNotifications)
  }

  @Test
  fun setNotificationEnabled_whenRefused_switchesBackAndSaysSo() {
    // Refused once back online, a minute later: Firestore undoes the change on this phone.
    val serverAnswer = CompletableDeferred<Unit>()
    users.unconfirmedWrite = serverAnswer
    idle(viewModel)
    viewModel.setNotificationEnabled(NotificationKind.OPEN_SPOTS, false)
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))

    serverAnswer.completeExceptionally(UserRepositoryException.PermissionDenied())
    idle()

    val state = viewModel.uiState.value
    assertEquals(emptySet<NotificationKind>(), state.disabledNotifications)
    assertEquals(NotificationsNotice.SAVE_FAILED, state.notificationsNotice)
    assertEquals(NotificationKind.OPEN_SPOTS, state.notificationsNoticeKind)
  }

  @Test
  fun setNotificationEnabled_whenAnEarlierChangeIsRefused_saysNothing() {
    // Turned off then on again offline: once online, the off is refused and the on saved.
    val off = CompletableDeferred<Unit>()
    val on = CompletableDeferred<Unit>()
    users.notificationWriteAnswers += listOf(off, on)
    idle(viewModel)
    viewModel.setNotificationEnabled(NotificationKind.ANNOUNCEMENT, false)
    viewModel.setNotificationEnabled(NotificationKind.ANNOUNCEMENT, true)
    idle()

    off.completeExceptionally(UserRepositoryException.PermissionDenied())
    on.complete(Unit)
    idle()

    assertEquals(emptySet<NotificationKind>(), viewModel.uiState.value.disabledNotifications)
    assertNull(viewModel.uiState.value.notificationsNotice)
  }

  @Test
  fun setNotificationEnabled_beforeTheChoicesAreRead_doesNothing() {
    users.observeNotificationsFailure = UserRepositoryException.Unavailable()
    idle(viewModel)

    viewModel.setNotificationEnabled(NotificationKind.ANNOUNCEMENT, false)
    idle()

    users.observeNotificationsFailure = null
    assertEquals(
        emptySet<NotificationKind>(),
        runBlocking { users.observeDisabledNotifications(UID).first() },
    )
  }

  private fun request(eventId: String, status: MembershipRequestStatus) =
      requests.add(
          eventId,
          MembershipRequest(
              userId = UID,
              teamId = "any",
              availability = listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH)),
              status = status,
              createdAt = Instant.EPOCH,
          ),
      )

  private fun team(
      eventId: String,
      id: String,
      memberIds: List<String>,
      managerId: String? = null,
  ) =
      Team(
              id = id,
              eventId = eventId,
              name = id,
              description = "",
              icon = "",
              managerId = managerId,
              memberIds = memberIds,
              createdAt = Instant.EPOCH,
          )
          .also { teams.teams += it }

  private fun repositories() =
      RepositoryProvider(
          repository,
          mockk(),
          users,
          requests,
          mockk(),
          teams,
          mockk(),
          mockk(),
          mockk(),
          mockk(),
          mockk(),
          mockk(),
          mockk(),
          mockk(),
          FakeAccountLocalData(),
          mockk(),
          FakeSyncTimeRepository(),
          themes,
      )

  @Test
  fun uiState_startsOnTheThemeKeptOnThePhone() {
    runBlocking { themes.choose(ThemeChoice.DARK) }

    // Read before anything runs: the root draws that theme, so the choices must agree at once.
    assertEquals(ThemeChoice.DARK, viewModel.uiState.value.theme)
  }

  @Test
  fun setTheme_keepsTheThemeAndFollowsIt() {
    idle(viewModel)

    viewModel.setTheme(ThemeChoice.LIGHT)
    idle()

    assertEquals(listOf(ThemeChoice.LIGHT), themes.chosen)
    assertEquals(ThemeChoice.LIGHT, themes.choice.value)
    assertEquals(ThemeChoice.LIGHT, viewModel.uiState.value.theme)
    assertFalse(viewModel.uiState.value.themeSaveFailed)
  }

  @Test
  fun setTheme_withTheThemeAlreadyInUse_keepsNothing() {
    idle(viewModel)

    viewModel.setTheme(ThemeChoice.SYSTEM)
    idle()

    assertEquals(emptyList<ThemeChoice>(), themes.chosen)
  }

  @Test
  fun setTheme_whenItCannotBeKept_staysOnTheThemeDrawnAndTellsSo() {
    themes.refused += ThemeChoice.DARK
    idle(viewModel)

    viewModel.setTheme(ThemeChoice.DARK)
    idle()

    assertEquals(ThemeChoice.SYSTEM, viewModel.uiState.value.theme)
    assertTrue(viewModel.uiState.value.themeSaveFailed)
  }

  @Test
  fun setTheme_oneRightAfterTheOther_tellsOfTheLastOneOnly() {
    themes.refused += ThemeChoice.DARK
    idle(viewModel)
    val kept = CompletableDeferred<Unit>()
    themes.held = kept

    // Both are asked for before either answers: the first one fails, the second one is kept.
    viewModel.setTheme(ThemeChoice.DARK)
    viewModel.setTheme(ThemeChoice.LIGHT)
    kept.complete(Unit)
    idle()

    assertEquals(listOf(ThemeChoice.DARK, ThemeChoice.LIGHT), themes.chosen)
    assertEquals(ThemeChoice.LIGHT, viewModel.uiState.value.theme)
    assertFalse(viewModel.uiState.value.themeSaveFailed)
  }

  @Test
  fun setTheme_backToTheThemeDrawnWhileAnotherIsBeingKept_endsOnTheLastOneAsked() {
    idle(viewModel)
    val kept = CompletableDeferred<Unit>()
    themes.held = kept

    // The theme drawn is still SYSTEM while LIGHT is being kept: asking for it back is a change.
    viewModel.setTheme(ThemeChoice.LIGHT)
    viewModel.setTheme(ThemeChoice.SYSTEM)
    kept.complete(Unit)
    idle()

    assertEquals(listOf(ThemeChoice.LIGHT, ThemeChoice.SYSTEM), themes.chosen)
    assertEquals(ThemeChoice.SYSTEM, themes.choice.value)
    assertEquals(ThemeChoice.SYSTEM, viewModel.uiState.value.theme)
  }

  @Test
  fun setTheme_afterAFailure_takesItBackOnTheThemeDrawnAndCanBeAskedAgain() {
    themes.refused += ThemeChoice.DARK
    idle(viewModel)
    viewModel.setTheme(ThemeChoice.DARK)
    idle()
    assertTrue(viewModel.uiState.value.themeSaveFailed)

    // The theme it failed to keep is no longer wanted, so what was said about it goes.
    viewModel.setTheme(ThemeChoice.SYSTEM)
    idle()
    assertFalse(viewModel.uiState.value.themeSaveFailed)
    assertEquals(ThemeChoice.SYSTEM, viewModel.uiState.value.theme)

    // And the one it refused may be asked for again, rather than counting as already in use.
    themes.refused -= ThemeChoice.DARK
    viewModel.setTheme(ThemeChoice.DARK)
    idle()

    assertEquals(ThemeChoice.DARK, viewModel.uiState.value.theme)
    assertFalse(viewModel.uiState.value.themeSaveFailed)
  }

  @Test
  fun setTheme_withAThemeAskedForTwiceWhileTheyAreKept_stillEndsOnTheLastChoice() {
    idle(viewModel)
    // Each choice waits for its own answer, so they can be answered one at a time.
    val first = CompletableDeferred<Unit>()
    val second = CompletableDeferred<Unit>()
    val third = CompletableDeferred<Unit>()

    // Three choices in a row, the first and the last the same one.
    themes.held = first
    viewModel.setTheme(ThemeChoice.DARK)
    themes.held = second
    viewModel.setTheme(ThemeChoice.LIGHT)
    themes.held = third
    viewModel.setTheme(ThemeChoice.DARK)
    first.complete(Unit)
    idle()
    second.complete(Unit)
    idle()
    // Light is being drawn now, but Dark is still to be kept: asking for Light is a change.
    viewModel.setTheme(ThemeChoice.LIGHT)
    third.complete(Unit)
    idle()

    assertEquals(
        listOf(ThemeChoice.DARK, ThemeChoice.LIGHT, ThemeChoice.DARK, ThemeChoice.LIGHT),
        themes.chosen,
    )
    assertEquals(ThemeChoice.LIGHT, viewModel.uiState.value.theme)
  }

  @Test
  fun uiState_whenTheThemeIsChangedElsewhere_followsIt() {
    idle(viewModel)

    runBlocking { themes.choose(ThemeChoice.DARK) }
    idle()

    assertEquals(ThemeChoice.DARK, viewModel.uiState.value.theme)
  }

  /** Builds [viewModel] and lets it read the profile. */
  private fun idle(viewModel: SettingsViewModel) {
    viewModel.uiState
    idle()
  }

  /** Runs the coroutines launched in viewModelScope, which use the main looper. */
  private fun idle() = shadowOf(Looper.getMainLooper()).idle()

  private companion object {
    const val UID = "ada"
  }
}
