// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.team.TeamChoice
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant

// Previews of JoinEventScreen, kept apart from it: they are tooling the IDE renders and no test
// ever runs, so coverage is told to leave this file alone.

@Preview(name = "Step 1: join code")
@Composable
private fun JoinEventCodePreview() {
  ShifterTheme { JoinEventContent(JoinEventUiState(joinCode = "ABC234"), {}, {}, {}, {}, {}, {}) }
}

// The step sheet slides up from an effect, which a static preview does not run: its steps are
// previewed on their own.

@Preview(name = "Step sheet: event details", showBackground = true)
@Composable
private fun JoinEventDetailsStepPreview() {
  ShifterTheme { EventDetailsContent(PREVIEW_EVENT) }
}

@Preview(name = "Step sheet: team selection and Apply", showBackground = true)
@Composable
private fun JoinEventTeamStepPreview() {
  ShifterTheme {
    Column {
      TeamSelector(
          PREVIEW_TEAMS,
          selectedTeamId = "welcome",
          enabled = true,
          requestSent = false,
          onTeamSelected = {},
      )
      ApplyBar(
          isLoading = false,
          requestStatus = null,
          error = null,
          canApply = true,
          lacksAShift = false,
          onApply = {},
          closed = false,
          onBack = {},
      )
    }
  }
}

@Preview(name = "Step sheet: an event with no team", showBackground = true)
@Composable
private fun JoinEventNoTeamPreview() {
  ShifterTheme {
    TeamSelector(
        teams = emptyList(),
        selectedTeamId = null,
        enabled = true,
        requestSent = false,
        onTeamSelected = {},
    )
  }
}

@Preview(name = "Step sheet: request sent", showBackground = true)
@Composable
private fun JoinEventAppliedPreview() {
  ShifterTheme {
    ApplyBar(
        isLoading = false,
        requestStatus = MembershipRequestStatus.PENDING,
        error = null,
        canApply = true,
        lacksAShift = false,
        onApply = {},
        closed = false,
        onBack = {},
    )
  }
}

private val PREVIEW_EVENT =
    Event(
        organizerId = "organizer",
        title = "Solidarity collection",
        description =
            "Support a community collection. Help welcome donors, receive donations and sort " +
                "collected items with the volunteer team.",
        type = EventType.OTHER,
        startAt = Instant.parse("2026-06-22T07:30:00Z"),
        endAt = Instant.parse("2026-06-22T15:00:00Z"),
        location = EventLocation("Associations House"),
        createdAt = Instant.EPOCH,
    )

private val PREVIEW_TEAMS =
    listOf(
        TeamChoice(
            id = "welcome",
            name = "Welcome desk",
            description = "Greet donors and explain where each donation goes.",
            icon = "handshake",
        ),
        TeamChoice(
            id = "sorting",
            name = "Sorting",
            description = "Sort the collected items by category.",
            icon = "box",
        ),
    )
