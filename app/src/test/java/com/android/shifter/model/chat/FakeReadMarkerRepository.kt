// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.chat

import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * In-memory [ReadMarkerRepository] for the ViewModel tests. Its flows are live: a marker moved
 * while a test collects them is emitted right away. Like the app's, a marker never moves back.
 *
 * @param markers the markers already stored, by user id and channel.
 */
class FakeReadMarkerRepository(
    markers: Map<Pair<String, ChatChannelId>, Instant> = emptyMap(),
) : ReadMarkerRepository {

  private val state = MutableStateFlow(markers)

  override fun lastRead(userId: String, channel: ChatChannelId): Flow<Instant?> =
      state.map { it[userId to channel] }.distinctUntilChanged()

  override suspend fun markRead(userId: String, channel: ChatChannelId, upTo: Instant) {
    state.update { markers ->
      val stored = markers[userId to channel]
      if (stored == null || upTo.isAfter(stored)) markers + ((userId to channel) to upTo)
      else markers
    }
  }

  override suspend fun forget(userId: String) {
    state.update { markers -> markers.filterKeys { it.first != userId } }
  }
}
