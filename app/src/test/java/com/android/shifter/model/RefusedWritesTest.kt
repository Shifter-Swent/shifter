// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** The list of refused writes the screen that tells the user reads (#1058). */
class RefusedWritesTest {

  private val refusedWrites = RefusedWrites()
  private val mission = RefusedWrite(WriteKind.MISSION_CREATED, "Set up the stands")
  private val slot = RefusedWrite(WriteKind.SLOT_CLOSED)

  @Test
  fun refused_isEmptyAtFirst() {
    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)
  }

  @Test
  fun report_keepsTheWritesOldestFirst() {
    refusedWrites.report(mission)
    refusedWrites.report(slot)

    assertEquals(listOf(mission, slot), refusedWrites.refused.value)
  }

  @Test
  fun dismiss_removesThatWriteAlone() {
    refusedWrites.report(mission)
    refusedWrites.report(slot)

    refusedWrites.dismiss(mission)

    assertEquals(listOf(slot), refusedWrites.refused.value)
  }

  @Test
  fun dismiss_ofAWriteRefusedTwice_removesOneOfThem() {
    refusedWrites.report(slot)
    refusedWrites.report(slot)

    refusedWrites.dismiss(slot)

    assertEquals(listOf(slot), refusedWrites.refused.value)
  }

  @Test
  fun dismiss_ofAWriteNotReported_changesNothing() {
    refusedWrites.report(mission)

    refusedWrites.dismiss(slot)

    assertEquals(listOf(mission), refusedWrites.refused.value)
  }

  @Test
  fun clear_forgetsEveryWrite() {
    refusedWrites.report(mission)
    refusedWrites.report(slot)

    refusedWrites.clear()

    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)
  }

  @Test
  fun report_afterClear_isKept() {
    refusedWrites.report(mission)
    refusedWrites.clear()

    refusedWrites.report(slot)

    assertEquals(listOf(slot), refusedWrites.refused.value)
  }
}
