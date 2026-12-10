// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.membership

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestRepositoryException
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.displayNames
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * A request enriched with what its card shows besides the request itself.
 *
 * @property displayName the public profile name of the volunteer.
 * @property shifts the stretches of the shifts the volunteer chose, back-to-back ones joined,
 *   sorted by start: one line each. They are the request's availability, which is written from
 *   these shifts, so the card needs no read of the shifts and shows them offline too. A request
 *   without shifts has none.
 * @property shiftCount how many shifts the volunteer chose, before joining.
 * @property teamName the name of the team the volunteer applied to, or null when it could not be
 *   read: the card then leaves the team out, not the request.
 */
data class MembershipRequestItemUIState(
    val request: MembershipRequest,
    val displayName: String,
    val shifts: List<AvailabilitySlot> = emptyList(),
    val shiftCount: Int = 0,
    val teamName: String? = null,
)

/** A team the requests can be filtered by: its id and its name. */
data class RequestTeam(val id: String, val name: String)

/**
 * State of the organizer's requests list.
 *
 * @property isLoading whether the list is being read. A list already loaded stays on screen until
 *   the answer replaces it.
 * @property hasLoaded whether a load has succeeded: until then, a load shows the spinner instead of
 *   the list, or of the message that there is no request.
 * @property hasEnded whether the event has ended: a request can then only be rejected (#409).
 * @property teams the teams of the event, followed with the requests, to filter them by; empty
 *   until they are read.
 * @property selectedTeamId the team whose requests are shown, or null for all of them.
 */
data class MembershipRequestUIState(
    val requests: List<MembershipRequestItemUIState> = emptyList(),
    val isLoading: Boolean = true,
    val hasLoaded: Boolean = false,
    val processingRequestIds: Set<String> = emptySet(),
    val errorMsg: String? = null,
    val hasEnded: Boolean = false,
    val teams: List<RequestTeam> = emptyList(),
    val selectedTeamId: String? = null,
) {
  private val shown: List<MembershipRequestItemUIState>
    get() = requests.filter { selectedTeamId == null || it.request.teamId == selectedTeamId }

  /** The pending requests of the team picked, to review. */
  val toReview: List<MembershipRequestItemUIState>
    get() = shown.filter { it.request.status == MembershipRequestStatus.PENDING }

  /** The accepted and rejected requests of the team picked. */
  val decided: List<MembershipRequestItemUIState>
    get() = shown.filter { it.request.status != MembershipRequestStatus.PENDING }

  /**
   * Whether the rejection of [item] can be undone: it is rejected, the event has not ended, and its
   * team is still there, as the rules require.
   */
  fun canUndo(item: MembershipRequestItemUIState): Boolean =
      !hasEnded && item.request.status == MembershipRequestStatus.REJECTED && item.teamName != null

  /** How many requests are left to review, of every team: the badge of the Requests tab. */
  val reviewCount: Int
    get() = requests.count { it.request.status == MembershipRequestStatus.PENDING }
}

class MembershipRequestVM(
    private val eventId: String,
    private val membershipRequestRepository: MembershipRequestRepository,
    private val userRepository: UserRepository,
    private val eventRepository: EventRepository,
    private val teamRepository: TeamRepository,
    private val now: () -> Instant = Instant::now,
) : ViewModel() {
  private val _uiState = MutableStateFlow(MembershipRequestUIState(isLoading = false))
  val uiState: StateFlow<MembershipRequestUIState> = _uiState.asStateFlow()

  /** The following of the requests, if any: [loadRequests] replaces it. */
  private var followJob: Job? = null

  /**
   * The names read so far, by user id, null for a user without a public name. A profile that could
   * not be read is left out, so it is read again with the next list. [loadRequests] clears them, so
   * Retry or a pull to refresh shows a name changed since.
   */
  private val names = mutableMapOf<String, String?>()

  init {
    loadRequests()
  }

  /**
   * Follows the requests of the event, with the names of their applicants, until the ViewModel is
   * cleared: a request sent, decided or withdrawn elsewhere shows without reloading. Called again,
   * by Retry or a pull to refresh, it follows them from a new read.
   *
   * A failure before the list is shown shows its error, as does a refusal, which trying again
   * cannot lift. Once the list is shown, it stays after any other failure with [OUTDATED_MESSAGE],
   * and the requests are followed again after [RETRY_DELAY_MILLIS].
   */
  fun loadRequests() {
    followJob?.cancel()
    names.clear()
    _uiState.update { it.copy(isLoading = true, errorMsg = null) }
    followJob = viewModelScope.launch {
      // Alongside the requests, which never wait for the teams.
      launch { followTeams() }
      val hasEnded = hasEnded()
      try {
        membershipRequestRepository
            .observeMembershipRequestsByEId(eventId)
            .retryWhen { cause, _ ->
              val retry =
                  cause is MembershipRequestRepositoryException &&
                      cause !is MembershipRequestRepositoryException.PermissionDenied &&
                      _uiState.value.hasLoaded
              if (retry) {
                _uiState.update { it.copy(isLoading = false, errorMsg = OUTDATED_MESSAGE) }
                delay(RETRY_DELAY_MILLIS)
              }
              retry
            }
            .collect { show(it, hasEnded) }
      } catch (e: MembershipRequestRepositoryException) {
        _uiState.update { it.copy(isLoading = false, errorMsg = e.toMessage()) }
      } finally {
        // A read cancelled from inside, not by a restart, ends the loading.
        if (isActive) _uiState.update { it.copy(isLoading = false) }
      }
    }
  }

  /** Shows [requests] with the names of their applicants, read for those not read yet. */
  private suspend fun show(requests: List<MembershipRequest>, hasEnded: Boolean) {
    names += userRepository.displayNames(requests.map { it.userId }.filter { it !in names })
    // Read once the names are, so teams followed meanwhile still name the requests.
    val teamNames = _uiState.value.teams.associate { it.id to it.name }
    val items = requests.map { request ->
      val chosen = request.shiftIds.distinct()
      MembershipRequestItemUIState(
          request = request,
          displayName = names[request.userId] ?: UNKNOWN_NAME,
          shifts =
              if (chosen.isEmpty()) emptyList() else request.availability.sortedBy { it.startAt },
          shiftCount = chosen.size,
          teamName = teamNames[request.teamId],
      )
    }
    val profileError = if (requests.any { it.userId !in names }) PROFILE_ERROR else null
    _uiState.update {
      it.copy(
          requests = items,
          isLoading = false,
          hasLoaded = true,
          // Keeps the error of a decision, which a new list does not answer.
          errorMsg =
              profileError
                  ?: it.errorMsg?.takeUnless { msg ->
                    msg == OUTDATED_MESSAGE || msg == PROFILE_ERROR
                  },
          hasEnded = hasEnded,
      )
    }
  }

  /**
   * Whether the event has ended, read with the requests. An event that cannot be read is taken as
   * running: the rules still refuse an acceptance after its end.
   */
  private suspend fun hasEnded(): Boolean {
    val event =
        try {
          eventRepository.getEvent(eventId)
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          null
        }
    return event != null && !now().isBefore(event.endAt)
  }

  /**
   * Follows the teams of the event, so a team created or renamed after the load names its requests
   * and joins the filter. Teams that cannot be followed keep the last ones shown, or leave the
   * requests without their team and without a filter, rather than without the requests; they are
   * followed again after [RETRY_DELAY_MILLIS], unless access to them is denied.
   */
  private suspend fun followTeams() {
    teamRepository
        .observeTeamsByEvent(eventId)
        .retryWhen { cause, _ ->
          val retry =
              cause is TeamRepositoryException && cause !is TeamRepositoryException.PermissionDenied
          if (retry) delay(RETRY_DELAY_MILLIS)
          retry
        }
        .catch {
          // Not lifted by following again: the requests stay without their team.
        }
        .collect { teams -> showTeams(teams.value.map { RequestTeam(it.id, it.name) }) }
  }

  /** Offers [teams] to the filter, which shows all of them again if its team is gone. */
  private fun showTeams(teams: List<RequestTeam>) {
    _uiState.update { state ->
      state.copy(
          teams = teams,
          selectedTeamId = state.selectedTeamId?.takeIf { id -> teams.any { it.id == id } },
          requests =
              state.requests.map { item ->
                item.copy(teamName = teams.firstOrNull { it.id == item.request.teamId }?.name)
              },
      )
    }
  }

  /** Shows only the requests of the team [teamId], or of every team when it is null. */
  fun selectTeam(teamId: String?) {
    _uiState.update { it.copy(selectedTeamId = teamId) }
  }

  /** Accepts the request of [userId]. Ignored once the event has ended, which only rejects. */
  fun accept(userId: String) {
    if (_uiState.value.hasEnded) return
    decide(userId, MembershipRequestStatus.ACCEPTED)
  }

  fun reject(userId: String) = decide(userId, MembershipRequestStatus.REJECTED)

  /**
   * Sets the rejected request of [userId] back to review (#200), when
   * [MembershipRequestUIState.canUndo] allows it; ignored otherwise.
   */
  fun undoRejection(userId: String) {
    val state = _uiState.value
    val item = state.requests.firstOrNull { it.request.userId == userId } ?: return
    if (state.canUndo(item)) decide(userId, MembershipRequestStatus.PENDING)
  }

  fun clearError() {
    _uiState.update { it.copy(errorMsg = null) }
  }

  private fun decide(userId: String, status: MembershipRequestStatus) {
    val state = _uiState.value
    val request = state.requests.firstOrNull { it.request.userId == userId }?.request ?: return
    if (request.id in state.processingRequestIds) return
    _uiState.update {
      it.copy(
          processingRequestIds = it.processingRequestIds + request.id,
          errorMsg = it.errorMsg.keptByADecision(),
      )
    }
    // The status the organizer decides on: a request decided meanwhile is refused, not overwritten.
    val seen = request.status
    viewModelScope.launch {
      try {
        write(userId, seen, status)
        showStatus(request.id, status)
      } catch (e: MembershipRequestRepositoryException.Conflict) {
        showStatus(request.id, e.current)
        _uiState.update { it.copy(errorMsg = e.toMessage()) }
      } catch (e: MembershipRequestRepositoryException) {
        _uiState.update { it.copy(errorMsg = e.messageFor(status)) }
      } finally {
        _uiState.update { it.copy(processingRequestIds = it.processingRequestIds - request.id) }
      }
    }
  }

  /**
   * Writes [status] on the request of [userId], decided on as [seen]: pending undoes a rejection.
   */
  private suspend fun write(
      userId: String,
      seen: MembershipRequestStatus,
      status: MembershipRequestStatus,
  ) =
      when (status) {
        MembershipRequestStatus.ACCEPTED ->
            membershipRequestRepository.accept(eventId, userId, seen)
        MembershipRequestStatus.REJECTED ->
            membershipRequestRepository.reject(eventId, userId, seen)
        MembershipRequestStatus.PENDING ->
            membershipRequestRepository.undoRejection(eventId, userId)
      }

  /**
   * Shows [status] for the request [requestId] at once: a decision, written in a transaction, only
   * reaches the listener once the server has committed it, and the listener may have stopped after
   * a failure. So does the status a refused decision found, or each new tap would be refused again.
   */
  private fun showStatus(requestId: String, status: MembershipRequestStatus) {
    _uiState.update { state ->
      state.copy(
          requests =
              state.requests.map {
                if (it.request.id == requestId) {
                  it.copy(request = it.request.copy(status = status))
                } else it
              }
      )
    }
  }

  /**
   * The message a new decision leaves on screen: only [OUTDATED_MESSAGE], since the list is still
   * not followed until the next retry.
   */
  private fun String?.keptByADecision(): String? = takeIf { it == OUTDATED_MESSAGE }

  /**
   * The message of a failure to write [status]: an undo the rules refuse can no longer succeed, as
   * the team or the volunteer's account is gone, or the event has ended; a request that is gone was
   * withdrawn. Otherwise, as for the list.
   */
  private fun MembershipRequestRepositoryException.messageFor(
      status: MembershipRequestStatus
  ): String =
      when {
        this is MembershipRequestRepositoryException.PermissionDenied &&
            status == MembershipRequestStatus.PENDING -> UNDO_DENIED
        this is MembershipRequestRepositoryException.Unknown && cause is NoSuchElementException ->
            WITHDRAWN
        else -> toMessage()
      }

  private fun MembershipRequestRepositoryException.toMessage(): String =
      when (this) {
        is MembershipRequestRepositoryException.PermissionDenied ->
            "You do not have permission to access these requests."
        is MembershipRequestRepositoryException.Unavailable ->
            "The membership service is unavailable. Please try again."
        // The decision taken meanwhile is shown in place of the one refused.
        is MembershipRequestRepositoryException.Conflict ->
            "This request was decided meanwhile. Its current status is shown."
        // A closed shift only refuses applying or changing one's shifts, never a decision.
        is MembershipRequestRepositoryException.Unknown,
        is MembershipRequestRepositoryException.ShiftClosed ->
            "Something went wrong. Please try again."
      }

  companion object {
    /** How long the requests wait before being followed again after a failure. */
    internal const val RETRY_DELAY_MILLIS = 10_000L

    /** Shown with the last list once the requests can no longer be followed. */
    private const val OUTDATED_MESSAGE =
        "The requests could not be updated. They may be out of date."

    private const val UNDO_DENIED = "This rejection can no longer be undone."

    private const val WITHDRAWN = "This request was withdrawn meanwhile."

    private const val PROFILE_ERROR = "Some applicant names could not be loaded. Please try again."

    private const val UNKNOWN_NAME = "Unknown volunteer"

    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments.
     */
    fun factory(
        eventId: String,
        membershipRequestRepository: MembershipRequestRepository,
        userRepository: UserRepository,
        eventRepository: EventRepository,
        teamRepository: TeamRepository,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        MembershipRequestVM(
            eventId,
            membershipRequestRepository,
            userRepository,
            eventRepository,
            teamRepository,
        )
      }
    }
  }
}
