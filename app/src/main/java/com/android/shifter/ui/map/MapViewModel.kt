// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.EventRepositoryException
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.location.LiveLocation
import com.swent.shifter.model.location.LiveLocationRepository
import com.swent.shifter.model.location.LiveLocationRepositoryException
import com.swent.shifter.model.location.LocationProvider
import com.swent.shifter.model.location.LocationStatus
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionRepository
import com.swent.shifter.model.mission.isCompleted
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.time.MinuteClock
import com.swent.shifter.model.time.formatTime
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.displayNames
import com.swent.shifter.ui.components.OFFLINE_NOTICE_GRACE_MILLIS
import com.swent.shifter.ui.event.BotaDemo
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why the map shows an error. The screen turns each into a translated message. */
enum class MapError {
  EVENT_NOT_FOUND,
  OFFLINE,
  UNEXPECTED,
}

/**
 * Where a mission of the map stands in time, for the signed-in user. A mission goes from [NEXT] or
 * [UPCOMING] to [LIVE] when it starts, then to [PAST] when it ends; one of the user's [UPCOMING]
 * missions becomes [NEXT] when the one before it starts. The map lists its missions in the order of
 * these phases.
 */
enum class MissionPhase {
  /** Started and not over. */
  LIVE,

  /** The user's next mission: the first one they are assigned to that has not started yet. */
  NEXT,

  /** Not started yet, and not the user's next mission. */
  UPCOMING,

  /** Over: its end has passed, or it was closed by hand. */
  PAST,
}

/**
 * A mission on the map: its marker, where it stands in time, its hours, and the details its
 * expanded card shows (#880).
 *
 * @property startTime when it starts, formatted in the map's time zone.
 * @property endTime when it ends, formatted the same way.
 * @property startAt when it starts, which its card's time bar fills from.
 * @property endAt when it ends.
 * @property isAssigned whether the signed-in user is assigned to it.
 * @property address where it takes place, as written for the volunteers; null when unknown.
 * @property description what it is about; null when it has none.
 * @property assigned how many people are assigned to it.
 * @property volunteersNeeded how many people it needs; 0 when unknown, which hides the staffing.
 * @property teamName the name of its team; null for a General mission or a team not read.
 */
data class MissionPin(
    val marker: MapMarker,
    val phase: MissionPhase,
    val startTime: String,
    val endTime: String,
    val startAt: Instant,
    val endAt: Instant,
    val isAssigned: Boolean,
    val address: String? = null,
    val description: String? = null,
    val assigned: Int = 0,
    val volunteersNeeded: Int = 0,
    val teamName: String? = null,
)

/**
 * What the map screen shows: the event, a marker for each of its missions that has a location, and
 * the mission tapped last.
 *
 * @property markers the markers of the missions, by start time (then end time and id); the map
 *   draws them as [missions].
 * @property center where the camera opens: the venue when it has coordinates, else the first
 *   mission. Null keeps the map's default position.
 * @property selected the marker of the mission tapped last, shown in a card over the map.
 * @property selectedPersonId the person whose dot was tapped last, whose card rises over the map
 *   ([MapViewModel.selectedPerson]). A person and a mission are never selected at once. Forgotten
 *   once the person leaves the map, while it is shown.
 * @property hiddenRoles the roles whose people the user hid with the chips over the map.
 * @property focus where the camera moves once, for a mission opened from elsewhere with
 *   [MapViewModel.openMission]; a tap on a marker already centres it. Cleared by
 *   [MapViewModel.focusShown].
 * @property missions the same missions with their phase, by phase, then by start time. The phases
 *   are computed again each minute while the screen collects the state.
 * @property now the time [missions] were computed at, which the card of the selected mission counts
 *   from.
 * @property zone the time zone the hours of the missions are shown in, by their pins and by the
 *   card of the selected mission alike.
 */
data class MapUiState(
    val center: GeoPosition? = null,
    val markers: List<MapMarker> = emptyList(),
    val selected: MapMarker? = null,
    val selectedPersonId: String? = null,
    val hiddenRoles: Set<PersonRole> = emptySet(),
    val focus: GeoPosition? = null,
    val missions: List<MissionPin> = emptyList(),
    val now: Instant = Instant.EPOCH,
    val zone: ZoneId = ZoneId.systemDefault(),
    val isLoading: Boolean = true,
    val error: MapError? = null,
    // BOTA demo only: whether the user organizes the event, who alone gets the manager view, and
    // whether it is on: the map then shows the Stage team as its manager would see it.
    val isOrganizer: Boolean = false,
    val managerView: Boolean = false,
) {
  /** The mission of [selected], whose card rises over the map; null when none is selected. */
  val selectedMission: MissionPin?
    get() = selected?.let { marker -> missions.firstOrNull { it.marker.id == marker.id } }
}

/**
 * A person of the map's audience who shares their position, as the map shows them.
 *
 * @property role their role in the audience.
 * @property name their display name, or null when it is unknown: the screen shows a generic one.
 * @property minutesAgo how long ago [position] was measured, in whole minutes.
 * @property isStale whether [position] is older than [MapViewModel.STALE_AFTER]: the person may
 *   have moved since, so the screen greys it out.
 * @property teams the names of the teams their position is read in, given on their card: several
 *   for a person in several teams, such as a manager of two, and none when unknown. Sorted, so the
 *   card does not switch from one team to another as each team's position is updated.
 * @property channel where the Contact button of their card reaches them (#887): the channel of a
 *   team of theirs the user may open, the first by name as [teams] lists them, by id among the
 *   teams with no name shown, else the event's admin channel, as [MapAudience.chatTeamIds] tells.
 */
data class MapPerson(
    val userId: String,
    val role: PersonRole,
    val name: String?,
    val position: GeoPosition,
    val minutesAgo: Long,
    val isStale: Boolean,
    val teams: List<String> = emptyList(),
    val channel: ChatChannelId,
)

/**
 * The person whose card is open over the map.
 *
 * @property distanceMeters how far they are from the user, in meters; null while the user's own
 *   position is unknown, so the card never says they are 0 m away.
 */
data class SelectedPerson(val person: MapPerson, val distanceMeters: Double?)

/**
 * A position with the role of its person and the names of the [teams] it is read in: the team of
 * its channel, then every team where the person is read once their positions are merged; and the
 * [channel] where the user reaches them, as [MapPerson.channel].
 */
private data class Sighting(
    val location: LiveLocation,
    val role: PersonRole,
    val teams: List<String>,
    val channel: ChatChannelId,
)

/**
 * The order in which the channels of a person's sightings are chosen to reach them: a team's before
 * the admin one, then by team name, as the card lists them, then by id. A team whose name is not
 * shown, such as on the organizer's map, which reads no name, comes after the named ones.
 */
private val CONTACT_ORDER =
    compareBy<Sighting> { it.channel is ChatChannelId.Admin }
        .thenBy(nullsLast()) { it.teams.firstOrNull() }
        .thenBy { (it.channel as? ChatChannelId.Team)?.teamId }

/**
 * A chip over the map for the people of [role] it follows, which hides or shows them.
 *
 * @property count how many of them share their position, shown or not.
 * @property shown whether their dots are on the map.
 */
data class RoleFilter(val role: PersonRole, val count: Int, val shown: Boolean)

/**
 * The positions read last, with their people's roles and teams, or null after a failure, when the
 * last ones read stay on the map; and whether they cannot be read right now.
 */
private data class LocationsRead(
    val located: List<Sighting>?,
    val unreadable: Boolean = false,
)

/** The [people] the map shows, and whether their positions cannot be read right now. */
private data class PeopleRead(
    val people: List<MapPerson> = emptyList(),
    val unreadable: Boolean = false,
)

/**
 * Loads the event [eventId] and puts its missions on the map. Missions with no location have no
 * place on it and are left out.
 *
 * With [audience], the map only shows the missions of its [MapAudience.missionTeamIds], the General
 * missions and the ones the user is assigned to, even in another team. Without it, or when those
 * teams are null, as on the organizer's map, it shows every mission of the event.
 *
 * With [liveLocations] and [audience], it also follows the people of the user's [MapAudience] who
 * share their position, in [people]: a manager reads their teams' channels, a volunteer each
 * teammate and their manager one position at a time, the organizer every team's channel, with its
 * volunteers and its manager. Without them, it shows nobody.
 *
 * @param currentUserId returns the signed-in user's id, or null when nobody is signed in.
 * @param clock gives, each minute, the phase of each mission and how old a position is; replaceable
 *   in tests.
 * @param zone the time zone the mission hours are shown in, replaceable in tests.
 * @param locationProvider gives the user's position to show on the map, and the [locationStatus]
 *   the screen asks for until it is granted.
 * @param userRepository reads the people's names; without it, every name is unknown.
 */
class MapViewModel(
    private val eventId: String,
    private val eventRepository: EventRepository,
    private val missionRepository: MissionRepository,
    private val currentUserId: () -> String?,
    private val clock: MinuteClock,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val locationProvider: LocationProvider,
    private val liveLocations: LiveLocationRepository? = null,
    private val audience: MapAudienceSource? = null,
    private val userRepository: UserRepository? = null,
) : ViewModel() {

  private val _uiState = MutableStateFlow(MapUiState(zone = zone))
  val uiState: StateFlow<MapUiState> = _uiState.asStateFlow()

  /**
   * Whether the user's position can be read, for the screen to ask for the location until it is
   * [LocationStatus.GRANTED]. Refreshed by [refreshLocation].
   */
  val locationStatus: StateFlow<LocationStatus> = locationProvider.status

  /** The mission [openMission] asked for while its marker was not loaded, opened once it is. */
  private var missionToOpen: String? = null

  /**
   * The missions on the map, by start time, then end time and id, so the repository's order never
   * moves them; each with its marker, as last loaded.
   */
  private var placed: List<Pair<Mission, MapMarker>> = emptyList()

  /** The names of the teams read with the audience when the missions were loaded, by id. */
  private var teamNames: Map<String, String> = emptyMap()

  /**
   * Where the user is, or null when unknown: no access, a failed GPS, or no position yet. Positions
   * only come while the screen collects this, and the last one is forgotten when it stops, so
   * coming back from the background never shows an old position.
   */
  val myPosition: StateFlow<GeoPosition?> =
      locationProvider
          .positionWhileGranted()
          .stateIn(
              viewModelScope,
              SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS, replayExpirationMillis = 0),
              null,
          )

  /**
   * The people of the user's audience who share their position, followed live while the map is on
   * screen, their age refreshed every minute even when no new position arrives. A position older
   * than [HIDDEN_AFTER] is left out, so a person who stopped sharing or left goes from the map on
   * their own, and shows up again with their next position.
   *
   * Only the people of the audience are shown: the rules let a position stay readable for a while
   * after its volunteer left the team. The audience is read again every minute, so a volunteer who
   * joins or leaves, or a team the user starts or stops managing, shows up or goes within a minute.
   * A person whose position is read in several channels is shown once, at their latest position.
   *
   * A channel that cannot be read just has nobody to show, and is tried again every minute: reading
   * only opens with the event, so a map opened early shows the people once it starts.
   * [READABLE_AFTER_END] after the event's end, nothing is followed any more, without waiting for a
   * refusal that may never come. Any other failure keeps the last positions, which keep ageing
   * until they are greyed out, then left out, and is retried every [RETRY_DELAY_MILLIS]: the screen
   * is told through [peopleUnreadable]. Once the map is left, the list is cleared, so coming back
   * never shows old positions.
   */
  val people: StateFlow<List<MapPerson>>

  /**
   * Whether the positions of [people] cannot be read right now, so they may be out of date, or gone
   * from the map once older than [HIDDEN_AFTER], with nobody to say why: offline, they come from
   * the phone's cache, and after any other failure they are being read again. It turns true only
   * after [OFFLINE_GRACE_MILLIS], as the cache answers for a moment on every opening, and false as
   * soon as the positions are read again.
   *
   * Only a map that follows someone says so: a channel that cannot be read and the end of reading
   * after the event are not failures, and a failed load of the event has its own [MapError]. It
   * changes only while [people] is collected, and is false again once the map is left.
   */
  val peopleUnreadable: StateFlow<Boolean>

  init {
    // Read once for both, so the positions and whether they can be read always agree.
    val read =
        peoplePins()
            .shareIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(replayExpirationMillis = 0),
                replay = 1,
            )
    people =
        read
            .map { it.people }
            // A person selected who leaves the map, having stopped sharing or been hidden for
            // their age, is forgotten, so their name does not come back without a tap if they
            // share again.
            .onEach { shown ->
              _uiState.update { state ->
                val selected = state.selectedPersonId
                if (selected == null || shown.any { it.userId == selected }) state
                else state.copy(selectedPersonId = null)
              }
            }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS, replayExpirationMillis = 0),
                emptyList(),
            )
    peopleUnreadable =
        read
            .map { it.unreadable }
            .distinctUntilChanged()
            .transformLatest { unreadable ->
              if (unreadable) delay(OFFLINE_GRACE_MILLIS)
              emit(unreadable)
            }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS, replayExpirationMillis = 0),
                false,
            )
  }

  /** The roles hidden by the chips, read by [shownPeople] and [roleFilters]. */
  private val hiddenRoles = _uiState.map { it.hiddenRoles }.distinctUntilChanged()

  /**
   * BOTA demo only: whether this person is read in the Stage team, whose chat reaches them. The
   * organizer's map knows no team names, so the team is told by the id of its channel.
   */
  private fun ChatChannelId.isStage() =
      this is ChatChannelId.Team && teamId == BotaDemo.STAGE_TEAM_ID

  /** BOTA demo only: whether the manager view is on, read by [shownPeople]. */
  private val managerView = _uiState.map { it.managerView }.distinctUntilChanged()

  /**
   * The [people] whose role is not hidden, the dots the map draws. Stopped as soon as the screen
   * stops collecting it: [people] keeps its own delay before its positions are let go.
   */
  val shownPeople: StateFlow<List<MapPerson>> =
      combine(people, hiddenRoles, managerView) { everyone, hidden, managing ->
            // BOTA demo only: the manager view shows the Stage team's people only.
            everyone.filter { it.role !in hidden && (!managing || it.channel.isStage()) }
          }
          .stateIn(viewModelScope, DERIVED_SHARING, emptyList())

  /**
   * The person of [MapUiState.selectedPersonId] among [shownPeople], with how far they are from
   * [myPosition], for their card. Null when nobody is selected, and as soon as the person leaves
   * the dots drawn: their position is too old, they left the audience, or their role is hidden.
   */
  val selectedPerson: StateFlow<SelectedPerson?> =
      combine(
              shownPeople,
              myPosition,
              _uiState.map { it.selectedPersonId }.distinctUntilChanged(),
          ) { shown, me, selectedId ->
            shown
                .firstOrNull { it.userId == selectedId }
                ?.let { SelectedPerson(it, me?.distanceTo(it.position)) }
          }
          .stateIn(viewModelScope, DERIVED_SHARING, null)

  /**
   * A chip for each role among [people], by [PersonRole] order, with how many share their position,
   * hidden or not. A role nobody of the audience has gets no chip, hidden or not.
   */
  val roleFilters: StateFlow<List<RoleFilter>> =
      combine(people, hiddenRoles) { everyone, hidden ->
            val counts = everyone.groupingBy { it.role }.eachCount()
            PersonRole.entries.mapNotNull { role ->
              counts[role]?.let { RoleFilter(role, it, shown = role !in hidden) }
            }
          }
          .stateIn(viewModelScope, DERIVED_SHARING, emptyList())

  init {
    load()
    followPhases()
  }

  /** Loads the event and its missions, again after an error. */
  fun load() {
    _uiState.update { it.copy(isLoading = true, error = null) }
    viewModelScope.launch {
      try {
        val event = eventRepository.getEvent(eventId)
        if (event == null) {
          _uiState.update { it.copy(error = MapError.EVENT_NOT_FOUND) }
          return@launch
        }
        val userId = currentUserId()
        val shownTo = audienceOf(userId)
        val teamIds = shownTo.missionTeamIds
        teamNames = shownTo.teamNames
        placed =
            missionRepository
                .getMissionsByEvent(eventId)
                .filter { it.isShown(teamIds, userId) }
                .sortedWith(compareBy({ it.startAt }, { it.endAt }, { it.id }))
                .mapNotNull { mission -> mission.toMarker()?.let { mission to it } }
        val markers = placed.map { (_, marker) -> marker }
        val center = event.location.position ?: markers.firstOrNull()?.position
        val opened = missionToOpen?.let { id -> markers.firstOrNull { it.id == id } }
        missionToOpen = null
        _uiState.update {
          it.copy(
                  center = center,
                  markers = markers,
                  isOrganizer = userId != null && event.organizerId == userId,
                  selected = opened,
                  focus = opened?.position,
              )
              .withPhasesAt(clock.now())
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: EventRepositoryException.Unavailable) {
        _uiState.update { it.copy(error = MapError.OFFLINE) }
      } catch (e: TeamRepositoryException.Unavailable) {
        _uiState.update { it.copy(error = MapError.OFFLINE) }
      } catch (e: Exception) {
        _uiState.update { it.copy(error = MapError.UNEXPECTED) }
      } finally {
        _uiState.update { it.copy(isLoading = false) }
      }
    }
  }

  /**
   * The [audience] of [userId], whose [MapAudience.missionTeamIds] are the teams whose missions the
   * map shows, null to show them all, as without an audience. A map with an audience and nobody
   * signed in shows no team's missions.
   */
  private suspend fun audienceOf(userId: String?): MapAudience {
    val source = audience ?: return MapAudience()
    if (userId == null) return MapAudience(missionTeamIds = emptySet())
    return source.missionAudience(eventId, userId)
  }

  /**
   * Whether the map shows this mission to [userId], who sees the missions of [teamIds] (all of them
   * when null), the General ones and the ones they are assigned to.
   */
  private fun Mission.isShown(teamIds: Set<String>?, userId: String?): Boolean =
      teamIds == null || teamId == null || teamId in teamIds || userId in assigneeIds

  /**
   * Computes the phases of the missions again each minute while [uiState] is collected, and only
   * then, so the clock's timer stops with the screen.
   */
  private fun followPhases() {
    viewModelScope.launch {
      _uiState.subscriptionCount
          .map { it > 0 }
          .distinctUntilChanged()
          .collectLatest { watched ->
            if (watched) {
              clock.ticks.collect { now -> _uiState.update { it.withPhasesAt(now) } }
            }
          }
    }
  }

  /** This state with the phases of its missions at [now], and the time they were computed at. */
  private fun MapUiState.withPhasesAt(now: Instant) =
      copy(missions = pinsAt(now, managerView), now = now)

  /**
   * BOTA demo only: turns the manager view on or off, for the organizer. On, the map shows only the
   * Stage team's missions and people, as its manager would see them.
   */
  fun toggleManagerView() = _uiState.update {
    if (!it.isOrganizer) it
    else
        it.copy(managerView = !it.managerView, selected = null, selectedPersonId = null)
            .withPhasesAt(it.now)
  }

  /**
   * The missions on the map with their phase at [now], by phase, then by start time. The user's
   * next mission is their first one not started nor closed yet, even while they are doing another.
   */
  private fun pinsAt(now: Instant, managerView: Boolean = false): List<MissionPin> {
    val userId = currentUserId()
    val next = placed.firstOrNull { (mission, _) ->
      userId in mission.assigneeIds && !mission.completed && mission.startAt > now
    }
    return placed
        // BOTA demo only: the manager view shows the Stage team's missions only.
        .filter { (mission, _) -> !managerView || mission.teamId == BotaDemo.STAGE_TEAM_ID }
        .map { (mission, marker) ->
          val phase =
              when {
                isCompleted(mission.completed, mission.endAt, now) -> MissionPhase.PAST
                mission.startAt <= now -> MissionPhase.LIVE
                mission.id == next?.first?.id -> MissionPhase.NEXT
                else -> MissionPhase.UPCOMING
              }
          MissionPin(
              marker = marker,
              phase = phase,
              startTime = mission.startAt.formatTime(zone),
              endTime = mission.endAt.formatTime(zone),
              startAt = mission.startAt,
              endAt = mission.endAt,
              isAssigned = userId in mission.assigneeIds,
              address = mission.location?.address,
              description = mission.description.trim().ifEmpty { null },
              assigned = mission.assigneeIds.size,
              volunteersNeeded = mission.volunteersNeeded,
              teamName = mission.teamId?.let { teamNames[it] },
          )
        }
        // A stable sort: within a phase, the missions stay by start time.
        .sortedBy { it.phase }
  }

  /** Shows the card of the mission behind [marker], in place of a selected person's card. */
  fun selectMarker(marker: MapMarker) = _uiState.update {
    it.copy(selected = marker, selectedPersonId = null)
  }

  /** Opens the card of the person [userId], in place of a mission's card. */
  fun selectPerson(userId: String) = _uiState.update {
    it.copy(selected = null, selectedPersonId = userId)
  }

  /**
   * Shows the card of the mission [missionId] and moves the camera to it, as if its marker were
   * tapped, e.g. from the now card's "View on map". Without its marker yet, it is opened once the
   * markers are loaded: they are read again unless a load is running, since the mission may have
   * got its place after they were read. A mission still without a marker, without a place or of
   * another event, opens nothing. A request whose load fails is kept, and opens with the next
   * successful one, such as the user's retry.
   */
  fun openMission(missionId: String) {
    val marker = _uiState.value.markers.firstOrNull { it.id == missionId }
    if (marker != null) {
      // A load still running would otherwise end with another selection: it opens this one again.
      missionToOpen = missionId.takeIf { _uiState.value.isLoading }
      // The markers shown are still valid: the card shows over a previous error.
      _uiState.update {
        it.copy(selected = marker, selectedPersonId = null, focus = marker.position, error = null)
      }
      return
    }
    missionToOpen = missionId
    if (!_uiState.value.isLoading) load()
  }

  /**
   * Called once the camera was sent to [MapUiState.focus], so it is not sent there again; the move
   * itself may wait for the map to be ready.
   */
  fun focusShown() = _uiState.update { it.copy(focus = null) }

  /**
   * Reads the location permission and services again, after the permission dialog or when the
   * screen resumes, where the user may have changed them in the settings.
   */
  fun refreshLocation() {
    locationProvider.refreshStatus()
  }

  /**
   * Hides the people of [role] from the map, or shows them again when they are hidden. Hiding the
   * role of the selected person forgets them, as when they leave the map, so their card does not
   * come back without a tap once the role is shown again.
   */
  fun toggleRole(role: PersonRole) = _uiState.update { state ->
    val hidden = state.hiddenRoles
    if (role in hidden) state.copy(hiddenRoles = hidden - role)
    else {
      val selected = state.selectedPersonId
      val hidesSelected = people.value.any { it.userId == selected && it.role == role }
      state.copy(
          hiddenRoles = hidden + role,
          selectedPersonId = selected.takeUnless { hidesSelected },
      )
    }
  }

  /** Closes the card of the selected mission or person. */
  fun clearSelection() = _uiState.update { it.copy(selected = null, selectedPersonId = null) }

  /**
   * The provider's positions, null once access is lost or while the GPS fails: the map still works.
   * Merged rather than combined, so that getting access back waits for a new position instead of
   * showing the last one. A position is checked when it arrives, as access may be lost by then.
   *
   * A failure clears the position and the provider is followed again after [RETRY_DELAY_MILLIS]:
   * `catch` would end the flow, and the position would not come back until the map is left.
   */
  private fun LocationProvider.positionWhileGranted(): Flow<GeoPosition?> =
      merge(
              positions().map { measured ->
                measured.position.takeIf { status.value == LocationStatus.GRANTED }
              },
              status.filter { it != LocationStatus.GRANTED }.map { null },
          )
          .retryWhen { cause, _ ->
            val retry = cause is Exception
            if (retry) {
              emit(null)
              delay(RETRY_DELAY_MILLIS)
            }
            retry
          }

  @OptIn(ExperimentalCoroutinesApi::class)
  private fun peoplePins(): Flow<PeopleRead> {
    val repository = liveLocations ?: return flowOf(PeopleRead())
    val source = audience ?: return flowOf(PeopleRead())
    return flow {
      // Whether the audience read last has a channel to read positions in, null until it is read:
      // a failure says the positions cannot be read unless the map is known to follow nobody, so a
      // first read that fails, as offline on a cold start, says so too.
      var followsSomeone: Boolean? = null
      // The audience is read again every minute, and its positions observed again only when the
      // people or the channels changed, such as a volunteer who joined or left, or a team the user
      // started or stopped managing: a change in the teams whose missions are shown alone does not
      // restart the listeners.
      val locations =
          audienceWhileReadable(source)
              .distinctUntilChanged { old, new ->
                old.people == new.people &&
                    old.channels == new.channels &&
                    old.channelNames() == new.channelNames() &&
                    old.chatChannels() == new.chatChannels()
              }
              .flatMapLatest { followed ->
                followsSomeone = followed.channels.isNotEmpty()
                latestLocations(repository, followed)
              }
              // Offline or any other failure: no position comes meanwhile, so the last ones stay
              // on the map and keep ageing until they are greyed out, then left out, while the
              // read is tried again.
              .retryWhen { cause, _ ->
                val retry = cause is Exception
                if (retry) {
                  emit(LocationsRead(located = null, unreadable = followsSomeone != false))
                  delay(RETRY_DELAY_MILLIS)
                }
                retry
              }
      // Read once per person; a failed read is not kept, so it is tried again later.
      val names = mutableMapOf<String, String?>()
      var located = emptyList<Sighting>()
      emitAll(
          // Each minute, so an age grows without a new position.
          combine(locations, clock.ticks) { read, now -> read to now }
              .map { (read, now) ->
                read.located?.let { located = it }
                // Left out before the names, so a hidden person's name is never read.
                val shown = located.filter { it.location.ageAt(now) <= HIDDEN_AFTER }
                val unknown = shown.map { it.location.userId }.filter { it !in names }
                if (unknown.isNotEmpty() && userRepository != null) {
                  names += userRepository.displayNames(unknown)
                }
                val people =
                    shown
                        .map { (location, role, teams, channel) ->
                          location.toPerson(role, names[location.userId], teams, channel, now)
                        }
                        .sortedBy { it.userId }
                PeopleRead(people, read.unreadable)
              }
      )
    }
  }

  /**
   * The audience of the signed-in user from [source], read each minute, and empty outside the
   * reading window of the rules. Before it, a refusal would stop a one-by-one read for good, so the
   * audience stays empty until the window opens and the reads then start with it. After it, an open
   * listener is only refused on the next change of a channel's positions, which may never come.
   */
  private fun audienceWhileReadable(source: MapAudienceSource): Flow<MapAudience> = flow {
    val userId = currentUserId()
    val event = eventRepository.getEvent(eventId)
    if (userId == null || event == null) {
      emit(MapAudience())
      return@flow
    }
    val readableFrom = event.startAt - READABLE_BEFORE_START
    val readableUntil = event.endAt + READABLE_AFTER_END
    emitAll(
        clock.ticks.map { now ->
          if (now < readableFrom || now > readableUntil) MapAudience()
          else source.of(eventId, userId)
        }
    )
  }

  /**
   * The latest position of each person of [followed] who shares it, with their role, read in the
   * channels where the audience takes it: a person read in several of them is kept once, at their
   * latest position, with every team it is read in and the channel of [CONTACT_ORDER] to reach
   * them. Unreadable while one of the channels comes from the cache.
   */
  private fun latestLocations(
      repository: LiveLocationRepository,
      followed: MapAudience,
  ): Flow<LocationsRead> {
    if (followed.channels.isEmpty()) return flowOf(LocationsRead(emptyList()))
    return combine(
        followed.channels.map { (teamId, readHere) ->
          if (teamId in followed.readOneByOne) readOneByOne(repository, teamId, readHere, followed)
          else readChannel(repository, teamId, readHere, followed)
        }
    ) { reads ->
      LocationsRead(
          reads
              .flatMap { it.located.orEmpty() }
              .groupBy { it.location.userId }
              .map { (_, seen) ->
                seen
                    .maxBy { it.location.measuredAt }
                    .copy(
                        teams = seen.flatMap { it.teams }.distinct().sorted(),
                        channel = seen.minWith(CONTACT_ORDER).channel,
                    )
              },
          unreadable = reads.any { it.unreadable },
      )
    }
  }

  /**
   * The positions of [followed] read in the whole channel of [teamId], as a manager does,
   * unreadable while they come from the phone's cache.
   */
  private fun readChannel(
      repository: LiveLocationRepository,
      teamId: String,
      readHere: Set<String>,
      followed: MapAudience,
  ): Flow<LocationsRead> {
    val teams = followed.nameOf(teamId)
    val channel = followed.chatOf(teamId)
    return repository
        .followTeamLocations(eventId, teamId)
        .map { read ->
          LocationsRead(
              read.value.mapNotNull { location ->
                followed.people[location.userId]
                    ?.takeIf { location.userId in readHere }
                    ?.let { role -> Sighting(location, role, teams, channel) }
              },
              unreadable = read.fromCache,
          )
        }
        // A channel that cannot be read, such as one of a team the user no longer manages,
        // just has nobody to show: the other channels keep working. It is tried again after
        // [REFUSED_TEAM_RETRY_MILLIS], on its own delay rather than the clock; a channel no
        // longer in the audience stops being tried at its next read, and every channel once
        // the event is over.
        .retryWhen { cause, _ ->
          val refused = cause is LiveLocationRepositoryException.PermissionDenied
          if (refused) {
            emit(LocationsRead(emptyList()))
            delay(REFUSED_TEAM_RETRY_MILLIS)
          }
          refused
        }
  }

  /**
   * The positions of the people [readHere] in [teamId], each observed on its own, as a team's
   * members must. A refusal, such as a teammate who blocked the user, is that person's position
   * being unknown: the one shown is dropped and the person is not read again until the audience
   * changes, so a block is not asked about in a loop. The others keep being followed.
   *
   * Never unreadable: [LiveLocationRepository.observeLocation] skips what the cache serves, so
   * offline these people are just not shown until the connection is back.
   */
  private fun readOneByOne(
      repository: LiveLocationRepository,
      teamId: String,
      readHere: Set<String>,
      followed: MapAudience,
  ): Flow<LocationsRead> {
    val teams = followed.nameOf(teamId)
    val channel = followed.chatOf(teamId)
    val reads = readHere.mapNotNull { personId ->
      val role = followed.people[personId] ?: return@mapNotNull null
      repository
          .observeLocation(eventId, teamId, personId)
          .map { location ->
            location?.let { listOf(Sighting(it, role, teams, channel)) }.orEmpty()
          }
          .catch { cause ->
            if (cause !is LiveLocationRepositoryException.PermissionDenied) throw cause
            emit(emptyList())
          }
    }
    // combine() of nothing never emits, which would hold back every other channel.
    if (reads.isEmpty()) return flowOf(LocationsRead(emptyList()))
    return combine(reads) { lists -> LocationsRead(lists.flatMap { it }) }
  }

  /**
   * The names of the teams of [MapAudience.channels], which each [Sighting] carries: a renamed team
   * restarts the listeners, but not a team the user joins without reading its positions.
   */
  private fun MapAudience.channelNames() = teamNames.filterKeys { it in channels }

  /**
   * The teams of [MapAudience.channels] whose chat the user may open, which each [Sighting] carries
   * in its channel: a change restarts the listeners, as a renamed team does.
   */
  private fun MapAudience.chatChannels() = chatTeamIds.intersect(channels.keys)

  /**
   * Where the user reaches a person read in the channel [teamId], for a [Sighting]: that team's
   * chat when the user may open it, else the event's admin channel.
   */
  private fun MapAudience.chatOf(teamId: String): ChatChannelId =
      if (teamId in chatTeamIds) ChatChannelId.Team(eventId, teamId)
      else ChatChannelId.Admin(eventId)

  /** The name of the team [teamId], for a [Sighting]: none when unknown or blank. */
  private fun MapAudience.nameOf(teamId: String): List<String> =
      listOfNotNull(teamNames[teamId]?.takeIf { it.isNotBlank() })

  /** How old this position is at [now]. */
  private fun LiveLocation.ageAt(now: Instant): Duration =
      // A device clock ahead of ours could make the age negative: it is shown as just measured.
      Duration.between(measuredAt, now).coerceAtLeast(Duration.ZERO)

  private fun LiveLocation.toPerson(
      role: PersonRole,
      name: String?,
      teams: List<String>,
      channel: ChatChannelId,
      now: Instant,
  ): MapPerson {
    val age = ageAt(now)
    return MapPerson(
        userId,
        role,
        name,
        position,
        age.toMinutes(),
        isStale = age > STALE_AFTER,
        teams = teams,
        channel = channel,
    )
  }

  /**
   * The marker of this mission, titled with its name and its hours, or null without a point: a
   * mission with no location, or one kept by its address alone, is left off the map.
   */
  private fun Mission.toMarker(): MapMarker? {
    val location = location ?: return null
    val position = location.position ?: return null
    val hours = "${startAt.formatTime(zone)}–${endAt.formatTime(zone)}"
    return MapMarker(
        id = id,
        position = position,
        title = title,
        info = "$hours · ${location.address}",
    )
  }

  companion object {
    /** Keeps the positions coming across a configuration change, not in the background. */
    const val STOP_TIMEOUT_MILLIS = 5_000L

    /**
     * How a list derived from [people] is shared: stopped and cleared with the screen, at once,
     * since [people] already waits [STOP_TIMEOUT_MILLIS] before it lets the positions go.
     */
    private val DERIVED_SHARING = SharingStarted.WhileSubscribed(0, replayExpirationMillis = 0)

    /** How old a person's position may be before the map greys it out. */
    // BOTA demo only: never, so the demo people never fade.
    val STALE_AFTER: Duration = Duration.ofDays(3650)

    /**
     * How old a person's position may be before the map leaves it out: they stopped sharing or
     * left, so it no longer says where they are, and a busy map would fill with such positions.
     */
    // BOTA demo only: never, so the demo people stay on the map however old their positions.
    val HIDDEN_AFTER: Duration = Duration.ofDays(3650)

    /** How long to wait before reading again a team whose positions were refused. */
    const val REFUSED_TEAM_RETRY_MILLIS = 60_000L

    /** How long to wait before reading the positions again after a failure. */
    const val RETRY_DELAY_MILLIS = 10_000L

    /**
     * How long before the event's start the positions can be read, as `firestore.rules` allow: the
     * map starts following them then.
     */
    val READABLE_BEFORE_START: Duration = Duration.ofHours(1)

    /**
     * How long the positions must stay unreadable before [peopleUnreadable] says so: the shared
     * grace of the offline notices.
     */
    const val OFFLINE_GRACE_MILLIS = OFFLINE_NOTICE_GRACE_MILLIS

    /**
     * How long after the event's end the positions can still be read, as `firestore.rules` allow:
     * the map stops following them then.
     */
    val READABLE_AFTER_END: Duration = Duration.ofHours(1)

    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments. Without [liveLocations] and [audience], the map shows nobody.
     */
    fun factory( // NOSONAR: mirrors the constructor, which S107 exempts
        eventId: String,
        eventRepository: EventRepository,
        missionRepository: MissionRepository,
        currentUserId: () -> String?,
        clock: MinuteClock,
        locationProvider: LocationProvider,
        liveLocations: LiveLocationRepository? = null,
        audience: MapAudienceSource? = null,
        userRepository: UserRepository? = null,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        MapViewModel(
            eventId,
            eventRepository,
            missionRepository,
            currentUserId,
            clock,
            locationProvider = locationProvider,
            liveLocations = liveLocations,
            audience = audience,
            userRepository = userRepository,
        )
      }
    }
  }
}
