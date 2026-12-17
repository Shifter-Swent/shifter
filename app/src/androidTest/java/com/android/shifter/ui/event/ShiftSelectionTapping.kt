// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.swent.shifter.ui.components.shifts.ShiftGridTestTags
import java.time.LocalDate

/**
 * Taps the cell of the slot of [day] at [hour] on the Shift selection step of the event creation,
 * once it is in view. performScrollTo on the cell, and performScrollToNode on the step, which falls
 * back on it, only scroll the cell's row sideways: on a small screen, such as the CI's emulator,
 * they leave the cell below the step's view, where a tap does not reach it. So the row is scrolled
 * sideways first, then the step down by the distance from the cell's centre to its own.
 */
fun ComposeTestRule.tapShiftSelectionSlot(day: LocalDate, hour: Int) {
  val cell = onNodeWithTag(ShiftGridTestTags.slot(day, hour))
  cell.performScrollTo()
  val step = onNodeWithTag(CreateEventFlowTestTags.step(CreateEventStep.SHIFTS))
  // positionInRoot is not clipped by the step, unlike boundsInRoot, so it says how far down it is.
  val node = cell.fetchSemanticsNode()
  val cellCentre = node.positionInRoot.y + node.size.height / 2f
  val stepCentre = step.fetchSemanticsNode().boundsInRoot.center.y
  step.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, cellCentre - stepCentre) }
  waitForIdle()
  cell.performClick()
}
