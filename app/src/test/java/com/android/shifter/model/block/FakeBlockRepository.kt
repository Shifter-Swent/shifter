// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.block

import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * In-memory [BlockRepository] for unit tests, with one list per user. Its flows are live: a block
 * made or lifted while a test collects [blocked] is emitted right away, as Firestore applies it to
 * the phone's cache at once.
 *
 * Like the backend, it refuses a user blocking themself, renews the date of a block made again, and
 * ignores an unblock of someone who is not blocked. It does not know who is signed in, so any user
 * can read and change any list.
 *
 * @param clock gives [BlockedUser.blockedAt], as the backend's clock would.
 */
class FakeBlockRepository(
    failure: BlockRepositoryException? = null,
    private val clock: () -> Instant = { Instant.EPOCH },
) : BlockRepository {

  /** The lists and the failure, in one flow, so a failure set while collected ends the flow. */
  private val state = MutableStateFlow(State(emptyMap(), failure))

  /**
   * When set, every call and every new collection throws it, to simulate a backend error. Setting
   * it while [blocked] is collected ends that flow with it too, like a failing Firestore listener.
   */
  var failure: BlockRepositoryException?
    get() = state.value.failure
    set(value) {
      state.update { it.copy(failure = value) }
    }

  /** Stores [blocked] in the list of [userId] as is, to set up a test. */
  fun add(userId: String, blocked: BlockedUser) {
    state.update {
      it.copy(lists = it.lists + (userId to it.of(userId) + (blocked.userId to blocked)))
    }
  }

  override fun blocked(userId: String): Flow<List<BlockedUser>> =
      state
          .map { (lists, failure) ->
            failure?.let { throw it }
            lists[userId].orEmpty().values.sortedWith(BlockedUser.MOST_RECENT_FIRST)
          }
          // A change in someone else's list leaves this one as is: not emitted, like a Firestore
          // listener that only sees its own query.
          .distinctUntilChanged()

  override suspend fun block(userId: String, blockedId: String) {
    require(blockedId != userId) { "A user cannot block themself" }
    failure?.let { throw it }
    add(userId, BlockedUser(blockedId, clock()))
  }

  override suspend fun unblock(userId: String, blockedId: String) {
    failure?.let { throw it }
    state.update { it.copy(lists = it.lists + (userId to it.of(userId) - blockedId)) }
  }

  override suspend fun deleteAll(userId: String) {
    failure?.let { throw it }
    state.update { it.copy(lists = it.lists - userId) }
  }

  private data class State(
      val lists: Map<String, Map<String, BlockedUser>>,
      val failure: BlockRepositoryException?,
  ) {
    fun of(userId: String): Map<String, BlockedUser> = lists[userId].orEmpty()
  }
}
