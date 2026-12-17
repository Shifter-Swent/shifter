// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.shift.slotOf
import com.swent.shifter.model.team.Team
import com.swent.shifter.ui.team.CreateTeamUiState
import com.swent.shifter.ui.team.TeamIcon
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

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

/** The teams of the draft, as Teams lists them. */
private val TEAMS =
    listOf(
        Team(
            id = "logistics",
            eventId = "",
            name = "Logistics",
            description = "Set up the site and bring in the equipment.",
            icon = TeamIcon.TRUCK.id,
            createdAt = Instant.EPOCH,
        ),
        Team(
            id = "bar",
            eventId = "",
            name = "Bar",
            description = "Serve drinks at the main stage.",
            icon = TeamIcon.WINE.id,
            createdAt = Instant.EPOCH,
        ),
    )

@Preview(showBackground = true)
@Composable
private fun CreateEventTeamsPreview() {
  ShifterTheme {
    CreateEventFlowContent(
        step = CreateEventStep.TEAMS,
        state = FILLED,
        actions = CreateEventActions(),
        flowActions = CreateEventFlowActions(),
        teams =
            CreateEventTeamsUiState(
                teams = TEAMS,
                form = CreateTeamUiState(name = "Kitchen", icon = TeamIcon.CHEF_HAT.id),
            ),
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
        teams = CreateEventTeamsUiState(teams = TEAMS, form = null),
        shifts = SHIFTS,
    )
  }
}

/** The first three days of the event, with the afternoons of the first two open. */
private val SHIFTS =
    ZoneId.of("Europe/Zurich").let { zone ->
      val first = LocalDate.of(2027, 7, 21)
      val start = first.atTime(14, 0).atZone(zone).toInstant()
      val end = first.plusDays(5).atTime(23, 30).atZone(zone).toInstant()
      val slots =
          (0L..1L).flatMap { day -> listOf(14, 16).map { slotOf(first.plusDays(day), it, zone) } }
      ShiftSelectionUiState(
          zone = zone,
          period = start..end,
          days = (0L..5L).map { first.plusDays(it) },
          slots = slots.toSet(),
          slotDays = 2,
      )
    }

@Preview(showBackground = true)
@Composable
private fun CreateEventShiftsPreview() {
  ShifterTheme {
    CreateEventFlowContent(
        step = CreateEventStep.SHIFTS,
        state = FILLED,
        actions = CreateEventActions(),
        flowActions = CreateEventFlowActions(),
        shifts = SHIFTS,
    )
  }
}
