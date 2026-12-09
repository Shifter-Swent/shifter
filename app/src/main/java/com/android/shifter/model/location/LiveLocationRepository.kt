// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.location

import com.swent.shifter.model.Synced
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * Shares the positions of the volunteers of a team with the team and its manager, the manager's
 * with the team and the event's other managers, and the organizer's with the event's managers, on
 * the event day. ViewModels depend on this interface, never on an implementation.
 *
 * A team id addresses a team, or the event's [STAFF_CHANNEL][LiveLocationTarget.STAFF_CHANNEL],
 * where only its organizer shares (#889).
 *
 * The data contract every implementation keeps:
 * - A user has at most one shared position per team, so [shareLocation] replaces the previous one
 *   rather than adding to it. Whose position it is never comes from the caller: it is always the
 *   signed-in user, so a caller cannot share or remove someone else's.
 * - A measure older than the one already shared is refused, so the position the manager sees never
 *   moves back in time when two devices or offline writes arrive out of order.
 * - [removeLocation] takes the signed-in user's position out again, and [observeTeamLocations]
 *   emits a team's positions as they change.
 *
 * Who may do any of it is enforced by `firestore.rules`, not by this interface, and writing is not
 * the mirror of reading:
 * - **Writing** is the user's own, and only while they are in the team, as a member or as its
 *   manager, have sharing on and the event is running (its period, with an hour of margin).
 *   Removing their own position is the exception: the rules always allow it. In the staff channel,
 *   the writer must be the event's organizer instead.
 * - **Reading** is the team's manager's and the event's organizer's, who read every position of the
 *   team and alone may query the collection, and its members', who read **one position at a time**
 *   and are refused that of a teammate who blocked them. A block never hides a manager's own
 *   position, which the event's other managers read one document at a time too. The staff channel
 *   is read, and queried, by the event's managers and its organizer, never by volunteers. Reading
 *   is only while the event is running, and neither the consent nor the membership of the user is
 *   checked there, so a position already shared stays readable once sharing is turned off or the
 *   user leaves the team, until it is deleted or the event's period ends.
 *
 * The in-memory fake used by unit tests checks none of that on purpose, being a test double rather
 * than a second implementation of the policy.
 *
 * Two things are the caller's, not this contract's:
 * - **Consent:** the publishing logic must not share a position while the volunteer's
 *   [locationSharingEnabled][com.swent.shifter.model.user.User.locationSharingEnabled] is off, and
 *   `firestore.rules` refuse the write on their own if it tries. Turning it off stops the updates
 *   but the rules do not hide the position already shared:
 *   [UserRepository.setLocationSharing][com.swent.shifter.model.user.UserRepository.setLocationSharing]
 *   deletes it with the setting, the organizer's in the staff channel included, the publishing
 *   logic calls [removeLocation] for what that missed, and `docs/firestore-schema.md` records what
 *   is still left open.
 * - **Staleness:** how old a position may be before it is ignored is left to the consumer, which
 *   knows [LiveLocation.measuredAt]. The rules only bound it in the future, so a wrong device clock
 *   cannot make a position look fresh for ever.
 */
interface LiveLocationRepository {

  /**
   * Shares [position], measured at [measuredAt], as the position of the signed-in volunteer in the
   * team [teamId] of [eventId], replacing the one they shared before, if any.
   *
   * @throws LiveLocationRepositoryException.PermissionDenied when the rules refuse the write, which
   *   includes sharing being off, no longer being in the team, the event not running, and
   *   [measuredAt] being older than the measure already stored.
   * @throws LiveLocationRepositoryException.Unavailable when the backend cannot be reached, or when
   *   an implementation gives up waiting for its acknowledgement. **It does not mean the position
   *   was not stored:** an implementation that queues writes while offline may still send this one
   *   when the connection is back, so a caller must read it as "not confirmed" rather than "not
   *   written". Retrying is allowed and sending the same [measuredAt] twice is not refused.
   */
  suspend fun shareLocation(
      eventId: String,
      teamId: String,
      position: GeoPosition,
      measuredAt: Instant,
  )

  /**
   * Stops sharing the position of the signed-in volunteer in the team [teamId] of [eventId], when
   * they turn sharing off or leave the event. Removing a position that was never shared has no
   * effect, and the rules allow it whatever the consent, the team and the event say.
   *
   * @throws LiveLocationRepositoryException.Unavailable when the backend cannot be reached, or when
   *   an implementation gives up waiting for its acknowledgement. As for [shareLocation], **it does
   *   not mean the position is still there:** a queued deletion may go out later. Removing again is
   *   harmless, so a caller may retry.
   */
  suspend fun removeLocation(eventId: String, teamId: String)

  /**
   * Emits the shared positions of the team [teamId] of [eventId], then again each time one of them
   * changes, so the manager's map follows the volunteers as they move. Emits an empty list when
   * nobody shares their position.
   *
   * **Only the team's manager and the event's organizer may collect it**, since it queries the
   * whole collection and no query can leave one position out. The team's members read one position
   * at a time instead, with [observeLocation].
   *
   * The flow fails with a [LiveLocationRepositoryException.PermissionDenied] when the collector is
   * neither the manager of the team nor the event's organizer, or when the event is not running.
   *
   * That refusal also ends an observation already running, since the right to read can be lost
   * while it is open: the event's period ends, or the organizer replaces the collector as the
   * team's manager. It is the expected end of every event rather than a fault, so a consumer should
   * distinguish it from an unexpected failure and present it as sharing having ended. When it
   * arrives is the implementation's business: a backend may only notice on the next change to the
   * team's positions.
   */
  fun observeTeamLocations(eventId: String, teamId: String): Flow<List<LiveLocation>>

  /**
   * Emits the position [userId] shares in the team [teamId] of [eventId], then again each time it
   * changes, so a volunteer's map follows one teammate, or the team's manager, without querying the
   * collection, which the rules keep to the manager and the organizer. Emits null while the person
   * shares nothing there, and again when they stop.
   *
   * The flow fails with a [LiveLocationRepositoryException.PermissionDenied] when the collector may
   * not read that position: the person blocked them, they are not in the team (or not its manager),
   * or the event is not running. **A consumer must read the refusal as an unknown position**, drop
   * the one it showed, and not retry in a loop: the refusal ends this observation, and nothing says
   * it will not come again.
   *
   * A snapshot served from the local cache is never emitted, only one the backend confirmed. The
   * rules are not evaluated against the cache, so a position that was readable once and was refused
   * since, because the person blocked the collector, would otherwise be shown again when an
   * observation is reopened, before the backend refuses it. The price is that offline, a new
   * observation emits nothing until the connection is back.
   */
  fun observeLocation(eventId: String, teamId: String, userId: String): Flow<LiveLocation?>

  /**
   * [observeTeamLocations], each list with whether it comes from the phone's cache because the
   * backend has not answered yet, as offline: the positions may then be out of date, and no new one
   * comes until the backend answers again. The same readers may collect it, and it fails the same
   * way.
   */
  fun followTeamLocations(eventId: String, teamId: String): Flow<Synced<List<LiveLocation>>>
}
