// Co-authored-by: OpenAI Codex (GPT-6) <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Fable 5.1 <noreply@anthropic.com>
package com.swent.shifter.ui.mission

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.mission.AssigneeCandidates
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionCompletedException
import com.swent.shifter.model.mission.MissionLocation
import com.swent.shifter.model.mission.MissionOverlapException
import com.swent.shifter.model.mission.MissionRepository
import com.swent.shifter.model.mission.MissionRepositoryException
import com.swent.shifter.model.mission.VolunteersBelowAssigneesException
import com.swent.shifter.model.mission.isCompleted
import com.swent.shifter.model.schedule.TimeSlot
import com.swent.shifter.model.schedule.timeSlotOrNull
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.ui.components.ActionFailure
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A team ("pôle") a mission can be attached to.
 *
 * Only what the form shows, so the screen does not depend on the full team model.
 */
data class TeamOption(val id: String, val name: String)

/** The [TeamOption] of this team. */
internal fun Team.toOption() = TeamOption(id = id, name = name)

/**
 * The part of the event the form needs: its name, and the period a mission has to fit in, as local
 * date-times in the clock's zone.
 */
data class EventPeriod(val title: String, val start: LocalDateTime, val end: LocalDateTime) {

  /** Whether a mission from [start] to [end] takes place within the event. */
  fun contains(start: LocalDateTime, end: LocalDateTime): Boolean =
      !start.isBefore(this.start) && !end.isAfter(this.end)
}

/**
 * When a mission starting on [day] at [start] and ending at [end] takes place. An end earlier than
 * the start is on the next day, so a night slot such as 22:00 to 02:00 can be entered.
 */
internal fun missionSlot(
    day: LocalDate,
    start: LocalTime,
    end: LocalTime,
): Pair<LocalDateTime, LocalDateTime> {
  val endDay = if (end.isBefore(start)) day.plusDays(1) else day
  return day.atTime(start) to endDay.atTime(end)
}

/**
 * An existing mission of the same team whose slot overlaps the one being saved, as local date-times
 * in the clock's zone.
 */
data class MissionConflict(val title: String, val start: LocalDateTime, val end: LocalDateTime)

/** A form field of the mission creation screen. */
enum class MissionFormField {
  TITLE,
  DESCRIPTION,
  ASSIGNEES,
  DAY,
  SCHEDULE,
  ADDRESS,
}

/**
 * Why a field of the mission creation form is invalid. Each error belongs to exactly one [field].
 */
enum class MissionFormError(val field: MissionFormField) {
  TITLE_EMPTY(MissionFormField.TITLE),
  TITLE_TOO_LONG(MissionFormField.TITLE),
  DESCRIPTION_EMPTY(MissionFormField.DESCRIPTION),
  DESCRIPTION_TOO_LONG(MissionFormField.DESCRIPTION),
  ASSIGNEE_OUTSIDE_SHIFTS(MissionFormField.ASSIGNEES),
  DAY_MISSING(MissionFormField.DAY),
  START_MISSING(MissionFormField.SCHEDULE),
  END_MISSING(MissionFormField.SCHEDULE),
  END_NOT_AFTER_START(MissionFormField.SCHEDULE),
  OUTSIDE_EVENT(MissionFormField.SCHEDULE),
  /** The clocks skip the time the slot starts at, so the mission cannot start then. */
  SKIPPED_BY_CLOCK_CHANGE(MissionFormField.SCHEDULE),
  ADDRESS_MISSING(MissionFormField.ADDRESS),
}

/**
 * State of the mission form, which adds a mission or edits one.
 *
 * @property event the event the mission is added to, null while it loads or when loading failed.
 * @property notAllowed whether the user may not add or edit this mission, being neither the event's
 *   organizer nor the manager of its team. The form is then not shown.
 * @property teams the teams the user may attach the mission to: every team of the event for its
 *   organizer, only the teams they manage for a manager.
 * @property canChooseGeneral whether the mission may belong to no team. Only the organizer may
 *   create such missions; a manager creates them for a team they manage.
 * @property teamId id of the selected team, or null for "General", the missions of no team.
 * @property assignees who may be assigned to the mission and who is picked, reloaded and cleared
 *   whenever the team changes. Never more people than [volunteersNeeded]. Its slot follows [day],
 *   [startTime] and [endTime].
 * @property address the address of the optional location, as typed. An address alone is a whole
 *   location, as an event's is; a point without one is not.
 * @property position the point of the optional location, picked on the map, never typed as numbers
 *   (#747). It stays null for a place that is not on the map.
 * @property eventPosition where the event takes place, if known: the map opens there when the
 *   mission has no point yet.
 * @property rejectedSubmissions increments when submitting finds validation errors.
 * @property errors the current validation errors. Empty until the organizer or a manager first
 *   tries to submit, so an untouched form is not shown in red; from then on it is kept up to date
 *   on every edit. The errors of the slot are the exception, shown as soon as they appear (#746):
 *   an end equal to the start, once both times are chosen, and a slot outside the event or a start
 *   the clocks skip, once its day is chosen too. A mission opened to be edited shows none at first;
 *   one already wrong, as when its event was shortened since, shows on the first edit, whatever is
 *   edited: it is true, and the submit would refuse it anyway.
 * @property saveFailure the last save failed, for a network or server reason or a refusal of the
 *   rules, which offers no Retry. Kept, with everything typed, until the screen has said it
 *   ([AddMissionViewModel.onErrorShown]): an edit meanwhile does not take it back, so its Snackbar
 *   stays until it times out.
 * @property conflict the mission of the same team the last submit overlapped, null otherwise.
 * @property savedMission the persisted mission once it was saved, created or edited, null before.
 * @property savedMissionHandled whether the screen already reacted to [savedMission], e.g. by going
 *   back, so it does not react again after a recomposition or configuration change.
 * @property savedOffline whether the added [savedMission] is kept on this phone because the backend
 *   has not confirmed it yet, e.g. offline: it goes out once the connection is back (#181).
 * @property needsConnection whether the last save of the changes failed because the backend could
 *   not be reached: editing a mission checks the stored one on the server, so it needs a
 *   connection.
 * @property isEditing whether the form edits an existing mission rather than adding one. Its team
 *   and its assignees are then kept as they are.
 * @property assigneeCount how many people are assigned to the mission being edited.
 * @property missionLoaded whether the mission being edited was read. Until then the form is not
 *   shown, so nothing typed is overwritten when it arrives.
 * @property missionNotFound whether the mission being edited no longer exists.
 * @property missionCompleted whether the mission being edited is completed, closed by hand or past
 *   its end, so it can no longer be changed.
 * @property slotNotEditable whether the slot of the mission being edited lasts a day or more, which
 *   the form, a day and two times, cannot show without shortening it.
 * @property belowAssignees the number of people assigned when the last save asked for fewer
 *   volunteers than that, null otherwise.
 */
data class AddMissionUiState(
    val event: EventPeriod? = null,
    val isLoadingEvent: Boolean = true,
    val loadFailed: Boolean = false,
    val notAllowed: Boolean = false,
    val teams: List<TeamOption> = emptyList(),
    val canChooseGeneral: Boolean = true,
    val title: String = "",
    val description: String = "",
    val teamId: String? = null,
    val volunteersNeeded: Int = MIN_VOLUNTEERS,
    val assignees: AssigneeSelection = AssigneeSelection(slot = null),
    val day: LocalDate? = null,
    val startTime: LocalTime? = null,
    val endTime: LocalTime? = null,
    val address: String = "",
    val position: GeoPosition? = null,
    val eventPosition: GeoPosition? = null,
    val errors: Set<MissionFormError> = emptySet(),
    val rejectedSubmissions: Int = 0,
    val isSaving: Boolean = false,
    val saveFailure: ActionFailure<Unit>? = null,
    val conflict: MissionConflict? = null,
    val savedMission: Mission? = null,
    val savedMissionHandled: Boolean = false,
    val savedOffline: Boolean = false,
    val needsConnection: Boolean = false,
    val isEditing: Boolean = false,
    val assigneeCount: Int = 0,
    val missionLoaded: Boolean = false,
    val missionNotFound: Boolean = false,
    val missionCompleted: Boolean = false,
    val slotNotEditable: Boolean = false,
    val belowAssignees: Int? = null,
) {
  /** The error to show under [field], or null when it is valid. */
  fun errorFor(field: MissionFormField): MissionFormError? = errors.firstOrNull {
    it.field == field
  }

  /**
   * Whether the form can be submitted: the event is known, the user may add or edit this mission,
   * the mission being edited can still change, nothing is being saved and the mission has not been
   * saved yet, so a second tap before leaving the screen cannot save it twice.
   */
  val canSubmit: Boolean
    get() =
        event != null &&
            !notAllowed &&
            !isSaving &&
            savedMission == null &&
            !missionNotFound &&
            !missionCompleted &&
            !slotNotEditable

  /** The lowest need the stepper may go down to: one, or the number of people already assigned. */
  val minVolunteers: Int
    get() = maxOf(MIN_VOLUNTEERS, if (isEditing) assigneeCount else assignees.selectedIds.size)

  /** Whether the chosen end time falls on the day after the mission starts. */
  val endsNextDay: Boolean
    get() = startTime != null && endTime != null && endTime.isBefore(startTime)

  companion object {
    /** A mission records a need for at least one person. */
    const val MIN_VOLUNTEERS = 1

    /** Longest title accepted, so it fits on mission cards and in lists. Same as for events. */
    const val TITLE_MAX_LENGTH = 80

    /** Longest description accepted. Same as for events. */
    const val DESCRIPTION_MAX_LENGTH = 2000
  }
}

/**
 * Holds the mission form of the event [eventId], validates it and creates the mission, or saves the
 * changes of the mission [missionId], through [missionRepository].
 *
 * The organizer of the event attaches a mission to any of its teams, or to none ("General"); a
 * manager only to a team they manage. Anyone else may not add missions.
 *
 * The rules let only the organizer and the event's accepted participants read its teams. A manager
 * promoted from the members of a team is one, but nothing enforces it: a manager who is not a
 * participant only sees the load error, until #160 lets managers read the teams they manage.
 *
 * @param assigneeCandidates finds who may be assigned to the mission of the selected team.
 * @param currentUserId returns the signed-in user's id, or null when nobody is signed in.
 * @param clock source of the current time, used to stamp [Mission.createdAt]; its zone is the one
 *   the organizer or manager reads and enters times in. Inject a fixed clock in tests.
 * @param missionId the mission to edit, or null to add a new one. The form then opens filled with
 *   it and saves the changes with [MissionRepository.updateMission].
 */
class AddMissionViewModel(
    private val eventId: String,
    private val missionRepository: MissionRepository,
    private val eventRepository: EventRepository,
    private val teamRepository: TeamRepository,
    private val assigneeCandidates: AssigneeCandidates,
    private val currentUserId: () -> String?,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val missionId: String? = null,
) : ViewModel() {

  private val _uiState = MutableStateFlow(AddMissionUiState(isEditing = missionId != null))
  val uiState: StateFlow<AddMissionUiState> = _uiState.asStateFlow()

  /**
   * Id of the mission this form adds, kept across retries: a save the backend did not answer may
   * still reach it later, so a retry must write that mission again rather than a second one (#181).
   */
  private val newMissionId = UUID.randomUUID().toString()

  /** The mission being edited as stored, whose team, assignees and creation time are kept. */
  private var edited: Mission? = null

  /** Becomes true on the first submit, after which errors follow every edit. */
  private var submitAttempted = false

  /** Loads the candidates of the selected team; replaced when the team changes. */
  private var candidatesJob: Job? = null

  init {
    loadEvent()
  }

  /**
   * Loads the event the mission belongs to and the teams the user may attach it to. Called again to
   * retry after a failure.
   */
  fun loadEvent() {
    _uiState.update { it.copy(isLoadingEvent = true, loadFailed = false) }
    viewModelScope.launch {
      try {
        val event = eventRepository.getEvent(eventId)
        if (event == null) {
          _uiState.update { it.copy(event = null, isLoadingEvent = false, loadFailed = true) }
          return@launch
        }
        val userId = currentUserId()
        val isOrganizer = userId != null && userId == event.organizerId
        val teams =
            when {
              isOrganizer -> teamRepository.getTeamsByEvent(eventId)
              userId != null -> teamRepository.getTeamsManagedBy(eventId, userId)
              else -> emptyList()
            }.map { it.toOption() }
        val period =
            EventPeriod(
                title = event.title,
                start = LocalDateTime.ofInstant(event.startAt, clock.zone),
                end = LocalDateTime.ofInstant(event.endAt, clock.zone),
            )
        if (missionId != null) {
          val mission = missionRepository.getMission(eventId, missionId)
          showMission(mission, period, teams, isOrganizer, event.location.position)
        } else {
          showNewMissionForm(period, teams, isOrganizer, event.location.position)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        _uiState.update { it.copy(isLoadingEvent = false, loadFailed = true) }
      }
    }
  }

  /**
   * Opens the form of a new mission of the event taking place over [period], then loads who may be
   * assigned to it, unless the user may not add missions.
   */
  private fun showNewMissionForm(
      period: EventPeriod,
      teams: List<TeamOption>,
      isOrganizer: Boolean,
      eventPosition: GeoPosition?,
  ) {
    _uiState.update {
      // A manager picks among their own teams, so one of them is selected from the start.
      val teamId =
          it.teamId?.takeIf { id -> teams.any { team -> team.id == id } }
              ?: if (isOrganizer) null else teams.firstOrNull()?.id
      it.copy(
          event = period,
          isLoadingEvent = false,
          loadFailed = false,
          notAllowed = !isOrganizer && teams.isEmpty(),
          teams = teams,
          canChooseGeneral = isOrganizer,
          teamId = teamId,
          eventPosition = eventPosition,
          // Most events last a single day, which is then the only one to pick.
          day = it.day ?: period.start.toLocalDate(),
      )
    }
    if (!_uiState.value.notAllowed) loadCandidates()
  }

  /**
   * Fills the form with the [mission] being edited, or tells it no longer exists. Only its
   * organizer, or the manager of its team, may change it; its assignees are kept, so their
   * candidates are not loaded.
   */
  private fun showMission(
      mission: Mission?,
      period: EventPeriod,
      teams: List<TeamOption>,
      isOrganizer: Boolean,
      eventPosition: GeoPosition?,
  ) {
    edited = mission
    submitAttempted = false
    _uiState.update { state ->
      // A retry starts over: nothing of a previous attempt is kept.
      val loaded =
          state.copy(
              event = period,
              isLoadingEvent = false,
              loadFailed = false,
              teams = teams,
              canChooseGeneral = isOrganizer,
              eventPosition = eventPosition,
              assignees = AssigneeSelection(slot = null),
              missionLoaded = true,
              missionNotFound = false,
              missionCompleted = false,
              slotNotEditable = false,
              belowAssignees = null,
              errors = emptySet(),
          )
      if (mission == null) {
        return@update loaded.copy(
            notAllowed = !isOrganizer && teams.isEmpty(),
            missionNotFound = true,
        )
      }
      val start = LocalDateTime.ofInstant(mission.startAt, clock.zone)
      val end = LocalDateTime.ofInstant(mission.endAt, clock.zone)
      loaded.copy(
          notAllowed = !isOrganizer && teams.none { it.id == mission.teamId },
          title = mission.title,
          description = mission.description,
          teamId = mission.teamId,
          volunteersNeeded = mission.volunteersNeeded,
          assigneeCount = mission.assigneeIds.size,
          day = start.toLocalDate(),
          startTime = start.toLocalTime(),
          endTime = end.toLocalTime(),
          address = mission.location?.address.orEmpty(),
          position = mission.location?.position,
          missionCompleted = isCompleted(mission.completed, mission.endAt, clock.instant()),
          // A day and two times hold a slot of less than a day, ending the same day or the next.
          slotNotEditable =
              !end.isBefore(start.plusDays(1)) ||
                  end.toLocalDate().isAfter(start.toLocalDate().plusDays(1)),
      )
    }
  }

  fun onTitleChange(title: String) = edit { it.copy(title = title) }

  fun onDescriptionChange(description: String) = edit { it.copy(description = description) }

  /**
   * Selects the team [teamId], or "General" when null. An unknown team is ignored, and so is
   * "General" when the user may not choose it.
   */
  fun onTeamChange(teamId: String?) {
    val form = _uiState.value
    // An edited mission keeps its team, and so its assignees.
    if (form.isEditing) return
    if (teamId == null && !form.canChooseGeneral) return
    if (teamId != null && form.teams.none { it.id == teamId }) return
    if (teamId == form.teamId) {
      // The same team again changes nothing, but clears the errors of the last save as any edit.
      edit { it }
      return
    }
    // The people picked belong to the previous team, so the selection starts over, with its error.
    edit { it.copy(teamId = teamId, assignees = AssigneeSelection(slot = null)) }
    loadCandidates()
  }

  /**
   * Picks or unpicks the candidate [id], never more people than the mission needs, nor someone
   * whose shifts do not cover it. Ignored when editing: the assignees of an existing mission are
   * changed from the Overview.
   */
  fun onToggleAssignee(id: String) {
    if (_uiState.value.isEditing) return
    edit { it.copy(assignees = it.assignees.toggle(id, it.volunteersNeeded)) }
  }

  /**
   * Loads the candidates of the selected team again, after a failure. Ignored when editing, as the
   * assignees of an existing mission are not changed here.
   */
  fun retryLoadAssignees() {
    if (_uiState.value.isEditing) return
    loadCandidates()
  }

  fun onIncreaseVolunteers() = edit { it.copy(volunteersNeeded = it.volunteersNeeded + 1) }

  /** Lowers the need by one, never below [AddMissionUiState.minVolunteers]. */
  fun onDecreaseVolunteers() = edit {
    it.copy(volunteersNeeded = maxOf(it.minVolunteers, it.volunteersNeeded - 1))
  }

  fun onDayChange(day: LocalDate) = edit { it.copy(day = day) }

  fun onStartTimeChange(time: LocalTime) = edit { it.copy(startTime = time) }

  fun onEndTimeChange(time: LocalTime) = edit { it.copy(endTime = time) }

  fun onAddressChange(address: String) = edit { it.copy(address = address) }

  /**
   * Makes [position], the point a drag of the map came to rest on, the mission's. Ignored while the
   * mission saves: a drag still settling as the save starts must not change the point it saves.
   */
  fun onLocationPicked(position: GeoPosition) {
    if (_uiState.value.isSaving) return
    edit { it.copy(position = position) }
  }

  /** Removes the point, keeping the address: the mission is then placed by its address alone. */
  fun onClearLocation() {
    if (_uiState.value.isSaving) return
    edit { it.copy(position = null) }
  }

  /**
   * Validates the form and, when it is valid, creates the mission, or saves the changes of the one
   * being edited. Ignored until it can submit.
   */
  fun save() {
    val form = _uiState.value
    if (!form.canSubmit) return
    submitAttempted = true
    val errors = validate(form)
    if (errors.isNotEmpty()) {
      _uiState.update {
        it.copy(
            errors = errors,
            rejectedSubmissions = it.rejectedSubmissions + 1,
            saveFailure = null,
            conflict = null,
        )
      }
      return
    }
    edited?.let {
      saveChanges(it, form)
      return
    }
    // Validation guarantees the day and both times are set, and a complete location if any.
    val (startAt, endAt) =
        missionSlot(
            checkNotNull(form.day),
            checkNotNull(form.startTime),
            checkNotNull(form.endTime),
        )
    val mission =
        Mission(
            id = newMissionId,
            eventId = eventId,
            title = form.title.trim(),
            description = form.description.trim(),
            teamId = form.teamId,
            volunteersNeeded = form.volunteersNeeded,
            startAt = startAt.atZone(clock.zone).toInstant(),
            endAt = endAt.atZone(clock.zone).toInstant(),
            location = form.toLocation(),
            assigneeIds = form.assignees.selectedIds,
            createdAt = clock.instant(),
        )
    _uiState.update {
      it.copy(errors = emptySet(), isSaving = true, saveFailure = null, conflict = null)
    }
    viewModelScope.launch {
      try {
        val created = missionRepository.createMission(mission)
        _uiState.update {
          it.copy(isSaving = false, savedMission = created.value, savedOffline = created.pending)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: MissionOverlapException) {
        _uiState.update { it.copy(isSaving = false, conflict = e.toConflict()) }
      } catch (e: Exception) {
        _uiState.update { it.copy(isSaving = false, saveFailure = e.toSaveFailure()) }
      }
    }
  }

  /**
   * Saves the details of the validated [form] on the [stored] mission, which keeps its id, team,
   * assignees and creation time.
   */
  private fun saveChanges(stored: Mission, form: AddMissionUiState) {
    val (startAt, endAt) =
        missionSlot(
            checkNotNull(form.day),
            checkNotNull(form.startTime),
            checkNotNull(form.endTime),
        )
    val changed =
        stored.copy(
            title = form.title.trim(),
            description = form.description.trim(),
            volunteersNeeded = form.volunteersNeeded,
            startAt = startAt.atZone(clock.zone).toInstant(),
            endAt = endAt.atZone(clock.zone).toInstant(),
            // A location left as it was is kept as stored, spaces around its address included, so
            // it
            // is not seen as a change of place that would notify the assignees.
            location =
                if (
                    form.address == stored.location?.address.orEmpty() &&
                        form.position == stored.location?.position
                )
                    stored.location
                else form.toLocation(),
        )
    _uiState.update {
      it.copy(
          errors = emptySet(),
          isSaving = true,
          saveFailure = null,
          conflict = null,
          belowAssignees = null,
          needsConnection = false,
      )
    }
    viewModelScope.launch {
      try {
        missionRepository.updateMission(changed)
        _uiState.update { it.copy(isSaving = false, savedMission = changed) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _uiState.update { it.afterFailedEdit(e) }
      }
    }
  }

  /** This state once the save of the changes failed with [e], said as the form shows it. */
  private fun AddMissionUiState.afterFailedEdit(e: Exception): AddMissionUiState =
      when (e) {
        is MissionOverlapException -> copy(isSaving = false, conflict = e.toConflict())
        is VolunteersBelowAssigneesException ->
            copy(
                isSaving = false,
                belowAssignees = e.assigneeCount,
                // The need goes back up to the people assigned, the lowest it may be.
                volunteersNeeded = maxOf(volunteersNeeded, e.assigneeCount),
                assigneeCount = e.assigneeCount,
            )
        is MissionRepositoryException.NotFound -> copy(isSaving = false, missionNotFound = true)
        // Completed while the form was open: said as when it opens on a completed mission.
        is MissionCompletedException -> copy(isSaving = false, missionCompleted = true)
        is MissionRepositoryException.Unavailable -> copy(isSaving = false, needsConnection = true)
        else -> copy(isSaving = false, saveFailure = e.toSaveFailure())
      }

  /**
   * The failed save [this] caused: a refusal of the rules fails the same way again, so no Retry.
   */
  private fun Exception.toSaveFailure() =
      ActionFailure(Unit, retryable = this !is MissionRepositoryException.PermissionDenied)

  private fun MissionOverlapException.toConflict() =
      MissionConflict(
          title = conflictingMission.title,
          start = LocalDateTime.ofInstant(conflictingMission.startAt, clock.zone),
          end = LocalDateTime.ofInstant(conflictingMission.endAt, clock.zone),
      )

  /** Forgets the failed save once the screen has said it, so that it is said only once. */
  fun onErrorShown() {
    _uiState.update { it.copy(saveFailure = null) }
  }

  /** Records that the screen reacted to [AddMissionUiState.savedMission]. */
  fun onSaveHandled() {
    _uiState.update { it.copy(savedMissionHandled = true) }
  }

  /**
   * Clears the selection and loads who may be assigned to a mission of the selected team. A load
   * still running for a previous team is cancelled, so its result never lands on the new one.
   */
  private fun loadCandidates() {
    candidatesJob?.cancel()
    val teamId = _uiState.value.teamId
    _uiState.update { it.copy(assignees = AssigneeSelection(slot = null, isLoading = true)) }
    candidatesJob = viewModelScope.launch {
      val loaded =
          try {
            AssigneeSelection(slot = null, candidates = assigneeCandidates.load(eventId, teamId))
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            AssigneeSelection(slot = null).failedToLoad(e)
          }
      // The time of the mission may have changed while they loaded.
      _uiState.update { it.copy(assignees = loaded.copy(slot = it.missionTime())) }
    }
  }

  private fun edit(change: (AddMissionUiState) -> AddMissionUiState) {
    _uiState.update { state ->
      val changed =
          change(state)
              .let { it.copy(assignees = it.assignees.copy(slot = it.missionTime())) }
              .copy(
                  needsConnection = false,
                  conflict = null,
                  belowAssignees = null,
              )
      val errors = validate(changed)
      changed.copy(errors = if (submitAttempted) errors else errors intersect ERRORS_SHOWN_AT_ONCE)
    }
  }

  private fun validate(form: AddMissionUiState): Set<MissionFormError> = buildSet {
    addTitleError(form)
    addDescriptionError(form)
    if (form.assignees.picksOutsideShifts(kept = emptyList()))
        add(MissionFormError.ASSIGNEE_OUTSIDE_SHIFTS)
    addScheduleErrors(form)
    addLocationErrors(form)
  }

  /** Adds the error of the title of [form], if any. */
  private fun MutableSet<MissionFormError>.addTitleError(form: AddMissionUiState) {
    when {
      form.title.isBlank() -> add(MissionFormError.TITLE_EMPTY)
      form.title.trim().length > AddMissionUiState.TITLE_MAX_LENGTH ->
          add(MissionFormError.TITLE_TOO_LONG)
    }
  }

  /** Adds the error of the description of [form], if any. */
  private fun MutableSet<MissionFormError>.addDescriptionError(form: AddMissionUiState) {
    when {
      form.description.isBlank() -> add(MissionFormError.DESCRIPTION_EMPTY)
      form.description.trim().length > AddMissionUiState.DESCRIPTION_MAX_LENGTH ->
          add(MissionFormError.DESCRIPTION_TOO_LONG)
    }
  }

  /**
   * Adds the errors of the day and times of [form], including a slot outside the event or one
   * starting at a time the clocks skip.
   */
  private fun MutableSet<MissionFormError>.addScheduleErrors(form: AddMissionUiState) {
    if (form.day == null) add(MissionFormError.DAY_MISSING)

    val start = form.startTime
    val end = form.endTime
    when {
      start == null -> add(MissionFormError.START_MISSING)
      end == null -> add(MissionFormError.END_MISSING)
      // An earlier end is on the next day; only an equal one leaves the mission with no duration.
      end == start -> add(MissionFormError.END_NOT_AFTER_START)
      form.day != null && form.event?.containsSlot(form.day, start, end) == false ->
          add(MissionFormError.OUTSIDE_EVENT)
      // A start the clocks skip is stored as a later time, which shortens the slot and can
      // leave it inverted or empty. The slot is checked as its instants too, mirroring the
      // repositories' own rule, although the start above already covers it.
      form.day != null &&
          (clock.zone.rules.getValidOffsets(missionSlot(form.day, start, end).first).isEmpty() ||
              form.missionTime() == null) -> add(MissionFormError.SKIPPED_BY_CLOCK_CHANGE)
    }
  }

  /** Adds the error of a point picked without the address that says where the mission is. */
  private fun MutableSet<MissionFormError>.addLocationErrors(form: AddMissionUiState) {
    if (form.position != null && form.address.isBlank()) add(MissionFormError.ADDRESS_MISSING)
  }

  /**
   * The location of a validated [AddMissionUiState], or null when none was given: the address says
   * where the mission is, and the point, when there is one, puts it on the map.
   */
  private fun AddMissionUiState.toLocation(): MissionLocation? =
      address.trim().takeIf { it.isNotBlank() }?.let { MissionLocation(it, position) }

  /**
   * When the mission of this form takes place, or null until its day and times say so, and when the
   * instants they become do not end after they start, as a clock change can leave them.
   */
  private fun AddMissionUiState.missionTime(): TimeSlot? {
    if (day == null || startTime == null || endTime == null) return null
    val (start, end) = missionSlot(day, startTime, endTime)
    return timeSlotOrNull(start.atZone(clock.zone).toInstant(), end.atZone(clock.zone).toInstant())
  }

  private fun EventPeriod.containsSlot(day: LocalDate, start: LocalTime, end: LocalTime): Boolean {
    val (startAt, endAt) = missionSlot(day, start, end)
    return contains(startAt, endAt)
  }

  companion object {
    /**
     * The errors shown as soon as they appear, before the first submit (#746): each needs the
     * slot's times chosen, and all but [MissionFormError.END_NOT_AFTER_START] its day too, so it
     * says something about what was just picked, never about a field left empty.
     */
    private val ERRORS_SHOWN_AT_ONCE =
        setOf(
            MissionFormError.END_NOT_AFTER_START,
            MissionFormError.OUTSIDE_EVENT,
            MissionFormError.SKIPPED_BY_CLOCK_CHANGE,
        )

    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments.
     */
    fun factory( // NOSONAR: mirrors the constructor, which S107 exempts
        eventId: String,
        missionRepository: MissionRepository,
        eventRepository: EventRepository,
        teamRepository: TeamRepository,
        assigneeCandidates: AssigneeCandidates,
        currentUserId: () -> String?,
        clock: Clock = Clock.systemDefaultZone(),
        missionId: String? = null,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        AddMissionViewModel(
            eventId,
            missionRepository,
            eventRepository,
            teamRepository,
            assigneeCandidates,
            currentUserId,
            clock,
            missionId,
        )
      }
    }
  }
}
