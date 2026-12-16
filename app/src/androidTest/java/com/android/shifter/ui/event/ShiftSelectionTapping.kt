// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.swent.shifter.ui.components.shifts.ShiftGridTestTags
import java.time.LocalDate

/**
 * Taps the cell of the slot of [day] at [hour] on the Shift selection step of the event creation,
 * once the step scrolled it into view. performScrollTo on the cell would not do: when the event
 * runs over more days than the grid shows, it only moves the cell's row sideways, and leaves the
 * cell out of the step's view, where a tap does not reach it.
 */
fun ComposeTestRule.tapShiftSelectionSlot(day: LocalDate, hour: Int) {
  val slot = ShiftGridTestTags.slot(day, hour)
  onNodeWithTag(CreateEventFlowTestTags.step(CreateEventStep.SHIFTS))
      .performScrollToNode(hasTestTag(slot))
  onNodeWithTag(slot).performClick()
}
