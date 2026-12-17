// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.membership

import com.swent.shifter.R
import com.swent.shifter.model.Synced
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.FakeMembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestRepositoryException
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.network.Connectivity
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.user.PublicProfile
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.UserRepositoryException
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MembershipRequestVMTest {
  private val dispatcher = StandardTestDispatcher()
  private val repository = mockk<MembershipRequestRepository>()
  private val userRepository = mockk<UserRepository>()
  /** An event that cannot be found, so it is taken as running. */
  private val eventRepository = mockk<EventRepository>()
  /** The teams of the event: none unless a test sets them, so the requests have no team name. */
  private val teamRepository = mockk<TeamRepository>()
  private val requests = listOf(request("alice"), request("bob"))

  /**
   * What the listener of the event's requests emits: a test sets a new list, or a failure, which
   * stays until it sets a list again, as a backend that is still down.
   */
  private val listener = MutableStateFlow(Result.success(requests))

  /** What the listener of the event's teams emits, as [listener] does for the requests. */
  private val teamsListener = MutableStateFlow(Result.success(emptyList<Team>()))

  /** Whether the teams [teamsListener] emits next come from the cache. */
  private var teamsFromCache = false

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    coEvery { userRepository.getPublicProfile(any()) } answers
        {
          val uid = firstArg<String>()
          PublicProfile(uid = uid, displayName = "$uid Smith")
        }
    every { repository.observeMembershipRequestsByEId("event") } returns
        listener.map { it.getOrThrow() }
    coEvery { eventRepository.getEvent("event") } returns null
    every { teamRepository.observeTeamsByEvent("event") } returns
        teamsListener.map { Synced(it.getOrThrow(), fromCache = teamsFromCache) }
    coEvery { repository.accept("event", any(), any()) } returns Unit
    coEvery { repository.reject("event", any(), any()) } returns Unit
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun init_followsTheRequestsWithTheirNames() =
      runTest(dispatcher) {
        val vm = vm()
        assertTrue(vm.uiState.value.isLoading)
        advanceUntilIdle()
        assertEquals(items(requests), vm.uiState.value.requests)
        assertFalse(vm.uiState.value.isLoading)
        verify(exactly = 1) { repository.observeMembershipRequestsByEId("event") }
        coVerify(exactly = 1) { userRepository.getPublicProfile("alice") }
        coVerify(exactly = 1) { userRepository.getPublicProfile("bob") }
      }

  @Test
  fun acceptAndReject_doNotRemoveRequests() =
      runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.accept("alice")
        assertEquals(setOf("alice"), vm.uiState.value.processingRequestIds)
        assertEquals(items(requests), vm.uiState.value.requests)
        advanceUntilIdle()
        assertEquals(
            items(listOf(requests[0].copy(status = MembershipRequestStatus.ACCEPTED))).single(),
            vm.uiState.value.requests[0],
        )
        vm.reject("alice")
        advanceUntilIdle()
        assertEquals(
            items(listOf(requests[0].copy(status = MembershipRequestStatus.REJECTED), requests[1])),
            vm.uiState.value.requests,
        )
        assertTrue(vm.uiState.value.processingRequestIds.isEmpty())
        coVerify(exactly = 1) { repository.accept("event", "alice", any()) }
        coVerify(exactly = 1) { repository.reject("event", "alice", any()) }
      }

  @Test
  fun simultaneousDecisions_preserveBothResultsAndBlockDoubleClicks() =
      runTest(dispatcher) {
        val alice = CompletableDeferred<Unit>()
        val bob = CompletableDeferred<Unit>()
        coEvery { repository.accept("event", "alice", any()) } coAnswers { alice.await() }
        coEvery { repository.reject("event", "bob", any()) } coAnswers { bob.await() }
        val vm = vm()
        advanceUntilIdle()
        vm.accept("alice")
        vm.accept("alice")
        vm.reject("alice")
        vm.reject("bob")
        runCurrent()
        assertEquals(setOf("alice", "bob"), vm.uiState.value.processingRequestIds)
        bob.complete(Unit)
        runCurrent()
        assertEquals(setOf("alice"), vm.uiState.value.processingRequestIds)
        alice.complete(Unit)
        advanceUntilIdle()
        val decided =
            listOf(
                requests[0].copy(status = MembershipRequestStatus.ACCEPTED),
                requests[1].copy(status = MembershipRequestStatus.REJECTED),
            )
        assertEquals(items(decided), vm.uiState.value.requests)
        assertTrue(vm.uiState.value.processingRequestIds.isEmpty())
        coVerify(exactly = 1) { repository.accept("event", "alice", any()) }
        coVerify(exactly = 0) { repository.reject("event", "alice", any()) }
      }

  @Test
  fun decisions_forUnknownUsers_areIgnored() =
      runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.accept("unknown")
        advanceUntilIdle()
        coVerify(exactly = 0) { repository.accept(any(), any(), any()) }
      }

  @Test
  fun requestSent_whileTheListIsShown_appearsWithItsName() =
      runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()

        val updated = requests + request("carol")
        listener.value = Result.success(updated)
        advanceUntilIdle()

        assertEquals(items(updated), vm.uiState.value.requests)
        // Only the new applicant's name is read.
        coVerify(exactly = 1) { userRepository.getPublicProfile("alice") }
        coVerify(exactly = 1) { userRepository.getPublicProfile("carol") }
        verify(exactly = 1) { repository.observeMembershipRequestsByEId("event") }
      }

  @Test
  fun requestWithdrawnOrDecidedElsewhere_whileTheListIsShown_showsTheChange() =
      runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()

        // Bob withdrew, and Alice was rejected on another phone.
        val changed = listOf(requests[0].copy(status = MembershipRequestStatus.REJECTED))
        listener.value = Result.success(changed)
        advanceUntilIdle()

        assertEquals(items(changed), vm.uiState.value.requests)
      }

  @Test
  fun listenerFailure_afterTheList_keepsItWithANoticeAndFollowsAgain() =
      runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        val outdated = R.string.membership_requests_outdated

        listener.value = Result.failure(MembershipRequestRepositoryException.Unavailable())
        runCurrent()
        assertEquals(items(requests), vm.uiState.value.requests)
        assertEquals(outdated, vm.uiState.value.errorMsg)
        assertFalse(vm.uiState.value.isLoading)

        // Still down at the first retry: the notice stays.
        advanceTimeBy(MembershipRequestVM.RETRY_DELAY_MILLIS)
        runCurrent()
        assertEquals(outdated, vm.uiState.value.errorMsg)

        val updated = requests + request("carol")
        listener.value = Result.success(updated)
        advanceTimeBy(MembershipRequestVM.RETRY_DELAY_MILLIS)
        runCurrent()
        assertEquals(items(updated), vm.uiState.value.requests)
        assertNull(vm.uiState.value.errorMsg)
      }

  @Test
  fun decision_whileTheListIsOutdated_keepsTheNotice() =
      runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        listener.value = Result.failure(MembershipRequestRepositoryException.Unavailable())
        runCurrent()

        vm.reject("bob")
        runCurrent()

        assertEquals(MembershipRequestStatus.REJECTED, vm.uiState.value.requests[1].request.status)
        assertEquals(R.string.membership_requests_outdated, vm.uiState.value.errorMsg)
        // Back up, so the retries end before runTest waits for the work left.
        listener.value = Result.success(requests)
      }

  @Test
  fun listenerRefused_afterTheList_showsTheRefusalWithoutFollowingAgain() =
      runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()

        listener.value = Result.failure(MembershipRequestRepositoryException.PermissionDenied())
        advanceUntilIdle()

        assertEquals(items(requests), vm.uiState.value.requests)
        assertEquals(R.string.membership_requests_error_permission, vm.uiState.value.errorMsg)
        assertFalse(vm.uiState.value.isLoading)
        // No longer followed: a later list only shows after a Retry.
        listener.value = Result.success(requests + request("carol"))
        advanceUntilIdle()
        assertEquals(items(requests), vm.uiState.value.requests)
      }

  @Test
  fun accept_whenKnownOffline_saysItNeedsAConnectionAtOnce() =
      runTest(dispatcher) {
        val vm = vmOffline()
        advanceUntilIdle()

        vm.accept("alice")

        // Told before any time passes, for the Snackbar, without Retry; nothing is tried.
        val failure = vm.uiState.value.decisionFailure
        assertEquals(
            FailedDecision(
                "alice",
                MembershipRequestStatus.ACCEPTED,
                R.string.membership_requests_needs_connection,
            ),
            failure?.target,
        )
        assertFalse(failure?.retryable ?: true)
        assertNull(vm.uiState.value.errorMsg)
        assertTrue(vm.uiState.value.processingRequestIds.isEmpty())
        advanceUntilIdle()
        coVerify(exactly = 0) { repository.accept(any(), any()) }
        assertEquals(items(requests), vm.uiState.value.requests)
      }

  @Test
  fun reject_whenKnownOffline_saysItNeedsAConnectionAtOnce() =
      runTest(dispatcher) {
        val vm = vmOffline()
        advanceUntilIdle()

        vm.reject("bob")

        assertEquals(
            FailedDecision(
                "bob",
                MembershipRequestStatus.REJECTED,
                R.string.membership_requests_needs_connection,
            ),
            vm.uiState.value.decisionFailure?.target,
        )
        advanceUntilIdle()
        coVerify(exactly = 0) { repository.reject(any(), any()) }
      }

  @Test
  fun onDecisionFailureShown_forgetsIt() =
      runTest(dispatcher) {
        val vm = vmOffline()
        advanceUntilIdle()
        vm.accept("alice")

        vm.onDecisionFailureShown()

        assertNull(vm.uiState.value.decisionFailure)
      }

  @Test
  fun accept_afterAFailedRejection_dropsItsRetry() =
      runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        coEvery { repository.reject("event", "alice", any()) } throws
            MembershipRequestRepositoryException.Unavailable()
        vm.reject("alice")
        advanceUntilIdle()
        assertEquals(
            MembershipRequestStatus.REJECTED,
            vm.uiState.value.decisionFailure?.target?.status,
        )

        vm.accept("alice")
        advanceUntilIdle()

        // Its Retry would reject the volunteer just accepted.
        assertNull(vm.uiState.value.decisionFailure)
        coVerify { repository.accept("event", "alice", any()) }
      }

  @Test
  fun accept_ofAnotherRequest_keepsTheFailedDecision() =
      runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        coEvery { repository.reject("event", "alice", any()) } throws
            MembershipRequestRepositoryException.Unavailable()
        vm.reject("alice")
        advanceUntilIdle()
        val failure = vm.uiState.value.decisionFailure

        vm.accept("bob")
        advanceUntilIdle()

        // Alice's rejection still failed: its Retry still applies.
        assertTrue(vm.uiState.value.decisionFailure === failure)
      }

  @Test
  fun failedDecision_keepsItsFailureWhenANewListArrives() =
      runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        coEvery { repository.accept("event", "alice", any()) } throws
            MembershipRequestRepositoryException.Unavailable()
        vm.accept("alice")
        advanceUntilIdle()
        val failure = vm.uiState.value.decisionFailure

        val updated = requests + request("carol")
        listener.value = Result.success(updated)
        advanceUntilIdle()

        assertEquals(items(updated), vm.uiState.value.requests)
        // Said in the Snackbar, with a Retry, rather than above the list.
        assertTrue(vm.uiState.value.decisionFailure === failure)
        assertEquals(
            R.string.membership_requests_error_unavailable,
            failure?.target?.message,
        )
        assertTrue(failure?.retryable ?: false)
        assertNull(vm.uiState.value.errorMsg)
      }

  @Test
  fun clearError_clearsTheErrorAboveTheList() =
      runTest(dispatcher) {
        listener.value = Result.failure(MembershipRequestRepositoryException.Unavailable())
        val vm = vm()
        advanceUntilIdle()
        assertEquals(R.string.membership_requests_error_unavailable, vm.uiState.value.errorMsg)

        vm.clearError()

        assertNull(vm.uiState.value.errorMsg)
      }

  @Test
  fun loadRequests_afterASuccess_keepsTheListWhileLoadingThenShowsTheChanges() =
      runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        val answer = CompletableDeferred<List<MembershipRequest>>()
        every { repository.observeMembershipRequestsByEId("event") } returns
            flow { emit(answer.await()) }

        vm.loadRequests()
        runCurrent()
        assertTrue(vm.uiState.value.isLoading)
        assertEquals(items(requests), vm.uiState.value.requests)

        val updated = requests + request("carol")
        answer.complete(updated)
        advanceUntilIdle()
        assertEquals(items(updated), vm.uiState.value.requests)
      }

  @Test
  fun loadRequests_afterAFirstFailure_isLoadingOnRetry() =
      runTest(dispatcher) {
        listener.value = Result.failure(MembershipRequestRepositoryException.Unavailable())
        val vm = vm()
        advanceUntilIdle()
        // Before the list, a failure shows its error, and waits for Retry instead of retrying.
        assertEquals(R.string.membership_requests_error_unavailable, vm.uiState.value.errorMsg)
        assertFalse(vm.uiState.value.isLoading)
        listener.value = Result.success(requests)
        runCurrent()
        assertFalse(vm.uiState.value.hasLoaded)

        vm.loadRequests()
        assertTrue(vm.uiState.value.isLoading)
        assertFalse(vm.uiState.value.hasLoaded)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isLoading)
        assertTrue(vm.uiState.value.hasLoaded)
        assertEquals(items(requests), vm.uiState.value.requests)
        assertNull(vm.uiState.value.errorMsg)
      }

  @Test
  fun loadRequests_afterAnEmptyList_isStillLoaded() =
      runTest(dispatcher) {
        listener.value = Result.success(emptyList())
        val vm = vm()
        advanceUntilIdle()

        vm.loadRequests()
        assertTrue(vm.uiState.value.isLoading)
        assertTrue(vm.uiState.value.hasLoaded)
        advanceUntilIdle()
      }

  @Test
  fun decisions_onError_keepStatusReleaseButtonsAndAllowRetry() =
      runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        coEvery { repository.accept("event", "alice", any()) } throws
            MembershipRequestRepositoryException.PermissionDenied()
        vm.accept("alice")
        advanceUntilIdle()
        // A refusal fails the same way again, so it offers no Retry.
        val refused = vm.uiState.value.decisionFailure
        assertEquals(R.string.membership_requests_error_permission, refused?.target?.message)
        assertFalse(refused?.retryable ?: true)
        assertEquals(items(requests), vm.uiState.value.requests)
        assertTrue(vm.uiState.value.processingRequestIds.isEmpty())
        coEvery { repository.reject("event", "alice", any()) } throws
            MembershipRequestRepositoryException.Unknown()
        vm.reject("alice")
        advanceUntilIdle()
        val failed = vm.uiState.value.decisionFailure
        assertEquals(
            FailedDecision(
                "alice",
                MembershipRequestStatus.REJECTED,
                R.string.membership_requests_error_unknown,
            ),
            failed?.target,
        )
        assertTrue(failed?.retryable ?: false)
        assertEquals(items(requests), vm.uiState.value.requests)
        assertTrue(vm.uiState.value.processingRequestIds.isEmpty())
        coEvery { repository.accept("event", "alice", any()) } returns Unit
        vm.accept("alice")
        advanceUntilIdle()
        assertNull(vm.uiState.value.errorMsg)
        assertEquals(MembershipRequestStatus.ACCEPTED, vm.uiState.value.requests[0].request.status)
      }

  @Test
  fun decisions_onConflictWhileTheListenerIsSilent_showTheStatusFound() =
      runTest(dispatcher) {
        // The listener, stopped or behind, still shows the request pending.
        val vm = vm()
        advanceUntilIdle()
        coEvery { repository.reject("event", "alice", any()) } throws
            MembershipRequestRepositoryException.Conflict(MembershipRequestStatus.ACCEPTED)
        vm.reject("alice")
        advanceUntilIdle()
        // The list shows the decision taken meanwhile, so trying again cannot help.
        val failure = vm.uiState.value.decisionFailure
        assertEquals(R.string.membership_requests_error_conflict, failure?.target?.message)
        assertFalse(failure?.retryable ?: true)
        assertEquals(MembershipRequestStatus.ACCEPTED, vm.uiState.value.requests[0].request.status)
      }

  @Test
  fun decisions_passTheStatusShown() =
      runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.accept("alice")
        advanceUntilIdle()
        vm.reject("alice")
        advanceUntilIdle()
        coVerify { repository.accept("event", "alice", MembershipRequestStatus.PENDING) }
        coVerify { repository.reject("event", "alice", MembershipRequestStatus.ACCEPTED) }
      }

  @Test
  fun accept_afterARejectionMeanwhile_showsTheConflictWithoutAccepting() =
      runTest(dispatcher) {
        val requests = FakeMembershipRequestRepository().with(request("alice"))
        val vm = vmWith(requests)
        advanceUntilIdle()
        // Rejected on another device, before this one hears of it.
        requests.reject("event", "alice")
        vm.accept("alice")
        advanceUntilIdle()
        assertEquals(
            R.string.membership_requests_error_conflict,
            vm.uiState.value.decisionFailure?.target?.message,
        )
        assertEquals(MembershipRequestStatus.REJECTED, vm.uiState.value.requests[0].request.status)
        assertEquals(
            MembershipRequestStatus.REJECTED,
            requests.getMembershipRequest("event", "alice")?.status,
        )
        assertTrue(vm.uiState.value.processingRequestIds.isEmpty())
      }

  @Test
  fun reject_afterAnAcceptanceMeanwhile_showsTheConflictWithoutRejecting() =
      runTest(dispatcher) {
        val requests = FakeMembershipRequestRepository().with(request("alice"))
        val vm = vmWith(requests)
        advanceUntilIdle()
        requests.accept("event", "alice")
        vm.reject("alice")
        advanceUntilIdle()
        assertEquals(
            R.string.membership_requests_error_conflict,
            vm.uiState.value.decisionFailure?.target?.message,
        )
        assertEquals(MembershipRequestStatus.ACCEPTED, vm.uiState.value.requests[0].request.status)
        assertEquals(setOf("alice"), requests.participants["event"])
      }

  @Test
  fun reject_movesTheRequestOutOfReview() =
      runTest(dispatcher) {
        val requests = FakeMembershipRequestRepository().with(request("alice"))
        val vm = vmWith(requests)
        advanceUntilIdle()
        vm.reject("alice")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.toReview.isEmpty())
        assertEquals(listOf("alice"), vm.uiState.value.decided.map { it.request.userId })
        assertEquals(0, vm.uiState.value.reviewCount)
      }

  @Test
  fun reject_whenWritten_offersToUndoIt() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        val requests = FakeMembershipRequestRepository().with(request("alice"))
        val vm = vmWith(requests)
        advanceUntilIdle()
        vm.reject("alice")
        assertNull("not before the write", vm.uiState.value.justRejected)
        advanceUntilIdle()
        assertEquals(JustRejected("alice", "alice Smith"), vm.uiState.value.justRejected)
      }

  @Test
  fun rejectionShown_clearsTheOffer() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        val vm = vmWith(FakeMembershipRequestRepository().with(request("alice")))
        advanceUntilIdle()
        vm.reject("alice")
        advanceUntilIdle()
        vm.rejectionShown(JustRejected("alice", "alice Smith"))
        assertNull(vm.uiState.value.justRejected)
      }

  @Test
  fun rejectionShown_ofAnOlderRejection_keepsTheNewerOffer() =
      runTest(dispatcher) {
        // Rejecting bob while alice's offer shows cuts it short: that says alice's shown, not
        // bob's.
        teamsListener.value = Result.success(listOf(BAR))
        val vm =
            vmWith(FakeMembershipRequestRepository().with(request("alice")).with(request("bob")))
        advanceUntilIdle()
        vm.reject("alice")
        advanceUntilIdle()
        vm.reject("bob")
        advanceUntilIdle()
        vm.rejectionShown(JustRejected("alice", "alice Smith"))
        assertEquals(JustRejected("bob", "bob Smith"), vm.uiState.value.justRejected)
      }

  @Test
  fun reject_onAFailure_offersNothing() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        val requests = FakeMembershipRequestRepository().with(request("alice"))
        val vm = vmWith(requests)
        advanceUntilIdle()
        requests.failure = MembershipRequestRepositoryException.Unknown()
        vm.reject("alice")
        advanceUntilIdle()
        assertNull(vm.uiState.value.justRejected)
      }

  @Test
  fun reject_afterAnAcceptanceMeanwhile_offersNothing() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        val requests = FakeMembershipRequestRepository().with(request("alice"))
        val vm = vmWith(requests)
        advanceUntilIdle()
        requests.accept("event", "alice")
        vm.reject("alice")
        advanceUntilIdle()
        assertNull(vm.uiState.value.justRejected)
      }

  @Test
  fun acceptAndUndo_offerNothing() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        val requests = FakeMembershipRequestRepository().with(request("alice"), rejected("bob"))
        val vm = vmWith(requests)
        advanceUntilIdle()
        vm.accept("alice")
        vm.undoRejection("bob")
        advanceUntilIdle()
        assertNull(vm.uiState.value.justRejected)
      }

  @Test
  fun reject_ofARequestWhoseTeamIsUnknown_offersNothing() =
      runTest(dispatcher) {
        // No team read: the rules would refuse the undo, so it is not offered.
        val vm = vmWith(FakeMembershipRequestRepository().with(request("alice")))
        advanceUntilIdle()
        vm.reject("alice")
        advanceUntilIdle()
        assertNull(vm.uiState.value.justRejected)
      }

  @Test
  fun undoRejection_ofARejectedRequest_movesItBackToReview() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        val requests = FakeMembershipRequestRepository().with(rejected("alice"))
        val vm = vmWith(requests)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.canUndo(vm.uiState.value.decided.single()))
        vm.undoRejection("alice")
        assertEquals(setOf("alice"), vm.uiState.value.processingRequestIds)
        advanceUntilIdle()
        assertEquals(listOf("alice"), vm.uiState.value.toReview.map { it.request.userId })
        assertTrue(vm.uiState.value.decided.isEmpty())
        assertTrue(vm.uiState.value.processingRequestIds.isEmpty())
        assertNull(vm.uiState.value.decisionFailure)
        assertEquals(
            MembershipRequestStatus.PENDING,
            requests.getMembershipRequest("event", "alice")?.status,
        )
      }

  @Test
  fun undoRejection_whereTheRulesWouldRefuseIt_isIgnored() =
      runTest(dispatcher) {
        // Alice is pending, Bob's team is unknown: neither can be undone.
        teamsListener.value = Result.success(listOf(BAR))
        val requests =
            FakeMembershipRequestRepository().with(request("alice"), rejected("bob", "gone"))
        val vm = vmWith(requests)
        advanceUntilIdle()
        vm.undoRejection("alice")
        vm.undoRejection("bob")
        vm.undoRejection("nobody")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.processingRequestIds.isEmpty())
        assertEquals(
            MembershipRequestStatus.REJECTED,
            requests.getMembershipRequest("event", "bob")?.status,
        )
      }

  @Test
  fun undoRejection_onceTheEventHasEnded_isIgnored() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        val requests = FakeMembershipRequestRepository().with(rejected("alice"))
        val vm = vmEndingAt(now, requests)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.canUndo(vm.uiState.value.decided.single()))
        vm.undoRejection("alice")
        advanceUntilIdle()
        assertEquals(
            MembershipRequestStatus.REJECTED,
            requests.getMembershipRequest("event", "alice")?.status,
        )
      }

  @Test
  fun undoRejection_ofARequestAcceptedMeanwhile_showsTheConflict() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        val requests = FakeMembershipRequestRepository().with(rejected("alice"))
        val vm = vmWith(requests)
        advanceUntilIdle()
        requests.accept("event", "alice")
        vm.undoRejection("alice")
        advanceUntilIdle()
        assertEquals(
            R.string.membership_requests_error_conflict,
            vm.uiState.value.decisionFailure?.target?.message,
        )
        assertEquals(MembershipRequestStatus.ACCEPTED, vm.uiState.value.requests[0].request.status)
      }

  @Test
  fun undoRejection_whenDenied_saysItCanNoLongerBeUndone() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        val requests = FakeMembershipRequestRepository().with(rejected("alice"))
        val vm = vmWith(requests)
        advanceUntilIdle()
        requests.failure = MembershipRequestRepositoryException.PermissionDenied()
        vm.undoRejection("alice")
        advanceUntilIdle()
        assertEquals(
            R.string.membership_requests_error_undo_denied,
            vm.uiState.value.decisionFailure?.target?.message,
        )
        assertEquals(MembershipRequestStatus.REJECTED, vm.uiState.value.requests[0].request.status)
        assertTrue(vm.uiState.value.processingRequestIds.isEmpty())
      }

  /** A Retry of an undo that failed undoes it again, never rejects again (#200). */
  @Test
  fun undoRejection_whenUnavailable_offersToRetryTheUndo() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        val requests = FakeMembershipRequestRepository().with(rejected("alice"))
        val vm = vmWith(requests)
        advanceUntilIdle()
        requests.failure = MembershipRequestRepositoryException.Unavailable()
        vm.undoRejection("alice")
        advanceUntilIdle()
        val failure = vm.uiState.value.decisionFailure
        assertEquals(
            FailedDecision(
                "alice",
                MembershipRequestStatus.PENDING,
                R.string.membership_requests_error_unavailable,
            ),
            failure?.target,
        )
        assertTrue(failure?.retryable ?: false)
      }

  @Test
  fun undoRejection_whenKnownOffline_saysTheUndoNeedsAConnection() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        val requests = FakeMembershipRequestRepository().with(rejected("alice"))
        val vm = vmWith(requests, connectivity = Connectivity { true })
        advanceUntilIdle()
        vm.undoRejection("alice")
        val failure = vm.uiState.value.decisionFailure
        assertEquals(
            FailedDecision(
                "alice",
                MembershipRequestStatus.PENDING,
                R.string.membership_requests_undo_needs_connection,
            ),
            failure?.target,
        )
        assertFalse(failure?.retryable ?: true)
        advanceUntilIdle()
        assertEquals(
            MembershipRequestStatus.REJECTED,
            requests.getMembershipRequest("event", "alice")?.status,
        )
      }

  @Test
  fun accept_ofARequestWithdrawnMeanwhile_saysItWasWithdrawn() =
      runTest(dispatcher) {
        val requests = FakeMembershipRequestRepository().with(request("alice"))
        val vm = vmWith(requests)
        advanceUntilIdle()
        requests.withdraw("event", "alice")
        vm.accept("alice")
        advanceUntilIdle()
        assertEquals(
            R.string.membership_requests_error_withdrawn,
            vm.uiState.value.decisionFailure?.target?.message,
        )
      }

  @Test
  fun accept_ofARequestAcceptedMeanwhile_succeedsQuietly() =
      runTest(dispatcher) {
        // Two organizers taking the same decision: the second one changes nothing.
        val requests = FakeMembershipRequestRepository().with(request("alice"))
        val vm = vmWith(requests)
        advanceUntilIdle()
        requests.accept("event", "alice")
        vm.accept("alice")
        advanceUntilIdle()
        assertNull(vm.uiState.value.decisionFailure)
        assertEquals(MembershipRequestStatus.ACCEPTED, vm.uiState.value.requests[0].request.status)
      }

  @Test
  fun decisions_onAClosedShift_showTheGenericMessage() =
      runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        coEvery { repository.accept("event", "alice", any()) } throws
            MembershipRequestRepositoryException.ShiftClosed("shift0")
        vm.accept("alice")
        advanceUntilIdle()
        assertEquals(
            R.string.membership_requests_error_unknown,
            vm.uiState.value.decisionFailure?.target?.message,
        )
      }

  @Test
  fun cancelledDecision_doesNotBecomeAnErrorAndReleasesBusyState() =
      runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        coEvery { repository.accept("event", "alice", any()) } throws CancellationException()
        vm.accept("alice")
        advanceUntilIdle()
        assertEquals(items(requests), vm.uiState.value.requests)
        assertTrue(vm.uiState.value.processingRequestIds.isEmpty())
        assertNull(vm.uiState.value.decisionFailure)
        assertNull(vm.uiState.value.errorMsg)
      }

  @Test
  fun loadRequests_withMissingOrBlankProfiles_leavesTheNamesOut() =
      runTest(dispatcher) {
        coEvery { userRepository.getPublicProfile("alice") } returns null
        coEvery { userRepository.getPublicProfile("bob") } returns PublicProfile("bob", "  ")
        val vm = vm()
        advanceUntilIdle()
        assertEquals(requests, vm.uiState.value.requests.map { it.request })
        assertEquals(
            listOf(null, null),
            vm.uiState.value.requests.map { it.displayName },
        )
        assertNull(vm.uiState.value.errorMsg)
        assertFalse(vm.uiState.value.isLoading)
      }

  @Test
  fun loadRequests_onProfileError_keepsRequestsAndOtherNamesAndAllowsRetry() =
      runTest(dispatcher) {
        coEvery { userRepository.getPublicProfile("alice") } throws
            UserRepositoryException.PermissionDenied()
        val vm = vm()
        advanceUntilIdle()
        assertEquals(requests, vm.uiState.value.requests.map { it.request })
        assertEquals(
            listOf(null, "bob Smith"),
            vm.uiState.value.requests.map { it.displayName },
        )
        assertEquals(R.string.membership_requests_names_failed, vm.uiState.value.errorMsg)
        assertFalse(vm.uiState.value.isLoading)
        vm.accept("alice")
        advanceUntilIdle()
        assertEquals(MembershipRequestStatus.ACCEPTED, vm.uiState.value.requests[0].request.status)
        coEvery { userRepository.getPublicProfile("alice") } returns
            PublicProfile("alice", "Alice Smith")
        vm.loadRequests()
        advanceUntilIdle()
        assertEquals("Alice Smith", vm.uiState.value.requests[0].displayName)
        assertNull(vm.uiState.value.errorMsg)
        // Retry reads every name again, Bob's too, in case one changed.
        coVerify(exactly = 2) { userRepository.getPublicProfile("bob") }
      }

  @Test
  fun loadRequests_onProfileCancellation_stopsLoadingWithoutAnError() =
      runTest(dispatcher) {
        coEvery { userRepository.getPublicProfile("bob") } throws CancellationException()
        val vm = vm()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isLoading)
        assertNull(vm.uiState.value.errorMsg)
      }

  // â”€â”€ An event that has ended (#409) â”€â”€

  private val now = Instant.ofEpochSecond(10_000)

  /**
   * A view model over an event that ends at [endAt], read from a mocked event repository, and over
   * [requests].
   */
  private fun vmEndingAt(
      endAt: Instant?,
      requests: MembershipRequestRepository = repository,
  ): MembershipRequestVM {
    val events = mockk<EventRepository>()
    coEvery { events.getEvent("event") } answers
        {
          endAt?.let {
            Event(
                id = "event",
                organizerId = "organizer",
                title = "Festival",
                description = "",
                type = EventType.MUSIC,
                startAt = it.minusSeconds(3600),
                endAt = it,
                location = EventLocation("Lausanne"),
                createdAt = Instant.EPOCH,
            )
          }
        }
    return MembershipRequestVM("event", requests, userRepository, events, teamRepository) { now }
  }

  @Test
  fun accept_onceTheEventHasEnded_isIgnoredButRejectWorks() =
      runTest(dispatcher) {
        val vm = vmEndingAt(now)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.hasEnded)
        vm.accept("alice")
        vm.reject("bob")
        advanceUntilIdle()

        coVerify(exactly = 0) { repository.accept(any(), any(), any()) }
        coVerify(exactly = 1) { repository.reject("event", "bob", any()) }
        // Once the event has ended, a rejection cannot be undone, so it is not offered.
        assertNull(vm.uiState.value.justRejected)
      }

  @Test
  fun accept_whileTheEventIsRunning_acceptsTheRequest() =
      runTest(dispatcher) {
        val vm = vmEndingAt(now.plusSeconds(1))
        advanceUntilIdle()

        assertFalse(vm.uiState.value.hasEnded)
        vm.accept("alice")
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.accept("event", "alice", any()) }
      }

  /** An event that cannot be read is taken as running: the rules still guard its end. */
  @Test
  fun load_withAnUnreadableEvent_takesItAsRunning() =
      runTest(dispatcher) {
        val events = mockk<EventRepository>()
        coEvery { events.getEvent("event") } throws IllegalStateException("offline")
        val vm =
            MembershipRequestVM("event", repository, userRepository, events, teamRepository) { now }
        advanceUntilIdle()

        assertFalse(vm.uiState.value.hasEnded)
        assertEquals(items(requests), vm.uiState.value.requests)
      }

  @Test
  fun load_withAMissingEvent_takesItAsRunning() =
      runTest(dispatcher) {
        val vm = vmEndingAt(null)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.hasEnded)
      }

  // â”€â”€ The shifts each volunteer chose (#602) â”€â”€

  private val friday18 = slot("2026-07-03T18:00:00Z", hours = 2)
  private val saturday10 = slot("2026-07-04T10:00:00Z", hours = 4)

  @Test
  fun loadRequests_withShifts_showsTheirStretchesSortedByStart() =
      runTest(dispatcher) {
        // The request's availability is what was written from its shifts: no shift is read.
        val alice =
            request("alice")
                .copy(availability = listOf(saturday10, friday18), shiftIds = listOf("a", "b", "c"))
        listener.value = Result.success(listOf(alice))
        val vm = vm()
        advanceUntilIdle()

        val item = vm.uiState.value.requests.single()
        assertEquals(listOf(friday18, saturday10), item.shifts)
        // Saturday 10â€“14 joins two shifts: the count is of the shifts chosen, not the stretches.
        assertEquals(3, item.shiftCount)
        assertNull(vm.uiState.value.errorMsg)
      }

  @Test
  fun loadRequests_withAShiftListedTwice_countsItOnce() =
      runTest(dispatcher) {
        val alice =
            request("alice").copy(availability = listOf(friday18), shiftIds = listOf("a", "a"))
        listener.value = Result.success(listOf(alice))
        val vm = vm()
        advanceUntilIdle()

        assertEquals(1, vm.uiState.value.requests.single().shiftCount)
      }

  @Test
  fun loadRequests_withoutShifts_showsNoStretch() =
      runTest(dispatcher) {
        // Its availability is the whole event, as for an event without shifts: not a shift.
        val vm = vm()
        advanceUntilIdle()

        assertEquals(items(requests), vm.uiState.value.requests)
        assertTrue(vm.uiState.value.requests.all { it.shifts.isEmpty() && it.shiftCount == 0 })
      }

  // â”€â”€ Teams, filter and counts (#822) â”€â”€

  @Test
  fun load_namesTheTeamOfEachRequest() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR, DESK))
        listener.value = Result.success(listOf(request("alice"), request("bob", teamId = "desk")))
        val vm = vm()
        advanceUntilIdle()

        assertEquals(listOf("Bar", "Welcome desk"), vm.uiState.value.requests.map { it.teamName })
        assertEquals(
            listOf(RequestTeam("bar", "Bar"), RequestTeam("desk", "Welcome desk")),
            vm.uiState.value.teams,
        )
      }

  @Test
  fun teams_createdOrRenamedAfterTheLoad_nameTheirRequests() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        listener.value = Result.success(listOf(request("alice"), request("bob", teamId = "desk")))
        val vm = vm()
        advanceUntilIdle()
        assertEquals(listOf("Bar", null), vm.uiState.value.requests.map { it.teamName })

        teamsListener.value = Result.success(listOf(BAR.copy(name = "Drinks"), DESK))
        advanceUntilIdle()

        assertEquals(
            listOf("Drinks", "Welcome desk"),
            vm.uiState.value.requests.map { it.teamName },
        )
        assertEquals(
            listOf(RequestTeam("bar", "Drinks"), RequestTeam("desk", "Welcome desk")),
            vm.uiState.value.teams,
        )
        verify(exactly = 1) { teamRepository.observeTeamsByEvent("event") }
      }

  @Test
  fun teams_failingOnce_areFollowedAgainWithTheNewValue() =
      runTest(dispatcher) {
        teamsListener.value = Result.failure(TeamRepositoryException.Unavailable())
        val vm = vm()
        runCurrent()
        assertEquals(items(requests), vm.uiState.value.requests)
        assertTrue(vm.uiState.value.teams.isEmpty())
        assertNull(vm.uiState.value.errorMsg)

        teamsListener.value = Result.success(listOf(BAR))
        advanceTimeBy(MembershipRequestVM.RETRY_DELAY_MILLIS + 1)

        assertEquals(listOf(RequestTeam("bar", "Bar")), vm.uiState.value.teams)
        assertEquals(listOf("Bar", "Bar"), vm.uiState.value.requests.map { it.teamName })
      }

  @Test
  fun teams_failingAfterTheLoad_keepTheTeamsShown() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        val vm = vm()
        advanceUntilIdle()

        teamsListener.value = Result.failure(TeamRepositoryException.Unavailable())
        runCurrent()

        assertEquals(listOf(RequestTeam("bar", "Bar")), vm.uiState.value.teams)
        assertEquals(listOf("Bar", "Bar"), vm.uiState.value.requests.map { it.teamName })
        teamsListener.value = Result.success(listOf(BAR))
      }

  @Test
  fun teams_withAccessDenied_leaveTheRequestsWithoutTheirTeam() =
      runTest(dispatcher) {
        teamsListener.value = Result.failure(TeamRepositoryException.PermissionDenied())
        val vm = vm()
        advanceUntilIdle()

        assertEquals(items(requests), vm.uiState.value.requests)
        assertTrue(vm.uiState.value.teams.isEmpty())
        assertNull(vm.uiState.value.errorMsg)
        verify(exactly = 1) { teamRepository.observeTeamsByEvent("event") }
      }

  @Test
  fun load_withATeamGone_leavesOutItsName() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(DESK))
        val vm = vm()
        advanceUntilIdle()

        assertEquals(listOf(null, null), vm.uiState.value.requests.map { it.teamName })
      }

  @Test
  fun selectTeam_showsOnlyItsRequestsInBothSections() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR, DESK))
        listener.value =
            Result.success(
                listOf(
                    request("alice"),
                    request("bob", teamId = "desk"),
                    request("carol", status = MembershipRequestStatus.ACCEPTED),
                    request("dan", teamId = "desk", status = MembershipRequestStatus.REJECTED),
                )
            )
        val vm = vm()
        advanceUntilIdle()

        vm.selectTeamFilter(RequestTeamFilter.Team("desk"))

        val state = vm.uiState.value
        assertEquals(RequestTeamFilter.Team("desk"), state.teamFilter)
        assertEquals(listOf("bob"), state.toReview.map { it.request.userId })
        assertEquals(listOf("dan"), state.decided.map { it.request.userId })
        vm.selectTeamFilter(RequestTeamFilter.All)
        assertEquals(listOf("alice", "bob"), vm.uiState.value.toReview.map { it.request.userId })
        assertEquals(listOf("carol", "dan"), vm.uiState.value.decided.map { it.request.userId })
      }

  @Test
  fun selectTeam_noTeam_showsOnlyTheRequestsOfNoTeamInBothSections() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        listener.value =
            Result.success(
                listOf(
                    request("alice"),
                    request("bob", teamId = null),
                    request("carol", status = MembershipRequestStatus.ACCEPTED),
                    request("dan", teamId = null, status = MembershipRequestStatus.REJECTED),
                )
            )
        val vm = vm()
        advanceUntilIdle()

        vm.selectTeamFilter(RequestTeamFilter.NoTeam)

        val state = vm.uiState.value
        assertTrue(state.hasRequestsOfNoTeam)
        assertEquals(listOf("bob"), state.toReview.map { it.request.userId })
        assertEquals(listOf("dan"), state.decided.map { it.request.userId })
      }

  @Test
  fun requests_whenNoneNamesNoTeamAnyMore_showEveryTeamAgain() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        listener.value = Result.success(listOf(request("alice"), request("bob", teamId = null)))
        val vm = vm()
        advanceUntilIdle()
        vm.selectTeamFilter(RequestTeamFilter.NoTeam)

        // Bob withdrew: every request has a team, so "No team" is no longer offered.
        listener.value = Result.success(listOf(request("alice")))
        advanceUntilIdle()

        assertFalse(vm.uiState.value.hasRequestsOfNoTeam)
        assertEquals(RequestTeamFilter.All, vm.uiState.value.teamFilter)
        assertEquals(listOf("alice"), vm.uiState.value.toReview.map { it.request.userId })
      }

  @Test
  fun requests_whileOneStillNamesNoTeam_keepTheNoTeamFilter() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        listener.value = Result.success(listOf(request("bob", teamId = null)))
        val vm = vm()
        advanceUntilIdle()
        vm.selectTeamFilter(RequestTeamFilter.NoTeam)

        listener.value = Result.success(listOf(request("alice"), request("bob", teamId = null)))
        advanceUntilIdle()

        assertEquals(RequestTeamFilter.NoTeam, vm.uiState.value.teamFilter)
        assertEquals(listOf("bob"), vm.uiState.value.toReview.map { it.request.userId })
      }

  @Test
  fun selectTeam_noTeam_withoutARequestOfNoTeam_isIgnored() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        listener.value = Result.success(listOf(request("alice")))
        val vm = vm()
        advanceUntilIdle()

        // As when the last request of no team went away while the menu was open.
        vm.selectTeamFilter(RequestTeamFilter.NoTeam)

        assertEquals(RequestTeamFilter.All, vm.uiState.value.teamFilter)
        assertEquals(listOf("alice"), vm.uiState.value.toReview.map { it.request.userId })
      }

  @Test
  fun teams_whileTheFilterIsNoTeam_keepIt() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR))
        listener.value = Result.success(listOf(request("bob", teamId = null)))
        val vm = vm()
        advanceUntilIdle()
        vm.selectTeamFilter(RequestTeamFilter.NoTeam)

        teamsListener.value = Result.success(listOf(BAR, DESK))
        advanceUntilIdle()

        assertEquals(RequestTeamFilter.NoTeam, vm.uiState.value.teamFilter)
      }

  @Test
  fun reviewCount_countsThePendingRequestsOfEveryTeam() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR, DESK))
        listener.value =
            Result.success(
                listOf(
                    request("alice"),
                    request("bob", teamId = "desk"),
                    request("carol", status = MembershipRequestStatus.ACCEPTED),
                )
            )
        val vm = vm()
        advanceUntilIdle()

        vm.selectTeamFilter(RequestTeamFilter.Team("bar"))

        assertEquals(2, vm.uiState.value.reviewCount)
      }

  @Test
  fun teams_whenThePickedTeamIsGone_showEveryTeamAgain() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR, DESK))
        val vm = vm()
        advanceUntilIdle()
        vm.selectTeamFilter(RequestTeamFilter.Team("desk"))

        teamsListener.value = Result.success(listOf(BAR))
        advanceUntilIdle()

        assertEquals(RequestTeamFilter.All, vm.uiState.value.teamFilter)
      }

  @Test
  fun teams_fromTheCacheWithoutThePickedTeam_keepItUntilTheBackendAnswers() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR, DESK))
        listener.value = Result.success(listOf(request("alice"), request("bob", teamId = "desk")))
        val vm = vm()
        advanceUntilIdle()
        vm.selectTeamFilter(RequestTeamFilter.Team("desk"))

        // As after the app was in the background: the cache does not list the team yet.
        teamsFromCache = true
        teamsListener.value = Result.success(listOf(BAR))
        advanceUntilIdle()
        assertEquals(RequestTeamFilter.Team("desk"), vm.uiState.value.teamFilter)

        teamsFromCache = false
        teamsListener.value = Result.success(listOf(BAR, DESK))
        advanceUntilIdle()
        assertEquals(RequestTeamFilter.Team("desk"), vm.uiState.value.teamFilter)
        assertEquals(listOf("bob"), vm.uiState.value.toReview.map { it.request.userId })
      }

  @Test
  fun teams_fromTheBackendWithoutThePickedTeam_showEveryTeamAgain() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR, DESK))
        val vm = vm()
        advanceUntilIdle()
        vm.selectTeamFilter(RequestTeamFilter.Team("desk"))
        teamsFromCache = true
        teamsListener.value = Result.success(listOf(BAR))
        advanceUntilIdle()

        // The backend confirms it is gone.
        teamsFromCache = false
        teamsListener.value =
            Result.success(listOf(BAR, BAR.copy(id = "kitchen", name = "Kitchen")))
        advanceUntilIdle()

        assertEquals(RequestTeamFilter.All, vm.uiState.value.teamFilter)
      }

  @Test
  fun load_keepsThePickedTeamWhileItExists() =
      runTest(dispatcher) {
        teamsListener.value = Result.success(listOf(BAR, DESK))
        val vm = vm()
        advanceUntilIdle()
        vm.selectTeamFilter(RequestTeamFilter.Team("desk"))

        vm.loadRequests()
        advanceUntilIdle()

        assertEquals(RequestTeamFilter.Team("desk"), vm.uiState.value.teamFilter)
      }

  private fun slot(startAt: String, hours: Long): AvailabilitySlot {
    val start = Instant.parse(startAt)
    return AvailabilitySlot(start, start.plusSeconds(hours * 3600))
  }

  /** A view model over an event still running, as the ended one is tested on its own. */
  private fun vm() =
      MembershipRequestVM("event", repository, userRepository, eventRepository, teamRepository)

  /** A view model like [vm], on a phone known to be offline. */
  private fun vmOffline() =
      MembershipRequestVM(
          "event",
          repository,
          userRepository,
          eventRepository,
          teamRepository,
          connectivity = Connectivity { true },
      )

  /** A view model over [requests], an in-memory repository, rather than the mocked one. */
  private fun vmWith(
      requests: FakeMembershipRequestRepository,
      connectivity: Connectivity = Connectivity.UNKNOWN,
  ) =
      MembershipRequestVM(
          "event",
          requests,
          userRepository,
          eventRepository,
          teamRepository,
          connectivity,
      )

  /** Stores [requests] for the event. */
  private fun FakeMembershipRequestRepository.with(vararg requests: MembershipRequest) = apply {
    requests.forEach { add("event", it) }
  }

  private fun items(requests: List<MembershipRequest>) = requests.map {
    MembershipRequestItemUIState(it, "${it.userId} Smith")
  }

  private fun rejected(uid: String, teamId: String = "bar") =
      request(uid, teamId, MembershipRequestStatus.REJECTED)

  private fun request(
      uid: String,
      teamId: String? = "bar",
      status: MembershipRequestStatus = MembershipRequestStatus.PENDING,
  ) =
      MembershipRequest(
          id = uid,
          userId = uid,
          teamId = teamId,
          status = status,
          availability = listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(3600))),
          createdAt = Instant.EPOCH,
      )

  private companion object {
    val BAR = team("bar", "Bar")
    val DESK = team("desk", "Welcome desk")

    fun team(id: String, name: String) =
        Team(
            id = id,
            eventId = "event",
            name = name,
            description = "",
            icon = "",
            createdAt = Instant.EPOCH,
        )
  }
}
