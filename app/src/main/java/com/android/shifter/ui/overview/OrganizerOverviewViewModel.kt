// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.overview

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.Synced
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.mission.AssigneeCandidates
import com.swent.shifter.model.mission.AssigneeOption
import com.swent.shifter.model.mission.AssigneesAboveVolunteersException
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionRepository
import com.swent.shifter.model.mission.MissionRepositoryException
import com.swent.shifter.model.mission.isCompleted
import com.swent.shifter.model.schedule.timeSlotOrNull
import com.swent.shifter.model.sync.SyncScope
import com.swent.shifter.model.sync.SyncTimeRepository
import com.swent.shifter.model.sync.SyncTracker
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.displayNames
import com.swent.shifter.ui.components.OFFLINE_NOTICE_GRACE_MILLIS
import com.swent.shifter.ui.mission.AssignState
import com.swent.shifter.ui.mission.AssigneeSelection
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Where the deletion of the event stands, from its Overview. A deletion that did not finish can
 * only be finished: the event may already be partly gone, and the rules then refuse any other write
 * to it.
 */
enum class EventDeletion {
  /** Not asked for: the Overview as usual. */
  NONE,
  /** The organizer is asked to confirm. */
  CONFIRMING,
  /** Being deleted, once confirmed: it can no longer be called off. */
  DELETING,
  /** Failed before anything was deleted: the organizer may try again or keep the event. */
  NOT_DELETED,
  /**
   * Did not finish, now or before the Overview was opened: it stopped midway, or failed with the
   * event unreadable, so that nothing tells whether it started. Either way, it can only be
   * finished.
   */
  UNFINISHED,
  /** Finishing a deletion that did not finish. */
  FINISHING,
  /** Finishing failed again: as [UNFINISHED], and the screen says so. */
  STILL_UNFINISHED,
  /** Deleted: the screen leaves the event. */
  DELETED,
}

/** A team ("pôle") of the event, offered as a filter of the missions. */
data class OverviewTeam(val id: String, val name: String)

/**
 * A mission as the management screen lists it.
 *
 * @property teamId id of the team the mission belongs to, or null for "General", no team.
 * @property startAt when the mission starts, which decides the day of the event it is listed on.
 * @property endAt when the mission ends, shown with [startAt] as its slot.
 * @property volunteersNeeded how many people the mission needs, the most that can be assigned.
 * @property assigneeIds ids of the people assigned to the mission.
 * @property pending whether the mission was saved on this phone but not confirmed by the backend
 *   yet, as [Mission.pending] says.
 */
data class OverviewMission(
    val id: String,
    val title: String,
    val teamId: String?,
    val isCompleted: Boolean,
    val startAt: Instant,
    val endAt: Instant,
    val volunteersNeeded: Int = 1,
    val assigneeIds: List<String> = emptyList(),
    val pending: Boolean = false,
)

/**
 * State of the organizer's management screen of an event.
 *
 * @property missions every mission of the event, by start time.
 * @property selectedTeamId the team whose missions are listed, or null to list them all.
 * @property loadFailed whether the last load failed. Data from an earlier load is kept and shown.
 * @property assigning the assignees being edited, or null when no mission is being assigned.
 * @property eventPeriod when the event starts and ends, so the screen can offer each of its days,
 *   or null until the event has been read.
 * @property assignedMissionDeleted whether a save of the assignees found the mission deleted, to be
 *   told once: the screen shows it, then calls [OrganizerOverviewViewModel.deletedMissionShown].
 * @property assigneeNames the names of the people assigned to the missions, by id: null or no entry
 *   when the name is unknown (no name, or a profile not read), which the screen shows the same way.
 *   A name already read stays when a later read fails.
 * @property revealMissionId a mission a notification asked to show, one of [missions], with every
 *   team listed: the screen shows its day and brings it into view, then calls
 *   [OrganizerOverviewViewModel.missionRevealed].
 * @property offline whether the teams and missions shown may be out of date or incomplete: they
 *   came from the phone's cache for more than [OrganizerOverviewViewModel.OFFLINE_GRACE_MILLIS], or
 *   they stopped being followed after the connection was lost, until they are followed again.
 * @property connected whether the teams and missions last read came from the backend, so that the
 *   connection is known to work. False until then, and as soon as they come from the cache again or
 *   the connection is lost, unlike [offline], which only says so after a grace.
 * @property deletion where the deletion of the event stands, [EventDeletion.NONE] until it is asked
 *   for or the event is read as being deleted.
 * @property lastSyncedAt when the event's data was last known to be up to date on this phone, for
 *   the [offline] notice (#1055); null while it never was, or cannot be read.
 * @property deletionSlow whether the deletion being run, or finished, lasts longer than
 *   [OrganizerOverviewViewModel.DELETION_SLOW_MILLIS], so the screen offers to leave it running in
 *   the background. False once it ends.
 */
data class OrganizerOverviewUiState(
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val teams: List<OverviewTeam> = emptyList(),
    val missions: List<OverviewMission> = emptyList(),
    val selectedTeamId: String? = null,
    val assigning: AssignState? = null,
    val eventPeriod: ClosedRange<Instant>? = null,
    val assignedMissionDeleted: Boolean = false,
    val assigneeNames: Map<String, String?> = emptyMap(),
    val revealMissionId: String? = null,
    val offline: Boolean = false,
    val deletion: EventDeletion = EventDeletion.NONE,
    val lastSyncedAt: Instant? = null,
    val deletionSlow: Boolean = false,
    val connected: Boolean = false,
) {
  /**
   * Whether finishing an interrupted deletion may be tried: the lists came from the backend, which
   * proves the connection, or could not be read at all, which says nothing about it and must not
   * leave the organizer with a button that never works.
   */
  val canFinishDeletion: Boolean
    get() = connected || loadFailed

  /** The missions of the selected team, or all of them when none is selected. */
  val visibleMissions: List<OverviewMission>
    get() =
        if (selectedTeamId == null) missions else missions.filter { it.teamId == selectedTeamId }

  /** Name of the team [teamId], or null for "General" or a team that no longer exists. */
  fun teamName(teamId: String?): String? = teams.firstOrNull { it.id == teamId }?.name

  /**
   * Whether the members will see that the event was deleted (#802): only an event that is not over
   * leaves them a notice, and the period is unknown until the event is read.
   */
  fun membersWillBeTold(now: Instant): Boolean = eventPeriod?.endInclusive?.isAfter(now) == true

  /** Completed missions of the whole event: the progress ignores the team filter. */
  val completedCount: Int
    get() = missions.count { it.isCompleted }

  /** Share of the event's missions that are completed, from 0 to 1; 0 when there is none. */
  val progress: Float
    get() = if (missions.isEmpty()) 0f else completedCount.toFloat() / missions.size

  /**
   * The event has missions still to come but none of its missions has anyone yet, so the screen
   * points to Generate schedule. Like the progress, it counts every mission of the event, whatever
   * the team picked: one person on a mission of another team means a schedule was started. False
   * without missions to come (nothing left to schedule) and after a failed load (the missions shown
   * may be out of date).
   */
  val noScheduleYet: Boolean
    get() =
        !loadFailed && missions.any { !it.isCompleted } && missions.all { it.assigneeIds.isEmpty() }
}

/**
 * Follows the missions and teams of the event [eventId] for its management screen, filters the
 * missions by team, assigns people to a mission, and deletes the event. Also reads the event from
 * [eventRepository], for the days the screen offers and a deletion it stopped midway, and the names
 * of the people assigned from [userRepository].
 *
 * Opening it gives the teams created before the public cards theirs (#474), through
 * [TeamRepository.ensurePublicCards].
 *
 * The teams and missions are followed rather than read once: after the app was in the background,
 * Firestore may be offline for a moment and answer from a cache that misses the teams (#809). The
 * lists are shown at once, and replaced as soon as the backend answers; while they come from the
 * cache, the screen says so ([OrganizerOverviewUiState.offline]). Each read of them is passed to a
 * [SyncTracker], which keeps in [syncTimes] when the event's data was last synced, for
 * [OrganizerOverviewUiState.lastSyncedAt].
 *
 * @param currentUserId returns the signed-in user's id, whose sync times are kept, or null when
 *   nobody is signed in, while the app goes back to sign-in: no time is kept then.
 * @param now the clock telling which missions are completed, and dating each sync.
 */
class OrganizerOverviewViewModel(
    private val eventId: String,
    private val missionRepository: MissionRepository,
    private val teamRepository: TeamRepository,
    private val assigneeCandidates: AssigneeCandidates,
    private val eventRepository: EventRepository,
    private val userRepository: UserRepository,
    currentUserId: () -> String?,
    syncTimes: SyncTimeRepository,
    private val now: () -> Instant = Instant::now,
) : ViewModel() {

  private val _uiState = MutableStateFlow(OrganizerOverviewUiState())
  val uiState: StateFlow<OrganizerOverviewUiState> = _uiState.asStateFlow()

  /** Keeps when the event's data was last synced, from each read of its teams and missions. */
  private val syncTracker: SyncTracker? =
      currentUserId()?.let { SyncTracker(syncTimes, it, SyncScope.Event(eventId), now) }

  private var candidatesJob: Job? = null

  // The load running, cancelled by the next one so an older answer never overwrites a newer one.
  private var loadJob: Job? = null

  // A mission a notification asked to show before the missions were read, or that the missions
  // read from the cache did not have yet: the next missions that hold it show it, and the first
  // ones from the backend drop it either way (#809).
  private var pendingReveal: String? = null

  // The event's reading running, apart from the load so that the lists coming back from the backend
  // can ask for it again without cancelling them.
  private var eventJob: Job? = null

  // Whether the event was read once: the deletion it stopped midway is only known from then on.
  private var eventRead = false

  // Whether the missions shown came from the phone's cache, which may miss recent ones.
  private var missionsFromCache = true

  // Whether the teams shown came from the phone's cache, which may miss some of them.
  private var teamsFromCache = true

  // How many times the missions followed were shown, so a save can tell whether they were shown
  // since it began, and already hold its change or a newer state (#1077).
  private var missionsShown = 0L

  init {
    syncTracker?.let { tracker ->
      viewModelScope.launch {
        tracker.followLastSynced { at -> _uiState.update { it.copy(lastSyncedAt = at) } }
      }
    }
    refresh()
    // Only the organizer opens this screen, and only they write the cards.
    viewModelScope.launch {
      try {
        teamRepository.ensurePublicCards(eventId)
      } catch (e: TeamRepositoryException) {
        // Nothing here reads the cards, and the next opening tries again.
        Log.w(TAG, "Could not write the public cards of the teams of $eventId", e)
      }
    }
  }

  /**
   * Follows the missions and teams again, e.g. after a mission was added or they could not be
   * followed. The previous following stops first, so they are never followed twice.
   */
  fun refresh() {
    loadJob?.cancel()
    _uiState.update { it.copy(isLoading = true, loadFailed = false) }
    // Alongside the missions, which never wait for it, and kept as soon as it is read, even if the
    // missions fail.
    loadEvent()
    loadJob = viewModelScope.launch { follow() }
  }

  /** Reads the event, replacing a reading still running. */
  private fun loadEvent() {
    eventJob?.cancel()
    eventJob = viewModelScope.launch {
      readEvent()?.let { event ->
        eventRead = true
        _uiState.update { it.showing(event) }
      }
    }
  }

  /**
   * Says whether the lists may be out of date. The backend answering after the event could not be
   * read, e.g. when a notification opened another tab offline, reads it again: otherwise a deletion
   * stopped midway would stay unknown until the organizer leaves the event.
   */
  private fun sayOffline(offline: Boolean) {
    _uiState.update { it.copy(offline = offline) }
    if (!offline && !eventRead && eventJob?.isActive != true) loadEvent()
  }

  /**
   * Shows the teams and missions each time either changes, as [followEventLists] says: the error
   * and its Retry before the first lists, or after a failure that following again would not lift;
   * the offline notice while they come from the cache, or the connection is lost.
   */
  private suspend fun follow() {
    // The people whose names were read by this following: the first lists read every name again,
    // later changes only those of the people newly assigned.
    val named = mutableSetOf<String>()
    followEventLists(
        teams = { teamRepository.observeTeamsByEvent(eventId) },
        missions = { missionRepository.observeMissionsByEvent(eventId) },
        listsShown = { !_uiState.value.isLoading },
        show = { teams, missions -> show(teams, missions, named) },
        sayOffline = ::sayOffline,
        onRead = { fromCache ->
          _uiState.update { it.copy(connected = !fromCache) }
          syncTracker?.onRead(fromCache)
        },
        fail = {
          _uiState.update { it.copy(isLoading = false, loadFailed = true, offline = false) }
        },
    )
  }

  /**
   * Shows [teams] and [missions], with the names of the people assigned. The names not in [named]
   * are read before the missions are shown, so their people never appear without a name first.
   */
  private suspend fun show(
      teams: Synced<List<Team>>,
      missions: Synced<List<Mission>>,
      named: MutableSet<String>,
  ) {
    val overviewTeams = teams.value.map { OverviewTeam(it.id, it.name) }
    val overviewMissions =
        missions.value
            .sortedBy { it.startAt }
            .map {
              OverviewMission(
                  id = it.id,
                  title = it.title,
                  teamId = it.teamId,
                  isCompleted = isCompleted(it.completed, it.endAt, now()),
                  startAt = it.startAt,
                  endAt = it.endAt,
                  volunteersNeeded = it.volunteersNeeded,
                  assigneeIds = it.assigneeIds,
                  pending = it.pending,
              )
            }
    val assigned = overviewMissions.flatMap { it.assigneeIds }.toSet()
    val names = userRepository.displayNames(assigned - named)
    // A profile that could not be read is asked again with the next change.
    named += names.keys
    val reveal = pendingReveal?.takeIf { id -> overviewMissions.any { it.id == id } }
    // Missions from the cache may not have it yet: it waits for the backend's, which have it or
    // not.
    if (reveal != null || !missions.fromCache) pendingReveal = null
    missionsFromCache = missions.fromCache
    teamsFromCache = teams.fromCache
    missionsShown++
    _uiState.update { state ->
      state
          .copy(
              isLoading = false,
              loadFailed = false,
              teams = overviewTeams,
              missions = overviewMissions,
              assigning = state.assigning?.timedBy(overviewMissions),
              // A profile that cannot be read again keeps the name read before; a read that
              // succeeded wins, even without a name. People no longer assigned are dropped.
              assigneeNames = state.assigneeNames.filterKeys { it in assigned } + names,
              // A team removed since it was selected leaves nothing to filter on. Teams from
              // the cache may miss it: it waits for the backend's, which list it or not.
              selectedTeamId =
                  state.selectedTeamId?.takeIf { id ->
                    teams.fromCache || overviewTeams.any { it.id == id }
                  },
          )
          .revealing(reveal)
    }
  }

  /**
   * The state with the period of [event], and the deletion it stopped midway, if any. Only an
   * Overview with no deletion asked for turns to it: one running decides by itself how it ended.
   */
  private fun OrganizerOverviewUiState.showing(event: Event) =
      copy(
          eventPeriod = event.startAt..event.endAt,
          deletion =
              if (event.deleting && deletion == EventDeletion.NONE) EventDeletion.UNFINISHED
              else deletion,
      )

  /**
   * The event, or null when it cannot be read: the days then run from the first mission to the
   * last, a period already known is kept, and so is the deletion shown.
   */
  private suspend fun readEvent(): Event? =
      try {
        eventRepository.getEvent(eventId)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      }

  /** Lists the missions of the team [teamId] only, or all of them when null. Unknown: ignored. */
  fun selectTeam(teamId: String?) {
    if (teamId != null && _uiState.value.teams.none { it.id == teamId }) return
    _uiState.update { it.copy(selectedTeamId = teamId) }
  }

  /**
   * Lists the missions of the team [teamId], as a notification about that team asks. While the
   * teams are read, or when they could not be, the choice waits for them, and the next load drops
   * it if the team is not one of them, so Retry still opens on the team. The same holds when the
   * teams shown came from the cache, which may miss one. Once the backend has listed them, an
   * unknown team is ignored, as [selectTeam] does.
   */
  fun openTeam(teamId: String) {
    _uiState.update { state ->
      val mayBeListed = teamsFromCache || state.teams.any { it.id == teamId }
      if (state.isLoading || state.loadFailed || mayBeListed) {
        state.copy(selectedTeamId = teamId)
      } else state
    }
  }

  /**
   * Opens the assignees of the mission [missionId], with the people already assigned picked, and
   * loads who may be assigned to it. An unknown mission is ignored.
   */
  fun openAssign(missionId: String) {
    val mission = _uiState.value.missions.firstOrNull { it.id == missionId } ?: return
    _uiState.update {
      it.copy(
          assigning =
              AssignState(
                  missionId = mission.id,
                  title = mission.title,
                  limit = mission.volunteersNeeded,
                  selection =
                      AssigneeSelection(
                          slot = null,
                          selectedIds = mission.assigneeIds,
                          isLoading = true,
                      ),
              )
      )
    }
    loadCandidates(mission)
  }

  /** Picks or unpicks the candidate [id], within the mission's volunteers needed and time. */
  fun toggleAssignee(id: String) {
    editAssigning {
      it.copy(
          selection = it.selection.toggle(id, it.limit),
          saveFailed = false,
          outsideShiftsRefused = false,
      )
    }
  }

  /** Loads the candidates again after a failed load, keeping who is picked. */
  fun retryAssignees() {
    val missionId = _uiState.value.assigning?.missionId ?: return
    _uiState.value.missions.firstOrNull { it.id == missionId }?.let { loadCandidates(it) }
  }

  /**
   * Closes the assignees without storing anything. Ignored while they are being stored: the save
   * cannot be taken back, so they stay open to show how it ends.
   */
  fun dismissAssign() {
    if (_uiState.value.assigning?.isSaving == true) return
    candidatesJob?.cancel()
    _uiState.update { it.copy(assigning = null) }
  }

  /**
   * Stores the people picked as the mission's assignees, then closes them: the missions followed
   * show the change by themselves. Nothing is stored before the candidates are loaded. Offline, the
   * change is kept on the phone and they close as well, the mission shown
   * [pending][OverviewMission.pending] until the backend has it (#1077).
   *
   * When the mission now needs fewer people than picked, they stay open with the same people picked
   * and the new limit, so the organizer unpicks some; nothing is stored while too many are picked.
   * When it was deleted, they are closed and the screen is told once
   * ([OrganizerOverviewUiState.assignedMissionDeleted]). On any other failure they stay open with
   * the same people picked, to try again; when offline the phone does not hold the mission, they
   * say that saving needs a connection.
   *
   * Someone newly picked whose shifts do not cover the mission at its latest known time, e.g. as it
   * moved while they were open, is refused before anything is stored; those already assigned stay.
   */
  fun saveAssignees() {
    val assigning = _uiState.value.assigning ?: return
    val selection = assigning.selection
    if (assigning.isSaving || selection.isLoading || selection.loadFailed || assigning.overLimit) {
      return
    }
    val assigned = _uiState.value.missions.firstOrNull { it.id == assigning.missionId }
    if (selection.picksOutsideShifts(kept = assigned?.assigneeIds.orEmpty())) {
      editAssigning { it.copy(outsideShiftsRefused = true) }
      return
    }
    editAssigning { it.copy(isSaving = true, saveFailed = false) }
    viewModelScope.launch { storeAssignees(assigning) }
  }

  /** Stores the people picked in [assigning] and reacts to how it ends, see [saveAssignees]. */
  private suspend fun storeAssignees(assigning: AssignState) {
    val selectedIds = assigning.selection.selectedIds
    val shownBefore = missionsShown
    try {
      val saved = missionRepository.updateAssignees(eventId, assigning.missionId, selectedIds)
      keepNamesOf(assigning.selection)
      // Missions shown since the save began are newer than its answer: Firestore shows a write to
      // its listeners as soon as it is made, then its confirmation or its rollback, which this
      // answer must not overwrite.
      if (missionsShown != shownBefore) return closeAssign(assigning.missionId)
      closeAssign(assigning.missionId) { missions ->
        // Reopening the mission before the missions followed show the save must offer who was just
        // saved, and a save kept offline is shown waiting to be sent at once.
        missions.map {
          if (it.id != assigning.missionId) it
          else it.copy(assigneeIds = selectedIds, pending = it.pending || saved.pending)
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: MissionRepositoryException.NotFound) {
      closeAssign(assigning.missionId)
      _uiState.update { it.copy(assignedMissionDeleted = true) }
    } catch (e: AssigneesAboveVolunteersException) {
      refuseTooMany(assigning.missionId, e.volunteersNeeded)
    } catch (_: IllegalArgumentException) {
      closeAssign(assigning.missionId)
    } catch (e: Exception) {
      editAssigning(assigning.missionId) { it.failedSaving(e) }
    }
  }

  /**
   * Gives the people picked in [selection] who have no entry yet the name the candidates gave,
   * until the missions followed read them: the mission then shows its new people with their names
   * at once. A name already read stays, as it may be newer than the candidates, read when they were
   * opened.
   */
  private fun keepNamesOf(selection: AssigneeSelection) {
    val picked =
        selection.candidates
            .filter { it.id in selection.selectedIds }
            .associate { it.id to it.name }
    _uiState.update { it.copy(assigneeNames = picked + it.assigneeNames) }
  }

  /** These assignees with the time of their mission among [missions], which may have moved. */
  private fun AssignState.timedBy(missions: List<OverviewMission>): AssignState {
    val mission = missions.firstOrNull { it.id == missionId } ?: return this
    return copy(selection = selection.copy(slot = timeSlotOrNull(mission.startAt, mission.endAt)))
  }

  /**
   * Closes the assignees of [missionId], if they are still the ones shown, and applies [change] to
   * the missions in the same update.
   */
  private fun closeAssign(
      missionId: String,
      change: (List<OverviewMission>) -> List<OverviewMission> = { it },
  ) {
    val shown = _uiState.value.assigning?.missionId == missionId
    // The candidates still loading are those of another mission when it was opened since.
    if (shown) candidatesJob?.cancel()
    _uiState.update { state ->
      state.copy(
          missions = change(state.missions),
          assigning = state.assigning?.takeIf { it.missionId != missionId },
      )
    }
  }

  /**
   * Keeps the assignees of [missionId] open, if they are still the ones shown, with the people
   * picked and [volunteersNeeded] as the new limit, and gives the mission that limit in the same
   * update, so reopening it before the missions followed show it does not offer the old one.
   */
  private fun refuseTooMany(missionId: String, volunteersNeeded: Int) {
    _uiState.update { state ->
      state.copy(
          missions =
              state.missions.map {
                if (it.id == missionId) it.copy(volunteersNeeded = volunteersNeeded) else it
              },
          assigning =
              state.assigning?.let {
                if (it.missionId == missionId) it.copy(limit = volunteersNeeded, isSaving = false)
                else it
              },
      )
    }
  }

  /**
   * Shows the mission [missionId], as a notification about it asks: every team is listed, so the
   * mission is too, and the screen brings it into view on its day. A mission listed is shown at
   * once, even when a listener failed after the lists. Otherwise, while the missions are read, or
   * when they could not be, it waits for the next missions that hold it, so Retry still shows it;
   * so it does when the missions shown came from the cache, which may miss a recent one. A mission
   * the backend does not list is ignored, and the Overview stays as it is.
   */
  fun openMission(missionId: String) {
    val state = _uiState.value
    when {
      state.missions.any { it.id == missionId } -> _uiState.update { it.revealing(missionId) }
      state.isLoading || state.loadFailed -> pendingReveal = missionId
      missionsFromCache -> pendingReveal = missionId
    }
  }

  /** Forgets the mission to show, once the screen has brought it into view. */
  fun missionRevealed() {
    _uiState.update { it.copy(revealMissionId = null) }
  }

  /** The state showing [missionId] with every team listed, or as it is when null. */
  private fun OrganizerOverviewUiState.revealing(missionId: String?) =
      if (missionId == null) this else copy(revealMissionId = missionId, selectedTeamId = null)

  /** Forgets that a save found its mission deleted, once the screen has told it. */
  fun deletedMissionShown() {
    _uiState.update { it.copy(assignedMissionDeleted = false) }
  }

  /**
   * Loads who may be assigned to [mission], keeping who is picked. Someone picked who is no longer
   * a candidate, e.g. who left the team, stays listed so they can be unpicked.
   */
  private fun loadCandidates(mission: OverviewMission) {
    candidatesJob?.cancel()
    editAssigning {
      it.copy(
          selection =
              it.selection.copy(
                  // The mission may have moved since a load that failed.
                  slot = timeSlotOrNull(mission.startAt, mission.endAt),
                  isLoading = true,
                  loadFailed = false,
                  needsConnection = false,
              )
      )
    }
    candidatesJob = viewModelScope.launch {
      try {
        val candidates = assigneeCandidates.load(eventId, mission.teamId)
        editAssigning {
          val former =
              it.selection.selectedIds
                  .filter { id -> candidates.none { candidate -> candidate.id == id } }
                  .map { id -> AssigneeOption(id, name = null, shifts = null) }
          it.copy(
              selection = it.selection.copy(candidates = candidates + former, isLoading = false)
          )
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        editAssigning { it.copy(selection = it.selection.failedToLoad(e)) }
      }
    }
  }

  /**
   * Applies [change] to the assignees shown, if any. With [missionId], only when they are still
   * those of that mission: the end of a save must not touch another mission opened since.
   */
  private fun editAssigning(missionId: String? = null, change: (AssignState) -> AssignState) {
    _uiState.update { state ->
      val assigning = state.assigning?.takeIf { missionId == null || it.missionId == missionId }
      if (assigning == null) state else state.copy(assigning = change(assigning))
    }
  }

  /** Asks the organizer to confirm the deletion of the event. Ignored once one was asked for. */
  fun askToDelete() {
    moveDeletion(EventDeletion.NONE, to = EventDeletion.CONFIRMING)
  }

  /**
   * Keeps the event: closes the confirmation, or a failure that deleted nothing. Ignored while it
   * is being deleted, which can no longer be called off, and once part of it is gone.
   */
  fun keepEvent() {
    moveDeletion(EventDeletion.CONFIRMING, EventDeletion.NOT_DELETED, to = EventDeletion.NONE)
  }

  /**
   * Deletes the event, once confirmed or after a failure that deleted nothing. When it fails, the
   * event is read again: not marked as being deleted, nothing was deleted
   * ([EventDeletion.NOT_DELETED]); marked, part of it is gone, and the deletion can only be
   * finished ([EventDeletion.UNFINISHED]). When it cannot be read, nothing tells that it was not
   * marked, so it is taken as marked: the organizer confirmed the deletion, and finishing it is
   * safe either way, as deleting again completes an interrupted deletion.
   *
   * Offline, a first confirmation is refused, as a deletion would wait for the network: the dialog
   * says so and disables its button. A "Try again" is not, so it is never a silent tap.
   */
  fun deleteEvent() {
    val state = _uiState.value
    if (state.offline && state.deletion == EventDeletion.CONFIRMING) return
    val started =
        moveDeletion(
            EventDeletion.CONFIRMING,
            EventDeletion.NOT_DELETED,
            to = EventDeletion.DELETING,
        )
    if (!started) return
    launchDeletion {
      when {
        deleted() -> EventDeletion.DELETED
        readEvent()?.deleting != false -> EventDeletion.UNFINISHED
        else -> EventDeletion.NOT_DELETED
      }
    }
  }

  /**
   * Finishes a deletion that did not finish. When it fails again, the screen says so. Refused until
   * the connection is known to work ([OrganizerOverviewUiState.canFinishDeletion]), as it would
   * wait for the network: the page says so and disables its button, so there is never a try in
   * vain.
   */
  fun finishDeletion() {
    val state = _uiState.value
    if (!state.canFinishDeletion && state.deletion.isUnfinished) return
    val started =
        moveDeletion(
            EventDeletion.UNFINISHED,
            EventDeletion.STILL_UNFINISHED,
            to = EventDeletion.FINISHING,
        )
    if (!started) return
    launchDeletion { if (deleted()) EventDeletion.DELETED else EventDeletion.STILL_UNFINISHED }
  }

  /**
   * Runs [run], which tells where the deletion ends. Started undispatched, as [deleted] asks. Once
   * it lasts longer than [DELETION_SLOW_MILLIS] the state says so
   * ([OrganizerOverviewUiState.deletionSlow]), as offline it would wait for the network and never
   * end; the screen then offers to leave it running. The state is told in the same update as the
   * end, so neither is shown without the other.
   */
  private fun launchDeletion(run: suspend () -> EventDeletion) {
    viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
      val slowTimer = launch {
        delay(DELETION_SLOW_MILLIS)
        _uiState.update { it.copy(deletionSlow = true) }
      }
      val end =
          try {
            run()
          } finally {
            slowTimer.cancel()
          }
      _uiState.update { it.copy(deletion = end, deletionSlow = false) }
    }
  }

  /**
   * Moves the deletion to [to] if it stands at one of [from], in a single update, so two quick taps
   * never start two deletions. Whether it moved.
   */
  private fun moveDeletion(vararg from: EventDeletion, to: EventDeletion): Boolean {
    var moved = false
    _uiState.update { state ->
      moved = state.deletion in from
      if (moved) state.copy(deletion = to) else state
    }
    return moved
  }

  /**
   * Deletes the event with everything under it. Whether it is gone.
   *
   * It goes on to the end even if this ViewModel is cleared meanwhile: stopped between two of its
   * writes, it would leave the event partly deleted. Its callers start it undispatched, so it is
   * running before a navigation can clear the ViewModel, as `TeamSetupViewModel.deleteTeam` does.
   */
  private suspend fun deleted(): Boolean =
      withContext(NonCancellable) {
        try {
          eventRepository.deleteEvent(eventId)
          true
        } catch (_: Exception) {
          false
        }
      }

  companion object {
    private const val TAG = "OrganizerOverviewViewModel"

    /**
     * How long the teams and missions must come from the cache before the screen says it is
     * offline: the shared grace of the offline notices.
     */
    const val OFFLINE_GRACE_MILLIS = OFFLINE_NOTICE_GRACE_MILLIS

    /**
     * How long the teams and missions wait before being followed again after the connection was
     * lost.
     */
    const val RETRY_DELAY_MILLIS = LISTS_RETRY_DELAY_MILLIS

    /**
     * How long a deletion may run before the screen says it takes longer than expected and offers
     * to leave it running (#1037). Firestore waits for the network when offline, so it would never
     * end by itself.
     */
    const val DELETION_SLOW_MILLIS = 5_000L

    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments. It takes the event's repositories and the assignee candidates out of
     * [repositories].
     */
    fun factory(
        eventId: String,
        repositories: RepositoryProvider,
        currentUserId: () -> String?,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        OrganizerOverviewViewModel(
            eventId,
            repositories.missionRepository,
            repositories.teamRepository,
            repositories.assigneeCandidates,
            repositories.eventRepository,
            repositories.userRepository,
            currentUserId,
            repositories.syncTimeRepository,
        )
      }
    }
  }
}
