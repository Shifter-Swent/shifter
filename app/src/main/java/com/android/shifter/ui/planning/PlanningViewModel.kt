// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.planning

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.Synced
import com.swent.shifter.model.checkin.CheckIn
import com.swent.shifter.model.checkin.CheckInMethod
import com.swent.shifter.model.checkin.CheckInRepository
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionRepository
import com.swent.shifter.model.mission.MissionRepositoryException
import com.swent.shifter.model.sync.SyncScope
import com.swent.shifter.model.sync.SyncTimeRepository
import com.swent.shifter.model.sync.SyncTracker
import com.swent.shifter.model.time.MinuteClock
import com.swent.shifter.model.time.eventDay
import com.swent.shifter.model.time.runsOnEventDay
import com.swent.shifter.ui.components.OFFLINE_NOTICE_GRACE_MILLIS
import com.swent.shifter.ui.components.nowcard.NowState
import com.swent.shifter.ui.components.nowcard.nowStates
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why the Planning shows an error. The screen turns each into a translated message. */
enum class PlanningError {
  OFFLINE,
  UNEXPECTED,
}

/**
 * What the volunteer's Planning shows.
 *
 * @property missions the missions the signed-in user is assigned to in the event, with their
 *   check-in time once they checked in.
 * @property error why the missions could not be loaded, cleared by the next
 *   [PlanningViewModel.load].
 * @property checkInsUnavailable whether the check-ins could not be read, so the statuses shown may
 *   be missing or outdated. Cleared by the next [PlanningViewModel.load].
 * @property missionsOutdated whether the missions stopped being followed after they were shown, so
 *   a change made since may be missing. They are followed again every
 *   [PlanningViewModel.RETRY_DELAY_MILLIS], and the flag is cleared by the next list read.
 * @property offline whether the missions shown came from the phone's cache for more than
 *   [PlanningViewModel.OFFLINE_GRACE_MILLIS], so they may be out of date or incomplete until the
 *   backend answers (#809).
 * @property now what the volunteer should do now, for the now card, from the missions of the
 *   current event day (04:00 to 04:00, as the Planning groups them). Null while it is not known:
 *   before the missions and the check-ins are loaded, after they failed to load, and until the
 *   first tick of the clock once the screen first collects [uiState]. When the screen comes back,
 *   the last state stays until the next tick, which comes at once. A consumer tells loading from
 *   failure with the other fields: null with [isLoading] is still loading; null with [error], or
 *   with [checkInsUnavailable] once loaded, failed and stays null until the next
 *   [PlanningViewModel.load]. With [missionsOutdated], it follows the last missions read.
 * @property eventPeriod when the event starts and ends, so the Planning can offer each of its days,
 *   those without missions included. Null while unknown: the event is still being read, or could
 *   not be, and the Planning falls back on the days of the missions. The missions never wait for
 *   it.
 * @property lastSyncedAt when the event's data was last known to be up to date on this phone, for
 *   the [offline] notice (#1055); null while it never was, or cannot be read.
 */
data class PlanningUiState(
    val missions: List<PlanningMission> = emptyList(),
    val isLoading: Boolean = true,
    val error: PlanningError? = null,
    val checkInsUnavailable: Boolean = false,
    val missionsOutdated: Boolean = false,
    val offline: Boolean = false,
    val now: NowState? = null,
    val eventPeriod: ClosedRange<Instant>? = null,
    val lastSyncedAt: Instant? = null,
)

/**
 * Follows the missions the signed-in user is assigned to in the event [eventId], and their check-in
 * status: a mission completed, rescheduled, assigned or unassigned, or a check-in recorded, while
 * the Planning is open shows without reload, in the list and in the now state.
 *
 * When the missions fail once shown, the last ones stay and are followed again after
 * [RETRY_DELAY_MILLIS]: the ViewModel outlives a tab switch, so it cannot wait for a reload.
 *
 * When the check-ins or the event cannot be read, the missions stay shown without their status or
 * the event's dates, so the volunteer still knows where to be and when.
 *
 * The [now][PlanningUiState.now] state comes from [nowStates], fed with today's missions among the
 * same missions, their check-ins and [clock]. The clock is only followed while [uiState] is
 * collected: the screen must collect it with its lifecycle (`collectAsStateWithLifecycle`), so the
 * timer stops when it is in the background.
 *
 * Each read of the missions is passed to a [SyncTracker], which keeps in [syncTimes] when the
 * event's data was last synced, for [PlanningUiState.lastSyncedAt].
 *
 * @param zone the time zone that decides which missions are today's.
 * @param currentUserId returns the signed-in user's id, or null when nobody is signed in.
 */
class PlanningViewModel(
    private val eventId: String,
    private val missionRepository: MissionRepository,
    private val checkInRepository: CheckInRepository,
    private val eventRepository: EventRepository,
    private val clock: MinuteClock,
    private val syncTimes: SyncTimeRepository,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val currentUserId: () -> String?,
) : ViewModel() {

  private val _uiState = MutableStateFlow(PlanningUiState())
  val uiState: StateFlow<PlanningUiState> = _uiState.asStateFlow()

  /** The load in progress, which follows the missions and their check-ins. */
  private var loading: Job? = null

  /**
   * When each mission's own check-in was written, as estimated while it was seen waiting for the
   * backend ([CheckIn.pending]). Firestore shows every write before the backend confirms it, online
   * too, so it is the confirmation coming [SENT_LATE_AFTER] later that tells a check-in sent once
   * back online. Kept across loads, for as long as the ViewModel lives, and dropped with the
   * check-in, e.g. when the backend refuses it.
   */
  private val checkInsWrittenAt = mutableMapOf<String, Instant>()

  /**
   * What one load gives [nowStates]: its [missions] and the ids of the missions checked in to, each
   * once read. A plain class, so that each load is a new value even with the same missions, and the
   * now state is computed again from it.
   */
  private class NowInputs {
    private val missionsRead = MutableStateFlow<List<Mission>?>(null)
    private val checkInsRead = MutableStateFlow<Set<String>?>(null)

    /** The missions of the event, again each time one changes. */
    val missions: Flow<List<Mission>> = missionsRead.filterNotNull()

    /** The ids of the missions checked in to, once read: an empty set before would mean none. */
    val checkedIn: Flow<Set<String>> = checkInsRead.filterNotNull()

    fun showMissions(missions: List<Mission>) {
      missionsRead.value = missions
    }

    fun showCheckIns(checkIns: List<CheckIn>) {
      checkInsRead.value = checkIns.map { it.missionId }.toSet()
    }
  }

  /** The inputs of the current load, null until it starts. */
  private val nowInputs = MutableStateFlow<NowInputs?>(null)

  init {
    load()
    followNow()
  }

  /** Keeps [PlanningUiState.now] up to date while [uiState] is collected, and only then. */
  @OptIn(ExperimentalCoroutinesApi::class)
  private fun followNow() {
    viewModelScope.launch {
      _uiState.subscriptionCount
          .map { it > 0 }
          .distinctUntilChanged()
          .collectLatest { watched ->
            if (watched) {
              nowInputs
                  .flatMapLatest { inputs ->
                    if (inputs == null) flowOf(null)
                    else
                        nowStates(
                            todaysMissions(inputs.missions),
                            inputs.checkedIn,
                            clock,
                        )
                  }
                  .collect { now -> _uiState.update { it.copy(now = now) } }
            }
          }
    }
  }

  /**
   * The [missions] of the current event day, again each time they or the day change. The days run
   * from 04:00 to 04:00 ([eventDay]), as the Planning groups the missions. A mission running across
   * 04:00 belongs to both days, so a shift running then stays shown.
   *
   * The day follows its own reading of the ticks: on the tick at 04:00, [nowStates] may compute
   * once with the new time and the previous day's missions, and is corrected right after.
   */
  private fun todaysMissions(missions: Flow<List<Mission>>): Flow<List<Mission>> =
      combine(clock.ticks.map { it.eventDay(zone) }.distinctUntilChanged(), missions) { day, all ->
        all.filter { it.isOn(day) }
      }

  private fun Mission.isOn(day: LocalDate): Boolean = runsOnEventDay(day, startAt, endAt, zone)

  /**
   * Follows the missions and their check-ins, again after an error. The Planning shows once both
   * are read, or the check-ins failed; then each change of either shows without reload.
   */
  fun load() {
    // Stops following the previous load, so the missions and check-ins are never followed twice.
    loading?.cancel()
    nowInputs.value = null
    _uiState.update {
      it.copy(
          isLoading = true,
          error = null,
          checkInsUnavailable = false,
          missionsOutdated = false,
          offline = false,
          now = null,
      )
    }
    loading = viewModelScope.launch {
      // Read alongside the missions, which neither depend on it nor wait for it. A failed read
      // keeps the dates of a previous load: they are still the event's.
      launch {
        readEventPeriod()?.let { period -> _uiState.update { it.copy(eventPeriod = period) } }
      }
      val userId = currentUserId()
      val inputs = NowInputs().also { nowInputs.value = it }
      // The last missions read, shown with each list of check-ins once a first list is read.
      lateinit var missions: List<Mission>
      var missionsRead = false
      var checkIns: List<CheckIn>? = null
      var offlineNotice: Job? = null
      try {
        // Nobody signed in only happens while the app is going back to sign-in.
        checkNotNull(userId) { "No signed-in user" }
        val syncTracker = trackSync(userId)
        missionRepository
            .observeMissionsAssignedTo(userId)
            .map { assigned ->
              Synced(assigned.missions.filter { it.eventId == eventId }, assigned.fromCache)
            }
            .retryWhen { cause, _ ->
              // A failure before the first list shows the error screen and its Retry instead.
              val retry = cause is Exception && missionsRead
              if (retry) {
                _uiState.update { it.copy(missionsOutdated = true) }
                delay(RETRY_DELAY_MILLIS)
              }
              retry
            }
            // Before distinctUntilChanged, so the same list read again still clears the notices.
            .onEach { read ->
              _uiState.update { it.copy(missionsOutdated = false) }
              offlineNotice?.cancel()
              offlineNotice = noticeIfCached(read.fromCache)
              // After the notice, so it follows the lists while the time is being saved.
              syncTracker.onRead(read.fromCache)
            }
            .map { it.value }
            .distinctUntilChanged()
            .collect { latest ->
              missions = latest
              inputs.showMissions(latest)
              if (!missionsRead) {
                missionsRead = true
                launch {
                  followCheckIns(userId, inputs) {
                    checkIns = it
                    show(missions, it)
                  }
                }
              } else {
                // Before the check-ins are read, the Planning is still loading.
                checkIns?.let { show(latest, it) }
              }
            }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // Only before the first list: later failures are retried.
        nowInputs.value = null
        val error =
            if (e is MissionRepositoryException.Unavailable) PlanningError.OFFLINE
            else PlanningError.UNEXPECTED
        _uiState.update { it.copy(isLoading = false, error = error) }
      }
    }
  }

  /**
   * Says the missions are offline once they have come from the cache for [OFFLINE_GRACE_MILLIS],
   * and clears it at once when they come from the backend. Online, the cache answers first for a
   * moment on every opening: the notice would flash each time without the delay.
   */
  private fun CoroutineScope.noticeIfCached(fromCache: Boolean): Job? {
    if (!fromCache) {
      _uiState.update { it.copy(offline = false) }
      return null
    }
    return launch {
      delay(OFFLINE_GRACE_MILLIS)
      _uiState.update { it.copy(offline = true) }
    }
  }

  /**
   * A [SyncTracker] of the event's data for [userId], whose time is shown in
   * [PlanningUiState.lastSyncedAt] for as long as this scope runs.
   */
  private fun CoroutineScope.trackSync(userId: String): SyncTracker {
    val tracker = SyncTracker(syncTimes, userId, SyncScope.Event(eventId), clock::now)
    launch { tracker.followLastSynced { at -> _uiState.update { it.copy(lastSyncedAt = at) } } }
    return tracker
  }

  /** When the event starts and ends, or null when it cannot be read. */
  private suspend fun readEventPeriod(): ClosedRange<Instant>? =
      try {
        eventRepository.getEvent(eventId)?.let { it.startAt..it.endAt }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        null
      }

  /**
   * Follows the check-ins of the event, passing each list to [onCheckIns]. When they fail, the
   * statuses already shown stay, if any: a check-in is never taken back. Without any, the missions
   * show without status, and the now state stays unknown rather than calling a checked-in volunteer
   * late.
   */
  private suspend fun followCheckIns(
      userId: String,
      inputs: NowInputs,
      onCheckIns: (List<CheckIn>) -> Unit,
  ) {
    try {
      checkInRepository.observeMyCheckIns(eventId, userId).collect { checkIns ->
        onCheckIns(checkIns)
        inputs.showCheckIns(checkIns)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (_uiState.value.isLoading) onCheckIns(emptyList())
      _uiState.update { it.copy(checkInsUnavailable = true) }
    }
  }

  private fun show(missions: List<Mission>, checkIns: List<CheckIn>) {
    val checkedInAt = checkIns.associate { it.missionId to it.occurredAt }
    checkInsWrittenAt.keys.retainAll(checkedInAt.keys)
    checkIns
        .filter { it.pending && it.method == CheckInMethod.SELF }
        .forEach { checkInsWrittenAt.putIfAbsent(it.missionId, it.checkedInAt) }
    val onceBackOnline =
        checkIns
            .filter { checkIn ->
              val writtenAt = checkInsWrittenAt[checkIn.missionId]
              // A manager may check the volunteer in over their own check-in still waiting: the
              // same document then holds the manager's, which is not the automatic one sent late.
              !checkIn.pending &&
                  checkIn.method == CheckInMethod.SELF &&
                  writtenAt != null &&
                  Duration.between(writtenAt, checkIn.checkedInAt) > SENT_LATE_AFTER
            }
            .map { it.missionId }
    _uiState.update {
      it.copy(
          missions =
              missions.map { mission ->
                PlanningMission(
                    id = mission.id,
                    title = mission.title,
                    startAt = mission.startAt,
                    endAt = mission.endAt,
                    address = mission.location?.address,
                    checkedInAt = checkedInAt[mission.id],
                    description = mission.description,
                    checkedInOnceBackOnline = mission.id in onceBackOnline,
                )
              },
          isLoading = false,
      )
    }
  }

  companion object {
    /** How long the missions wait before being followed again after a failure. */
    const val RETRY_DELAY_MILLIS = 10_000L

    /**
     * How long the missions may come from the phone's cache before the Planning says it is offline:
     * the shared grace of the offline notices.
     */
    const val OFFLINE_GRACE_MILLIS = OFFLINE_NOTICE_GRACE_MILLIS

    /**
     * How much later than its writing the backend must confirm a check-in for it to have waited for
     * the connection: as long as the automatic check-in waits for a write before calling it offline
     * (`AutoCheckInViewModel.CHECK_IN_TIMEOUT_MILLIS`). Online, it is confirmed within a second.
     */
    val SENT_LATE_AFTER: Duration = Duration.ofSeconds(10)

    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments.
     */
    fun factory(
        eventId: String,
        missionRepository: MissionRepository,
        checkInRepository: CheckInRepository,
        eventRepository: EventRepository,
        clock: MinuteClock,
        syncTimes: SyncTimeRepository,
        currentUserId: () -> String?,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        PlanningViewModel(
            eventId,
            missionRepository,
            checkInRepository,
            eventRepository,
            clock,
            syncTimes,
            currentUserId = currentUserId,
        )
      }
    }
  }
}
