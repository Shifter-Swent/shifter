// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.ui.shifts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.model.shift.ShiftSlot
import com.swent.shifter.model.time.formatDayOfWeek
import com.swent.shifter.model.time.formatTime
import com.swent.shifter.ui.components.ErrorMessage
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.ShifterLoadingIndicatorDefaults
import com.swent.shifter.ui.components.ShifterTopBar
import com.swent.shifter.ui.components.shifts.ShiftGrid
import com.swent.shifter.ui.components.shifts.ShiftGridMode
import com.swent.shifter.ui.theme.shifterColors
import java.time.ZoneId

object ShiftsScreenTestTags {
  const val SCREEN = "ShiftsScreen"
  const val EDIT = "ShiftsScreen.EDIT"
  const val DONE = "ShiftsScreen.DONE"
  const val EMPTY = "ShiftsScreen.EMPTY"
  const val LOADING = "ShiftsScreen.LOADING"
  const val LOAD_FAILED = "ShiftsScreen.LOAD_FAILED"
  const val MESSAGE = "ShiftsScreen.MESSAGE"
  const val LOCKED_MESSAGE = "ShiftsScreen.LOCKED_MESSAGE"
  const val SAVING = "ShiftsScreen.SAVING"
  const val PERIOD_ERROR = "ShiftsScreen.PERIOD_ERROR"
  const val PERIOD_RETRY = "ShiftsScreen.PERIOD_RETRY"
  const val PERIOD_LOADING = "ShiftsScreen.PERIOD_LOADING"
}

/**
 * The organizer's Shifts screen: the 2 h slots of the event in the week grid of #598, read in View
 * and opened or closed in Edit, each tap saved at once by [ShiftsViewModel].
 *
 * @param zone the zone the slots and the messages are read in, the phone's, the one
 *   [ShiftsViewModel] uses by default too, so a cell and the message naming it always agree.
 */
@Composable
fun ShiftsScreen(
    viewModel: ShiftsViewModel,
    onBack: () -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
) {
  val uiState by viewModel.uiState.collectAsState()
  ShiftsContent(
      state = uiState,
      onBack = onBack,
      onSetMode = viewModel::setMode,
      onToggleSlot = viewModel::toggleSlot,
      onMessageShown = viewModel::messageShown,
      onRetryPeriod = viewModel::retryPeriod,
      zone = zone,
  )
}

/**
 * Stateless form of [ShiftsScreen]: it renders [state] and reports every interaction.
 *
 * The grid is only offered once the shifts have arrived. A read that failed says so with the shared
 * message of a failed load, in the error color: in place of the grid when nothing was read, rather
 * than passing for an event without a slot, and above the slots already read otherwise, which stay,
 * frozen. An event that could not be read says why Edit is off, with a Retry, above whatever the
 * shifts draw.
 */
@Composable
fun ShiftsContent(
    state: ShiftsUiState,
    onBack: () -> Unit,
    onSetMode: (ShiftsMode) -> Unit,
    onToggleSlot: (ShiftSlot) -> Unit,
    onMessageShown: () -> Unit,
    onRetryPeriod: () -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
) {
  val snackbarHostState = remember { SnackbarHostState() }
  val kept = state.keptSlot?.let { KeptMessage(it.keptTitle(zone), it.keptReason()) }
  val error = state.error?.let { stringResource(it.message) }
  val closedOffline = stringResource(R.string.shifts_closed_offline).takeIf { state.closedOffline }
  // The state can hold them all at once, and messageShown() clears them all: each is shown before
  // any is reported, and a newer message cancels this effect rather than being dropped by it.
  LaunchedEffect(kept, error, closedOffline) {
    if (kept != null || error != null || closedOffline != null) {
      if (kept != null) snackbarHostState.showSnackbar(kept)
      if (error != null) snackbarHostState.showSnackbar(error)
      if (closedOffline != null) snackbarHostState.showSnackbar(closedOffline)
      onMessageShown()
    }
  }
  val editing = state.mode == ShiftsMode.EDIT
  Scaffold(
      topBar = { ShifterTopBar(stringResource(R.string.shifts_title), onBack) },
      snackbarHost = { MessageHost(snackbarHostState) },
      // The empty state offers its one action at the bottom, where the design has it.
      bottomBar = {
        if (state.showsEmpty) OpenSlotsButton(state.canEdit) { onSetMode(ShiftsMode.EDIT) }
      },
  ) { padding ->
    Column(
        modifier =
            Modifier.fillMaxSize()
                .padding(padding)
                // The twelve rows of Edit are taller than a phone: the whole grid is reachable by
                // scrolling down, as its own sideways scroll reaches the days.
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 10.dp)
                .testTag(ShiftsScreenTestTags.SCREEN),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Header(state, editing, onSetMode)
      state.periodError?.let { PeriodErrorRow(it, state.isLoadingPeriod, onRetryPeriod) }
      state.loadError?.let { LoadErrorRow(it) }
      when {
        state.isLoading ->
            Box(modifier = Modifier.fillMaxWidth().padding(top = 40.dp), Alignment.Center) {
              ShifterLoadingIndicator(modifier = Modifier.testTag(ShiftsScreenTestTags.LOADING))
            }
        // Nothing was ever read: the message above stands in place of the grid, and no empty
        // event is claimed.
        state.shiftsFailed && state.shifts.isEmpty() -> Unit
        state.showsEmpty ->
            Notice(
                stringResource(R.string.shifts_empty_title),
                stringResource(R.string.shifts_empty_body),
                ShiftsScreenTestTags.EMPTY,
            )
        else ->
            ShiftGrid(
                days = state.days,
                shifts = state.shifts,
                // Edit is drawn only while the ViewModel would act on a tap; Done still
                // leaves it, so the organizer is never stuck in a mode that does nothing.
                mode = if (editing && state.canEdit) ShiftGridMode.EDIT else ShiftGridMode.VIEW,
                zone = zone,
                period = state.period,
                savingShiftIds = state.savingShiftIds,
                onSlot = onToggleSlot,
            )
      }
    }
  }
}

/**
 * Whether the screen shows its empty state: a read answered with no slot, Edit is not on, and no
 * write is in flight. Closing the last slot offline empties the grid at once while the delete is
 * still pending, which "No shifts yet" would read as settled.
 */
private val ShiftsUiState.showsEmpty: Boolean
  get() = isEmpty && mode != ShiftsMode.EDIT && savingShiftIds.isEmpty()

/**
 * The slot a refused close kept, as its own snackbar, so the card keeps the words it was shown with
 * whatever the state holds by then.
 */
private data class KeptMessage(val title: String, val reason: String) : SnackbarVisuals {
  override val message = "$title · $reason"
  override val actionLabel = null
  override val withDismissAction = false
  override val duration = SnackbarDuration.Short
}

/** "Sat 10:00 stays", the first line of the card and the start of the sentence read out. */
@Composable
private fun KeptSlot.keptTitle(zone: ZoneId): String =
    stringResource(
        R.string.shifts_kept_title,
        "${startAt.atZone(zone).toLocalDate().formatDayOfWeek()} ${startAt.formatTime(zone)}",
    )

/** "3 volunteers chose it.", its second line. */
@Composable
private fun KeptSlot.keptReason(): String =
    pluralStringResource(R.plurals.shifts_kept_reason, volunteers, volunteers)

private val ShiftsError.message: Int
  get() =
      when (this) {
        ShiftsError.OFFLINE -> R.string.shifts_error_offline
        ShiftsError.SAVE_FAILED -> R.string.shifts_error_save
      }

/**
 * Why the shifts are no longer followed, with the shared message of a failed load (#1195): in place
 * of the grid when none was read, above the grid it froze otherwise. No Retry: the screen cannot
 * follow them again, so the message says to open it again.
 */
@Composable
private fun LoadErrorRow(error: ShiftsLoadError) {
  ErrorMessage(
      message =
          stringResource(
              when (error) {
                ShiftsLoadError.FAILED -> R.string.shifts_load_failed
                ShiftsLoadError.OFFLINE -> R.string.shifts_load_offline
              }
          ),
      testTag = ShiftsScreenTestTags.LOAD_FAILED,
      modifier = Modifier.fillMaxWidth(),
  )
}

/**
 * Why the slots cannot be edited while the event is unknown, which stays until [onRetry] reads it;
 * its button shows a spinner while [retrying]. An event that no longer exists gets no Retry, as on
 * the Map: reading it again would not find it either.
 */
@Composable
private fun PeriodErrorRow(error: PeriodError, retrying: Boolean, onRetry: () -> Unit) {
  ErrorMessage(
      message =
          stringResource(
              when (error) {
                PeriodError.OFFLINE -> R.string.shifts_period_offline
                PeriodError.LOAD_FAILED -> R.string.shifts_period_failed
                PeriodError.NOT_FOUND -> R.string.shifts_period_not_found
              }
          ),
      onRetry = onRetry.takeIf { error != PeriodError.NOT_FOUND },
      testTag = ShiftsScreenTestTags.PERIOD_ERROR,
      retryTestTag = ShiftsScreenTestTags.PERIOD_RETRY,
      retrying = retrying,
  )
}

/** The snackbar of the last message: a kept slot takes the lock and two lines of the design. */
@Composable
private fun MessageHost(hostState: SnackbarHostState) {
  SnackbarHost(hostState, modifier = Modifier.testTag(ShiftsScreenTestTags.MESSAGE)) { data ->
    Snackbar(modifier = Modifier.padding(12.dp)) {
      when (val visuals = data.visuals) {
        is KeptMessage ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.testTag(ShiftsScreenTestTags.LOCKED_MESSAGE),
            ) {
              Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
              Column {
                Text(visuals.title, fontWeight = FontWeight.SemiBold)
                Text(visuals.reason, style = MaterialTheme.typography.bodySmall)
              }
            }
        else -> Text(visuals.message)
      }
    }
  }
}

/** The total hours open and what the slots are for, with the action that switches the mode. */
@Composable
private fun Header(state: ShiftsUiState, editing: Boolean, onSetMode: (ShiftsMode) -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
          text =
              if (state.showsEmpty) stringResource(R.string.shifts_title)
              else
                  stringResource(
                      R.string.shifts_open_total,
                      state.openHours,
                      pluralStringResource(R.plurals.shifts_days, state.days.size, state.days.size),
                  ),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onBackground,
      )
      Text(
          text =
              stringResource(
                  if (state.showsEmpty) R.string.shifts_empty_subtitle else R.string.shifts_subtitle
              ),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.shifterColors.mutedText,
      )
    }
    if (state.savingShiftIds.isNotEmpty()) {
      ShifterLoadingIndicator(
          modifier = Modifier.testTag(ShiftsScreenTestTags.SAVING),
          size = ShifterLoadingIndicatorDefaults.SmallSize,
      )
    }
    if (state.isWaitingForPeriod) {
      ShifterLoadingIndicator(
          modifier = Modifier.testTag(ShiftsScreenTestTags.PERIOD_LOADING),
          contentDescription = stringResource(R.string.shifts_period_loading),
          size = ShifterLoadingIndicatorDefaults.SmallSize,
      )
    }
    // The empty state carries its own "Open slots" at the bottom instead.
    if (state.showsEmpty) return@Row
    if (editing) {
      Button(
          onClick = { onSetMode(ShiftsMode.VIEW) },
          shape = RoundedCornerShape(16.dp),
          modifier = Modifier.testTag(ShiftsScreenTestTags.DONE),
      ) {
        Text(stringResource(R.string.shifts_done), fontWeight = FontWeight.SemiBold)
      }
    } else {
      TextButton(
          onClick = { onSetMode(ShiftsMode.EDIT) },
          enabled = state.canEdit,
          modifier = Modifier.testTag(ShiftsScreenTestTags.EDIT),
      ) {
        Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
        Text(
            text = stringResource(R.string.shifts_edit),
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 6.dp),
        )
      }
    }
  }
}

/** The card of an event with no slot open yet, which has no grid to draw. */
@Composable
private fun Notice(title: String, body: String, testTag: String) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(18.dp)
  Column(
      modifier =
          Modifier.fillMaxWidth()
              .background(colors.surfaceVariant, shape)
              .border(1.dp, colors.outline, shape)
              .padding(vertical = 28.dp, horizontal = 24.dp)
              .testTag(testTag),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(
        modifier = Modifier.size(48.dp).background(colors.primaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
      Icon(
          Icons.Outlined.Schedule,
          contentDescription = null,
          tint = colors.primary,
          modifier = Modifier.size(24.dp),
      )
    }
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = colors.onSurface,
    )
    Text(
        text = body,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.shifterColors.mutedText,
        textAlign = TextAlign.Center,
    )
  }
}

/** The one action of the empty state, which goes to Edit so the first slots can be opened. */
@Composable
private fun OpenSlotsButton(enabled: Boolean, onClick: () -> Unit) {
  Button(
      onClick = onClick,
      enabled = enabled,
      shape = RoundedCornerShape(14.dp),
      modifier =
          Modifier.fillMaxWidth()
              .navigationBarsPadding()
              .padding(start = 16.dp, end = 16.dp, bottom = 24.dp)
              .height(48.dp)
              .testTag(ShiftsScreenTestTags.EDIT),
  ) {
    Icon(Icons.Outlined.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
    Text(
        text = stringResource(R.string.shifts_open_slots),
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 8.dp),
    )
  }
}
