// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestore
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The cache is cleared only when a deleted account left it to clear and no write of any account can
 * be lost, after the phone kept its tombstones; otherwise every mark stays for a later launch.
 */
class FirestoreCacheCleanupTest {

  private val first = instance()
  private val second = instance()
  private var current = first
  private var cachedTombstones: suspend () -> Set<String> = { setOf(OTHER) }
  private var queuedWrites: (FirebaseFirestore) -> Boolean = { false }

  @Test
  fun run_withNoCleanupOwed_neverStartsTheCleanup() = runTest {
    val localData = FakeAccountLocalData()

    assertSame(first, cleanup(localData).run { current })

    verify(exactly = 0) { first.waitForPendingWrites() }
    verify(exactly = 0) { first.terminate() }
  }

  @Test
  fun run_whenSafe_keepsTheTombstonesThenClearsTheCache() = runTest {
    val localData = FakeAccountLocalData(cachesOwed = setOf(UID))

    val used = cleanup(localData).run { current }

    assertSame("the app gets a new instance", second, used)
    verify { first.terminate() }
    verify { first.clearPersistence() }
    assertEquals(setOf(OTHER), localData.knownDeleted())
    assertTrue("nothing is owed any more", localData.cachesToClear().isEmpty())
  }

  @Test
  fun run_again_afterACleanup_clearsNothingMore() = runTest {
    val localData = FakeAccountLocalData(cachesOwed = setOf(UID))
    val cleanup = cleanup(localData)
    cleanup.run { current }

    // The next launch: nothing is owed, so the new instance is left alone.
    assertSame(second, cleanup.run { current })

    verify(exactly = 0) { second.waitForPendingWrites() }
    verify(exactly = 0) { second.terminate() }
  }

  @Test
  fun run_withAnAccountSignedOutUnsynced_clearsNothing() = runTest {
    val localData = FakeAccountLocalData(cachesOwed = setOf(UID))
    localData.markUnsynced(OTHER)

    assertSame(first, cleanup(localData).run { current })

    verify(exactly = 0) { first.terminate() }
    assertEquals(setOf(UID), localData.cachesToClear())
  }

  @Test
  fun run_whileAWriteIsStillPending_clearsNothing() = runTest {
    every { first.waitForPendingWrites() } returns TaskCompletionSource<Void>().task
    val localData = FakeAccountLocalData(cachesOwed = setOf(UID))

    assertSame(first, cleanup(localData).run { current })

    verify(exactly = 0) { first.terminate() }
    assertEquals(setOf(UID), localData.cachesToClear())
  }

  @Test
  fun run_whenTheTombstonesCannotBeRead_clearsNothing() = runTest {
    cachedTombstones = { throw UserRepositoryException.Unknown(IllegalStateException("cache")) }
    val localData = FakeAccountLocalData(cachesOwed = setOf(UID))

    assertSame(first, cleanup(localData).run { current })

    verify(exactly = 0) { first.terminate() }
    assertEquals(setOf(UID), localData.cachesToClear())
  }

  @Test
  fun run_whenCancelled_rethrowsAndClearsNothing() {
    cachedTombstones = { throw CancellationException("launch cancelled") }
    val localData = FakeAccountLocalData(cachesOwed = setOf(UID))

    assertThrows(CancellationException::class.java) {
      runBlocking { cleanup(localData).run { current } }
    }

    verify(exactly = 0) { first.terminate() }
    assertEquals(setOf(UID), localData.cachesToClear())
  }

  @Test
  fun run_whenThePhoneWillNotKeepTheTombstones_clearsNothing() = runTest {
    val localData = FakeAccountLocalData(cachesOwed = setOf(UID))
    localData.remembersDeleted = false

    assertSame(first, cleanup(localData).run { current })

    verify(exactly = 0) { first.terminate() }
    assertEquals(setOf(UID), localData.cachesToClear())
  }

  @Test
  fun run_whenTheCacheCannotBeCleared_keepsTheCleanupOwed() = runTest {
    every { first.clearPersistence() } returns Tasks.forException(IllegalStateException("busy"))
    val localData = FakeAccountLocalData(cachesOwed = setOf(UID))

    // Terminated all the same, so the app still gets a new instance.
    assertSame(second, cleanup(localData).run { current })

    assertEquals(setOf(UID), localData.cachesToClear())
  }

  @Test
  fun run_withAWriteOfAnotherAccountQueued_clearsNothing() = runTest {
    // An account signed out with a write queued, and no unsynced mark to tell (#999 review).
    queuedWrites = { it === first }
    val localData = FakeAccountLocalData(cachesOwed = setOf(UID))

    // Terminated by then, so the app gets a new instance, over the cache as it was.
    assertSame(second, cleanup(localData).run { current })

    verify(exactly = 0) { first.clearPersistence() }
    assertEquals(setOf(UID), localData.cachesToClear())
  }

  @Test
  fun run_whenTheQueueCannotBeRead_clearsNothing() = runTest {
    queuedWrites = { throw IllegalStateException("Firestore's cache is not at firestore.x") }
    val localData = FakeAccountLocalData(cachesOwed = setOf(UID))

    assertSame(second, cleanup(localData).run { current })

    verify(exactly = 0) { first.clearPersistence() }
    assertEquals(setOf(UID), localData.cachesToClear())
  }

  @Test
  fun run_cancelledOnceTerminated_stillClearsTheCache() = runTest {
    val terminated = TaskCompletionSource<Void>()
    every { first.terminate() } returns terminated.task
    val localData = FakeAccountLocalData(cachesOwed = setOf(UID))

    val launch = launch { cleanup(localData).run { current } }
    testScheduler.advanceUntilIdle()
    launch.cancel()
    terminated.setResult(null)
    launch.join()

    assertTrue(launch.isCancelled)
    verify { first.clearPersistence() }
    assertTrue("the clearing finished, so nothing is owed", localData.cachesToClear().isEmpty())
  }

  @Test
  fun run_whenThePhoneWillNotForgetTheCleanup_stillGivesTheNewInstance() = runTest {
    val localData = FakeAccountLocalData(cachesOwed = setOf(UID))
    localData.forgetsCaches = false

    assertSame(second, cleanup(localData).run { current })

    verify { first.clearPersistence() }
    assertEquals("cleared again at a later launch", setOf(UID), localData.cachesToClear())
  }

  private fun cleanup(localData: AccountLocalData) =
      FirestoreCacheCleanup(
          localData,
          { cachedTombstones() },
          { queuedWrites(it) },
          timeoutMillis = 1_000L,
      )

  /** An instance whose tasks all succeed, and whose termination makes [second] the current one. */
  private fun instance(): FirebaseFirestore =
      mockk(relaxed = true) {
        every { waitForPendingWrites() } returns Tasks.forResult(null)
        every { terminate() } answers
            {
              current = second
              Tasks.forResult(null)
            }
        every { clearPersistence() } returns Tasks.forResult(null)
      }

  private companion object {
    const val UID = "uid-1"
    const val OTHER = "uid-2"
  }
}
