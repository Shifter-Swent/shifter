// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events.staff

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestRepositoryException
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.shift.ShiftRepository
import com.swent.shifter.model.shift.ShiftSlot
import com.swent.shifter.model.shift.availabilityOf
import com.swent.shifter.ui.event.ShiftPicking
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Why the Change my shifts sheet shows an error. The sheet turns each into a translated message.
 *
 * @property isFinal whether the shifts can no longer change at all, so the sheet offers no save.
 */
enum class ChangeShiftsError(val isFinal: Boolean = false) {
  /** The event, the request or the shifts could not be read, or nobody is signed in. */
  LOAD_FAILED,
  /** The organizer answered the application, or it is gone: its shifts can no longer change. */
  NO_LONGER_PENDING(isFinal = true),
  /** The event has ended: the security rules no longer let a request change. */
  EVENT_ENDED(isFinal = true),
  /** The event has no shifts, so there is nothing to pick. */
  NO_SHIFTS(isFinal = true),
  /** The shifts could not be saved; trying again may work. */
  SAVE_FAILED,
  /** The shifts could not be saved because the backend cannot be reached, typically offline. */
  OFFLINE,
  /** The organizer closed a shift the volunteer picked: it was unticked, and nothing was saved. */
  SHIFT_CLOSED,
}

/**
 * What the Change my shifts sheet shows.
 *
 * @property eventId the event whose shifts are being changed, or null while the sheet is closed.
 * @property event the event, once loaded: its title heads the sheet and its days make the grid.
 * @property shiftPicking the shifts the volunteer can pick and the ones they picked, preset to the
 *   shifts of their request.
 * @property error the failure to show, or null.
 */
data class ChangeShiftsUiState(
    val eventId: String? = null,
    val event: Event? = null,
    val shiftPicking: ShiftPicking = ShiftPicking(),
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val error: ChangeShiftsError? = null,
) {
  /** Whether the sheet is shown. */
  val isOpen: Boolean
    get() = eventId != null

  /** Whether the shifts can be saved: they are loaded, and at least one stays picked. */
  val canSave: Boolean
    get() = event != null && !isSaving && error?.isFinal != true && shiftPicking.picked.isNotEmpty()
}

/**
 * Lets a volunteer change the shifts of a pending application from My Events, in the same week grid
 * as when they applied (#601).
 *
 * The grid offers the shifts that have not started yet, plus the ones the request already holds:
 * those can be let go, but a shift that has started can no longer be picked, as the security rules
 * refuse it.
 *
 * The shifts are read from their public slots (#474), as a candidate sees them, never who chose
 * them; the picks the sheet opens with are the request's `shiftIds`.
 *
 * @param currentUserId returns the signed-in user's id, or null when nobody is signed in.
 * @param now tells the shifts that have started; replaceable in tests.
 */
class ChangeShiftsViewModel(
    private val eventRepository: EventRepository,
    private val membershipRequestRepository: MembershipRequestRepository,
    private val shiftRepository: ShiftRepository,
    private val currentUserId: () -> String?,
    private val now: () -> Instant = Instant::now,
) : ViewModel() {

  private val _uiState = MutableStateFlow(ChangeShiftsUiState())
  val uiState: StateFlow<ChangeShiftsUiState> = _uiState.asStateFlow()

  /** The shifts the request holds, which stay pickable even once they have started. */
  private var requestShiftIds: Set<String> = emptySet()

  private var loadJob: Job? = null

  /**
   * Opens the sheet for [eventId] and loads the event, the volunteer's request and the shifts, the
   * request's ones picked. Ignored while shifts are being saved, so their answer lands on the event
   * it was sent for.
   */
  fun open(eventId: String) {
    if (_uiState.value.isSaving) return
    loadJob?.cancel()
    requestShiftIds = emptySet()
    _uiState.value = ChangeShiftsUiState(eventId = eventId, isLoading = true)
    loadJob = viewModelScope.launch {
      _uiState.value =
          attempt({ load(eventId) }) { e ->
            Log.e(TAG, "Could not load the shifts of $eventId", e)
            ChangeShiftsUiState(eventId = eventId, error = ChangeShiftsError.LOAD_FAILED)
          }
    }
  }

  private suspend fun load(eventId: String): ChangeShiftsUiState {
    val userId = checkNotNull(currentUserId()) { "Changing shifts needs a signed-in user" }
    val event = eventRepository.getEvent(eventId)
    val request = membershipRequestRepository.getMembershipRequest(eventId, userId)
    if (event == null || request?.status != MembershipRequestStatus.PENDING) {
      return ChangeShiftsUiState(eventId = eventId, error = ChangeShiftsError.NO_LONGER_PENDING)
    }
    if (event.hasEnded()) {
      return ChangeShiftsUiState(eventId = eventId, error = ChangeShiftsError.EVENT_ENDED)
    }
    val shifts = shiftRepository.getShiftSlots(eventId)
    if (shifts.isEmpty()) {
      // Offline, shifts never cached come back empty: a request that names some was not read.
      val error =
          if (request.shiftIds.isEmpty()) ChangeShiftsError.NO_SHIFTS
          else ChangeShiftsError.LOAD_FAILED
      return ChangeShiftsUiState(eventId = eventId, error = error)
    }
    requestShiftIds = request.shiftIds.toSet()
    return ChangeShiftsUiState(
        eventId = eventId,
        event = event,
        shiftPicking = pickingOf(shifts, requestShiftIds),
    )
  }

  /**
   * The shifts the volunteer can pick among: those that have not started, and those of their
   * request, with the [picked] ones among them ticked.
   */
  /** Loads the sheet again after it could not be loaded. Ignored while nothing failed to load. */
  fun retry() {
    val state = _uiState.value
    val eventId = state.eventId ?: return
    if (state.event != null || state.error != ChangeShiftsError.LOAD_FAILED) return
    open(eventId)
  }

  private fun pickingOf(shifts: List<ShiftSlot>, picked: Set<String>): ShiftPicking {
    val at = now()
    val offered = shifts.filter { !it.hasStarted(at) || it.shiftId in requestShiftIds }
    return ShiftPicking(
        shifts = offered,
        pickedShiftIds = picked.intersect(offered.map(ShiftSlot::shiftId).toSet()),
        pickableFrom = at,
        eventHasShifts = shifts.isNotEmpty(),
    )
  }

  /**
   * Picks the shift [shiftId], or lets it go when it was picked. Ignored while loading or saving,
   * once the shifts can no longer change, for a shift the grid does not offer, and for one that has
   * started since the sheet opened and is not already the request's.
   */
  fun onShiftPicked(shiftId: String) {
    val state = _uiState.value
    if (state.event == null || state.isSaving || state.error?.isFinal == true) return
    val picking = state.shiftPicking
    val shift = picking.shifts.find { it.shiftId == shiftId } ?: return
    val isPicked = shiftId in picking.pickedShiftIds
    if (!isPicked && shiftId !in requestShiftIds && shift.hasStarted(now())) return
    val picked =
        if (isPicked) picking.pickedShiftIds - shiftId else picking.pickedShiftIds + shiftId
    _uiState.update { it.copy(shiftPicking = picking.copy(pickedShiftIds = picked), error = null) }
  }

  /**
   * Saves the shifts picked, with their slots joined back to back as the availability, and closes
   * the sheet once the backend confirmed it. A failure keeps the sheet open with its message.
   *
   * Nothing is sent once the event has ended, as the backend would refuse it. A newly picked shift
   * that has started since is not sent: it is dropped from the grid instead, and the volunteer
   * saves again with the ones left. A shift the organizer closed meanwhile is unticked, after
   * reading the shifts again.
   */
  fun save() {
    val state = _uiState.value
    val eventId = state.eventId ?: return
    val event = state.event ?: return
    if (!state.canSave) return
    if (event.hasEnded()) return _uiState.update { it.copy(error = ChangeShiftsError.EVENT_ENDED) }
    val at = now()
    if (state.shiftPicking.picked.any { it.shiftId !in requestShiftIds && it.hasStarted(at) }) {
      return dropStartedShifts()
    }
    val userId = currentUserId()
    if (userId == null) return _uiState.update { it.copy(error = ChangeShiftsError.LOAD_FAILED) }
    val picked = state.shiftPicking.picked
    _uiState.update { it.copy(isSaving = true, error = null) }
    viewModelScope.launch {
      attempt({
        membershipRequestRepository.updateShifts(
            eventId,
            userId,
            picked.map(ShiftSlot::shiftId),
            availabilityOf(picked),
        )
        _uiState.value = ChangeShiftsUiState()
      }) { e ->
        if (e is MembershipRequestRepositoryException.ShiftClosed) {
          untickClosedShift(eventId, e.shiftId)
        } else {
          Log.e(TAG, "Could not save the shifts of $eventId", e)
          _uiState.update { it.copy(isSaving = false, error = saveErrorOf(event, userId, e)) }
        }
      }
    }
  }

  /**
   * Why a save failed: the event may have ended, or the organizer may have answered the application
   * since the sheet opened, which the backend refuses like any other failure, and which trying
   * again cannot fix. Otherwise [failure] tells an unreachable backend from another failure.
   */
  private suspend fun saveErrorOf(
      event: Event,
      userId: String,
      failure: Exception,
  ): ChangeShiftsError {
    if (event.hasEnded()) return ChangeShiftsError.EVENT_ENDED
    if (failure is MembershipRequestRepositoryException.Unavailable) {
      return ChangeShiftsError.OFFLINE
    }
    val stillPending =
        attempt({
          membershipRequestRepository.getMembershipRequest(event.id, userId)?.status ==
              MembershipRequestStatus.PENDING
        }) {
          // Unknown: trying again is still worth it.
          true
        }
    return if (stillPending) ChangeShiftsError.SAVE_FAILED else ChangeShiftsError.NO_LONGER_PENDING
  }

  /** Whether this event has ended, so its requests can no longer change. */
  private fun Event.hasEnded(): Boolean = !now().isBefore(endAt)

  /** Takes the shifts picked since the sheet opened that have started out of the grid. */
  private fun dropStartedShifts() {
    _uiState.update {
      val picking = it.shiftPicking
      it.copy(shiftPicking = pickingOf(picking.shifts, picking.pickedShiftIds))
    }
  }

  /**
   * Reads the shifts again after the organizer closed [closedShiftId], so the grid shows the ones
   * still open, the closed one unticked. If they cannot be read, only the closed one is taken out.
   */
  private suspend fun untickClosedShift(eventId: String, closedShiftId: String) {
    val picking = _uiState.value.shiftPicking
    val shifts =
        attempt({ shiftRepository.getShiftSlots(eventId) }) { e ->
          Log.e(TAG, "Could not read the shifts of $eventId again", e)
          picking.shifts
        }
    val open = shifts.filterNot { it.shiftId == closedShiftId }
    _uiState.update {
      it.copy(
          shiftPicking = pickingOf(open, picking.pickedShiftIds - closedShiftId),
          isSaving = false,
          error = ChangeShiftsError.SHIFT_CLOSED,
      )
    }
  }

  /** Closes the sheet without saving. Ignored while saving, so the answer is not lost. */
  fun close() {
    if (_uiState.value.isSaving) return
    loadJob?.cancel()
    requestShiftIds = emptySet()
    _uiState.value = ChangeShiftsUiState()
  }

  /**
   * Runs [block], and [onFailure] with its exception if it fails. A cancellation is never a
   * failure: it is thrown again, so a load stopped by [close] does not show an error.
   */
  private suspend fun <T> attempt(
      block: suspend () -> T,
      onFailure: suspend (Exception) -> T,
  ): T =
      try {
        block()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        onFailure(e)
      }

  companion object {
    private const val TAG = "ChangeShiftsViewModel"

    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments.
     */
    fun factory(
        eventRepository: EventRepository,
        membershipRequestRepository: MembershipRequestRepository,
        shiftRepository: ShiftRepository,
        currentUserId: () -> String?,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        ChangeShiftsViewModel(
            eventRepository,
            membershipRequestRepository,
            shiftRepository,
            currentUserId,
        )
      }
    }
  }
}
