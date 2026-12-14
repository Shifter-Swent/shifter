// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Fable 5.1 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.location

import com.swent.shifter.model.location.LiveLocationSharingState.NO_LOCATION_ACCESS
import com.swent.shifter.model.location.LiveLocationSharingState.OFF
import com.swent.shifter.model.location.LiveLocationSharingState.REFUSED
import com.swent.shifter.model.location.LiveLocationSharingState.SHARED
import com.swent.shifter.model.location.LiveLocationSharingState.WAITING
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.toKotlinDuration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [LiveLocationPublisher] against the fake provider and the fake repository, with an unconfined
 * dispatcher so a position emitted after the session started reaches it right away.
 *
 * The clock is moved by hand ([elapse]), so the interval between two writes is decided by the test
 * and not by how long it takes to run. [measure] gives a position measured at that same clock, as a
 * device that answers with the fix it has just made.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveLocationPublisherTest {

  private val provider = FakeLocationProvider()
  private val repository = FakeLiveLocationRepository(currentUserId = VOLUNTEER)
  private var clock = START
  private val publisher = LiveLocationPublisher(provider, repository, now = { clock })

  @Test
  fun publish_withTheConsentOn_sharesThePositionItReads() =
      runTest(UnconfinedTestDispatcher()) {
        startSession()

        measure(GENEVA)

        assertEquals(listOf(LiveLocation(VOLUNTEER, GENEVA, START)), shared())
      }

  @Test
  fun publish_withTheConsentOff_sharesNothingAndTakesOutWhatWasStored() =
      runTest(UnconfinedTestDispatcher()) {
        // Shared by an earlier session, then the consent turned off with none running: from the
        // settings with this screen closed, from another device, or with the app killed before the
        // removal went out. Nothing but this start would take it out.
        repository.shareLocation(EVENT, TEAM, GENEVA, START)

        startSession(MutableStateFlow(false))

        measure(GENEVA)

        assertEquals(emptyList<LiveLocation>(), shared())
        // And the GPS is not even read while the consent is off.
        assertEquals(0, provider.activeCollectors)
      }

  /**
   * The same start with nothing stored: an idempotent removal, so it costs nothing and is quiet.
   */
  @Test
  fun publish_withTheConsentOffAndNothingStored_startsWithoutFailing() =
      runTest(UnconfinedTestDispatcher()) {
        val session = startSession(MutableStateFlow(false))

        assertEquals(emptyList<LiveLocation>(), shared())
        assertTrue("Expected the session to still be running", session.isActive)
      }

  @Test
  fun publish_whenTheConsentIsRevoked_stopsTheGpsAndTakesThePositionOut() =
      runTest(UnconfinedTestDispatcher()) {
        val sharing = MutableStateFlow(true)
        startSession(sharing)
        measure(GENEVA)

        sharing.value = false

        assertEquals(emptyList<LiveLocation>(), shared())
        assertEquals(0, provider.activeCollectors)
      }

  @Test
  fun publish_whenConsentIsReenabled_resumesSharing() =
      runTest(UnconfinedTestDispatcher()) {
        val sharing = MutableStateFlow(false)
        startSession(sharing)

        // Off at the start: the GPS is not even read.
        measure(GENEVA)
        assertEquals(emptyList<LiveLocation>(), shared())

        sharing.value = true
        measure(GENEVA)
        assertEquals(listOf(LiveLocation(VOLUNTEER, GENEVA, START)), shared())

        sharing.value = false
        assertEquals(emptyList<LiveLocation>(), shared())
        assertEquals(0, provider.activeCollectors)

        // On again: a volunteer who changes their mind twice is back on the map, and the gates
        // start over with it, so the first position of the new session needs no waiting.
        sharing.value = true
        elapse(MIN_INTERVAL_SECONDS)
        measure(DOWN_THE_STREET)

        val resumedAt = START.plusSeconds(MIN_INTERVAL_SECONDS)
        assertEquals(listOf(LiveLocation(VOLUNTEER, DOWN_THE_STREET, resumedAt)), shared())
      }

  @Test
  fun publish_whileTheLocationIsDenied_sharesNothingUntilItIsGrantedAgain() =
      runTest(UnconfinedTestDispatcher()) {
        provider.setStatus(LocationStatus.DENIED)
        startSession()

        measure(GENEVA)
        assertEquals(emptyList<LiveLocation>(), shared())

        // The provider resumes on its own once the permission is back, and so does the sharing.
        provider.setStatus(LocationStatus.GRANTED)
        measure(GENEVA)

        assertEquals(listOf(LiveLocation(VOLUNTEER, GENEVA, START)), shared())
      }

  @Test
  fun publish_withinThirtySeconds_skipsThePositionHoweverFarItMoved() =
      runTest(UnconfinedTestDispatcher()) {
        // Spelled out rather than read off MIN_INTERVAL, so moving the constant either way fails
        // here instead of moving this test with it.
        assertEquals(Duration.ofSeconds(30), LiveLocationPublisher.MIN_INTERVAL)
        startSession()
        measure(GENEVA)

        elapse(29)
        measure(LAUSANNE)
        assertEquals(listOf(LiveLocation(VOLUNTEER, GENEVA, START)), shared())

        // The thirtieth second is enough, so the bound is where it says it is.
        elapse(1)
        measure(LAUSANNE)
        assertEquals(listOf(LiveLocation(VOLUNTEER, LAUSANNE, START.plusSeconds(30))), shared())
      }

  @Test
  fun publish_afterTheIntervalWithoutMoving_skipsThePosition() =
      runTest(UnconfinedTestDispatcher()) {
        startSession()
        measure(GENEVA)

        // Six metres is below the threshold: a volunteer standing still costs no write until the
        // refresh falls due, so their position is left as it was.
        elapse(MIN_INTERVAL_SECONDS)
        measure(A_FEW_METRES_AWAY)

        assertEquals(listOf(LiveLocation(VOLUNTEER, GENEVA, START)), shared())
      }

  @Test
  fun publish_whenStandingStillPastTheRefresh_sharesThePositionAgain() =
      runTest(UnconfinedTestDispatcher()) {
        startSession()
        measure(GENEVA)

        // Still six metres, so the distance gate still refuses, but a volunteer who is there and
        // sharing must not look stale to their manager for want of having moved.
        elapse(REFRESH_SECONDS)
        measure(A_FEW_METRES_AWAY)

        val refreshedAt = START.plusSeconds(REFRESH_SECONDS)
        assertEquals(
            listOf(LiveLocation(VOLUNTEER, A_FEW_METRES_AWAY, refreshedAt)),
            shared(),
        )
      }

  @Test
  fun publish_afterTheIntervalAndAMove_sharesTheNewPosition() =
      runTest(UnconfinedTestDispatcher()) {
        startSession()
        measure(GENEVA)

        elapse(MIN_INTERVAL_SECONDS)
        measure(DOWN_THE_STREET)

        val sharedAt = START.plusSeconds(MIN_INTERVAL_SECONDS)
        assertEquals(listOf(LiveLocation(VOLUNTEER, DOWN_THE_STREET, sharedAt)), shared())
      }

  @Test
  fun publish_whenCancelled_stopsTheGpsAndSharesNothingMore() =
      runTest(UnconfinedTestDispatcher()) {
        val session = startSession()
        measure(GENEVA)

        session.cancel()

        assertEquals(0, provider.activeCollectors)
        // The position shared before stays: a session ending is not the volunteer withdrawing.
        elapse(MIN_INTERVAL_SECONDS)
        measure(DOWN_THE_STREET)
        assertEquals(listOf(LiveLocation(VOLUNTEER, GENEVA, START)), shared())
      }

  @Test
  fun publish_whenAWriteIsRefused_keepsThePositionAndGoesOn() =
      runTest(UnconfinedTestDispatcher()) {
        startSession()
        measure(GENEVA)

        // A refusal does not necessarily mean consent was revoked: an older measurement
        // can also be rejected. Never delete the stored position based on a refusal alone.
        repository.failure = LiveLocationRepositoryException.PermissionDenied()
        elapse(MIN_INTERVAL_SECONDS)
        measure(DOWN_THE_STREET)
        repository.failure = null

        assertEquals(listOf(LiveLocation(VOLUNTEER, GENEVA, START)), shared())

        // And the session is still running: the next position that passes the gates goes through.
        elapse(MIN_INTERVAL_SECONDS)
        measure(DOWN_THE_STREET)
        val sharedAt = START.plusSeconds(2 * MIN_INTERVAL_SECONDS)
        assertEquals(listOf(LiveLocation(VOLUNTEER, DOWN_THE_STREET, sharedAt)), shared())
      }

  @Test
  fun publish_whenTheFirstWriteFails_sharesTheNextPositionHoweverLittleItMoved() =
      runTest(UnconfinedTestDispatcher()) {
        // Nothing was ever stored, so the retry has no position to measure a move against:
        // waiting for one would leave the manager with no position at all.
        repository.failure = LiveLocationRepositoryException.Unavailable()
        startSession()
        measure(GENEVA)
        repository.failure = null

        assertEquals(emptyList<LiveLocation>(), shared())

        // Six metres, below the distance gate, and shared all the same.
        elapse(MIN_INTERVAL_SECONDS)
        measure(A_FEW_METRES_AWAY)

        val retriedAt = START.plusSeconds(MIN_INTERVAL_SECONDS)
        assertEquals(listOf(LiveLocation(VOLUNTEER, A_FEW_METRES_AWAY, retriedAt)), shared())
      }

  /**
   * The position carries the time the device measured it, and that is what is stored, so a fix the
   * provider answered from its cache does not look newer to the manager than it really is.
   */
  @Test
  fun publish_sharesThePositionWithTheTimeTheDeviceMeasuredIt() =
      runTest(UnconfinedTestDispatcher()) {
        startSession()

        // Measured twenty seconds before the app collected it, as a cached fix is.
        val measuredAt = clock.minusSeconds(20)
        provider.emit(accurate(GENEVA, measuredAt))

        assertEquals(listOf(LiveLocation(VOLUNTEER, GENEVA, measuredAt)), shared())
      }

  /**
   * The first position of an access that comes back goes out whatever came before, so that is where
   * an out-of-order measure would reach the backend and be refused. It is skipped instead, and the
   * session goes on sharing.
   */
  @Test
  fun publish_withAMeasureOlderThanTheOneShared_skipsItAndSharesTheNextOne() =
      runTest(UnconfinedTestDispatcher()) {
        startSession()
        measure(GENEVA)

        provider.setStatus(LocationStatus.LOCATION_OFF)
        provider.setStatus(LocationStatus.GRANTED)

        // Measured before the position already shared: the rules refuse such a write, and so does
        // the fake repository, so attempting it would report REFUSED below.
        provider.emit(accurate(DOWN_THE_STREET, clock.minusSeconds(60)))

        assertEquals(listOf(LiveLocation(VOLUNTEER, GENEVA, START)), shared())
        assertTrue("Expected the measure to be skipped, not written: $states", REFUSED !in states)

        // And the session still shares, a second later and well inside the interval: nothing has
        // been written since the access came back, so the next measure needs no waiting either.
        elapse(1)
        measure(DOWN_THE_STREET)

        val sharedAt = START.plusSeconds(1)
        assertEquals(listOf(LiveLocation(VOLUNTEER, DOWN_THE_STREET, sharedAt)), shared())
      }

  /**
   * A measure the gate skips is no attempt: the interval still counts from the last write, so the
   * next measure is not held back for another [LiveLocationPublisher.MIN_INTERVAL].
   */
  @Test
  fun publish_whenAMeasureIsSkipped_doesNotCountItAsAnAttempt() =
      runTest(UnconfinedTestDispatcher()) {
        startSession()
        measure(GENEVA)

        // Past the interval and far enough to be worth a write: only the measure's own time, older
        // than the position shared, holds this one back.
        elapse(MIN_INTERVAL_SECONDS)
        provider.emit(accurate(DOWN_THE_STREET, clock.minusSeconds(60)))
        assertEquals(listOf(LiveLocation(VOLUNTEER, GENEVA, START)), shared())

        // A second later: shared, because the interval counts from the write of GENEVA. Were the
        // measure skipped just now counted as an attempt, this would wait thirty seconds more.
        elapse(1)
        measure(DOWN_THE_STREET)

        val sharedAt = START.plusSeconds(MIN_INTERVAL_SECONDS + 1)
        assertEquals(listOf(LiveLocation(VOLUNTEER, DOWN_THE_STREET, sharedAt)), shared())
      }

  /**
   * What an out-of-order measure comes to when it is the first of a session: nothing shared yet
   * tells this session that it is older than the stored position, so it goes out and the rules
   * refuse it. That must cost the session nothing but this write.
   */
  @Test
  fun publish_whenTheFirstWriteOfASessionIsRefused_sharesTheNextPosition() =
      runTest(UnconfinedTestDispatcher()) {
        repository.failure = LiveLocationRepositoryException.PermissionDenied()
        startSession()
        measure(GENEVA)
        repository.failure = null

        assertEquals(emptyList<LiveLocation>(), shared())
        assertEquals(listOf(WAITING, REFUSED), states)

        // Neither the session nor the next measure is held back by the refusal.
        elapse(MIN_INTERVAL_SECONDS)
        measure(DOWN_THE_STREET)

        val sharedAt = START.plusSeconds(MIN_INTERVAL_SECONDS)
        assertEquals(listOf(LiveLocation(VOLUNTEER, DOWN_THE_STREET, sharedAt)), shared())
      }

  @Test
  fun publish_whenTakingThePositionOutFails_triesAgainUntilItIsOut() =
      runTest(UnconfinedTestDispatcher()) {
        val sharing = MutableStateFlow(true)
        // Caught, so a session that failed would be this test's answer rather than its crash.
        var thrown: Throwable? = null
        val session = backgroundScope.launch {
          thrown = runCatching { publisher.publish(EVENT, TEAM, sharing) {} }.exceptionOrNull()
        }
        measure(GENEVA)

        repository.failure = LiveLocationRepositoryException.Unavailable()
        sharing.value = false
        repository.failure = null

        // Still there, and the session still running: nobody else would retry the cleanup, so
        // failing it must neither end the session nor leave the volunteer on the map for good.
        assertEquals(listOf(LiveLocation(VOLUNTEER, GENEVA, START)), shared())
        assertTrue("Expected the session to survive the failure, got $thrown", session.isActive)

        advanceTimeBy(RETRY_DELAY + 1.milliseconds)

        assertEquals(emptyList<LiveLocation>(), shared())
        assertEquals(null, thrown)
      }

  @Test
  fun publish_whenTheConsentReturnsWhileTheRemovalFails_stopsRetryingAndSharesAgain() =
      runTest(UnconfinedTestDispatcher()) {
        val sharing = MutableStateFlow(true)
        startSession(sharing)
        measure(GENEVA)

        repository.failure = LiveLocationRepositoryException.Unavailable()
        sharing.value = false
        repository.failure = null
        // The first attempt failed, so the position is still there and a retry is pending: without
        // this the test would also pass with no retry ever scheduled.
        assertEquals(listOf(LiveLocation(VOLUNTEER, GENEVA, START)), shared())

        sharing.value = true

        // Sharing again replaces the position, so the retries have nothing left to do.
        elapse(MIN_INTERVAL_SECONDS)
        measure(DOWN_THE_STREET)
        val sharedAt = START.plusSeconds(MIN_INTERVAL_SECONDS)
        assertEquals(listOf(LiveLocation(VOLUNTEER, DOWN_THE_STREET, sharedAt)), shared())

        // A retry still pending would now take the position of a volunteer who consents again out.
        advanceTimeBy(RETRY_DELAY * 8)
        assertEquals(listOf(LiveLocation(VOLUNTEER, DOWN_THE_STREET, sharedAt)), shared())
      }

  @Test
  fun publish_whenCancelledWhileTheRemovalFails_stopsRetrying() =
      runTest(UnconfinedTestDispatcher()) {
        val sharing = MutableStateFlow(true)
        val session = startSession(sharing)
        measure(GENEVA)

        repository.failure = LiveLocationRepositoryException.Unavailable()
        sharing.value = false
        repository.failure = null
        // The first attempt failed, so a retry is pending while the session is cancelled.
        assertEquals(listOf(LiveLocation(VOLUNTEER, GENEVA, START)), shared())

        session.cancel()

        // The position stays, as it does after any cancellation: the next session replaces it, and
        // no retry outlives the session that started it.
        advanceTimeBy(RETRY_DELAY * 8)
        assertEquals(listOf(LiveLocation(VOLUNTEER, GENEVA, START)), shared())
      }

  /**
   * The repository bounds its own writes; this is the publisher's side of it. A write that never
   * answers must not keep the consent from being followed: the session has to cancel it and take
   * the position out all the same.
   */
  @Test
  fun publish_whenAWriteNeverAnswers_stillFollowsTheConsentOff() =
      runTest(UnconfinedTestDispatcher()) {
        val unanswering = UnansweringLiveLocationRepository()
        val publisher = LiveLocationPublisher(provider, unanswering, now = { clock })
        val sharing = MutableStateFlow(true)
        val session = backgroundScope.launch { publisher.publish(EVENT, TEAM, sharing) {} }

        measure(GENEVA)
        assertEquals(1, unanswering.writes)
        assertEquals(0, unanswering.removals)

        sharing.value = false

        // The pending write is cancelled and the removal goes out: the consent is followed even
        // though the write never answered.
        assertEquals(1, unanswering.removals)
        assertEquals(0, provider.activeCollectors)

        // And cancelling the session itself removes nothing more.
        session.cancel()
        assertEquals(1, unanswering.removals)
      }

  @Test
  fun publish_withTheConsentOff_reportsOff() =
      runTest(UnconfinedTestDispatcher()) {
        startSession(MutableStateFlow(false))

        assertEquals(listOf(OFF), states)
      }

  /**
   * Offline, the removal keeps failing and is tried again until the connection is back: the
   * volunteer must be told sharing is off at once, not once their position is out.
   */
  @Test
  fun publish_whenTheConsentIsRevokedOffline_reportsOffBeforeThePositionIsOut() =
      runTest(UnconfinedTestDispatcher()) {
        val sharing = MutableStateFlow(true)
        startSession(sharing)
        measure(GENEVA)

        repository.failure = LiveLocationRepositoryException.Unavailable()
        sharing.value = false

        assertEquals(listOf(WAITING, SHARED, OFF), states)
      }

  @Test
  fun publish_withTheConsentOn_reportsWaitingUntilTheBackendConfirmsAPosition() =
      runTest(UnconfinedTestDispatcher()) {
        startSession()
        assertEquals(listOf(WAITING), states)

        measure(GENEVA)

        assertEquals(listOf(WAITING, SHARED), states)
      }

  @Test
  fun publish_withoutLocationAccess_reportsItThenWaitsOnceItIsGranted() =
      runTest(UnconfinedTestDispatcher()) {
        provider.setStatus(LocationStatus.DENIED)
        startSession()
        assertEquals(listOf(NO_LOCATION_ACCESS), states)

        provider.setStatus(LocationStatus.GRANTED)
        assertEquals(listOf(NO_LOCATION_ACCESS, WAITING), states)

        measure(GENEVA)
        assertEquals(listOf(NO_LOCATION_ACCESS, WAITING, SHARED), states)
      }

  /**
   * The positions stop with the access, so only the status can tell: without it the volunteer would
   * be told their position is shared while the one their manager sees no longer moves.
   */
  @Test
  fun publish_whenTheAccessIsLostAfterSharing_reportsItInsteadOfShared() =
      runTest(UnconfinedTestDispatcher()) {
        startSession()
        measure(GENEVA)

        provider.setStatus(LocationStatus.LOCATION_OFF)
        assertEquals(listOf(WAITING, SHARED, NO_LOCATION_ACCESS), states)

        // Back, but nothing written since: the success from before says nothing of now.
        provider.setStatus(LocationStatus.GRANTED)
        assertEquals(listOf(WAITING, SHARED, NO_LOCATION_ACCESS, WAITING), states)
      }

  /**
   * Back from a lost access, the volunteer is shown as waiting: the next position must go out at
   * once, not when the interval since the write before the loss allows it.
   */
  @Test
  fun publish_whenTheAccessComesBack_sharesTheNextPositionAtOnce() =
      runTest(UnconfinedTestDispatcher()) {
        startSession()
        measure(GENEVA)
        provider.setStatus(LocationStatus.LOCATION_OFF)
        provider.setStatus(LocationStatus.GRANTED)

        // Past the minimum interval but not the refresh one, and not moved: a write the gates
        // would hold back if the attempt before the loss still counted.
        elapse(MIN_INTERVAL_SECONDS * 3)
        measure(GENEVA)

        val sharedAt = clock
        assertEquals(listOf(LiveLocation(VOLUNTEER, GENEVA, sharedAt)), shared())
        assertEquals(listOf(WAITING, SHARED, NO_LOCATION_ACCESS, WAITING, SHARED), states)

        // Only that one: the next position waits for the minimum interval again, however far.
        elapse(MIN_INTERVAL_SECONDS - 1)
        measure(LAUSANNE)
        assertEquals(listOf(LiveLocation(VOLUNTEER, GENEVA, sharedAt)), shared())
      }

  /**
   * A write that fails still counts as an attempt, so a backend that keeps refusing costs one write
   * per interval rather than one per position: the state it leaves is not "nothing reported".
   */
  @Test
  fun publish_whenWritesKeepBeingRefused_triesOncePerInterval() =
      runTest(UnconfinedTestDispatcher()) {
        assertTriesOncePerInterval(LiveLocationRepositoryException.PermissionDenied())
      }

  @Test
  fun publish_whenWritesKeepGoingUnconfirmed_triesOncePerInterval() =
      runTest(UnconfinedTestDispatcher()) {
        assertTriesOncePerInterval(LiveLocationRepositoryException.Unavailable())
      }

  /**
   * A write can take seconds to answer, offline. One that answers once the access is lost must not
   * report the position as shared: no new position comes without access, so nothing else would
   * correct it until the access changes again.
   */
  @Test
  fun publish_whenAWriteAnswersAfterTheAccessIsLost_stillReportsNoAccess() =
      runTest(UnconfinedTestDispatcher()) {
        val answer = CompletableDeferred<Unit>()
        startSessionAnsweringWhen(answer)
        measure(GENEVA)

        provider.setStatus(LocationStatus.DENIED)
        answer.complete(Unit)
        assertEquals(listOf(WAITING, NO_LOCATION_ACCESS), states)

        // Nor once the access is back: that write is from before.
        provider.setStatus(LocationStatus.GRANTED)
        assertEquals(listOf(WAITING, NO_LOCATION_ACCESS, WAITING), states)
      }

  /**
   * The access lost and back while a write is answering: that write started before the loss, so it
   * must not report the position as shared, though the access is granted again when it answers.
   * Only a write started since then does.
   */
  @Test
  fun publish_whenAWriteAnswersOnceTheAccessIsBack_waitsForANewWrite() =
      runTest(UnconfinedTestDispatcher()) {
        val answer = CompletableDeferred<Unit>()
        startSessionAnsweringWhen(answer)
        measure(GENEVA)

        provider.setStatus(LocationStatus.DENIED)
        provider.setStatus(LocationStatus.GRANTED)
        answer.complete(Unit)
        assertEquals(listOf(WAITING, NO_LOCATION_ACCESS, WAITING), states)

        measure(GENEVA)
        assertEquals(listOf(WAITING, NO_LOCATION_ACCESS, WAITING, SHARED), states)
      }

  @Test
  fun publish_whenAWriteIsRefusedOnce_reportsRefusedThenSharedOnTheNextPosition() =
      runTest(UnconfinedTestDispatcher()) {
        repository.failure = LiveLocationRepositoryException.PermissionDenied()
        startSession()
        measure(GENEVA)
        assertEquals(listOf(WAITING, REFUSED), states)

        repository.failure = null
        elapse(MIN_INTERVAL_SECONDS)
        measure(GENEVA)

        assertEquals(listOf(WAITING, REFUSED, SHARED), states)
      }

  /** A write not confirmed may still go out later, but the manager cannot be said to see it. */
  @Test
  fun publish_whenAWriteIsNotConfirmed_reportsWaitingThenSharedOnceOneIs() =
      runTest(UnconfinedTestDispatcher()) {
        repository.failure = LiveLocationRepositoryException.Unavailable()
        startSession()
        measure(GENEVA)
        assertEquals(listOf(WAITING), states)

        repository.failure = null
        elapse(MIN_INTERVAL_SECONDS)
        measure(GENEVA)

        assertEquals(listOf(WAITING, SHARED), states)
      }

  @Test
  fun publish_whenTheConsentIsRevoked_reportsOffAndNoLongerWatchesTheAccess() =
      runTest(UnconfinedTestDispatcher()) {
        val sharing = MutableStateFlow(true)
        startSession(sharing)
        measure(GENEVA)

        sharing.value = false
        // Off means the GPS is not used: losing access to it changes nothing for the volunteer.
        provider.setStatus(LocationStatus.DENIED)

        assertEquals(listOf(WAITING, SHARED, OFF), states)
      }

  /** Starts a session whose every write fails with [failure], and counts the writes it tries. */
  private suspend fun TestScope.assertTriesOncePerInterval(
      failure: LiveLocationRepositoryException
  ) {
    var attempts = 0
    val failing =
        object : LiveLocationRepository by repository {
          override suspend fun shareLocation(
              eventId: String,
              teamId: String,
              position: GeoPosition,
              measuredAt: Instant,
          ) {
            attempts++
            throw failure
          }
        }
    backgroundScope.launch {
      LiveLocationPublisher(provider, failing, now = { clock })
          .publish(EVENT, TEAM, MutableStateFlow(true), states::add)
    }

    measure(GENEVA)
    elapse(MIN_INTERVAL_SECONDS - 1)
    measure(LAUSANNE)

    assertEquals(1, attempts)
  }

  /** Every state the session reported, in order. */
  private val states = mutableListOf<LiveLocationSharingState>()

  /** Starts a session in the background and returns its job, so a test can cancel it. */
  private fun TestScope.startSession(
      sharing: MutableStateFlow<Boolean> = MutableStateFlow(true)
  ): Job = backgroundScope.launch { publisher.publish(EVENT, TEAM, sharing, states::add) }

  /** Starts a session whose writes only answer once [answer] completes, as a slow backend would. */
  private fun TestScope.startSessionAnsweringWhen(answer: CompletableDeferred<Unit>): Job {
    val slow =
        object : LiveLocationRepository by repository {
          override suspend fun shareLocation(
              eventId: String,
              teamId: String,
              position: GeoPosition,
              measuredAt: Instant,
          ) {
            answer.await()
            repository.shareLocation(eventId, teamId, position, measuredAt)
          }
        }
    return backgroundScope.launch {
      LiveLocationPublisher(provider, slow, now = { clock })
          .publish(EVENT, TEAM, MutableStateFlow(true), states::add)
    }
  }

  /** Moves the clock the publisher reads, as the time between two positions would. */
  private fun elapse(seconds: Long) {
    clock = clock.plusSeconds(seconds)
  }

  /**
   * Emits [position], measured at the clock's current time, as a device that gives a fix the moment
   * it measures it. A test about the measure's own time passes it instead.
   */
  private suspend fun measure(position: GeoPosition) = provider.emit(accurate(position, clock))

  private suspend fun shared(): List<LiveLocation> =
      repository.followTeamLocations(EVENT, TEAM).first().value

  private companion object {
    const val EVENT = "event-1"
    const val TEAM = "team-1"
    const val VOLUNTEER = "volunteer-1"
    val MIN_INTERVAL_SECONDS = LiveLocationPublisher.MIN_INTERVAL.seconds
    val RETRY_DELAY = LiveLocationPublisher.REMOVAL_RETRY_DELAY.toKotlinDuration()
    val REFRESH_SECONDS = LiveLocationPublisher.REFRESH_INTERVAL.seconds
    val START: Instant = Instant.parse("2026-11-02T09:00:00Z")
    val GENEVA = GeoPosition(46.2044, 6.1432)

    /** About 6 m north of [GENEVA], below [LiveLocationPublisher.MIN_DISTANCE_METERS]. */
    val A_FEW_METRES_AWAY = GeoPosition(46.20445, 6.1432)

    /** About 111 m north of [GENEVA], well above the threshold. */
    val DOWN_THE_STREET = GeoPosition(46.2054, 6.1432)
    val LAUSANNE = GeoPosition(46.5197, 6.6323)
  }
}
