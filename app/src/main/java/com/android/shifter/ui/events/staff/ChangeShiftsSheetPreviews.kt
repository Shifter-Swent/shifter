// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events.staff

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.shift.Shift
import com.swent.shifter.ui.event.ShiftPicking
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import java.time.ZoneOffset

// Previews of ChangeShiftsContent, kept apart from the sheet itself: they are tooling the IDE
// renders and no test ever runs, so coverage is told to leave this file alone.

@Preview
@Composable
private fun ChangeShiftsContentPreview() {
  val friday = Instant.parse("2025-06-20T15:00:00Z")
  val shifts =
      listOf(18L, 20L, 40L, 42L, 44L).map { hours ->
        val start = Instant.parse("2025-06-20T00:00:00Z").plusSeconds(hours * 3_600)
        Shift(
            eventId = "summer",
            startAt = start,
            endAt = start.plusSeconds(7_200),
            createdAt = friday,
        )
      }
  ShifterTheme {
    ChangeShiftsContent(
        state =
            ChangeShiftsUiState(
                eventId = "summer",
                event =
                    Event(
                        id = "summer",
                        organizerId = "organizer",
                        title = "Summer Festival",
                        description = "",
                        type = EventType.MUSIC,
                        startAt = friday,
                        endAt = Instant.parse("2025-06-22T11:00:00Z"),
                        location = EventLocation("Lakeside Park"),
                        createdAt = friday,
                    ),
                shiftPicking =
                    ShiftPicking(shifts, setOf(shifts[0].id, shifts[2].id, shifts[3].id)),
            ),
        onShiftPicked = {},
        onSave = {},
        onCancel = {},
        zone = ZoneOffset.UTC,
    )
  }
}
