// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.membership

import android.content.Context
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.R
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.ui.components.TeamFilterMenuTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

// Tall enough for a few cards, which the lazy list would not compose below the screen.
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h1600dp")
class MembershipRequestsScreenTest {
  @get:Rule val compose = createComposeRule()

  private val picked = mutableListOf<RequestTeamFilter>()
  private var retries = 0

  private fun setContent(state: MembershipRequestUIState, now: Instant = NOW) {
    compose.setContent {
      ShifterTheme {
        MembershipRequestsScreen(
            uiState = state,
            onAccept = {},
            onReject = {},
            onRetry = { retries++ },
            onSelectTeamFilter = { picked += it },
            now = now,
            zone = ZoneOffset.UTC,
        )
      }
    }
  }

  private fun tag(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)

  @Test
  fun sections_showTheirCounts() {
    setContent(
        state(
            item("alice"),
            item("bob", status = MembershipRequestStatus.ACCEPTED),
            item("carol", status = MembershipRequestStatus.REJECTED),
        )
    )

    compose
        .onNodeWithTag(MembershipRequestsTestTags.TO_REVIEW)
        .assert(hasText("To review"))
        .assert(hasText("1"))
    compose
        .onNodeWithTag(MembershipRequestsTestTags.DECIDED)
        .assert(hasText("Decided"))
        .assert(hasText("2"))
  }

  @Test
  fun sections_withOnlyPendingRequests_hidesDecided() {
    setContent(state(item("alice")))

    compose.onNodeWithTag(MembershipRequestsTestTags.TO_REVIEW).assertIsDisplayed()
    compose.onNodeWithTag(MembershipRequestsTestTags.DECIDED).assertDoesNotExist()
  }

  @Test
  fun sections_withOnlyDecidedRequests_hidesToReview() {
    setContent(state(item("bob", status = MembershipRequestStatus.ACCEPTED)))

    compose.onNodeWithTag(MembershipRequestsTestTags.TO_REVIEW).assertDoesNotExist()
    compose.onNodeWithTag(MembershipRequestsTestTags.DECIDED).assertIsDisplayed()
  }

  @Test
  fun pendingCard_showsInitialsTeamAndWhenApplied_withoutAStatus() {
    setContent(state(item("alice", name = "Alice Martin", appliedBefore = Duration.ofHours(2))))

    tag(MembershipRequestsTestTags.avatar("alice")).assertIsDisplayed()
    compose.onNodeWithText("Bar · applied 2 h ago").assertIsDisplayed()
    tag(MembershipRequestsTestTags.status("alice")).assertDoesNotExist()
  }

  @Test
  fun pendingCard_saysWhenTheVolunteerApplied() {
    setContent(
        state(
            item("a", team = null, appliedBefore = Duration.ofSeconds(20)),
            item("b", team = null, appliedBefore = Duration.ofMinutes(5)),
            item("c", team = null, appliedBefore = Duration.ofHours(20)),
            item("d", team = null, appliedBefore = Duration.ofDays(3)),
        )
    )

    compose.onNodeWithText("applied just now").assertExists()
    compose.onNodeWithText("applied 5 min ago").assertExists()
    // 20 hours before Saturday 14:00 is Friday 18:00.
    compose.onNodeWithText("applied yesterday").assertExists()
    compose.onNodeWithText("applied 3 days ago").assertExists()
  }

  @Test
  fun pendingCard_appliedEarlierTheSameDay_saysTheHours() {
    setContent(state(item("alice", team = null, appliedBefore = Duration.ofHours(2))))

    compose.onNodeWithText("applied 2 h ago").assertExists()
  }

  @Test
  fun pendingCard_appliedJustBeforeMidnight_saysTheMinutes() {
    // 23:30 the day before, seen at 00:10: another day, but only 40 minutes ago.
    val midnight = Instant.parse("2026-06-21T00:00:00Z")
    setContent(
        state(item("alice", team = null, appliedAt = midnight.minus(Duration.ofMinutes(30)))),
        now = midnight.plus(Duration.ofMinutes(10)),
    )

    compose.onNodeWithText("applied 40 min ago").assertExists()
  }

  @Test
  fun acceptButton_namesTheTeam() {
    setContent(state(item("alice")))

    compose
        .onNodeWithTag(MembershipRequestsTestTags.acceptButton("alice"))
        .assert(hasText("Accept into Bar"))
  }

  @Test
  fun acceptButton_withAnUnknownTeam_saysAccept() {
    setContent(state(item("alice", team = null)))

    compose
        .onNodeWithTag(MembershipRequestsTestTags.acceptButton("alice"))
        .assert(hasText("Accept"))
  }

  @Test
  fun pendingCard_ofNoTeam_saysNoTeam_andAccepts() {
    setContent(
        state(item("alice", team = null, teamId = null, appliedBefore = Duration.ofHours(2)))
    )

    compose.onNodeWithText("No team · applied 2 h ago").assertIsDisplayed()
    compose
        .onNodeWithTag(MembershipRequestsTestTags.acceptButton("alice"))
        .assert(hasText("Accept"))
  }

  @Test
  fun decidedRow_ofNoTeam_saysNoTeam() {
    setContent(
        state(item("bob", team = null, teamId = null, status = MembershipRequestStatus.ACCEPTED))
    )

    compose
        .onNodeWithTag(MembershipRequestsTestTags.decided("bob"))
        .assert(hasText("No team · Fri 19 - Sat 20"))
  }

  @Test
  fun decidedRow_showsTeamDaysAndStatus() {
    setContent(state(item("bob", name = "Bob Rossi", status = MembershipRequestStatus.ACCEPTED)))

    compose
        .onNodeWithTag(MembershipRequestsTestTags.decided("bob"))
        .assert(hasText("Bob Rossi"))
        .assert(hasText("Bar · Fri 19 - Sat 20"))
    tag(MembershipRequestsTestTags.status("bob")).assert(hasText("Accepted"))
    tag(MembershipRequestsTestTags.avatar("bob")).assertExists()
  }

  @Test
  fun decidedRow_withoutTeamNorShifts_showsOnlyTheName() {
    setContent(
        state(
            item("bob", team = null, status = MembershipRequestStatus.REJECTED, withShifts = false)
        )
    )

    compose.onNodeWithTag(MembershipRequestsTestTags.decided("bob")).assert(hasText("bob Smith"))
    compose.onNodeWithText("·", substring = true).assertDoesNotExist()
    tag(MembershipRequestsTestTags.status("bob")).assert(hasText("Rejected"))
  }

  @Test
  fun teamFilter_pickingATeam_selectsIt() {
    setContent(state(item("alice")))

    compose.onNodeWithTag(TeamFilterMenuTestTags.MENU).performClick()
    compose.onNodeWithTag(MembershipRequestsTestTags.teamFilter("desk")).performClick()

    assertEquals(listOf<RequestTeamFilter>(RequestTeamFilter.Team("desk")), picked)
  }

  @Test
  fun teamFilter_withARequestOfNoTeam_offersNoTeam_andPicksIt() {
    setContent(state(item("alice"), item("bob", team = null, teamId = null)))

    compose.onNodeWithTag(TeamFilterMenuTestTags.MENU).performClick()
    compose
        .onNodeWithTag(MembershipRequestsTestTags.TEAM_FILTER_NO_TEAM)
        .assert(hasText("No team"))
        .performClick()

    assertEquals(listOf<RequestTeamFilter>(RequestTeamFilter.NoTeam), picked)
  }

  @Test
  fun teamFilter_withoutARequestOfNoTeam_offersOnlyTheTeams() {
    setContent(state(item("alice")))

    compose.onNodeWithTag(TeamFilterMenuTestTags.MENU).performClick()

    compose.onNodeWithTag(MembershipRequestsTestTags.teamFilter("desk")).assertIsDisplayed()
    compose.onNodeWithTag(MembershipRequestsTestTags.TEAM_FILTER_NO_TEAM).assertDoesNotExist()
  }

  @Test
  fun teamFilter_onNoTeam_showsItsRequestsAndSaysNoTeam() {
    setContent(
        state(item("alice"), item("bob", team = null, teamId = null))
            .copy(teamFilter = RequestTeamFilter.NoTeam)
    )

    compose.onNodeWithTag(TeamFilterMenuTestTags.MENU).assert(hasText("No team"))
    compose.onNodeWithTag(MembershipRequestsTestTags.card("bob")).assertIsDisplayed()
    compose.onNodeWithTag(MembershipRequestsTestTags.card("alice")).assertDoesNotExist()
  }

  @Test
  fun teamFilter_pickingAllTeams_selectsAll() {
    setContent(state(item("alice")).copy(teamFilter = RequestTeamFilter.Team("desk")))

    compose.onNodeWithTag(TeamFilterMenuTestTags.MENU).performClick()
    compose.onNodeWithTag(MembershipRequestsTestTags.TEAM_FILTER_ALL).performClick()

    assertEquals(listOf<RequestTeamFilter>(RequestTeamFilter.All), picked)
  }

  @Test
  fun teamFilter_withoutTeamsButAFilterOn_staysToClearIt() {
    setContent(
        state(item("alice", team = null, teamId = null))
            .copy(teams = emptyList(), teamFilter = RequestTeamFilter.NoTeam)
    )
    compose.onNodeWithTag(TeamFilterMenuTestTags.MENU).performClick()
    compose.onNodeWithTag(MembershipRequestsTestTags.TEAM_FILTER_ALL).performClick()

    assertEquals(listOf<RequestTeamFilter>(RequestTeamFilter.All), picked)
  }

  @Test
  fun teamFilter_onATeamTheTeamsDoNotList_staysToClearIt() {
    // A deleted team, or teams read from a cache that does not have them yet.
    setContent(
        state(item("alice", team = null, teamId = "gone"))
            .copy(teams = emptyList(), teamFilter = RequestTeamFilter.Team("gone"))
    )
    compose.onNodeWithTag(TeamFilterMenuTestTags.MENU).performClick()
    compose.onNodeWithTag(MembershipRequestsTestTags.TEAM_FILTER_ALL).performClick()

    assertEquals(listOf<RequestTeamFilter>(RequestTeamFilter.All), picked)
  }

  @Test
  fun teamFilter_withoutTeams_isHidden() {
    setContent(state(item("alice")).copy(teams = emptyList()))

    compose.onNodeWithTag(MembershipRequestsTestTags.TO_REVIEW).assertIsDisplayed()
    compose.onNodeWithTag(TeamFilterMenuTestTags.MENU).assertDoesNotExist()
  }

  @Test
  fun teamFilter_withOnlyDecidedRequests_sitsInTheirHeader() {
    setContent(state(item("bob", status = MembershipRequestStatus.ACCEPTED)))

    compose.onNodeWithTag(TeamFilterMenuTestTags.MENU).assertIsDisplayed()
  }

  @Test
  fun teamFilter_withATeamWithoutRequests_saysSoAndKeepsTheFilter() {
    setContent(state(item("alice")).copy(teamFilter = RequestTeamFilter.Team("desk")))

    compose.onNodeWithText("No requests for this team.").assertIsDisplayed()
    compose.onNodeWithTag(TeamFilterMenuTestTags.MENU).assert(hasText("Welcome desk"))
    compose.onNodeWithTag(MembershipRequestsTestTags.TO_REVIEW).assertDoesNotExist()
  }

  @OptIn(ExperimentalTestApi::class)
  @Test
  fun decidedRow_offersTheRefreshAction() {
    setContent(state(item("bob", status = MembershipRequestStatus.ACCEPTED)))

    compose
        .onNodeWithTag(MembershipRequestsTestTags.decided("bob"))
        .performCustomAccessibilityActionWithLabel("Refresh")

    compose.runOnIdle { assertEquals(1, retries) }
  }

  @OptIn(ExperimentalTestApi::class)
  @Test
  fun noRequestsForTheTeam_offersTheRefreshAction() {
    setContent(state(item("alice")).copy(teamFilter = RequestTeamFilter.Team("desk")))

    compose
        .onNodeWithText("No requests for this team.")
        .performCustomAccessibilityActionWithLabel("Refresh")

    compose.runOnIdle { assertEquals(1, retries) }
  }

  @Test
  fun decidedRows_showEveryDecidedRequest() {
    setContent(
        state(
            item("bob", status = MembershipRequestStatus.ACCEPTED),
            item("carol", status = MembershipRequestStatus.REJECTED),
            item("dan", status = MembershipRequestStatus.ACCEPTED),
        )
    )

    for (uid in listOf("bob", "carol", "dan")) {
      compose.onNodeWithTag(MembershipRequestsTestTags.decided(uid)).assertIsDisplayed()
    }
  }

  @Test
  fun decidedRows_offerNoUndo() {
    // A rejection is undone from the snackbar shown right after it, not from its row (#200).
    setContent(state(item("alice", status = MembershipRequestStatus.REJECTED)))
    tag(MembershipRequestsTestTags.decided("alice")).assertExists()
    compose.onNodeWithText("Undo").assertDoesNotExist()
  }

  @Test
  fun pendingCard_withoutAName_saysUnknownVolunteer() {
    setContent(state(item("alice", name = null)))

    compose.onNodeWithText(string(R.string.participants_unknown_volunteer)).assertIsDisplayed()
  }

  @Test
  fun decidedRow_withoutAName_saysUnknownVolunteer() {
    setContent(state(item("bob", name = null, status = MembershipRequestStatus.ACCEPTED)))

    compose.onNodeWithText(string(R.string.participants_unknown_volunteer)).assertIsDisplayed()
  }

  @Test
  fun loadError_showsTheMessageAndRetryLoadsAgain() {
    setContent(state().copy(errorMsg = R.string.membership_requests_error_unknown))

    compose
        .onNodeWithTag(MembershipRequestsTestTags.ERROR)
        .assertTextEquals(string(R.string.membership_requests_error_unknown))
    compose.onNodeWithTag(MembershipRequestsTestTags.RETRY).performClick()

    compose.runOnIdle { assertEquals(1, retries) }
  }

  @Test
  fun loadError_whileARequestIsDecided_disablesRetry() {
    setContent(
        state(item("alice"))
            .copy(
                errorMsg = R.string.membership_requests_error_unknown,
                processingRequestIds = setOf("alice"),
            )
    )

    compose.onNodeWithTag(MembershipRequestsTestTags.RETRY).assertIsNotEnabled()
  }

  private fun string(id: Int) = ApplicationProvider.getApplicationContext<Context>().getString(id)

  private fun state(vararg items: MembershipRequestItemUIState) =
      MembershipRequestUIState(
          requests = items.toList(),
          isLoading = false,
          hasLoaded = true,
          teams = listOf(RequestTeam("bar", "Bar"), RequestTeam("desk", "Welcome desk")),
      )

  private fun item(
      uid: String,
      name: String? = "$uid Smith",
      team: String? = "Bar",
      teamId: String? = "bar",
      status: MembershipRequestStatus = MembershipRequestStatus.PENDING,
      appliedBefore: Duration = Duration.ofHours(1),
      appliedAt: Instant = NOW.minus(appliedBefore),
      withShifts: Boolean = true,
  ): MembershipRequestItemUIState {
    val shifts = if (withShifts) listOf(FRIDAY_EVENING, SATURDAY_NOON) else emptyList()
    return MembershipRequestItemUIState(
        request =
            MembershipRequest(
                id = uid,
                userId = uid,
                teamId = teamId,
                // A request always has an availability; the shifts shown are the item's.
                availability = listOf(FRIDAY_EVENING),
                shiftIds = shifts.indices.map { "shift$it" },
                status = status,
                createdAt = appliedAt,
            ),
        displayName = name,
        shifts = shifts,
        shiftCount = shifts.size,
        teamName = team,
    )
  }

  private companion object {
    /** Saturday 20 June 2026, 14:00 UTC. */
    val NOW: Instant = Instant.parse("2026-06-20T14:00:00Z")
    val FRIDAY_EVENING =
        AvailabilitySlot(
            Instant.parse("2026-06-19T18:00:00Z"),
            Instant.parse("2026-06-19T20:00:00Z"),
        )
    val SATURDAY_NOON =
        AvailabilitySlot(
            Instant.parse("2026-06-20T12:00:00Z"),
            Instant.parse("2026-06-20T16:00:00Z"),
        )
  }
}
