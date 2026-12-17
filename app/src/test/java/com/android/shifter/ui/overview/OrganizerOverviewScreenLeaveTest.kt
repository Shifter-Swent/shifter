// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.overview

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.swent.shifter.model.time.MinuteClock
import com.swent.shifter.ui.theme.ShifterTheme
import io.mockk.every
import io.mockk.mockk
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the stateful [OrganizerOverviewScreen] wires to leave an event whose deletion goes on. */
@RunWith(RobolectricTestRunner::class)
class OrganizerOverviewScreenLeaveTest {

  @get:Rule val compose = createComposeRule()

  private val clock =
      mockk<MinuteClock> {
        every { now() } returns Instant.parse("2027-06-20T12:00:00Z")
        every { ticks } returns emptyFlow()
      }

  /** Shows the screen on [state] and returns how many times the app was told to leave. */
  private fun show(state: OrganizerOverviewUiState): () -> Int {
    var left = 0
    val viewModel =
        mockk<OrganizerOverviewViewModel>(relaxed = true) {
          every { uiState } returns MutableStateFlow(state)
        }
    compose.setContent {
      ShifterTheme {
        OrganizerOverviewScreen(
            viewModel = viewModel,
            clock = clock,
            eventTitle = "Beach cleanup",
            onAddMission = {},
            onDeleted = { left++ },
        )
      }
    }
    return { left }
  }

  @Test
  fun leave_fromTheSlowDialog_leavesTheEvent() {
    val left =
        show(
            OrganizerOverviewUiState(
                isLoading = false,
                deletion = EventDeletion.DELETING,
                deletionSlow = true,
            )
        )

    compose.onNodeWithTag(DeleteEventDialogTestTags.LEAVE_BUTTON).performClick()

    assertEquals(1, left())
  }

  @Test
  fun leave_fromTheOfflineFinishPage_leavesTheEvent() {
    val left =
        show(
            OrganizerOverviewUiState(
                isLoading = false,
                deletion = EventDeletion.UNFINISHED,
                offline = true,
            )
        )

    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_LEAVE_BUTTON)
        .performClick()

    assertEquals(1, left())
  }
}
