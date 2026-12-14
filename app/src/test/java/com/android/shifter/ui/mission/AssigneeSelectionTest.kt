// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.mission

import com.swent.shifter.model.mission.AssigneeOption
import com.swent.shifter.model.schedule.TimeSlot
import com.swent.shifter.model.shift.ShiftRepositoryException
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Covers [AssigneeSelection]: who can be picked, and what a failed load says. */
class AssigneeSelectionTest {

  @Test
  fun failedToLoad_offlineShifts_saysAConnectionIsNeeded() {
    val failed = AssigneeSelection(slot = null, isLoading = true)

    assertEquals(
        AssigneeSelection(slot = null, loadFailed = true, needsConnection = true),
        failed.failedToLoad(ShiftRepositoryException.Unavailable()),
    )
    assertEquals(
        AssigneeSelection(slot = null, loadFailed = true, needsConnection = false),
        failed.failedToLoad(IllegalStateException("team unreadable")),
    )
  }

  @Test
  fun toggle_outsideTheirShifts_isIgnored() {
    val ana = AssigneeOption("ana", "Ana", listOf(slot(8, 10), slot(10, 12)))
    fun picked(slot: TimeSlot?) =
        AssigneeSelection(slot, candidates = listOf(ana)).toggle("ana", limit = 1).selectedIds

    assertEquals("within a shift", listOf("ana"), picked(slot(8, 9)))
    assertEquals("across two shifts that touch", listOf("ana"), picked(slot(9, 12)))
    assertEquals("the time is unknown", listOf("ana"), picked(null))
    assertEquals("starts too early", emptyList<String>(), picked(slot(7, 9)))
    assertEquals("ends too late", emptyList<String>(), picked(slot(11, 13)))
    assertEquals("at another time", emptyList<String>(), picked(slot(14, 15)))
  }

  @Test
  fun toggle_withAGapBetweenTheirShifts_isIgnored() {
    val ana = AssigneeOption("ana", "Ana", listOf(slot(8, 10), slot(12, 14)))
    val selection = AssigneeSelection(slot(9, 13), candidates = listOf(ana))

    assertEquals(selection, selection.toggle("ana", limit = 1))
  }

  @Test
  fun toggle_someonePickedOutsideTheirShifts_unpicksThem() {
    val ana = AssigneeOption("ana", "Ana", listOf(slot(8, 10)))
    val selection =
        AssigneeSelection(slot(14, 15), candidates = listOf(ana), selectedIds = listOf("ana"))

    assertEquals(emptyList<String>(), selection.toggle("ana", limit = 1).selectedIds)
  }

  @Test
  fun toggle_picksUpToTheLimitAndUnpicks() {
    val selection =
        AssigneeSelection(
            slot = null,
            candidates =
                listOf(
                    AssigneeOption("a", "A", shifts = null),
                    AssigneeOption("b", "B", shifts = null),
                ),
        )

    val one = selection.toggle("a", limit = 1)
    assertEquals(listOf("a"), one.selectedIds)
    assertEquals("the limit is reached", one, one.toggle("b", limit = 1))
    assertEquals(emptyList<String>(), one.toggle("a", limit = 1).selectedIds)
  }

  @Test
  fun toggle_ignoresSomeoneWhoIsNotACandidate() {
    val selection =
        AssigneeSelection(slot = null, candidates = listOf(AssigneeOption("a", "A", shifts = null)))

    assertEquals(selection, selection.toggle("stranger", limit = 3))
  }

  @Test
  fun toggle_ignoresSomeoneLocked() {
    val selection =
        AssigneeSelection(
            slot = null,
            candidates = listOf(AssigneeOption("a", "A", shifts = null)),
            selectedIds = listOf("a"),
            lockedIds = setOf("a"),
        )

    assertEquals(selection, selection.toggle("a", limit = 3))
  }

  @Test
  fun selection_withSomeoneLockedButNotPicked_isRefused() {
    // They could never be picked, and saving the selection would unassign them.
    assertThrows(IllegalArgumentException::class.java) {
      AssigneeSelection(
          slot = null,
          candidates = listOf(AssigneeOption("a", "A", shifts = null)),
          lockedIds = setOf("a"),
      )
    }
  }

  private fun slot(from: Long, to: Long) =
      TimeSlot(Instant.EPOCH.plusSeconds(from * 3600), Instant.EPOCH.plusSeconds(to * 3600))
}
