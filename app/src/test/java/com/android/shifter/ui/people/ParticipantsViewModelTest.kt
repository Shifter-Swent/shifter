// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.people

import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.FakeMembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestRepositoryException
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.network.Connectivity
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserRepositoryException
import com.swent.shifter.ui.components.ActionFailure
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ParticipantsViewModelTest {

  private val dispatcher = StandardTestDispatcher()
  private val teams = FakeTeamRepository()
  private val requests = FakeMembershipRequestRepository(teams = teams)
  private val users = FakeUserRepository()

  @Before fun setUp() = Dispatchers.setMain(dispatcher)

  @After fun tearDown() = Dispatchers.resetMain()

  /** Whether the phone is known to be offline, as the ViewModel of [viewModel] reads it. */
  private var offline = false

  private fun viewModel() =
      ParticipantsViewModel(EVENT_ID, requests, teams, users, Connectivity { offline })

  /** Checks that [failure] is about [expected], with a Retry only when [retryable]. */
  private fun assertManagerChangeFailure(
      expected: FailedManagerChange,
      retryable: Boolean,
      failure: ActionFailure<FailedManagerChange>?,
  ) {
    assertEquals(expected, failure?.target)
    assertEquals(retryable, failure?.retryable)
  }

  /** A ViewModel whose changes of manager throw [failure], while its reads keep working. */
  private fun viewModelWhoseChangeThrows(failure: Exception) =
      ParticipantsViewModel(
          EVENT_ID,
          requests,
          object : TeamRepository by teams {
            override suspend fun setManager(eventId: String, teamId: String, managerId: String?) {
              throw failure
            }
          },
          users,
      )

  @Test
  fun load_listsOnlyTheAcceptedRequests() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    request("bob", MembershipRequestStatus.PENDING)
    request("cat", MembershipRequestStatus.REJECTED)
    team("bar", memberIds = listOf("ann", "bob", "cat"))

    val viewModel = viewModel()
    advanceUntilIdle()

    assertEquals(listOf("ann"), viewModel.userIdsOf("bar"))
  }

  @Test
  fun load_groupsTheParticipantsByTeamWithTheManagerFirst() = runTest {
    listOf("ann", "bob", "cat").forEach { request(it, MembershipRequestStatus.ACCEPTED) }
    team("bar", memberIds = listOf("ann"))
    team("kitchen", managerId = "cat", memberIds = listOf("bob"))
    team("logistics")

    val viewModel = viewModel()
    advanceUntilIdle()

    val groups = viewModel.uiState.value.groups
    assertEquals(listOf("bar", "kitchen", "logistics"), groups.map { it.team?.id })
    assertEquals(
        listOf(
            ParticipantItem("cat", "cat Smith", true),
            ParticipantItem("bob", "bob Smith", false),
        ),
        groups[1].participants,
    )
    assertTrue(groups[2].participants.isEmpty())
    assertFalse(viewModel.uiState.value.isLoading)
    assertNull(viewModel.uiState.value.error)
  }

  @Test
  fun load_withAParticipantInNoTeam_listsThemLast() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    request("bob", MembershipRequestStatus.ACCEPTED)
    // Bob's team was deleted after he was accepted.
    team("bar", memberIds = listOf("ann"))

    val viewModel = viewModel()
    advanceUntilIdle()

    val groups = viewModel.uiState.value.groups
    assertEquals(listOf("bar", null), groups.map { it.team?.id })
    assertEquals(listOf("bob"), groups.last().participants.map { it.userId })
  }

  @Test
  fun load_withoutParticipantsInNoTeam_hasNoGroupForThem() = runTest {
    team("bar")

    val viewModel = viewModel()
    advanceUntilIdle()

    assertEquals(listOf("bar"), viewModel.uiState.value.groups.map { it.team?.id })
  }

  @Test
  fun load_withAMissingOrUnreadableProfile_leavesTheNameOut() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    request("ghost", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann", "ghost"))
    users.users.remove("ghost")

    val viewModel = viewModel()
    advanceUntilIdle()
    assertEquals(listOf("ann Smith", null), viewModel.uiState.value.groups[0].names())

    users.failure = UserRepositoryException.PermissionDenied()
    viewModel.load()
    advanceUntilIdle()
    assertEquals(listOf(null, null), viewModel.uiState.value.groups[0].names())
    assertNull(viewModel.uiState.value.error)
  }

  @Test
  fun load_whenOffline_showsTheErrorThenRetrySucceeds() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    requests.failure = MembershipRequestRepositoryException.Unavailable()

    val viewModel = viewModel()
    advanceUntilIdle()
    assertEquals(ParticipantsError.OFFLINE, viewModel.uiState.value.error)
    assertTrue(viewModel.uiState.value.groups.isEmpty())
    assertFalse(viewModel.uiState.value.isLoading)

    requests.failure = null
    viewModel.load()
    advanceUntilIdle()
    assertNull(viewModel.uiState.value.error)
    assertEquals(listOf("ann"), viewModel.userIdsOf("bar"))
  }

  @Test
  fun load_afterAFirstFailure_isLoadingOnRetry() = runTest {
    requests.failure = MembershipRequestRepositoryException.Unavailable()
    val viewModel = viewModel()
    advanceUntilIdle()

    requests.failure = null
    viewModel.load()
    assertTrue(viewModel.uiState.value.isLoading)
    assertFalse(viewModel.uiState.value.hasLoaded)
    advanceUntilIdle()
    assertFalse(viewModel.uiState.value.isLoading)
    assertTrue(viewModel.uiState.value.hasLoaded)
  }

  @Test
  fun load_afterAnEmptyList_isStillLoaded() = runTest {
    val viewModel = viewModel()
    advanceUntilIdle()

    viewModel.load()
    assertTrue(viewModel.uiState.value.isLoading)
    assertTrue(viewModel.uiState.value.hasLoaded)
    advanceUntilIdle()
  }

  @Test
  fun load_afterASuccess_keepsTheListWhileLoadingThenShowsTheChanges() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann", "bob"))
    val viewModel = viewModel()
    advanceUntilIdle()

    request("bob", MembershipRequestStatus.ACCEPTED)
    viewModel.load()
    assertTrue(viewModel.uiState.value.isLoading)
    assertEquals(listOf("ann"), viewModel.userIdsOf("bar"))

    advanceUntilIdle()
    assertEquals(listOf("ann", "bob"), viewModel.userIdsOf("bar"))
  }

  @Test
  fun load_requestsConnectionLostAfterShown_keepsTheListAndFollowsAgain() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann", "bob"))
    val viewModel = viewModel()
    advanceUntilIdle()

    // The reads following again fail as the connection is lost.
    requests.failure = MembershipRequestRepositoryException.Unavailable()
    viewModel.load()
    runCurrent()
    assertEquals(ParticipantsError.OFFLINE, viewModel.uiState.value.error)
    assertEquals(listOf("ann"), viewModel.userIdsOf("bar"))
    assertFalse(viewModel.uiState.value.isLoading)

    requests.failure = null
    request("bob", MembershipRequestStatus.ACCEPTED)
    advanceTimeBy(ParticipantsViewModel.RETRY_DELAY_MILLIS + 1)
    runCurrent()
    assertNull(viewModel.uiState.value.error)
    assertEquals(listOf("ann", "bob"), viewModel.userIdsOf("bar"))
  }

  @Test
  fun load_teamsConnectionLostAfterShown_keepsTheListAndFollowsAgain() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    val viewModel = viewModel()
    advanceUntilIdle()

    teams.failure = TeamRepositoryException.Unavailable()
    runCurrent()
    assertEquals(ParticipantsError.OFFLINE, viewModel.uiState.value.error)
    assertEquals(listOf("ann"), viewModel.userIdsOf("bar"))

    teams.failure = null
    advanceTimeBy(ParticipantsViewModel.RETRY_DELAY_MILLIS + 1)
    runCurrent()
    assertNull(viewModel.uiState.value.error)
    assertEquals(listOf("ann"), viewModel.userIdsOf("bar"))
  }

  @Test
  fun load_calledAgain_followsFromANewRead() = runTest {
    var follows = 0
    val counted =
        object : MembershipRequestRepository by requests {
          override fun observeMembershipRequestsByEId(eventId: String) =
              requests.observeMembershipRequestsByEId(eventId).onStart { follows++ }
        }
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    val viewModel = ParticipantsViewModel(EVENT_ID, counted, teams, users)
    advanceUntilIdle()

    viewModel.load()
    runCurrent()
    viewModel.load()
    advanceUntilIdle()

    assertEquals(3, follows)
    assertEquals(listOf("ann"), viewModel.userIdsOf("bar"))
    assertFalse(viewModel.uiState.value.isLoading)
  }

  @Test
  fun load_mapsEachFailureToItsError() = runTest {
    val errorAfter =
        mapOf(
            MembershipRequestRepositoryException.PermissionDenied() to
                ParticipantsError.PERMISSION_DENIED,
            TeamRepositoryException.PermissionDenied() to ParticipantsError.PERMISSION_DENIED,
            TeamRepositoryException.Unavailable() to ParticipantsError.OFFLINE,
            IllegalStateException("Teams cannot be read") to ParticipantsError.UNEXPECTED,
        )

    errorAfter.forEach { (failure, error) ->
      requests.failure = failure as? MembershipRequestRepositoryException
      teams.failure = failure.takeUnless { it is MembershipRequestRepositoryException }
      val viewModel = viewModel()
      advanceUntilIdle()
      assertEquals("after $failure", error, viewModel.uiState.value.error)
    }
  }

  @Test
  fun load_participantAcceptedWhileShown_appears() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    request("bob", MembershipRequestStatus.PENDING)
    team("bar", memberIds = listOf("ann", "bob"))
    val viewModel = viewModel()
    advanceUntilIdle()
    assertEquals(listOf("ann"), viewModel.userIdsOf("bar"))

    requests.accept(EVENT_ID, "bob")
    advanceUntilIdle()

    assertEquals(listOf("ann", "bob"), viewModel.userIdsOf("bar"))
  }

  @Test
  fun load_movedOrMadeManagerWhileShown_showsTheChange() = runTest {
    listOf("ann", "bob").forEach { request(it, MembershipRequestStatus.ACCEPTED) }
    team("bar", memberIds = listOf("ann", "bob"))
    team("kitchen")
    val viewModel = viewModel()
    advanceUntilIdle()

    // Changed elsewhere, e.g. by the organizer on another phone.
    teams.setManager(EVENT_ID, "bar", "ann")
    requests.moveToTeam(EVENT_ID, "bob", "kitchen")
    advanceUntilIdle()

    assertEquals(
        listOf(ParticipantItem("ann", "ann Smith", true)),
        viewModel.uiState.value.groups.single { it.team?.id == "bar" }.participants,
    )
    assertEquals(listOf("bob"), viewModel.userIdsOf("kitchen"))
  }

  @Test
  fun load_cachedTeamsThenServer_showsTheServerList() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar")
    teams.fromCache = true
    val viewModel = viewModel()
    advanceUntilIdle()
    assertEquals(emptyList<String>(), viewModel.userIdsOf("bar"))

    // The server answers that Ann joined the team.
    teams.teams.replaceAll { if (it.id == "bar") it.copy(memberIds = listOf("ann")) else it }
    teams.teamsChanged()
    teams.fromCache = false
    advanceUntilIdle()

    assertEquals(listOf("ann"), viewModel.userIdsOf("bar"))
  }

  @Test
  fun appointManager_withAMember_makesThemTheManagerOfTheirTeam() = runTest {
    listOf("ann", "bob").forEach { request(it, MembershipRequestStatus.ACCEPTED) }
    team("bar", memberIds = listOf("ann", "bob"))
    val viewModel = viewModel()
    advanceUntilIdle()

    viewModel.appointManager("bar", "bob")
    advanceUntilIdle()

    assertEquals(
        listOf(
            ParticipantItem("bob", "bob Smith", true),
            ParticipantItem("ann", "ann Smith", false),
        ),
        viewModel.uiState.value.groups.single().participants,
    )
    assertEquals(listOf("ann"), teamOf("bar").memberIds)
    assertFalse(viewModel.uiState.value.isUpdating)
    assertNull(viewModel.uiState.value.error)
  }

  @Test
  fun appointManager_whenTheTeamHasOne_sendsThePreviousManagerBackToTheTeam() = runTest {
    listOf("ann", "bob").forEach { request(it, MembershipRequestStatus.ACCEPTED) }
    team("bar", managerId = "ann", memberIds = listOf("bob"))
    val viewModel = viewModel()
    advanceUntilIdle()

    viewModel.appointManager("bar", "bob")
    advanceUntilIdle()

    assertEquals("bob", teamOf("bar").managerId)
    assertEquals(listOf("ann"), teamOf("bar").memberIds)
    assertEquals(
        listOf(
            ParticipantItem("bob", "bob Smith", true),
            ParticipantItem("ann", "ann Smith", false),
        ),
        viewModel.uiState.value.groups.single().participants,
    )
  }

  @Test
  fun removeManager_sendsTheManagerBackToTheTeam() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", managerId = "ann")
    val viewModel = viewModel()
    advanceUntilIdle()

    viewModel.removeManager("bar")
    advanceUntilIdle()

    assertNull(teamOf("bar").managerId)
    assertEquals(listOf("ann"), teamOf("bar").memberIds)
    assertEquals(
        listOf(ParticipantItem("ann", "ann Smith", false)),
        viewModel.uiState.value.groups.single().participants,
    )
  }

  @Test
  fun appointManager_whenTheWriteFails_keepsTheListAndTheFailureThenFollowsAgain() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    val viewModel = viewModel()
    advanceUntilIdle()
    val before = viewModel.uiState.value.groups

    // Every call fails: the following stops too, and following again fails the same way.
    teams.failure = IllegalStateException("Offline")
    viewModel.appointManager("bar", "ann")
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertManagerChangeFailure(
        FailedManagerChange("bar", "ann"),
        retryable = true,
        state.managerChangeFailure,
    )
    // The following failed too, and says so above the list it kept.
    assertEquals(ParticipantsError.UNEXPECTED, state.error)
    assertFalse(state.isUpdating)
    assertFalse(state.isLoading)
    assertEquals(before, state.groups)

    // The next attempt starts clean.
    teams.failure = null
    viewModel.appointManager("bar", "ann")
    assertNull(viewModel.uiState.value.managerChangeFailure)
    advanceUntilIdle()
    assertNull(viewModel.uiState.value.managerChangeFailure)
    assertEquals("ann", teamOf("bar").managerId)
    // The following had stopped: it runs again, so the change shows.
    assertTrue(viewModel.uiState.value.groups.single().participants.single().isManager)
    assertNull(viewModel.uiState.value.error)
  }

  @Test
  fun appointManager_whenTheVolunteerLeft_removesThemAndOffersNoRetry() = runTest {
    listOf("ann", "bob").forEach { request(it, MembershipRequestStatus.ACCEPTED) }
    team("bar", memberIds = listOf("ann", "bob"))
    val viewModel = viewModelWhoseChangeThrows(IllegalArgumentException("Not a member"))
    advanceUntilIdle()
    assertEquals(listOf("ann", "bob"), viewModel.userIdsOf("bar"))

    requests.withdraw(EVENT_ID, "bob")
    viewModel.appointManager("bar", "bob")
    advanceUntilIdle()

    assertManagerChangeFailure(
        FailedManagerChange("bar", "bob"),
        retryable = false,
        viewModel.uiState.value.managerChangeFailure,
    )
    assertEquals(listOf("ann"), viewModel.userIdsOf("bar"))
  }

  @Test
  fun removeManager_whenTheTeamWasDeleted_removesItAndOffersNoRetry() = runTest {
    team("bar")
    team("kitchen")
    val viewModel = viewModel()
    advanceUntilIdle()

    teams.teams.removeAll { it.id == "bar" }
    teams.teamsChanged()
    viewModel.removeManager("bar")
    advanceUntilIdle()

    assertManagerChangeFailure(
        FailedManagerChange("bar", null),
        retryable = false,
        viewModel.uiState.value.managerChangeFailure,
    )
    assertEquals(
        listOf("kitchen"),
        viewModel.uiState.value.groups.map { it.team?.id },
    )
  }

  @Test
  fun appointManager_offersARetryOnlyWhenItCanHelp() = runTest {
    val canRetryAfter =
        mapOf(
            TeamRepositoryException.Unavailable() to true,
            TeamRepositoryException.Unknown() to true,
            TeamRepositoryException.PermissionDenied() to false,
            TeamRepositoryException.NotFound() to false,
            IllegalArgumentException("Not a member") to false,
        )
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))

    canRetryAfter.forEach { (failure, canRetry) ->
      val viewModel = viewModelWhoseChangeThrows(failure)
      advanceUntilIdle()
      viewModel.appointManager("bar", "ann")
      advanceUntilIdle()
      assertEquals(
          "after $failure",
          canRetry,
          viewModel.uiState.value.managerChangeFailure?.retryable,
      )
    }
  }

  @Test
  fun appointManager_whenTheWriteNeverAnswers_failsAfterTheTimeoutWithARetry() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    val hanging =
        object : TeamRepository by teams {
          override suspend fun setManager(eventId: String, teamId: String, managerId: String?) {
            awaitCancellation()
          }
        }
    val viewModel = ParticipantsViewModel(EVENT_ID, requests, hanging, users)
    advanceUntilIdle()

    viewModel.appointManager("bar", "ann")
    advanceTimeBy(ParticipantsViewModel.MANAGER_CHANGE_TIMEOUT_MILLIS - 1)
    assertTrue(viewModel.uiState.value.isUpdating)
    assertNull(viewModel.uiState.value.managerChangeFailure)

    advanceTimeBy(2)
    runCurrent()
    assertFalse(viewModel.uiState.value.isUpdating)
    assertManagerChangeFailure(
        FailedManagerChange("bar", "ann"),
        retryable = true,
        viewModel.uiState.value.managerChangeFailure,
    )
  }

  @Test
  fun load_afterAFailedChange_doesNotHideTheFailure() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    val viewModel = viewModelWhoseChangeThrows(TeamRepositoryException.Unavailable())
    advanceUntilIdle()
    viewModel.appointManager("bar", "ann")
    advanceUntilIdle()
    val failure = viewModel.uiState.value.managerChangeFailure

    viewModel.load()
    advanceUntilIdle()

    assertManagerChangeFailure(FailedManagerChange("bar", "ann"), retryable = true, failure)
    assertEquals(failure, viewModel.uiState.value.managerChangeFailure)
  }

  @Test
  fun load_afterAFailedChange_stillShowsItsOwnFailureWithoutAList() = runTest {
    team("bar")
    requests.failure = MembershipRequestRepositoryException.Unavailable()
    val viewModel = viewModelWhoseChangeThrows(TeamRepositoryException.Unavailable())
    advanceUntilIdle()
    assertTrue(viewModel.uiState.value.groups.isEmpty())

    viewModel.removeManager("bar")
    advanceUntilIdle()

    assertEquals(ParticipantsError.OFFLINE, viewModel.uiState.value.error)
  }

  @Test
  fun onManagerChangeFailureShown_clearsTheFailure() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    val viewModel = viewModelWhoseChangeThrows(TeamRepositoryException.Unavailable())
    advanceUntilIdle()
    viewModel.appointManager("bar", "ann")
    advanceUntilIdle()

    viewModel.onManagerChangeFailureShown()

    assertNull(viewModel.uiState.value.managerChangeFailure)
  }

  @Test
  fun appointManager_isIgnoredWhileAnotherChangeRuns() = runTest {
    listOf("ann", "bob").forEach { request(it, MembershipRequestStatus.ACCEPTED) }
    team("bar", memberIds = listOf("ann", "bob"))
    val viewModel = viewModel()
    advanceUntilIdle()

    viewModel.appointManager("bar", "ann")
    viewModel.appointManager("bar", "bob")
    assertTrue(viewModel.uiState.value.isUpdating)
    advanceUntilIdle()

    assertEquals("ann", teamOf("bar").managerId)
    assertFalse(viewModel.uiState.value.isUpdating)
  }

  @Test
  fun moveToTeam_movesTheVolunteerAndShowsThemInTheNewTeam() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    team("kitchen")
    val viewModel = viewModel()
    advanceUntilIdle()

    viewModel.moveToTeam("ann", "kitchen")
    advanceUntilIdle()

    assertEquals(emptyList<String>(), teamOf("bar").memberIds)
    assertEquals(listOf("ann"), teamOf("kitchen").memberIds)
    assertEquals(emptyList<String>(), viewModel.userIdsOf("bar"))
    assertEquals(listOf("ann"), viewModel.userIdsOf("kitchen"))
    assertFalse(viewModel.uiState.value.isUpdating)
  }

  @Test
  fun moveToTeam_ofAVolunteerWithoutTeam_putsThemIntoOne() = runTest {
    // Ann's request names "bar", which was deleted after she was accepted.
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("kitchen")
    val viewModel = viewModel()
    advanceUntilIdle()
    assertEquals(listOf("ann"), viewModel.uiState.value.groups.single { it.team == null }.userIds())

    viewModel.moveToTeam("ann", "kitchen")
    advanceUntilIdle()

    assertEquals(listOf("ann"), viewModel.userIdsOf("kitchen"))
    assertTrue(viewModel.uiState.value.groups.none { it.team == null })
  }

  @Test
  fun moveToTeam_whenTheWriteFails_keepsTheListAndShowsTheFailure() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    team("kitchen")
    val viewModel = viewModel()
    advanceUntilIdle()
    val before = viewModel.uiState.value.groups

    requests.failure = MembershipRequestRepositoryException.Unavailable()
    viewModel.moveToTeam("ann", "kitchen")
    advanceUntilIdle()

    // Said in the Snackbar, with a Retry, rather than above the list.
    val failure = viewModel.uiState.value.moveFailure
    assertEquals(FailedMove("ann", "kitchen", needsConnection = false), failure?.target)
    assertTrue(failure?.retryable ?: false)
    assertNull(viewModel.uiState.value.error)
    assertFalse(viewModel.uiState.value.isUpdating)
    assertEquals(before, viewModel.uiState.value.groups)
  }

  @Test
  fun moveToTeam_whenRefused_offersNoRetry() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    team("kitchen")
    val viewModel = viewModel()
    advanceUntilIdle()

    requests.failure = MembershipRequestRepositoryException.PermissionDenied()
    viewModel.moveToTeam("ann", "kitchen")
    advanceUntilIdle()

    assertFalse(viewModel.uiState.value.moveFailure?.retryable ?: true)
  }

  @Test
  fun moveToTeam_afterAFailure_keepsItWhenANewListArrives() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    team("kitchen")
    val viewModel = viewModel()
    advanceUntilIdle()
    requests.failure = MembershipRequestRepositoryException.Unavailable()
    viewModel.moveToTeam("ann", "kitchen")
    advanceUntilIdle()
    val failure = viewModel.uiState.value.moveFailure

    requests.failure = null
    request("bob", MembershipRequestStatus.ACCEPTED)
    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.moveFailure === failure)
  }

  @Test
  fun moveToTeam_isIgnoredWhileAnotherChangeRuns() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    team("kitchen")
    val viewModel = viewModel()
    advanceUntilIdle()

    viewModel.appointManager("bar", "ann")
    viewModel.moveToTeam("ann", "kitchen")
    advanceUntilIdle()

    assertEquals("ann", teamOf("bar").managerId)
    assertEquals(emptyList<String>(), teamOf("kitchen").memberIds)
  }

  @Test
  fun appointManager_whenKnownOffline_saysItNeedsAConnectionAtOnce() = runTest {
    listOf("ann", "bob").forEach { request(it, MembershipRequestStatus.ACCEPTED) }
    team("bar", memberIds = listOf("ann", "bob"))
    val viewModel = viewModel()
    advanceUntilIdle()
    offline = true

    viewModel.appointManager("bar", "bob")

    // Told before any time passes: no transaction is tried, so nothing waits for its timeout.
    assertManagerChangeFailure(
        FailedManagerChange("bar", "bob", needsConnection = true),
        retryable = false,
        viewModel.uiState.value.managerChangeFailure,
    )
    assertFalse(viewModel.uiState.value.isUpdating)
    advanceUntilIdle()
    assertNull(teamOf("bar").managerId)
  }

  @Test
  fun removeManager_whenKnownOffline_saysItNeedsAConnectionAtOnce() = runTest {
    listOf("ann", "bob").forEach { request(it, MembershipRequestStatus.ACCEPTED) }
    team("bar", managerId = "ann", memberIds = listOf("bob"))
    val viewModel = viewModel()
    advanceUntilIdle()
    offline = true

    viewModel.removeManager("bar")

    assertManagerChangeFailure(
        FailedManagerChange("bar", null, needsConnection = true),
        retryable = false,
        viewModel.uiState.value.managerChangeFailure,
    )
    advanceUntilIdle()
    assertEquals("ann", teamOf("bar").managerId)
  }

  @Test
  fun appointManager_whenTheWriteFailsOnline_doesNotSayItNeedsAConnection() = runTest {
    listOf("ann", "bob").forEach { request(it, MembershipRequestStatus.ACCEPTED) }
    team("bar", memberIds = listOf("ann", "bob"))
    val viewModel = viewModelWhoseChangeThrows(TeamRepositoryException.Unavailable())
    advanceUntilIdle()

    viewModel.appointManager("bar", "bob")
    advanceUntilIdle()

    val failure = viewModel.uiState.value.managerChangeFailure
    assertTrue(failure?.retryable == true)
    assertFalse(failure?.target?.needsConnection == true)
  }

  @Test
  fun moveToTeam_whenKnownOffline_saysItNeedsAConnectionAtOnceAndKeepsTheList() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    team("kitchen")
    val viewModel = viewModel()
    advanceUntilIdle()
    val before = viewModel.uiState.value.groups
    offline = true

    viewModel.moveToTeam("ann", "kitchen")

    // Told before any time passes, for the Snackbar, without Retry; the list is not touched.
    val failure = viewModel.uiState.value.moveFailure
    assertEquals(FailedMove("ann", "kitchen", needsConnection = true), failure?.target)
    assertFalse(failure?.retryable ?: true)
    assertNull(viewModel.uiState.value.error)
    assertFalse(viewModel.uiState.value.isUpdating)
    advanceUntilIdle()
    assertEquals(listOf("ann"), teamOf("bar").memberIds)
    assertEquals(before, viewModel.uiState.value.groups)
  }

  @Test
  fun moveToTeam_afterAFailedMove_dropsItsRetry() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    team("kitchen")
    team("stage")
    val viewModel = viewModel()
    advanceUntilIdle()
    requests.failure = MembershipRequestRepositoryException.Unavailable()
    viewModel.moveToTeam("ann", "kitchen")
    advanceUntilIdle()
    assertEquals(FailedMove("ann", "kitchen", false), viewModel.uiState.value.moveFailure?.target)

    requests.failure = null
    viewModel.moveToTeam("ann", "stage")
    advanceUntilIdle()

    // Its Retry would move her back from the stage to the kitchen.
    assertNull(viewModel.uiState.value.moveFailure)
    assertEquals(listOf("ann"), teamOf("stage").memberIds)
  }

  @Test
  fun moveToTeam_ofAnotherVolunteer_keepsTheFailedMove() = runTest {
    listOf("ann", "bob").forEach { request(it, MembershipRequestStatus.ACCEPTED) }
    team("bar", memberIds = listOf("ann", "bob"))
    team("kitchen")
    val viewModel = viewModel()
    advanceUntilIdle()
    requests.failure = MembershipRequestRepositoryException.Unavailable()
    viewModel.moveToTeam("ann", "kitchen")
    advanceUntilIdle()
    val failure = viewModel.uiState.value.moveFailure

    requests.failure = null
    viewModel.moveToTeam("bob", "kitchen")
    advanceUntilIdle()

    // Ann's move still failed: its Retry still applies.
    assertTrue(viewModel.uiState.value.moveFailure === failure)
  }

  @Test
  fun appointManager_whenKnownOfflineTwice_saysItAgain() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    val viewModel = viewModel()
    advanceUntilIdle()
    offline = true

    viewModel.appointManager("bar", "ann")
    val first = viewModel.uiState.value.managerChangeFailure
    viewModel.appointManager("bar", "ann")

    // Equal to the first, yet a new failure, so the screen says it again.
    val second = viewModel.uiState.value.managerChangeFailure
    assertEquals(first?.target, second?.target)
    assertTrue(second != null && second !== first)
  }

  @Test
  fun appointManager_afterAFailedChange_dropsItsRetry() = runTest {
    listOf("ann", "bob").forEach { request(it, MembershipRequestStatus.ACCEPTED) }
    team("bar", memberIds = listOf("ann", "bob"))
    val viewModel = viewModel()
    advanceUntilIdle()
    // Not a lost connection, which would follow the list again every few seconds, forever.
    teams.failure = IllegalStateException("Offline")
    viewModel.appointManager("bar", "ann")
    advanceUntilIdle()
    assertManagerChangeFailure(
        FailedManagerChange("bar", "ann"),
        retryable = true,
        viewModel.uiState.value.managerChangeFailure,
    )

    teams.failure = null
    viewModel.appointManager("bar", "bob")
    advanceUntilIdle()

    // Its Retry would make Ann the manager in place of Bob.
    assertNull(viewModel.uiState.value.managerChangeFailure)
    assertEquals("bob", teamOf("bar").managerId)
  }

  @Test
  fun moveToTeam_whenKnownOfflineTwice_saysItAgain() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    team("kitchen")
    val viewModel = viewModel()
    advanceUntilIdle()
    offline = true

    viewModel.moveToTeam("ann", "kitchen")
    val first = viewModel.uiState.value.moveFailure
    viewModel.moveToTeam("ann", "kitchen")

    // A new failure, so the screen says it again.
    assertTrue(viewModel.uiState.value.moveFailure !== first)
  }

  @Test
  fun onMoveFailureShown_forgetsIt_andAMoveOnlineWorks() = runTest {
    request("ann", MembershipRequestStatus.ACCEPTED)
    team("bar", memberIds = listOf("ann"))
    team("kitchen")
    val viewModel = viewModel()
    advanceUntilIdle()
    offline = true
    viewModel.moveToTeam("ann", "kitchen")

    viewModel.onMoveFailureShown()
    assertNull(viewModel.uiState.value.moveFailure)

    offline = false
    viewModel.moveToTeam("ann", "kitchen")
    advanceUntilIdle()
    assertNull(viewModel.uiState.value.moveFailure)
    assertEquals(listOf("ann"), teamOf("kitchen").memberIds)
  }

  private fun request(userId: String, status: MembershipRequestStatus) {
    users.users[userId] = User(uid = userId, displayName = "$userId Smith", email = "$userId@x.ch")
    requests.add(
        EVENT_ID,
        MembershipRequest(
            userId = userId,
            teamId = "bar",
            availability = listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(60))),
            createdAt = Instant.EPOCH,
            status = status,
        ),
    )
  }

  private fun team(id: String, managerId: String? = null, memberIds: List<String> = emptyList()) {
    teams.teams +=
        Team(
            id = id,
            eventId = EVENT_ID,
            name = id,
            description = "The $id team",
            icon = "wine",
            managerId = managerId,
            memberIds = memberIds,
            createdAt = Instant.EPOCH,
        )
  }

  /** The team [id] as the fake stores it now, read directly so a set failure does not apply. */
  private fun teamOf(id: String): Team = teams.teams.single { it.id == id }

  private fun ParticipantsViewModel.userIdsOf(teamId: String): List<String> =
      uiState.value.groups.single { it.team?.id == teamId }.participants.map { it.userId }

  private fun ParticipantGroup.userIds() = participants.map { it.userId }

  private fun ParticipantGroup.names() = participants.map { it.name }

  private companion object {
    const val EVENT_ID = "event-1"
  }
}
