// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.people

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.ui.membership.MembershipRequestItemUIState
import com.swent.shifter.ui.membership.MembershipRequestUIState
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PeopleRequestsBadgeTest {
  @get:Rule val compose = createComposeRule()

  private fun setContent(vararg statuses: MembershipRequestStatus) {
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
        .onNodeWithTag(PeopleScreenTestTags.REQUESTS_BADGE, useUnmergedTree = true)
        .assert(hasText("2"))
    compose
        .onNodeWithTag(PeopleScreenTestTags.REQUESTS_TAB)
        .assert(hasText("Requests"))
        .assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                "2 requests to review",
            )
        )
  }

  @Test
  fun requestsTab_withNothingToReview_hidesTheBadge() {
    setContent(MembershipRequestStatus.ACCEPTED, MembershipRequestStatus.REJECTED)

    compose
        .onNodeWithTag(PeopleScreenTestTags.REQUESTS_TAB)
        .assert(hasText("Requests"))
        .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    compose
        .onNodeWithTag(PeopleScreenTestTags.REQUESTS_BADGE, useUnmergedTree = true)
        .assertDoesNotExist()
  }
}
