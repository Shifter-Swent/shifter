// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.swent.shifter.ui.attendance

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.checkin.CheckInRules
import com.swent.shifter.model.time.eventDay
import com.swent.shifter.ui.components.FormPrimaryButton
import com.swent.shifter.ui.components.LoadErrorRow
import com.swent.shifter.ui.components.OfflineNotice
import com.swent.shifter.ui.components.PendingSyncLabel
import com.swent.shifter.ui.components.RefreshableList
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.ShifterLoadingIndicatorDefaults
import com.swent.shifter.ui.components.TeamFilterMenu
import com.swent.shifter.ui.components.days.DayHeader
import com.swent.shifter.ui.components.days.DayWithoutMissions
import com.swent.shifter.ui.components.days.EventDayPicker
import com.swent.shifter.ui.components.days.EventDayStrip
import com.swent.shifter.ui.components.days.missionSlot
import com.swent.shifter.ui.components.days.rememberEventDayPicker
import com.swent.shifter.ui.components.refreshAction
import com.swent.shifter.ui.components.time.formatDuration
import com.swent.shifter.ui.theme.shifterColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

object ManagerOverviewTestTags {
  const val SCREEN = "managerOverviewScreen"
  const val SUBTITLE = "managerOverviewSubtitle"
  const val ALL_TEAMS_CHIP = "managerOverviewTeamChip_All"
  const val MISSION_COUNT = "managerOverviewMissionCount"
  const val LOADING = "managerOverviewLoading"
  const val LOAD_ERROR = "managerOverviewLoadError"
  const val RETRY = "managerOverviewRetry"
  const val OFFLINE_NOTICE = "managerOverviewOfflineNotice"
  const val EMPTY = "managerOverviewEmpty"
  const val EMPTY_DAY = "managerOverviewEmptyDay"
  const val MARK_COMPLETED_DIALOG = "managerOverviewMarkCompletedDialog"
  const val MARK_COMPLETED_CONFIRM = "managerOverviewMarkCompletedConfirm"
  const val MARK_COMPLETED_CANCEL = "managerOverviewMarkCompletedCancel"
  const val ADD_MISSION_BUTTON = "managerOverviewAddMissionButton"

  fun teamChip(teamId: String) = "managerOverviewTeamChip_$teamId"

  fun mission(missionId: String) = "managerOverviewMission_$missionId"

  /** The tappable part of a mission card: what expands and collapses it. */
  fun missionHeader(missionId: String) = "managerOverviewMissionHeader_$missionId"

  fun counter(missionId: String) = "managerOverviewCounter_$missionId"

  fun status(missionId: String) = "managerOverviewStatus_$missionId"

  fun present(missionId: String) = "managerOverviewPresent_$missionId"

  /** Those not there yet, before the mission starts: expected rather than [missing]. */
  fun expected(missionId: String) = "managerOverviewExpected_$missionId"

  fun missing(missionId: String) = "managerOverviewMissing_$missionId"

  /** The name of a missing assignee, which checks them in when tapped. */
  fun checkIn(missionId: String, userId: String) = "managerOverviewCheckIn_${missionId}_$userId"

  /** Shown on a present assignee whose check-in is not confirmed by the backend yet. */
  fun pending(missionId: String, userId: String) = "managerOverviewPending_${missionId}_$userId"

  /** Shown on a present assignee checked in by a manager or the organizer. */
  fun manual(missionId: String, userId: String) = "managerOverviewManual_${missionId}_$userId"

  const val PENDING_BANNER = "managerOverviewPendingBanner"
  const val SNACKBAR = "managerOverviewSnackbar"

  fun markCompleted(missionId: String) = "managerOverviewMarkCompleted_$missionId"

  /** Shown on a mission while this phone holds a change to it the backend has not confirmed. */
  fun pendingSync(missionId: String) = "managerOverviewPendingSync_$missionId"

  /** The pencil of a mission card, which opens its edit form. */
  fun edit(missionId: String) = "managerOverviewEdit_$missionId"
}

/** Keeps the cards opened across a configuration change, as a list a Bundle can hold. */
private val ExpandedIdsSaver: Saver<Set<String>, ArrayList<String>> =
    Saver(save = { ArrayList(it) }, restore = { it.toSet() })

/**
 * The manager's overview of an event: the missions of the teams they manage, one day of the event
 * at a time, by start time, each with who is present. Stateless but for which team is filtered on,
 * which day is shown and which cards are expanded, all kept across a configuration change.
 *
 * The days are picked from a strip, as in the volunteer's Planning: it opens on today (the first
 * day before the event, the last one after it), and an event of one day has no strip.
 *
 * @param now when the screen is read, which decides whose check-in is open, who is late, and which
 *   day is today. Nothing ticks here: the caller must pass a [Instant] it refreshes regularly,
 *   every minute or so, or a mission will stay "Check-in not open yet" long after it has opened.
 * @param zone the time zone the times and days are counted in, the device's one in the app.
 * @param onCheckIn checks a missing assignee in by hand, when their name is tapped, from a mission
 *   card or from the now card at the top.
 * @param onViewOnMap shows the team on the map, the one action of the now card at the top, which is
 *   drawn for a manager only: the organizer watches every team of the event, not one.
 * @param onUndoCheckIn takes back the manual check-in of [AttendanceUiState.undoableCheckIn].
 * @param onUndoWindowOver called once its "Undo" is gone unused, which sends that check-in.
 * @param onCheckInErrorShown called once the oldest of [AttendanceUiState.checkInErrors] has been
 *   shown.
 * @param onMarkCompleted called with a mission the manager has confirmed closing.
 * @param onCompletionFailureShown called once the failure to close a mission has been reported.
 * @param onAddMission opens the mission creation form. Its button is shown only when it is given,
 *   and only to a manager: the organizer adds missions from their own Overview.
 * @param onEditMission opens the edit form of a mission. Its pencil is shown only when it is given,
 *   to a manager, on a mission they can still change: the organizer edits missions from their own
 *   Overview.
 * @param initialTeamId the team picked at first, as a notification about that team asks; all the
 *   teams when null. It filters only while the menu offers it, as a team picked there does.
 * @param revealMissionId a mission to show at first, as a notification about it asks: once the
 *   missions are read, its day is shown with every team, its card expanded and brought into view. A
 *   mission that is not one of them leaves the Overview as it is.
 */
@Composable
fun ManagerOverviewContent(
    state: AttendanceUiState,
    now: Instant,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
    onCheckIn: (missionId: String, userId: String) -> Unit = { _, _ -> },
    onViewOnMap: () -> Unit = {},
    onUndoCheckIn: () -> Unit = {},
    onUndoWindowOver: () -> Unit = {},
    onCheckInErrorShown: () -> Unit = {},
    onMarkCompleted: (String) -> Unit = {},
    onCompletionFailureShown: () -> Unit = {},
    onAddMission: (() -> Unit)? = null,
    onEditMission: ((String) -> Unit)? = null,
    initialTeamId: String? = null,
    revealMissionId: String? = null,
) {
  // The teams of the missions the user may watch: no query of its own, and none invented.
  val teams =
      remember(state.missions) {
        state.missions
            .mapNotNull { mission -> mission.teamId?.let { it to mission.teamName } }
            .distinctBy { it.first }
      }
  // What the now card says, and null where no card is drawn. It is the manager's own, speaking
  // for their team: the organizer watches every team of the event, which "your team" is not, so
  // they keep the missions and their attendance without it. It reads every mission the screen
  // may watch, not the team filtered on, and the current event day alone, which
  // TeamNowState.Quiet leaves to its caller. Nothing before a mission has arrived either: an
  // empty list reads as a day over, which a first load, a failed one and an event with no
  // mission at all are not.
  val teamNow =
      remember(state.missions, state.isOrganizer, now, zone) {
        state.missions
            .takeIf { it.isNotEmpty() && !state.isOrganizer }
            ?.let { teamNowState(it.onEventDayOf(now, zone), now) }
      }
  var pickedTeamId by rememberSaveable { mutableStateOf(initialTeamId) }
  // By id, so filtering a team out and back leaves the cards opened as they were.
  var expandedMissionIds by
      rememberSaveable(stateSaver = ExpandedIdsSaver) { mutableStateOf(emptySet<String>()) }
  // A team whose missions are gone, e.g. after a refresh, stops filtering them all away.
  // Nor does it filter once the menu is gone, down to one team.
  val selectedTeamId = pickedTeamId?.takeIf { id -> teams.size > 1 && teams.any { it.first == id } }
  val teamMissions = state.missions.filter { selectedTeamId == null || it.teamId == selectedTeamId }
  // From all the missions, not the filtered ones: the strip stays the same when a team is picked.
  val dayPicker =
      rememberEventDayPicker(state.eventPeriod, state.missions.map { it.startAt }, now, zone)
  val missions = teamMissions.filter { dayPicker.isShown(it.startAt) }
  // Without a strip nothing says which day is shown: the date then goes on the cards of any other
  // day than today.
  val cardDay = if (dayPicker.showsStrip) dayPicker.shown else dayPicker.today
  val listState = rememberLazyListState()
  RevealMission(
      missionId = revealMissionId,
      state = state,
      shown = missions,
      dayPicker = dayPicker,
      zone = zone,
      listState = listState,
      onReveal = { id ->
        pickedTeamId = null
        expandedMissionIds = expandedMissionIds + id
      },
  )
  // By id, so the question survives a configuration change.
  var confirmingMissionId by rememberSaveable { mutableStateOf<String?>(null) }
  // One host for every message of the screen, so they are shown one after the other rather than
  // over each other.
  val snackbarHostState = remember { SnackbarHostState() }
  val completionFailed = stringResource(R.string.attendance_mark_completed_failed)
  val retry = stringResource(R.string.attendance_retry)
  LaunchedEffect(state.completionFailedMissionId) {
    val missionId = state.completionFailedMissionId ?: return@LaunchedEffect
    // With an action, the default duration would never dismiss it.
    val result =
        snackbarHostState.showSnackbar(
            completionFailed,
            actionLabel = retry,
            duration = SnackbarDuration.Long,
        )
    onCompletionFailureShown()
    if (result == SnackbarResult.ActionPerformed) onMarkCompleted(missionId)
  }
  CheckInMessages(
      host = snackbarHostState,
      undoable = state.undoableCheckIn,
      failures = state.checkInErrors,
      onUndo = onUndoCheckIn,
      onUndoWindowOver = onUndoWindowOver,
      onErrorShown = onCheckInErrorShown,
  )
  RefreshableList(
      isLoading = state.isLoading,
      // The list's own spinner says it while there are no missions to keep.
      hasContent = teamMissions.isNotEmpty(),
      onRefresh = onRetry,
      modifier = modifier.fillMaxSize(),
  ) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().testTag(ManagerOverviewTestTags.SCREEN),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      teamNow?.let {
        item {
          TeamNowCard(
              state = it,
              now = now,
              onCheckIn = onCheckIn,
              onViewOnMap = onViewOnMap,
              zone = zone,
          )
        }
      }
      if (state.isOrganizer) item { Header() }
      if (onAddMission != null && !state.isOrganizer) {
        item {
          FormPrimaryButton(
              text = stringResource(R.string.overview_add_mission),
              onClick = onAddMission,
              testTag = ManagerOverviewTestTags.ADD_MISSION_BUTTON,
          )
        }
      }
      if (state.loadFailed) item { LoadError(onRetry) }
      if (state.offline) {
        item { OfflineNotice(Modifier.testTag(ManagerOverviewTestTags.OFFLINE_NOTICE)) }
      }
      if (state.pendingCheckInCount > 0) item { PendingBanner(state.pendingCheckInCount) }
      item {
        // Never "0 missions" before there is an answer: that reads as having none.
        val count = missions.size.takeUnless { it == 0 && !state.isLoaded }
        MissionsHeader(
            count = count,
            teams = teams,
            selectedTeamId = selectedTeamId,
            onSelectTeam = { pickedTeamId = it },
            dayPicker = dayPicker,
            teamMissions = teamMissions,
        )
      }
      // The cards must stay the last items of the list: RevealMission counts their index from the
      // end, so an item added below them would scroll to the wrong card.
      items(missions, key = { it.id }) { mission ->
        MissionCard(
            mission = mission,
            status = mission.status(now),
            expanded = mission.id in expandedMissionIds,
            canMarkCompleted = !state.isOrganizer && mission.canBeMarkedCompleted(now),
            isMarkingCompleted = mission.id in state.markingCompletedIds,
            day = cardDay,
            zone = zone,
            // Each card on its own: opening one leaves the others as they are.
            onToggle = { expandedMissionIds = expandedMissionIds.toggled(mission.id) },
            onMarkCompleted = { confirmingMissionId = mission.id },
            onCheckIn = { userId -> onCheckIn(mission.id, userId) },
            // Not while it is being closed: it is about to be completed, which cannot be changed.
            onEdit =
                onEditMission
                    ?.takeIf {
                      !state.isOrganizer &&
                          !mission.isCompleted(now) &&
                          mission.id !in state.markingCompletedIds
                    }
                    ?.let { edit -> { edit(mission.id) } },
        )
      }
      if (missions.isEmpty()) {
        item {
          NoMissions(
              teamHasMissions = teamMissions.isNotEmpty(),
              isLoading = state.isLoading,
              isEmpty = state.isEmpty,
              shownDay = dayPicker.shown,
          )
        }
      }
    }
    SnackbarHost(
        snackbarHostState,
        modifier = Modifier.align(Alignment.BottomCenter).testTag(ManagerOverviewTestTags.SNACKBAR),
    )
  }
  confirmingMissionId?.let { missionId ->
    MarkCompletedDialog(
        onConfirm = {
          confirmingMissionId = null
          onMarkCompleted(missionId)
        },
        onDismiss = { confirmingMissionId = null },
    )
  }
}

/**
 * The title of the missions, with their [count] once known, the team menu from two [teams] on, and
 * the day strip, whose days with a mission of [teamMissions] get a dot.
 */
@Composable
private fun MissionsHeader(
    count: Int?,
    teams: List<Pair<String, String?>>,
    selectedTeamId: String?,
    onSelectTeam: (String?) -> Unit,
    dayPicker: EventDayPicker,
    teamMissions: List<AttendanceMission>,
) {
  // A team that no longer exists keeps its missions filterable, under no name of its own.
  val unknownTeam = stringResource(R.string.attendance_team_unknown)
  DayHeader(
      title = stringResource(R.string.attendance_missions_title),
      // Always there, so screen readers can refresh with no mission listed too.
      titleModifier = Modifier.refreshAction(),
      // Offered from two teams on: with one, it would filter nothing away.
      filter =
          if (teams.size > 1) {
            {
              TeamFilterMenu(
                  teams = teams.map { (id, name) -> id to (name ?: unknownTeam) },
                  selectedTeamId = selectedTeamId,
                  onSelectTeam = onSelectTeam,
                  allTestTag = ManagerOverviewTestTags.ALL_TEAMS_CHIP,
                  teamTestTag = ManagerOverviewTestTags::teamChip,
              )
            }
          } else null,
      onBackToToday = dayPicker.onBackToToday,
      hint =
          count?.let {
            {
              Text(
                  text = pluralStringResource(R.plurals.attendance_mission_count, it, it),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.shifterColors.mutedText,
                  modifier = Modifier.testTag(ManagerOverviewTestTags.MISSION_COUNT),
              )
            }
          },
      // The days of the team picked get a dot.
      strip =
          if (dayPicker.showsStrip) {
            { EventDayStrip(dayPicker, dayPicker.daysOf(teamMissions.map { it.startAt })) }
          } else null,
  )
}

/** What the list says when the day shown has no mission, or nothing while it would mislead. */
@Composable
private fun NoMissions(
    teamHasMissions: Boolean,
    isLoading: Boolean,
    isEmpty: Boolean,
    shownDay: LocalDate,
) {
  when {
    // Other days, or other teams on other days, have missions: only this one has none.
    teamHasMissions ->
        DayWithoutMissions(shownDay, Modifier.testTag(ManagerOverviewTestTags.EMPTY_DAY))
    // A reload keeps the cards already shown instead of replacing them with the spinner.
    isLoading ->
        ShifterLoadingIndicator(
            modifier = Modifier.testTag(ManagerOverviewTestTags.LOADING),
            size = ShifterLoadingIndicatorDefaults.SmallSize,
        )
    // Already "loaded, did not fail, nothing there". A team that was picked always has a
    // mission, since the chips come from the missions: what it leaves empty is a day.
    isEmpty -> EmptyMessage(R.string.attendance_no_missions)
  }
}

/** These ids with [id] taken out if it is one of them, or added if not. */
private fun Set<String>.toggled(id: String): Set<String> = if (id in this) this - id else this + id

/**
 * Shows in [host] the "checked in · Undo" action of the last manual check-in, and why check-ins
 * failed, one after the other, oldest first.
 *
 * The snackbar decides when the undo window ends: the check-in is only sent once "Undo" is gone
 * ([onUndoWindowOver]), so it can never be tapped for a check-in already sent, however long an
 * accessibility setting keeps it on screen.
 */
@Composable
private fun CheckInMessages(
    host: SnackbarHostState,
    undoable: UndoableCheckIn?,
    failures: List<ManualCheckInFailure>,
    onUndo: () -> Unit,
    onUndoWindowOver: () -> Unit,
    onErrorShown: () -> Unit,
) {
  val unnamed = stringResource(R.string.attendance_volunteer_unknown)
  val checkedIn = undoable?.let {
    stringResource(R.string.attendance_checked_in, it.displayName?.ifBlank { null } ?: unnamed)
  }
  val undo = stringResource(R.string.attendance_undo)
  LaunchedEffect(undoable) {
    // Only an "Undo" of an earlier check-in, never a failure that is still being shown.
    host.currentSnackbarData?.takeIf { it.visuals.actionLabel == undo }?.dismiss()
    if (checkedIn != null) {
      when (host.showSnackbar(checkedIn, actionLabel = undo, duration = SnackbarDuration.Short)) {
        SnackbarResult.ActionPerformed -> onUndo()
        SnackbarResult.Dismissed -> onUndoWindowOver()
      }
    }
  }
  val failure = failures.firstOrNull()
  val errorMessage = failure?.let {
    val name = it.displayName?.ifBlank { null } ?: unnamed
    when (it.reason) {
      ManualCheckInError.NOT_ALLOWED ->
          stringResource(R.string.attendance_check_in_not_allowed, name)
      ManualCheckInError.FAILED -> stringResource(R.string.attendance_check_in_failed, name)
      // Read from the rule, so the message cannot drift from it.
      ManualCheckInError.OUTSIDE_WINDOW ->
          stringResource(
              R.string.attendance_check_in_outside_window,
              name,
              formatDuration(CheckInRules.OPENS_BEFORE_START),
          )
    }
  }
  // Keyed on the whole list, not its first failure: once that is shown and taken out, an equal one
  // behind it, such as the same volunteer refused twice, must still be shown. A failure added while
  // one is shown shows that one again from the start, so none is cut short.
  LaunchedEffect(failures) {
    if (errorMessage != null) {
      host.showSnackbar(errorMessage, duration = SnackbarDuration.Short)
      onErrorShown()
    }
  }
}

/** Asks before closing a mission, since it cannot be undone. */
@Composable
private fun MarkCompletedDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
  AlertDialog(
      onDismissRequest = onDismiss,
      modifier = Modifier.testTag(ManagerOverviewTestTags.MARK_COMPLETED_DIALOG),
      title = { Text(stringResource(R.string.attendance_mark_completed_title)) },
      text = { Text(stringResource(R.string.attendance_mark_completed_message)) },
      confirmButton = {
        TextButton(
            onClick = onConfirm,
            modifier = Modifier.testTag(ManagerOverviewTestTags.MARK_COMPLETED_CONFIRM),
        ) {
          Text(stringResource(R.string.attendance_mark_completed))
        }
      },
      dismissButton = {
        TextButton(
            onClick = onDismiss,
            modifier = Modifier.testTag(ManagerOverviewTestTags.MARK_COMPLETED_CANCEL),
        ) {
          Text(stringResource(R.string.attendance_mark_completed_cancel))
        }
      },
  )
}

/**
 * Shows the mission [missionId] once, as a notification about it asks. Once [state] has read it,
 * [onReveal] lists every team and expands its card, [dayPicker] shows its day, and [listState]
 * scrolls to its card among [shown], the cards of that day. Read before it, it waits, through a
 * failed load too, so Retry still shows it; so it does while the missions come from the phone's
 * cache, which may miss a recent one. Missions from the backend without it drop it.
 *
 * The cards are the last items of the list, so a card's index is counted from the end: the items
 * above them, which depend on the role and the state, are not counted again here.
 */
@Composable
private fun RevealMission(
    missionId: String?,
    state: AttendanceUiState,
    shown: List<AttendanceMission>,
    dayPicker: EventDayPicker,
    zone: ZoneId,
    listState: LazyListState,
    onReveal: (String) -> Unit,
) {
  // Kept through a rotation until it is handled, then never asked again.
  var pending by rememberSaveable { mutableStateOf(missionId) }
  var scrollTo by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(pending, state.missions, state.isLoaded) {
    val id = pending ?: return@LaunchedEffect
    if (!state.isLoaded) return@LaunchedEffect
    val mission = state.missions.firstOrNull { it.id == id }
    // Missions from the phone's cache may not have it yet: it waits for the backend's (#809).
    if (mission == null && !state.missionsConfirmed) return@LaunchedEffect
    pending = null
    if (mission == null) return@LaunchedEffect
    onReveal(id)
    dayPicker.show(mission.startAt.eventDay(zone))
    scrollTo = id
  }
  LaunchedEffect(scrollTo, shown) {
    val index = shown.indexOfFirst { it.id == scrollTo }
    if (index < 0) return@LaunchedEffect
    // A frame later, the list has been measured with the cards of the day just shown.
    withFrameNanos {}
    listState.animateScrollToItem(listState.layoutInfo.totalItemsCount - shown.size + index)
    scrollTo = null
  }
}

/** Whether the load has come back with missions to count: neither running, nor failed. */
private val AttendanceUiState.isLoaded: Boolean
  get() = !isLoading && !loadFailed

/**
 * The part the reader has in the event watched, the organizer's alone: the manager's now card at
 * the top already says whose team this is. The event's name is in the top bar of the tab.
 */
@Composable
private fun Header() {
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(
        text = stringResource(R.string.attendance_subtitle_organizer),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.shifterColors.mutedText,
        modifier = Modifier.testTag(ManagerOverviewTestTags.SUBTITLE),
    )
  }
}

/**
 * Check-ins recorded on this phone and not sent yet. Firestore only sends them while the app runs,
 * so the manager is asked to keep it open rather than to assume they are saved.
 */
@Composable
private fun PendingBanner(count: Int) {
  Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Icon(
        Icons.Filled.CloudOff,
        contentDescription = null,
        tint = MaterialTheme.shifterColors.warning,
        modifier = Modifier.size(16.dp),
    )
    Text(
        text = pluralStringResource(R.plurals.attendance_pending_check_ins, count, count),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.shifterColors.warning,
        modifier = Modifier.testTag(ManagerOverviewTestTags.PENDING_BANNER),
    )
  }
}

@Composable
private fun EmptyMessage(text: Int) {
  Text(
      text = stringResource(text),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.shifterColors.mutedText,
      modifier = Modifier.testTag(ManagerOverviewTestTags.EMPTY),
  )
}

@Composable
private fun LoadError(onRetry: () -> Unit) =
    LoadErrorRow(
        message = stringResource(R.string.attendance_load_failed),
        retryLabel = stringResource(R.string.attendance_retry),
        onRetry = onRetry,
        messageTag = ManagerOverviewTestTags.LOAD_ERROR,
        retryTag = ManagerOverviewTestTags.RETRY,
    )

/**
 * One mission and its live attendance. Only the header is tappable, so the counter and the lists
 * keep their own accessibility nodes instead of being merged into the card; and it is tappable only
 * when there is something under it, so the arrow never flips on an empty card.
 *
 * @param day the day the schedule leaves out: the one picked in the strip, or today without one.
 * @param onEdit opens the mission's edit form from a pencil in the header, none when null.
 */
@Composable
private fun MissionCard(
    mission: AttendanceMission,
    status: AttendanceStatus,
    expanded: Boolean,
    canMarkCompleted: Boolean,
    isMarkingCompleted: Boolean,
    day: LocalDate,
    zone: ZoneId,
    onToggle: () -> Unit,
    onMarkCompleted: () -> Unit,
    onCheckIn: (userId: String) -> Unit,
    onEdit: (() -> Unit)?,
) {
  val shape = RoundedCornerShape(18.dp)
  // Nobody can be present before the check-in opens, and nobody is known while it is not.
  val expandable = mission.attendanceKnown && status != AttendanceStatus.NOT_OPEN
  Column(
      modifier =
          Modifier.fillMaxWidth()
              .clip(shape)
              .background(MaterialTheme.colorScheme.surfaceVariant)
              .border(1.dp, MaterialTheme.colorScheme.outline, shape)
              .padding(16.dp)
              .testTag(ManagerOverviewTestTags.mission(mission.id)),
      verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .then(
                    if (!expandable) Modifier
                    else
                        Modifier.clickable(
                                onClickLabel =
                                    stringResource(
                                        if (expanded) R.string.attendance_collapse
                                        else R.string.attendance_expand
                                    ),
                                onClick = onToggle,
                            )
                            // What screen readers focus when it expands: its title is read with it.
                            .refreshAction()
                )
                .testTag(ManagerOverviewTestTags.missionHeader(mission.id)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = mission.title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            // Focused on its own when the header does not expand.
            modifier = Modifier.refreshAction(),
        )
        Text(
            text =
                stringResource(
                    R.string.attendance_mission_subtitle,
                    when {
                      mission.teamId == null -> stringResource(R.string.attendance_team_general)
                      else -> mission.teamName ?: stringResource(R.string.attendance_team_unknown)
                    },
                    missionSlot(mission.startAt, mission.endAt, day, zone),
                ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.shifterColors.mutedText,
        )
        if (mission.pending) {
          PendingSyncLabel(
              modifier = Modifier.testTag(ManagerOverviewTestTags.pendingSync(mission.id))
          )
        }
      }
      // A button of its own, so tapping it opens the form without expanding the card.
      if (onEdit != null) {
        IconButton(
            onClick = onEdit,
            // As large as a touch target, so a tap meant for it never lands on the card.
            modifier = Modifier.size(48.dp).testTag(ManagerOverviewTestTags.edit(mission.id)),
        ) {
          Icon(
              imageVector = Icons.Filled.Edit,
              contentDescription = stringResource(R.string.overview_edit_mission),
              tint = MaterialTheme.colorScheme.primary,
          )
        }
      }
      if (expandable) {
        Icon(
            imageVector =
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.shifterColors.mutedText,
        )
      }
    }

    // The label sits directly above the count.
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
          text = stringResource(R.string.attendance_live_check_in),
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.shifterColors.mutedText,
          letterSpacing = 1.sp,
      )
      Row(verticalAlignment = Alignment.CenterVertically) {
        val unknown =
            pluralStringResource(
                R.plurals.attendance_count_unknown_description,
                mission.volunteersNeeded,
                mission.volunteersNeeded,
            )
        Text(
            text =
                stringResource(
                    R.string.attendance_counter,
                    // An unknown attendance is not nobody present, so it is not counted as 0.
                    if (mission.attendanceKnown) mission.presentCount.toString()
                    else stringResource(R.string.attendance_count_unknown),
                    mission.volunteersNeeded,
                ),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier =
                Modifier.weight(1f)
                    // A dash reads as nothing at all, so it is spelled out instead.
                    .then(
                        if (mission.attendanceKnown) Modifier
                        else Modifier.semantics { contentDescription = unknown }
                    )
                    .testTag(ManagerOverviewTestTags.counter(mission.id)),
        )
        StatusLabel(status, ManagerOverviewTestTags.status(mission.id))
      }
    }

    if (expanded && expandable) {
      MissionPeople(mission = mission, status = status, zone = zone, onCheckIn = onCheckIn)
    }

    if (canMarkCompleted) {
      FormPrimaryButton(
          text = stringResource(R.string.attendance_mark_completed),
          onClick = onMarkCompleted,
          testTag = ManagerOverviewTestTags.markCompleted(mission.id),
          enabled = !isMarkingCompleted,
          isLoading = isMarkingCompleted,
      )
    }
  }
}

/**
 * Who is there and who is not yet, under the divider of an expanded card: the sections of
 * [MissionCard] that depend on nothing but the mission and its status.
 */
@Composable
private fun MissionPeople(
    mission: AttendanceMission,
    status: AttendanceStatus,
    zone: ZoneId,
    onCheckIn: (userId: String) -> Unit,
) {
  HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
  People(
      label = stringResource(R.string.attendance_present, mission.presentCount),
      people = mission.presentAssignees,
      icon = Icons.Filled.Check,
      tint = MaterialTheme.shifterColors.success,
      zone = zone,
      testTag = ManagerOverviewTestTags.present(mission.id),
      missionId = mission.id,
  )
  if (mission.missingAssignees.isNotEmpty()) {
    // Before the start they are merely awaited; only once it has begun are they late.
    val early = status == AttendanceStatus.EARLY
    People(
        missionId = mission.id,
        // Once the mission is completed, by hand or past its end, a check-in would record the
        // tap rather than an arrival, so the names are no longer tappable, and the section says
        // so.
        onCheckIn = onCheckIn.takeUnless { status == AttendanceStatus.COMPLETED },
        hint =
            if (status == AttendanceStatus.COMPLETED) R.string.attendance_check_in_closed
            else R.string.attendance_tap_to_check_in,
        label =
            stringResource(
                if (early) R.string.attendance_expected else R.string.attendance_missing,
                mission.missingAssignees.size,
            ),
        people = mission.missingAssignees,
        icon = Icons.Filled.RadioButtonUnchecked,
        tint =
            if (early) MaterialTheme.shifterColors.mutedText
            else MaterialTheme.shifterColors.warning,
        zone = zone,
        testTag =
            if (early) ManagerOverviewTestTags.expected(mission.id)
            else ManagerOverviewTestTags.missing(mission.id),
    )
  }
}

/** Nothing at all when there is nothing to report, so a staffed mission stays quiet. */
@Composable
private fun StatusLabel(status: AttendanceStatus, testTag: String) {
  val label: Int
  val color: Color
  var icon: ImageVector? = null
  when (status) {
    AttendanceStatus.NOT_OPEN -> {
      label = R.string.attendance_check_in_not_open
      color = MaterialTheme.shifterColors.mutedText
    }
    AttendanceStatus.FAILED -> {
      label = R.string.attendance_unavailable
      color = MaterialTheme.colorScheme.error
    }
    AttendanceStatus.WAITING -> {
      label = R.string.attendance_waiting
      color = MaterialTheme.shifterColors.mutedText
    }
    AttendanceStatus.EARLY -> {
      label = R.string.attendance_check_in_open
      color = MaterialTheme.shifterColors.mutedText
    }
    AttendanceStatus.COMPLETED -> {
      label = R.string.attendance_completed
      color = MaterialTheme.shifterColors.success
      icon = Icons.Filled.Check
    }
    AttendanceStatus.UNDERSTAFFED -> {
      label = R.string.attendance_understaffed
      color = MaterialTheme.shifterColors.warning
      icon = Icons.Filled.Warning
    }
    AttendanceStatus.STAFFED -> return
  }
  Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    icon?.let { Icon(it, contentDescription = null, tint = color, modifier = Modifier.size(14.dp)) }
    Text(
        text = stringResource(label),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = color,
        modifier = Modifier.testTag(testTag),
    )
  }
}

/** The people of one section of an expanded card, with their arrival time when they have one. */
@Composable
private fun People(
    label: String,
    people: List<AttendanceVolunteer>,
    icon: ImageVector,
    tint: Color,
    zone: ZoneId,
    testTag: String,
    missionId: String,
    onCheckIn: ((userId: String) -> Unit)? = null,
    @StringRes hint: Int? = null,
) {
  Column(modifier = Modifier.testTag(testTag), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.shifterColors.mutedText,
    )
    // Once for the section rather than on every name; each name still says it to screen readers.
    if (hint != null) {
      Text(
          text = stringResource(hint),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.shifterColors.mutedText,
      )
    }
    people.forEach { volunteer ->
      AttendanceVolunteerRow(
          volunteer = volunteer,
          checkInTestTag = ManagerOverviewTestTags.checkIn(missionId, volunteer.userId),
          leading = {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
          },
          onCheckIn = onCheckIn?.let { checkIn -> { checkIn(volunteer.userId) } },
      ) {
        AttendanceCheckInDetails(
            volunteer = volunteer,
            zone = zone,
            manualTestTag = ManagerOverviewTestTags.manual(missionId, volunteer.userId),
            pendingTestTag = ManagerOverviewTestTags.pending(missionId, volunteer.userId),
        )
      }
    }
  }
}
