// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.sync

import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SyncTrackerTest {

  private val syncTimes = FakeSyncTimeRepository()
  private var now: Instant = START

  private fun tracker(repository: SyncTimeRepository = syncTimes) =
      SyncTracker(repository, USER, SCOPE) { now }

  private suspend fun stored(): Instant? = syncTimes.lastSynced(USER, SCOPE).first()

  private fun later(minutes: Long) {
    now = now.plus(Duration.ofMinutes(minutes))
  }

  @Test
  fun onRead_fromTheServer_marksEachRead() = runTest {
    val tracker = tracker()

    tracker.onRead(fromCache = false)
    assertEquals(START, stored())

    later(5)
    tracker.onRead(fromCache = false)
    assertEquals(now, stored())
  }

  @Test
  fun onRead_fromTheCacheBeforeAnySync_marksNothing() = runTest {
    tracker().onRead(fromCache = true)

    assertNull(stored())
  }

  @Test
  fun onRead_fromTheCacheBeforeAnySync_keepsAnEarlierTime() = runTest {
    val earlier = START.minus(Duration.ofDays(1))
    syncTimes.markSynced(USER, SCOPE, earlier)

    tracker().onRead(fromCache = true)

    assertEquals(earlier, stored())
  }

  @Test
  fun onRead_fromTheCacheAfterASync_marksWhenTheConnectionWasLost() = runTest {
    val tracker = tracker()
    tracker.onRead(fromCache = false)
    later(30)
    val lostAt = now

    tracker.onRead(fromCache = true)
    later(10)
    tracker.onRead(fromCache = true)

    assertEquals(lostAt, stored())
  }

  @Test
  fun onRead_backOnline_marksAgain() = runTest {
    val tracker = tracker()
    tracker.onRead(fromCache = false)
    tracker.onRead(fromCache = true)
    later(15)

    tracker.onRead(fromCache = false)

    assertEquals(now, stored())
  }

  @Test
  fun onRead_whenTheTimeCannotBeSaved_goesOn() = runTest {
    val tracker = tracker(Failing(saving = IOException("disk full")))

    tracker.onRead(fromCache = false)
    tracker.onRead(fromCache = true)

    assertEquals("the screen still follows the time", listOf(null), timesFollowed(tracker))
  }

  @Test
  fun onRead_whenCancelled_staysCancelled() {
    val tracker = tracker(Failing(saving = CancellationException("left the screen")))

    assertThrows(CancellationException::class.java) {
      runBlocking { tracker.onRead(fromCache = false) }
    }
  }

  @Test
  fun followLastSynced_passesTheStoredTime_thenEachMove() = runTest {
    val tracker = tracker()
    val times = mutableListOf<Instant?>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      tracker.followLastSynced { times += it }
    }

    tracker.onRead(fromCache = false)
    later(5)
    tracker.onRead(fromCache = false)

    assertEquals(listOf(null, START, now), times)
  }

  @Test
  fun followLastSynced_whenTheTimeCannotBeRead_passesNull() = runTest {
    val tracker = tracker(Failing(reading = IllegalStateException("unreadable")))

    assertEquals(listOf(null), timesFollowed(tracker))
  }

  @Test
  fun followLastSynced_whenCancelled_staysCancelled() {
    val tracker = tracker(Failing(reading = CancellationException("left the screen")))

    assertThrows(CancellationException::class.java) { runBlocking { tracker.followLastSynced {} } }
  }

  /** The times [tracker] passes to a follower, from a store whose times never move. */
  private suspend fun timesFollowed(tracker: SyncTracker): List<Instant?> =
      mutableListOf<Instant?>().also { times -> tracker.followLastSynced { times += it } }

  /** A store whose reads fail with [reading] and whose writes fail with [saving], when given. */
  private class Failing(
      private val reading: Throwable? = null,
      private val saving: Throwable? = null,
  ) : SyncTimeRepository {
    override fun lastSynced(userId: String, scope: SyncScope): Flow<Instant?> = flow {
      reading?.let { throw it }
      emit(null)
    }

    override suspend fun markSynced(userId: String, scope: SyncScope, at: Instant) {
      saving?.let { throw it }
    }

    override suspend fun forget(userId: String) = Unit
  }

  private companion object {
    const val USER = "ann"
    val SCOPE = SyncScope.Event("event-1")
    val START: Instant = Instant.parse("2027-06-20T09:12:00Z")
  }
}
