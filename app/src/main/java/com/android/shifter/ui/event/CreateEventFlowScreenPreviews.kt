// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.swent.shifter.model.event.EventType
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.LocalDate
import java.time.LocalTime

/** An event filled in up to Review. */
private val FILLED =
    CreateEventUiState(
        title = "Paléo Festival",
        description = "Six days of open-air music by the lake.",
        type = EventType.MUSIC,
        address = "Route de Saint-Cergue 312, Nyon",
        startDate = LocalDate.of(2027, 7, 21),
        startTime = LocalTime.of(14, 0),
        endDate = LocalDate.of(2027, 7, 26),
        endTime = LocalTime.of(23, 30),
    )

@Preview(showBackground = true)
@Composable
private fun CreateEventDetailsPreview() {
  ShifterTheme {
    CreateEventFlowContent(
        step = CreateEventStep.DETAILS,
        state =
            CreateEventUiState(
                title = "Paléo Festival",
                errors = setOf(EventFormError.TYPE_MISSING),
            ),
        actions = CreateEventActions(),
        flowActions = CreateEventFlowActions(),
    )
  }
}

@Preview(showBackground = true)
@Composable
private fun CreateEventReviewPreview() {
  ShifterTheme {
    CreateEventFlowContent(
        step = CreateEventStep.REVIEW,
        state = FILLED,
        actions = CreateEventActions(),
        flowActions = CreateEventFlowActions(),
    )
  }
}
