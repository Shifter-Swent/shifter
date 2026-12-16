// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Codex (GPT-6) <noreply@openai.com>
package com.swent.shifter.ui.overview

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.model.time.MinuteClock
import com.swent.shifter.model.time.eventDay
import com.swent.shifter.ui.components.ErrorMessage
import com.swent.shifter.ui.components.MissionCard
import com.swent.shifter.ui.components.OfflineNotice
import com.swent.shifter.ui.components.PendingSyncLabel
import com.swent.shifter.ui.components.PersonChip
import com.swent.shifter.ui.components.PersonChipState
import com.swent.shifter.ui.components.RoundedCard
import com.swent.shifter.ui.components.RoundedCardShape
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.ShifterLoadingIndicatorDefaults
import com.swent.shifter.ui.components.TeamFilterMenu
import com.swent.shifter.ui.components.days.DayHeader
import com.swent.shifter.ui.components.days.DayWithoutMissions
import com.swent.shifter.ui.components.days.EventDayPicker
import com.swent.shifter.ui.components.days.EventDayStrip
import com.swent.shifter.ui.components.days.missionSlot
import com.swent.shifter.ui.components.days.rememberEventDayPicker
import com.swent.shifter.ui.components.time.rememberNow
import com.swent.shifter.ui.mission.AssignDialog
import com.swent.shifter.ui.theme.ShifterColors
import com.swent.shifter.ui.theme.shifterColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

private val AddMissionBottomMargin = 12.dp
private val AddMissionClearance = 56.dp + AddMissionBottomMargin + 12.dp

object OrganizerOverviewScreenTestTags {
  const val SCREEN = "OrganizerOverviewScreen"
  const val ADD_MISSION_BUTTON = "OrganizerOverviewAddMissionButton"
  const val MANAGE_TEAMS_BUTTON = "OrganizerOverviewManageTeamsButton"
  const val SHIFTS_BUTTON = "OrganizerOverviewShiftsButton"
  const val GENERATE_SCHEDULE_BUTTON = "OrganizerOverviewGenerateScheduleButton"
  const val PROGRESS_PERCENT = "OrganizerOverviewProgressPercent"
  const val PROGRESS_COUNT = "OrganizerOverviewProgressCount"
  const val ALL_TEAMS_CHIP = "OrganizerOverviewTeamChip_All"
  const val LOADING_INDICATOR = "OrganizerOverviewLoadingIndicator"
  const val LOAD_ERROR = "OrganizerOverviewLoadError"
  const val OFFLINE_NOTICE = "OrganizerOverviewOfflineNotice"
  const val RETRY_BUTTON = "OrganizerOverviewRetryButton"
  const val EMPTY_MISSIONS = "OrganizerOverviewEmptyMissions"
  const val EMPTY_DAY = "OrganizerOverviewEmptyDay"
  const val SNACKBAR = "OrganizerOverviewSnackbar"
  /** "No schedule yet…", above the missions while none of them has anyone. */
  const val NO_SCHEDULE = "OrganizerOverviewNoSchedule"
  /** The "⋮" of the top bar, and its "Delete the event". */
  const val MENU_BUTTON = "OrganizerOverviewMenuButton"
  const val DELETE_EVENT_ITEM = "OrganizerOverviewDeleteEventItem"
  /** The page that replaces the Overview once a deletion did not finish. */
  const val DELETION_UNFINISHED = "OrganizerOverviewDeletionUnfinished"
  const val FINISH_DELETION_BUTTON = "OrganizerOverviewFinishDeletionButton"
  /** "It still didn't finish", after a second failure. */
  const val FINISH_DELETION_ERROR = "OrganizerOverviewFinishDeletionError"

  /** "Finishing a deletion needs a connection", while the phone is offline. */
  const val FINISH_DELETION_OFFLINE = "OrganizerOverviewFinishDeletionOffline"

  /** "Checking the connection…", until the connection is known to work or to be lost. */
  const val FINISH_DELETION_CHECKING = "OrganizerOverviewFinishDeletionChecking"

  /** "Taking longer than expected", while a deletion is being finished. */
  const val FINISH_DELETION_SLOW = "OrganizerOverviewFinishDeletionSlow"

  /**
   * "Back to my events", while the phone is offline or a deletion is being finished and takes long.
   */
  const val FINISH_DELETION_LEAVE_BUTTON = "OrganizerOverviewFinishDeletionLeaveButton"

  fun teamChip(teamId: String) = "OrganizerOverviewTeamChip_$teamId"

  fun mission(missionId: String) = "OrganizerOverviewMission_$missionId"

  fun assignedCount(missionId: String) = "OrganizerOverviewAssignedCount_$missionId"

  fun completed(missionId: String) = "OrganizerOverviewCompleted_$missionId"

  /** "Not synced yet", under the slot of a mission the backend has not confirmed. */
  fun pendingSync(missionId: String) = "OrganizerOverviewPendingSync_$missionId"

  fun assignButton(missionId: String) = "OrganizerOverviewAssignButton_$missionId"

  /** "Nobody assigned yet", "2 spots open" or "Full", at the foot of the mission. */
  fun status(missionId: String) = "OrganizerOverviewStatus_$missionId"

  /** The chip of the person [userId] on the mission [missionId]. */
  fun person(missionId: String, userId: String) = "OrganizerOverviewPerson_${missionId}_$userId"
}

/**
 * The organizer's management screen of an event: the progress of its missions, then its missions,
 * filtered by team and shown one day of the event at a time. Its join code is in the Sharing tab.
 *
 * @param clock moves today on, so the screen opens on the right day and passes 04:00 by itself.
 * @param onAddMission called to open the mission creation form.
 * @param onDeleted called once the event is deleted, so the app leaves it, and when the organizer
 *   goes back to their events from a deletion that takes long, which goes on without the screen.
 * @param onManageTeams called to open the teams of the event.
 * @param onGenerateSchedule called to open the proposed schedule of the event.
 * @param onEditMission called with the id of a mission to open its edit form.
 * @param scheduleSaved how many people the proposed schedule just assigned, said once in a
 *   snackbar, or null when it was not just saved.
 * @param onScheduleSavedShown called once the snackbar has said it, so it is not said again.
 * @param eventTitle the name of the event, which the confirmation of its deletion asks about.
 * @param snackbarHostState where the screen says its messages, given by the caller to say one of
 *   its own there too, such as a mission just added offline.
 */
@Composable
fun OrganizerOverviewScreen(
    viewModel: OrganizerOverviewViewModel,
    clock: MinuteClock,
    eventTitle: String,
    onAddMission: () -> Unit,
    onDeleted: () -> Unit,
    onManageTeams: () -> Unit = {},
    onManageShifts: () -> Unit = {},
    onGenerateSchedule: () -> Unit = {},
    onEditMission: (String) -> Unit = {},
    scheduleSaved: Int? = null,
    onScheduleSavedShown: () -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
  val uiState by viewModel.uiState.collectAsState()
  OrganizerOverviewContent(
      state = uiState,
      now = rememberNow(clock),
      eventTitle = eventTitle,
      scheduleSaved = scheduleSaved,
      snackbarHostState = snackbarHostState,
      actions =
          OrganizerOverviewActions(
              onAddMission = onAddMission,
              onManageTeams = onManageTeams,
              onManageShifts = onManageShifts,
              onGenerateSchedule = onGenerateSchedule,
              onEditMission = onEditMission,
              onSelectTeam = viewModel::selectTeam,
              onRetry = viewModel::refresh,
              onAssign = viewModel::openAssign,
              onToggleAssignee = viewModel::toggleAssignee,
              onRetryAssignees = viewModel::retryAssignees,
              onSaveAssignees = viewModel::saveAssignees,
              onDismissAssign = viewModel::dismissAssign,
              onDeletedMissionShown = viewModel::deletedMissionShown,
              onScheduleSavedShown = onScheduleSavedShown,
              onMissionRevealed = viewModel::missionRevealed,
              onKeepEvent = viewModel::keepEvent,
              onDeleteEvent = viewModel::deleteEvent,
              onFinishDeletion = viewModel::finishDeletion,
              onDeleted = onDeleted,
              onLeave = onDeleted,
          ),
  )
}

/** Every interaction of the management screen, grouped so it takes a single parameter. */
data class OrganizerOverviewActions(
    val onAddMission: () -> Unit = {},
    val onManageTeams: () -> Unit = {},
    val onManageShifts: () -> Unit = {},
    val onGenerateSchedule: () -> Unit = {},
    val onEditMission: (String) -> Unit = {},
    val onSelectTeam: (String?) -> Unit = {},
    val onRetry: () -> Unit = {},
    val onAssign: (String) -> Unit = {},
    val onToggleAssignee: (String) -> Unit = {},
    val onRetryAssignees: () -> Unit = {},
    val onSaveAssignees: () -> Unit = {},
    val onDismissAssign: () -> Unit = {},
    val onDeletedMissionShown: () -> Unit = {},
    val onScheduleSavedShown: () -> Unit = {},
    val onMissionRevealed: () -> Unit = {},
    /** "No, keep it" and "Cancel" of the deletion's dialogs. */
    val onKeepEvent: () -> Unit = {},
    /** "Yes, delete it" and "Try again" of the deletion's dialogs. */
    val onDeleteEvent: () -> Unit = {},
    /** "Finish deleting", on the page of a deletion that did not finish. */
    val onFinishDeletion: () -> Unit = {},
    /** Called once the event is deleted, so the app leaves it. */
    val onDeleted: () -> Unit = {},
    /** "Back to my events" of a deletion that takes long, which goes on without the screen. */
    val onLeave: () -> Unit = {},
)

/**
 * Stateless form of [OrganizerOverviewScreen]: renders [state] and reports every interaction. Only
 * the day shown is kept here, across a configuration change.
 *
 * The days are picked from a strip, as in the volunteer's Planning and the manager's Overview: it
 * opens on today (the first day before the event, the last one after it), and an event of one day
 * has no strip.
 *
 * The deletion's dialogs come over the Overview. Once a deletion did not finish, a page replaces it
 * and any dialog, as the event may be partly gone (see [EventDeletion]).
 * [OrganizerOverviewActions.onDeleted] is called when the event is deleted, and nothing of the
 * Overview is drawn while the app leaves it.
 *
 * @param now when the screen is read, which decides which day is today.
 * @param zone the time zone the days are counted in, the device's one in the app.
 * @param scheduleSaved how many people the proposed schedule just assigned, said once in a
 *   snackbar, or null when it was not just saved.
 * @param eventTitle the name of the event, which the confirmation of its deletion asks about.
 * @param snackbarHostState the one host of the screen's messages, the caller's among them.
 */
@Composable
fun OrganizerOverviewContent(
    state: OrganizerOverviewUiState,
    actions: OrganizerOverviewActions,
    now: Instant,
    zone: ZoneId = ZoneId.systemDefault(),
    scheduleSaved: Int? = null,
    eventTitle: String = "",
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
  val savedText = scheduleSaved?.let {
    pluralStringResource(R.plurals.overview_schedule_saved, it, it)
  }
  LaunchedEffect(savedText) {
    if (savedText != null) {
      // As for a deleted mission below: told in finally, so leaving the screen meanwhile does not
      // say it again on return.
      try {
        snackbarHostState.showSnackbar(savedText)
      } finally {
        actions.onScheduleSavedShown()
      }
    }
  }
  val deleted = stringResource(R.string.overview_assign_deleted)
  LaunchedEffect(state.assignedMissionDeleted) {
    if (state.assignedMissionDeleted) {
      // In finally, so leaving the screen while it shows does not show it again on return; not
      // before it, as clearing the key would restart this effect and cancel the snackbar.
      try {
        snackbarHostState.showSnackbar(deleted)
      } finally {
        actions.onDeletedMissionShown()
      }
    }
  }
  LaunchedEffect(state.deletion) {
    if (state.deletion == EventDeletion.DELETED) actions.onDeleted()
  }
  val showOverview = !state.deletion.hidesTheOverview
  Box(modifier = Modifier.fillMaxSize()) {
    if (state.deletion.isUnfinished) {
      DeletionUnfinishedPage(
          state.deletion,
          state.deletionSlow,
          state.canFinishDeletion,
          state.offline,
          actions.onFinishDeletion,
          actions.onLeave,
      )
    } else if (showOverview) {
      OverviewColumn(state, actions, now, zone)
      AddMissionButton(
          actions.onAddMission,
          Modifier.align(Alignment.BottomEnd).padding(bottom = AddMissionBottomMargin),
      )
    }
    SnackbarHost(
        snackbarHostState,
        modifier =
            Modifier.align(Alignment.BottomCenter)
                .padding(bottom = if (showOverview) AddMissionClearance else 0.dp)
                .testTag(OrganizerOverviewScreenTestTags.SNACKBAR),
    )
  }
  // Its save would be refused once the event is being deleted, e.g. from another device.
  if (!state.deletion.hidesTheOverview) {
    state.assigning?.let {
      AssignDialog(
          assigning = it,
          onToggle = actions.onToggleAssignee,
          onRetry = actions.onRetryAssignees,
          onSave = actions.onSaveAssignees,
          onDismiss = actions.onDismissAssign,
      )
    }
  }
  DeleteEventDialog(
      eventTitle = eventTitle,
      deletion = state.deletion,
      slow = state.deletionSlow,
      offline = state.offline,
      onConfirm = actions.onDeleteEvent,
      onKeep = actions.onKeepEvent,
      onLeave = actions.onLeave,
      membersWillBeTold = state.membersWillBeTold(now),
  )
}

@Composable
private fun OverviewColumn(
    state: OrganizerOverviewUiState,
    actions: OrganizerOverviewActions,
    now: Instant,
    zone: ZoneId,
) {
  // From all the missions, not the filtered ones: the strip stays the same when a team is picked.
  val dayPicker =
      rememberEventDayPicker(state.eventPeriod, state.missions.map { it.startAt }, now, zone)
  // A mission a notification asked for is shown on its day; its row then brings itself into view.
  LaunchedEffect(state.revealMissionId) {
    state.missions
        .firstOrNull { it.id == state.revealMissionId }
        ?.let { dayPicker.show(it.startAt.eventDay(zone)) }
  }
  Column(
      modifier =
          Modifier.fillMaxSize()
              .testTag(OrganizerOverviewScreenTestTags.SCREEN)
              .verticalScroll(rememberScrollState())
              .padding(top = 12.dp, bottom = AddMissionClearance),
      verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    OverviewActions(actions)
    ProgressCard(state)
    if (state.loadFailed) {
      ErrorMessage(
          message = stringResource(R.string.overview_load_failed),
          onRetry = actions.onRetry,
          testTag = OrganizerOverviewScreenTestTags.LOAD_ERROR,
          retryTestTag = OrganizerOverviewScreenTestTags.RETRY_BUTTON,
      )
    }
    if (state.offline) {
      OfflineNotice(
          Modifier.testTag(OrganizerOverviewScreenTestTags.OFFLINE_NOTICE),
          lastSynced = state.lastSyncedAt,
      )
    }
    // No "Back to today" next to the filter: the strip's "Today" brings today back.
    DayHeader(
        title = missionsTitle(state, dayPicker),
        filter = {
          TeamFilterMenu(
              teams = state.teams.map { it.id to it.name },
              selectedTeamId = state.selectedTeamId,
              onSelectTeam = actions.onSelectTeam,
              allTestTag = OrganizerOverviewScreenTestTags.ALL_TEAMS_CHIP,
              teamTestTag = OrganizerOverviewScreenTestTags::teamChip,
          )
        },
        // The days of the team picked get a dot.
        strip =
            if (dayPicker.showsStrip) {
              {
                EventDayStrip(dayPicker, dayPicker.daysOf(state.visibleMissions.map { it.startAt }))
              }
            } else null,
    )
    Missions(state, dayPicker, zone, actions)
  }
}

@Composable
private fun AddMissionButton(onClick: () -> Unit, modifier: Modifier) {
  ExtendedFloatingActionButton(
      onClick = onClick,
      icon = { Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(22.dp)) },
      text = {
        Text(
            stringResource(R.string.overview_add_mission),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
      },
      shape = CircleShape,
      containerColor = MaterialTheme.colorScheme.primary,
      contentColor = MaterialTheme.colorScheme.onPrimary,
      modifier = modifier.testTag(OrganizerOverviewScreenTestTags.ADD_MISSION_BUTTON),
  )
}

/**
 * Teams, Shifts and Schedule, as three tiles of the same family as the cards below, each the height
 * of the tallest. Each icon sits beside its name while every name fits there, which keeps the row
 * low; once one does not, on a narrow screen or at a large font scale, all three icons move above
 * their names together, so the tiles keep one look and no name is cut.
 */
@Composable
private fun OverviewActions(actions: OrganizerOverviewActions) {
  val tiles =
      listOf(
          OverviewTile(
              stringResource(R.string.overview_manage_teams),
              Icons.Outlined.Groups,
              OrganizerOverviewScreenTestTags.MANAGE_TEAMS_BUTTON,
              actions.onManageTeams,
          ),
          OverviewTile(
              stringResource(R.string.overview_shifts),
              Icons.Outlined.Schedule,
              OrganizerOverviewScreenTestTags.SHIFTS_BUTTON,
              actions.onManageShifts,
          ),
          OverviewTile(
              stringResource(R.string.overview_generate_schedule),
              Icons.Outlined.EventAvailable,
              OrganizerOverviewScreenTestTags.GENERATE_SCHEDULE_BUTTON,
              actions.onGenerateSchedule,
          ),
      )
  val labelStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
  val measurer = rememberTextMeasurer()
  BoxWithConstraints {
    val tileWidth = (maxWidth - TileGap * (tiles.size - 1)) / tiles.size
    val roomBesideIcon = tileWidth - TilePadding * 2 - TileIconSize - TileIconGap
    val roomPx = with(LocalDensity.current) { roomBesideIcon.roundToPx() }
    val stacked = tiles.any {
      measurer.measure(it.label, labelStyle, maxLines = 1).size.width > roomPx
    }
    Row(
        modifier = Modifier.height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(TileGap),
    ) {
      tiles.forEach { tile ->
        OverviewAction(tile, labelStyle, stacked, Modifier.weight(1f).fillMaxHeight())
      }
    }
  }
}

/** One tile of [OverviewActions]: what it says, shows and opens. */
private class OverviewTile(
    val label: String,
    val icon: ImageVector,
    val testTag: String,
    val onClick: () -> Unit,
)

private val TileGap = 10.dp
private val TilePadding = 8.dp
private val TileIconSize = 18.dp
private val TileIconGap = 6.dp

/** A tile of [OverviewActions], its icon above its name when [stacked], beside it otherwise. */
@Composable
private fun OverviewAction(
    tile: OverviewTile,
    labelStyle: TextStyle,
    stacked: Boolean,
    modifier: Modifier,
) {
  Surface(
      onClick = tile.onClick,
      shape = RoundedCardShape,
      color = MaterialTheme.colorScheme.surfaceVariant,
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
      modifier = modifier.heightIn(min = 48.dp).testTag(tile.testTag),
  ) {
    val icon: @Composable () -> Unit = {
      Icon(
          tile.icon,
          contentDescription = null,
          modifier = Modifier.size(TileIconSize),
          tint = MaterialTheme.colorScheme.primary,
      )
    }
    val label: @Composable (Modifier, TextAlign?) -> Unit = { labelModifier, align ->
      Text(
          text = tile.label,
          modifier = labelModifier,
          color = MaterialTheme.colorScheme.onSurface,
          style = labelStyle,
          textAlign = align,
      )
    }
    if (stacked) {
      // Narrower side padding: a stacked name has the tile's whole width to itself.
      Column(
          modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
      ) {
        icon()
        // Centred on the whole width, so a name wrapping at a large font scale stays centred.
        label(Modifier.fillMaxWidth(), TextAlign.Center)
      }
    } else {
      Row(
          modifier = Modifier.padding(horizontal = TilePadding, vertical = 8.dp),
          horizontalArrangement = Arrangement.spacedBy(TileIconGap, Alignment.CenterHorizontally),
          verticalAlignment = Alignment.CenterVertically,
      ) {
        icon()
        label(Modifier, null)
      }
    }
  }
}

/** The share of the event's missions that are completed, whatever team is selected. */
@Composable
private fun ProgressCard(state: OrganizerOverviewUiState) {
  RoundedCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Box(contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            progress = { state.progress },
            modifier = Modifier.size(80.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.outline,
            strokeWidth = 8.dp,
            strokeCap = StrokeCap.Round,
            gapSize = 0.dp,
        )
        Text(
            text =
                stringResource(
                    R.string.overview_progress_percent,
                    (state.progress * 100).roundToInt(),
                ),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag(OrganizerOverviewScreenTestTags.PROGRESS_PERCENT),
        )
      }
      Column(
          modifier = Modifier.padding(start = 18.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
            text = stringResource(R.string.overview_progress_title),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text =
                pluralStringResource(
                    R.plurals.overview_progress_count,
                    state.missions.size,
                    state.completedCount,
                    state.missions.size,
                ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag(OrganizerOverviewScreenTestTags.PROGRESS_COUNT),
        )
        Text(
            text = stringResource(R.string.overview_progress_scope),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.shifterColors.mutedText,
        )
      }
    }
  }
}

/**
 * "Missions (4)": the missions of the team picked on the day shown. The team is left to the menu
 * next to it, which already names it.
 */
@Composable
private fun missionsTitle(state: OrganizerOverviewUiState, dayPicker: EventDayPicker): String {
  val count = state.visibleMissions.count { dayPicker.isShown(it.startAt) }
  return stringResource(R.string.overview_missions_count, count)
}

/**
 * The missions of the selected team on the day [dayPicker] shows, under the [DayHeader] that counts
 * them; or why there are none. While no mission of the event has anyone, a banner on top points to
 * Generate schedule, also above a team or a day without missions: it is about the whole event.
 */
@Composable
private fun Missions(
    state: OrganizerOverviewUiState,
    dayPicker: EventDayPicker,
    zone: ZoneId,
    actions: OrganizerOverviewActions,
) {
  val teamMissions = state.visibleMissions
  val missions = teamMissions.filter { dayPicker.isShown(it.startAt) }
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (state.noScheduleYet) NoScheduleBanner()
    when {
      missions.isNotEmpty() ->
          missions.forEach { mission ->
            StaffingCard(
                mission = mission,
                teamName = state.teamName(mission.teamId),
                names = state.assigneeNames,
                day = dayPicker.shown,
                zone = zone,
                onAssign = { actions.onAssign(mission.id) },
                onEdit = { actions.onEditMission(mission.id) },
                revealed = mission.id == state.revealMissionId,
                onRevealed = actions.onMissionRevealed,
            )
          }
      // Other days have missions of this team: only this one has none.
      teamMissions.isNotEmpty() ->
          DayWithoutMissions(
              dayPicker.shown,
              Modifier.testTag(OrganizerOverviewScreenTestTags.EMPTY_DAY),
          )
      state.isLoading ->
          ShifterLoadingIndicator(
              modifier = Modifier.testTag(OrganizerOverviewScreenTestTags.LOADING_INDICATOR),
              size = ShifterLoadingIndicatorDefaults.SmallSize,
          )
      !state.loadFailed ->
          Text(
              text =
                  stringResource(
                      if (state.selectedTeamId == null) R.string.overview_no_missions
                      else R.string.overview_no_team_missions
                  ),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.shifterColors.mutedText,
              modifier = Modifier.testTag(OrganizerOverviewScreenTestTags.EMPTY_MISSIONS),
          )
    }
  }
}

/** Says that no mission has anyone yet, and that Generate schedule proposes people for them. */
@Composable
private fun NoScheduleBanner() {
  val shape = RoundedCornerShape(12.dp)
  Row(
      modifier =
          Modifier.fillMaxWidth()
              .clip(shape)
              .background(MaterialTheme.colorScheme.primaryContainer)
              .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), shape)
              .padding(horizontal = 12.dp, vertical = 10.dp)
              // Read as one message by screen readers, and by tests.
              .semantics(mergeDescendants = true) {}
              .testTag(OrganizerOverviewScreenTestTags.NO_SCHEDULE),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Icon(
        Icons.Filled.EventAvailable,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(18.dp),
    )
    Text(
        text = stringResource(R.string.overview_no_schedule),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
    )
  }
}

/** How far a mission is from the people it needs, which its count, border and status show. */
private enum class Staffing {
  NOBODY,
  OPEN,
  FULL,
}

/** The color of a mission's count, border and status at this [Staffing]. */
private fun Staffing.color(colors: ShifterColors): Color =
    when (this) {
      Staffing.NOBODY -> colors.mutedText
      Staffing.OPEN -> colors.warning
      Staffing.FULL -> colors.success
    }

private fun staffingOf(mission: OverviewMission): Staffing =
    when {
      mission.assigneeIds.isEmpty() -> Staffing.NOBODY
      mission.assigneeIds.size < mission.volunteersNeeded -> Staffing.OPEN
      else -> Staffing.FULL
    }

/**
 * The colour of a mission's count and status, and of its border when amber: grey once it is
 * completed, as amber and green call for people or say none are needed, which no longer applies.
 */
private fun missionTone(mission: OverviewMission, colors: ShifterColors): Color =
    if (mission.isCompleted) colors.mutedText else staffingOf(mission).color(colors)

/**
 * A mission of the [day] shown, in the shared [MissionCard]: its title, slot and team, how many
 * people it has, a chip per person on it, named from [names], then how many spots are open, with
 * Assign. A mission with some people but not all has its count and border in amber. A completed one
 * keeps its count and status in grey, as there is nothing left to staff, and does not open its form
 * when tapped.
 */
@Composable
private fun StaffingCard(
    mission: OverviewMission,
    teamName: String?,
    names: Map<String, String?>,
    day: LocalDate,
    zone: ZoneId,
    onAssign: () -> Unit,
    onEdit: () -> Unit,
    revealed: Boolean,
    onRevealed: () -> Unit,
) {
  // Asked by a notification: brought into view once its day is shown, then forgotten, so going
  // through the days afterwards leaves the page where it is.
  val bringIntoView = remember { BringIntoViewRequester() }
  // Read only when revealing, so its changes do not recompose the card.
  var size by remember { mutableStateOf(IntSize.Zero) }
  val clearance = with(LocalDensity.current) { AddMissionClearance.toPx() }
  LaunchedEffect(revealed) {
    if (revealed) {
      // Once laid out, e.g. when revealed as the page opens: until then its size is unknown.
      val laidOut = snapshotFlow { size }.first { it != IntSize.Zero }
      // With the floating Add mission's clearance below it, so the button does not cover it.
      bringIntoView.bringIntoView(
          Rect(0f, 0f, laidOut.width.toFloat(), laidOut.height.toFloat() + clearance)
      )
      onRevealed()
    }
  }
  val staffing = staffingOf(mission)
  val tone = missionTone(mission, MaterialTheme.shifterColors)
  MissionCard(
      title = mission.title,
      slot = missionSlot(mission.startAt, mission.endAt, day, zone),
      team =
          when {
            mission.teamId == null -> stringResource(R.string.overview_team_general)
            // Its team was not found, e.g. deleted: not shown as General, which means none.
            else -> teamName ?: stringResource(R.string.overview_team_unknown)
          },
      modifier =
          Modifier.bringIntoViewRequester(bringIntoView)
              .onSizeChanged { size = it }
              // A completed mission can no longer be changed, so it does not open the form.
              .clickable(
                  enabled = !mission.isCompleted,
                  onClickLabel = stringResource(R.string.overview_edit_mission),
                  role = Role.Button,
                  onClick = onEdit,
              )
              .testTag(OrganizerOverviewScreenTestTags.mission(mission.id)),
      accent = tone.takeIf { it == MaterialTheme.shifterColors.warning },
      subtitle = { MissionLabels(mission) },
      // At the top, level with the title, however many labels the slot has under it.
      trailing = { AssignedCount(mission, tone, Modifier.align(Alignment.Top)) },
  ) {
    if (mission.assigneeIds.isNotEmpty()) MissionPeople(mission, names)
    MissionFooter(mission, staffing, tone, onAssign)
  }
}

/** Whether the mission is completed, and whether it waits to be synced. */
@Composable
private fun MissionLabels(mission: OverviewMission) {
  if (mission.isCompleted) {
    Text(
        text = stringResource(R.string.overview_mission_completed),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.shifterColors.success,
        modifier = Modifier.testTag(OrganizerOverviewScreenTestTags.completed(mission.id)),
    )
  }
  if (mission.pending) {
    PendingSyncLabel(
        modifier = Modifier.testTag(OrganizerOverviewScreenTestTags.pendingSync(mission.id))
    )
  }
}

/** How many people the mission has out of those it needs, in [tone]. */
@Composable
private fun AssignedCount(mission: OverviewMission, tone: Color, modifier: Modifier = Modifier) {
  val assigned = mission.assigneeIds.size
  // Read as "2 of 4 people" rather than "2 slash 4".
  val description =
      pluralStringResource(
          R.plurals.mission_count_description,
          mission.volunteersNeeded,
          assigned,
          mission.volunteersNeeded,
      )
  Text(
      text = stringResource(R.string.mission_count, assigned, mission.volunteersNeeded),
      style = MaterialTheme.typography.labelMedium,
      fontWeight = FontWeight.SemiBold,
      color = tone,
      modifier =
          modifier
              .semantics { contentDescription = description }
              .testTag(OrganizerOverviewScreenTestTags.assignedCount(mission.id)),
  )
}

/** A chip per person on the mission, in the order they were assigned; unknown names say so. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MissionPeople(mission: OverviewMission, names: Map<String, String?>) {
  FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    mission.assigneeIds.forEach { id ->
      PersonChip(
          name = names[id],
          state = PersonChipState.ASSIGNED,
          modifier = Modifier.testTag(OrganizerOverviewScreenTestTags.person(mission.id, id)),
      )
    }
  }
}

/** How many spots are open, in the colour of the count, then Assign. */
@Composable
private fun MissionFooter(
    mission: OverviewMission,
    staffing: Staffing,
    tone: Color,
    onAssign: () -> Unit,
) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    val open = mission.volunteersNeeded - mission.assigneeIds.size
    Text(
        text =
            when (staffing) {
              Staffing.NOBODY -> stringResource(R.string.overview_status_nobody)
              Staffing.OPEN -> pluralStringResource(R.plurals.overview_status_open, open, open)
              Staffing.FULL -> stringResource(R.string.overview_status_full)
            },
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = tone,
        modifier = Modifier.weight(1f).testTag(OrganizerOverviewScreenTestTags.status(mission.id)),
    )
    TextButton(
        onClick = onAssign,
        modifier = Modifier.testTag(OrganizerOverviewScreenTestTags.assignButton(mission.id)),
    ) {
      Text(stringResource(R.string.overview_assign), fontWeight = FontWeight.SemiBold)
      Icon(
          Icons.AutoMirrored.Filled.KeyboardArrowRight,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
      )
    }
  }
}
