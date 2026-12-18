// Co-authored-by: OpenAI Codex (GPT-6) <codex@openai.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.ui.team

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.Saved
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.ui.components.ActionFailure
import java.time.Clock
import java.time.Instant
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A form field of the team creation screen. */
enum class TeamFormField {
  NAME,
  ICON,
  DESCRIPTION,
}

/** Why a field of the team creation form is invalid. Each error belongs to exactly one [field]. */
enum class TeamFormError(val field: TeamFormField) {
  NAME_EMPTY(TeamFormField.NAME),
  NAME_TOO_LONG(TeamFormField.NAME),
  ICON_MISSING(TeamFormField.ICON),
  DESCRIPTION_EMPTY(TeamFormField.DESCRIPTION),
  DESCRIPTION_TOO_LONG(TeamFormField.DESCRIPTION),
}

/**
 * State of the team creation screen.
 *
 * @property icon identifier of the icon the team is shown with, as stored in [Team.icon], null
 *   until the organizer picks one. Which identifiers exist, and what each one looks like, is the
 *   screen's business: the form only carries the chosen one through to the backend.
 * @property description what the team does, as the organizer wrote it.
 * @property rejectedSubmissions increments when submitting finds validation errors.
 * @property errors the current validation errors. Empty until the organizer first tries to submit,
 *   so an untouched form is not shown in red; from then on it is kept up to date on every edit.
 * @property saveFailure the last creation failed, for a network or server reason or a refusal of
 *   the rules, which offers no Retry. Kept, with everything typed, until the screen has said it
 *   ([CreateTeamViewModel.onErrorShown]): an edit meanwhile does not take it back, so its Snackbar
 *   stays until it times out. So does a failed [CreateTeamViewModel.save] of a team edited: the
 *   card stays open with the fields as the organizer left them.
 * @property createdTeam the persisted team once creation succeeded, null before. It is
 *   [Saved.pending] when the backend did not confirm it in time, e.g. offline: the team is then
 *   kept on this phone and sent once the connection is back (#181).
 * @property createdTeamHandled whether the screen already reacted to [createdTeam], e.g. by going
 *   back, so it does not react again after a recomposition or configuration change.
 * @property hasChanges for a team edited, whether its fields differ from the team as last known,
 *   once trimmed: what Back asks the organizer about. Always false for a new team.
 * @property saved the team edited once [CreateTeamViewModel.save] wrote it, null before and again
 *   once the screen reacted to it, e.g. by closing the card ([CreateTeamViewModel.onSavedHandled]).
 *   [Saved.pending] when the backend did not confirm it in time, e.g. offline.
 */
data class CreateTeamUiState(
    val name: String = "",
    val icon: String? = null,
    val description: String = "",
    val errors: Set<TeamFormError> = emptySet(),
    val rejectedSubmissions: Int = 0,
    val isSaving: Boolean = false,
    val saveFailure: ActionFailure<Unit>? = null,
    val createdTeam: Saved<Team>? = null,
    val createdTeamHandled: Boolean = false,
    val hasChanges: Boolean = false,
    val saved: Saved<Team>? = null,
) {
  /**
   * Whether nothing is typed or chosen in the form yet, so closing it drops nothing: what lets the
   * team setup be left while the form it opens on is still blank.
   */
  val isBlank: Boolean
    get() = name.isBlank() && description.isBlank() && icon == null

  /** The error to show under [field], or null when it is valid. */
  fun errorFor(field: TeamFormField): TeamFormError? = errors.firstOrNull { it.field == field }

  /**
   * Whether the organizer can still work on the form: nothing is being saved and the team has been
   * neither created nor saved yet, after which the form only waits for the screen to take it away.
   */
  val isEditable: Boolean
    get() = !isSaving && createdTeam == null && saved == null

  /**
   * Whether the form can be submitted, which is while it is still editable: a second tap before
   * leaving the screen cannot create or save the team twice.
   */
  val canSubmit: Boolean
    get() = isEditable
}

/**
 * Holds the team creation form of the event [eventId], validates it and creates the team through
 * [teamRepository].
 *
 * The event itself is never loaded: nothing the form validates depends on it, so the id is all this
 * ViewModel needs and it stays free of [com.swent.shifter.model.event.EventRepository].
 *
 * The form is the one of the designs: a name, an icon and a short description, nothing else. A team
 * is created without a manager and without members, which the organizer assigns afterwards from the
 * team itself; its staffing need is configured on its own later, for the same reason.
 *
 * Given an existing [team], it edits that team instead (#226): the form opens on its values and
 * shows its errors as they appear. What the organizer types is a draft: nothing is written until
 * [save], and [discard] puts the team back as it was (#1078).
 *
 * @param clock source of the current time, used to stamp [Team.createdAt]. Inject a fixed clock in
 *   tests.
 */
class CreateTeamViewModel(
    private val eventId: String,
    private val teamRepository: TeamRepository,
    private val clock: Clock = Clock.systemDefaultZone(),
    team: Team? = null,
) : ViewModel() {

  private val _uiState =
      MutableStateFlow(
          team?.let { CreateTeamUiState(it.name, it.icon, it.description) } ?: CreateTeamUiState()
      )
  val uiState: StateFlow<CreateTeamUiState> = _uiState.asStateFlow()

  /** Becomes true on the first submit, after which errors follow every edit. */
  private var submitAttempted = team != null

  /**
   * The id of the team [createTeam] creates, made once and kept across retries: a creation that
   * failed after the backend stored it, or that is kept on the phone offline, is written again
   * under the same id rather than as a second team (#181).
   */
  private val newTeamId = UUID.randomUUID().toString()

  /**
   * When the team [createTeam] creates was made, stamped at the first attempt and kept across
   * retries with [newTeamId], so a retry rewrites the same team rather than a newer one.
   */
  private var newTeamCreatedAt: Instant? = null

  /**
   * The team edited as last known: what [save] starts from, what [discard] goes back to and what
   * [CreateTeamUiState.hasChanges] compares with. It is the last value this form saved, or the
   * newer one [onTeamChanged] took in. Either may hold local writes the server has not confirmed
   * yet, e.g. offline, since Firestore lists them before it confirms them.
   */
  private var confirmed: Team? = team

  fun onNameChange(name: String) = edit { it.copy(name = name) }

  fun onIconChange(icon: String) = edit { it.copy(icon = icon) }

  fun onDescriptionChange(description: String) = edit { it.copy(description = description) }

  /** Validates the form and, when it is valid, creates the team. Ignored until it can submit. */
  fun createTeam() {
    val form = _uiState.value
    if (!form.canSubmit) return
    submitAttempted = true
    val errors = form.validationErrors()
    if (errors.isNotEmpty()) {
      _uiState.update {
        it.copy(
            errors = errors,
            rejectedSubmissions = it.rejectedSubmissions + 1,
            saveFailure = null,
        )
      }
      return
    }
    // Validation guarantees a non-blank icon has been chosen.
    val team =
        Team(
            id = newTeamId,
            eventId = eventId,
            name = form.name.trim(),
            description = form.description.trim(),
            icon = checkNotNull(form.icon).trim(),
            managerId = null,
            memberIds = emptyList(),
            volunteersNeeded = null,
            createdAt = newTeamCreatedAt ?: clock.instant().also { newTeamCreatedAt = it },
        )
    _uiState.update { it.copy(errors = emptySet(), isSaving = true, saveFailure = null) }
    viewModelScope.launch {
      try {
        val created = teamRepository.createTeam(team)
        _uiState.update { it.copy(isSaving = false, createdTeam = created) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // A refusal of the rules fails the same way again: said without a Retry.
        val failure =
            ActionFailure(Unit, retryable = e !is TeamRepositoryException.PermissionDenied)
        _uiState.update { it.copy(isSaving = false, saveFailure = failure) }
      }
    }
  }

  /**
   * Validates the team edited and writes its changes, or shows every error in its field and writes
   * nothing. Only the fields changed are written, so one another organizer changed meanwhile is not
   * overwritten; a team left as it was is not written at all. The outcome is
   * [CreateTeamUiState.saved] or, with the fields kept for another try,
   * [CreateTeamUiState.saveFailure]. Ignored for a new team, and until the form can be submitted,
   * so a second tap while it runs cannot save twice.
   */
  fun save() {
    val previous = confirmed ?: return
    val form = _uiState.value
    if (!form.canSubmit) return
    val errors = form.validationErrors()
    if (errors.isNotEmpty()) {
      _uiState.update { it.copy(errors = errors) }
      return
    }
    // Validation guarantees a non-blank icon has been chosen.
    val next =
        previous.copy(
            name = form.name.trim(),
            description = form.description.trim(),
            icon = checkNotNull(form.icon).trim(),
        )
    if (next == previous) {
      // Nothing to write, and a failure still held would come back on the next edit of the team.
      _uiState.update { it.copy(saved = Saved(previous, previous.pending), saveFailure = null) }
      return
    }
    _uiState.update { it.copy(isSaving = true, saveFailure = null) }
    viewModelScope.launch { write(previous, next) }
  }

  /**
   * Puts the team edited back as it was, in its fields, its errors and its last failure, and writes
   * nothing. Ignored for a new team, and while a save runs, which cannot be taken back.
   */
  fun discard() {
    val team = confirmed ?: return
    if (!_uiState.value.isEditable) return
    _uiState.value = CreateTeamUiState(team.name, team.icon, team.description)
  }

  /**
   * Takes in [team], the team edited as the backend now holds it, e.g. once it answers after the
   * cache the form opened on, or after another organizer's save. A field still showing the value
   * last confirmed follows it; one the organizer changed keeps their text, which the next save
   * writes. Ignored for a new team, or another one.
   */
  fun onTeamChanged(team: Team) {
    val previous = confirmed ?: return
    if (team.id != previous.id) return
    confirmed = team
    edit { form ->
      form.copy(
          name = if (form.name == previous.name) team.name else form.name,
          icon = if (form.icon == previous.icon) team.icon else form.icon,
          description =
              if (form.description == previous.description) team.description else form.description,
      )
    }
  }

  /**
   * Writes the fields of [next] that differ from [previous], and only them, then makes them the
   * confirmed team. A write kept on the phone offline counts as done, saved but pending. A failed
   * write leaves everything as the organizer left it, for another save, after taking back the
   * fields [onTeamChanged] already took in from the local write the server then refused.
   */
  private suspend fun write(previous: Team, next: Team) {
    try {
      val written =
          teamRepository.updateTeam(
              eventId,
              next.id,
              name = next.name.takeIf { it != previous.name },
              description = next.description.takeIf { it != previous.description },
              icon = next.icon.takeIf { it != previous.icon },
              // The card in full, so a team without one, created before the cards, gets it
              // complete.
              updated = next,
          )
      confirmWritten(previous, next)
      // The fields are trimmed as written, but a field not changed keeps what onTeamChanged took
      // in.
      edit {
        it.copy(
            name = it.name.trim(),
            icon = it.icon?.trim(),
            description = it.description.trim(),
            isSaving = false,
            saveFailure = null,
            saved = Saved(next, written.pending),
        )
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      takeBackRefused(previous, next)
      edit {
        it.copy(isSaving = false, saveFailure = ActionFailure(Unit, retryable = e.mayClear()))
      }
    }
  }

  /**
   * Puts back the fields of [previous] that a refused write changed to those of [next]. Firestore
   * lists a write on the phone before the server answers, so [onTeamChanged] may have made the
   * refused values the confirmed ones; left so, the rollback that follows would overwrite the
   * organizer's draft with the old values, and a retry would find nothing to write. A field another
   * value has replaced since, e.g. another organizer's, is left alone.
   */
  private fun takeBackRefused(previous: Team, next: Team) {
    val latest = confirmed ?: return
    confirmed =
        latest.copy(
            name = if (latest.name == next.name) previous.name else latest.name,
            description =
                if (latest.description == next.description) previous.description
                else latest.description,
            icon = if (latest.icon == next.icon) previous.icon else latest.icon,
        )
  }

  /**
   * Forgets the failed creation or save once the screen has said it, so that it is said only once.
   */
  fun onErrorShown() {
    _uiState.update { it.copy(saveFailure = null) }
  }

  /**
   * Makes the fields [next] changed from [previous] the confirmed ones, on top of the latest team
   * [onTeamChanged] took in while the write ran, so another organizer's newer value of a field not
   * written is not taken back by the next save.
   */
  private fun confirmWritten(previous: Team, next: Team) {
    val latest = confirmed ?: previous
    confirmed =
        latest.copy(
            name = if (next.name != previous.name) next.name else latest.name,
            description =
                if (next.description != previous.description) next.description
                else latest.description,
            icon = if (next.icon != previous.icon) next.icon else latest.icon,
        )
  }

  /** Forgets [CreateTeamUiState.saved] once the screen reacted to it, e.g. by closing the card. */
  fun onSavedHandled() {
    _uiState.update { it.copy(saved = null) }
  }

  /**
   * Marks [CreateTeamUiState.createdTeam] as handled once the screen reacted to it. The team itself
   * is kept, so the form still cannot create it a second time.
   */
  fun onTeamCreatedHandled() {
    _uiState.update { it.copy(createdTeamHandled = true) }
  }

  private fun edit(change: (CreateTeamUiState) -> CreateTeamUiState) {
    _uiState.update { state ->
      val edited = change(state)
      val validated =
          if (submitAttempted) edited.copy(errors = edited.validationErrors()) else edited
      validated.copy(hasChanges = differsFromConfirmed(validated))
    }
  }

  /** Whether [form], trimmed, is not the team edited as last known; false for a new team. */
  private fun differsFromConfirmed(form: CreateTeamUiState): Boolean {
    val team = confirmed ?: return false
    return form.name.trim() != team.name ||
        form.description.trim() != team.description ||
        form.icon?.trim() != team.icon
  }

  companion object {
    /** Longest team name accepted, so it fits on team cards and in lists. */
    const val NAME_MAX_LENGTH = 50

    /** Longest description accepted: the form asks for a short one. */
    const val DESCRIPTION_MAX_LENGTH = 200

    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments.
     */
    fun factory(
        eventId: String,
        teamRepository: TeamRepository,
        clock: Clock = Clock.systemDefaultZone(),
        team: Team? = null,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer { CreateTeamViewModel(eventId, teamRepository, clock, team) }
    }
  }
}

/**
 * Whether trying again can help: a failure of the backend, not a refusal or a team that is gone.
 */
private fun Throwable.mayClear(): Boolean =
    this is TeamRepositoryException.Unavailable || this is TeamRepositoryException.Unknown

/**
 * What is wrong with this form, empty when it is valid: the rules of every team, whether this
 * ViewModel creates it at once or the event creation keeps it until the event is created (#1158).
 * The limits apply to the trimmed texts, so padding cannot push a valid entry over them.
 */
fun CreateTeamUiState.validationErrors(): Set<TeamFormError> = buildSet {
  when {
    name.isBlank() -> add(TeamFormError.NAME_EMPTY)
    name.trim().length > CreateTeamViewModel.NAME_MAX_LENGTH -> add(TeamFormError.NAME_TOO_LONG)
  }
  if (icon.isNullOrBlank()) add(TeamFormError.ICON_MISSING)
  when {
    description.isBlank() -> add(TeamFormError.DESCRIPTION_EMPTY)
    description.trim().length > CreateTeamViewModel.DESCRIPTION_MAX_LENGTH ->
        add(TeamFormError.DESCRIPTION_TOO_LONG)
  }
}
