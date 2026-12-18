// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.ui.team

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.Saved
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * State of the team setup step of the organizer's event creation flow.
 *
 * @property loadFailed whether the last load failed. The teams of an earlier load are kept and stay
 *   listed.
 * @property teams the teams of the event, in the order the backend returns them.
 * @property deletingTeamIds the ids of the teams whose deletion is running.
 * @property fromCache whether [teams] come from the phone's cache, the backend not having answered
 *   yet: an empty list may then only mean that this phone never read them.
 * @property keptApplications the deletions that kept pending applications without a team, oldest
 *   first, until the organizer has seen each (#581).
 */
data class TeamSetupUiState(
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val teams: List<Team> = emptyList(),
    val deletingTeamIds: Set<String> = emptySet(),
    val fromCache: Boolean = false,
    val keptApplications: List<KeptApplications> = emptyList(),
) {
  /** Whether the event is known to have no team: not while a load runs, nor after one failed. */
  val isEmpty: Boolean
    get() = !isLoading && !loadFailed && teams.isEmpty()

  /**
   * Whether no team the backend confirmed is listed, so the event may have none yet: an empty list,
   * or one holding only teams written on this phone ([Team.pending]). Not while a load runs, nor
   * after one failed.
   */
  val mayHaveNoTeam: Boolean
    get() = !isLoading && !loadFailed && teams.all { it.pending }

  /**
   * Whether [teams] tell for sure if the event had teams before this phone added any: the backend
   * answered, or the cache holds a team it confirmed. Teams from the cache that are all
   * [Team.pending] do not, as this phone may never have read the others.
   */
  val knowsIfEventHasTeams: Boolean
    get() = !isLoading && !loadFailed && (!fromCache || !mayHaveNoTeam)
}

/**
 * A deletion that failed, which kept [team].
 *
 * @property needsConnection whether it failed because the backend could not be reached: a deletion
 *   reads the team from the server, so it needs a connection.
 */
data class TeamDeleteFailure(val team: Team, val needsConnection: Boolean)

/**
 * A deletion of the team [teamName] that kept [count] pending applications, now without a team: the
 * organizer still decides them (#581).
 */
data class KeptApplications(val teamName: String, val count: Int)

/**
 * Lists the teams of the event [eventId] while the organizer sets them up.
 *
 * Creating or editing a team belongs to [CreateTeamViewModel]: this ViewModel holds no form, and
 * the only write it makes is [deleteTeam]. The screen hands it each creation through
 * [onTeamCreated].
 *
 * The event itself is never loaded: the teams hang under its id, so that id is all this ViewModel
 * needs and it stays free of [com.swent.shifter.model.event.EventRepository].
 *
 * Opening it gives the teams created before the public cards theirs (#474), through
 * [TeamRepository.ensurePublicCards].
 *
 * The teams are followed rather than read once, so a team saved on this phone but not confirmed by
 * the backend yet ([Team.pending]) is listed at once, and shown confirmed as soon as it is.
 */
class TeamSetupViewModel(
    private val eventId: String,
    private val teamRepository: TeamRepository,
) : ViewModel() {

  private val _uiState = MutableStateFlow(TeamSetupUiState())
  val uiState: StateFlow<TeamSetupUiState> = _uiState.asStateFlow()

  /**
   * The teams this ViewModel deleted, which a load that read them before their deletion would bring
   * back.
   */
  private val deletedTeamIds = mutableSetOf<String>()

  private val _deleteFailures = Channel<TeamDeleteFailure>(Channel.UNLIMITED)

  /**
   * One element per failed deletion, with the team that was kept, for the screen to report once and
   * offer to try again. An event rather than a flag of [uiState].
   */
  val deleteFailures: Flow<TeamDeleteFailure> = _deleteFailures.receiveAsFlow()

  init {
    refresh()
    // Only the organizer sets the teams up, and only they write the cards.
    viewModelScope.launch {
      try {
        teamRepository.ensurePublicCards(eventId)
      } catch (e: TeamRepositoryException) {
        // Nothing here reads the cards, and the next opening tries again.
        Log.w(TAG, "Could not write the public cards of the teams of $eventId", e)
      }
    }
  }

  /** The following of the teams running, which [refresh] stops before it starts another. */
  private var loadJob: Job? = null

  /**
   * Follows the teams of the event again, e.g. after a team was created or they could not be
   * followed. The previous following stops first, so they are never followed twice.
   */
  fun refresh() {
    loadJob?.cancel()
    _uiState.update { it.copy(isLoading = true, loadFailed = false) }
    loadJob = viewModelScope.launch { followTeams() }
  }

  /**
   * Lists the teams each time they change. A failure before they are listed fails the load, for its
   * Retry. A lost connection once they are listed keeps them, from the cache, and follows them
   * again after [TEAMS_RETRY_DELAY_MILLIS], as the Overview does; any other failure fails the load,
   * as following again would fail the same way.
   */
  private suspend fun followTeams() {
    while (true) {
      try {
        teamRepository.observeTeamsByEvent(eventId).collect { synced ->
          val teams = synced.value.filterNot { it.id in deletedTeamIds }
          _uiState.update {
            it.copy(
                isLoading = false,
                loadFailed = false,
                teams = teams,
                fromCache = synced.fromCache,
            )
          }
        }
        return
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (_uiState.value.isLoading || e !is TeamRepositoryException.Unavailable) {
          _uiState.update { it.copy(isLoading = false, loadFailed = true) }
          return
        }
        _uiState.update { it.copy(fromCache = true) }
        delay(TEAMS_RETRY_DELAY_MILLIS)
      }
    }
  }

  /**
   * Takes in the team a [CreateTeamViewModel] has just persisted, [created], then loads the list
   * again.
   *
   * It joins the list right away rather than only once that load answers, so the organizer can move
   * on at once and a load that then fails still leaves it listed, [Team.pending] when it is kept on
   * this phone until the connection is back. A team of another event, or one already listed, only
   * triggers the load.
   */
  fun onTeamCreated(created: Saved<Team>) {
    val team = created.value.copy(pending = created.pending)
    if (team.eventId == eventId && _uiState.value.teams.none { it.id == team.id }) {
      _uiState.update { it.copy(teams = it.teams + team) }
    }
    refresh()
  }

  /**
   * Deletes [team] with everything it owns, then takes it out of the list. A deletion already
   * running for it is not started again.
   *
   * Once started, it runs to its end even if the screen is left, as stopping it between two of its
   * writes would leave the team half deleted. If the connection drops halfway, a write under way
   * waits for it to come back, while the next read from the server fails as needing a connection.
   * When the backend refuses it, or the connection is missing, the team stays listed and is
   * reported through [deleteFailures], saying whether it needs a connection; calling this again
   * completes a deletion stopped halfway.
   *
   * A deletion that kept pending applications without a team adds them to
   * [TeamSetupUiState.keptApplications], for the screen to tell the organizer.
   */
  fun deleteTeam(team: Team) {
    if (team.id in _uiState.value.deletingTeamIds) return
    _uiState.update { it.copy(deletingTeamIds = it.deletingTeamIds + team.id) }
    // Started at once, before navigation can clear this ViewModel, like the saves of
    // CreateTeamViewModel.
    viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
      // How many applications it kept once deleted, otherwise why it failed.
      val outcome =
          withContext(NonCancellable) {
            try {
              Result.success(teamRepository.deleteTeam(eventId, team.id))
            } catch (e: Exception) {
              // A CancellationException included: under NonCancellable it can only come from the
              // deletion itself (a cancelled task, a timeout), which stopped with the team still
              // there, so it is a failure to report with its Retry, not a cancellation to rethrow.
              Result.failure(e)
            }
          }
      val kept = outcome.getOrNull()
      val deleted = kept != null
      if (deleted) deletedTeamIds += team.id
      _uiState.update { state ->
        state.copy(
            teams = if (deleted) state.teams.filterNot { it.id == team.id } else state.teams,
            deletingTeamIds = state.deletingTeamIds - team.id,
            keptApplications =
                if (kept != null && kept > 0)
                    state.keptApplications + KeptApplications(team.name, kept)
                else state.keptApplications,
        )
      }
      outcome.exceptionOrNull()?.let {
        _deleteFailures.trySend(
            TeamDeleteFailure(team, needsConnection = it is TeamRepositoryException.Unavailable)
        )
      }
    }
  }

  /** Forgets the oldest of [TeamSetupUiState.keptApplications], once the organizer has seen it. */
  fun onKeptApplicationsSeen() {
    _uiState.update { it.copy(keptApplications = it.keptApplications.drop(1)) }
  }

  /**
   * Builds the factory of the [CreateTeamViewModel] for one more team of this event. Each team
   * needs a fresh instance: that ViewModel refuses to create a second one.
   */
  fun newTeamFactory(): ViewModelProvider.Factory =
      CreateTeamViewModel.factory(eventId, teamRepository)

  /** Builds the factory of the [CreateTeamViewModel] that edits [team], one of this event's. */
  fun editTeamFactory(team: Team): ViewModelProvider.Factory =
      CreateTeamViewModel.factory(eventId, teamRepository, team = team)

  companion object {
    private const val TAG = "TeamSetupViewModel"

    /** How long the step waits before following the teams again after a lost connection. */
    const val TEAMS_RETRY_DELAY_MILLIS = 10_000L

    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments.
     */
    fun factory(eventId: String, teamRepository: TeamRepository): ViewModelProvider.Factory =
        viewModelFactory {
          initializer { TeamSetupViewModel(eventId, teamRepository) }
        }
  }
}
