// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.shift

import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.Saved
import kotlinx.coroutines.flow.Flow

/**
 * Access to the shifts of the events: the slots an organizer opened for volunteers to choose.
 * ViewModels depend on this interface, never on an implementation.
 *
 * A shift is never edited, only opened and closed. Its [Shift.volunteerIds] change through the
 * volunteers' requests (`MembershipRequestRepository`), never through this repository.
 *
 * Every method throws a [ShiftRepositoryException] when the operation fails, and the flow of
 * [observeShifts] ends with one.
 */
interface ShiftRepository {

  /**
   * Returns the shifts of [eventId] sorted by start, or an empty list when none is open: a single
   * read, for a screen that does not need to follow the changes. Only the event's organizer and
   * participants may read them all; a candidate reads [getShiftSlots] instead (#474).
   *
   * It needs the backend: offline, the phone's cache may lack shifts or hold who chose them as it
   * was, so this fails with [ShiftRepositoryException.Unavailable] rather than answer from it.
   */
  suspend fun getShifts(eventId: String): List<Shift>

  /**
   * Emits the shifts of [eventId] sorted by start, then again each time one is opened or closed, or
   * a volunteer chooses or leaves one, on this device or another, so the organizer's grid stays up
   * to date without reloading. Emits an empty list when none is open.
   */
  fun observeShifts(eventId: String): Flow<List<Shift>>

  /**
   * Returns the slots of the shifts open in [eventId], sorted by start, or an empty list when none
   * is: what a candidate sees of them when they pick the shifts they apply to (#474), their start
   * and end, never who chose them. A single read, like [getShifts].
   *
   * Each slot is the public copy of a shift, written with it by [openSlot] and deleted with it by
   * [closeSlot]. A shift opened before these copies existed has none and is left out: no copy is
   * written for it afterwards.
   */
  suspend fun getShiftSlots(eventId: String): List<ShiftSlot>

  /**
   * Opens [slot] in [eventId] and returns its shift: a slot opened by this call has no volunteers
   * and was created now. The slot is built by [slotOf], since only the zone tells where it ends.
   *
   * A slot already open is returned unchanged: a second tap or a retry never creates a second shift
   * nor takes its volunteers off. Returning it only reads it, which the event's organizer and
   * participants may do. Only creating it needs the organizer: security rules deny anyone else with
   * [ShiftRepositoryException.PermissionDenied], and someone outside the event even a slot already
   * open, since who chose a shift is the event's organization (#474). A slot closed on another
   * device while it opens stays closed: this then fails with [ShiftRepositoryException.Unknown].
   */
  suspend fun openSlot(eventId: String, slot: ShiftSlot): Shift

  /**
   * Closes the slot of [shiftId] in [eventId] by deleting its shift. A slot already closed does
   * nothing, so a retry after a lost answer succeeds.
   *
   * It waits a bounded time for the backend (#181): offline, the close is [Saved.pending], kept on
   * the phone and sent once the connection is back, and [observeShifts] already leaves the slot
   * out. A close the rules refuse then, because a volunteer chose the slot meanwhile, is rolled
   * back, the slot is listed again, and the refusal is reported to [RefusedWrites] (#1058).
   *
   * A slot that volunteers chose stays open: it is refused with
   * [ShiftRepositoryException.PermissionDenied], as the security rules answer. A screen following
   * [observeShifts] then already shows who chose it; one that read [getShifts] reloads. Only the
   * organizer can close a slot.
   */
  suspend fun closeSlot(eventId: String, shiftId: String): Saved<Unit>
}
