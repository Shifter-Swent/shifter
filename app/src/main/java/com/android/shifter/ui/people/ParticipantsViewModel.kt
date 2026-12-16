// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.people

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestRepositoryException
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.network.Connectivity
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.displayNames
import com.swent.shifter.ui.components.ActionFailure
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Why the participants list shows an error, above the list when one was loaded. The screen turns
 * each into a translated message.
 */
enum class ParticipantsError {
  OFFLINE,
  PERMISSION_DENIED,
  UNEXPECTED,
}

/**
 * A move of a volunteer that failed, or that was not tried because the phone is known to be offline
 * (#1107), with what a Retry needs.
 */
data class FailedMove(val userId: String, val teamId: String, val needsConnection: Boolean)

/**
 * A change of a team's manager that failed, or that was not tried because the phone is known to be
 * offline (#1107), with what a Retry needs.
 *
 * @property managerId the manager the change tried to set, or null when it tried to remove one.
 */
data class FailedManagerChange(
    val teamId: String,
    val managerId: String?,
    val needsConnection: Boolean = false,
)

/**
 * A volunteer whose request to join the event was accepted.
 *
 * @property name their display name, or null when their profile is missing or cannot be read, so
 *   the screen shows a placeholder instead.
 * @property isManager whether they manage the team of their [ParticipantGroup].
 */
data class ParticipantItem(val userId: String, val name: String?, val isManager: Boolean)

/**
 * The participants of one team, its manager first, or those of no team when [team] is null.
 *
 * A participant is in no team when their request named none (#1083), or when their team was deleted
 * after they were accepted.
 */
data class ParticipantGroup(val team: Team?, val participants: List<ParticipantItem>)

/**
 * State of the organizer's Participants tab.
 *
 * @property groups one group per team of the event, in the order the repository returns them and
 *   including the teams nobody has joined yet, then the participants of no team when there are any.
 * @property isLoading whether the list is being read, until its first answer. A list already loaded
 *   stays on screen until the answer replaces it.
 * @property hasLoaded whether a load has succeeded: until then, a load shows the spinner instead of
 *   the list, or of the message that there is nobody.
 * @property isUpdating whether a team's manager is being changed, or a volunteer moved.
 * @property managerChangeFailure the last change of manager that failed or needed a connection,
 *   until the screen has said it in its Snackbar. Its Retry is offered only when trying again can
 *   help: not when the change no longer applies, as the volunteer left or the team was deleted, nor
 *   when the organizer may not make it, nor offline. Loading the list does not clear it, so a new
 *   list cannot hide it; a new change of the same team's manager does, as its Retry would undo it.
 * @property moveFailure the last move that failed or needed a connection, until the screen has said
 *   it in its Snackbar. Loading the list does not clear it; a new move of the same volunteer does,
 *   as its Retry would undo it.
 */
data class ParticipantsUiState(
    val groups: List<ParticipantGroup> = emptyList(),
    val isLoading: Boolean = false,
    val hasLoaded: Boolean = false,
    val error: ParticipantsError? = null,
    val isUpdating: Boolean = false,
    val managerChangeFailure: ActionFailure<FailedManagerChange>? = null,
    val moveFailure: ActionFailure<FailedMove>? = null,
)

/**
 * Follows the participants of the event [eventId], grouped by the team they belong to.
 *
 * The participants are the volunteers whose request was accepted. A volunteer belongs to at most
 * one team per event: either among its [Team.memberIds], or as its [Team.managerId], since a
 * manager is promoted from the members and leaves them. Someone appointed manager without an
 * accepted request is not a participant, so they are not listed.
 *
 * It also lets the organizer choose the manager of each team, the only one who sees this list, and
 * move a volunteer to another team. Both run a transaction, which needs the backend, so they are
 * not tried when [connectivity] knows the phone is offline: the screen says at once that they need
 * a connection (#1107).
 */
class ParticipantsViewModel(
    private val eventId: String,
    private val membershipRequestRepository: MembershipRequestRepository,
    private val teamRepository: TeamRepository,
    private val userRepository: UserRepository,
    private val connectivity: Connectivity = Connectivity.UNKNOWN,
) : ViewModel() {

  private val _uiState = MutableStateFlow(ParticipantsUiState())
  val uiState: StateFlow<ParticipantsUiState> = _uiState.asStateFlow()

  /** The following of the participants, if any: [load] replaces it. */
  private var followJob: Job? = null

  /**
   * The names read so far, by user id, null for a user without a public name. A profile that could
   * not be read is left out, so it is read again with the next list. [load] clears them, so Retry
   * or coming back to the tab shows a name changed since.
   */
  private val names = mutableMapOf<String, String?>()

  init {
    load()
  }

  /**
   * Follows the participants and the teams of the event until the ViewModel is cleared (#928): a
   * volunteer accepted, moved or made manager elsewhere shows without reloading. Called again, e.g.
   * by Retry, it follows them from a new read, keeping the list shown until it answers.
   *
   * A failure before the list is shown shows its error. Once it is shown, it stays: a lost
   * connection says so and follows them again after [RETRY_DELAY_MILLIS], as the Overviews do
   * (#809), while any other failure shows its error and stops, as following again would fail the
   * same way.
   */
  fun load() {
    followJob?.cancel()
    names.clear()
    _uiState.update { it.copy(isLoading = true, error = null) }
    followJob = viewModelScope.launch {
      try {
        combine(
                membershipRequestRepository.observeMembershipRequestsByEId(eventId),
                teamRepository.observeTeamsByEvent(eventId),
                ::Pair,
            )
            .retryWhen { cause, _ ->
              val retry = _uiState.value.hasLoaded && cause.isLostConnection()
              if (retry) {
                showError(ParticipantsError.OFFLINE)
                delay(RETRY_DELAY_MILLIS)
              }
              retry
            }
            .collect { (requests, teams) -> show(requests, teams.value) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        showError(errorOf(e))
      }
    }
  }

  /** Shows the accepted [requests] grouped by [teams], with the names of their volunteers. */
  private suspend fun show(requests: List<MembershipRequest>, teams: List<Team>) {
    val participantIds =
        requests.filter { it.status == MembershipRequestStatus.ACCEPTED }.map { it.userId }
    names += userRepository.displayNames(participantIds.filter { it !in names })
    _uiState.update {
      it.copy(
          groups = group(participantIds, teams, names),
          isLoading = false,
          hasLoaded = true,
          error = null,
      )
    }
  }

  /** Shows [error], ending the loading: a list already shown stays below it. */
  private fun showError(error: ParticipantsError) = _uiState.update {
    it.copy(error = error, isLoading = false)
  }

  /**
   * Makes [userId], a member of the team [teamId], its manager. The previous manager, if any, goes
   * back to the members. Ignored while another change runs.
   */
  fun appointManager(teamId: String, userId: String) = changeManager(teamId, userId)

  /**
   * Leaves the team [teamId] without a manager, who goes back to its members. Ignored while another
   * change runs.
   */
  fun removeManager(teamId: String) = changeManager(teamId, null)

  /**
   * Moves [userId], a member of a team or of none, into the team [teamId]. They leave their team
   * and the missions of it they were assigned to. Ignored while another change runs.
   */
  fun moveToTeam(userId: String, teamId: String) {
    if (_uiState.value.isUpdating) return
    // A failed move of the same volunteer is superseded: its Retry would undo this one.
    _uiState.update {
      it.copy(moveFailure = it.moveFailure?.takeUnless { f -> f.target.userId == userId })
    }
    change(
        write = { membershipRequestRepository.moveToTeam(eventId, userId, teamId) },
        onFailure = { e ->
          // A refusal fails the same way again, so it offers no Retry.
          val retryable = e !is MembershipRequestRepositoryException.PermissionDenied
          showMoveFailure(ActionFailure(FailedMove(userId, teamId, false), retryable))
        },
        onOffline = {
          // Trying again cannot help before the connection is back.
          showMoveFailure(ActionFailure(FailedMove(userId, teamId, true), retryable = false))
        },
    )
  }

  /**
   * Writes [managerId] as the manager of the team [teamId], waiting at most
   * [MANAGER_CHANGE_TIMEOUT_MILLIS] for the backend. A failure is reported through
   * [ParticipantsUiState.managerChangeFailure]. The list followed shows the change, as it shows a
   * volunteer who left or a deleted team.
   */
  private fun changeManager(teamId: String, managerId: String?) {
    if (_uiState.value.isUpdating) return
    // A failed change of the same team is superseded: its Retry would undo this one.
    _uiState.update {
      it.copy(
          managerChangeFailure =
              it.managerChangeFailure?.takeUnless { f -> f.target.teamId == teamId }
      )
    }
    change(
        write = {
          withTimeout(MANAGER_CHANGE_TIMEOUT_MILLIS) {
            teamRepository.setManager(eventId, teamId, managerId)
          }
        },
        onFailure = { e ->
          val failure = ActionFailure(FailedManagerChange(teamId, managerId), canRetryAfter(e))
          _uiState.update { it.copy(managerChangeFailure = failure) }
        },
        onOffline = {
          // Trying again cannot help before the connection is back.
          val failed = FailedManagerChange(teamId, managerId, needsConnection = true)
          _uiState.update {
            it.copy(managerChangeFailure = ActionFailure(failed, retryable = false))
          }
        },
    )
  }

  private fun showMoveFailure(failure: ActionFailure<FailedMove>) = _uiState.update {
    it.copy(moveFailure = failure)
  }

  /** Marks the failed move as said, so it is not said again. */
  fun onMoveFailureShown() {
    _uiState.update { it.copy(moveFailure = null) }
  }

  /** Marks the failed change of manager as said, so it is not said again. */
  fun onManagerChangeFailureShown() {
    _uiState.update { it.copy(managerChangeFailure = null) }
  }

  /**
   * Runs [write], or reports its failure with [onFailure]. The list followed shows what was
   * written, as well as a volunteer who left or a team deleted meanwhile; when its following has
   * stopped after a failure, it is followed again, so the change still shows.
   *
   * When the phone is known to be offline, [write] is not tried, as its transaction would only fail
   * after its retries: [onOffline] says so at once instead.
   */
  private fun change(
      write: suspend () -> Unit,
      onFailure: (Exception) -> Unit,
      onOffline: () -> Unit,
  ) {
    if (_uiState.value.isUpdating) return
    if (connectivity.isKnownOffline()) {
      onOffline()
      return
    }
    _uiState.update { it.copy(isUpdating = true) }
    viewModelScope.launch {
      val failure =
          try {
            write()
            null
          } catch (e: TimeoutCancellationException) {
            // Before CancellationException, which it extends: this is not the screen leaving.
            e
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            e
          }
      _uiState.update { it.copy(isUpdating = false) }
      if (followJob?.isActive != true) load()
      failure?.let(onFailure)
    }
  }

  companion object {
    /**
     * How long a change of manager waits for the backend before reporting a failure. Longer than
     * for a plain write, since a transaction retries by itself before giving up.
     */
    const val MANAGER_CHANGE_TIMEOUT_MILLIS = 15_000L

    /** How long a list shown waits before being followed again after a lost connection. */
    const val RETRY_DELAY_MILLIS = 10_000L

    /** Whether this failure of the following only says the connection was lost. */
    private fun Throwable.isLostConnection() =
        this is MembershipRequestRepositoryException.Unavailable ||
            this is TeamRepositoryException.Unavailable

    /** The error the screen shows for a failure of the following. */
    private fun errorOf(e: Exception): ParticipantsError =
        when {
          e.isLostConnection() -> ParticipantsError.OFFLINE
          e is MembershipRequestRepositoryException.PermissionDenied ||
              e is TeamRepositoryException.PermissionDenied -> ParticipantsError.PERMISSION_DENIED
          else -> ParticipantsError.UNEXPECTED
        }

    /** Whether trying the change again can help after [e], per [TeamRepository.setManager]. */
    private fun canRetryAfter(e: Exception): Boolean =
        when (e) {
          is IllegalArgumentException,
          is TeamRepositoryException.NotFound,
          is TeamRepositoryException.PermissionDenied -> false
          else -> true
        }

    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments.
     */
    fun factory(
        eventId: String,
        membershipRequestRepository: MembershipRequestRepository,
        teamRepository: TeamRepository,
        userRepository: UserRepository,
        connectivity: Connectivity,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        ParticipantsViewModel(
            eventId,
            membershipRequestRepository,
            teamRepository,
            userRepository,
            connectivity,
        )
      }
    }

    /**
     * Puts each participant in the first team that has them as its manager or among its members, or
     * in a last group of no team.
     */
    private fun group(
        participantIds: List<String>,
        teams: List<Team>,
        names: Map<String, String?>,
    ): List<ParticipantGroup> {
      val teamOf = participantIds.associateWith { id ->
        teams.firstOrNull { it.managerId == id || id in it.memberIds }
      }
      fun itemsOf(team: Team?) =
          participantIds
              .filter { teamOf[it] == team }
              .map { ParticipantItem(it, names[it], isManager = team?.managerId == it) }
              .sortedByDescending { it.isManager }
      val teamGroups = teams.map { ParticipantGroup(it, itemsOf(it)) }
      val withoutTeam = itemsOf(null)
      return if (withoutTeam.isEmpty()) teamGroups
      else teamGroups + ParticipantGroup(null, withoutTeam)
    }
  }
}
