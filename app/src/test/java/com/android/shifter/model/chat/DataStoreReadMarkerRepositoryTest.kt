// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.chat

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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Covers [DataStoreReadMarkerRepository] on a real DataStore, kept in a temporary file. */
class DataStoreReadMarkerRepositoryTest {

  @get:Rule val folder = TemporaryFolder()

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val dataStore by lazy {
    PreferenceDataStoreFactory.create(scope = scope) {
      File(folder.root, "read_markers.preferences_pb")
    }
  }

  private val repository by lazy { DataStoreReadMarkerRepository(dataStore) }

  @After
  fun tearDown() {
    scope.cancel()
  }

  @Test
  fun lastRead_withNoMarker_isNull() = runTest {
    assertNull(repository.lastRead(ALICE, TEAM).first())
  }

  @Test
  fun lastRead_afterMarkRead_isTheMarker() = runTest {
    repository.markRead(ALICE, TEAM, NOON)

    assertEquals(NOON, repository.lastRead(ALICE, TEAM).first())
  }

  @Test
  fun markRead_withALaterMessage_movesTheMarker() = runTest {
    repository.markRead(ALICE, TEAM, NOON)
    repository.markRead(ALICE, TEAM, NOON.plusSeconds(60))

    assertEquals(NOON.plusSeconds(60), repository.lastRead(ALICE, TEAM).first())
  }

  @Test
  fun markRead_withAnOlderMessage_neverMovesBack() = runTest {
    repository.markRead(ALICE, TEAM, NOON)
    repository.markRead(ALICE, TEAM, NOON.minusSeconds(60))

    assertEquals(NOON, repository.lastRead(ALICE, TEAM).first())
  }

  /** A file that cannot be read gives no marker meanwhile, then the markers once it can be read. */
  @Test
  fun lastRead_afterAReadError_readsTheFileAgain() = runTest {
    repository.markRead(ALICE, TEAM, NOON)
    val failingOnce = FailingOnceDataStore(dataStore)

    val values = DataStoreReadMarkerRepository(failingOnce).lastRead(ALICE, TEAM).take(2).toList()

    assertEquals(listOf(null, NOON), values)
  }

  /** The backend's times have microseconds: rounding them would leave the last message unread. */
  @Test
  fun markRead_keepsEveryDigitOfTheTime() = runTest {
    val precise = NOON.plusNanos(123_456_789)

    repository.markRead(ALICE, TEAM, precise)

    assertEquals(precise, repository.lastRead(ALICE, TEAM).first())
  }

  @Test
  fun markRead_keepsTheMarkersOfTwoUsersApart() = runTest {
    repository.markRead(ALICE, TEAM, NOON)

    assertNull(repository.lastRead(BOB, TEAM).first())
    repository.markRead(BOB, TEAM, NOON.minusSeconds(60))
    assertEquals(NOON, repository.lastRead(ALICE, TEAM).first())
    assertEquals(NOON.minusSeconds(60), repository.lastRead(BOB, TEAM).first())
  }

  @Test
  fun markRead_keepsTheMarkersOfTwoChannelsApart() = runTest {
    val channels =
        listOf(
            TEAM,
            ChatChannelId.Team(EVENT, "team-2"),
            ChatChannelId.Team("event-2", "team-1"),
            ChatChannelId.General(EVENT),
            ChatChannelId.Admin(EVENT),
        )

    channels.forEachIndexed { index, channel ->
      repository.markRead(ALICE, channel, NOON.plusSeconds(index.toLong()))
    }

    channels.forEachIndexed { index, channel ->
      assertEquals(NOON.plusSeconds(index.toLong()), repository.lastRead(ALICE, channel).first())
    }
  }

  /** Ids are joined into one key: a separator inside an id must not make two markers collide. */
  @Test
  fun markRead_withASeparatorInAnId_keepsTheMarkersApart() = runTest {
    // Joined as they are, both would read "alice/team/e/general/x".
    repository.markRead("alice/team/e", ChatChannelId.General("x"), NOON)

    assertNull(repository.lastRead("alice", ChatChannelId.Team("e/general", "x")).first())
  }

  /** A [DataStore] whose first read fails as a file that cannot be read, then reads [store]. */
  private class FailingOnceDataStore(private val store: DataStore<Preferences>) :
      DataStore<Preferences> {
    private var failed = false

    override val data: Flow<Preferences> = flow {
      if (!failed) {
        failed = true
        throw IOException("The file cannot be read")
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
    const val EVENT = "event-1"
    val TEAM = ChatChannelId.Team(EVENT, "team-1")
    val NOON: Instant = Instant.parse("2026-11-30T12:00:00Z")
  }
}
