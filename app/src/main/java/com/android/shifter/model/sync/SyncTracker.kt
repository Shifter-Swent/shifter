// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.sync

import android.util.Log
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch

/**
 * Keeps, in [syncTimes], when the data a screen follows for [userId] in [scope] was last known to
 * be up to date, so the screen can say it while offline (#1055).
 *
 * The screen passes each read to [onRead]. Every read from the backend marks the time, and so does
 * the first read from the phone's cache after one, which is when the connection was lost: a screen
 * that stayed in sync for an hour then went offline says when it went offline, not when its data
 * last changed. A tracker that never saw a read from the backend marks nothing, as it cannot tell
 * how old the cache it reads is; the time stored before, e.g. by an earlier visit, stays.
 *
 * Losing a time is never worth stopping a screen for: a time that cannot be saved or read is
 * logged, and the screen only goes without its label.
 *
 * @param now the time a read happens at, the phone's clock by default.
 */
class SyncTracker(
    private val syncTimes: SyncTimeRepository,
    private val userId: String,
    private val scope: SyncScope,
    private val now: () -> Instant = Instant::now,
) {

  /** Whether the last read came from the backend, so a read from the cache now loses the sync. */
  private var inSync = false

  /** When the data was last synced, again each time it moves; `null` while never or unreadable. */
  val lastSynced: Flow<Instant?> =
      syncTimes.lastSynced(userId, scope).catch { e ->
        if (e is CancellationException) throw e
        Log.w(TAG, "Could not read a sync time", e)
        emit(null)
      }

  /**
   * Takes in a read of the data, from the phone's cache when [fromCache], and marks the time when
   * it is one of the moments described on the class.
   */
  suspend fun onRead(fromCache: Boolean) {
    val mark = !fromCache || inSync
    inSync = !fromCache
    if (!mark) return
    try {
      syncTimes.markSynced(userId, scope, now())
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Could not save a sync time", e)
    }
  }

  private companion object {
    const val TAG = "SyncTracker"
  }
}
