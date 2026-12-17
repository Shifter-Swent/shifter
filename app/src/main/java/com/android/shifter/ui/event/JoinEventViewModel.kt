// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.EventRepositoryException
import com.swent.shifter.model.event.JoinCode
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestRepositoryException
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.shift.ShiftRepository
import com.swent.shifter.model.shift.ShiftRepositoryException
import com.swent.shifter.model.shift.ShiftSlot
import com.swent.shifter.model.shift.availabilityOf
import com.swent.shifter.model.team.TeamChoice
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Why the join screen shows an error. The screen turns each into a translated message. */
enum class JoinEventError {
  UNKNOWN_CODE,
  NOT_SIGNED_IN,
  OFFLINE,
  PERMISSION_DENIED,
  /** Teams were added to the event since it was found without any: the volunteer must pick one. */
  TEAMS_ADDED,
  UNEXPECTED,
}

/**
 * The shifts of the event a volunteer applies to, and the ones they picked: they apply to the
 * shifts they can work, so the organizer only counts on them then.
 *
 * The rules of the picking live here, for applying and for changing the shifts of a pending request
 * alike: only the shifts that have not started are offered, besides the [keptShiftIds]; a shift
 * that has started can be let go but not picked, unless it is kept; and a new pick that has started
 * before the request is sent is dropped instead of sent, as the security rules would refuse it.
 *
 * @property shifts the slots of the open shifts of the event, sorted by start: what a candidate
 *   sees of them (#474), never who chose them. Empty when the event has none: the volunteer then
 *   applies for the whole event, as before shifts existed. While the volunteer picks, only the
 *   shifts that have not started yet, so a running event offers its days to come. Once a request is
 *   sent, all of them, so the request shows its own shifts.
 * @property pickedShiftIds the ids of the [shifts] the volunteer picked. Once a request is sent,
 *   the shifts it holds, the request's `shiftIds`.
 * @property pickableFrom when the picking opened, so the grid starts at that day rather than at a
 *   day of the event already gone; null once a request is sent, which shows the whole event.
 * @property eventHasShifts whether the event has shifts, even if all of them have started: a
 *   volunteer then has none left to pick and cannot apply, rather than applying for the whole
 *   event.
 * @property keptShiftIds the shifts that stay offered and picked even once started: those a pending
 *   request already holds, which the volunteer may keep or let go, as the security rules allow.
 *   Empty when they apply for the first time.
 */
data class ShiftPicking(
    val shifts: List<ShiftSlot> = emptyList(),
    val pickedShiftIds: Set<String> = emptySet(),
    val pickableFrom: Instant? = null,
    val eventHasShifts: Boolean = shifts.isNotEmpty(),
    val keptShiftIds: Set<String> = emptySet(),
) {
  /** The [shifts] picked, sorted by start. */
  val picked: List<ShiftSlot>
    get() = shifts.filter { it.shiftId in pickedShiftIds }

  /** Whether the event has shifts and none is picked yet: the volunteer must pick one to apply. */
  val lacksAPick: Boolean
    get() = eventHasShifts && picked.isEmpty()

  /** Whether the event has shifts but all of them have started, so none is left to pick. */
  val noneLeft: Boolean
    get() = eventHasShifts && shifts.isEmpty()

  /**
   * This picking with [shiftId] picked, or let go when it was picked; null when it cannot change:
   * the shift is not offered, or it has started by [at] and is neither picked nor kept.
   */
  fun toggled(shiftId: String, at: Instant): ShiftPicking? {
    val shift = shifts.find { it.shiftId == shiftId } ?: return null
    if (shiftId in pickedShiftIds) return copy(pickedShiftIds = pickedShiftIds - shiftId)
    if (shiftId !in keptShiftIds && shift.hasStarted(at)) return null
    return copy(pickedShiftIds = pickedShiftIds + shiftId)
  }

  /** Whether a shift picked, not one of the [keptShiftIds], has started by [at]. */
  fun hasNewPickStarted(at: Instant): Boolean = picked.any {
    it.shiftId !in keptShiftIds && it.hasStarted(at)
  }

  /**
   * This picking without the shifts that have started by [at], except the kept ones, as if it had
   * just been opened at [at]. Whether the event has shifts stays as it was.
   */
  fun withoutStarted(at: Instant): ShiftPicking =
      of(shifts, at, pickedShiftIds, keptShiftIds).copy(eventHasShifts = eventHasShifts)

  companion object {
    /**
     * The picking opened at [at] among the [shifts] of an event: those that have not started, and
     * the [kept] ones even once started, with the [picked] ones among them ticked.
     */
    fun of(
        shifts: List<ShiftSlot>,
        at: Instant,
        picked: Set<String> = emptySet(),
        kept: Set<String> = emptySet(),
    ): ShiftPicking {
      val offered = shifts.filter { !it.hasStarted(at) || it.shiftId in kept }
      return ShiftPicking(
          shifts = offered,
          pickedShiftIds = picked.intersect(offered.map(ShiftSlot::shiftId).toSet()),
          pickableFrom = at,
          eventHasShifts = shifts.isNotEmpty(),
          keptShiftIds = kept,
      )
    }
  }
}

/**
 * What the join screen shows: the code being typed, the event it found, its teams and shifts and
 * the ones picked, and where the volunteer's request stands.
 *
 * @property teams the teams of [event] the volunteer can apply to, by name. Empty while no event is
 *   shown, or when the event has no team yet: the volunteer then applies without one (#1083).
 * @property selectedTeamId the team of [event] the volunteer applies to, null until they pick one.
 *   Once a request is sent, the team it was sent to, null when it named none.
 * @property shiftPicking the shifts of [event] and the ones the volunteer picked.
 * @property requestStatus the status of the volunteer's request for the event, null while they have
 *   none. Finding an event they already applied to shows that request, possibly decided.
 * @property requestSentTo the title of the event a request was just sent to, so the screen leaves
 *   for My Events; null otherwise, including for a request found already sent. The screen calls
 *   [JoinEventViewModel.onRequestSentHandled] once it has left.
 */
data class JoinEventUiState(
    val joinCode: String = "",
    val event: Event? = null,
    val teams: List<TeamChoice> = emptyList(),
    val selectedTeamId: String? = null,
    val shiftPicking: ShiftPicking = ShiftPicking(),
    val isLoading: Boolean = false,
    val requestStatus: MembershipRequestStatus? = null,
    val error: JoinEventError? = null,
    val hasEnded: Boolean = false,
    val requestSentTo: String? = null,
) {
  /** Whether [joinCode] is complete and could exist, so the volunteer can look it up. */
  val canFind: Boolean
    get() = JoinCode.isValid(joinCode)

  /** Whether [joinCode] holds a character no code uses, such as `0` or `I`. */
  val hasUnusedCharacter: Boolean
    get() = !joinCode.all(JoinCode::isUsed)

  /**
   * Whether the event has teams and none is picked yet: the volunteer must pick one to apply. Never
   * once a request is sent, as it may name no team while the event has some by now.
   */
  val lacksATeam: Boolean
    get() = requestStatus == null && teams.isNotEmpty() && selectedTeamId == null

  /** Whether the volunteer has picked a team and a shift, each only when the event has some. */
  val canApply: Boolean
    get() = !lacksATeam && !shiftPicking.lacksAPick
}

/**
 * Finds an event by its join code, then sends the signed-in volunteer's request to join it.
 *
 * @param currentUserId returns the signed-in user's id, or null when nobody is signed in.
 * @param shiftRepository where the slots of the event's shifts are read, without who chose them
 *   (#474). An event without shifts is applied to for its whole length, as before shifts existed.
 * @param now the clock stamped on the request, and that tells the shifts already started, which can
 *   no longer be picked; replaceable in tests.
 */
class JoinEventViewModel(
    private val eventRepository: EventRepository,
    private val membershipRequestRepository: MembershipRequestRepository,
    private val teamRepository: TeamRepository,
    private val shiftRepository: ShiftRepository,
    private val currentUserId: () -> String?,
    private val now: () -> Instant = Instant::now,
) : ViewModel() {

  private val _uiState = MutableStateFlow(JoinEventUiState())
  val uiState: StateFlow<JoinEventUiState> = _uiState.asStateFlow()

  /** The last lookup of a code, so that [cancelLookup] can stop it. */
  private var lookup: Job? = null

  /** The following of the status of the request for the event found, if any. */
  private var statusFollowing: Job? = null

  /**
   * Keeps the code typed or pasted so far, upper-cased and cut to [JoinCode.LENGTH], since join
   * codes are upper-case and the screen shows one box per character.
   */
  fun onJoinCodeChange(joinCode: String) = _uiState.update {
    it.copy(joinCode = JoinCode.normalize(joinCode), error = null)
  }

  /**
   * Looks up the event volunteers join with the code typed, once it is valid, its teams and its
   * shifts, with the signed-in volunteer's request for it if they already applied, so they are not
   * offered to apply twice and see the team and the shifts they applied to. The status of that
   * request is then followed, so the organizer's decision shows without looking the code up again
   * (#739).
   */
  fun findEvent() {
    val joinCode = _uiState.value.joinCode
    if (!JoinCode.isValid(joinCode) || _uiState.value.isLoading) return
    statusFollowing?.cancel()
    lookup = launchLoading {
      val event = eventRepository.getEventByJoinCode(joinCode)
      val userId = currentUserId()
      val request =
          if (event == null || userId == null) null
          else membershipRequestRepository.getMembershipRequest(event.id, userId)
      val teams = event?.let { teamChoicesOf(it.id) }
      val shifts = event?.let { shiftRepository.getShiftSlots(it.id) }.orEmpty()
      _uiState.update {
        it.copy(
            event = event,
            teams = teams.orEmpty(),
            // BOTA demo only: a new request for the demo event starts with Stage and its shifts.
            selectedTeamId =
                request?.teamId
                    ?: BotaDemo.STAGE_TEAM_ID.takeIf { id ->
                      event?.id == BotaDemo.EVENT_ID && teams.orEmpty().any { it.id == id }
                    },
            shiftPicking =
                if (request != null) shiftPickingOf(shifts, request)
                else BotaDemo.joinPicking(event?.id, shiftPickingOf(shifts, null)),
            requestStatus = request?.status,
            error = if (event == null) JoinEventError.UNKNOWN_CODE else null,
            hasEnded = event != null && !now().isBefore(event.endAt),
        )
      }
      if (event != null && request != null) followStatus(event.id, request.userId)
    }
  }

  /** The teams of the event [eventId] a volunteer can apply to, by name. */
  private suspend fun teamChoicesOf(eventId: String): List<TeamChoice> =
      teamRepository.getTeamChoices(eventId).sortedBy(TeamChoice::name)

  /**
   * Shows each new status of the request from [userId] for [eventId] until [changeCode]. A request
   * gone meanwhile keeps its last status, as does a failure of the following: only a decision is
   * shown, the team and the shifts stay as they were found.
   */
  private fun followStatus(eventId: String, userId: String) {
    statusFollowing = viewModelScope.launch {
      membershipRequestRepository
          .observeMembershipRequestsByUId(userId)
          .mapNotNull { it.value[eventId]?.status }
          .distinctUntilChanged()
          .catch { e -> Log.w(TAG, "Stopped following the request for $eventId", e) }
          .collect { status -> _uiState.update { it.copy(requestStatus = status) } }
    }
  }

  /**
   * The shifts the volunteer picks among, those that have not started yet, or, once they applied,
   * the ones of the event with those of their [request] picked.
   */
  private fun shiftPickingOf(shifts: List<ShiftSlot>, request: MembershipRequest?): ShiftPicking =
      if (request != null) ShiftPicking(shifts, request.shiftIds.toSet())
      else ShiftPicking.of(shifts, now())

  /**
   * Leaves the event details and goes back to typing a code, keeping the code typed so far. Ignored
   * while a request is being sent, so its result cannot land on the code step.
   *
   * Also drops what was found for a code, or the error it gave: the scan does so to scan again.
   */
  fun changeCode() {
    if (_uiState.value.isLoading) return
    statusFollowing?.cancel()
    _uiState.update {
      it.copy(
          event = null,
          teams = emptyList(),
          selectedTeamId = null,
          shiftPicking = ShiftPicking(),
          requestStatus = null,
          error = null,
          hasEnded = false,
      )
    }
  }

  /**
   * Stops the lookup of the code if it still runs, then drops what was found, as [changeCode] does,
   * keeping the code: the scan does so when the volunteer leaves it without going on to the event,
   * so that a lookup ending after they left shows neither its event nor its error. A request being
   * sent is not stopped.
   */
  fun cancelLookup() {
    val running = lookup
    if (running != null && running.isActive) {
      running.cancel()
      _uiState.update { it.copy(isLoading = false) }
    }
    changeCode()
  }

  /**
   * Picks the team of the loaded event to apply to, replacing any previous pick. A volunteer
   * belongs to at most one team per event, so there is a single choice. Ignored once the request is
   * sent, or while it is being sent, so the team shown always matches the request, and for a team
   * the event does not have.
   */
  fun onTeamSelected(teamId: String) {
    val state = _uiState.value
    if (state.isLoading || state.requestStatus != null || state.hasEnded) return
    if (state.teams.none { it.id == teamId }) return
    _uiState.update { it.copy(selectedTeamId = teamId, error = null) }
  }

  /**
   * Picks the shift [shiftId] of the loaded event, or lets it go when it was picked: a volunteer
   * picks every shift they can work. Ignored, like [onTeamSelected], once the request is sent or
   * while it is being sent, once the event has ended, and for a shift the event does not have. Also
   * ignored for a shift that has started since the event was found, while letting it go still
   * works.
   */
  fun onShiftPicked(shiftId: String) {
    val state = _uiState.value
    if (state.isLoading || state.requestStatus != null || state.hasEnded) return
    val picking = state.shiftPicking.toggled(shiftId, now()) ?: return
    _uiState.update { it.copy(shiftPicking = picking) }
  }

  /**
   * Applies to the selected team of the loaded event, or to none when it has no team, for the
   * shifts picked; does nothing until [JoinEventUiState.canApply]. The request holds the shifts
   * picked, and their slots joined back to back as the volunteer's availability; for an event
   * without shifts, the whole event.
   *
   * A shift picked that has started since is not sent: the shifts that have started are dropped
   * from the picking instead, and the volunteer applies again with the ones left.
   *
   * Without a team, the teams are read again first: the organizer may have added some since the
   * event was found. Nothing is sent then, and the volunteer picks one of them. The rules cannot
   * check it, as they cannot list the teams.
   */
  fun applyToEvent() {
    val state = _uiState.value
    val event = state.event ?: return
    if (!state.canApply || state.isLoading || state.requestStatus != null) return
    // The event may end while the screen is open: it no longer recruits, which the rules enforce
    // too.
    if (!now().isBefore(event.endAt)) return _uiState.update { it.copy(hasEnded = true) }
    val at = now()
    if (state.shiftPicking.hasNewPickStarted(at)) {
      return _uiState.update { it.copy(shiftPicking = it.shiftPicking.withoutStarted(at)) }
    }
    val userId = currentUserId() ?: return showError(JoinEventError.NOT_SIGNED_IN)
    launchLoading {
      if (state.selectedTeamId == null) {
        val added = teamChoicesOf(event.id)
        if (added.isNotEmpty()) {
          _uiState.update { it.copy(teams = added, error = JoinEventError.TEAMS_ADDED) }
          return@launchLoading
        }
      }
      val picked = state.shiftPicking.picked
      val request =
          MembershipRequest(
              userId = userId,
              teamId = state.selectedTeamId,
              availability =
                  if (picked.isEmpty()) listOf(AvailabilitySlot(event.startAt, event.endAt))
                  else availabilityOf(picked),
              shiftIds = picked.map(ShiftSlot::shiftId),
              createdAt = now(),
          )
      val sent = membershipRequestRepository.apply(event.id, request)
      _uiState.update { it.copy(requestStatus = sent.status, requestSentTo = event.title) }
    }
  }

  /**
   * Fills in the [code] read from a QR code and looks its event up, as a typed code would be. A
   * code read while a lookup runs is ignored, so the code shown stays the one of the event found.
   */
  fun onCodeScanned(code: String) {
    if (_uiState.value.isLoading) return
    onJoinCodeChange(code)
    findEvent()
  }

  /** Clears [JoinEventUiState.requestSentTo] once the screen has left for My Events. */
  fun onRequestSentHandled() = _uiState.update { it.copy(requestSentTo = null) }

  /** Runs [block] with the loading flag set, turning failures into an error. */
  private fun launchLoading(block: suspend () -> Unit): Job {
    _uiState.update { it.copy(isLoading = true, error = null) }
    return viewModelScope.launch {
      try {
        block()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        showError(errorOf(e))
      } finally {
        // Once cancelled, the loading flag was already lowered, and another lookup may run by now.
        if (isActive) _uiState.update { it.copy(isLoading = false) }
      }
    }
  }

  private fun showError(error: JoinEventError) = _uiState.update { it.copy(error = error) }

  /** The error the screen shows for [e], a failure of a repository or an unexpected one. */
  private fun errorOf(e: Exception): JoinEventError =
      when (e) {
        is EventRepositoryException.Unavailable,
        is MembershipRequestRepositoryException.Unavailable,
        is TeamRepositoryException.Unavailable,
        is ShiftRepositoryException.Unavailable -> JoinEventError.OFFLINE
        is MembershipRequestRepositoryException.PermissionDenied,
        is TeamRepositoryException.PermissionDenied,
        is ShiftRepositoryException.PermissionDenied -> JoinEventError.PERMISSION_DENIED
        else -> JoinEventError.UNEXPECTED
      }

  companion object {
    private const val TAG = "JoinEventViewModel"

    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments.
     */
    fun factory(
        eventRepository: EventRepository,
        membershipRequestRepository: MembershipRequestRepository,
        teamRepository: TeamRepository,
        shiftRepository: ShiftRepository,
        currentUserId: () -> String?,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        JoinEventViewModel(
            eventRepository,
            membershipRequestRepository,
            teamRepository,
            shiftRepository,
            currentUserId,
        )
      }
    }
  }
}
