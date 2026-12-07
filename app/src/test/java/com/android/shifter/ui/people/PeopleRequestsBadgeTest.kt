// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.people

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.time.FakeMinuteClock
import com.swent.shifter.ui.membership.MembershipRequestItemUIState
import com.swent.shifter.ui.membership.MembershipRequestUIState
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Duration
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PeopleRequestsBadgeTest {
  @get:Rule val compose = createComposeRule()

  private fun setContent(
      vararg statuses: MembershipRequestStatus,
      clock: FakeMinuteClock = FakeMinuteClock(),
      initialTab: PeopleTab = PeopleTab.PARTICIPANTS,
  ) {
    val requests = statuses.mapIndexed { index, status ->
      MembershipRequestItemUIState(
          MembershipRequest(
              id = "$index",
              userId = "$index",
              teamId = "bar",
              availability =
                  listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(3600))),
              status = status,
              createdAt = Instant.EPOCH,
          ),
          "Volunteer $index",
      )
    }
    compose.setContent {
      ShifterTheme {
        PeopleScreen(
            uiState = MembershipRequestUIState(requests = requests, isLoading = false),
            onAccept = {},
            onReject = {},
            onRetry = {},
            participants = ParticipantsUiState(),
            onReloadParticipants = {},
            onAppointManager = { _, _ -> },
            onRemoveManager = {},
            onMoveToTeam = { _, _ -> },
            eventTitle = "Festival",
            onBack = {},
            onNavigate = {},
            onManagerChangeFailureShown = {},
            onSelectTeam = {},
            clock = clock,
            initialTab = initialTab,
        )
      }
    }
  }

  @Test
  fun requestsTab_withRequestsToReview_showsTheirCount() {
    setContent(
        MembershipRequestStatus.PENDING,
        MembershipRequestStatus.PENDING,
        MembershipRequestStatus.ACCEPTED,
    )

    compose
        .onNodeWithTag(PeopleScreenTestTags.REQUESTS_TAB)
        .assert(hasText("Requests"))
        .assert(hasContentDescription("2 requests to review"))
  }

  @Test
  fun requests_whenTheClockMovesOn_ageWhenTheyWereApplied() {
    val clock = FakeMinuteClock(Instant.EPOCH)
    setContent(MembershipRequestStatus.PENDING, clock = clock, initialTab = PeopleTab.REQUESTS)
    compose.onNodeWithText("applied just now", substring = true).assertExists()

    clock.advance(Duration.ofMinutes(5))

    compose.onNodeWithText("applied 5 min ago", substring = true).assertExists()
  }

  @Test
  fun requestsTab_withNothingToReview_hidesTheBadge() {
    setContent(MembershipRequestStatus.ACCEPTED, MembershipRequestStatus.REJECTED)

    compose
        .onNodeWithTag(PeopleScreenTestTags.REQUESTS_TAB)
        .assert(hasText("Requests"))
        .assert(hasContentDescription("0 requests to review").not())
        .assert(hasText("0").not())
  }
}
