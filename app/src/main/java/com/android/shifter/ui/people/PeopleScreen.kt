// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.people

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import com.swent.shifter.R
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.time.MinuteClock
import com.swent.shifter.ui.components.FailureSnackbar
import com.swent.shifter.ui.components.UnderlinedTab
import com.swent.shifter.ui.components.UnderlinedTabRow
import com.swent.shifter.ui.components.time.rememberNow
import com.swent.shifter.ui.membership.MembershipRequestUIState
import com.swent.shifter.ui.membership.MembershipRequestsScreen
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import kotlinx.coroutines.flow.flowOf

/** Tags of the People screen's own tabs, which switch between participants and requests. */
object PeopleScreenTestTags {
  const val PARTICIPANTS_TAB = "PeopleParticipantsTab"
  const val REQUESTS_TAB = "PeopleRequestsTab"
  const val REPORTS_TAB = "PeopleReportsTab"
  const val UPDATE_PROGRESS = "PeopleUpdateProgress"
}

/** The tabs of the People screen, in their order. */
enum class PeopleTab {
  PARTICIPANTS,
  REQUESTS,
  REPORTS,
}

/**
 * What the organizer does from the Reports tab.
 *
 * @property actions what they do with a report, from its card.
 * @property onRetry reads the reports again after they could not be read.
 * @property onNoticeShown called once the oldest notice of [ReportsUiState.notices] was shown.
 */
data class ReportsCallbacks(
    val actions: ReportActions = ReportActions(),
    val onRetry: () -> Unit = {},
    val onNoticeShown: () -> Unit = {},
)

/**
 * The organizer's People tab: the event's participants by team, the requests to join it, and the
 * messages reported in it. It is a page of the event's tabs, which draw the bars around it.
 *
 * @param onReloadParticipants reloads the participants, on retry and whenever the organizer comes
 *   back to their tab, so a request accepted meanwhile shows its volunteer.
 * @param onAppointManager called with the id of a team and of the member the organizer confirmed as
 *   its manager, after tapping their card.
 * @param onRemoveManager called with the id of a team whose manager the organizer confirmed to
 *   remove, after tapping their card.
 * @param onMoveToTeam called with a participant and the team the organizer moves them to, after
 *   picking it from their card.
 * @param eventTitle the event's name, which the reported messages are said to be from.
 * @param onManagerChangeFailureShown called once a failed change of manager has been reported.
 * @param reports the messages reported in the event; their count shows on the Reports tab.
 * @param onSelectTeam called with the team whose requests to show, or null for all of them.
 * @param clock moves on the time the requests are dated from, so "applied just now" ages with the
 *   screen open.
 * @param initialTab the tab shown first, such as the requests for a notification of new ones; the
 *   tab picked afterwards survives a configuration change.
 * @param onMoveFailureShown called once the Snackbar said that a move failed or needs a connection.
 * @param onDecisionFailureShown called once the Snackbar said that accepting or rejecting a request
 *   failed or needs a connection.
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
    onManagerChangeFailureShown: () -> Unit,
    onSelectTeam: (String?) -> Unit,
    clock: MinuteClock,
    modifier: Modifier = Modifier,
    reports: ReportsUiState = ReportsUiState(isLoading = false),
    reportsCallbacks: ReportsCallbacks = ReportsCallbacks(),
    initialTab: PeopleTab = PeopleTab.PARTICIPANTS,
    onMoveFailureShown: () -> Unit = {},
    onDecisionFailureShown: () -> Unit = {},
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
  val updateNeedsConnection = stringResource(R.string.participants_manager_needs_connection)
  val retry = stringResource(R.string.retry)
  val queued = reports.notices.firstOrNull()
  val notice = queued?.let { noticeText(it.notice) }
  // Keyed by the id of the oldest notice, so each is shown once, whole, then the next one.
  LaunchedEffect(queued?.id) {
    if (notice == null) return@LaunchedEffect
    snackbarHostState.showSnackbar(notice)
    reportsCallbacks.onNoticeShown()
  }
  // In a Snackbar, so it shows wherever the list is scrolled.
  LaunchedEffect(participants.managerChangeFailure) {
    val failure = participants.managerChangeFailure ?: return@LaunchedEffect
    if (!failure.canRetry) {
      snackbarHostState.showSnackbar(
          if (failure.needsConnection) updateNeedsConnection else updateRefused
      )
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
  // A failed move or decision keeps the list, and is said in the same Snackbar.
  FailureSnackbar(
      failure = participants.moveFailure,
      message =
          stringResource(
              if (participants.moveFailure?.target?.needsConnection == true)
                  R.string.participants_move_needs_connection
              else R.string.participants_move_failed
          ),
      hostState = snackbarHostState,
      onShown = onMoveFailureShown,
      onRetry = { onMoveToTeam(it.userId, it.teamId) },
  )
  FailureSnackbar(
      failure = uiState.decisionFailure,
      message =
          stringResource(
              uiState.decisionFailure?.target?.message ?: R.string.membership_requests_error_unknown
          ),
      hostState = snackbarHostState,
      onShown = onDecisionFailureShown,
      onRetry = {
        if (it.status == MembershipRequestStatus.ACCEPTED) onAccept(it.userId)
        else onReject(it.userId)
      },
  )
  // Only for its Snackbar: the bars are the event's, around the page.
  Scaffold(
      modifier = modifier,
      containerColor = colors.background,
      snackbarHost = { SnackbarHost(snackbarHostState) },
  ) { padding ->
    Column(Modifier.fillMaxSize().padding(padding)) {
      PeopleTabs(
          selected = selectedTab,
          reviewCount = uiState.reviewCount,
          reportCount = reports.messages.size,
          onSelect = {
            if (it == PeopleTab.PARTICIPANTS && selectedTab != PeopleTab.PARTICIPANTS)
                onReloadParticipants()
            selectedTab = it
          },
      )
      when (selectedTab) {
        PeopleTab.PARTICIPANTS -> {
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
        }
        PeopleTab.REQUESTS ->
            MembershipRequestsScreen(
                uiState,
                onAccept,
                onReject,
                onRetry,
                onSelectTeam,
                now = rememberNow(clock),
                modifier = Modifier.weight(1f),
            )
        PeopleTab.REPORTS ->
            ReportsTab(
                reports,
                eventTitle,
                actions = reportsCallbacks.actions,
                onRetry = reportsCallbacks.onRetry,
                modifier = Modifier.weight(1f),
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

/** The text of the Snackbar that tells the organizer of [notice]. */
@Composable
private fun noticeText(notice: ReportNotice): String {
  val unnamed = stringResource(R.string.reports_unnamed)
  return when (notice) {
    ReportNotice.DismissFailed -> stringResource(R.string.reports_dismiss_failed)
    ReportNotice.MessageDeleted -> stringResource(R.string.reports_message_deleted)
    ReportNotice.DeleteFailed -> stringResource(R.string.reports_delete_failed)
    is ReportNotice.SenderRemoved ->
        stringResource(R.string.reports_member_removed, notice.name ?: unnamed)
    is ReportNotice.RemoveFailed ->
        stringResource(R.string.reports_remove_failed, notice.name ?: unnamed)
    is ReportNotice.RemoveNeedsConnection ->
        stringResource(R.string.reports_remove_needs_connection, notice.name ?: unnamed)
    is ReportNotice.SenderGone ->
        stringResource(R.string.reports_sender_gone, notice.name ?: unnamed)
  }
}

/**
 * Underlined tabs sharing the width, followed by the full-width divider, like the My Events tabs.
 * The Requests tab shows how many requests are left to review, [reviewCount], and the Reports tab
 * how many messages are reported, [reportCount], each unless there is none.
 */
@Composable
private fun PeopleTabs(
    selected: PeopleTab,
    reviewCount: Int,
    reportCount: Int,
    onSelect: (PeopleTab) -> Unit,
) {
  UnderlinedTabRow {
    PeopleTab.entries.forEach { tab ->
      val (label, tag) =
          when (tab) {
            PeopleTab.PARTICIPANTS ->
                stringResource(R.string.people_tab_participants) to
                    PeopleScreenTestTags.PARTICIPANTS_TAB
            PeopleTab.REQUESTS ->
                stringResource(R.string.people_tab_requests) to PeopleScreenTestTags.REQUESTS_TAB
            PeopleTab.REPORTS ->
                stringResource(R.string.people_tab_reports) to PeopleScreenTestTags.REPORTS_TAB
          }
      val badgeCount =
          when (tab) {
            PeopleTab.PARTICIPANTS -> 0
            PeopleTab.REQUESTS -> reviewCount
            PeopleTab.REPORTS -> reportCount
          }
      val badgeDescription =
          when (tab) {
            PeopleTab.PARTICIPANTS -> null
            PeopleTab.REQUESTS ->
                pluralStringResource(R.plurals.people_requests_to_review, badgeCount, badgeCount)
            PeopleTab.REPORTS ->
                pluralStringResource(R.plurals.reports_tab_badge, badgeCount, badgeCount)
          }
      UnderlinedTab(
          label = label,
          isSelected = tab == selected,
          onClick = { onSelect(tab) },
          width = Dp.Unspecified,
          modifier = Modifier.weight(1f).testTag(tag),
          badgeCount = badgeCount,
          badgeDescription = badgeDescription,
      )
    }
  }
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
        onManagerChangeFailureShown = {},
        onSelectTeam = {},
        clock =
            object : MinuteClock {
              override fun now(): Instant = Instant.EPOCH

              override val ticks = flowOf(Instant.EPOCH)
            },
    )
  }
}
