// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events.staff

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.ui.components.FailureSnackbar
import com.swent.shifter.ui.events.EventBadge
import com.swent.shifter.ui.events.EventCardUi
import com.swent.shifter.ui.events.EventTab
import com.swent.shifter.ui.events.MyEventsTestTags
import com.swent.shifter.ui.events.MyEventsUiState
import com.swent.shifter.ui.events.SampleMyEvents
import com.swent.shifter.ui.events.StaffEventsViewModel
import com.swent.shifter.ui.events.components.EmptyEventsHint
import com.swent.shifter.ui.events.components.EventCardAction
import com.swent.shifter.ui.events.components.EventCardActionType
import com.swent.shifter.ui.events.components.MyEventsLayout
import com.swent.shifter.ui.theme.ShifterTheme

/**
 * [StaffEventsContent] driven by [viewModel], which owns the cards and the selected tab and
 * withdraws from events, with the Change my shifts sheet driven by [changeShiftsViewModel]. The
 * other callbacks are navigation, left to the caller.
 *
 * @param snackbarHostState shows the messages the caller sends, such as a request just sent.
 */
@Composable
fun StaffEventsScreen(
    viewModel: StaffEventsViewModel,
    changeShiftsViewModel: ChangeShiftsViewModel,
    avatarInitial: String,
    onOpenEvent: (EventCardUi) -> Unit,
    onScanQrClick: () -> Unit,
    onAvatarClick: () -> Unit,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
  val state by viewModel.uiState.collectAsState()
  val changeShifts by changeShiftsViewModel.uiState.collectAsState()
  StaffEventsContent(
      state = state,
      avatarInitial = avatarInitial,
      onTabSelected = viewModel::selectTab,
      onWithdraw = viewModel::withdraw,
      onRemoveDeleted = viewModel::removeDeletedEvent,
      onErrorShown = viewModel::onErrorShown,
      onOpenEvent = onOpenEvent,
      onScanQrClick = onScanQrClick,
      onAvatarClick = onAvatarClick,
      onRefresh = viewModel::refresh,
      onChangeShifts = changeShiftsViewModel::open,
      snackbarHostState = snackbarHostState,
  )
  ChangeShiftsSheet(
      state = changeShifts,
      onShiftPicked = changeShiftsViewModel::onShiftPicked,
      onSave = changeShiftsViewModel::save,
      onRetry = changeShiftsViewModel::retry,
      onDismiss = {
        // The organizer answered or the event ended meanwhile: the card behind is stale until
        // reloaded.
        val stale = changeShifts.error?.isFinal == true
        changeShiftsViewModel.close()
        if (stale) viewModel.refresh()
      },
  )
}

/**
 * The events the user takes part in as a volunteer (Figma "My-Events", VM-00).
 *
 * The Scan QR button and the avatar only report the click, navigating is left to the caller. So
 * does the Change my shifts button of a pending card, with its event's id. Withdraw first asks the
 * user to confirm, saying what withdrawing does (#796): the only state kept here is which event the
 * question is about, and [onWithdraw] is called once they confirm.
 *
 * A failed withdrawal is said in a Snackbar of [snackbarHostState], whose Retry withdraws again
 * through [onWithdraw], with no new question since it was confirmed; [onErrorShown] reports it
 * said.
 *
 * The card of an event its organizer deleted opens no event: tapping it explains what happened, and
 * [onRemoveDeleted] is called when the user removes it (#802). A failed removal is said and retried
 * like a withdrawal.
 */
@Composable
fun StaffEventsContent(
    state: MyEventsUiState,
    avatarInitial: String,
    onTabSelected: (EventTab) -> Unit,
    onWithdraw: (eventId: String) -> Unit,
    onOpenEvent: (EventCardUi) -> Unit,
    onScanQrClick: () -> Unit,
    onAvatarClick: () -> Unit,
    onRefresh: () -> Unit = {},
    onChangeShifts: (eventId: String) -> Unit = {},
    onRemoveDeleted: (eventId: String) -> Unit = {},
    onErrorShown: () -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
  FailureSnackbar(
      failure = state.failedWithdrawal,
      message = stringResource(R.string.my_events_withdraw_error),
      hostState = snackbarHostState,
      onShown = onErrorShown,
      onRetry = onWithdraw,
  )
  FailureSnackbar(
      failure = state.failedRemoval,
      message = stringResource(R.string.my_events_deleted_remove_error),
      hostState = snackbarHostState,
      onShown = onErrorShown,
      onRetry = onRemoveDeleted,
  )
  // The deleted event whose explanation is open. By id, like the withdrawal question.
  var explained by rememberSaveable { mutableStateOf<String?>(null) }
  val deleted = state.upcoming.find { it.id == explained && it.isDeleted }
  // A card gone, e.g. once removed or after a reload, closes its dialog for good. Not while a load
  // runs, which may not list it yet.
  SideEffect { if (deleted == null && !state.isLoading) explained = null }
  // The event whose withdrawal waits for the user to confirm it. By id, so the question survives a
  // configuration change.
  var toWithdraw by rememberSaveable { mutableStateOf<String?>(null) }
  // The card as it is now: the dialog follows it, so an application accepted meanwhile says what
  // leaving does, and one rejected meanwhile, which can no longer be withdrawn, closes it.
  val card = state.upcoming.find { it.id == toWithdraw }
  val consequence = card?.withdrawConsequence
  // A card gone or no longer withdrawable, e.g. after a reload, is forgotten at once, so its dialog
  // never comes back by itself. Not while a load runs, which may not list it yet.
  SideEffect { if (consequence == null && !state.isLoading) toWithdraw = null }
  MyEventsLayout(
      state = state,
      avatarInitial = avatarInitial,
      onTabSelected = onTabSelected,
      onAvatarClick = onAvatarClick,
      emptyHint = EmptyEventsHint.VOLUNTEER,
      onRefresh = onRefresh,
      cardAction = { card ->
        card.withdrawConsequence?.let {
          EventCardAction(
              EventCardActionType.WITHDRAW,
              inProgress = card.id in state.withdrawingIds,
          ) {
            toWithdraw = card.id
          }
        }
      },
      // An event opens once the application to it has been accepted, past ones included. A deleted
      // one has nothing to open: it explains itself.
      cardOpen = { card ->
        when {
          card.isDeleted -> ({ explained = card.id })
          card.opens -> ({ onOpenEvent(card) })
          else -> null
        }
      },
      // The shifts can change until the organizer answers, and only on an event with shifts.
      cardChangeShifts = { card ->
        if (card.badge == EventBadge.PENDING_APPROVAL && card.canChangeShifts) {
          { onChangeShifts(card.id) }
        } else null
      },
      modifier = Modifier.testTag(MyEventsTestTags.STAFF_SCREEN),
      snackbarHost = { SnackbarHost(snackbarHostState) },
  ) {
    ScanQrButton(onScanQrClick)
  }
  if (card != null && consequence != null) {
    WithdrawDialog(
        eventTitle = card.title,
        consequence = consequence,
        onConfirm = {
          toWithdraw = null
          onWithdraw(card.id)
        },
        onDismiss = { toWithdraw = null },
    )
  }
  if (deleted != null) {
    DeletedEventDialog(
        eventTitle = deleted.title,
        onRemove = {
          explained = null
          onRemoveDeleted(deleted.id)
        },
        onDismiss = { explained = null },
    )
  }
}

@Composable
private fun BoxScope.ScanQrButton(onClick: () -> Unit) {
  FloatingActionButton(
      onClick = onClick,
      shape = CircleShape,
      containerColor = MaterialTheme.colorScheme.primary,
      modifier =
          Modifier.align(Alignment.BottomEnd)
              .padding(end = 18.dp, bottom = 16.dp)
              .size(56.dp)
              .testTag(MyEventsTestTags.SCAN_QR_BUTTON),
  ) {
    Icon(
        painter = painterResource(R.drawable.ic_plus),
        contentDescription = stringResource(R.string.my_events_scan_invitation),
    )
  }
}

@Preview
@Composable
private fun StaffEventsContentPreview() {
  ShifterTheme {
    StaffEventsContent(
        state =
            MyEventsUiState(
                upcoming = SampleMyEvents.staff.filter { it.badge != EventBadge.ENDED }
            ),
        avatarInitial = "J",
        onTabSelected = {},
        onWithdraw = {},
        onOpenEvent = {},
        onScanQrClick = {},
        onAvatarClick = {},
    )
  }
}
