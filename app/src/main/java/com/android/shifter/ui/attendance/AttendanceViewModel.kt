// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.attendance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.Synced
import com.swent.shifter.model.checkin.CheckIn
import com.swent.shifter.model.checkin.CheckInMethod
import com.swent.shifter.model.checkin.CheckInRepository
import com.swent.shifter.model.checkin.CheckInRepositoryException
import com.swent.shifter.model.checkin.checkInWindow
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionRepository
import com.swent.shifter.model.mission.MissionRepositoryException
import com.swent.shifter.model.mission.isCompleted
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.displayNames
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Someone assigned to a mission, with their public name or null when it cannot be read.
 *
 * @property checkedInAt when they checked in, or null while they have not. It stays null until the
 *   check-ins of their mission have arrived, which [AttendanceMission.attendanceKnown] tells apart
 *   from nobody being there.
 * @property checkInPending whether their check-in is not confirmed by the backend yet: still in its
 *   undo window, waiting for the network, or not acknowledged. [checkedInAt] is then an estimate.
 * @property checkedInManually whether a manager or the organizer checked them in, rather than the
 *   automatic check-in of their own phone.
 */
data class AttendanceVolunteer(
    val userId: String,
    val displayName: String?,
    val checkedInAt: Instant? = null,
    val checkInPending: Boolean = false,
    val checkedInManually: Boolean = false,
)

/**
 * A manual check-in that can still be undone, shown with an "Undo" action until it is sent.
 *
 * @property displayName the name of the volunteer, or null when it could not be read.
 */
data class UndoableCheckIn(val missionId: String, val userId: String, val displayName: String?)

/** Why a manual check-in was not recorded. The screen turns each into a message. */
enum class ManualCheckInError {
  /** The backend refused it, e.g. the volunteer is no longer assigned to the mission. */
  NOT_ALLOWED,

  /** Any other failure: the manager may try again. */
  FAILED,

  /**
   * Made outside the mission's check-in window, which the screen's clock, moved on once a minute,
   * may not show yet: nothing was sent.
   */
  OUTSIDE_WINDOW,
}

/**
 * A manual check-in that was not recorded, and of whom, since several may fail at once when the
 * device comes back online.
 *
 * @property displayName the name of the volunteer, or null when it could not be read.
 */
data class ManualCheckInFailure(val reason: ManualCheckInError, val displayName: String?)

/**
 * A mission of the attendance screen and the people expected on it.
 *
 * @property teamId id of the team of the mission, or null for "General", no team; [teamName] is
 *   null for those and for a team that no longer exists.
 * @property assignees the people assigned, in the order the mission lists them. How many there are
 *   is how many are expected, never how many are present: presence comes from the check-ins.
 * @property attendanceKnown whether the check-ins of the mission have arrived and are still being
 *   followed. While they are not, nobody is shown present, and nobody is reported late: either
 *   nothing has arrived yet, or the observation failed, which clears who was shown present.
 * @property attendanceFailed whether the check-ins of this mission could not be observed, which
 *   leaves it listed with its attendance not [known][attendanceKnown] rather than dropping it.
 * @property completed whether the mission was closed by hand before its end.
 */
data class AttendanceMission(
    val id: String,
    val title: String,
    val teamId: String?,
    val teamName: String?,
    val volunteersNeeded: Int,
    val startAt: Instant,
    val endAt: Instant,
    val assignees: List<AttendanceVolunteer>,
    val address: String? = null,
    val attendanceKnown: Boolean = false,
    val attendanceFailed: Boolean = false,
    val completed: Boolean = false,
) {
  /** Whether the mission is completed at [now], by the same rule as a stored mission. */
  fun isCompleted(now: Instant): Boolean = isCompleted(completed, endAt, now)

  /** Whether it can be closed by hand at [now]: it is running and has not been closed yet. */
  fun canBeMarkedCompleted(now: Instant): Boolean = now >= startAt && !isCompleted(now)

  /** The assignees who checked in, in the order the mission lists them. */
  val presentAssignees: List<AttendanceVolunteer>
    get() = assignees.filter { it.checkedInAt != null }

  /**
   * The assignees who have not checked in, in the order the mission lists them, and none at all
   * while the attendance is not [known][attendanceKnown]: not being seen is not being absent.
   */
  val missingAssignees: List<AttendanceVolunteer>
    get() = if (attendanceKnown) assignees.filter { it.checkedInAt == null } else emptyList()

  /** How many assignees are present: the "present" of "present / needed". */
  val presentCount: Int
    get() = presentAssignees.size

  /**
   * Whether fewer people are present than the mission needs, which the screen warns about, and
   * never while the attendance is not [known][attendanceKnown].
   */
  val isUnderstaffed: Boolean
    get() = attendanceKnown && presentCount < volunteersNeeded
}

/**
 * State of the attendance screen.
 *
 * @property loadFailed whether the last load of the missions failed. A reload that fails keeps the
 *   missions already shown, whose check-ins are still followed. A mission whose check-ins could not
 *   be observed is a failure of that mission alone, [AttendanceMission.attendanceFailed], and
 *   leaves the others as they are.
 * @property canViewAttendance whether the user may watch the attendance of this event: they manage
 *   one of its teams, or they organize it, so it is wider than being a manager. It is null while
 *   that is not known, which is what a first load that failed leaves it at, so the attendance is
 *   never offered to someone whose part in the event is unknown. It is not read from [missions]
 *   being empty: someone allowed to watch may have none. Nor is it false while the teams come from
 *   the phone's cache, which may miss theirs (#809): only the backend's teams say they manage none.
 * @property offline whether the teams and missions shown may be out of date or incomplete: they
 *   came from the phone's cache for more than [AttendanceViewModel.OFFLINE_GRACE_MILLIS], or the
 *   connection was lost while they were followed.
 * @property missionsConfirmed whether the missions shown come from the backend rather than the
 *   phone's cache, which may miss a recent one: a mission asked for by a notification and not
 *   listed is only given up once they do.
 * @property eventPeriod when the event starts and ends, so the screen can offer each of its days,
 *   or null until the event has been read.
 * @property undoableCheckIn the manual check-in just made, while it can still be undone.
 * @property checkInErrors the manual check-ins not recorded, oldest first, each until the screen
 *   has shown it: several may fail at once when the device is back online.
 * @property markingCompletedIds the missions being closed by hand, waiting for the backend.
 * @property completionFailedMissionId the mission that could not be closed, until the failure has
 *   been shown; it stays as it was.
 */
data class AttendanceUiState(
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val isOrganizer: Boolean = false,
    val canViewAttendance: Boolean? = null,
    val offline: Boolean = false,
    val missionsConfirmed: Boolean = false,
    val missions: List<AttendanceMission> = emptyList(),
    val eventPeriod: ClosedRange<Instant>? = null,
    val undoableCheckIn: UndoableCheckIn? = null,
    val checkInErrors: List<ManualCheckInFailure> = emptyList(),
    val markingCompletedIds: Set<String> = emptySet(),
    val completionFailedMissionId: String? = null,
) {
  /** Whether the user is known to watch no mission: not while loading, nor after a failure. */
  val isEmpty: Boolean
    get() = !isLoading && !loadFailed && missions.isEmpty()

  /**
   * How many check-ins were sent and are not confirmed by the backend yet, across the missions
   * whose attendance is known. The one still in its undo window is left out: nothing was sent yet.
   */
  val pendingCheckInCount: Int
    get() =
        missions
            .filter { it.attendanceKnown }
            .sumOf { mission ->
              mission.presentAssignees.count {
                it.checkInPending &&
                    !(undoableCheckIn?.missionId == mission.id &&
                        undoableCheckIn.userId == it.userId)
              }
            }
}

/**
 * Follows the missions whose attendance [currentUserId] may watch in the event [eventId], by start
 * time, with the people assigned to each of them, and keeps who is present up to date from the
 * check-ins.
 *
 * The organizer watches all missions of the event, including the "General" ones of no team. Anyone
 * else watches those of the teams they manage, and none at all when they manage none.
 *
 * The teams and missions are followed live, so a mission added, a team appointed or taken away, or
 * an assignee changed elsewhere shows without reloading. After the app sat in the background,
 * Firestore may be offline for a moment and answer from a cache that misses some of them (#809):
 * they are shown, the screen says so ([AttendanceUiState.offline]), and the backend's replace them
 * once it answers. Every team and mission of the event is followed, which the rules allow its
 * participants, and those of the user's teams are kept here, so a team appointed shows at once.
 *
 * They can also check a missing assignee in by hand ([checkIn]), when the automatic check-in fails.
 * The check-in shows at once and can be undone until the screen's "Undo" goes away, which then
 * calls [sendUndoableCheckIn]: the screen decides when, so "Undo" never stays offered for a
 * check-in already sent. Whether it is confirmed comes from the check-ins observed, so a check-in
 * queued offline stays marked pending, and one the backend refuses, e.g. because the volunteer
 * checked in first, goes back to what the backend holds.
 *
 * @param now the clock giving the time shown for a check-in not confirmed yet, and telling which
 *   missions are open for check-in, replaceable in tests.
 */
class AttendanceViewModel(
    private val eventId: String,
    private val currentUserId: String,
    private val eventRepository: EventRepository,
    private val missionRepository: MissionRepository,
    private val teamRepository: TeamRepository,
    private val userRepository: UserRepository,
    private val checkInRepository: CheckInRepository,
    private val now: () -> Instant = Instant::now,
) : ViewModel() {

  private val _uiState = MutableStateFlow(AttendanceUiState())
  val uiState: StateFlow<AttendanceUiState> = _uiState.asStateFlow()

  /**
   * The read of the event and the following of its teams and missions, if any: a newer one cancels
   * it, so they are never followed twice.
   */
  private var loadJob: Job? = null

  /**
   * The collection of the check-ins of each mission shown, by mission id: one starts when a mission
   * appears and stops when it goes, and one still listed keeps running through any other change.
   */
  private val checkInJobs = mutableMapOf<String, Job>()

  /** The check-ins last observed, by mission id: only missions whose attendance is known. */
  private val observed = mutableMapOf<String, List<CheckIn>>()

  /** A manual check-in made on this screen and not confirmed yet, at the time it was made. */
  private data class LocalCheckIn(
      val missionId: String,
      val userId: String,
      val displayName: String?,
      val at: Instant,
  )

  /** The manual check-in still in its undo window, and the timer that sends it. */
  private var undoable: LocalCheckIn? = null
  private var undoTimer: Job? = null

  /** Manual check-ins sent and not answered yet, possibly for as long as the device is offline. */
  private val sending = mutableSetOf<LocalCheckIn>()

  init {
    refresh()
  }

  /**
   * Reads the event, then follows its teams and missions again, e.g. after they could not be
   * followed. The previous following stops first, so they are never followed twice. The check-ins
   * of the missions still listed keep being followed; those that failed are followed again.
   */
  fun refresh() {
    loadJob?.cancel()
    checkInJobs.values.removeAll { !it.isActive }
    _uiState.update { it.copy(isLoading = true, loadFailed = false) }
    loadJob = viewModelScope.launch {
      val isOrganizer =
          try {
            // An unknown event is a failure: the role cannot be decided without its organizer.
            val event = eventRepository.getEvent(eventId) ?: error("No event '$eventId'")
            _uiState.update { it.copy(eventPeriod = event.startAt..event.endAt) }
            event.organizerId == currentUserId
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            // The missions already shown stay, with their attendance still followed: a reload that
            // fails, e.g. a pull on a weak network, must not empty the screen.
            _uiState.update { it.copy(isLoading = false, loadFailed = true) }
            return@launch
          }
      follow(isOrganizer)
    }
  }

  /**
   * Shows the teams and missions each time either changes. A failure before the first lists shows
   * the error and its Retry. A later one keeps the lists shown: a lost connection with the offline
   * notice, following them again after [RETRY_DELAY_MILLIS]; any other failure, such as access lost
   * or a malformed document, with the error and its Retry, as following again would fail the same
   * way.
   */
  private suspend fun follow(isOrganizer: Boolean) {
    // The names read by this following, by user id: the first lists read every name again, later
    // changes only those of the people newly assigned.
    val names = mutableMapOf<String, String?>()
    while (true) {
      try {
        coroutineScope {
          var offlineNotice: Job? = null
          combine(
                  teamRepository.observeTeamsByEvent(eventId),
                  missionRepository.observeMissionsByEvent(eventId),
                  ::Pair,
              )
              .collect { (teams, missions) ->
                show(isOrganizer, teams, missions, names)
                offlineNotice?.cancel()
                offlineNotice = noticeIfCached(teams, missions)
              }
        }
        // Lists that end, which a listener never does, stay as they were last shown.
        return
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // Still loading: nothing was shown, so the error and its Retry take the place of the lists.
        if (_uiState.value.isLoading) {
          _uiState.update { it.copy(isLoading = false, loadFailed = true) }
          return
        }
        if (!e.isLostConnection()) {
          _uiState.update { it.copy(loadFailed = true, offline = false) }
          return
        }
        _uiState.update { it.copy(offline = true) }
        delay(RETRY_DELAY_MILLIS)
      }
    }
  }

  /** Whether this failure of the lists followed only says the connection was lost. */
  private fun Exception.isLostConnection() =
      this is TeamRepositoryException.Unavailable || this is MissionRepositoryException.Unavailable

  /**
   * Says the lists are offline once they have come from the cache for [OFFLINE_GRACE_MILLIS], and
   * clears it at once when they come from the backend. Online, the cache answers first for a moment
   * on every opening: the notice would flash each time without the delay.
   */
  private fun CoroutineScope.noticeIfCached(
      teams: Synced<List<Team>>,
      missions: Synced<List<Mission>>,
  ): Job? {
    if (!teams.fromCache && !missions.fromCache) {
      _uiState.update { it.copy(offline = false) }
      return null
    }
    return launch {
      delay(OFFLINE_GRACE_MILLIS)
      _uiState.update { it.copy(offline = true) }
    }
  }

  /**
   * Shows the missions of the teams in [teams] the user may watch, with the names of the people
   * assigned, and follows the check-ins of each. The names not in [names] are read before the
   * missions are shown, so their people never appear without a name first; a profile that could not
   * be read is asked again with the next change.
   */
  private suspend fun show(
      isOrganizer: Boolean,
      teams: Synced<List<Team>>,
      missions: Synced<List<Mission>>,
      names: MutableMap<String, String?>,
  ) {
    val watched = if (isOrganizer) teams.value else teams.value.filter { it.managedBy() }
    val teamNames = watched.associate { it.id to it.name }
    val shown =
        missions.value
            .filter { isOrganizer || it.teamId?.let { id -> id in teamNames } == true }
            .sortedBy { it.startAt }
    names += userRepository.displayNames(shown.flatMap { it.assigneeIds }.toSet() - names.keys)
    val ids = shown.map { it.id }.toSet()
    // Before the state, so a mission that is gone takes its check-ins with it.
    stopCheckInsNotIn(ids)
    _uiState.update { state ->
      observed.keys.fold(
          state.copy(
              isLoading = false,
              loadFailed = false,
              isOrganizer = isOrganizer,
              canViewAttendance = state.roleFrom(isOrganizer || watched.isNotEmpty(), teams),
              missionsConfirmed = !missions.fromCache,
              missions = shown.map { it.toAttendanceMission(teamNames, names).asFollowed(state) },
          )
      ) { withKnown, missionId ->
        withKnown.withAttendance(missionId)
      }
    }
    followCheckInsOf(ids)
  }

  /** Whether the user manages this team. */
  private fun Team.managedBy(): Boolean = managerId == currentUserId

  /**
   * Whether the user may watch the attendance, [watches] telling whether they organize the event or
   * manage one of the [teams]. Teams from the cache may miss theirs: they only say they manage none
   * once the backend says so, and until then the role stays as it was.
   */
  private fun AttendanceUiState.roleFrom(watches: Boolean, teams: Synced<List<Team>>): Boolean? =
      when {
        watches -> true
        teams.fromCache -> canViewAttendance
        else -> false
      }

  /**
   * This mission as the attendance shows it, named after its team in [teamNames], with the names of
   * its people in [names].
   */
  private fun Mission.toAttendanceMission(
      teamNames: Map<String, String>,
      names: Map<String, String?>,
  ) =
      AttendanceMission(
          id = id,
          title = title,
          teamId = teamId,
          teamName = teamId?.let { teamNames[it] },
          volunteersNeeded = volunteersNeeded,
          startAt = startAt,
          endAt = endAt,
          assignees = assigneeIds.map { AttendanceVolunteer(it, names[it]) },
          address = location?.address,
          completed = completed,
      )

  /**
   * Shows [missionId] as completed immediately while the repository waits for confirmation.
   * Offline, the write stays queued and the wait continues without blocking the screen. A refusal
   * restores the previous state and sets [AttendanceUiState.completionFailedMissionId].
   */
  fun markCompleted(missionId: String) {
    if (missionId in _uiState.value.markingCompletedIds) return
    val mission = _uiState.value.missions.find { it.id == missionId } ?: return
    if (mission.completed) return
    _uiState.update {
      it.copy(
          markingCompletedIds = it.markingCompletedIds + missionId,
          completionFailedMissionId = null,
          missions = it.missions.map { if (it.id == missionId) it.copy(completed = true) else it },
      )
    }
    viewModelScope.launch {
      try {
        // Keep listening so even a refusal after reconnection rolls the optimistic state back.
        missionRepository.markCompleted(eventId, missionId)
        _uiState.update { state ->
          state.copy(
              markingCompletedIds = state.markingCompletedIds - missionId,
          )
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        markCompletedFailed(missionId)
      }
    }
  }

  private fun markCompletedFailed(missionId: String) = _uiState.update {
    it.copy(
        markingCompletedIds = it.markingCompletedIds - missionId,
        completionFailedMissionId = missionId,
        missions = it.missions.map { if (it.id == missionId) it.copy(completed = false) else it },
    )
  }

  /** Marks the failure to close a mission as shown, so it is not reported again. */
  fun onCompletionFailureShown() {
    _uiState.update { it.copy(completionFailedMissionId = null) }
  }

  /**
   * This mission as this screen knows it beyond what is stored: shown closed while it is being
   * closed by hand ([state]'s `markingCompletedIds`), and with its attendance failed while its
   * check-ins could not be followed, until Retry follows them again.
   */
  private fun AttendanceMission.asFollowed(state: AttendanceUiState): AttendanceMission =
      copy(
          completed = completed || id in state.markingCompletedIds,
          attendanceFailed = checkInJobs[id]?.isActive == false,
      )

  /** Stops following the check-ins of the missions no longer in [ids], and forgets them. */
  private fun stopCheckInsNotIn(ids: Set<String>) {
    (checkInJobs.keys - ids).forEach { checkInJobs.remove(it)?.cancel() }
    observed.keys.retainAll(ids)
  }

  /**
   * Follows the check-ins of each mission of [ids] not followed yet, so an arrival shows up without
   * a refresh. A mission still listed keeps its collection, so a change of the missions neither
   * shows its volunteers as not known for a moment nor drops the check-in still in its undo window.
   */
  private fun followCheckInsOf(ids: Set<String>) {
    (ids - checkInJobs.keys).forEach { id ->
      checkInJobs[id] = viewModelScope.launch { observeAttendance(id) }
    }
  }

  /**
   * Collects the check-ins of the mission [missionId], updating that mission only, so a check-in to
   * one leaves the attendance of the others untouched and no mission, team or profile is read
   * again.
   */
  private suspend fun observeAttendance(missionId: String) {
    try {
      checkInRepository.observeCheckIns(eventId, missionId).collect { checkIns ->
        observed[missionId] = checkIns
        _uiState.update { it.withAttendance(missionId) }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // Its attendance stops being known rather than being read as nobody present, or, once
      // something was collected, left shown as current when it may already be out of date. The
      // other missions keep theirs, and the missions themselves are followed, so the load has not
      // failed. Who was shown present is cleared with it, so an undo, which can no longer be
      // applied to check-ins not observed, does not leave someone shown present. Retry follows it
      // again.
      observed.remove(missionId)
      _uiState.update { state ->
        state.copy(
            missions =
                state.missions.map {
                  if (it.id == missionId)
                      it.copy(
                          attendanceKnown = false,
                          attendanceFailed = true,
                          assignees = it.assignees.map { assignee -> assignee.absent() },
                      )
                  else it
                },
        )
      }
    }
  }

  /**
   * Checks [userId] in to the mission [missionId] by hand, as its manager or the organizer. They
   * show as present at once, and the check-in is sent once the screen's "Undo" is gone, as soon as
   * another one is made or the screen is left ([sendUndoableCheckIn]).
   *
   * Only a missing assignee of a mission whose attendance is known can be checked in: someone
   * present, pending or not known to be missing is left alone, so a double tap sends one check-in.
   * Nor can anyone be checked in outside the mission's [checkInWindow], the one of the automatic
   * check-in: the check-in would record the time of the tap as their arrival, before they could be
   * there or once the mission is over. That is reported, since the screen may still show the
   * mission open. Nor once its manager has closed it by hand: the screen no longer offers it.
   */
  fun checkIn(missionId: String, userId: String) {
    val mission = _uiState.value.missions.firstOrNull { it.id == missionId } ?: return
    // Closed by its manager: its attendance is history, and the screen no longer offers the tap.
    if (mission.completed) return
    val volunteer = mission.missingAssignees.firstOrNull { it.userId == userId } ?: return
    if (now() !in checkInWindow(mission.startAt, mission.endAt)) {
      fail(ManualCheckInError.OUTSIDE_WINDOW, volunteer.displayName)
      return
    }
    // One undo at a time: the previous check-in is no longer the one the action would undo.
    sendUndoableCheckIn()
    undoable = LocalCheckIn(missionId, userId, volunteer.displayName, now())
    // A failure not shown yet is left for the screen to show: it is about another check-in.
    _uiState.update {
      it.copy(undoableCheckIn = UndoableCheckIn(missionId, userId, volunteer.displayName))
          .withAttendance(missionId)
    }
    undoTimer = viewModelScope.launch {
      delay(UNDO_TIMEOUT_MILLIS)
      sendUndoableCheckIn()
    }
  }

  /** Takes back the manual check-in still in its undo window: nothing is sent. */
  fun undoCheckIn() {
    val checkIn = undoable ?: return
    undoable = null
    undoTimer?.cancel()
    _uiState.update { it.copy(undoableCheckIn = null).withAttendance(checkIn.missionId) }
  }

  /**
   * Sends the manual check-in still in its undo window, if any. The screen calls it once its "Undo"
   * is gone, and when it is left or goes to the background, so a check-in is not lost with it.
   *
   * The write is started before this returns: once started, Firestore keeps it queued until the
   * device is back online, even if the screen and this ViewModel are gone by then. A check-in still
   * in its undo window when the system kills the app is lost, though: nothing has been written yet.
   */
  fun sendUndoableCheckIn() {
    val checkIn = undoable ?: return
    undoable = null
    undoTimer?.cancel()
    sending += checkIn
    _uiState.update { it.copy(undoableCheckIn = null) }
    viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { send(checkIn) }
  }

  /** Takes the oldest of [AttendanceUiState.checkInErrors] out once the screen has shown it. */
  fun onCheckInErrorShown() = _uiState.update { it.copy(checkInErrors = it.checkInErrors.drop(1)) }

  private fun fail(reason: ManualCheckInError, displayName: String?) = _uiState.update {
    it.copy(checkInErrors = it.checkInErrors + ManualCheckInFailure(reason, displayName))
  }

  private suspend fun send(checkIn: LocalCheckIn) {
    try {
      // Offline, this only returns once the device is back online: the check-in stays pending
      // until then, from the check-ins observed.
      checkInRepository.checkIn(eventId, checkIn.missionId, checkIn.userId, CheckInMethod.MANAGER)
    } catch (e: CancellationException) {
      throw e
    } catch (_: CheckInRepositoryException.AlreadyCheckedIn) {
      // Someone checked them in first, e.g. their own phone: they are present, which was the aim.
    } catch (_: CheckInRepositoryException.NotAllowed) {
      fail(ManualCheckInError.NOT_ALLOWED, checkIn.displayName)
    } catch (_: Exception) {
      fail(ManualCheckInError.FAILED, checkIn.displayName)
    } finally {
      sending -= checkIn
      _uiState.update { it.withAttendance(checkIn.missionId) }
    }
  }

  /**
   * The check-ins observed for the mission [missionId] applied to its assignees, with the manual
   * check-ins of this screen not observed yet, leaving every other mission as it is. A mission
   * whose check-ins are not observed is left as it is too: its attendance is not known.
   *
   * A check-in of someone the mission does not list is not one of its assignees being present, so
   * it is ignored.
   */
  private fun AttendanceUiState.withAttendance(missionId: String): AttendanceUiState {
    val checkIns = observed[missionId] ?: return this
    // At most one check-in per volunteer per mission, which the repository guarantees.
    val arrivals = checkIns.associateBy { it.userId }
    val local =
        (listOfNotNull(undoable) + sending)
            .filter { it.missionId == missionId }
            .associateBy { it.userId }
    return copy(
        missions =
            missions.map { mission ->
              if (mission.id != missionId) mission
              else
                  mission.copy(
                      attendanceKnown = true,
                      attendanceFailed = false,
                      assignees = mission.assignees.map { it.withCheckIn(arrivals, local) },
                  )
            }
    )
  }

  /**
   * This assignee as [arrivals] say, else as a manual check-in of this screen says, else absent.
   */
  private fun AttendanceVolunteer.withCheckIn(
      arrivals: Map<String, CheckIn>,
      local: Map<String, LocalCheckIn>,
  ): AttendanceVolunteer {
    val arrival = arrivals[userId]
    val manual = local[userId]
    return when {
      // What the backend, or Firestore's cache of it, holds wins over what this screen did.
      arrival != null ->
          copy(
              checkedInAt = arrival.checkedInAt,
              checkInPending = arrival.pending,
              checkedInManually = arrival.method == CheckInMethod.MANAGER,
          )
      manual != null ->
          copy(checkedInAt = manual.at, checkInPending = true, checkedInManually = true)
      else -> absent()
    }
  }

  /** This assignee with no check-in. */
  private fun AttendanceVolunteer.absent() =
      copy(checkedInAt = null, checkInPending = false, checkedInManually = false)

  companion object {
    /**
     * How long a manual check-in waits for the screen before it is sent anyway. Longer than a short
     * snackbar, even one an accessibility setting has lengthened, so it never cuts an "Undo" short.
     */
    const val UNDO_TIMEOUT_MILLIS = 30_000L

    /**
     * How long the teams and missions may come from the phone's cache before the screen says it is
     * offline, as the organizer's Overview waits.
     */
    const val OFFLINE_GRACE_MILLIS = 2_000L

    /**
     * How long to wait before following the teams and missions again after the connection drops.
     */
    const val RETRY_DELAY_MILLIS = 10_000L

    /** Builds the factory for `viewModel(factory = ...)`, as this ViewModel takes arguments. */
    fun factory(
        eventId: String,
        currentUserId: String,
        eventRepository: EventRepository,
        missionRepository: MissionRepository,
        teamRepository: TeamRepository,
        userRepository: UserRepository,
        checkInRepository: CheckInRepository,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        AttendanceViewModel(
            eventId,
            currentUserId,
            eventRepository,
            missionRepository,
            teamRepository,
            userRepository,
            checkInRepository,
        )
      }
    }
  }
}
