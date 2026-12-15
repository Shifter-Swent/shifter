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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
 * @property errors the current validation errors. Empty until the organizer first tries to submit,
 *   so an untouched form is not shown in red; from then on it is kept up to date on every edit.
 * @property saveFailure the last creation failed, for a network or server reason or a refusal of
 *   the rules, which offers no Retry. Kept, with everything typed, until the screen has said it
 *   ([CreateTeamViewModel.onErrorShown]): an edit meanwhile does not take it back, so its Snackbar
 *   stays until it times out. A failed save of a team edited is reported through `onSaveFailed`
 *   instead, as it outlives the card.
 * @property createdTeam the persisted team once creation succeeded, null before. It is
 *   [Saved.pending] when the backend did not confirm it in time, e.g. offline: the team is then
 *   kept on this phone and sent once the connection is back (#181).
 * @property createdTeamHandled whether the screen already reacted to [createdTeam], e.g. by going
 *   back, so it does not react again after a recomposition or configuration change.
 */
data class CreateTeamUiState(
    val name: String = "",
    val icon: String? = null,
    val description: String = "",
    val errors: Set<TeamFormError> = emptySet(),
    val isSaving: Boolean = false,
    val saveFailure: ActionFailure<Unit>? = null,
    val createdTeam: Saved<Team>? = null,
    val createdTeamHandled: Boolean = false,
) {
  /** The error to show under [field], or null when it is valid. */
  fun errorFor(field: TeamFormField): TeamFormError? = errors.firstOrNull { it.field == field }

  /**
   * Whether the organizer can still work on the form: nothing is being saved and the team has not
   * been created yet, after which the form only waits for the screen to take it away.
   */
  val isEditable: Boolean
    get() = !isSaving && createdTeam == null

  /**
   * Whether the form can be submitted, which is while it is still editable: a second tap before
   * leaving the screen cannot create the team twice.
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
 * Given an existing [team], it edits that team instead (#226): the form opens on its values, shows
 * its errors as they appear, and [saveChanges] writes them, with no submit.
 *
 * @param clock source of the current time, used to stamp [Team.createdAt]. Inject a fixed clock in
 *   tests.
 * @param onSaveFailed called once per failed save of the team edited, with the team kept. It
 *   outlives the card the form is shown in, so a refusal that arrives once the edit is closed is
 *   still reported.
 */
class CreateTeamViewModel(
    private val eventId: String,
    private val teamRepository: TeamRepository,
    private val clock: Clock = Clock.systemDefaultZone(),
    team: Team? = null,
    private val onSaveFailed: (Team) -> Unit,
) : ViewModel() {

  private val _uiState =
      MutableStateFlow(
          team?.let { CreateTeamUiState(it.name, it.icon, it.description) } ?: CreateTeamUiState()
      )
  val uiState: StateFlow<CreateTeamUiState> = _uiState.asStateFlow()

  /** Becomes true on the first submit, after which errors follow every edit. */
  private var submitAttempted = team != null

  private val saveMutex = Mutex()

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
   * The team edited as last known, which each save starts from: the last value this form saved, the
   * newer one [onTeamChanged] took in, or the one kept when a save was refused. Any may hold local
   * writes the server has not confirmed yet, e.g. offline, since Firestore lists them before it
   * confirms them.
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
    val errors = validate(form)
    if (errors.isNotEmpty()) {
      _uiState.update { it.copy(errors = errors, saveFailure = null) }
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
   * Saves valid fields independently, keeping the confirmed value of any invalid field. Snapshots
   * are processed in order, so a slow or failed write cannot overwrite a newer confirmed save. Does
   * nothing for a new team; failures are reported once through [onSaveFailed].
   */
  fun saveChanges() {
    if (confirmed == null) return
    // Enter before navigation can clear this ViewModel. Once accepted, the write and any
    // preceding writes must finish even if its destination is removed. This never delays Back;
    // offline, each write waits a bounded time, then counts as done while kept on the phone.
    viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
      withContext(NonCancellable) {
        saveMutex.withLock {
          // Read under the lock, so each save starts from the one confirmed before it, and from
          // the form as it is then: a field the organizer left alone has followed any newer value
          // taken in by onTeamChanged while this save waited, and is not written back older.
          val previous = checkNotNull(confirmed)
          val form = _uiState.value
          val invalidFields = validate(form).map { it.field }.toSet()
          write(previous, mergeValidFields(previous, form, invalidFields))
        }
      }
    }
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
    edit { form ->
      form.copy(
          name = if (form.name == previous.name) team.name else form.name,
          icon = if (form.icon == previous.icon) team.icon else form.icon,
          description =
              if (form.description == previous.description) team.description else form.description,
      )
    }
    confirmed = team
  }

  /**
   * [previous] with the trimmed values of [form], except for the [invalidFields], which keep their
   * confirmed value.
   */
  private fun mergeValidFields(
      previous: Team,
      form: CreateTeamUiState,
      invalidFields: Set<TeamFormField>,
  ): Team =
      previous.copy(
          name = if (TeamFormField.NAME in invalidFields) previous.name else form.name.trim(),
          description =
              if (TeamFormField.DESCRIPTION in invalidFields) previous.description
              else form.description.trim(),
          // A valid icon is a non-blank one.
          icon =
              if (TeamFormField.ICON in invalidFields) previous.icon
              else checkNotNull(form.icon).trim(),
      )

  /**
   * [form] with each field the refused write [next] changed from [previous] back to [previous],
   * while it still shows the refused value. A field changed again since keeps its text, which the
   * next save sends.
   */
  private fun takeBackRefused(form: CreateTeamUiState, previous: Team, next: Team) =
      form.copy(
          name = refusedOr(form.name, previous.name, next.name),
          icon = form.icon?.let { refusedOr(it, previous.icon, next.icon) },
          description = refusedOr(form.description, previous.description, next.description),
      )

  /** [previous] when [shown] is the value [refused] the write changed it to, else [shown]. */
  private fun refusedOr(shown: String, previous: String, refused: String) =
      if (refused != previous && shown.trim() == refused) previous else shown

  /**
   * Writes the fields of [next] that differ from [previous], and only them, so a field another
   * organizer changed meanwhile is not overwritten, and makes [next] the confirmed team. A write
   * kept on the phone offline counts as done, so the next save starts at once rather than behind
   * it: the team's card says it is not synced yet. A failed write keeps [previous], which a field
   * still showing the refused value goes back to, and is reported through [onSaveFailed]: sending
   * the same value again would be refused too, and the card already shows [previous].
   */
  private suspend fun write(previous: Team, next: Team) {
    if (next == previous) return
    try {
      teamRepository.updateTeam(
          eventId,
          next.id,
          name = next.name.takeIf { it != previous.name },
          description = next.description.takeIf { it != previous.description },
          icon = next.icon.takeIf { it != previous.icon },
          // The card in full, so a team without one, created before the cards, gets it complete.
          updated = next,
      )
      confirmed = next
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // Unless a newer value came in meanwhile, e.g. the rollback of this very write.
      if (confirmed == next) confirmed = previous
      edit { form -> takeBackRefused(form, previous, next) }
      onSaveFailed(previous)
    }
  }

  /** Forgets the failed creation once the screen has said it, so that it is said only once. */
  fun onErrorShown() {
    _uiState.update { it.copy(saveFailure = null) }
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
      if (submitAttempted) edited.copy(errors = validate(edited)) else edited
    }
  }

  /** The limits apply to the trimmed texts, so padding cannot push a valid entry over them. */
  private fun validate(form: CreateTeamUiState): Set<TeamFormError> = buildSet {
    when {
      form.name.isBlank() -> add(TeamFormError.NAME_EMPTY)
      form.name.trim().length > NAME_MAX_LENGTH -> add(TeamFormError.NAME_TOO_LONG)
    }
    if (form.icon.isNullOrBlank()) add(TeamFormError.ICON_MISSING)
    when {
      form.description.isBlank() -> add(TeamFormError.DESCRIPTION_EMPTY)
      form.description.trim().length > DESCRIPTION_MAX_LENGTH ->
          add(TeamFormError.DESCRIPTION_TOO_LONG)
    }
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
        onSaveFailed: (Team) -> Unit,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer { CreateTeamViewModel(eventId, teamRepository, clock, team, onSaveFailed) }
    }
  }
}
