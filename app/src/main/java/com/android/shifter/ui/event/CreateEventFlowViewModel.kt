// Co-authored-by: Codex <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.shift.ShiftRepository
import com.swent.shifter.model.shift.ShiftRepositoryException
import com.swent.shifter.model.shift.ShiftSlot
import com.swent.shifter.model.shift.overlaps
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.ui.components.ActionFailure
import com.swent.shifter.ui.team.CreateTeamUiState
import com.swent.shifter.ui.team.TeamIcon
import com.swent.shifter.ui.team.validationErrors
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

/**
 * The steps of the event creation, in order, each with the fields its Next checks. Teams checks its
 * own draft rather than a field of the form (#1158), Shift selection none of the form's but needs a
 * slot open (#1157), and Review none: its Create validates the whole form.
 */
enum class CreateEventStep(val fields: Set<EventFormField>) {
  DETAILS(setOf(EventFormField.TITLE, EventFormField.TYPE, EventFormField.DESCRIPTION)),
  LOCATION(setOf(EventFormField.ADDRESS)),
  DATES(setOf(EventFormField.START, EventFormField.END)),
  TEAMS(emptySet()),
  SHIFTS(emptySet()),
  REVIEW(emptySet()),
}

/**
 * The teams of the event being created (#1158), kept on the phone until the event is: nothing is
 * written before Create.
 *
 * @property teams the teams of the draft, in the order they were added. Their [Team.eventId] is
 *   empty until the event is created, and their id is made once, so a retried creation writes each
 *   one in the same place rather than twice.
 * @property form the team form shown, to add a team or to edit [editingTeamId], or null while none
 *   is open. It opens on a draft without teams.
 * @property editingTeamId the team [form] edits, or null when it adds one.
 * @property isCreating the teams are being written, once the event was.
 * @property failure the last writing of the teams failed, the event being created: Create tries
 *   again, for the teams not written yet. A refusal of the rules offers no Retry.
 * @property createdEvent the event, once it and all its teams are written: its slots are opened
 *   next.
 */
data class CreateEventTeamsUiState(
    val teams: List<Team> = emptyList(),
    val form: CreateTeamUiState? = CreateTeamUiState(),
    val editingTeamId: String? = null,
    val isCreating: Boolean = false,
    val failure: ActionFailure<Unit>? = null,
    val createdEvent: CreatedEventSummary? = null,
)

/** Why the slots of the event just created could not all be opened. */
enum class SlotsOpenError {
  /** The backend could not be reached: opening a slot needs it. */
  OFFLINE,
  /** Anything else, e.g. a refusal. */
  FAILED,
}

/**
 * The slots the organizer opens while creating the event (#1157): a draft until Create, opened once
 * the event exists.
 *
 * @property zone the zone the slots and [days] are read in, the one the dates are.
 * @property period when the dates say the event runs, its end excluded, or null while they do not
 *   say it: the grid greys out the slots it does not run through.
 * @property days the calendar days from the start to the end of the last [period], the columns of
 *   the grid.
 * @property slots the slots tapped open, none of them outside [period].
 * @property slotDays how many days hold one of [slots], for Review to sum them up.
 * @property missing whether a Next or a Create found no slot open, until one is.
 * @property isOpening whether the slots of the event just created are being opened.
 * @property openError why the last opening of the slots failed; the event exists all the same.
 * @property readyEvent the event once it is created with its teams and its slots, or once the
 *   organizer chose to go on without the slots, for the sheet to show its join code.
 */
data class ShiftSelectionUiState(
    val zone: ZoneId = ZoneId.systemDefault(),
    val period: ClosedRange<Instant>? = null,
    val days: List<LocalDate> = emptyList(),
    val slots: Set<ShiftSlot> = emptySet(),
    val slotDays: Int = 0,
    val missing: Boolean = false,
    val isOpening: Boolean = false,
    val openError: SlotsOpenError? = null,
    val readyEvent: CreatedEventSummary? = null,
) {
  /** The hours [slots] add up to, each from its own start and end, as on the Shifts tab. */
  val openHours: Long
    get() = slots.sumOf { Duration.between(it.startAt, it.endAt).toHours() }
}

/**
 * The event creation in steps (#1155): holds the step the organizer is on, the teams of the event
 * (#1158) and the slots they open (#1157), while the event's fields, their rules, the cover and the
 * save stay in [form], the [CreateEventViewModel] of the one-page form it replaces. Nothing is
 * written before Create, on Review: the event first, then its teams through [teamRepository], then
 * its slots through [shiftRepository]. Writing them in one commit is left to #415.
 *
 * Both share the destination, so they are cleared together; [form] is the one the screen draws the
 * fields from. This one follows [form]'s dates, to drop the slots they no longer run through, and
 * its event, to write the teams and the slots once it exists.
 *
 * @param savedState the destination's handle, where the step, the teams and the slots are kept
 *   while Android stops the app, as [form] keeps the fields there.
 * @param clock stamps [Team.createdAt] when a team is added, so the teams keep the order they were
 *   added in; inject a fixed clock in tests.
 */
class CreateEventFlowViewModel(
    private val form: CreateEventViewModel,
    private val teamRepository: TeamRepository,
    private val shiftRepository: ShiftRepository,
    private val savedState: SavedStateHandle,
    private val clock: Clock = Clock.systemDefaultZone(),
) : ViewModel() {

  private val _step = MutableStateFlow(savedState.savedStep())

  /** The step shown. */
  val step: StateFlow<CreateEventStep> = _step.asStateFlow()

  private val _teams =
      MutableStateFlow(
          savedState.savedTeams().let { saved ->
            CreateEventTeamsUiState(
                teams = saved,
                form = CreateTeamUiState().takeIf { saved.isEmpty() },
            )
          }
      )

  /** The teams of the draft, the team form and how their writing goes. */
  val teams: StateFlow<CreateEventTeamsUiState> = _teams.asStateFlow()

  private val _shifts =
      MutableStateFlow(ShiftSelectionUiState(zone = form.zone).withSlots(savedState.savedSlots()))

  /** The slots opened so far, and how opening them with the event goes. */
  val shifts: StateFlow<ShiftSelectionUiState> = _shifts.asStateFlow()

  /** Whether the team form tried to save, after which its errors follow every edit. */
  private var teamFormChecked = false

  /** The teams already written, skipped when Create tries again after a failure. */
  private val writtenTeamIds = mutableSetOf<String>()

  /** The ids of the slots already opened, so a retry opens only the others. */
  private val opened = mutableSetOf<String>()

  /**
   * The event whose teams and slots are written, so they are written once, however often [form]
   * emits.
   */
  private var openedFor: CreatedEventSummary? = null

  init {
    // Placed at once, then on every change of the form, as it comes.
    sync()
    viewModelScope.launch { form.uiState.collect(::follow) }
  }

  /**
   * Whether the event is being written, or was, when the step, the teams and the slots must not
   * change: what is being saved stays in view, then the sheet shows the event's join code once its
   * teams are written and its slots open.
   */
  private val isLocked: Boolean
    get() = form.uiState.value.isSubmitted

  /**
   * Goes on from the current step once its fields are valid, showing why not otherwise: Teams
   * closes a form left open, and may go on without a team (#1083); Shift selection needs a slot
   * open. On Review, creates the event: a field found invalid then, such as a start that went by
   * while the organizer read the review, opens the first step holding one, its error under it. Once
   * the event exists, writes again the teams that failed, or opens again the slots that did.
   */
  fun next() {
    if (_shifts.value.openError != null) return openAgain()
    if (retryTeams()) return
    if (isLocked) return
    sync()
    val current = _step.value
    if (current == CreateEventStep.REVIEW) return create()
    if (isComplete(current)) goTo(CreateEventStep.entries[current.ordinal + 1])
  }

  /**
   * Goes back one step, keeping what was entered. Ignored on the first step, which the screen
   * leaves by closing the sheet.
   */
  fun back() {
    val current = _step.value
    if (isLocked || current.ordinal == 0) return
    goTo(CreateEventStep.entries[current.ordinal - 1])
  }

  /**
   * Creates the event again after a failed save, from the Retry of its Snackbar: from whichever
   * step is shown, as the organizer may have gone to change one meanwhile, which is saved with it.
   * Once the event exists, writes again the teams that failed, from the Retry of theirs.
   */
  fun retry() {
    if (retryTeams()) return
    if (isLocked) return
    sync()
    create()
  }

  /** Opens [step] from Review, to change what it shows; ignored from any other step. */
  fun edit(step: CreateEventStep) {
    if (isLocked || _step.value != CreateEventStep.REVIEW) return
    goTo(step)
  }

  /**
   * Opens [slot] when it is closed, closes it when it is open: in the draft only, nothing is
   * written before Create. Ignored for a slot the event does not run through, which the rules would
   * refuse, and once Create was tapped.
   */
  fun toggleSlot(slot: ShiftSlot) {
    if (isLocked) return
    sync()
    val period = _shifts.value.period ?: return
    if (!slot.overlaps(period.start, period.endInclusive)) return
    setSlots(_shifts.value.slots.let { if (slot in it) it - slot else it + slot })
    _shifts.update { it.copy(missing = false) }
  }

  /**
   * Goes on without the slots that could not be opened, once the event exists: the organizer opens
   * them later from its Shifts tab. Ignored unless an opening failed.
   */
  fun skipSlots() {
    if (_shifts.value.openError == null) return
    _shifts.update { it.copy(openError = null, readyEvent = openedFor) }
  }

  /** Whether [step] lets the organizer go on, showing why not otherwise. */
  private fun isComplete(step: CreateEventStep): Boolean =
      when (step) {
        CreateEventStep.TEAMS -> leaveTeams()
        CreateEventStep.SHIFTS -> hasSlots()
        else -> form.checkFields(step.fields)
      }

  /** Whether a slot is open, saying it is missing otherwise. */
  private fun hasSlots(): Boolean {
    val hasSlots = _shifts.value.slots.isNotEmpty()
    _shifts.update { it.copy(missing = !hasSlots) }
    return hasSlots
  }

  /**
   * Creates the event, which needs a slot: without one, nothing is written and Shift selection
   * opens, saying why.
   */
  private fun create() {
    if (!hasSlots()) return goTo(CreateEventStep.SHIFTS)
    form.createEvent()
    val errors = form.uiState.value.errors
    CreateEventStep.entries
        .firstOrNull { step -> errors.any { it.field in step.fields } }
        ?.let(::goTo)
  }

  /**
   * Catches up with the form as it is now, rather than as its last emission collected said: a tap
   * right after the dates changed must see the period they give.
   */
  private fun sync() = follow(form.uiState.value)

  /**
   * Follows the form: its dates place the slots, dropping those they no longer run through, and its
   * event, once created, gets its teams written, then its slots opened. Once Create went through,
   * the slots are those of the event being written: dates moved meanwhile, on a step where the
   * Retry of a failed save was tapped, no longer drop any, so a Try again opens the same ones.
   */
  private fun follow(state: CreateEventUiState) {
    if (!state.isSubmitted) {
      val period = form.periodOf(state)
      if (period != _shifts.value.period) place(period)
    }
    val created = state.createdEvent
    if (created != null && openedFor == null) {
      openedFor = created
      createTeams(created)
    }
  }

  /**
   * Draws the grid over [period] and drops the slots it does not run through. While the dates do
   * not say a period, e.g. halfway through moving them, the slots and the days stay as they were.
   */
  private fun place(period: ClosedRange<Instant>?) {
    if (period == null) return _shifts.update { it.copy(period = null) }
    val placed = _shifts.updateAndGet { state ->
      val kept =
          state.slots.filterTo(mutableSetOf()) { it.overlaps(period.start, period.endInclusive) }
      state.copy(period = period, days = daysOf(period, state.zone)).withSlots(kept)
    }
    savedState.putSlots(placed.slots)
  }

  /** Opens the slots of [event] not opened yet, in order, then says the event is ready. */
  private fun open(event: CreatedEventSummary) {
    _shifts.update { it.copy(isOpening = true, openError = null) }
    viewModelScope.launch {
      try {
        _shifts.value.slots
            .filterNot { it.shiftId in opened }
            .sortedBy { it.startAt }
            .forEach {
              shiftRepository.openSlot(event.id, it)
              opened += it.shiftId
            }
        _shifts.update { it.copy(isOpening = false, readyEvent = event) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        val error =
            if (e is ShiftRepositoryException.Unavailable) SlotsOpenError.OFFLINE
            else SlotsOpenError.FAILED
        _shifts.update { it.copy(isOpening = false, openError = error) }
        // Said on Review, with its Skip and Try again, even after the Retry of a failed save
        // created the event from another step.
        goTo(CreateEventStep.REVIEW)
      }
    }
  }

  /** Tries the slots again after their opening failed: the event they belong to exists. */
  private fun openAgain() {
    // An opening only fails once it started, which set the event.
    open(checkNotNull(openedFor))
  }

  private fun setSlots(slots: Set<ShiftSlot>) {
    _shifts.update { it.withSlots(slots) }
    savedState.putSlots(slots)
  }

  private fun goTo(step: CreateEventStep) {
    _step.value = step
    savedState[STEP_KEY] = step.name
  }

  /** Changes the name of the team form; its error follows once a save was tried. */
  fun onTeamNameChange(name: String) = editTeamForm { it.copy(name = name) }

  /** Changes the icon of the team form, by its [TeamIcon] id. */
  fun onTeamIconChange(icon: String) = editTeamForm { it.copy(icon = icon) }

  /** Changes the description of the team form. */
  fun onTeamDescriptionChange(description: String) = editTeamForm {
    it.copy(description = description)
  }

  /** Opens an empty team form, to add a team; ignored while a form is open. */
  fun addTeam() = openTeamForm(CreateTeamUiState(), editingTeamId = null)

  /** Opens the team form on the team [teamId], to edit it; ignored while a form is open. */
  fun editTeam(teamId: String) {
    val team = _teams.value.teams.firstOrNull { it.id == teamId } ?: return
    openTeamForm(CreateTeamUiState(team.name, team.icon, team.description), editingTeamId = teamId)
  }

  /**
   * Keeps the team of the form, added or edited, once it is valid, and closes the form; shows its
   * errors otherwise. Returns whether it was kept. Nothing is written: the team waits for the
   * event.
   */
  fun saveTeam(): Boolean {
    val state = _teams.value
    val teamForm = state.form ?: return true
    if (isLocked) return false
    teamFormChecked = true
    val errors = teamForm.validationErrors()
    if (errors.isNotEmpty()) {
      _teams.update { it.copy(form = teamForm.copy(errors = errors)) }
      return false
    }
    val name = teamForm.name.trim()
    val description = teamForm.description.trim()
    // A valid form has an icon.
    val icon = checkNotNull(teamForm.icon).trim()
    val edited = state.teams.firstOrNull { it.id == state.editingTeamId }
    val team =
        edited?.copy(name = name, description = description, icon = icon)
            ?: Team(
                id = UUID.randomUUID().toString(),
                eventId = "",
                name = name,
                description = description,
                icon = icon,
                createdAt = clock.instant(),
            )
    val teams =
        if (edited == null) state.teams + team
        else state.teams.map { if (it.id == team.id) team else it }
    putTeams(teams)
    _teams.update { it.copy(teams = teams, form = null, editingTeamId = null) }
    return true
  }

  /**
   * Closes the team form open, if any, as leaving it does, e.g. for another team's menu: a new team
   * still empty is dropped, anything else is kept once valid. Returns whether no form is left open;
   * an invalid one stays, its errors shown.
   */
  fun closeTeamForm(): Boolean {
    val state = _teams.value
    val teamForm = state.form ?: return true
    if (state.editingTeamId == null && teamForm.isBlank) {
      cancelTeam()
      return !isLocked
    }
    return saveTeam()
  }

  /** Closes the team form, dropping what it holds; the team it edited stays as it was. */
  fun cancelTeam() {
    if (isLocked) return
    _teams.update { it.copy(form = null, editingTeamId = null) }
  }

  /** Takes the team [teamId] out of the draft: nothing was written, so nothing is deleted. */
  fun deleteTeam(teamId: String) {
    if (isLocked) return
    val teams = _teams.value.teams.filterNot { it.id == teamId }
    putTeams(teams)
    _teams.update { state ->
      val editedGone = state.editingTeamId == teamId
      state.copy(
          teams = teams,
          form = state.form.takeUnless { editedGone },
          editingTeamId = state.editingTeamId.takeUnless { editedGone },
      )
    }
  }

  /** Forgets the failed writing of the teams once the screen has said it. */
  fun onTeamsErrorShown() {
    _teams.update { it.copy(failure = null) }
  }

  private fun openTeamForm(teamForm: CreateTeamUiState, editingTeamId: String?) {
    if (isLocked || _teams.value.form != null) return
    teamFormChecked = false
    _teams.update { it.copy(form = teamForm, editingTeamId = editingTeamId) }
  }

  private fun editTeamForm(change: (CreateTeamUiState) -> CreateTeamUiState) {
    if (isLocked) return
    _teams.update { state ->
      val edited = state.form?.let(change) ?: return@update state
      state.copy(
          form = if (teamFormChecked) edited.copy(errors = edited.validationErrors()) else edited
      )
    }
  }

  /**
   * Whether Teams may be left forward: the form open is closed first, as [closeTeamForm] does, a
   * new team still empty dropped and a filled one kept once valid. No team is needed: volunteers
   * then apply without one, and the organizer adds teams later from Manage teams (#1083).
   */
  private fun leaveTeams(): Boolean = closeTeamForm()

  /**
   * Writes again the teams whose writing failed, once the event exists. Returns whether the event
   * exists, when nothing else is left to do.
   */
  private fun retryTeams(): Boolean {
    val event = form.uiState.value.createdEvent ?: return false
    createTeams(event)
    return true
  }

  /**
   * Writes the teams not written yet under [event], one after the other, then opens its slots.
   * Offline, each team is kept on the phone and sent once the connection is back, as any team is. A
   * failure keeps the ones written, and Create tries the others again. Ignored while they are being
   * written, or once they all are.
   */
  private fun createTeams(event: CreatedEventSummary) {
    val state = _teams.value
    if (state.isCreating || state.createdEvent != null) return
    _teams.update { it.copy(isCreating = true, failure = null) }
    viewModelScope.launch {
      try {
        _teams.value.teams
            .filterNot { it.id in writtenTeamIds }
            .forEach { team ->
              teamRepository.createTeam(team.copy(eventId = event.id))
              writtenTeamIds += team.id
            }
        _teams.update { it.copy(isCreating = false, createdEvent = event) }
        open(event)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // A refusal of the rules fails the same way again: said without a Retry.
        val failure =
            ActionFailure(Unit, retryable = e !is TeamRepositoryException.PermissionDenied)
        _teams.update { it.copy(isCreating = false, failure = failure) }
      }
    }
  }

  /** Keeps [teams] in the handle, so Android stopping the app does not lose them. */
  private fun putTeams(teams: List<Team>) {
    savedState[TEAM_IDS_KEY] = ArrayList(teams.map { it.id })
    savedState[TEAM_NAMES_KEY] = ArrayList(teams.map { it.name })
    savedState[TEAM_ICONS_KEY] = ArrayList(teams.map { it.icon })
    savedState[TEAM_DESCRIPTIONS_KEY] = ArrayList(teams.map { it.description })
    savedState[TEAM_CREATED_AT_KEY] = teams.map { it.createdAt.toEpochMilli() }.toLongArray()
  }

  companion object {
    /**
     * Builds the factory for `viewModel(factory = ...)`, over the [form] of the same destination.
     */
    fun factory(
        form: CreateEventViewModel,
        teamRepository: TeamRepository,
        shiftRepository: ShiftRepository,
        savedState: SavedStateHandle,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer { CreateEventFlowViewModel(form, teamRepository, shiftRepository, savedState) }
    }
  }
}

/** Whether nothing was typed in nor picked in this team form. */
private val CreateTeamUiState.isBlank: Boolean
  get() = name.isBlank() && icon == null && description.isBlank()

/** Whether Create went through: the event is being written, or it exists. */
private val CreateEventUiState.isSubmitted: Boolean
  get() = isSaving || createdEvent != null

/** This state holding [slots], with the days they fall on counted in its zone. */
private fun ShiftSelectionUiState.withSlots(slots: Set<ShiftSlot>) =
    copy(
        slots = slots,
        slotDays = slots.map { it.startAt.atZone(zone).toLocalDate() }.distinct().size,
    )

/** Where the step is kept, next to the form's own keys in the destination's handle. */
private const val STEP_KEY = "createEvent.step"

// The teams of the draft, one list per field, as a Team is neither Parcelable nor Serializable.
private const val TEAM_IDS_KEY = "createEvent.teamIds"
private const val TEAM_NAMES_KEY = "createEvent.teamNames"
private const val TEAM_ICONS_KEY = "createEvent.teamIcons"
private const val TEAM_DESCRIPTIONS_KEY = "createEvent.teamDescriptions"
private const val TEAM_CREATED_AT_KEY = "createEvent.teamCreatedAt"

/** Where the slots are kept: the epoch milliseconds of their starts, and of their ends. */
private const val SLOT_STARTS_KEY = "createEvent.slotStarts"
private const val SLOT_ENDS_KEY = "createEvent.slotEnds"

/** The step kept in this handle, or the first one; a step the app no longer has is the first. */
private fun SavedStateHandle.savedStep(): CreateEventStep =
    get<String>(STEP_KEY)?.let { saved -> CreateEventStep.entries.firstOrNull { it.name == saved } }
        ?: CreateEventStep.DETAILS

/** The teams [CreateEventFlowViewModel] kept in this handle, or none when they do not match up. */
private fun SavedStateHandle.savedTeams(): List<Team> {
  val ids = get<ArrayList<String>>(TEAM_IDS_KEY) ?: return emptyList()
  val names = get<ArrayList<String>>(TEAM_NAMES_KEY).orEmpty()
  val icons = get<ArrayList<String>>(TEAM_ICONS_KEY).orEmpty()
  val descriptions = get<ArrayList<String>>(TEAM_DESCRIPTIONS_KEY).orEmpty()
  val createdAt = get<LongArray>(TEAM_CREATED_AT_KEY) ?: LongArray(0)
  if (setOf(names.size, icons.size, descriptions.size, createdAt.size) != setOf(ids.size)) {
    return emptyList()
  }
  return ids.indices.map { i ->
    Team(
        id = ids[i],
        eventId = "",
        name = names[i],
        description = descriptions[i],
        icon = icons[i],
        createdAt = Instant.ofEpochMilli(createdAt[i]),
    )
  }
}

/** Keeps [slots] in this handle, as two arrays of epoch milliseconds, which a bundle holds. */
private fun SavedStateHandle.putSlots(slots: Set<ShiftSlot>) {
  this[SLOT_STARTS_KEY] = slots.map { it.startAt.toEpochMilli() }.toLongArray()
  this[SLOT_ENDS_KEY] = slots.map { it.endAt.toEpochMilli() }.toLongArray()
}

/** The slots [putSlots] kept in this handle, or none. */
private fun SavedStateHandle.savedSlots(): Set<ShiftSlot> {
  val starts = get<LongArray>(SLOT_STARTS_KEY) ?: return emptySet()
  val ends = get<LongArray>(SLOT_ENDS_KEY) ?: return emptySet()
  return starts
      .zip(ends) { start, end -> ShiftSlot(Instant.ofEpochMilli(start), Instant.ofEpochMilli(end)) }
      .toSet()
}

/**
 * The calendar days from the start of [period] to its end, the columns of the grid, as the Shifts
 * tab draws them: calendar days rather than the event days of `eventDays`, since the grid draws the
 * slots of 00:00 and 02:00 in the column of their own date. The end is when the event is over, so
 * one ending at midnight sharp ends with the day before.
 */
private fun daysOf(period: ClosedRange<Instant>, zone: ZoneId): List<LocalDate> {
  val first = period.start.atZone(zone).toLocalDate()
  val last = period.endInclusive.minusNanos(1).atZone(zone).toLocalDate()
  return generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }.toList()
}
