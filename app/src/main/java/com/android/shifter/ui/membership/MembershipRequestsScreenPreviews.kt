// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.membership

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant

@Preview
@Composable
private fun MembershipRequestsScreenPreview() {
  val request =
      MembershipRequest(
          id = "alice",
          userId = "alice",
          teamId = "bar",
          availability = listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(3600))),
          createdAt = Instant.EPOCH,
      )
  ShifterTheme {
    MembershipRequestsScreen(
        MembershipRequestUIState(
            requests =
                listOf(
                    MembershipRequestItemUIState(request, "Alice Martin", teamName = "Bar"),
                    MembershipRequestItemUIState(
                        request.copy(
                            id = "bob",
                            userId = "bob",
                            status = MembershipRequestStatus.ACCEPTED,
                        ),
                        "Bob Rossi",
                        teamName = "Bar",
                    ),
                ),
            isLoading = false,
            teams = listOf(RequestTeam("bar", "Bar")),
        ),
        onAccept = {},
        onReject = {},
        onRetry = {},
        onSelectTeamFilter = {},
        now = Instant.EPOCH.plusSeconds(2 * 3600),
    )
  }
}
