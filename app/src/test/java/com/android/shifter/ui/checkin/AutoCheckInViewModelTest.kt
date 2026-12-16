// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.checkin

import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.checkin.CheckIn
import com.swent.shifter.model.checkin.CheckInEligibility
import com.swent.shifter.model.checkin.CheckInEligibility.Reason
import com.swent.shifter.model.checkin.CheckInMethod
import com.swent.shifter.model.checkin.CheckInRepository
import com.swent.shifter.model.checkin.CheckInRepositoryException
import com.swent.shifter.model.checkin.FakeCheckInRepository
import com.swent.shifter.model.checkin.checkInWindow
import com.swent.shifter.model.location.FakeLocationProvider
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.location.LocationStatus
import com.swent.shifter.model.location.accurate
import com.swent.shifter.model.mission.AssignedMissions
import com.swent.shifter.model.mission.FakeMissionRepository
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionLocation
import com.swent.shifter.model.mission.MissionRepository
import com.swent.shifter.model.mission.MissionRepositoryException
import com.swent.shifter.model.time.clockReading
import com.swent.shifter.utils.MainDispatcherRule
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutoCheckInViewModelTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  private val missions = FakeMissionRepository(clockReading { clock })
  private val checkIns = FakeCheckInRepository(currentUserId = USER)
  private val location = FakeLocationProvider()

  private var userId: String? = USER
  private var clock: Instant = NOW

  /** Only [NEAR] is eligible, whatever the mission and the time. */
  private var isEligible: (Mission, Instant, GeoPosition) -> Boolean = { _, _, at -> at == NEAR }

  /** Why a position [isEligible] rejects is not eligible. */
  private var ineligibleReason = Reason.TOO_FAR

  /** The instants [isEligible] was asked about, in order. */
  private val eligibleAt = mutableListOf<Instant>()

  private lateinit var viewModel: AutoCheckInViewModel
  private lateinit var screen: Job

  private val state
    get() = viewModel.uiState.value

  /** Opens the screen: the ViewModel only works while its state is collected. */
  private fun TestScope.open(
      repository: CheckInRepository = checkIns,
      missionRepository: MissionRepository = missions,
  ) {
    viewModel =
        AutoCheckInViewModel(
            missionRepository,
            repository,
            location,
            { userId },
            { mission, time, at ->
              eligibleAt += time
              if (isEligible(mission, time, at.position)) CheckInEligibility.Eligible
              else CheckInEligibility.Ineligible(ineligibleReason)
            },
            { clock },
        )
    screen =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
          viewModel.uiState.collect {}
        }
    runCurrent()
  }

  /** Whether the volunteer is checked in to [mission]. */
  private fun isCheckedIn(mission: Mission): Boolean =
      checkIns.checkIns.any { it.eventId == mission.eventId && it.missionId == mission.id }

  private suspend fun TestScope.moveTo(position: GeoPosition) {
    location.emit(accurate(position))
    runCurrent()
  }

  private suspend fun addMission(
      title: String = "Bar",
      eventId: String = EVENT,
      at: MissionLocation? = PLACE,
      endsIn: Duration = Duration.ofHours(1),
      startAt: Instant = NOW,
      assignees: List<String> = listOf(USER),
  ): Mission =
      missions
          .createMission(
              Mission(
                  eventId = eventId,
                  title = title,
                  description = "",
                  volunteersNeeded = 2,
                  startAt = startAt,
                  endAt = startAt + endsIn,
                  location = at,
                  assigneeIds = assignees,
                  createdAt = NOW,
              )
          )
          .value

  @Test
  fun eligiblePosition_checksIn() = runTest {
    val mission = addMission()
    open()

    moveTo(NEAR)

    val checkIn = checkIns.checkIns.single()
    assertEquals(
        listOf(EVENT, mission.id, USER),
        listOf(checkIn.eventId, checkIn.missionId, checkIn.userId),
    )
    assertEquals(CheckInMethod.SELF, checkIn.method)
    assertNull(state.whyNotCheckedIn(mission))
  }

  @Test
  fun eligiblePosition_recordsTheTimeItWasJudgedAt() = runTest {
    addMission()
    open()
    // The clock moves on once the position is judged, before the check-in is written.
    isEligible = { _, _, at -> (at == NEAR).also { clock = NOW + Duration.ofMinutes(5) } }

    moveTo(NEAR)

    assertEquals(NOW, checkIns.checkIns.single().occurredAt)
  }

  @Test
  fun severalEligiblePositions_checkInOnce() = runTest {
    addMission()
    val counting = CountsCalls(checkIns)
    open(counting)

    repeat(3) { moveTo(NEAR) }

    assertEquals(1, counting.calls)
  }

  @Test
  fun eachPosition_isCheckedAtItsOwnTime() = runTest {
    addMission()
    open()
    clock = NOW + Duration.ofMinutes(5)

    moveTo(FAR)

    assertEquals(listOf(clock), eligibleAt)
  }

  @Test
  fun ineligiblePosition_doesNotCheckIn() = runTest {
    addMission()
    open()

    moveTo(FAR)

    assertTrue(checkIns.checkIns.isEmpty())
  }

  @Test
  fun alreadyCheckedIn_skipsTheMission() = runTest {
    val mission = addMission()
    checkIns.add(CheckIn(EVENT, mission.id, USER, NOW, CheckInMethod.MANAGER, "manager"))
    val counting = CountsCalls(checkIns)
    open(counting)

    moveTo(NEAR)

    assertEquals(0, counting.calls)
  }

  @Test
  fun eligibleForTwoMissions_checksInToEach() = runTest {
    addMission("Bar")
    addMission("Stage", eventId = "other-event")
    open()

    moveTo(NEAR)

    assertEquals(setOf(EVENT, "other-event"), checkIns.checkIns.map { it.eventId }.toSet())
  }

  @Test
  fun missionWithoutLocationOrOver_isNotTried() = runTest {
    addMission("Anywhere", at = null)
    // Placed nowhere too: its address says where to go, not where the check-in zone is.
    addMission("Address only", at = MissionLocation("Bar tent"))
    // Ended a minute ago, after an hour: a mission always ends after it starts.
    addMission("Over", startAt = NOW - Duration.ofHours(1), endsIn = Duration.ofMinutes(59))
    isEligible = { _, _, _ -> true }
    open()

    moveTo(NEAR)

    assertTrue(checkIns.checkIns.isEmpty())
  }

  @Test
  fun missionAtTheEndOfItsWindow_isStillTried() = runTest {
    // Ending right now, after an hour.
    addMission(startAt = NOW - Duration.ofHours(1), endsIn = Duration.ofHours(1))
    open()

    moveTo(NEAR)

    assertEquals(1, checkIns.checkIns.size)
  }

  @Test
  fun positions_stopWhenTheLastWindowEnds() = runTest {
    val windowEnd = addMission(endsIn = Duration.ofMinutes(30)).checkInWindow().endInclusive
    open()
    assertEquals(1, location.activeCollectors)

    // The screen stays open and the assignments do not change: only the time passes.
    val untilTheEnd = Duration.between(clock, windowEnd).toMillis()
    clock = windowEnd.plusSeconds(1)
    advanceTimeBy(untilTheEnd + 2)

    assertEquals(0, location.activeCollectors)
  }

  /**
   * The position read for a mission whose window is over says nothing about where the volunteer is
   * when the next one is assigned, maybe hours later: only a new position may check them in.
   */
  @Test
  fun missionAssignedAfterThePositionsStopped_waitsForANewPosition() = runTest {
    val windowEnd = addMission("Bar", endsIn = Duration.ofMinutes(30)).checkInWindow().endInclusive
    // Bar is never eligible, so the position below checks in to nothing and stays the last one.
    isEligible = { mission, _, at -> mission.title == "Stage" && at == NEAR }
    open()
    moveTo(NEAR)
    clock = windowEnd.plusSeconds(1)
    advanceTimeBy(Duration.between(NOW, clock).toMillis() + 1)
    assertEquals(0, location.activeCollectors)

    val stage = addMission("Stage", eventId = "other-event")
    runCurrent()

    assertTrue(checkIns.checkIns.isEmpty())
    moveTo(NEAR)
    assertTrue(isCheckedIn(stage))
  }

  @Test
  fun missionClosedByHand_stopsThePositionsAndIsNotTried() = runTest {
    val mission = addMission()
    isEligible = { _, _, _ -> true }
    open()
    assertEquals(1, location.activeCollectors)

    missions.markCompleted(EVENT, mission.id)
    runCurrent()
    moveTo(NEAR)

    assertEquals(0, location.activeCollectors)
    assertTrue(checkIns.checkIns.isEmpty())
  }

  @Test
  fun notAllowed_isWhyAndDoesNotRetry() = runTest {
    val mission = addMission()
    open()
    checkIns.failure = CheckInRepositoryException.NotAllowed()

    moveTo(NEAR)
    checkIns.failure = null
    moveTo(NEAR)

    assertEquals(NotCheckedIn.REFUSED, state.whyNotCheckedIn(mission))
    assertTrue(checkIns.checkIns.isEmpty())
  }

  @Test
  fun offline_isWhyAndRetriesOnTheNextPosition() = runTest {
    val mission = addMission()
    open()
    checkIns.failure = CheckInRepositoryException.Unavailable()

    moveTo(NEAR)
    assertEquals(NotCheckedIn.OFFLINE, state.whyNotCheckedIn(mission))
    checkIns.failure = null
    moveTo(NEAR)

    assertEquals(1, checkIns.checkIns.size)
    assertNull(state.whyNotCheckedIn(mission))
  }

  @Test
  fun checkInThatNeverAnswers_showsOfflineAfterTheTimeout() = runTest {
    val mission = addMission()
    open(NeverAnswers(checkIns))

    moveTo(NEAR)
    assertNull(state.whyNotCheckedIn(mission))
    advanceTimeBy(AutoCheckInViewModel.CHECK_IN_TIMEOUT_MILLIS + 1)

    assertEquals(NotCheckedIn.OFFLINE, state.whyNotCheckedIn(mission))
  }

  @Test
  fun positionOutsideTheZone_isWhyTheMissionIsNotCheckedIn() = runTest {
    val mission = addMission()
    open()

    moveTo(FAR)

    assertEquals(NotCheckedIn.OUTSIDE_ZONE, state.whyNotCheckedIn(mission))
  }

  @Test
  fun positionInTheZone_clearsWhyAndChecksIn() = runTest {
    val mission = addMission()
    open()
    moveTo(FAR)

    moveTo(NEAR)

    assertNull(state.whyNotCheckedIn(mission))
    assertEquals(1, checkIns.checkIns.size)
  }

  @Test
  fun impreciseThenPrecise_clearsWhyAndChecksIn() = runTest {
    val mission = addMission()
    open()
    ineligibleReason = Reason.IMPRECISE_POSITION
    moveTo(FAR)
    assertEquals(NotCheckedIn.IMPRECISE_POSITION, state.whyNotCheckedIn(mission))

    moveTo(NEAR)

    assertNull(state.whyNotCheckedIn(mission))
    assertTrue(isCheckedIn(mission))
  }

  @Test
  fun impreciseThenPrecise_clearsWhyBeforeTheCheckInAnswers() = runTest {
    val mission = addMission()
    open(NeverAnswers(checkIns))
    ineligibleReason = Reason.IMPRECISE_POSITION
    moveTo(FAR)

    moveTo(NEAR)

    assertNull(state.whyNotCheckedIn(mission))
  }

  @Test
  fun impreciseThenOutsideTheZone_isOutsideTheZone() = runTest {
    val mission = addMission()
    open()
    ineligibleReason = Reason.IMPRECISE_POSITION
    moveTo(FAR)

    ineligibleReason = Reason.TOO_FAR
    moveTo(FAR)

    assertEquals(NotCheckedIn.OUTSIDE_ZONE, state.whyNotCheckedIn(mission))
  }

  @Test
  fun ineligibleForAnotherReason_isNotOutsideTheZone() = runTest {
    val mission = addMission()
    open()
    moveTo(FAR)

    ineligibleReason = Reason.TOO_EARLY
    moveTo(FAR)

    assertNull(state.whyNotCheckedIn(mission))
  }

  @Test
  fun refusal_isWhyOnlyThatMissionIsNotCheckedIn() = runTest {
    val refused = addMission(title = "Bar")
    val other = addMission(title = "Stage")
    open(RefusesMission(checkIns, refused.id))

    moveTo(NEAR)

    assertEquals(NotCheckedIn.REFUSED, state.whyNotCheckedIn(refused))
    assertNull(state.whyNotCheckedIn(other))
    assertEquals(listOf(other.id), checkIns.checkIns.map { it.missionId })
  }

  @Test
  fun offline_isWhyUntilTheRetrySucceeds() = runTest {
    val mission = addMission()
    open()
    checkIns.failure = CheckInRepositoryException.Unavailable()
    moveTo(NEAR)
    assertEquals(NotCheckedIn.OFFLINE, state.whyNotCheckedIn(mission))

    checkIns.failure = null
    moveTo(NEAR)

    assertNull(state.whyNotCheckedIn(mission))
  }

  @Test
  fun unexpectedFailure_isWhyTheMissionIsNotCheckedIn() = runTest {
    val mission = addMission()
    open()
    checkIns.failure = IllegalStateException("boom")

    moveTo(NEAR)

    assertEquals(NotCheckedIn.UNEXPECTED, state.whyNotCheckedIn(mission))
  }

  @Test
  fun checkedInByTheManager_clearsWhy() = runTest {
    val mission = addMission()
    open()
    moveTo(FAR)

    checkIns.add(CheckIn(EVENT, mission.id, USER, NOW, CheckInMethod.MANAGER, "manager"))
    runCurrent()

    assertNull(state.whyNotCheckedIn(mission))
  }

  @Test
  fun missionNoLongerOpen_dropsWhy() = runTest {
    val mission = addMission()
    open()
    moveTo(FAR)

    missions.updateAssignees(EVENT, mission.id, emptyList())
    runCurrent()

    assertNull(state.whyNotCheckedIn(mission))
  }

  @Test
  fun refusal_staysOnLaterPositions() = runTest {
    val mission = addMission()
    open()
    checkIns.failure = CheckInRepositoryException.NotAllowed()
    moveTo(NEAR)

    moveTo(FAR)

    assertEquals(NotCheckedIn.REFUSED, state.whyNotCheckedIn(mission))
  }

  @Test
  fun refusedThenCheckedInByTheManager_clearsWhy() = runTest {
    val mission = addMission()
    open()
    checkIns.failure = CheckInRepositoryException.NotAllowed()
    moveTo(NEAR)
    checkIns.failure = null

    checkIns.add(CheckIn(EVENT, mission.id, USER, NOW, CheckInMethod.MANAGER, "manager"))
    runCurrent()

    assertNull(state.whyNotCheckedIn(mission))
  }

  @Test
  fun offlineThenOutsideTheZone_isOutsideTheZone() = runTest {
    val mission = addMission()
    open()
    checkIns.failure = CheckInRepositoryException.Unavailable()
    moveTo(NEAR)
    checkIns.failure = null

    moveTo(FAR)

    assertEquals(NotCheckedIn.OUTSIDE_ZONE, state.whyNotCheckedIn(mission))
  }

  @Test
  fun retryInFlight_keepsOffline() = runTest {
    val mission = addMission()
    open(NeverAnswers(checkIns))
    moveTo(NEAR)
    advanceTimeBy(AutoCheckInViewModel.CHECK_IN_TIMEOUT_MILLIS + 1)

    moveTo(NEAR)
    advanceTimeBy(AutoCheckInViewModel.CHECK_IN_TIMEOUT_MILLIS / 2)

    assertEquals(NotCheckedIn.OFFLINE, state.whyNotCheckedIn(mission))
  }

  @Test
  fun failureAfterTheMissionLeft_isNotRecorded() = runTest {
    val mission = addMission()
    open(NeverAnswers(checkIns))
    moveTo(NEAR)

    missions.updateAssignees(EVENT, mission.id, emptyList())
    runCurrent()
    advanceTimeBy(AutoCheckInViewModel.CHECK_IN_TIMEOUT_MILLIS + 1)

    assertNull(state.whyNotCheckedIn(mission))
  }

  @Test
  fun timeoutAfterBeingCheckedIn_isNotRecorded() = runTest {
    val mission = addMission()
    open(NeverAnswers(checkIns))
    moveTo(NEAR)

    // The pending write shows in the check-ins, as Firestore does offline.
    checkIns.add(CheckIn(EVENT, mission.id, USER, NOW, CheckInMethod.SELF, USER))
    runCurrent()
    advanceTimeBy(AutoCheckInViewModel.CHECK_IN_TIMEOUT_MILLIS + 1)

    assertNull(state.whyNotCheckedIn(mission))
  }

  @Test
  fun locationTurnedOff_dropsOutsideTheZone() = runTest {
    val mission = addMission()
    open()
    moveTo(FAR)

    location.setStatus(LocationStatus.LOCATION_OFF)
    runCurrent()

    assertNull(state.whyNotCheckedIn(mission))
  }

  @Test
  fun offlineThenImprecise_isImprecise() = runTest {
    val mission = addMission()
    open(NeverAnswers(checkIns))
    moveTo(NEAR)
    advanceTimeBy(AutoCheckInViewModel.CHECK_IN_TIMEOUT_MILLIS + 1)
    assertEquals(NotCheckedIn.OFFLINE, state.whyNotCheckedIn(mission))

    ineligibleReason = Reason.IMPRECISE_POSITION
    moveTo(FAR)

    assertEquals(NotCheckedIn.IMPRECISE_POSITION, state.whyNotCheckedIn(mission))
  }

  @Test
  fun locationTurnedOff_dropsImprecisePosition() = runTest {
    val mission = addMission()
    open()
    ineligibleReason = Reason.IMPRECISE_POSITION
    moveTo(FAR)

    location.setStatus(LocationStatus.LOCATION_OFF)
    runCurrent()

    assertNull(state.whyNotCheckedIn(mission))
  }

  @Test
  fun missionsUpdateFailure_dropsTheReasons() = runTest {
    val mission = addMission()
    open()
    moveTo(FAR)

    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    // The reason recorded before is dropped; the pause gives its own (pausedOffline_* below).
    assertNull(state.notCheckedIn[MissionKey(mission.eventId, mission.id)])
  }

  @Test
  fun positionsWhileCheckingIn_areIgnored() = runTest {
    addMission()
    val slow = NeverAnswers(checkIns)
    open(slow)

    repeat(3) { moveTo(NEAR) }

    assertEquals(1, slow.calls)
  }

  @Test
  fun missionsLoadFailure_readsNoPosition() = runTest {
    addMission()
    missions.failure = MissionRepositoryException.Unavailable()

    open()

    assertEquals(0, location.activeCollectors)
  }

  @Test
  fun missionAssignedAfterOpening_isCheckedIn() = runTest {
    open()

    addMission()
    runCurrent()
    moveTo(NEAR)

    assertEquals(1, checkIns.checkIns.size)
  }

  @Test
  fun noMissionAtOpening_readsNoPositionUntilOneIsAssigned() = runTest {
    open()
    assertEquals(0, location.activeCollectors)

    addMission()
    runCurrent()

    assertEquals(1, location.activeCollectors)
  }

  @Test
  fun hasOpenMission_followsTheMissionsTheUserCanStillBeCheckedInTo() = runTest {
    addMission("Anywhere", at = null)
    open()
    assertFalse(state.hasOpenMission)

    val mission = addMission()
    runCurrent()
    assertTrue(state.hasOpenMission)

    missions.markCompleted(EVENT, mission.id)
    runCurrent()
    assertFalse(state.hasOpenMission)
  }

  @Test
  fun hasOpenMission_endsWithTheLastWindow() = runTest {
    val windowEnd = addMission(endsIn = Duration.ofMinutes(30)).checkInWindow().endInclusive
    open()
    assertTrue(state.hasOpenMission)

    clock = windowEnd.plusSeconds(1)
    advanceTimeBy(Duration.between(NOW, windowEnd).toMillis() + 2)

    assertFalse(state.hasOpenMission)
  }

  @Test
  fun hasOpenMission_staysThroughAPause() = runTest {
    addMission()
    open()

    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    assertEquals(CheckInPause.OFFLINE, state.paused)
    assertTrue(state.hasOpenMission)
  }

  @Test
  fun missionOfANewEventAlreadyCheckedIn_isNotTriedAgain() = runTest {
    val bar = addMission("Bar")
    val stage = addMission("Stage", eventId = "other-event", assignees = emptyList())
    checkIns.add(CheckIn("other-event", stage.id, USER, NOW, CheckInMethod.MANAGER, "manager"))
    val counting = CountsCalls(checkIns)
    open(counting)

    missions.updateAssignees("other-event", stage.id, listOf(USER))
    runCurrent()
    moveTo(NEAR)

    // Only Bar is tried: the check-ins of the new event were read before the position.
    assertEquals(1, counting.calls)
    assertTrue(isCheckedIn(bar))
  }

  @Test
  fun missionOfANewEvent_waitsForItsCheckIns() = runTest {
    val bar = addMission("Bar")
    val counting = CountsCalls(SilentEvent(checkIns, "other-event"))
    open(counting)

    addMission("Stage", eventId = "other-event")
    runCurrent()
    moveTo(NEAR)

    // Stage could already be checked in to: it is not tried before its check-ins are known.
    assertEquals(1, counting.calls)
    assertTrue(isCheckedIn(bar))
  }

  @Test
  fun positionBeforeTheCheckInsAreKnown_checksInWhenTheyArrive() = runTest {
    val mission = addMission()
    val late = LateCheckIns(checkIns)
    open(late)

    moveTo(NEAR)
    assertTrue(checkIns.checkIns.isEmpty())
    late.arrive()
    runCurrent()

    // Checked in without waiting for the next position.
    assertEquals(1, checkIns.checkIns.size)
    assertTrue(isCheckedIn(mission))
  }

  @Test
  fun missionRefusedThenAssignedAgain_isTriedAgain() = runTest {
    val mission = addMission()
    open()
    checkIns.failure = CheckInRepositoryException.NotAllowed()
    moveTo(NEAR)
    checkIns.failure = null

    // Unassigned by mistake, then assigned again by the manager.
    missions.updateAssignees(EVENT, mission.id, emptyList())
    runCurrent()
    missions.updateAssignees(EVENT, mission.id, listOf(USER))
    runCurrent()
    moveTo(NEAR)

    assertEquals(1, checkIns.checkIns.size)
    assertTrue(isCheckedIn(mission))
  }

  @Test
  fun missionUnassignedWhileOpen_isNotTried() = runTest {
    val mission = addMission()
    open()

    missions.updateAssignees(EVENT, mission.id, emptyList())
    runCurrent()
    moveTo(NEAR)

    assertTrue(checkIns.checkIns.isEmpty())
    assertEquals(0, location.activeCollectors)
  }

  @Test
  fun missionsUpdateFailure_stopsReadingPositions() = runTest {
    addMission()
    open()
    assertEquals(1, location.activeCollectors)

    // The listener closes while the screen is open, as Firestore does mid-session.
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    assertEquals(0, location.activeCollectors)
  }

  @Test
  fun missionsUpdateFailure_offline_pausesAsOffline() = runTest {
    addMission()
    open()
    assertNull(state.paused)

    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    assertEquals(CheckInPause.OFFLINE, state.paused)
  }

  @Test
  fun missionsUpdateFailure_ofAnotherKind_pausesAsStopped() = runTest {
    addMission()
    open()

    missions.failure = MissionRepositoryException.PermissionDenied()
    runCurrent()

    assertEquals(CheckInPause.STOPPED, state.paused)
  }

  @Test
  fun pausedOffline_isWhyAMissionWaits() = runTest {
    val mission = addMission()
    open()

    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    assertEquals(NotCheckedIn.WAITING_FOR_CONNECTION, state.whyNotCheckedIn(mission))
  }

  @Test
  fun pausedOffline_withTheLocationOff_givesNoReason() = runTest {
    val mission = addMission()
    open()
    location.setStatus(LocationStatus.LOCATION_OFF)

    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    assertNull(state.whyNotCheckedIn(mission))
  }

  @Test
  fun pausedStopped_givesNoReason() = runTest {
    val mission = addMission()
    open()

    missions.failure = MissionRepositoryException.PermissionDenied()
    runCurrent()

    assertNull(state.whyNotCheckedIn(mission))
  }

  @Test
  fun pausedOffline_keepsAReasonThatIsNotTheConnection() = runTest {
    val mission = addMission()
    open()
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    // Firestore answers the next try from its cache, while still offline.
    missions.fromCache = true
    missions.failure = null
    advanceTimeBy(AutoCheckInViewModel.RETRY_DELAY_MILLIS + 1)
    moveTo(FAR)

    assertEquals(CheckInPause.OFFLINE, state.paused)
    assertEquals(NotCheckedIn.OUTSIDE_ZONE, state.whyNotCheckedIn(mission))
  }

  @Test
  fun pausedOffline_keepsAnImprecisePosition() = runTest {
    val mission = addMission()
    open()
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    missions.fromCache = true
    missions.failure = null
    advanceTimeBy(AutoCheckInViewModel.RETRY_DELAY_MILLIS + 1)
    ineligibleReason = Reason.IMPRECISE_POSITION
    moveTo(FAR)

    assertEquals(CheckInPause.OFFLINE, state.paused)
    assertEquals(NotCheckedIn.IMPRECISE_POSITION, state.whyNotCheckedIn(mission))
  }

  @Test
  fun pausedOffline_tellsAFailedCheckInAsWaiting() = runTest {
    val mission = addMission()
    open()
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    missions.fromCache = true
    missions.failure = null
    advanceTimeBy(AutoCheckInViewModel.RETRY_DELAY_MILLIS + 1)
    checkIns.failure = CheckInRepositoryException.Unavailable()
    moveTo(NEAR)

    assertEquals(NotCheckedIn.WAITING_FOR_CONNECTION, state.whyNotCheckedIn(mission))
  }

  @Test
  fun backOnline_dropsTheWaitingReason() = runTest {
    val mission = addMission()
    open()
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    missions.failure = null
    advanceTimeBy(AutoCheckInViewModel.RETRY_DELAY_MILLIS + 1)
    moveTo(FAR)

    assertNull(state.paused)
    assertEquals(NotCheckedIn.OUTSIDE_ZONE, state.whyNotCheckedIn(mission))
  }

  @Test
  fun missionsBack_afterAFailure_resumeOnTheirOwnAndCheckInToAMissionAssignedMeanwhile() = runTest {
    open()
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    // Assigned while the listener is down, then Firestore is reachable again.
    missions.failure = null
    val mission = addMission()
    advanceTimeBy(AutoCheckInViewModel.RETRY_DELAY_MILLIS + 1)
    moveTo(NEAR)

    assertNull(state.paused)
    assertTrue(isCheckedIn(mission))
  }

  @Test
  fun missionsStillFailing_keepThePauseThroughTheTries() = runTest {
    addMission()
    open()
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    // Long enough for several tries on their own, which all fail.
    advanceTimeBy(5 * AutoCheckInViewModel.MAX_RETRY_DELAY_MILLIS)

    assertEquals(CheckInPause.OFFLINE, state.paused)
    assertEquals(0, location.activeCollectors)
  }

  @Test
  fun missionsStillFailing_areTriedLessOften_upToTheLongestWait() = runTest {
    val counting = CountsObservations(missions)
    open(missionRepository = counting)
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()
    val first = counting.observations

    // 5 s, 10 s, 20 s, 40 s, then 60 s: five tries in 135 s, one more after another 60 s.
    advanceTimeBy(135_000 + 1)
    assertEquals(first + 5, counting.observations)
    advanceTimeBy(AutoCheckInViewModel.MAX_RETRY_DELAY_MILLIS)

    assertEquals(first + 6, counting.observations)
  }

  @Test
  fun workingAgain_afterFailures_bringsTheWaitBackToTheFirstOne() = runTest {
    val counting = CountsObservations(missions)
    addMission()
    open(missionRepository = counting)
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()
    // Tries after 5 s and 10 s fail: the next wait would be 20 s.
    advanceTimeBy(15_000 + 1)
    missions.failure = null
    advanceTimeBy(20_000)
    moveTo(FAR)
    assertNull(state.paused)

    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()
    val failed = counting.observations
    advanceTimeBy(AutoCheckInViewModel.RETRY_DELAY_MILLIS + 1)

    assertEquals(failed + 1, counting.observations)
  }

  @Test
  fun missionsBack_withNoOpenMission_endThePause() = runTest {
    open()
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    missions.failure = null
    advanceTimeBy(AutoCheckInViewModel.RETRY_DELAY_MILLIS + 1)

    // No mission to check in to: no position is waited for.
    assertNull(state.paused)
  }

  @Test
  fun missionsBack_withTheLocationOff_endThePauseWithoutAPosition() = runTest {
    addMission()
    open()
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    location.setStatus(LocationStatus.LOCATION_OFF)
    missions.failure = null
    advanceTimeBy(AutoCheckInViewModel.RETRY_DELAY_MILLIS + 1)

    // No position can come: the location notice says why, not the pause.
    assertNull(state.paused)
  }

  @Test
  fun missionsBack_untilAPositionComes_keepThePause() = runTest {
    addMission()
    open()
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    missions.failure = null
    advanceTimeBy(AutoCheckInViewModel.RETRY_DELAY_MILLIS + 1)
    assertEquals(CheckInPause.OFFLINE, state.paused)

    moveTo(FAR)

    assertNull(state.paused)
  }

  @Test
  fun missionsFromTheCache_checkInButKeepTheOfflinePause_untilTheBackendConfirmsThem() = runTest {
    val mission = addMission()
    open()
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    // Firestore answers the next try from its cache, while still offline.
    missions.fromCache = true
    missions.failure = null
    advanceTimeBy(AutoCheckInViewModel.RETRY_DELAY_MILLIS + 1)
    moveTo(NEAR)
    assertTrue(isCheckedIn(mission))
    assertEquals(CheckInPause.OFFLINE, state.paused)

    // Back online, the same missions are confirmed by the backend.
    missions.fromCache = false
    runCurrent()

    assertNull(state.paused)
  }

  @Test
  fun newOpenMissionFromTheBackend_afterAnEmptyCache_keepsThePauseUntilAPositionComes() = runTest {
    val scripted = ScriptedAssignments(missions)
    val mission = addMission()
    open(missionRepository = scripted)
    assertEquals(CheckInPause.OFFLINE, state.paused)
    // The next try reads the cache, offline, which has no mission.
    advanceTimeBy(AutoCheckInViewModel.RETRY_DELAY_MILLIS + 1)
    assertEquals(CheckInPause.OFFLINE, state.paused)

    // The backend answers with a mission that is open: one snapshot, confirmed and with it.
    scripted.assigned.value = AssignedMissions(listOf(mission), fromCache = false)
    runCurrent()

    // Judged against the previous list of open missions, empty, the check-in would look working.
    assertEquals(CheckInPause.OFFLINE, state.paused)
    moveTo(FAR)
    assertNull(state.paused)
  }

  @Test
  fun retry_whileTheMissionsComeFromTheCache_followsThemAgainAtOnce() = runTest {
    val counting = CountsObservations(missions)
    addMission()
    open(missionRepository = counting)
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()
    // The next try follows the missions again, but only from the cache: still paused.
    missions.fromCache = true
    missions.failure = null
    advanceTimeBy(AutoCheckInViewModel.RETRY_DELAY_MILLIS + 1)
    assertEquals(CheckInPause.OFFLINE, state.paused)
    val following = counting.observations

    viewModel.retry()
    runCurrent()

    assertEquals(following + 1, counting.observations)
    assertEquals(CheckInPause.OFFLINE, state.paused)
    // Followed again, the backend confirming the missions ends the pause as before.
    missions.fromCache = false
    moveTo(FAR)
    assertNull(state.paused)
  }

  @Test
  fun checkInsStillFailing_keepThePause_andAreTriedLessOften() = runTest {
    val counting = CountsObservations(missions)
    addMission()
    open(missionRepository = counting)
    checkIns.listenerFailure = CheckInRepositoryException.Unavailable()
    runCurrent()
    val first = counting.observations

    // The missions are read at each try, but the check-ins still fail: 5 s, 10 s, 20 s, 40 s, then
    // 60 s, as when the missions fail.
    advanceTimeBy(135_000 + 1)

    assertEquals(first + 5, counting.observations)
    assertEquals(CheckInPause.OFFLINE, state.paused)
  }

  @Test
  fun positionsStillFailing_keepThePause_andAreTriedLessOften() = runTest {
    val counting = CountsObservations(missions)
    addMission()
    open(missionRepository = counting)
    location.positionsFailure = IllegalStateException("Play services refused the updates")
    runCurrent()
    val first = counting.observations

    advanceTimeBy(135_000 + 1)

    assertEquals(first + 5, counting.observations)
    assertEquals(CheckInPause.STOPPED, state.paused)
  }

  @Test
  fun retry_afterAFailure_followsTheMissionsAtOnceAndChecksIn() = runTest {
    addMission()
    open()
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    missions.failure = null
    viewModel.retry()
    runCurrent()
    moveTo(NEAR)

    assertNull(state.paused)
    assertEquals(1, checkIns.checkIns.size)
  }

  @Test
  fun retry_thatFails_bringsTheWaitBackToTheFirstOne() = runTest {
    val counting = CountsObservations(missions)
    addMission()
    open(missionRepository = counting)
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()
    // Tries after 5 s and 10 s fail: the next wait would be 20 s.
    advanceTimeBy(15_000 + 1)

    viewModel.retry()
    runCurrent()
    val retried = counting.observations
    advanceTimeBy(AutoCheckInViewModel.RETRY_DELAY_MILLIS + 1)

    assertEquals(retried + 1, counting.observations)
  }

  @Test
  fun retry_beforeAFailure_doesNotRestartAfterIt() = runTest {
    addMission()
    open()
    viewModel.retry()
    runCurrent()

    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    assertEquals(CheckInPause.OFFLINE, state.paused)
    assertEquals(0, location.activeCollectors)
  }

  @Test
  fun checkInsBack_afterAFailure_resumeOnTheirOwnAndCheckIn() = runTest {
    val mission = addMission()
    open()

    checkIns.listenerFailure = CheckInRepositoryException.Unavailable()
    runCurrent()
    assertEquals(CheckInPause.OFFLINE, state.paused)
    assertEquals(0, location.activeCollectors)

    checkIns.listenerFailure = null
    advanceTimeBy(AutoCheckInViewModel.RETRY_DELAY_MILLIS + 1)
    moveTo(NEAR)

    assertNull(state.paused)
    assertTrue(isCheckedIn(mission))
  }

  @Test
  fun positionsBack_afterAFailure_resumeOnTheirOwnAndCheckIn() = runTest {
    val mission = addMission()
    open()

    location.positionsFailure = IllegalStateException("Play services refused the updates")
    runCurrent()
    assertEquals(CheckInPause.STOPPED, state.paused)

    location.positionsFailure = null
    advanceTimeBy(AutoCheckInViewModel.RETRY_DELAY_MILLIS + 1)
    moveTo(NEAR)

    assertNull(state.paused)
    assertTrue(isCheckedIn(mission))
  }

  @Test
  fun notSignedIn_readsNoPosition() = runTest {
    addMission()
    userId = null

    open()

    assertEquals(0, location.activeCollectors)
  }

  @Test
  fun locationStatus_followsTheProvider() = runTest {
    open()
    location.deviceStatus = LocationStatus.DENIED

    viewModel.refreshLocation()
    runCurrent()

    assertEquals(LocationStatus.DENIED, state.locationStatus)
  }

  @Test
  fun leavingTheScreen_stopsThePositions() = runTest {
    addMission()
    open()
    assertEquals(1, location.activeCollectors)

    screen.cancel()
    advanceTimeBy(AutoCheckInViewModel.STOP_TIMEOUT_MILLIS + 1)

    assertEquals(0, location.activeCollectors)
  }

  @Test
  fun factory_checksInWhereTheEligibilityRuleSays() = runTest {
    // The factory reads the real clock: the mission is going on now.
    addMission(startAt = Instant.now())
    viewModel =
        AutoCheckInViewModel.factory(missions, checkIns, location, { userId })
            .create(AutoCheckInViewModel::class.java, CreationExtras.Empty)
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
    runCurrent()

    moveTo(FAR)
    assertTrue(checkIns.checkIns.isEmpty())
    moveTo(NEAR)

    assertEquals(1, checkIns.checkIns.size)
  }

  /** Delegates to [missions], counting how many times the missions are followed: one per try. */
  /**
   * Fails the first following of the assigned missions, as offline, then answers with [assigned],
   * which a test sets as a whole: the cache, then the backend's snapshot in one change.
   */
  private class ScriptedAssignments(missions: MissionRepository) : MissionRepository by missions {
    val assigned = MutableStateFlow(AssignedMissions(emptyList(), fromCache = true))
    private var failed = false

    override fun observeMissionsAssignedTo(userId: String): Flow<AssignedMissions> = flow {
      if (!failed) {
        failed = true
        throw MissionRepositoryException.Unavailable()
      }
      emitAll(assigned)
    }
  }

  private class CountsObservations(private val missions: MissionRepository) :
      MissionRepository by missions {
    /** How many times the assigned missions were followed. */
    var observations = 0

    override fun observeMissionsAssignedTo(userId: String): Flow<AssignedMissions> {
      observations++
      return missions.observeMissionsAssignedTo(userId)
    }
  }

  /** Delegates to [checkIns], counting the check-ins asked for. */
  private class CountsCalls(private val checkIns: CheckInRepository) :
      CheckInRepository by checkIns {
    /** How many check-ins were asked for. */
    var calls = 0

    override suspend fun checkIn(
        eventId: String,
        missionId: String,
        userId: String,
        method: CheckInMethod,
        occurredAt: Instant,
        volunteerName: String?,
    ) {
      calls++
      checkIns.checkIn(eventId, missionId, userId, method, occurredAt, volunteerName)
    }
  }

  /** Delegates to [checkIns], except that the check-in to [missionId] is refused. */
  private class RefusesMission(checkIns: CheckInRepository, private val missionId: String) :
      CheckInRepository by checkIns {
    private val delegate = checkIns

    override suspend fun checkIn(
        eventId: String,
        missionId: String,
        userId: String,
        method: CheckInMethod,
        occurredAt: Instant,
        volunteerName: String?,
    ) {
      if (missionId == this.missionId) throw CheckInRepositoryException.NotAllowed()
      delegate.checkIn(eventId, missionId, userId, method, occurredAt, volunteerName)
    }
  }

  /** Delegates to [checkIns], except that the check-ins of [eventId] are never emitted. */
  private class SilentEvent(checkIns: CheckInRepository, private val eventId: String) :
      CheckInRepository by checkIns {
    private val delegate = checkIns

    override fun observeMyCheckIns(eventId: String, userId: String): Flow<List<CheckIn>> =
        if (eventId == this.eventId) flow { awaitCancellation() }
        else delegate.observeMyCheckIns(eventId, userId)
  }

  /** Delegates to [checkIns], except that no check-ins are emitted before [arrive] is called. */
  private class LateCheckIns(checkIns: CheckInRepository) : CheckInRepository by checkIns {
    private val delegate = checkIns
    private val arrived = CompletableDeferred<Unit>()

    /** Lets the check-ins through, as when Firestore answers. */
    fun arrive() = arrived.complete(Unit)

    override fun observeMyCheckIns(eventId: String, userId: String): Flow<List<CheckIn>> = flow {
      arrived.await()
      emitAll(delegate.observeMyCheckIns(eventId, userId))
    }
  }

  /** Delegates to [checkIns], except that a check-in never answers, like an offline write. */
  private class NeverAnswers(checkIns: CheckInRepository) : CheckInRepository by checkIns {
    /** How many check-ins were asked for. */
    var calls = 0

    override suspend fun checkIn(
        eventId: String,
        missionId: String,
        userId: String,
        method: CheckInMethod,
        occurredAt: Instant,
        volunteerName: String?,
    ): Unit {
      calls++
      awaitCancellation()
    }
  }

  private companion object {
    const val USER = "volunteer"
    const val EVENT = "event"
    val NOW: Instant = Instant.parse("2027-06-20T18:02:00Z")
    val PLACE = MissionLocation("Bar tent", GeoPosition(46.52, 6.57))
    val NEAR = GeoPosition(46.52, 6.57)
    val FAR = GeoPosition(46.0, 6.0)
  }
}
