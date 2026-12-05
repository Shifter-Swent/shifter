// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.checkin

import java.time.Instant

/**
 * The record that a volunteer was present at a mission. There is at most one per volunteer and
 * mission, and once written it never changes: see [CheckInRepository] for the rules.
 *
 * The model stays free of Firebase types so it can be used by ViewModels and tested without a
 * backend.
 *
 * @property eventId id of the event the mission belongs to.
 * @property missionId id of the mission the volunteer checked in to.
 * @property userId id of the volunteer who is present.
 * @property checkedInAt when the backend recorded the check-in, set by the backend rather than the
 *   caller. Offline, the write only reaches the backend once the device is back online, so this is
 *   the time of the sync, kept for auditing; [occurredAt] is the time to show.
 * @property method whether the volunteer checked in themself or was checked in by a manager.
 * @property checkedInBy id of the user who recorded the check-in: [userId] for
 *   [CheckInMethod.SELF], the manager or organizer for [CheckInMethod.MANAGER].
 * @property pending whether the check-in was written on this device but not confirmed by the
 *   backend yet, typically offline. [checkedInAt] is then an estimate, and the backend may still
 *   refuse it, e.g. when someone else checked the volunteer in first.
 * @property occurredAt when the check-in happened on the device that recorded it: the volunteer's
 *   arrival, or the manager's tap. Declared by that device, within the bounds `firestore.rules`
 *   set, so it stays right when the check-in syncs later. A check-in written before this field
 *   existed has none and is read with [checkedInAt].
 */
data class CheckIn(
    val eventId: String,
    val missionId: String,
    val userId: String,
    val checkedInAt: Instant,
    val method: CheckInMethod,
    val checkedInBy: String,
    val pending: Boolean = false,
    val occurredAt: Instant = checkedInAt,
)

/** How a [CheckIn] was recorded. */
enum class CheckInMethod {
  /** Automatically, by the volunteer's own app once they are in the mission's zone and window. */
  SELF,

  /** Manually, by the manager of the mission's team or the organizer, when GPS fails. */
  MANAGER,
}
