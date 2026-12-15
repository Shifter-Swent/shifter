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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
  fun forget_removesTheMarkersOfThatUserAlone() = runTest {
    val channel = ChatChannelId.General("event-1")
    repository.markRead("ada", channel, Instant.parse("2026-01-01T10:00:00Z"))
    repository.markRead("ada-2", channel, Instant.parse("2026-01-01T11:00:00Z"))
    repository.markRead("bob", channel, Instant.parse("2026-01-01T12:00:00Z"))

    repository.forget("ada")

    assertNull(repository.lastRead("ada", channel).first())
    // A uid that only starts like the one deleted keeps its markers: the key holds a separator.
    assertEquals(
        Instant.parse("2026-01-01T11:00:00Z"),
        repository.lastRead("ada-2", channel).first(),
    )
    assertEquals(Instant.parse("2026-01-01T12:00:00Z"), repository.lastRead("bob", channel).first())
  }

  @Test
  fun markRead_inADirectConversation_keepsEachConversationApart() = runTest {
    val withBob = ChatChannelId.Direct("event-1", "bob")
    val withCarol = ChatChannelId.Direct("event-1", "carol")

    repository.markRead(ALICE, withBob, NOON)

    assertEquals(NOON, repository.lastRead(ALICE, withBob).first())
    assertNull(repository.lastRead(ALICE, withCarol).first())
    assertNull(repository.lastRead(ALICE, ChatChannelId.Direct("event-2", "bob")).first())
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

  /** The ViewModels of #705 and #707 follow the marker: a move must reach a running collector. */
  @Test
  fun lastRead_afterMarkRead_emitsTheNewMarker() = runTest {
    val values = Channel<Instant?>(Channel.UNLIMITED)
    backgroundScope.launch { repository.lastRead(ALICE, TEAM).collect { values.send(it) } }
    assertNull(values.receive())

    repository.markRead(ALICE, TEAM, NOON)

    assertEquals(NOON, values.receive())
  }

  /** A file that cannot be read gives no marker meanwhile, then the markers once it can be read. */
  @Test
  fun lastRead_afterAReadError_readsTheFileAgain() = runTest {
    repository.markRead(ALICE, TEAM, NOON)
    val failingOnce = FailingOnceDataStore(dataStore)

    val values = DataStoreReadMarkerRepository(failingOnce).lastRead(ALICE, TEAM).take(2).toList()

    assertEquals(listOf(null, NOON), values)
  }

  /** Only a file that cannot be read is retried: any other error is a bug, so it goes through. */
  @Test
  fun lastRead_withAnotherError_fails() = runTest {
    val failingOnce = FailingOnceDataStore(dataStore, IllegalStateException("Not a read error"))
    val failing = DataStoreReadMarkerRepository(failingOnce)

    val error = runCatching { failing.lastRead(ALICE, TEAM).first() }.exceptionOrNull()

    assertTrue(error is IllegalStateException)
  }

  /** One edit reads and writes at once, so two calls at the same time cannot move a marker back. */
  @Test
  fun markRead_calledAtTheSameTime_neverMovesBack() = runTest {
    val channels = (1..ROUNDS).map { ChatChannelId.Team(EVENT, "team-$it") }

    channels
        .flatMapIndexed { index, channel ->
          val times = listOf(NOON, NOON.minusSeconds(60))
          (if (index % 2 == 0) times else times.reversed()).map { upTo ->
            async(Dispatchers.Default) { repository.markRead(ALICE, channel, upTo) }
          }
        }
        .awaitAll()

    channels.forEach { assertEquals(NOON, repository.lastRead(ALICE, it).first()) }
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
    const val ROUNDS = 50
    const val ALICE = "alice"
    const val BOB = "bob"
    const val EVENT = "event-1"
    val TEAM = ChatChannelId.Team(EVENT, "team-1")
    val NOON: Instant = Instant.parse("2026-11-30T12:00:00Z")
  }
}
