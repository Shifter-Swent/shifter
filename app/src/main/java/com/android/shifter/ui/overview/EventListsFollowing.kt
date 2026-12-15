// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.overview

import com.swent.shifter.model.Synced
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionRepositoryException
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepositoryException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * How long an Overview's teams and missions may come from the phone's cache before it says it is
 * offline. Online, the cache answers first for a moment on every opening: the notice would flash
 * each time without the delay.
 */
internal const val LISTS_OFFLINE_GRACE_MILLIS = 2_000L

/**
 * How long an Overview waits before following its teams and missions again after a lost connection.
 */
internal const val LISTS_RETRY_DELAY_MILLIS = 10_000L

/**
 * Follows an event's [teams] and [missions] for an Overview (#809), and [show]s them each time
 * either changes, as the organizer's and the manager's Overviews do.
 *
 * Lists from the phone's cache may be out of date or incomplete: [sayOffline] is told so once they
 * have come from it for [LISTS_OFFLINE_GRACE_MILLIS], and told otherwise as soon as they come from
 * the backend. Each pair of lists read is also passed to [onRead], from the cache when either list
 * is, so the Overview can keep when it last synced (#1055); a lost connection counts as a read from
 * the cache, as that is what the lists shown are from then on.
 *
 * A failure before the lists are shown ([listsShown]) [fail]s, for the error and its Retry. A later
 * one keeps the lists shown: a lost connection says it is offline and follows them again after
 * [LISTS_RETRY_DELAY_MILLIS]; any other failure, such as access lost or a malformed document,
 * [fail]s too, as following again would fail the same way.
 */
internal suspend fun followEventLists(
    teams: () -> Flow<Synced<List<Team>>>,
    missions: () -> Flow<Synced<List<Mission>>>,
    listsShown: () -> Boolean,
    show: suspend (Synced<List<Team>>, Synced<List<Mission>>) -> Unit,
    sayOffline: (Boolean) -> Unit,
    onRead: suspend (fromCache: Boolean) -> Unit,
    fail: () -> Unit,
) {
  while (true) {
    try {
      coroutineScope {
        var offlineNotice: Job? = null
        combine(teams(), missions(), ::Pair).collect { (teamsRead, missionsRead) ->
          val fromCache = teamsRead.fromCache || missionsRead.fromCache
          show(teamsRead, missionsRead)
          offlineNotice?.cancel()
          offlineNotice = noticeIfCached(fromCache, sayOffline)
          // After the notice, so it follows the lists while the time is being saved.
          onRead(fromCache)
        }
      }
      // Lists that end, which a listener never does, stay as they were last shown.
      return
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (!listsShown() || !e.isLostConnection()) {
        fail()
        return
      }
      sayOffline(true)
      onRead(true)
      delay(LISTS_RETRY_DELAY_MILLIS)
    }
  }
}

/** Whether this failure of the lists followed only says the connection was lost. */
private fun Exception.isLostConnection() =
    this is TeamRepositoryException.Unavailable || this is MissionRepositoryException.Unavailable

/** Says the lists are offline after the grace when [fromCache], and clears it at once otherwise. */
private fun CoroutineScope.noticeIfCached(fromCache: Boolean, sayOffline: (Boolean) -> Unit): Job? {
  if (!fromCache) {
    sayOffline(false)
    return null
  }
  return launch {
    delay(LISTS_OFFLINE_GRACE_MILLIS)
    sayOffline(true)
  }
}
