// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.sync

import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * What a sync time is kept for: the list of My Events, or one event, whose Overview shows its
 * missions, its address and the user's role.
 */
sealed interface SyncScope {

  /** The user's list of events. */
  data object MyEvents : SyncScope

  /** The event [eventId]. */
  data class Event(val eventId: String) : SyncScope
}

/**
 * Remembers, on this phone, when each user's data was last known to be up to date with the backend,
 * so a screen offline can say how old what it shows is (#1055). Nobody else needs it, so it is
 * never sent to the backend. ViewModels depend on this interface, never on an implementation.
 *
 * A time is read from the phone's clock when the data comes from the backend: it is only shown to
 * the user of this phone, next to the other times of their phone.
 *
 * The times are kept apart per user and per [SyncScope]: another account signed in on the same
 * phone starts with none.
 */
interface SyncTimeRepository {

  /**
   * Emits when the data of [userId] in [scope] was last synced, then again each time it moves;
   * `null` while it was never synced on this phone.
   */
  fun lastSynced(userId: String, scope: SyncScope): Flow<Instant?>

  /**
   * Sets the sync time of [userId] in [scope] to [at], the last one marked winning even when it is
   * earlier than the stored one. The times come from the phone's clock, so after the clock is set
   * back, e.g. by the network, a guard against earlier times would keep a time in the future and
   * never show the real one again.
   */
  suspend fun markSynced(userId: String, scope: SyncScope, at: Instant)

  /** Forgets every sync time of [userId], and of nobody else, when their account is deleted. */
  suspend fun forget(userId: String)
}
