// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.sync

import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * In-memory [SyncTimeRepository] for the tests. Its flows are live: a time moved while a test
 * collects them is emitted right away. Like the app's, a time never moves back.
 *
 * @param times the times already stored, by user id and scope.
 */
class FakeSyncTimeRepository(
    times: Map<Pair<String, SyncScope>, Instant> = emptyMap(),
) : SyncTimeRepository {

  private val state = MutableStateFlow(times)

  override fun lastSynced(userId: String, scope: SyncScope): Flow<Instant?> =
      state.map { it[userId to scope] }.distinctUntilChanged()

  override suspend fun markSynced(userId: String, scope: SyncScope, at: Instant) {
    state.update { times ->
      val stored = times[userId to scope]
      if (stored == null || at.isAfter(stored)) times + ((userId to scope) to at) else times
    }
  }

  override suspend fun forget(userId: String) {
    state.update { times -> times.filterKeys { it.first != userId } }
  }
}
