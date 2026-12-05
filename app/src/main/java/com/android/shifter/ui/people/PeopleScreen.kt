// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.ui.components.ShifterNavigationBar
import com.swent.shifter.ui.components.ShifterTopBar
import com.swent.shifter.ui.components.UnderlinedTab
import com.swent.shifter.ui.components.UnderlinedTabRow
import com.swent.shifter.ui.membership.MembershipRequestUIState
import com.swent.shifter.ui.membership.MembershipRequestsScreen
import com.swent.shifter.ui.navigation.OrganizerTabs
import com.swent.shifter.ui.navigation.Tab
import com.swent.shifter.ui.theme.ShifterTheme

/** Tags of the People screen's own tabs, which switch between participants and requests. */
object PeopleScreenTestTags {
  const val PARTICIPANTS_TAB = "PeopleParticipantsTab"
  const val REQUESTS_TAB = "PeopleRequestsTab"
  /** The number of requests to review, on the Requests tab. */
  const val REQUESTS_BADGE = "PeopleRequestsBadge"
  const val UPDATE_PROGRESS = "PeopleUpdateProgress"
}

/** The tabs of the People screen, in their order. */
enum class PeopleTab {
  PARTICIPANTS,
  REQUESTS,
}

/**
 * The organizer's People tab: the event's participants by team, and the requests to join it.
 *
 * @param onReloadParticipants reloads the participants, on retry and whenever the organizer comes
 *   back to their tab, so a request accepted meanwhile shows its volunteer.
 * @param onAppointManager called with the id of a team and of the member the organizer confirmed as
 *   its manager, after tapping their card.
 * @param onRemoveManager called with the id of a team whose manager the organizer confirmed to
 *   remove, after tapping their card.
 * @param onMoveToTeam called with a participant and the team the organizer moves them to, after
 *   picking it from their card.
 * @param eventTitle the event's name, shown in the top bar.
 * @param onBack called to leave the event, from the back button of the top bar.
 * @param onManagerChangeFailureShown called once a failed change of manager has been reported.
 * @param onSelectTeam called with the team whose requests to show, or null for all of them.
 * @param initialTab the tab shown first, such as the requests for a notification of new ones; the
 *   tab picked afterwards survives a configuration change.
 */
@Composable
fun PeopleScreen(
    uiState: MembershipRequestUIState,
    onAccept: (String) -> Unit,
    onReject: (String) -> Unit,
    onRetry: () -> Unit,
    participants: ParticipantsUiState,
    onReloadParticipants: () -> Unit,
    onAppointManager: (teamId: String, userId: String) -> Unit,
    onRemoveManager: (teamId: String) -> Unit,
    onMoveToTeam: (userId: String, teamId: String) -> Unit,
    eventTitle: String,
    onBack: () -> Unit,
    onNavigate: (Tab) -> Unit,
    onManagerChangeFailureShown: () -> Unit,
    modifier: Modifier = Modifier,
    initialTab: PeopleTab = PeopleTab.PARTICIPANTS,
    onSelectTeam: (String?) -> Unit = {},
) {
  val colors = MaterialTheme.colorScheme
  var selectedTab by rememberSaveable { mutableStateOf(initialTab) }
  // The card tapped, as ids so it survives a configuration change and a reload of the list.
  var selection by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
  // The participant being moved, by id for the same reasons.
  var moving by rememberSaveable { mutableStateOf<String?>(null) }
  val snackbarHostState = remember { SnackbarHostState() }
  val updateFailed = stringResource(R.string.participants_manager_update_failed)
  val updateRefused = stringResource(R.string.participants_manager_update_refused)
  val retry = stringResource(R.string.participants_retry)
  // In a Snackbar, so it shows wherever the list is scrolled.
  LaunchedEffect(participants.managerChangeFailure) {
    val failure = participants.managerChangeFailure ?: return@LaunchedEffect
    if (!failure.canRetry) {
      snackbarHostState.showSnackbar(updateRefused)
      onManagerChangeFailureShown()
      return@LaunchedEffect
    }
    // With an action, the default duration is indefinite, and it would never go away.
    val result =
        snackbarHostState.showSnackbar(
            updateFailed,
            actionLabel = retry,
            duration = SnackbarDuration.Long,
        )
    onManagerChangeFailureShown()
    if (result == SnackbarResult.ActionPerformed) {
      if (failure.managerId == null) onRemoveManager(failure.teamId)
      else onAppointManager(failure.teamId, failure.managerId)
    }
  }
  Scaffold(
      modifier = modifier,
      containerColor = colors.background,
      topBar = { ShifterTopBar(eventTitle, onBack) },
      bottomBar = { ShifterNavigationBar(OrganizerTabs.all, OrganizerTabs.People, onNavigate) },
      snackbarHost = { SnackbarHost(snackbarHostState) },
  ) { padding ->
    Column(Modifier.fillMaxSize().padding(padding)) {
      PeopleTabs(
          selected = selectedTab,
          reviewCount = uiState.reviewCount,
          onSelect = {
            if (it == PeopleTab.PARTICIPANTS && selectedTab != PeopleTab.PARTICIPANTS)
                onReloadParticipants()
            selectedTab = it
          },
      )
      if (selectedTab == PeopleTab.PARTICIPANTS) {
        if (participants.isUpdating) {
          val updating = stringResource(R.string.participants_updating)
          LinearProgressIndicator(
              modifier =
                  Modifier.fillMaxWidth()
                      .semantics { contentDescription = updating }
                      .testTag(PeopleScreenTestTags.UPDATE_PROGRESS)
          )
        }
        ParticipantsList(
            participants,
            onReloadParticipants,
            onManagerAction = { participant, team -> selection = participant.userId to team.id },
            onMoveAction = { moving = it.userId },
            modifier = Modifier.weight(1f),
        )
      } else {
        MembershipRequestsScreen(
            uiState,
            onAccept,
            onReject,
            onRetry,
            Modifier.weight(1f),
            onSelectTeam = onSelectTeam,
        )
      }
    }
  }
  // Gone from the list since it was tapped, e.g. after a reload: there is nothing left to change.
  LaunchedEffect(selection, participants.groups) {
    val (userId, teamId) = selection ?: return@LaunchedEffect
    val group = participants.groups.firstOrNull { it.team?.id == teamId }
    if (group?.participants?.none { it.userId == userId } != false) selection = null
  }
  selection?.let { (userId, teamId) ->
    val group = participants.groups.firstOrNull { it.team?.id == teamId }
    val team = group?.team ?: return@let
    val participant = group.participants.firstOrNull { it.userId == userId } ?: return@let
    ManagerDialog(
        participant = participant,
        team = team,
        currentManager =
            group.participants.firstOrNull { it.isManager }?.takeUnless { participant.isManager },
        onConfirm = {
          if (participant.isManager) onRemoveManager(teamId) else onAppointManager(teamId, userId)
          selection = null
        },
        onDismiss = { selection = null },
    )
  }
  // Gone from a list that loaded fine, e.g. after they withdrew: there is no one left to move. A
  // list still loading or failed keeps the dialog for when it comes back. Made a manager meanwhile,
  // e.g. after a reload: a manager is never moved, so the move would always be refused.
  LaunchedEffect(moving, participants) {
    val userId = moving ?: return@LaunchedEffect
    val participant =
        participants.groups.firstNotNullOfOrNull { group ->
          group.participants.firstOrNull { it.userId == userId }
        }
    val gone = participant == null && !participants.isLoading && participants.error == null
    if (gone || participant?.isManager == true) moving = null
  }
  moving?.let { userId ->
    val group =
        participants.groups.firstOrNull { group -> group.participants.any { it.userId == userId } }
    val participant = group?.participants?.firstOrNull { it.userId == userId } ?: return@let
    MoveDialog(
        participant = participant,
        from = group.team,
        teams = participants.groups.mapNotNull { it.team },
        onConfirm = { teamId ->
          onMoveToTeam(userId, teamId)
          moving = null
        },
        onDismiss = { moving = null },
    )
  }
}

/**
 * Underlined tabs followed by the full-width divider, like the My Events tabs. The Requests tab
 * shows how many requests are left to review, [reviewCount], unless there is none.
 */
@Composable
private fun PeopleTabs(selected: PeopleTab, reviewCount: Int, onSelect: (PeopleTab) -> Unit) {
  UnderlinedTabRow {
    PeopleTab.entries.forEach { tab ->
      val (label, tag) =
          when (tab) {
            PeopleTab.PARTICIPANTS ->
                stringResource(R.string.people_tab_participants) to
                    PeopleScreenTestTags.PARTICIPANTS_TAB
            PeopleTab.REQUESTS ->
                stringResource(R.string.people_tab_requests) to PeopleScreenTestTags.REQUESTS_TAB
          }
      val badged = tab == PeopleTab.REQUESTS && reviewCount > 0
      // The count is said with the name of the tab, rather than read out as a bare number.
      val toReview =
          pluralStringResource(R.plurals.people_requests_to_review, reviewCount, reviewCount)
      UnderlinedTab(
          label = label,
          isSelected = tab == selected,
          onClick = { onSelect(tab) },
          width = 150.dp,
          modifier = Modifier.testTag(tag).semantics { if (badged) stateDescription = toReview },
          badge =
              if (badged) {
                { CountBadge(reviewCount) }
              } else null,
      )
    }
  }
}

/** The number of requests to review, white on the primary color; its tab says it to TalkBack. */
@Composable
private fun CountBadge(count: Int) {
  Text(
      text = count.toString(),
      color = MaterialTheme.colorScheme.onPrimary,
      fontSize = 11.sp,
      fontWeight = FontWeight.Bold,
      modifier =
          Modifier.clip(RoundedCornerShape(10.dp))
              .background(MaterialTheme.colorScheme.primary)
              .padding(horizontal = 6.dp, vertical = 2.dp)
              // The tab says the count with its name, so the bare number is not read again.
              .semantics { hideFromAccessibility() }
              .testTag(PeopleScreenTestTags.REQUESTS_BADGE),
  )
}

@Preview
@Composable
private fun PeopleScreenPreview() {
  ShifterTheme {
    PeopleScreen(
        uiState = MembershipRequestUIState(isLoading = false),
        onAccept = {},
        onReject = {},
        onRetry = {},
        participants = ParticipantsUiState(),
        onReloadParticipants = {},
        onAppointManager = { _, _ -> },
        onRemoveManager = {},
        onMoveToTeam = { _, _ -> },
        eventTitle = "City Marathon",
        onBack = {},
        onNavigate = {},
        onManagerChangeFailureShown = {},
    )
  }
}
