// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.sync

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Covers [DataStoreSyncTimeRepository] on a real DataStore, kept in a temporary file. */
class DataStoreSyncTimeRepositoryTest {

  @get:Rule val folder = TemporaryFolder()

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val dataStore by lazy {
    PreferenceDataStoreFactory.create(scope = scope) {
      File(folder.root, "sync_times.preferences_pb")
    }
  }

  private val repository by lazy { DataStoreSyncTimeRepository(dataStore) }

  @After
  fun tearDown() {
    scope.cancel()
  }

  @Test
  fun lastSynced_neverSynced_isNull() = runTest {
    assertNull(repository.lastSynced(ALICE, EVENT).first())
  }

  @Test
  fun lastSynced_afterMarkSynced_isThatTime() = runTest {
    repository.markSynced(ALICE, EVENT, NOON)

    assertEquals(NOON, repository.lastSynced(ALICE, EVENT).first())
  }

  @Test
  fun markSynced_withALaterTime_movesIt() = runTest {
    repository.markSynced(ALICE, EVENT, NOON)
    repository.markSynced(ALICE, EVENT, NOON.plusSeconds(60))

    assertEquals(NOON.plusSeconds(60), repository.lastSynced(ALICE, EVENT).first())
  }

  /** After the phone's clock is set back, the next sync shows its real time, not a future one. */
  @Test
  fun markSynced_withAnEarlierTime_replacesIt() = runTest {
    repository.markSynced(ALICE, EVENT, NOON)
    repository.markSynced(ALICE, EVENT, NOON.minusSeconds(60))

    assertEquals(NOON.minusSeconds(60), repository.lastSynced(ALICE, EVENT).first())
  }

  /** The times outlive the app: a store reopened on the same file reads what was stored. */
  @Test
  fun lastSynced_afterTheStoreIsReopened_readsTheStoredTime() = runTest {
    repository.markSynced(ALICE, EVENT, NOON)
    // Two open stores on one file would throw: the first is closed before the second opens.
    scope.coroutineContext.job.cancelAndJoin()

    val reopenedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    try {
      val reopened =
          PreferenceDataStoreFactory.create(scope = reopenedScope) {
            File(folder.root, "sync_times.preferences_pb")
          }

      assertEquals(NOON, DataStoreSyncTimeRepository(reopened).lastSynced(ALICE, EVENT).first())
    } finally {
      reopenedScope.cancel()
    }
  }

  /** The screens follow the time: a move must reach a running collector. */
  @Test
  fun lastSynced_afterMarkSynced_emitsTheNewTime() = runTest {
    val values = Channel<Instant?>(Channel.UNLIMITED)
    backgroundScope.launch { repository.lastSynced(ALICE, EVENT).collect { values.send(it) } }
    assertNull(values.receive())

    repository.markSynced(ALICE, EVENT, NOON)

    assertEquals(NOON, values.receive())
  }

  @Test
  fun markSynced_keepsTheTimesOfTwoUsersApart() = runTest {
    repository.markSynced(ALICE, EVENT, NOON)

    assertNull(repository.lastSynced(BOB, EVENT).first())
  }

  @Test
  fun markSynced_keepsTheTimesOfEachScopeApart() = runTest {
    val scopes = listOf(EVENT, SyncScope.Event("event-2"), SyncScope.MyEvents)

    scopes.forEachIndexed { index, scope ->
      repository.markSynced(ALICE, scope, NOON.plusSeconds(index.toLong()))
    }

    scopes.forEachIndexed { index, scope ->
      assertEquals(NOON.plusSeconds(index.toLong()), repository.lastSynced(ALICE, scope).first())
    }
  }

  /** Ids are joined into one key: a separator inside an id must not make two times collide. */
  @Test
  fun markSynced_withASeparatorInAnId_keepsTheTimesApart() = runTest {
    // Joined as they are, both would read "alice/event/myEvents".
    repository.markSynced("alice/event", SyncScope.MyEvents, NOON)

    assertNull(repository.lastSynced(ALICE, SyncScope.Event("myEvents")).first())
  }

  @Test
  fun forget_removesTheTimesOfThatUserAlone() = runTest {
    repository.markSynced(ALICE, EVENT, NOON)
    repository.markSynced(ALICE, SyncScope.MyEvents, NOON)
    repository.markSynced("alice-2", EVENT, NOON)
    repository.markSynced(BOB, EVENT, NOON)

    repository.forget(ALICE)

    assertNull(repository.lastSynced(ALICE, EVENT).first())
    assertNull(repository.lastSynced(ALICE, SyncScope.MyEvents).first())
    // A uid that only starts like the one deleted keeps its times: the key holds a separator.
    assertEquals(NOON, repository.lastSynced("alice-2", EVENT).first())
    assertEquals(NOON, repository.lastSynced(BOB, EVENT).first())
  }

  /** A file that cannot be read gives no time meanwhile, then the times once it can be read. */
  @Test
  fun lastSynced_afterAReadError_readsTheFileAgain() = runTest {
    repository.markSynced(ALICE, EVENT, NOON)
    val failingOnce = FailingOnceDataStore(dataStore)

    val values = DataStoreSyncTimeRepository(failingOnce).lastSynced(ALICE, EVENT).take(2).toList()

    assertEquals(listOf(null, NOON), values)
  }

  /** Only a file that cannot be read is retried: any other error is a bug, so it goes through. */
  @Test
  fun lastSynced_withAnotherError_fails() = runTest {
    val failingOnce = FailingOnceDataStore(dataStore, IllegalStateException("Not a read error"))

    val error = runCatching {
      DataStoreSyncTimeRepository(failingOnce).lastSynced(ALICE, EVENT).first()
    }
        .exceptionOrNull()

    assertTrue(error is IllegalStateException)
  }

  /**
   * A [DataStore] whose first read fails with [error], by default as a file that cannot be read,
   * then reads [store].
   */
  private class FailingOnceDataStore(
      private val store: DataStore<Preferences>,
      private val error: Throwable = IOException("The file cannot be read"),
  ) : DataStore<Preferences> {
    private var failed = false

    override val data: Flow<Preferences> = flow {
      if (!failed) {
        failed = true
        throw error
      }
      emitAll(store.data)
    }

    override suspend fun updateData(
        transform: suspend (t: Preferences) -> Preferences
    ): Preferences = store.updateData(transform)
  }

  private companion object {
    const val ALICE = "alice"
    const val BOB = "bob"
    val EVENT = SyncScope.Event("event-1")
    val NOON: Instant = Instant.parse("2026-12-11T12:00:00Z")
  }
}
