// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import com.swent.shifter.model.shift.ShiftSlot
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rules of picking shifts, shared by applying to an event and changing the shifts of a pending
 * request (#825): three shifts, Friday 18–20, then Saturday 10–12 and 12–14.
 */
class ShiftPickingTest {

  private val friday18 = slot("2026-06-19T16:00:00Z")
  private val saturday10 = slot("2026-06-20T08:00:00Z")
  private val saturday12 = slot("2026-06-20T10:00:00Z")
  private val shifts = listOf(friday18, saturday10, saturday12)

  /** An hour into the Friday shift: it has started, the Saturday ones have not. */
  private val fridayEvening = friday18.startAt.plusSeconds(3_600)

  @Test
  fun of_offersOnlyTheShiftsNotStarted() {
    val picking = ShiftPicking.of(shifts, fridayEvening)

    assertEquals(listOf(saturday10, saturday12), picking.shifts)
    assertEquals(fridayEvening, picking.pickableFrom)
    assertTrue(picking.eventHasShifts)
  }

  @Test
  fun of_keepsTheKeptShiftsOnceStarted() {
    val picking =
        ShiftPicking.of(
            shifts,
            fridayEvening,
            picked = setOf(friday18.shiftId),
            kept = setOf(friday18.shiftId),
        )

    assertEquals(shifts, picking.shifts)
    assertEquals(listOf(friday18), picking.picked)
  }

  @Test
  fun of_dropsAPickThatIsNoLongerOffered() {
    val picking =
        ShiftPicking.of(shifts, fridayEvening, picked = setOf(friday18.shiftId, saturday10.shiftId))

    assertEquals(setOf(saturday10.shiftId), picking.pickedShiftIds)
  }

  @Test
  fun of_withEveryShiftStarted_hasNoneLeft() {
    val picking = ShiftPicking.of(listOf(friday18), fridayEvening)

    assertTrue(picking.noneLeft)
    assertTrue(picking.lacksAPick)
  }

  @Test
  fun toggled_picksAShiftThenLetsItGo() {
    val picking = ShiftPicking.of(shifts, fridayEvening)

    val picked = picking.toggled(saturday10.shiftId, fridayEvening)

    assertEquals(setOf(saturday10.shiftId), picked?.pickedShiftIds)
    assertEquals(
        emptySet<String>(),
        picked?.toggled(saturday10.shiftId, fridayEvening)?.pickedShiftIds,
    )
  }

  @Test
  fun toggled_aShiftNotOffered_isRefused() {
    assertNull(ShiftPicking.of(shifts, fridayEvening).toggled(friday18.shiftId, fridayEvening))
    assertNull(ShiftPicking.of(shifts, fridayEvening).toggled("not-a-shift", fridayEvening))
  }

  @Test
  fun toggled_aShiftStartedSinceOpened_isRefused() {
    val picking = ShiftPicking.of(shifts, fridayEvening)

    assertNull(picking.toggled(saturday10.shiftId, saturday10.startAt))
  }

  @Test
  fun toggled_aPickStartedSince_canBeLetGo() {
    val picking = ShiftPicking.of(shifts, fridayEvening, picked = setOf(saturday10.shiftId))

    val letGo = picking.toggled(saturday10.shiftId, saturday10.startAt)

    assertEquals(emptySet<String>(), letGo?.pickedShiftIds)
  }

  @Test
  fun toggled_aKeptShiftStarted_canBePickedAgain() {
    val kept = setOf(friday18.shiftId)
    val picking = ShiftPicking.of(shifts, fridayEvening, picked = kept, kept = kept)

    val again =
        picking.toggled(friday18.shiftId, fridayEvening)?.toggled(friday18.shiftId, fridayEvening)

    assertEquals(kept, again?.pickedShiftIds)
  }

  @Test
  fun hasNewPickStarted_ignoresTheKeptShifts() {
    val kept = setOf(friday18.shiftId)
    val picking =
        ShiftPicking.of(shifts, fridayEvening, picked = kept + saturday10.shiftId, kept = kept)

    assertFalse(picking.hasNewPickStarted(fridayEvening))
    assertTrue(picking.hasNewPickStarted(saturday10.startAt))
  }

  @Test
  fun withoutStarted_dropsTheNewPicksStartedButTheKeptOnes() {
    val kept = setOf(friday18.shiftId)
    val picking =
        ShiftPicking.of(
            shifts,
            fridayEvening,
            picked = kept + saturday10.shiftId + saturday12.shiftId,
            kept = kept,
        )

    val left = picking.withoutStarted(saturday10.startAt)

    assertEquals(listOf(friday18, saturday12), left.shifts)
    assertEquals(setOf(friday18.shiftId, saturday12.shiftId), left.pickedShiftIds)
    assertEquals(saturday10.startAt, left.pickableFrom)
  }

  @Test
  fun withoutStarted_onceEveryShiftStarted_stillKnowsTheEventHasShifts() {
    val picking =
        ShiftPicking.of(listOf(saturday10), fridayEvening, picked = setOf(saturday10.shiftId))

    val left = picking.withoutStarted(saturday10.startAt)

    assertTrue(left.noneLeft)
    assertTrue(left.lacksAPick)
  }

  private fun slot(startAt: String): ShiftSlot {
    val start = Instant.parse(startAt)
    return ShiftSlot(start, start.plusSeconds(2 * 3_600L))
  }
}
