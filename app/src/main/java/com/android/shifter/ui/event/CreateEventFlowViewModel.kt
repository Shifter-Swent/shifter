// Co-authored-by: Codex <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.ui.components.ActionFailure
import com.swent.shifter.ui.team.CreateTeamUiState
import com.swent.shifter.ui.team.TeamIcon
import com.swent.shifter.ui.team.validationErrors
import java.time.Clock
import java.time.Instant
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The steps of the event creation, in order, each with the fields its Next checks. Teams checks its
 * own draft rather than a field of the form (#1158), and Review none: its Create validates the
 * whole form.
 */
enum class CreateEventStep(val fields: Set<EventFormField>) {
  DETAILS(setOf(EventFormField.TITLE, EventFormField.TYPE, EventFormField.DESCRIPTION)),
  LOCATION(setOf(EventFormField.ADDRESS)),
  DATES(setOf(EventFormField.START, EventFormField.END)),
  TEAMS(emptySet()),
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
 * @property missing Next was tapped without any team: volunteers pick one when they apply.
 * @property isCreating the teams are being written, once the event was.
 * @property failure the last writing of the teams failed, the event being created: Create tries
 *   again, for the teams not written yet. A refusal of the rules offers no Retry.
 * @property createdEvent the event, once it and all its teams are written: the creation is over.
 */
data class CreateEventTeamsUiState(
    val teams: List<Team> = emptyList(),
    val form: CreateTeamUiState? = CreateTeamUiState(),
    val editingTeamId: String? = null,
    val missing: Boolean = false,
    val isCreating: Boolean = false,
    val failure: ActionFailure<Unit>? = null,
    val createdEvent: CreatedEventSummary? = null,
)

/**
 * The event creation in steps (#1155): holds the step the organizer is on and the teams of the
 * event (#1158), while the event's fields, their rules, the cover and the save stay in [form], the
 * [CreateEventViewModel] of the one-page form it replaces. Nothing is written before Create, on
 * Review: the event first, then its teams through [teamRepository].
 *
 * Both share the destination, so they are cleared together; [form] is the one the screen draws the
 * fields from.
 *
 * @param savedState the destination's handle, where the step and the teams are kept while Android
 *   stops the app, as [form] keeps the fields there.
 * @param clock stamps [Team.createdAt] when a team is added, so the teams keep the order they were
 *   added in; inject a fixed clock in tests.
 */
class CreateEventFlowViewModel(
    private val form: CreateEventViewModel,
    private val teamRepository: TeamRepository,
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

  /** Whether the team form tried to save, after which its errors follow every edit. */
  private var teamFormChecked = false

  /** The teams already written, skipped when Create tries again after a failure. */
  private val writtenTeamIds = mutableSetOf<String>()

  init {
    // The teams are written once the form created the event, which they need the id of.
    viewModelScope.launch { createTeams(form.uiState.mapNotNull { it.createdEvent }.first()) }
  }

  /**
   * Whether the event is being written, or was, when the step and the teams must not change: what
   * is being saved stays in view, then the sheet shows the event's join code once its teams are
   * written too.
   */
  private val isLocked: Boolean
    get() = form.uiState.value.let { it.isSaving || it.createdEvent != null }

  /**
   * Goes on from the current step once its fields are valid, showing their errors otherwise; Teams
   * waits for a team, closing a form left open. On Review, creates the event: a field found invalid
   * then, such as a start that went by while the organizer read the review, opens the first step
   * holding one, its error under it. Once the event exists, writes the teams that failed again.
   */
  fun next() {
    if (retryTeams()) return
    if (isLocked) return
    val current = _step.value
    if (current == CreateEventStep.REVIEW) return create()
    val valid =
        if (current == CreateEventStep.TEAMS) leaveTeams() else form.checkFields(current.fields)
    if (valid) goTo(CreateEventStep.entries[current.ordinal + 1])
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
   */
  fun retry() {
    if (retryTeams()) return
    if (isLocked) return
    create()
  }

  /** Opens [step] from Review, to change what it shows; ignored from any other step. */
  fun edit(step: CreateEventStep) {
    if (isLocked || _step.value != CreateEventStep.REVIEW) return
    goTo(step)
  }

  private fun create() {
    // A draft restored without its teams, e.g. from an older version of the app, is not created.
    if (_teams.value.teams.isEmpty()) {
      _teams.update { it.copy(missing = true, form = it.form ?: CreateTeamUiState()) }
      return goTo(CreateEventStep.TEAMS)
    }
    form.createEvent()
    val errors = form.uiState.value.errors
    CreateEventStep.entries
        .firstOrNull { step -> errors.any { it.field in step.fields } }
        ?.let(::goTo)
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
    _teams.update { it.copy(teams = teams, form = null, editingTeamId = null, missing = false) }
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
   * Whether Teams may be left forward: the form open is closed first, as [closeTeamForm] does, and
   * the draft holds a team. Says why otherwise; without a team, an empty form stays open for one.
   */
  private fun leaveTeams(): Boolean {
    if (_teams.value.teams.isNotEmpty() && !closeTeamForm()) return false
    if (_teams.value.teams.isEmpty()) {
      // A filled form is the first team: kept if valid, its errors shown otherwise.
      if (_teams.value.form?.isBlank == false && !saveTeam()) return false
      if (_teams.value.teams.isNotEmpty()) return true
      _teams.update { it.copy(missing = true) }
      return false
    }
    return true
  }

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
   * Writes the teams not written yet under [event], one after the other. Offline, each one is kept
   * on the phone and sent once the connection is back, as any team is. The creation is over once
   * all are written; a failure keeps the ones written, and Create tries the others again. Ignored
   * while they are being written, or once they all are.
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
        savedState: SavedStateHandle,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer { CreateEventFlowViewModel(form, teamRepository, savedState) }
    }
  }
}

/** Whether nothing was typed in nor picked in this team form. */
private val CreateTeamUiState.isBlank: Boolean
  get() = name.isBlank() && icon == null && description.isBlank()

/** Where the step is kept, next to the form's own keys in the destination's handle. */
private const val STEP_KEY = "createEvent.step"

// The teams of the draft, one list per field, as a Team is neither Parcelable nor Serializable.
private const val TEAM_IDS_KEY = "createEvent.teamIds"
private const val TEAM_NAMES_KEY = "createEvent.teamNames"
private const val TEAM_ICONS_KEY = "createEvent.teamIcons"
private const val TEAM_DESCRIPTIONS_KEY = "createEvent.teamDescriptions"
private const val TEAM_CREATED_AT_KEY = "createEvent.teamCreatedAt"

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
