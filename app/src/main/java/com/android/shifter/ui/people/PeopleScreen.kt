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
import com.swent.shifter.ui.membership.JustRejected
import com.swent.shifter.ui.membership.MembershipRequestUIState
import com.swent.shifter.ui.membership.MembershipRequestsScreen
import com.swent.shifter.ui.membership.RequestTeamFilter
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
 * @property onRemovalNeedsConnectionShown called once the Snackbar said that removing a sender
 *   needs a connection.
 */
data class ReportsCallbacks(
    val actions: ReportActions = ReportActions(),
    val onRetry: () -> Unit = {},
    val onNoticeShown: () -> Unit = {},
    val onRemovalNeedsConnectionShown: () -> Unit = {},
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
 * @param onManagerChangeFailureShown called once the Snackbar said that a change of manager failed
 *   or needs a connection.
 * @param reports the messages reported in the event; their count shows on the Reports tab.
 * @param onSelectTeamFilter called with which requests to show: of every team, of one, or of no
 *   team.
 * @param clock moves on the time the requests are dated from, so "applied just now" ages with the
 *   screen open.
 * @param initialTab the tab shown first, such as the requests for a notification of new ones; the
 *   tab picked afterwards survives a configuration change.
 * @param onMoveFailureShown called once the Snackbar said that a move failed or needs a connection.
 * @param onDecisionFailureShown called once the Snackbar said that accepting or rejecting a request
 *   failed or needs a connection.
 * @param onUndoRejection called with the volunteer whose rejection is undone.
 * @param onRejectionShown called with the rejection whose offer to undo has been shown, whether it
 *   was taken, ignored or cut short, e.g. by a rotation, so it never comes back later.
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
    onSelectTeamFilter: (RequestTeamFilter) -> Unit,
    clock: MinuteClock,
    modifier: Modifier = Modifier,
    reports: ReportsUiState = ReportsUiState(isLoading = false),
    reportsCallbacks: ReportsCallbacks = ReportsCallbacks(),
    initialTab: PeopleTab = PeopleTab.PARTICIPANTS,
    onMoveFailureShown: () -> Unit = {},
    onDecisionFailureShown: () -> Unit = {},
    onUndoRejection: (String) -> Unit = {},
    onRejectionShown: (JustRejected) -> Unit = {},
) {
  val colors = MaterialTheme.colorScheme
  var selectedTab by rememberSaveable { mutableStateOf(initialTab) }
  // The card tapped, as ids so it survives a configuration change and a reload of the list.
  var selection by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
  // The participant being moved, by id for the same reasons.
  var moving by rememberSaveable { mutableStateOf<String?>(null) }
  val snackbarHostState = remember { SnackbarHostState() }
  val queued = reports.notices.firstOrNull()
  val notice = queued?.let { noticeText(it.notice) }
  // A failure of an action is said at once (#1107): a notice gives way to it, its Snackbar going
  // away unfinished, and is shown again, whole, once the failure has been said.
  val failurePending =
      participants.managerChangeFailure != null ||
          participants.moveFailure != null ||
          uiState.decisionFailure != null ||
          reports.removalNeedsConnection != null
  // Keyed by the id of the oldest notice, so each is shown once, whole, then the next one.
  LaunchedEffect(queued?.id, failurePending) {
    if (notice == null || failurePending) return@LaunchedEffect
    snackbarHostState.showSnackbar(notice)
    reportsCallbacks.onNoticeShown()
  }
  ActionFailures(
      participants = participants,
      requests = uiState,
      reports = reports,
      hostState = snackbarHostState,
      callbacks =
          FailureCallbacks(
              onAppointManager = onAppointManager,
              onRemoveManager = onRemoveManager,
              onMoveToTeam = onMoveToTeam,
              onAccept = onAccept,
              onReject = onReject,
              onUndoRejection = onUndoRejection,
              onManagerChangeFailureShown = onManagerChangeFailureShown,
              onMoveFailureShown = onMoveFailureShown,
              onDecisionFailureShown = onDecisionFailureShown,
              onRemovalNeedsConnectionShown = reportsCallbacks.onRemovalNeedsConnectionShown,
          ),
  )
  RejectionSnackbar(uiState.justRejected, snackbarHostState, onUndoRejection, onRejectionShown)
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
                onSelectTeamFilter,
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

/** What [ActionFailures] calls: a Retry runs the action again, and each `on…Shown` forgets it. */
private data class FailureCallbacks(
    val onAppointManager: (teamId: String, userId: String) -> Unit,
    val onRemoveManager: (teamId: String) -> Unit,
    val onMoveToTeam: (userId: String, teamId: String) -> Unit,
    val onAccept: (String) -> Unit,
    val onReject: (String) -> Unit,
    val onUndoRejection: (String) -> Unit,
    val onManagerChangeFailureShown: () -> Unit,
    val onMoveFailureShown: () -> Unit,
    val onDecisionFailureShown: () -> Unit,
    val onRemovalNeedsConnectionShown: () -> Unit,
)

/**
 * Says each failed action of the People screen in its Snackbar of [hostState], at once, each
 * replacing the one shown: a change of manager, a move, a decision on a request, or a removal of a
 * reported sender, whether it failed or needs a connection. The list stays as it is, wherever it is
 * scrolled.
 */
@Composable
private fun ActionFailures(
    participants: ParticipantsUiState,
    requests: MembershipRequestUIState,
    reports: ReportsUiState,
    hostState: SnackbarHostState,
    callbacks: FailureCallbacks,
) {
  val managerChange = participants.managerChangeFailure
  FailureSnackbar(
      failure = managerChange,
      message =
          stringResource(
              when {
                managerChange?.target?.needsConnection == true ->
                    R.string.participants_manager_needs_connection
                managerChange?.retryable == false -> R.string.participants_manager_update_refused
                else -> R.string.participants_manager_update_failed
              }
          ),
      hostState = hostState,
      onShown = callbacks.onManagerChangeFailureShown,
      onRetry = {
        if (it.managerId == null) callbacks.onRemoveManager(it.teamId)
        else callbacks.onAppointManager(it.teamId, it.managerId)
      },
  )
  FailureSnackbar(
      failure = participants.moveFailure,
      message =
          stringResource(
              if (participants.moveFailure?.target?.needsConnection == true)
                  R.string.participants_move_needs_connection
              else R.string.participants_move_failed
          ),
      hostState = hostState,
      onShown = callbacks.onMoveFailureShown,
      onRetry = { callbacks.onMoveToTeam(it.userId, it.teamId) },
  )
  FailureSnackbar(
      failure = requests.decisionFailure,
      message =
          stringResource(
              requests.decisionFailure?.target?.message
                  ?: R.string.membership_requests_error_unknown
          ),
      hostState = hostState,
      onShown = callbacks.onDecisionFailureShown,
      onRetry = {
        when (it.status) {
          MembershipRequestStatus.ACCEPTED -> callbacks.onAccept(it.userId)
          MembershipRequestStatus.REJECTED -> callbacks.onReject(it.userId)
          // An undo that failed is tried again as an undo, never as a rejection (#200).
          MembershipRequestStatus.PENDING -> callbacks.onUndoRejection(it.userId)
        }
      },
  )
  FailureSnackbar(
      failure = reports.removalNeedsConnection,
      message =
          stringResource(
              R.string.reports_remove_needs_connection,
              reports.removalNeedsConnection?.target?.name
                  ?: stringResource(R.string.reports_unnamed),
          ),
      hostState = hostState,
      onShown = callbacks.onRemovalNeedsConnectionShown,
  )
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
        onSelectTeamFilter = {},
        clock =
            object : MinuteClock {
              override fun now(): Instant = Instant.EPOCH

              override val ticks = flowOf(Instant.EPOCH)
            },
    )
  }
}

/**
 * Offers to undo [rejected] in a snackbar of [host] (#200), right after the tap, where a mistake is
 * noticed: the card has already moved into the decided requests. It is the only way to undo a
 * rejection, so the decided rows stay light.
 */
@Composable
private fun RejectionSnackbar(
    rejected: JustRejected?,
    host: SnackbarHostState,
    onUndo: (String) -> Unit,
    onShown: (JustRejected) -> Unit,
) {
  val unnamed = stringResource(R.string.participants_unknown_volunteer)
  val message = rejected?.let {
    stringResource(R.string.membership_requests_rejected, it.displayName ?: unnamed)
  }
  val undo = stringResource(R.string.membership_requests_undo)
  LaunchedEffect(rejected) {
    if (rejected == null || message == null) return@LaunchedEffect
    // With an action, the default duration is indefinite, and it would never go away.
    // Said shown even when the effect is cancelled, by a rotation or by leaving People, so the
    // offer never comes back long after the rejection. With the rejection it was about, so cutting
    // it short for a newer one leaves that one alone.
    val result =
        try {
          host.showSnackbar(message, actionLabel = undo, duration = SnackbarDuration.Long)
        } finally {
          onShown(rejected)
        }
    if (result == SnackbarResult.ActionPerformed) onUndo(rejected.userId)
  }
}
