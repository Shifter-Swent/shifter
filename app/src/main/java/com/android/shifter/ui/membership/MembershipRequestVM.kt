// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.membership

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.R
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestRepositoryException
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.network.Connectivity
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.displayNames
import com.swent.shifter.ui.components.ActionFailure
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
 * @property displayName the public profile name of the volunteer, or null when they have none or it
 *   could not be read: the screen then names them with its "Unknown volunteer".
 * @property shifts the stretches of the shifts the volunteer chose, back-to-back ones joined,
 *   sorted by start: one line each. They are the request's availability, which is written from
 *   these shifts, so the card needs no read of the shifts and shows them offline too. A request
 *   without shifts has none.
 * @property shiftCount how many shifts the volunteer chose, before joining.
 * @property teamName the name of the team the volunteer applied to, or null when it could not be
 *   read, which leaves the team out of the card but not the request, or when the request names no
 *   team (#1083), which the card says.
 */
data class MembershipRequestItemUIState(
    val request: MembershipRequest,
    val displayName: String?,
    val shifts: List<AvailabilitySlot> = emptyList(),
    val shiftCount: Int = 0,
    val teamName: String? = null,
)

/**
 * A rejection just written, which the screen offers to undo at once (#200): where a mistaken tap is
 * noticed, while its card has already moved out of sight into the decided requests.
 *
 * @property userId the volunteer rejected.
 * @property displayName their public name, or null when it could not be read: the screen then names
 *   them as the list does.
 */
data class JustRejected(val userId: String, val displayName: String?)

/** A team the requests can be filtered by: its id and its name. */
data class RequestTeam(val id: String, val name: String)

/** Which requests the list shows: those of every team, of one team, or of no team (#1083). */
sealed interface RequestTeamFilter {
  /** Whether [request] is shown. */
  fun shows(request: MembershipRequest): Boolean

  data object All : RequestTeamFilter {
    override fun shows(request: MembershipRequest) = true
  }

  data class Team(val id: String) : RequestTeamFilter {
    override fun shows(request: MembershipRequest) = request.teamId == id
  }

  data object NoTeam : RequestTeamFilter {
    override fun shows(request: MembershipRequest) = request.hasNoTeam
  }
}

/**
 * Whether the request has no team (#1083): the one rule behind its "No team" label and the "No
 * team" filter.
 */
internal val MembershipRequest.hasNoTeam: Boolean
  get() = teamId == null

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
 * @property teamFilter which requests are shown: of every team, of one, or of no team.
 * @property errorMsg why the list could not be read or followed, shown above it as a string
 *   resource, or null for none.
 * @property decisionFailure the last decision that failed or needed a connection, until the screen
 *   has said it in its Snackbar. A new decision on the same request clears it, as its Retry would
 *   undo that decision.
 * @property justRejected the rejection just written, while the screen offers to undo it; only when
 *   [canUndo] allows the undo, so the offer never fails for a reason known in advance.
 */
data class MembershipRequestUIState(
    val requests: List<MembershipRequestItemUIState> = emptyList(),
    val isLoading: Boolean = true,
    val hasLoaded: Boolean = false,
    val processingRequestIds: Set<String> = emptySet(),
    @StringRes val errorMsg: Int? = null,
    val hasEnded: Boolean = false,
    val teams: List<RequestTeam> = emptyList(),
    val teamFilter: RequestTeamFilter = RequestTeamFilter.All,
    val decisionFailure: ActionFailure<FailedDecision>? = null,
    val justRejected: JustRejected? = null,
) {
  private val shown: List<MembershipRequestItemUIState>
    get() = requests.filter { teamFilter.shows(it.request) }

  /** Whether a request has no team, so the filter offers "No team". */
  val hasRequestsOfNoTeam: Boolean
    get() = requests.anyOfNoTeam()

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

/** Whether one of these requests has no team, which offers and keeps "No team". */
private fun List<MembershipRequestItemUIState>.anyOfNoTeam(): Boolean = any { it.request.hasNoTeam }

/**
 * A decision on the request of [userId] that failed, or that was not tried because the phone is
 * known to be offline (#1107), with what a Retry needs.
 *
 * @property status the decision: [MembershipRequestStatus.ACCEPTED],
 *   [MembershipRequestStatus.REJECTED], or [MembershipRequestStatus.PENDING] for an undone
 *   rejection (#200).
 * @property message why it failed, as a string resource.
 */
data class FailedDecision(
    val userId: String,
    val status: MembershipRequestStatus,
    @StringRes val message: Int,
)

/**
 * Follows the requests to join the event [eventId] for its organizer, who accepts or rejects them.
 *
 * A decision runs a transaction, which needs the backend, so it is not tried when [connectivity]
 * knows the phone is offline: the organizer is told at once that it needs a connection (#1107). A
 * decision that fails is said in the screen's Snackbar, with a Retry when trying again can help.
 */
class MembershipRequestVM(
    private val eventId: String,
    private val membershipRequestRepository: MembershipRequestRepository,
    private val userRepository: UserRepository,
    private val eventRepository: EventRepository,
    private val teamRepository: TeamRepository,
    private val connectivity: Connectivity = Connectivity.UNKNOWN,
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
   * cannot lift. Once the list is shown, it stays after any other failure with
   * [R.string.membership_requests_outdated], and the requests are followed again after
   * [RETRY_DELAY_MILLIS].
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
                _uiState.update {
                  it.copy(isLoading = false, errorMsg = R.string.membership_requests_outdated)
                }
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
          displayName = names[request.userId],
          shifts =
              if (chosen.isEmpty()) emptyList() else request.availability.sortedBy { it.startAt },
          shiftCount = chosen.size,
          teamName = teamNames[request.teamId],
      )
    }
    val profileError =
        if (requests.any { it.userId !in names }) R.string.membership_requests_names_failed
        else null
    _uiState.update {
      it.copy(
          requests = items,
          // "No team" is no longer offered once every request has a team.
          teamFilter =
              it.teamFilter.takeUnless { filter ->
                filter == RequestTeamFilter.NoTeam && !items.anyOfNoTeam()
              } ?: RequestTeamFilter.All,
          isLoading = false,
          hasLoaded = true,
          // A new list answers the notices about the last one.
          errorMsg = profileError,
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
        .collect { teams ->
          showTeams(teams.value.map { RequestTeam(it.id, it.name) }, teams.fromCache)
        }
  }

  /**
   * Offers [teams] to the filter, which shows all of them again if its team is gone. Teams
   * [fromCache] may not list it yet, as after the app was in the background, so they keep it until
   * the backend's answer says whether it is gone (#1140).
   */
  private fun showTeams(teams: List<RequestTeam>, fromCache: Boolean) {
    _uiState.update { state ->
      state.copy(
          teams = teams,
          teamFilter =
              state.teamFilter.takeUnless { filter ->
                filter is RequestTeamFilter.Team && !fromCache && teams.none { it.id == filter.id }
              } ?: RequestTeamFilter.All,
          requests =
              state.requests.map { item ->
                item.copy(teamName = teams.firstOrNull { it.id == item.request.teamId }?.name)
              },
      )
    }
  }

  /**
   * Shows only the requests [filter] picks. "No team" is ignored once every request has a team, as
   * when the last one without went away while the menu was open.
   */
  fun selectTeamFilter(filter: RequestTeamFilter) {
    _uiState.update {
      if (filter == RequestTeamFilter.NoTeam && !it.hasRequestsOfNoTeam) it
      else it.copy(teamFilter = filter)
    }
  }

  /** Accepts the request of [userId]. Ignored once the event has ended, which only rejects. */
  fun accept(userId: String) {
    if (_uiState.value.hasEnded) return
    decide(userId, MembershipRequestStatus.ACCEPTED)
  }

  fun reject(userId: String) = decide(userId, MembershipRequestStatus.REJECTED)

  /** Marks the failed decision as said, so it is not said again. */
  fun onDecisionFailureShown() {
    _uiState.update { it.copy(decisionFailure = null) }
  }

  /**
   * Sets the rejected request of [userId] back to review (#200), when
   * [MembershipRequestUIState.canUndo] allows it; ignored otherwise.
   */
  fun undoRejection(userId: String) {
    val state = _uiState.value
    val item = state.requests.firstOrNull { it.request.userId == userId } ?: return
    if (state.canUndo(item)) decide(userId, MembershipRequestStatus.PENDING)
  }

  /**
   * Clears [MembershipRequestUIState.justRejected] once the screen has shown its offer to undo
   * [shown]: only when it is still that one, so a newer rejection keeps its own offer.
   */
  fun rejectionShown(shown: JustRejected) {
    _uiState.update { if (it.justRejected == shown) it.copy(justRejected = null) else it }
  }

  fun clearError() {
    _uiState.update { it.copy(errorMsg = null) }
  }

  private fun decide(userId: String, status: MembershipRequestStatus) {
    val state = _uiState.value
    val request = state.requests.firstOrNull { it.request.userId == userId }?.request ?: return
    if (request.id in state.processingRequestIds) return
    // A failed decision on the same request is superseded: its Retry would undo this one.
    _uiState.update {
      it.copy(decisionFailure = it.decisionFailure?.takeUnless { f -> f.target.userId == userId })
    }
    if (connectivity.isKnownOffline()) {
      // Trying again cannot help before the connection is back.
      val message =
          if (status == MembershipRequestStatus.PENDING)
              R.string.membership_requests_undo_needs_connection
          else R.string.membership_requests_needs_connection
      val failed = FailedDecision(userId, status, message)
      _uiState.update { it.copy(decisionFailure = ActionFailure(failed, retryable = false)) }
      return
    }
    _uiState.update { it.copy(processingRequestIds = it.processingRequestIds + request.id) }
    // The status the organizer decides on: a request decided meanwhile is refused, not overwritten.
    val seen = request.status
    viewModelScope.launch {
      try {
        write(userId, seen, status)
        showStatus(request.id, status)
        if (status == MembershipRequestStatus.REJECTED) offerToUndo(request.id)
      } catch (e: MembershipRequestRepositoryException) {
        // A conflict shows the decision taken meanwhile in place of the one refused.
        if (e is MembershipRequestRepositoryException.Conflict) showStatus(request.id, e.current)
        val failed = FailedDecision(userId, status, e.messageFor(status))
        _uiState.update { it.copy(decisionFailure = ActionFailure(failed, e.canBeRetried())) }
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

  /** Offers to undo the rejection of [requestId] just written, when it can be undone. */
  private fun offerToUndo(requestId: String) {
    _uiState.update { state ->
      val item = state.requests.firstOrNull { it.request.id == requestId }
      if (item == null || !state.canUndo(item)) state
      else state.copy(justRejected = JustRejected(item.request.userId, item.displayName))
    }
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
   * Whether trying the decision again can help: not after a refusal, which fails the same way
   * again, nor after a conflict, as the list shows the decision taken meanwhile.
   */
  private fun MembershipRequestRepositoryException.canBeRetried(): Boolean =
      this !is MembershipRequestRepositoryException.PermissionDenied &&
          this !is MembershipRequestRepositoryException.Conflict

  /**
   * The message of a failure to write [status]: an undo the rules refuse can no longer succeed, as
   * the team or the volunteer's account is gone, or the event has ended; a request that is gone was
   * withdrawn. Otherwise, as for the list.
   */
  @StringRes
  private fun MembershipRequestRepositoryException.messageFor(
      status: MembershipRequestStatus
  ): Int =
      when {
        this is MembershipRequestRepositoryException.PermissionDenied &&
            status == MembershipRequestStatus.PENDING ->
            R.string.membership_requests_error_undo_denied
        this is MembershipRequestRepositoryException.Unknown && cause is NoSuchElementException ->
            R.string.membership_requests_error_withdrawn
        else -> toMessage()
      }

  /** The message of this failure, as a string resource: never the text of the exception. */
  @StringRes
  private fun MembershipRequestRepositoryException.toMessage(): Int =
      when (this) {
        is MembershipRequestRepositoryException.PermissionDenied ->
            R.string.membership_requests_error_permission
        is MembershipRequestRepositoryException.Unavailable ->
            R.string.membership_requests_error_unavailable
        // The decision taken meanwhile is shown in place of the one refused.
        is MembershipRequestRepositoryException.Conflict ->
            R.string.membership_requests_error_conflict
        // A closed shift only refuses applying or changing one's shifts, never a decision.
        is MembershipRequestRepositoryException.Unknown,
        is MembershipRequestRepositoryException.ShiftClosed ->
            R.string.membership_requests_error_unknown
      }

  companion object {
    /** How long the requests wait before being followed again after a failure. */
    internal const val RETRY_DELAY_MILLIS = 10_000L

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
        connectivity: Connectivity,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        MembershipRequestVM(
            eventId,
            membershipRequestRepository,
            userRepository,
            eventRepository,
            teamRepository,
            connectivity,
        )
      }
    }
  }
}
