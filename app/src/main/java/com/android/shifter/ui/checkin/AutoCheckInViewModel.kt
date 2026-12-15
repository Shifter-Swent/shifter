// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.checkin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.checkin.CheckInEligibility
import com.swent.shifter.model.checkin.CheckInMethod
import com.swent.shifter.model.checkin.CheckInRepository
import com.swent.shifter.model.checkin.CheckInRepositoryException
import com.swent.shifter.model.checkin.checkInEligibility
import com.swent.shifter.model.checkin.checkInWindow
import com.swent.shifter.model.location.LocationProvider
import com.swent.shifter.model.location.LocationStatus
import com.swent.shifter.model.location.MeasuredPosition
import com.swent.shifter.model.mission.AssignedMissions
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionRepository
import com.swent.shifter.model.mission.MissionRepositoryException
import java.time.Duration
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout

/**
 * Why the volunteer is not checked in to one mission yet, as far as the automatic check-in knows.
 * It only tries missions with a place, and only once it has a position: a mission without a place,
 * or the location being off, is for the screen to tell.
 */
enum class NotCheckedIn {
  /** The last position was outside the mission's zone, during its check-in window. */
  OUTSIDE_ZONE,

  /**
   * The last position was too imprecise to tell whether the volunteer is in the mission's zone,
   * during its check-in window: often the case indoors. The next precise one is checked.
   */
  IMPRECISE_POSITION,

  /** The backend refused the check-in: it is not tried again while the mission stays open. */
  REFUSED,

  /** The backend could not be reached in time: the check-in is tried again on the next position. */
  OFFLINE,

  /** The check-in failed for another reason: it is tried again on the next position. */
  UNEXPECTED,

  /**
   * The automatic check-in is paused while the backend cannot be reached ([CheckInPause.OFFLINE]):
   * it checks the volunteer in once it is. Never recorded for a mission: [whyNotCheckedIn] tells it
   * from [AutoCheckInUiState.paused].
   */
  WAITING_FOR_CONNECTION,
}

/**
 * Why the automatic check-in is paused: the missions, the check-ins or the positions could not be
 * followed. It tries again on its own, sooner after the first failure and less often while they
 * last, or at once on [AutoCheckInViewModel.retry].
 */
enum class CheckInPause {
  /** The backend could not be reached: it resumes once the device is back online. */
  OFFLINE,

  /** It failed for another reason, such as a refused read or a position that failed. */
  STOPPED,
}

/** Which mission a check-in is for: mission ids are only unique within their event. */
data class MissionKey(val eventId: String, val missionId: String)

private val Mission.key
  get() = MissionKey(eventId, id)

/**
 * What the automatic check-in shows.
 *
 * @property locationStatus whether positions can be read; the screen asks for the permission or for
 *   the location services when it is not [LocationStatus.GRANTED].
 * @property notCheckedIn why each open mission is not checked in yet, by its [MissionKey]; read it
 *   with [whyNotCheckedIn]. A mission checked in, or no longer open, has no entry.
 * @property paused why the missions could not be followed, or null while they are: no check-in is
 *   tried until they are followed again, which the automatic check-in tries on its own. It stays
 *   through the tries that fail, until the check-in works again: the missions confirmed by the
 *   backend, not only read from the cache, the check-ins of their events read, and a position when
 *   one is needed.
 * @property hasOpenMission whether the user has a mission they can still be checked in to, the only
 *   time positions are read: a screen showing the check-in to someone it may not concern, such as a
 *   manager, shows it only then. It counts the missions of every event, not only the one a screen
 *   shows, including one whose window has not opened yet, as the check-in follows them all. It
 *   keeps its last value through a pause, and is false until the missions are first read.
 */
data class AutoCheckInUiState(
    val locationStatus: LocationStatus = LocationStatus.GRANTED,
    val notCheckedIn: Map<MissionKey, NotCheckedIn> = emptyMap(),
    val paused: CheckInPause? = null,
    val hasOpenMission: Boolean = false,
)

/**
 * Why the volunteer is not checked in to [mission] yet, or null when the automatic check-in knows
 * no reason. Null also covers what it cannot see, for the screen to tell: a mission without a
 * place, the location off or denied, no position yet, or the missions no longer followed for
 * another reason than the connection ([CheckInPause.STOPPED]).
 *
 * While the backend cannot be reached ([CheckInPause.OFFLINE]) and the location is granted, it is
 * [NotCheckedIn.WAITING_FOR_CONNECTION] in place of no reason or of [NotCheckedIn.OFFLINE], which
 * say less; a reason that does not depend on the connection, such as [NotCheckedIn.OUTSIDE_ZONE] or
 * [NotCheckedIn.IMPRECISE_POSITION], stays.
 */
fun AutoCheckInUiState.whyNotCheckedIn(mission: Mission): NotCheckedIn? {
  val reason = notCheckedIn[mission.key]
  val waiting =
      paused == CheckInPause.OFFLINE &&
          locationStatus == LocationStatus.GRANTED &&
          (reason == null || reason == NotCheckedIn.OFFLINE)
  return if (waiting) NotCheckedIn.WAITING_FOR_CONNECTION else reason
}

/**
 * Checks the signed-in volunteer in to their missions as soon as they are eligible, while the
 * screen collects [uiState]: the positions stop with the collection, so it only runs in the
 * foreground.
 *
 * The assigned missions are followed while the screen is open: a mission assigned meanwhile is
 * checked in to like the others, and one unassigned is no longer tried.
 *
 * When the missions, the check-ins or the positions fail, it is [AutoCheckInUiState.paused], then
 * follows them again on its own: [RETRY_DELAY_MILLIS] after the first failure, then twice as long
 * after each failure that follows, up to [MAX_RETRY_DELAY_MILLIS], and [RETRY_DELAY_MILLIS] again
 * once the check-in works again, as [AutoCheckInUiState.paused] says. [retry] tries at once.
 *
 * Each mission is checked in to at most once: a mission the volunteer is already checked in to is
 * skipped, and new positions are ignored for a mission whose check-in is in flight.
 *
 * @param currentUserId returns the signed-in user's id, or null when nobody is signed in.
 * @param eligibility whether a volunteer at the given position can check in to the mission at the
 *   given time, or why not.
 * @param now the clock, replaceable in tests.
 */
class AutoCheckInViewModel(
    private val missionRepository: MissionRepository,
    private val checkInRepository: CheckInRepository,
    private val locationProvider: LocationProvider,
    private val currentUserId: () -> String?,
    private val eligibility: (Mission, Instant, MeasuredPosition) -> CheckInEligibility,
    private val now: () -> Instant = Instant::now,
) : ViewModel() {

  private val _uiState = MutableStateFlow(AutoCheckInUiState(locationProvider.status.value))

  /**
   * Missions tried: in flight, recorded or refused. A mission is forgotten once it leaves the open
   * missions, so that it is tried again if it comes back.
   */
  private val tried = mutableSetOf<MissionKey>()

  // [watch] never emits: it only updates [_uiState], and runs while the screen collects.
  val uiState: StateFlow<AutoCheckInUiState> =
      merge(_uiState, flow<AutoCheckInUiState> { watch() })
          .stateIn(
              viewModelScope,
              SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
              _uiState.value,
          )

  /** Asks [watch] to follow the missions again after they could not be. */
  private val retries = Channel<Unit>(Channel.CONFLATED)

  /** Reads the permission and the location services again, e.g. after the permission dialog. */
  fun refreshLocation() = locationProvider.refreshStatus()

  /**
   * Follows the missions again at once while [AutoCheckInUiState.paused], without waiting for the
   * next try on its own, which then comes [RETRY_DELAY_MILLIS] after a new failure. It also works
   * while the missions are followed again but the check-in does not work yet, e.g. offline with the
   * missions read from the cache: they are followed again from the start. Asked when not paused, it
   * does nothing.
   */
  fun retry() {
    retries.trySend(Unit)
  }

  private suspend fun watch() {
    coroutineScope {
      launch { followLocationStatus() }
      var retryIn = RETRY_DELAY_MILLIS
      while (true) {
        val failure =
            failureOf {
              // The pause stays until the check-in works again, not only until it is tried.
              checkInWhenEligible(
                  onWorkingAgain = {
                    retryIn = RETRY_DELAY_MILLIS
                    _uiState.update { it.copy(paused = null) }
                  }
              )
            } ?: break
        // Retry while still paused: follow again at once, keeping the pause and why.
        if (failure is RetryAsked) {
          retryIn = RETRY_DELAY_MILLIS
          continue
        }
        // Nothing is evaluated any more: the reasons would no longer follow the volunteer.
        _uiState.update { it.copy(notCheckedIn = emptyMap(), paused = pauseOf(failure)) }
        // A retry asked while the missions were followed is not one for this failure.
        retries.tryReceive()
        val askedByUser = waitForRetry(retryIn)
        retryIn =
            if (askedByUser) RETRY_DELAY_MILLIS else minOf(retryIn * 2, MAX_RETRY_DELAY_MILLIS)
      }
    }
  }

  /** Follows whether positions can be read. */
  private suspend fun followLocationStatus() {
    locationProvider.status.collect { status ->
      _uiState.update {
        // Without positions, the last one says nothing about where the volunteer is now.
        val notCheckedIn =
            if (status == LocationStatus.GRANTED) it.notCheckedIn
            else it.notCheckedIn.filterValues { reason -> reason !in REASONS_FROM_POSITION }
        it.copy(locationStatus = status, notCheckedIn = notCheckedIn)
      }
    }
  }

  /** Runs [block], and returns what it failed with, or null once it returns. */
  private suspend fun failureOf(block: suspend () -> Unit): Exception? =
      try {
        block()
        null
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        e
      }

  /**
   * Waits [millis], or less if [retry] is called meanwhile. Returns whether [retry] ended the wait.
   */
  @OptIn(ExperimentalCoroutinesApi::class)
  private suspend fun waitForRetry(millis: Long): Boolean = select {
    retries.onReceive { true }
    onTimeout(millis) { false }
  }

  /** Ends a following that does not work yet, when [retry] is asked during the pause. */
  private class RetryAsked : Exception()

  /** Why the automatic check-in pauses after [failure]. */
  private fun pauseOf(failure: Exception): CheckInPause =
      when (failure) {
        is MissionRepositoryException.Unavailable,
        is CheckInRepositoryException.Unavailable -> CheckInPause.OFFLINE
        else -> CheckInPause.STOPPED
      }

  /**
   * Checks the volunteer in to their open missions as they become eligible, until a failure.
   * [onWorkingAgain] is called once, when [isWorking] first says so.
   */
  @OptIn(ExperimentalCoroutinesApi::class)
  private suspend fun checkInWhenEligible(onWorkingAgain: () -> Unit) = coroutineScope {
    val userId = currentUserId() ?: return@coroutineScope onWorkingAgain()
    val assigned = missionRepository.observeMissionsAssignedTo(userId).stateIn(this)
    val missions = assigned.flatMapLatest { openMissions(it.missions) }.stateIn(this)
    // A refusal is about the assignment it was made for: a mission unassigned then assigned again
    // is tried again.
    launch {
      missions.collect { open ->
        val keys = open.map { it.key }.toSet()
        tried.retainAll(keys)
        _uiState.update {
          it.copy(
              notCheckedIn = it.notCheckedIn.filterKeys { key -> key in keys },
              hasOpenMission = open.isNotEmpty(),
          )
        }
      }
    }
    // Follows the check-ins of the events the missions belong to, including events that appear
    // later.
    val known =
        missions
            .map { open -> open.map { it.eventId }.toSet() }
            .distinctUntilChanged()
            .flatMapLatest { events -> checkInsTo(events, userId) }
            .stateIn(this, SharingStarted.Eagerly, KnownCheckIns())
    val positionCame = MutableStateFlow(false)
    // Until the check-in works again, a Retry asked during the pause follows again from the start.
    val retryDuringPause = launch {
      while (true) {
        retries.receive()
        if (_uiState.value.paused != null) throw RetryAsked()
      }
    }
    launch {
      isWorking(assigned, known, positionCame).first { it }
      retryDuringPause.cancel()
      onWorkingAgain()
    }
    // Positions are only read while there is a mission to check in to. When they stop, null drops
    // the last one, which says nothing about where the volunteer is when a mission comes next.
    val positions: Flow<MeasuredPosition?> =
        missions
            .map { it.isNotEmpty() }
            .distinctUntilChanged()
            .flatMapLatest { any -> if (any) locationProvider.positions() else flowOf(null) }
    // The last position is checked again when the check-ins change, so a position that came before
    // they were known is not lost until the next one.
    combine(positions, known) { position, checkIns -> position to checkIns }
        .collect { (position, checkIns) ->
          if (position == null) return@collect
          positionCame.value = true
          val time = now()
          missions.value
              // Before the check-ins of a mission's event are known, a position could check in to
              // it twice: the mission waits for the next position.
              .filter { it.eventId in checkIns.events }
              .forEach { mission -> evaluate(mission, time, position, checkIns, userId, known) }
        }
  }

  /**
   * Whether the automatic check-in works: the [assigned] missions confirmed by the backend, the
   * [known] check-ins of the events of their open missions read, and, when there is an open mission
   * and the location can give positions, a position that came ([positionCame]). Reading the
   * missions alone is not enough: the check-ins or the positions may still fail, and offline, the
   * missions come from the cache.
   *
   * The open missions are taken from the same snapshot of [assigned] as
   * [AssignedMissions.fromCache], not from the open missions followed elsewhere, which come a
   * moment later: a new mission from the backend would otherwise be judged against the previous
   * list, without it.
   */
  private fun isWorking(
      assigned: Flow<AssignedMissions>,
      known: Flow<KnownCheckIns>,
      positionCame: Flow<Boolean>,
  ): Flow<Boolean> =
      combine(assigned, known, positionCame, locationProvider.status) {
          missions,
          checkIns,
          positioned,
          status ->
        val open = missions.missions.filter { it.isOpen() }
        !missions.fromCache &&
            open.all { it.eventId in checkIns.events } &&
            (open.isEmpty() || positioned || status != LocationStatus.GRANTED)
      }

  /**
   * Checks [mission] against the volunteer's [position] at [time]: checks them in when eligible,
   * recording [time], the moment they were judged so, as when it happened, otherwise records why
   * not. A mission already checked in, or tried, is left alone.
   */
  private fun CoroutineScope.evaluate(
      mission: Mission,
      time: Instant,
      position: MeasuredPosition,
      checkIns: KnownCheckIns,
      userId: String,
      known: StateFlow<KnownCheckIns>,
  ) {
    if (mission.key in checkIns.done) return report(mission, null)
    if (mission.key in tried) return
    val result = eligibility(mission, time, position)
    if (result == CheckInEligibility.Eligible) {
      // A failure of the last try stays until this one answers.
      if (_uiState.value.whyNotCheckedIn(mission) in REASONS_FROM_POSITION) report(mission, null)
      tried += mission.key
      launch { checkIn(mission, userId, known, occurredAt = time) }
    } else {
      val granted = _uiState.value.locationStatus == LocationStatus.GRANTED
      report(mission, if (granted) result.notCheckedInReason else null)
    }
  }

  /**
   * The missions of [assigned] still open to a check-in, filtered again each time one's window
   * ends, so the positions stop with the last window even when the assignments do not change. A
   * mission closed by hand or whose window is over cannot become eligible again; a window not open
   * yet can, so this is not a check that now is in the window.
   */
  private fun openMissions(assigned: List<Mission>): Flow<List<Mission>> = flow {
    while (true) {
      val open = assigned.filter { it.isOpen() }
      emit(open)
      val nextEnd = open.minOfOrNull { it.checkInWindow().endInclusive } ?: break
      // Just past the end, as a mission is still open at the end itself.
      delay(Duration.between(now(), nextEnd).toMillis() + 1)
    }
  }

  /**
   * Whether this mission can still be checked in to: it has a point to check in at, it is not
   * closed, and its window is not over.
   */
  private fun Mission.isOpen(): Boolean =
      !completed && hasPoint && now() <= checkInWindow().endInclusive

  private fun checkInsTo(events: Set<String>, userId: String): Flow<KnownCheckIns> =
      if (events.isEmpty()) flowOf(KnownCheckIns())
      else
          combine(events.map { checkInRepository.observeMyCheckIns(it, userId) }) { lists ->
            val done = lists.flatMap { list -> list.map { MissionKey(it.eventId, it.missionId) } }
            KnownCheckIns(events, done.toSet())
          }

  private suspend fun checkIn(
      mission: Mission,
      userId: String,
      known: StateFlow<KnownCheckIns>,
      occurredAt: Instant,
  ) {
    try {
      // An offline write may never answer (#181): the volunteer must not wait for it forever.
      withTimeout(CHECK_IN_TIMEOUT_MILLIS) {
        checkInRepository.checkIn(
            mission.eventId,
            mission.id,
            userId,
            CheckInMethod.SELF,
            occurredAt,
        )
      }
      report(mission, null)
    } catch (_: CheckInRepositoryException.AlreadyCheckedIn) {
      // Checked in from elsewhere in the meantime: nothing left to do.
      report(mission, null)
    } catch (_: CheckInRepositoryException.NotAllowed) {
      reportFailure(mission, NotCheckedIn.REFUSED, known)
    } catch (_: TimeoutCancellationException) {
      reportFailure(mission, NotCheckedIn.OFFLINE, known)
      tried -= mission.key
    } catch (e: CancellationException) {
      // The screen left before the answer: the next collection tries again, and a write that went
      // through is skipped as checked in.
      tried -= mission.key
      throw e
    } catch (e: Exception) {
      val offline = e is CheckInRepositoryException.Unavailable
      reportFailure(mission, if (offline) NotCheckedIn.OFFLINE else NotCheckedIn.UNEXPECTED, known)
      tried -= mission.key
    }
  }

  /** Records why [mission] is not checked in yet, or that nothing keeps it from it when null. */
  private fun report(mission: Mission, reason: NotCheckedIn?) = _uiState.update {
    it.copy(
        notCheckedIn =
            if (reason == null) it.notCheckedIn - mission.key
            else it.notCheckedIn + (mission.key to reason)
    )
  }

  /**
   * Records why the check-in to [mission] failed, unless the answer came too late to matter: the
   * mission is no longer open, or the volunteer is checked in to it meanwhile (a pending offline
   * write already counts).
   */
  private fun reportFailure(
      mission: Mission,
      reason: NotCheckedIn,
      known: StateFlow<KnownCheckIns>,
  ) {
    if (mission.key in tried && mission.key !in known.value.done) report(mission, reason)
  }

  /** What this result says about the volunteer's position, or null when it says nothing. */
  private val CheckInEligibility.notCheckedInReason: NotCheckedIn?
    get() =
        when ((this as? CheckInEligibility.Ineligible)?.reason) {
          CheckInEligibility.Reason.TOO_FAR -> NotCheckedIn.OUTSIDE_ZONE
          CheckInEligibility.Reason.IMPRECISE_POSITION -> NotCheckedIn.IMPRECISE_POSITION
          else -> null
        }

  /**
   * The volunteer's check-ins to the missions of [events]: [done] lists their missions. A mission
   * of another event is not known to be done or not yet.
   */
  private data class KnownCheckIns(
      val events: Set<String> = emptySet(),
      val done: Set<MissionKey> = emptySet(),
  )

  companion object {
    /** The reasons read from the last position, which says nothing once positions stop. */
    private val REASONS_FROM_POSITION =
        setOf(NotCheckedIn.OUTSIDE_ZONE, NotCheckedIn.IMPRECISE_POSITION)

    /** Keeps the positions coming across a configuration change, not in the background. */
    const val STOP_TIMEOUT_MILLIS = 5_000L

    /** How long a check-in may take before it is reported as offline and tried again. */
    const val CHECK_IN_TIMEOUT_MILLIS = 10_000L

    /**
     * How long after a failure the missions are followed again on their own, and after each failure
     * that follows, doubled up to [MAX_RETRY_DELAY_MILLIS].
     */
    const val RETRY_DELAY_MILLIS = 5_000L

    /** The longest wait between two tries on their own, while the failures last. */
    const val MAX_RETRY_DELAY_MILLIS = 60_000L

    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments. A mission is eligible when [checkInEligibility] says so.
     */
    fun factory(
        missionRepository: MissionRepository,
        checkInRepository: CheckInRepository,
        locationProvider: LocationProvider,
        currentUserId: () -> String?,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        AutoCheckInViewModel(
            missionRepository,
            checkInRepository,
            locationProvider,
            currentUserId,
            ::checkInEligibility,
        )
      }
    }
  }
}
