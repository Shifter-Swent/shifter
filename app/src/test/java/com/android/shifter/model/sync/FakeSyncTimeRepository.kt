// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.sync

import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * In-memory [SyncTimeRepository] for the tests. Its flows are live: a time moved while a test
 * collects them is emitted right away. Like the app's, the last time marked wins.
 *
 * @param times the times already stored, by user id and scope.
 */
class FakeSyncTimeRepository(
    times: Map<Pair<String, SyncScope>, Instant> = emptyMap(),
) : SyncTimeRepository {

  private val state = MutableStateFlow(times)

  /** While set, [markSynced] waits for it to complete before saving, as a slow disk would. */
  var writeGate: CompletableDeferred<Unit>? = null

  override fun lastSynced(userId: String, scope: SyncScope): Flow<Instant?> =
      state.map { it[userId to scope] }.distinctUntilChanged()

  override suspend fun markSynced(userId: String, scope: SyncScope, at: Instant) {
    writeGate?.await()
    state.update { times -> times + ((userId to scope) to at) }
  }

  override suspend fun forget(userId: String) {
    state.update { times -> times.filterKeys { it.first != userId } }
  }
}
