// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.Synced
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.EventRepositoryException
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.model.location.FakeLiveLocationRepository
import com.swent.shifter.model.location.FakeLocationProvider
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.location.LiveLocation
import com.swent.shifter.model.location.LiveLocationRepository
import com.swent.shifter.model.location.LiveLocationRepositoryException
import com.swent.shifter.model.location.LiveLocationTarget
import com.swent.shifter.model.location.LocationProvider
import com.swent.shifter.model.location.LocationStatus
import com.swent.shifter.model.location.MeasuredPosition
import com.swent.shifter.model.location.accurate
import com.swent.shifter.model.mission.FakeMissionRepository
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionLocation
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.time.FakeMinuteClock
import com.swent.shifter.model.time.clockReading
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.PublicProfile
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.UserRepositoryException
import com.swent.shifter.utils.MainDispatcherRule
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset.UTC
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MapViewModelTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  private val events = FakeEventRepository().apply { this.events += EVENT }
  private val missions = FakeMissionRepository(clockReading { clock.now() })

  private var userId: String? = USER

  private fun viewModel(location: LocationProvider = FakeLocationProvider()) =
      MapViewModel(EVENT.id, events, missions, { userId }, clock, UTC, location)

  /** The title and the phase of each mission, in the order of [MapUiState.missions]. */
  private fun MapViewModel.phases() = uiState.value.missions.map { it.marker.title to it.phase }

  /** Collects the state in the background of the test, like the screen, until cancelled. */
  private fun TestScope.collectState(viewModel: MapViewModel) =
      backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
        viewModel.uiState.collect {}
      }

  /** Collects the position in the background of the test, like the screen, until cancelled. */
  private fun TestScope.collectPosition(viewModel: MapViewModel) =
      backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
        viewModel.myPosition.collect {}
      }

  @Test
  fun factory_createsAViewModelForTheEvent() = runTest {
    val water =
        missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND)).value

    val viewModel =
        MapViewModel.factory(
                EVENT.id,
                events,
                missions,
                { userId },
                FakeMinuteClock(DAY.plusSeconds(12 * 3600L)),
                FakeLocationProvider(),
            )
            .create(MapViewModel::class.java, CreationExtras.Empty)
    advanceUntilIdle()

    assertEquals(listOf(water.id), viewModel.uiState.value.markers.map { it.id })
  }

  @Test
  fun openMission_selectsItsMarkerAndFocusesOnIt() = runTest {
    val water =
        missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND)).value
    missions.createMission(mission("Tent", startHour = 12, endHour = 13, at = TENT))
    val viewModel = viewModel()

    viewModel.openMission(water.id)

    assertEquals(water.id, viewModel.uiState.value.selected?.id)
    assertEquals(STAND.position, viewModel.uiState.value.focus)
  }

  @Test
  fun openMission_afterAFailedLoad_opensItOnTheReload() = runTest {
    val water =
        missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND)).value
    events.failure = EventRepositoryException.Unavailable()
    val viewModel = viewModel()
    events.failure = null

    // Asked while the map shows its error, the mission opens with the next load.
    viewModel.openMission(water.id)

    assertEquals(water.id, viewModel.uiState.value.selected?.id)
    assertEquals(STAND.position, viewModel.uiState.value.focus)
  }

  @Test
  fun openMission_afterAFailedReload_usesTheMarkersShown() = runTest {
    val water =
        missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND)).value
    val viewModel = viewModel()
    events.failure = EventRepositoryException.Unavailable()
    viewModel.load()

    viewModel.openMission(water.id)

    assertEquals(water.id, viewModel.uiState.value.selected?.id)
  }

  @Test
  fun openMission_placedAfterTheMarkersWereRead_readsThemAgain() = runTest {
    val viewModel = viewModel()
    val water =
        missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND)).value

    viewModel.openMission(water.id)

    assertEquals(water.id, viewModel.uiState.value.selected?.id)
  }

  @Test
  fun openMission_withoutAPlace_opensNothing() = runTest {
    val desk =
        missions.createMission(mission("Desk", startHour = 10, endHour = 11, at = null)).value
    val viewModel = viewModel()

    viewModel.openMission(desk.id)
    viewModel.load()

    assertNull(viewModel.uiState.value.selected)
    assertNull(viewModel.uiState.value.focus)
  }

  /** The events of [events], each read waiting for [gate], so a test acts while the map loads. */
  private fun gatedViewModel(gate: CompletableDeferred<Unit>) =
      MapViewModel(
          EVENT.id,
          object : EventRepository by events {
            override suspend fun getEvent(eventId: String): Event? {
              gate.await()
              return events.getEvent(eventId)
            }
          },
          missions,
          { userId },
          FakeMinuteClock(DAY.plusSeconds(12 * 3600L)),
          UTC,
          FakeLocationProvider(),
      )

  @Test
  fun openMission_duringTheFirstLoad_opensItOnceLoaded() = runTest {
    val water =
        missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND)).value
    val gate = CompletableDeferred<Unit>()
    val viewModel = gatedViewModel(gate)

    viewModel.openMission(water.id)
    gate.complete(Unit)
    advanceUntilIdle()

    assertEquals(water.id, viewModel.uiState.value.selected?.id)
    assertEquals(STAND.position, viewModel.uiState.value.focus)
  }

  @Test
  fun openMission_shownDuringAReload_staysOpenAfterIt() = runTest {
    val water =
        missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND)).value
    var loads = 0
    val reload = CompletableDeferred<Unit>()
    val viewModel =
        MapViewModel(
            EVENT.id,
            // The first load goes through, the next ones wait for [reload].
            object : EventRepository by events {
              override suspend fun getEvent(eventId: String): Event? {
                if (loads++ > 0) reload.await()
                return events.getEvent(eventId)
              }
            },
            missions,
            { userId },
            FakeMinuteClock(DAY.plusSeconds(12 * 3600L)),
            UTC,
            FakeLocationProvider(),
        )

    // A mission not placed yet starts a reload; Water, already on the map, is opened meanwhile.
    viewModel.openMission("not-placed")
    viewModel.openMission(water.id)
    reload.complete(Unit)
    advanceUntilIdle()

    assertEquals(water.id, viewModel.uiState.value.selected?.id)
    assertEquals(STAND.position, viewModel.uiState.value.focus)
  }

  @Test
  fun openMission_afterAFailedReload_showsTheCardOverTheError() = runTest {
    val water =
        missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND)).value
    val viewModel = viewModel()
    events.failure = EventRepositoryException.Unavailable()
    viewModel.load()

    viewModel.openMission(water.id)

    assertNull(viewModel.uiState.value.error)
  }

  @Test
  fun focusShown_clearsTheFocusAndKeepsTheCard() = runTest {
    val water =
        missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND)).value
    val viewModel = viewModel()
    viewModel.openMission(water.id)

    viewModel.focusShown()

    assertNull(viewModel.uiState.value.focus)
    assertEquals(water.id, viewModel.uiState.value.selected?.id)
  }

  @Test
  fun selectMarker_leavesTheCameraToTheMap() = runTest {
    missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND))
    val viewModel = viewModel()

    viewModel.selectMarker(viewModel.uiState.value.markers.single())

    assertNull(viewModel.uiState.value.focus)
  }

  @Test
  fun myPosition_followsTheVolunteerWithTheLocationGranted() = runTest {
    val location = FakeLocationProvider()
    val viewModel = viewModel(location)
    collectPosition(viewModel)
    assertNull(viewModel.myPosition.value)

    location.emit(accurate(TENT.position))
    assertEquals(TENT.position, viewModel.myPosition.value)

    location.emit(accurate(STAND.position))
    assertEquals(STAND.position, viewModel.myPosition.value)
  }

  @Test
  fun myPosition_staysUnknownWithTheLocationDeniedAndTheMapStillLoads() = runTest {
    val location = FakeLocationProvider(LocationStatus.DENIED)
    missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND))
    val viewModel = viewModel(location)
    collectPosition(viewModel)

    location.emit(accurate(TENT.position))

    assertNull(viewModel.myPosition.value)
    assertEquals(1, viewModel.uiState.value.markers.size)
  }

  @Test
  fun myPosition_isForgottenWhenTheLocationIsTurnedOff() = runTest {
    val location = FakeLocationProvider()
    val viewModel = viewModel(location)
    collectPosition(viewModel)
    location.emit(accurate(TENT.position))

    location.setStatus(LocationStatus.LOCATION_OFF)

    assertNull(viewModel.myPosition.value)
  }

  @Test
  fun myPosition_waitsForANewPositionWhenTheLocationIsTurnedBackOn() = runTest {
    val location = FakeLocationProvider()
    val viewModel = viewModel(location)
    collectPosition(viewModel)
    location.emit(accurate(TENT.position))
    location.setStatus(LocationStatus.LOCATION_OFF)

    location.setStatus(LocationStatus.GRANTED)
    assertNull(viewModel.myPosition.value)

    location.emit(accurate(STAND.position))
    assertEquals(STAND.position, viewModel.myPosition.value)
  }

  @Test
  fun myPosition_ignoresAPositionArrivingAfterTheAccessIsLost() = runTest {
    val late = MutableSharedFlow<MeasuredPosition>()
    val location =
        object : LocationProvider by FakeLocationProvider(LocationStatus.DENIED) {
          override fun positions() = late
        }
    val viewModel = viewModel(location)
    collectPosition(viewModel)

    late.emit(accurate(TENT.position))

    assertNull(viewModel.myPosition.value)
  }

  @Test
  fun locationStatus_followsTheProvider() = runTest {
    val location = FakeLocationProvider(LocationStatus.DENIED)
    val viewModel = viewModel(location)
    assertEquals(LocationStatus.DENIED, viewModel.locationStatus.value)

    location.setStatus(LocationStatus.GRANTED)

    assertEquals(LocationStatus.GRANTED, viewModel.locationStatus.value)
  }

  @Test
  fun refreshLocation_readsTheStatusAgain() = runTest {
    val location = FakeLocationProvider(LocationStatus.DENIED)
    val viewModel = viewModel(location)
    location.deviceStatus = LocationStatus.GRANTED

    viewModel.refreshLocation()

    assertEquals(1, location.refreshCount)
    assertEquals(LocationStatus.GRANTED, viewModel.locationStatus.value)
  }

  @Test
  fun refreshLocation_onceGranted_showsThePositionWithoutLeavingTheMap() = runTest {
    val location = FakeLocationProvider(LocationStatus.DENIED)
    val viewModel = viewModel(location)
    collectPosition(viewModel)
    location.emit(accurate(TENT.position))
    assertNull(viewModel.myPosition.value)

    location.deviceStatus = LocationStatus.GRANTED
    viewModel.refreshLocation()
    location.emit(accurate(STAND.position))

    assertEquals(STAND.position, viewModel.myPosition.value)
  }

  @Test
  fun myPosition_staysUnknownWhenTheGpsFailsAndTheMapStillLoads() = runTest {
    val failing =
        object : LocationProvider by FakeLocationProvider() {
          override fun positions() =
              flow<MeasuredPosition> { throw IllegalStateException("no GPS") }
        }
    val viewModel = viewModel(failing)
    collectPosition(viewModel)

    assertNull(viewModel.myPosition.value)
  }

  @Test
  fun myPosition_afterAGpsFailure_followsTheVolunteerAgain() = runTest {
    val location = FakeLocationProvider()
    val gpsLost = CompletableDeferred<Unit>()
    var attempts = 0
    val failingOnce =
        object : LocationProvider by location {
          override fun positions() = flow {
            if (attempts++ == 0) {
              emit(accurate(TENT.position))
              gpsLost.await()
              throw IllegalStateException("GPS lost")
            }
            emitAll(location.positions())
          }
        }
    val viewModel = viewModel(failingOnce)
    collectPosition(viewModel)
    assertEquals(TENT.position, viewModel.myPosition.value)

    gpsLost.complete(Unit)
    runCurrent()
    // The failure clears the position rather than leaving a stale one on the map.
    assertNull(viewModel.myPosition.value)

    advanceTimeBy(MapViewModel.RETRY_DELAY_MILLIS + 1)
    location.emit(accurate(STAND.position))

    assertEquals(STAND.position, viewModel.myPosition.value)
  }

  @Test
  fun myPosition_stopsTheGpsAndForgetsThePositionOnceNotCollected() = runTest {
    val location = FakeLocationProvider()
    val viewModel = viewModel(location)
    assertEquals(0, location.activeCollectors)
    val screen = collectPosition(viewModel)
    location.emit(accurate(TENT.position))
    assertEquals(1, location.activeCollectors)

    screen.cancel()
    advanceTimeBy(MapViewModel.STOP_TIMEOUT_MILLIS + 1)

    assertEquals(0, location.activeCollectors)
    assertNull(viewModel.myPosition.value)
  }

  private val liveLocations = FakeLiveLocationRepository()
  private val teams =
      FakeTeamRepository(
          listOf(
              team("bar", manager = USER, "alice", "bob"),
              team("stage", manager = USER, "carol"),
              team("parking", manager = "someone-else", "dave"),
          )
      )
  private val users = FakeUserRepository(listOf(User("alice", "Alice", "alice@example.com")))

  /** The clock of the map, moved by the tests to age the positions and change the phases. */
  private val clock = FakeMinuteClock(NOON)

  /** The map of [USER], who manages the bar and the stage. */
  private fun volunteerMap(
      repository: LiveLocationRepository = liveLocations,
      userRepository: UserRepository = users,
      audience: MapAudienceSource? = MapAudiences.staff(teams, events),
      location: LocationProvider = FakeLocationProvider(),
  ) =
      MapViewModel(
          EVENT.id,
          events,
          missions,
          { userId },
          clock,
          UTC,
          location,
          liveLocations = repository,
          audience = audience,
          userRepository = userRepository,
      )

  /** The map of the event's organizer, signed in from now on. */
  private fun organizerMap(): MapViewModel {
    userId = EVENT.organizerId
    return volunteerMap(audience = MapAudiences.organizer(teams))
  }

  /** Opens the map as the screen does: the dots and the chips over it are collected. */
  private fun TestScope.openWithChips(viewModel: MapViewModel): MapViewModel {
    val collecting = UnconfinedTestDispatcher(testScheduler)
    backgroundScope.launch(collecting) { viewModel.shownPeople.collect {} }
    backgroundScope.launch(collecting) { viewModel.roleFilters.collect {} }
    runCurrent()
    return viewModel
  }

  /** Alice and Bob volunteer at the bar, which Carol manages: each read in their team. */
  private val barWithItsManager = MapAudienceSource { _, _ ->
    MapAudience(
        people =
            mapOf(
                "alice" to PersonRole.VOLUNTEER,
                "bob" to PersonRole.VOLUNTEER,
                "carol" to PersonRole.MANAGER,
            ),
        channels = mapOf("bar" to setOf("alice", "bob", "carol")),
    )
  }

  /** Opens the map: the positions are only followed while [MapViewModel.people] is collected. */
  private fun TestScope.open(viewModel: MapViewModel): MapViewModel {
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.people.collect {} }
    runCurrent()
    return viewModel
  }

  /** Shares [position] as [volunteer]'s in [teamId], measured [minutesAgo] before [clock]. */
  private suspend fun share(
      volunteer: String,
      teamId: String,
      position: GeoPosition,
      minutesAgo: Long = 0,
  ) {
    liveLocations.currentUserId = volunteer
    liveLocations.shareLocation(
        EVENT.id,
        teamId,
        position,
        clock.now().minusSeconds(minutesAgo * 60),
    )
  }

  @Test
  fun load_showsTheEventAndOneMarkerPerLocatedMissionInTimeOrder() = runTest {
    missions.createMission(mission("Cleanup", startHour = 14, endHour = 15, at = TENT))
    missions.createMission(mission("No place", startHour = 9, endHour = 10, at = null))
    missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND))
    // Kept by its address alone: it is placed nowhere, so the map leaves it out.
    missions.createMission(
        mission("Address only", startHour = 11, endHour = 12, at = null)
            .copy(location = MissionLocation("Rue du Lac 3"))
    )

    val state = viewModel().uiState.value

    assertEquals(GeoPosition(46.52, 6.57), state.center)
    assertEquals(
        listOf(
            MapMarker("mission-3", STAND.position, "Water", "10:00–11:00 · Stand"),
            MapMarker("mission-1", TENT.position, "Cleanup", "14:00–15:00 · Tent"),
        ),
        state.markers,
    )
    assertFalse(state.isLoading)
    assertNull(state.error)
  }

  @Test
  fun load_centersOnTheFirstMissionWhenTheVenueHasNoCoordinates() = runTest {
    events.events[0] = EVENT.copy(location = EventLocation("Somewhere"))
    missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND))

    assertEquals(STAND.position, viewModel().uiState.value.center)
  }

  @Test
  fun load_reportsAnEventThatDoesNotExist() {
    events.events.clear()

    val state = viewModel().uiState.value

    assertEquals(MapError.EVENT_NOT_FOUND, state.error)
    assertFalse(state.isLoading)
  }

  @Test
  fun load_reportsEachFailureAndRetryClearsIt() {
    events.failure = EventRepositoryException.Unavailable()
    val viewModel = viewModel()
    assertEquals(MapError.OFFLINE, viewModel.uiState.value.error)

    events.failure = null
    missions.failure = IllegalStateException("boom")
    viewModel.load()
    assertEquals(MapError.UNEXPECTED, viewModel.uiState.value.error)

    missions.failure = null
    viewModel.load()
    assertNull(viewModel.uiState.value.error)
    assertFalse(viewModel.uiState.value.isLoading)
  }

  @Test
  fun load_ordersTheMissionsByPhaseThenStartTime() = runTest {
    // At noon. Created out of order, to show the order is the map's own; Bar and Stage start
    // together, so the one that ends first comes first.
    missions.createMission(mission("Evening", 18, 19, TENT, assignees = listOf(USER)))
    missions.createMission(mission("Morning", 9, 10, STAND, assignees = listOf(USER)))
    missions.createMission(mission("Lunch", 11, 13, STAND))
    missions.createMission(mission("Bar", 16, 18, STAND))
    missions.createMission(mission("Stage", 16, 17, TENT))
    missions.createMission(mission("Afternoon", 14, 15, TENT, assignees = listOf(USER)))
    missions.createMission(mission("Setup", 8, 9, TENT))
    missions.createMission(mission("Gates", 10, 14, STAND))

    assertEquals(
        listOf(
            "Gates" to MissionPhase.LIVE,
            "Lunch" to MissionPhase.LIVE,
            "Afternoon" to MissionPhase.NEXT,
            "Stage" to MissionPhase.UPCOMING,
            "Bar" to MissionPhase.UPCOMING,
            "Evening" to MissionPhase.UPCOMING,
            "Setup" to MissionPhase.PAST,
            "Morning" to MissionPhase.PAST,
        ),
        viewModel().phases(),
    )
  }

  @Test
  fun load_givesEachMissionItsHoursAndWhetherTheUserIsAssigned() = runTest {
    missions.createMission(mission("Afternoon", 14, 15, TENT, assignees = listOf(USER)))
    missions.createMission(mission("Stage", 16, 17, TENT))

    val state = viewModel().uiState.value

    assertEquals(
        listOf("14:00" to "15:00", "16:00" to "17:00"),
        state.missions.map { it.startTime to it.endTime },
    )
    assertEquals(listOf(true, false), state.missions.map { it.isAssigned })
    assertEquals(state.markers, state.missions.map { it.marker })
    assertEquals(DAY.plusSeconds(14 * 3600L), state.missions.first().startAt)
    assertEquals(DAY.plusSeconds(15 * 3600L), state.missions.first().endAt)
    assertEquals(NOON, state.now)
    // The card of a mission gives its hours in the same zone as its pin.
    assertEquals(UTC, state.zone)
  }

  @Test
  fun load_givesEachMissionTheDetailsOfItsExpandedCard() = runTest {
    missions.createMission(
        mission("Bar", 14, 15, TENT, assignees = listOf("alice"))
            .copy(teamId = "bar", description = "  Fill the cups.  ")
    )

    val pin = volunteerMap().uiState.value.missions.single()

    assertEquals("Tent", pin.address)
    // Trimmed, as it is shown under the staffing.
    assertEquals("Fill the cups.", pin.description)
    assertEquals(1, pin.assigned)
    assertEquals(2, pin.volunteersNeeded)
    assertEquals("Bar team", pin.teamName)
  }

  @Test
  fun load_withABlankDescriptionAndNoTeam_leavesThemOut() = runTest {
    missions.createMission(mission("General", 14, 15, TENT).copy(description = "   "))

    val pin = volunteerMap().uiState.value.missions.single()

    assertNull(pin.description)
    assertNull(pin.teamName)
    assertEquals(0, pin.assigned)
  }

  @Test
  fun load_ofAVolunteer_namesTheirTeamsOnly() = runTest {
    missionsOfEachTeam()
    userId = "alice"

    val names =
        volunteerMap(audience = MapAudiences.volunteerApp(teams, events))
            .uiState
            .value
            .missions
            .associate { it.marker.title to it.teamName }

    // The parking's mission is shown as Alice is assigned to it, but she is not in its team.
    assertEquals(
        mapOf("Bar" to "Bar team", "General" to null, "Parking for Alice" to null),
        names,
    )
  }

  @Test
  fun load_withoutAudience_namesNoTeam() = runTest {
    missionsOfEachTeam()
    userId = EVENT.organizerId

    assertTrue(viewModel().uiState.value.missions.all { it.teamName == null })
  }

  @Test
  fun load_withMissionsClosedByHand_givesThemThePastPhase() = runTest {
    // At noon, Lunch was closed before its end, and Briefing before its start, as a manager's phone
    // ahead of time can: the user's next mission is the one after them.
    missions.createMission(
        mission("Lunch", 11, 13, STAND, assignees = listOf(USER)).copy(completed = true)
    )
    missions.createMission(
        mission("Briefing", 13, 14, STAND, assignees = listOf(USER)).copy(completed = true)
    )
    missions.createMission(mission("Afternoon", 14, 15, TENT, assignees = listOf(USER)))

    val viewModel = viewModel()

    assertEquals(
        listOf(
            "Afternoon" to MissionPhase.NEXT,
            "Lunch" to MissionPhase.PAST,
            "Briefing" to MissionPhase.PAST,
        ),
        viewModel.phases(),
    )
  }

  @Test
  fun missions_whileTheMapIsShown_changePhaseWithTheClock() = runTest {
    missions.createMission(mission("Afternoon", 14, 15, TENT, assignees = listOf(USER)))
    missions.createMission(mission("Evening", 18, 19, TENT, assignees = listOf(USER)))
    val viewModel = viewModel()
    collectState(viewModel)

    assertEquals(
        listOf("Afternoon" to MissionPhase.NEXT, "Evening" to MissionPhase.UPCOMING),
        viewModel.phases(),
    )

    // It starts: the user's next mission is then the one after.
    clock.set(DAY.plusSeconds(14 * 3600L))
    assertEquals(
        listOf("Afternoon" to MissionPhase.LIVE, "Evening" to MissionPhase.NEXT),
        viewModel.phases(),
    )

    // It ends.
    clock.set(DAY.plusSeconds(15 * 3600L))
    assertEquals(
        listOf("Evening" to MissionPhase.NEXT, "Afternoon" to MissionPhase.PAST),
        viewModel.phases(),
    )
    assertEquals(DAY.plusSeconds(15 * 3600L), viewModel.uiState.value.now)
  }

  @Test
  fun missions_whileTheMapIsHidden_stopFollowingTheClock_untilItIsShownAgain() = runTest {
    missions.createMission(mission("Afternoon", 14, 15, TENT, assignees = listOf(USER)))
    val viewModel = viewModel()
    assertEquals(0, clock.subscriptionCount.value)
    val screen = collectState(viewModel)
    assertTrue(clock.subscriptionCount.value > 0)

    screen.cancel()
    clock.set(DAY.plusSeconds(14 * 3600L))

    assertEquals(0, clock.subscriptionCount.value)
    assertEquals(listOf("Afternoon" to MissionPhase.NEXT), viewModel.phases())

    // Shown again, the map reads the time at once.
    collectState(viewModel)

    assertEquals(listOf("Afternoon" to MissionPhase.LIVE), viewModel.phases())
  }

  @Test
  fun load_withoutAUser_hasNoNextMission() = runTest {
    missions.createMission(mission("Morning", 9, 10, STAND, assignees = listOf(USER)))
    missions.createMission(mission("Afternoon", 14, 15, TENT, assignees = listOf(USER)))
    userId = null

    val state = viewModel().uiState.value

    assertEquals(listOf(MissionPhase.UPCOMING, MissionPhase.PAST), state.missions.map { it.phase })
  }

  @Test
  fun selectMarker_showsItsCardAndClearSelectionClosesIt() = runTest {
    missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND))
    val viewModel = viewModel()
    val marker = viewModel.uiState.value.markers.single()

    viewModel.selectMarker(marker)
    assertEquals(marker, viewModel.uiState.value.selected)
    assertEquals(marker, viewModel.uiState.value.selectedMission?.marker)

    viewModel.clearSelection()
    assertNull(viewModel.uiState.value.selected)
    assertNull(viewModel.uiState.value.selectedMission)
  }

  /** Creates one mission per team of the map, one in no team, and one in the parking for alice. */
  private suspend fun missionsOfEachTeam() {
    missions.createMission(mission("Bar", 9, 10, STAND).copy(teamId = "bar"))
    missions.createMission(mission("Stage", 10, 11, TENT).copy(teamId = "stage"))
    missions.createMission(mission("Parking", 11, 12, STAND).copy(teamId = "parking"))
    missions.createMission(mission("General", 13, 14, TENT))
    missions.createMission(
        mission("Parking for Alice", 14, 15, STAND, assignees = listOf("alice"))
            .copy(teamId = "parking")
    )
  }

  /** The titles of the markers of this map, by start time. */
  private fun MapViewModel.markerTitles() = uiState.value.markers.map { it.title }

  @Test
  fun missions_ofAVolunteer_showTheirTeamsGeneralAndAssigned() = runTest {
    missionsOfEachTeam()
    userId = "alice"

    assertEquals(listOf("Bar", "General", "Parking for Alice"), volunteerMap().markerTitles())
  }

  @Test
  fun missions_ofAManager_showTheTeamsTheyManage() = runTest {
    missionsOfEachTeam()

    assertEquals(listOf("Bar", "Stage", "General"), volunteerMap().markerTitles())
  }

  @Test
  fun missions_ofAManagerAlsoInAnotherTeam_showThatTeamToo() = runTest {
    missionsOfEachTeam()
    teams.addMember(EVENT.id, "parking", USER)

    assertEquals(
        listOf("Bar", "Stage", "Parking", "General", "Parking for Alice"),
        volunteerMap().markerTitles(),
    )
  }

  @Test
  fun missions_withoutAudience_showAll() = runTest {
    missionsOfEachTeam()
    userId = EVENT.organizerId

    assertEquals(
        listOf("Bar", "Stage", "Parking", "General", "Parking for Alice"),
        viewModel().markerTitles(),
    )
  }

  @Test
  fun missions_withAnAudienceAndNobodySignedIn_showOnlyTheGeneralOnes() = runTest {
    missionsOfEachTeam()
    userId = null

    assertEquals(listOf("General"), volunteerMap().markerTitles())
  }

  @Test
  fun load_whenTheTeamsAreUnavailable_reportsOfflineAndRetryShowsTheMissions() = runTest {
    missionsOfEachTeam()
    teams.failure = TeamRepositoryException.Unavailable()
    val viewModel = volunteerMap()
    assertEquals(MapError.OFFLINE, viewModel.uiState.value.error)

    teams.failure = null
    viewModel.load()

    assertNull(viewModel.uiState.value.error)
    assertEquals(listOf("Bar", "Stage", "General"), viewModel.markerTitles())
  }

  @Test
  fun selectPerson_showsTheirNameInPlaceOfTheMissionCard() = runTest {
    missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND))
    val viewModel = viewModel()
    viewModel.selectMarker(viewModel.uiState.value.markers.single())

    viewModel.selectPerson("alice")

    assertEquals("alice", viewModel.uiState.value.selectedPersonId)
    assertNull("one selection at a time", viewModel.uiState.value.selectedMission)
  }

  @Test
  fun selectMarker_afterAPerson_hidesTheirName() = runTest {
    missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND))
    val viewModel = viewModel()
    val marker = viewModel.uiState.value.markers.single()
    viewModel.selectPerson("alice")

    viewModel.selectMarker(marker)

    assertNull(viewModel.uiState.value.selectedPersonId)
    assertEquals(marker, viewModel.uiState.value.selected)
  }

  @Test
  fun openMission_afterAPerson_hidesTheirName() = runTest {
    missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND))
    val viewModel = viewModel()
    val marker = viewModel.uiState.value.markers.single()
    viewModel.selectPerson("alice")

    viewModel.openMission(marker.id)

    assertNull(viewModel.uiState.value.selectedPersonId)
    assertEquals(marker, viewModel.uiState.value.selected)
  }

  @Test
  fun clearSelection_afterAPerson_hidesTheirName() = runTest {
    val viewModel = viewModel()
    viewModel.selectPerson("alice")

    // A tap on the map away from the markers.
    viewModel.clearSelection()

    assertNull(viewModel.uiState.value.selectedPersonId)
  }

  @Test
  fun selectPerson_whoLeavesTheMap_isForgottenAndNotShownAgainWithoutATap() = runTest {
    share("alice", "bar", TENT.position, minutesAgo = 59)
    val viewModel = open(volunteerMap())
    viewModel.selectPerson("alice")

    // An hour without a new position leaves her out of the map.
    clock.advance(Duration.ofMinutes(2))
    runCurrent()
    assertNull(viewModel.uiState.value.selectedPersonId)

    share("alice", "bar", STAND.position)
    runCurrent()
    assertEquals("alice", viewModel.people.value.single().userId)
    assertNull("back without a new tap", viewModel.uiState.value.selectedPersonId)
  }

  @Test
  fun selectPerson_whoStaysOnTheMap_staysSelected() = runTest {
    share("alice", "bar", TENT.position)
    val viewModel = open(volunteerMap())
    viewModel.selectPerson("alice")

    clock.advance(Duration.ofSeconds(30))
    share("alice", "bar", STAND.position)
    runCurrent()

    assertEquals("alice", viewModel.uiState.value.selectedPersonId)
  }

  @Test
  fun toggleRole_hidesThatRoleFromTheMapAndShowsItAgain() = runTest {
    share("alice", "bar", TENT.position)
    share("carol", "bar", STAND.position)
    val viewModel = openWithChips(volunteerMap(audience = barWithItsManager))

    viewModel.toggleRole(PersonRole.MANAGER)
    runCurrent()

    assertEquals(listOf("alice"), viewModel.shownPeople.value.map { it.userId })
    assertEquals(setOf(PersonRole.MANAGER), viewModel.uiState.value.hiddenRoles)
    // The chip stays, off, with its count: it is how the managers come back.
    assertEquals(
        listOf(
            RoleFilter(PersonRole.VOLUNTEER, 1, shown = true),
            RoleFilter(PersonRole.MANAGER, 1, shown = false),
        ),
        viewModel.roleFilters.value,
    )

    viewModel.toggleRole(PersonRole.MANAGER)
    runCurrent()

    assertEquals(listOf("alice", "carol"), viewModel.shownPeople.value.map { it.userId })
    assertEquals(
        listOf(
            RoleFilter(PersonRole.VOLUNTEER, 1, shown = true),
            RoleFilter(PersonRole.MANAGER, 1, shown = true),
        ),
        viewModel.roleFilters.value,
    )
  }

  @Test
  fun toggleRole_ofTheSelectedPerson_forgetsThemEvenOnceShownAgain() = runTest {
    share("carol", "bar", STAND.position)
    val viewModel = openWithChips(volunteerMap(audience = barWithItsManager))
    viewModel.selectPerson("carol")

    viewModel.toggleRole(PersonRole.MANAGER)
    runCurrent()
    assertNull(viewModel.uiState.value.selectedPersonId)

    viewModel.toggleRole(PersonRole.MANAGER)
    runCurrent()
    assertEquals("carol", viewModel.shownPeople.value.single().userId)
    assertNull("back without a new tap", viewModel.uiState.value.selectedPersonId)
  }

  @Test
  fun toggleRole_ofAnotherRole_keepsTheSelectedPerson() = runTest {
    share("alice", "bar", TENT.position)
    share("carol", "bar", STAND.position)
    val viewModel = openWithChips(volunteerMap(audience = barWithItsManager))
    viewModel.selectPerson("alice")

    viewModel.toggleRole(PersonRole.MANAGER)
    runCurrent()

    assertEquals("alice", viewModel.uiState.value.selectedPersonId)
  }

  /** Opens the map with a person's card as the screen does: its person and the chips collected. */
  private fun TestScope.openWithCard(viewModel: MapViewModel): MapViewModel {
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      viewModel.selectedPerson.collect {}
    }
    return openWithChips(viewModel)
  }

  @Test
  fun selectedPerson_givesThePersonAndHowFarTheyAreFromTheUser() = runTest {
    share("alice", "bar", TENT.position, minutesAgo = 2)
    val location = FakeLocationProvider()
    val viewModel = openWithCard(volunteerMap(location = location))
    location.emit(accurate(STAND.position))
    assertNull("nobody selected yet", viewModel.selectedPerson.value)

    viewModel.selectPerson("alice")
    runCurrent()

    val selected = viewModel.selectedPerson.value
    assertEquals("alice", selected?.person?.userId)
    assertEquals("Alice", selected?.person?.name)
    assertEquals(listOf("Bar team"), selected?.person?.teams)
    assertEquals(2L, selected?.person?.minutesAgo)
    assertEquals(STAND.position.distanceTo(TENT.position), selected?.distanceMeters ?: 0.0, 0.01)
  }

  @Test
  fun selectedPerson_followsTheUserWhoMoves() = runTest {
    share("alice", "bar", TENT.position)
    val location = FakeLocationProvider()
    val viewModel = openWithCard(volunteerMap(location = location))
    viewModel.selectPerson("alice")
    location.emit(accurate(STAND.position))

    location.emit(accurate(TENT.position))
    runCurrent()

    assertEquals(0.0, viewModel.selectedPerson.value?.distanceMeters ?: -1.0, 0.01)
  }

  @Test
  fun selectedPerson_withoutTheUsersPosition_hasNoDistance() = runTest {
    share("alice", "bar", TENT.position)
    val viewModel =
        openWithCard(volunteerMap(location = FakeLocationProvider(LocationStatus.DENIED)))

    viewModel.selectPerson("alice")
    runCurrent()

    assertEquals("alice", viewModel.selectedPerson.value?.person?.userId)
    assertNull("never 0 m away", viewModel.selectedPerson.value?.distanceMeters)
  }

  @Test
  fun selectedPerson_isClosedByAMissionAndOpenedAgainByATap() = runTest {
    missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND))
    share("alice", "bar", TENT.position)
    val viewModel = openWithCard(volunteerMap())
    viewModel.selectPerson("alice")
    runCurrent()

    viewModel.selectMarker(viewModel.uiState.value.markers.single())
    runCurrent()
    assertNull(viewModel.selectedPerson.value)

    viewModel.selectPerson("alice")
    runCurrent()
    assertEquals("alice", viewModel.selectedPerson.value?.person?.userId)
    assertNull("one card at a time", viewModel.uiState.value.selectedMission)
  }

  @Test
  fun selectedPerson_onceTheCardIsClosed_isNull() = runTest {
    share("alice", "bar", TENT.position)
    val viewModel = openWithCard(volunteerMap())
    viewModel.selectPerson("alice")
    runCurrent()

    viewModel.clearSelection()
    runCurrent()

    assertNull(viewModel.selectedPerson.value)
  }

  @Test
  fun selectedPerson_whoLeavesTheMap_isNull() = runTest {
    share("alice", "bar", TENT.position, minutesAgo = 59)
    val viewModel = openWithCard(volunteerMap())
    viewModel.selectPerson("alice")
    runCurrent()
    assertEquals("alice", viewModel.selectedPerson.value?.person?.userId)

    // An hour without a new position leaves her out of the map.
    clock.advance(Duration.ofMinutes(2))
    runCurrent()

    assertNull(viewModel.selectedPerson.value)
  }

  @Test
  fun selectedPerson_whoLeavesTheAudience_isNull() = runTest {
    share("alice", "bar", TENT.position)
    val viewModel = openWithCard(volunteerMap())
    viewModel.selectPerson("alice")
    runCurrent()

    teams.removeMember(EVENT.id, "bar", "alice")
    // The audience is read again with the next minute.
    clock.advance(Duration.ofMinutes(1))
    runCurrent()

    assertNull(viewModel.selectedPerson.value)
  }

  @Test
  fun selectedPerson_whoseRoleIsHidden_isNull() = runTest {
    share("carol", "bar", STAND.position)
    val viewModel = openWithCard(volunteerMap(audience = barWithItsManager))
    viewModel.selectPerson("carol")
    runCurrent()

    viewModel.toggleRole(PersonRole.MANAGER)
    runCurrent()

    assertNull(viewModel.selectedPerson.value)
  }

  @Test
  fun selectedPerson_whoIsNotOnTheMap_isNull() = runTest {
    val viewModel = openWithCard(volunteerMap())

    viewModel.selectPerson("alice")
    runCurrent()

    assertNull(viewModel.selectedPerson.value)
  }

  @Test
  fun roleFilters_countEachRole_andGiveNoChipToARoleNobodyHas() = runTest {
    share("alice", "bar", TENT.position)
    share("bob", "bar", STAND.position)

    // Carol manages the bar but shares no position: the managers get no chip.
    val viewModel = openWithChips(volunteerMap(audience = barWithItsManager))

    assertEquals(
        listOf(RoleFilter(PersonRole.VOLUNTEER, 2, shown = true)),
        viewModel.roleFilters.value,
    )
  }

  @Test
  fun roleFilters_ofAHiddenRole_stillCountItsPeople() = runTest {
    share("alice", "bar", TENT.position)
    val viewModel = openWithChips(volunteerMap(audience = barWithItsManager))
    viewModel.toggleRole(PersonRole.VOLUNTEER)
    runCurrent()

    share("bob", "bar", STAND.position)
    runCurrent()

    assertEquals(emptyList<MapPerson>(), viewModel.shownPeople.value)
    assertEquals(
        listOf(RoleFilter(PersonRole.VOLUNTEER, 2, shown = false)),
        viewModel.roleFilters.value,
    )
  }

  @Test
  fun people_showsTheSharedPositionsOfTheManagedTeamsOnly() = runTest {
    share("alice", "bar", TENT.position)
    share("carol", "stage", STAND.position)
    share("dave", "parking", STAND.position)

    val volunteers = open(volunteerMap()).people.value

    assertEquals(
        listOf(
            MapPerson(
                "alice",
                PersonRole.VOLUNTEER,
                "Alice",
                TENT.position,
                minutesAgo = 0,
                isStale = false,
                teams = listOf("Bar team"),
                channel = ChatChannelId.Team(EVENT.id, "bar"),
            ),
            MapPerson(
                "carol",
                PersonRole.VOLUNTEER,
                null,
                STAND.position,
                minutesAgo = 0,
                isStale = false,
                teams = listOf("Stage team"),
                channel = ChatChannelId.Team(EVENT.id, "stage"),
            ),
        ),
        volunteers,
    )
  }

  @Test
  fun people_ofAManager_leaveOutTheOtherManagersAndTheOrganizerOutsideTheStaffChannel() = runTest {
    // Positions the rules would not let them share there: the audience alone keeps them out. The
    // organizer is only read in the staff channel.
    share("someone-else", "bar", TENT.position)
    share(EVENT.organizerId, "stage", STAND.position)
    share("alice", "bar", TENT.position)

    val people = open(volunteerMap()).people.value

    assertEquals(listOf("alice"), people.map { it.userId })
  }

  @Test
  fun people_whoMovedToAnotherManagedTeam_areNotShownAtTheOldTeamsPosition() = runTest {
    teams.removeMember(EVENT.id, "stage", "carol")
    teams.addMember(EVENT.id, "bar", "carol")
    // Shared in the stage before she left it, newer than her first position in the bar.
    share("carol", "bar", TENT.position, minutesAgo = 5)
    share("carol", "stage", STAND.position, minutesAgo = 1)

    val carol = open(volunteerMap()).people.value.single()

    assertEquals(TENT.position, carol.position)
  }

  @Test
  fun people_ofAManager_areReadInTheirTeamsAndTheStaffChannelOnly() = runTest {
    val counting = CountsObservations(liveLocations)

    open(volunteerMap(counting))

    assertEquals(
        listOf("bar", LiveLocationTarget.STAFF_CHANNEL, "stage"),
        counting.teamIds.sorted(),
    )
  }

  @Test
  fun people_followAVolunteerWhoMoves() = runTest {
    share("alice", "bar", TENT.position)
    val viewModel = open(volunteerMap())

    clock.advance(Duration.ofSeconds(30))
    share("alice", "bar", STAND.position)
    runCurrent()

    assertEquals(STAND.position, viewModel.people.value.single().position)
  }

  @Test
  fun people_whoLeftTheTeam_areNotShown() = runTest {
    // The rules let a position stay readable for a while after its volunteer left the team.
    share("erin", "bar", TENT.position)

    assertTrue(open(volunteerMap()).people.value.isEmpty())
  }

  @Test
  fun people_inTwoManagedTeams_areShownOnceAtTheirLatestPosition() = runTest {
    teams.addMember(EVENT.id, "stage", "alice")
    share("alice", "bar", TENT.position, minutesAgo = 3)
    share("alice", "stage", STAND.position, minutesAgo = 1)

    val alice = open(volunteerMap()).people.value.single()

    assertEquals(STAND.position, alice.position)
    assertEquals(1, alice.minutesAgo)
  }

  @Test
  fun people_olderThanTenMinutes_areStale() = runTest {
    share("alice", "bar", TENT.position, minutesAgo = 10)
    share("carol", "stage", STAND.position, minutesAgo = 11)

    val volunteers = open(volunteerMap()).people.value

    assertEquals(listOf(false, true), volunteers.map { it.isStale })
    assertEquals(listOf(10L, 11L), volunteers.map { it.minutesAgo })
  }

  @Test
  fun people_ageEveryMinuteWithoutANewPosition() = runTest {
    share("alice", "bar", TENT.position, minutesAgo = 9)
    val viewModel = open(volunteerMap())
    assertFalse(viewModel.people.value.single().isStale)

    clock.advance(Duration.ofMinutes(2))
    runCurrent()

    val alice = viewModel.people.value.single()
    assertEquals(11, alice.minutesAgo)
    assertTrue(alice.isStale)
  }

  @Test
  fun people_olderThanAnHour_areLeftOut() = runTest {
    share("alice", "bar", TENT.position, minutesAgo = 60)
    share("carol", "stage", STAND.position, minutesAgo = 61)

    val volunteers = open(volunteerMap()).people.value

    // An hour old is still shown, greyed out; a minute more and the position is left out.
    assertEquals(
        listOf(
            MapPerson(
                "alice",
                PersonRole.VOLUNTEER,
                "Alice",
                TENT.position,
                minutesAgo = 60,
                isStale = true,
                teams = listOf("Bar team"),
                channel = ChatChannelId.Team(EVENT.id, "bar"),
            )
        ),
        volunteers,
    )
  }

  @Test
  fun people_reachingAnHourWithoutANewPosition_disappear() = runTest {
    share("alice", "bar", TENT.position, minutesAgo = 59)
    val viewModel = open(volunteerMap())
    assertEquals(59, viewModel.people.value.single().minutesAgo)

    // Without reopening the map: the next refresh of the ages leaves it out.
    clock.advance(Duration.ofMinutes(2))
    runCurrent()

    assertTrue(viewModel.people.value.isEmpty())
  }

  @Test
  fun people_sharingAgainAfterBeingHidden_showUpAgain() = runTest {
    share("alice", "bar", TENT.position, minutesAgo = 90)
    val viewModel = open(volunteerMap())
    assertTrue(viewModel.people.value.isEmpty())

    share("alice", "bar", STAND.position)
    runCurrent()

    assertEquals(
        listOf(
            MapPerson(
                "alice",
                PersonRole.VOLUNTEER,
                "Alice",
                STAND.position,
                minutesAgo = 0,
                isStale = false,
                teams = listOf("Bar team"),
                channel = ChatChannelId.Team(EVENT.id, "bar"),
            )
        ),
        viewModel.people.value,
    )
  }

  @Test
  fun people_inTwoTeamsWithAnOldAndARecentPosition_areShownAtTheRecentOne() = runTest {
    teams.addMember(EVENT.id, "stage", "alice")
    share("alice", "bar", TENT.position, minutesAgo = 90)
    share("alice", "stage", STAND.position, minutesAgo = 1)

    val alice = open(volunteerMap()).people.value.single()

    // Only the newest position counts: the old one in the bar does not hide her.
    assertEquals(STAND.position, alice.position)
    assertEquals(1, alice.minutesAgo)
  }

  @Test
  fun people_inTwoTeams_carryBothTeamsWhicheverPositionIsNewer() = runTest {
    teams.addMember(EVENT.id, "stage", "alice")
    share("alice", "stage", STAND.position, minutesAgo = 2)
    share("alice", "bar", STAND.position, minutesAgo = 1)
    val viewModel = open(volunteerMap())
    assertEquals(listOf("Bar team", "Stage team"), viewModel.people.value.single().teams)

    // The stage's position becomes the newer one: her card keeps the same teams.
    share("alice", "stage", STAND.position)
    runCurrent()

    assertEquals(listOf("Bar team", "Stage team"), viewModel.people.value.single().teams)
  }

  @Test
  fun people_olderThanAnHour_haveTheirNameNeverRead() = runTest {
    share("alice", "bar", TENT.position, minutesAgo = 90)
    share("carol", "stage", STAND.position)
    val counting = CountsProfiles(users)

    open(volunteerMap(userRepository = counting))

    assertEquals(listOf("carol"), counting.asked)
  }

  @Test
  fun people_whenReadingIsRefused_areEmptyAndTheMapStillLoads() = runTest {
    missions.createMission(mission("Water", startHour = 10, endHour = 11, at = STAND))
    share("alice", "bar", TENT.position)
    liveLocations.failure = LiveLocationRepositoryException.PermissionDenied()

    val viewModel = open(volunteerMap())

    assertTrue(viewModel.people.value.isEmpty())
    assertEquals(1, viewModel.uiState.value.markers.size)
    assertNull(viewModel.uiState.value.error)
  }

  @Test
  fun people_forAUserWhoManagesNoTeam_readNoPosition() = runTest {
    userId = "dave"
    val counting = CountsObservations(liveLocations)

    val volunteers = open(volunteerMap(counting)).people.value

    assertTrue(volunteers.isEmpty())
    assertEquals(0, counting.observations)
  }

  @Test
  fun people_withoutLiveLocations_areEmpty() = runTest {
    // The organizer's map, which is given no live locations for now.
    share("alice", "bar", TENT.position)

    assertTrue(open(viewModel()).people.value.isEmpty())
  }

  @Test
  fun people_stopBeingFollowedWhenTheMapLeaves() = runTest {
    val counting = CountsObservations(liveLocations)
    val viewModel = volunteerMap(counting)
    val screen =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
          viewModel.people.collect {}
        }
    runCurrent()
    // The bar, the stage and the staff channel, where the organizer shares.
    assertEquals(3, counting.active)
    assertTrue(clock.subscriptionCount.value > 0)

    screen.cancel()
    advanceTimeBy(MapViewModel.STOP_TIMEOUT_MILLIS + 1)

    assertEquals(0, counting.active)
    // The clock is let go of too, so its timer can stop while the map is not shown.
    assertEquals(0, clock.subscriptionCount.value)
  }

  @Test
  fun people_whenOneTeamIsRefused_keepShowingTheOtherTeams() = runTest {
    share("alice", "bar", TENT.position)
    share("carol", "stage", STAND.position)
    val refusing =
        FailsTeam(liveLocations, "bar", LiveLocationRepositoryException.PermissionDenied())
    val viewModel = open(volunteerMap(refusing))
    assertEquals(listOf("alice", "carol"), viewModel.people.value.map { it.userId })

    // The organizer gives the bar to another manager while the map is open.
    refusing.fail()
    runCurrent()

    assertEquals(listOf("carol"), viewModel.people.value.map { it.userId })
  }

  @Test
  fun people_ofARefusedTeam_areTriedAgainOnceAMinute() = runTest {
    liveLocations.failure = LiveLocationRepositoryException.PermissionDenied()
    val counting = CountsObservations(liveLocations)
    open(volunteerMap(counting))
    assertEquals(3, counting.observations)

    advanceTimeBy(3 * MapViewModel.REFUSED_TEAM_RETRY_MILLIS)
    runCurrent()

    // The bar, the stage and the staff channel, tried at once and then after each of the three
    // minutes: no fast loop.
    assertEquals(12, counting.observations)
  }

  @Test
  fun people_whenTheMapIsOpenedBeforeTheEvent_areReadOnceReadingOpens() = runTest {
    val opensAt = EVENT.startAt - MapViewModel.READABLE_BEFORE_START
    clock.set(opensAt - Duration.ofMinutes(1))
    share("alice", "kitchen", TENT.position)
    val counting = CountsReads(liveLocations)
    val viewModel = open(teammateMap(counting))

    // Too early: the rules would refuse, so nobody is read.
    assertTrue(viewModel.people.value.isEmpty())
    assertTrue(counting.asked.isEmpty())

    clock.set(opensAt)
    runCurrent()

    assertEquals("alice", viewModel.people.value.single().userId)
  }

  @Test
  fun people_duringAFailure_keepTheirLastPositionAndAge() = runTest {
    share("alice", "bar", TENT.position, minutesAgo = 8)
    val viewModel = open(volunteerMap())
    assertFalse(viewModel.people.value.single().isStale)

    // Offline: the teams can no longer be read, so no position comes.
    teams.failure = IllegalStateException("offline")
    clock.advance(Duration.ofMinutes(3))
    runCurrent()

    val alice = viewModel.people.value.single()
    assertEquals(TENT.position, alice.position)
    assertEquals(11, alice.minutesAgo)
    assertTrue(alice.isStale)
  }

  @Test
  fun people_afterAFailure_comeBackOnTheNextTry() = runTest {
    teams.failure = IllegalStateException("offline")
    val viewModel = open(volunteerMap())
    assertTrue(viewModel.people.value.isEmpty())

    teams.failure = null
    share("alice", "bar", TENT.position)
    advanceTimeBy(MapViewModel.RETRY_DELAY_MILLIS)
    runCurrent()

    assertEquals("alice", viewModel.people.value.single().userId)
  }

  @Test
  fun people_whoLeaveTheTeamWhileTheMapIsOpen_goAfterTheNextRefresh() = runTest {
    share("alice", "bar", TENT.position)
    val viewModel = open(volunteerMap())

    teams.removeMember(EVENT.id, "bar", "alice")
    clock.advance(Duration.ofMinutes(1))
    runCurrent()

    assertTrue(viewModel.people.value.isEmpty())
  }

  @Test
  fun people_whoJoinTheTeamWhileTheMapIsOpen_showUpAfterTheNextRefresh() = runTest {
    share("erin", "bar", TENT.position)
    val viewModel = open(volunteerMap())
    assertTrue(viewModel.people.value.isEmpty())

    teams.addMember(EVENT.id, "bar", "erin")
    clock.advance(Duration.ofMinutes(1))
    runCurrent()

    assertEquals("erin", viewModel.people.value.single().userId)
  }

  @Test
  fun people_whenTheUserJoinsATeamTheyDoNotManage_keepTheirListeners() = runTest {
    // A team with no manager: no position of it is read, unlike the parking's manager's, who would
    // then be reached in the parking's channel rather than the admin one.
    val unmanaged = teams.createTeam(team("lost", manager = "nobody").copy(managerId = null)).value
    val counting = CountsObservations(liveLocations)
    open(volunteerMap(counting))
    // The bar, the stage and the staff channel, where the organizer shares.
    assertEquals(3, counting.observations)

    // Only the teams whose missions are shown change: the people and channels stay the same.
    teams.addMember(EVENT.id, unmanaged.id, USER)
    clock.advance(Duration.ofMinutes(1))
    runCurrent()

    assertEquals(3, counting.observations)
  }

  @Test
  fun people_ofATeamAssignedWhileTheMapIsOpen_showUpAfterTheNextRefresh() = runTest {
    share("dave", "parking", STAND.position)
    val viewModel = open(volunteerMap())
    assertTrue(viewModel.people.value.isEmpty())

    teams.setManager(EVENT.id, "parking", USER)
    clock.advance(Duration.ofMinutes(1))
    runCurrent()

    assertEquals("dave", viewModel.people.value.single().userId)
  }

  @Test
  fun people_ofATeamNoLongerManaged_goAfterTheNextRefresh() = runTest {
    share("carol", "stage", STAND.position)
    val viewModel = open(volunteerMap())
    assertEquals("carol", viewModel.people.value.single().userId)

    teams.setManager(EVENT.id, "stage", "someone-else")
    clock.advance(Duration.ofMinutes(1))
    runCurrent()

    assertTrue(viewModel.people.value.isEmpty())
  }

  @Test
  fun people_whenTheTeamsDoNotChange_areNotObservedAgain() = runTest {
    val counting = CountsObservations(liveLocations)
    open(volunteerMap(counting))
    // The bar, the stage and the staff channel, where the organizer shares.
    assertEquals(3, counting.observations)

    repeat(3) {
      clock.advance(Duration.ofMinutes(1))
      runCurrent()
    }

    assertEquals(3, counting.observations)
  }

  @Test
  fun people_afterLeavingTheMap_areForgotten() = runTest {
    share("alice", "bar", TENT.position)
    val viewModel = volunteerMap()
    val screen =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
          viewModel.people.collect {}
        }
    runCurrent()
    assertEquals(1, viewModel.people.value.size)

    screen.cancel()
    advanceTimeBy(MapViewModel.STOP_TIMEOUT_MILLIS + 1)

    // Coming back must not show the old positions and ages before the new read.
    assertTrue(viewModel.people.value.isEmpty())
  }

  @Test
  fun people_whoseNameCouldNotBeRead_getItOnALaterRefresh() = runTest {
    users.failure = UserRepositoryException.Unavailable()
    share("alice", "bar", TENT.position)
    val viewModel = open(volunteerMap())
    assertNull(viewModel.people.value.single().name)

    users.failure = null
    clock.advance(Duration.ofMinutes(1))
    runCurrent()

    assertEquals("Alice", viewModel.people.value.single().name)
  }

  @Test
  fun people_anHourAfterTheEventEnds_stopBeingFollowed() = runTest {
    share("alice", "bar", TENT.position)
    val counting = CountsObservations(liveLocations)
    val viewModel = open(volunteerMap(counting))

    // Still readable until an hour after the end, as the rules allow. Shared again then, so the
    // position is recent and only the end of reading can take it off the map.
    clock.set(EVENT.endAt + MapViewModel.READABLE_AFTER_END)
    share("alice", "bar", TENT.position)
    runCurrent()
    assertEquals("alice", viewModel.people.value.single().userId)

    // Past it, no refusal comes, but the map stops following the positions on its own.
    clock.advance(Duration.ofMinutes(1))
    runCurrent()
    assertTrue(viewModel.people.value.isEmpty())
    assertEquals(0, counting.active)
  }

  @Test
  fun people_ofAnEventThatNoLongerExists_areNotFollowed() = runTest {
    events.events.clear()
    val counting = CountsObservations(liveLocations)

    assertTrue(open(volunteerMap(counting)).people.value.isEmpty())
    assertEquals(0, counting.observations)
  }

  @Test
  fun people_withNobodySignedIn_areNotFollowed() = runTest {
    share("alice", "bar", TENT.position)
    userId = null
    val counting = CountsObservations(liveLocations)

    assertTrue(open(volunteerMap(counting)).people.value.isEmpty())
    assertEquals(0, counting.observations)
  }

  @Test
  fun people_withNoAudience_areNotFollowed() = runTest {
    share("alice", "bar", TENT.position)
    val counting = CountsObservations(liveLocations)

    assertTrue(open(volunteerMap(counting, audience = null)).people.value.isEmpty())
    assertEquals(0, counting.observations)
  }

  @Test
  fun people_measuredAheadOfOurClock_areJustMeasured() = runTest {
    // The volunteer's phone is 3 minutes ahead of ours.
    share("alice", "bar", TENT.position, minutesAgo = -3)

    val alice = open(volunteerMap()).people.value.single()

    assertEquals(0, alice.minutesAgo)
    assertFalse(alice.isStale)
  }

  private val squad =
      FakeTeamRepository(
          listOf(
              team("kitchen", manager = "boss", "me", "alice", "bob"),
              team("gate", manager = "chief", "dave"),
          )
      )

  /** The map of [asUser] in the volunteers' app, with the audience that app picks. */
  private fun teammateMap(
      repository: LiveLocationRepository = liveLocations,
      asUser: String = "me",
      teamRepository: FakeTeamRepository = squad,
  ): MapViewModel {
    userId = asUser
    return MapViewModel(
        EVENT.id,
        events,
        missions,
        { userId },
        clock,
        UTC,
        FakeLocationProvider(),
        liveLocations = repository,
        audience = MapAudiences.volunteerApp(teamRepository, events),
        userRepository = users,
    )
  }

  /** Delegates to [repository], recording the one-person and the whole-team observations. */
  private class CountsReads(private val repository: LiveLocationRepository) :
      LiveLocationRepository by repository {
    val asked = mutableListOf<String>()
    var teamObservations = 0

    override fun followTeamLocations(
        eventId: String,
        teamId: String,
    ): Flow<Synced<List<LiveLocation>>> {
      teamObservations++
      return repository.followTeamLocations(eventId, teamId)
    }

    override fun observeLocation(
        eventId: String,
        teamId: String,
        userId: String,
    ): Flow<LiveLocation?> {
      asked += userId
      return repository.observeLocation(eventId, teamId, userId)
    }
  }

  @Test
  fun people_ofAVolunteer_showTheirTeammatesAndTheirManager() = runTest {
    share("alice", "kitchen", TENT.position)
    share("boss", "kitchen", STAND.position)

    val shown = open(teammateMap()).people.value

    assertEquals(
        listOf("alice" to PersonRole.VOLUNTEER, "boss" to PersonRole.MANAGER),
        shown.map { it.userId to it.role },
    )
    assertEquals(TENT.position, shown.first().position)
    assertEquals("Alice", shown.first().name)
  }

  @Test
  fun people_ofAVolunteer_carryTheTeamTheyAreReadIn() = runTest {
    share("alice", "kitchen", TENT.position)
    share("chief", "gate", STAND.position)
    val bothTeams =
        FakeTeamRepository(
            listOf(
                team("kitchen", manager = "boss", "me", "alice"),
                team("gate", manager = "chief", "me"),
            )
        )

    val shown = open(teammateMap(teamRepository = bothTeams)).people.value

    assertEquals(
        listOf("alice" to listOf("Kitchen team"), "chief" to listOf("Gate team")),
        shown.map { it.userId to it.teams },
    )
  }

  @Test
  fun people_inATeamWithABlankName_haveNoTeam() = runTest {
    share("alice", "kitchen", TENT.position)
    val unnamed =
        FakeTeamRepository(
            listOf(team("kitchen", manager = "boss", "me", "alice").copy(name = " "))
        )

    val alice = open(teammateMap(teamRepository = unnamed)).people.value.single()

    assertTrue(alice.teams.isEmpty())
  }

  @Test
  fun people_ofAVolunteer_leaveOutOtherTeamsAndThemselves() = runTest {
    share("me", "kitchen", TENT.position)
    share("dave", "gate", STAND.position)
    share("chief", "gate", STAND.position)
    share("bob", "kitchen", TENT.position)
    val counting = CountsReads(liveLocations)

    val shown = open(teammateMap(counting)).people.value

    assertEquals(listOf("bob"), shown.map { it.userId })
    assertEquals(setOf("alice", "bob", "boss"), counting.asked.toSet())
    assertEquals(0, counting.teamObservations)
  }

  @Test
  fun people_ofAVolunteer_whoShareNothing_areNotShown() = runTest {
    assertTrue(open(teammateMap()).people.value.isEmpty())
  }

  @Test
  fun people_ofAVolunteer_followATeammateWhoMovesAndOneWhoStops() = runTest {
    share("alice", "kitchen", TENT.position)
    val viewModel = open(teammateMap())

    share("alice", "kitchen", STAND.position)
    assertEquals(STAND.position, viewModel.people.value.single().position)

    liveLocations.currentUserId = "alice"
    liveLocations.removeLocation(EVENT.id, "kitchen")
    assertTrue(viewModel.people.value.isEmpty())
  }

  @Test
  fun people_ofAVolunteer_whoBlockedThem_goAndTheOthersStay() = runTest {
    share("alice", "kitchen", TENT.position)
    share("bob", "kitchen", STAND.position)
    val viewModel = open(teammateMap())
    assertEquals(listOf("alice", "bob"), viewModel.people.value.map { it.userId })

    liveLocations.refuseReading("alice")

    assertEquals(listOf("bob"), viewModel.people.value.map { it.userId })
  }

  @Test
  fun people_ofAVolunteer_refusedAtTheStart_areNotAskedAboutAgain() = runTest {
    share("alice", "kitchen", TENT.position)
    liveLocations.refuseReading("alice")
    val counting = CountsReads(liveLocations)
    val viewModel = open(teammateMap(counting))

    advanceTimeBy(10 * MapViewModel.REFUSED_TEAM_RETRY_MILLIS)
    clock.advance(Duration.ofMinutes(5))
    runCurrent()

    assertTrue(viewModel.people.value.isEmpty())
    assertEquals(1, counting.asked.count { it == "alice" })
  }

  @Test
  fun people_ofAVolunteer_afterAFailure_comeBackOnTheNextTry() = runTest {
    share("alice", "kitchen", TENT.position)
    liveLocations.failure = LiveLocationRepositoryException.Unavailable()
    val viewModel = open(teammateMap())
    assertTrue(viewModel.people.value.isEmpty())

    liveLocations.failure = null
    advanceTimeBy(MapViewModel.RETRY_DELAY_MILLIS + 1)
    runCurrent()

    assertEquals(listOf("alice"), viewModel.people.value.map { it.userId })
  }

  @Test
  fun people_ofAUserWhoManagesATeam_stillReadTheChannelsOfTheirTeams() = runTest {
    share("alice", "kitchen", TENT.position)
    val counting = CountsReads(liveLocations)

    val shown = open(teammateMap(counting, asUser = "boss")).people.value

    assertEquals(listOf("alice"), shown.map { it.userId })
    // The kitchen and the staff channel, where the organizer shares.
    assertEquals(2, counting.teamObservations)
    // The gate's manager, another manager of the event, is read on their own.
    assertEquals(listOf("chief"), counting.asked)
  }

  /** The teams of a manager, "me", of the kitchen, beside the gate and a team with no manager. */
  private val league =
      FakeTeamRepository(
          listOf(
              team("kitchen", manager = "me", "alice"),
              team("gate", manager = "chief", "dave"),
              team("lost", manager = "nobody", "erin").copy(managerId = null),
          )
      )

  /** The map of "me", who manages the kitchen, among the teams of [league]. */
  private fun managerMap(repository: LiveLocationRepository = liveLocations) =
      teammateMap(repository, teamRepository = league)

  @Test
  fun people_ofAManager_showTheOtherTeamsManagersAsManagers() = runTest {
    share("alice", "kitchen", TENT.position)
    share("chief", "gate", STAND.position)

    val shown = open(managerMap()).people.value

    assertEquals(
        listOf("alice" to PersonRole.VOLUNTEER, "chief" to PersonRole.MANAGER),
        shown.map { it.userId to it.role },
    )
    assertEquals(STAND.position, shown.last().position)
  }

  @Test
  fun people_ofAManager_carryTheTeamOfAnotherTeamsManager() = runTest {
    share("chief", "gate", STAND.position)

    val chief = open(managerMap()).people.value.single()

    // Named from the teams already read to find the other managers.
    assertEquals(listOf("Gate team"), chief.teams)
  }

  @Test
  fun people_ofAVolunteer_areReachedInTheTeamTheyShare() = runTest {
    share("alice", "kitchen", TENT.position)
    share("chief", "gate", STAND.position)
    val bothTeams =
        FakeTeamRepository(
            listOf(
                team("kitchen", manager = "boss", "me", "alice"),
                team("gate", manager = "chief", "me"),
            )
        )

    val shown = open(teammateMap(teamRepository = bothTeams)).people.value

    assertEquals(
        listOf(
            "alice" to ChatChannelId.Team(EVENT.id, "kitchen"),
            "chief" to ChatChannelId.Team(EVENT.id, "gate"),
        ),
        shown.map { it.userId to it.channel },
    )
  }

  @Test
  fun people_ofAManager_reachTheirVolunteersInTheirTeamAndOtherManagersInTheAdminChannel() =
      runTest {
        share("alice", "kitchen", TENT.position)
        share("chief", "gate", STAND.position)

        val shown = open(managerMap()).people.value

        // The gate's channel is refused to the kitchen's manager: the admin one is theirs.
        assertEquals(
            listOf(
                "alice" to ChatChannelId.Team(EVENT.id, "kitchen"),
                "chief" to ChatChannelId.Admin(EVENT.id),
            ),
            shown.map { it.userId to it.channel },
        )
      }

  @Test
  fun people_ofAManager_reachTheOrganizerInTheAdminChannel() = runTest {
    share(EVENT.organizerId, LiveLocationTarget.STAFF_CHANNEL, STAND.position)

    val organizer = open(managerMap()).people.value.single()

    assertEquals(ChatChannelId.Admin(EVENT.id), organizer.channel)
  }

  @Test
  fun people_ofAManager_reachTheOrganizerInTheirTeamWhenTheyAreInIt() = runTest {
    val withOrganizer =
        FakeTeamRepository(listOf(team("kitchen", manager = "boss", "alice", EVENT.organizerId)))
    share(EVENT.organizerId, "kitchen", TENT.position, minutesAgo = 2)
    // Newer in the staff channel: the team's channel is still the one to reach them in.
    share(EVENT.organizerId, LiveLocationTarget.STAFF_CHANNEL, STAND.position)

    val shown = open(teammateMap(asUser = "boss", teamRepository = withOrganizer)).people.value

    assertEquals(ChatChannelId.Team(EVENT.id, "kitchen"), shown.single().channel)
  }

  @Test
  fun people_ofAManager_whoJoinAnotherManagersTeam_reachThemInItsChannel() = runTest {
    // The gate has no volunteer: joining it changes neither the people nor the channels read.
    val withAnEmptyGate =
        FakeTeamRepository(
            listOf(team("kitchen", manager = "me", "alice"), team("gate", manager = "chief"))
        )
    share("chief", "gate", STAND.position)
    val viewModel = open(teammateMap(teamRepository = withAnEmptyGate))
    assertEquals(ChatChannelId.Admin(EVENT.id), viewModel.people.value.single().channel)

    withAnEmptyGate.addMember(EVENT.id, "gate", "me")
    clock.advance(Duration.ofMinutes(1))
    runCurrent()

    assertEquals(ChatChannelId.Team(EVENT.id, "gate"), viewModel.people.value.single().channel)
  }

  @Test
  fun people_ofTheOrganizer_areReachedInTheirTeam() = runTest {
    share("alice", "bar", TENT.position)
    share("someone-else", "parking", STAND.position)

    val shown = open(organizerMap()).people.value

    assertEquals(
        listOf(
            "alice" to ChatChannelId.Team(EVENT.id, "bar"),
            "someone-else" to ChatChannelId.Team(EVENT.id, "parking"),
        ),
        shown.map { it.userId to it.channel },
    )
  }

  @Test
  fun people_inTwoTeams_areReachedInTheFirstByNameWhicheverPositionIsNewer() = runTest {
    // Its id comes after the bar's, its name before: the name decides, as the card lists them.
    teams.createTeam(team("zeta", manager = USER, "alice").copy(name = "Aid team"))
    share("alice", "zeta", STAND.position, minutesAgo = 2)
    share("alice", "bar", STAND.position, minutesAgo = 1)
    val viewModel = open(volunteerMap())
    assertEquals(ChatChannelId.Team(EVENT.id, "zeta"), viewModel.people.value.single().channel)

    share("alice", "zeta", STAND.position)
    runCurrent()

    assertEquals(ChatChannelId.Team(EVENT.id, "zeta"), viewModel.people.value.single().channel)
  }

  @Test
  fun people_inATeamWithABlankName_areReachedInTheirNamedTeamFirst() = runTest {
    // Its id comes before the bar's, but the card does not list it.
    teams.createTeam(team("aaa", manager = USER, "alice").copy(name = " "))
    share("alice", "aaa", STAND.position)
    share("alice", "bar", STAND.position)

    val alice = open(volunteerMap()).people.value.single()

    assertEquals(listOf("Bar team"), alice.teams)
    assertEquals(ChatChannelId.Team(EVENT.id, "bar"), alice.channel)
  }

  @Test
  fun people_ofTheOrganizer_inTwoTeams_areReachedInTheFirstById() = runTest {
    // The organizer's map reads no team name: the ids decide.
    teams.createTeam(team("aaa", manager = USER, "alice").copy(name = "Zoo team"))
    share("alice", "bar", STAND.position)
    share("alice", "aaa", STAND.position)

    val alice = open(organizerMap()).people.value.single()

    assertEquals(ChatChannelId.Team(EVENT.id, "aaa"), alice.channel)
  }

  @Test
  fun people_ofAManager_leaveOutTheOtherTeamsVolunteers() = runTest {
    share("dave", "gate", STAND.position)
    share("erin", "lost", TENT.position)

    assertTrue(open(managerMap()).people.value.isEmpty())
  }

  @Test
  fun people_ofAManager_readTheOtherManagersOneByOne() = runTest {
    val counting = CountsReads(liveLocations)

    open(managerMap(counting))

    // The kitchen and the staff channel, where the organizer shares, are read whole; the gate
    // only for its manager, and the team without one not at all.
    assertEquals(2, counting.teamObservations)
    assertEquals(listOf("chief"), counting.asked)
  }

  @Test
  fun people_ofAManagerAlsoInAnotherTeam_readThatTeamsManagerOnce() = runTest {
    val mixed =
        FakeTeamRepository(
            listOf(
                team("kitchen", manager = "me", "alice"),
                team("gate", manager = "chief", "me", "dave"),
            )
        )
    val counting = CountsReads(liveLocations)

    open(teammateMap(counting, teamRepository = mixed))

    // The gate is read as the user's team, whose manager is one of its people: never twice.
    assertEquals(listOf("chief", "dave"), counting.asked.sorted())
  }

  @Test
  fun people_ofAVolunteer_neverReadTheOtherManagers() = runTest {
    share("chief", "gate", STAND.position)
    val counting = CountsReads(liveLocations)

    val shown = open(teammateMap(counting)).people.value

    assertTrue(shown.isEmpty())
    assertFalse("chief" in counting.asked)
  }

  @Test
  fun people_ofAManager_showAReplacedManagerAfterTheNextRefresh() = runTest {
    share("chief", "gate", STAND.position)
    share("deputy", "gate", TENT.position)
    val viewModel = open(managerMap())
    assertEquals(listOf("chief"), viewModel.people.value.map { it.userId })

    league.setManager(EVENT.id, "gate", "deputy")
    clock.advance(Duration.ofMinutes(1))
    runCurrent()

    assertEquals(listOf("deputy"), viewModel.people.value.map { it.userId })
  }

  @Test
  fun people_ofAManager_whoseOtherManagerIsRefused_keepTheirVolunteers() = runTest {
    share("alice", "kitchen", TENT.position)
    share("chief", "gate", STAND.position)
    val refusing =
        object : LiveLocationRepository by liveLocations {
          override fun observeLocation(
              eventId: String,
              teamId: String,
              userId: String,
          ): Flow<LiveLocation?> = flow { throw LiveLocationRepositoryException.PermissionDenied() }
        }

    val shown = open(managerMap(refusing)).people.value

    assertEquals(listOf("alice"), shown.map { it.userId })
  }

  @Test
  fun people_ofAManagerWhoVolunteersInAnotherTeam_showBothTeams() = runTest {
    val mixed =
        FakeTeamRepository(
            listOf(
                team("kitchen", manager = "me", "alice", "chief"),
                team("gate", manager = "chief", "me", "dave"),
            )
        )
    share("alice", "kitchen", TENT.position)
    share("dave", "gate", STAND.position)
    share("chief", "gate", STAND.position)
    val counting = CountsReads(liveLocations)

    val shown = open(teammateMap(counting, teamRepository = mixed)).people.value

    // The chief, a volunteer of the kitchen, keeps the role of the gate's manager.
    assertEquals(
        listOf(
            "alice" to PersonRole.VOLUNTEER,
            "chief" to PersonRole.MANAGER,
            "dave" to PersonRole.VOLUNTEER,
        ),
        shown.map { it.userId to it.role },
    )
    // The kitchen and the staff channel are read whole, as their manager may, and the gate one
    // person at a time.
    assertEquals(2, counting.teamObservations)
    assertEquals(setOf("chief", "dave"), counting.asked.toSet())
  }

  @Test
  fun people_ofAUserInNoTeam_readNothing() = runTest {
    val counting = CountsReads(liveLocations)

    assertTrue(open(teammateMap(counting, asUser = "stranger")).people.value.isEmpty())
    assertTrue(counting.asked.isEmpty())
    assertEquals(0, counting.teamObservations)
  }

  @Test
  fun missions_ofAVolunteer_showOnlyTheirTeamsAndTheGeneralOnes() = runTest {
    missions.createMission(mission("Kitchen", 9, 10, STAND).copy(teamId = "kitchen"))
    missions.createMission(mission("Gate", 10, 11, TENT).copy(teamId = "gate"))
    missions.createMission(mission("General", 11, 12, TENT))

    assertEquals(listOf("Kitchen", "General"), teammateMap().markerTitles())
  }

  @Test
  fun people_ofAManager_whenTheOrganizerIsInTheirTeam_showThemAsTheOrganizer() = runTest {
    val withOrganizer =
        FakeTeamRepository(listOf(team("kitchen", manager = "boss", "alice", EVENT.organizerId)))
    share(EVENT.organizerId, "kitchen", TENT.position, minutesAgo = 2)
    share(EVENT.organizerId, LiveLocationTarget.STAFF_CHANNEL, STAND.position)

    val shown = open(teammateMap(asUser = "boss", teamRepository = withOrganizer)).people.value

    // Read in both channels, they are shown once, at their latest position.
    assertEquals(
        listOf(EVENT.organizerId to PersonRole.ORGANIZER),
        shown.map { it.userId to it.role },
    )
    assertEquals(STAND.position, shown.single().position)
  }

  @Test
  fun volunteerApp_readEachMinute_readsTheOrganizerOnce() = runTest {
    val counting = CountsEvents(events)
    val source = MapAudiences.volunteerApp(squad, counting)

    repeat(3) {
      assertEquals(PersonRole.ORGANIZER, source.of(EVENT.id, "boss").people[EVENT.organizerId])
    }

    assertEquals(1, counting.reads)
  }

  @Test
  fun staff_ofAnEventNotFound_readsItAgainTheNextTime() = runTest {
    events.events.clear()
    val counting = CountsEvents(events)
    val source = MapAudiences.staff(teams, counting)

    // The bar and the stage, and the parking for its manager, but no staff channel.
    repeat(2) {
      assertEquals(setOf("bar", "stage", "parking"), source.of(EVENT.id, USER).channels.keys)
    }

    assertEquals(2, counting.reads)
  }

  @Test
  fun volunteer_ofATeamTheyManageThemselves_leavesThemselvesOut() = runTest {
    val alone = FakeTeamRepository(listOf(team("solo", manager = "me", "me", "alice")))

    val audience = MapAudiences.volunteer(alone).of(EVENT.id, "me")

    assertEquals(mapOf("alice" to PersonRole.VOLUNTEER), audience.people)
    assertEquals(mapOf("solo" to setOf("alice")), audience.channels)
  }

  @Test
  fun volunteer_inTwoTeams_keepsTheRoleOfAManager() = runTest {
    val both =
        FakeTeamRepository(
            listOf(
                team("a", manager = "boss", "me", "alice"),
                team("b", manager = "carol", "me", "boss"),
            )
        )

    val audience = MapAudiences.volunteer(both).of(EVENT.id, "me")

    assertEquals(PersonRole.MANAGER, audience.people["boss"])
    assertEquals(PersonRole.MANAGER, audience.people["carol"])
    assertEquals(PersonRole.VOLUNTEER, audience.people["alice"])
    assertEquals(setOf("a", "b"), audience.readOneByOne)
  }

  @Test
  fun people_ofAManager_showTheOrganizerReadInTheStaffChannel() = runTest {
    share("alice", "kitchen", TENT.position)
    share(EVENT.organizerId, LiveLocationTarget.STAFF_CHANNEL, STAND.position)

    val people = open(teammateMap(asUser = "boss")).people.value

    assertEquals(
        listOf("alice" to PersonRole.VOLUNTEER, EVENT.organizerId to PersonRole.ORGANIZER),
        people.map { it.userId to it.role },
    )
    assertEquals(STAND.position, people.last().position)
  }

  @Test
  fun people_ofTheOrganizerReadInTheStaffChannel_haveNoTeam() = runTest {
    share("alice", "kitchen", TENT.position)
    share(EVENT.organizerId, LiveLocationTarget.STAFF_CHANNEL, STAND.position)

    val people = open(teammateMap(asUser = "boss")).people.value

    // The staff channel is no team, so the organizer's card has no team line.
    assertEquals(
        listOf("alice" to listOf("Kitchen team"), EVENT.organizerId to emptyList()),
        people.map { it.userId to it.teams },
    )
  }

  @Test
  fun people_ofAVolunteer_neverReadTheStaffChannel() = runTest {
    share(EVENT.organizerId, LiveLocationTarget.STAFF_CHANNEL, STAND.position)
    val counting = CountsReads(liveLocations)

    assertTrue(open(teammateMap(counting)).people.value.isEmpty())
    assertEquals(0, counting.teamObservations)
    assertFalse(EVENT.organizerId in counting.asked)
  }

  @Test
  fun people_ofAManagerWhoIsTheOrganizer_doNotReadTheStaffChannel() = runTest {
    val organizing =
        FakeTeamRepository(listOf(team("kitchen", manager = EVENT.organizerId, "alice")))
    share(EVENT.organizerId, LiveLocationTarget.STAFF_CHANNEL, STAND.position)
    val counting = CountsObservations(liveLocations)

    val viewModel =
        open(teammateMap(counting, asUser = EVENT.organizerId, teamRepository = organizing))

    assertTrue(viewModel.people.value.isEmpty())
    assertEquals(listOf("kitchen"), counting.teamIds)
  }

  @Test
  fun people_ofAManager_whenTheStaffChannelIsRefused_keepTheirVolunteers() = runTest {
    share("alice", "kitchen", TENT.position)
    share(EVENT.organizerId, LiveLocationTarget.STAFF_CHANNEL, STAND.position)
    val refusing =
        FailsTeam(
            liveLocations,
            LiveLocationTarget.STAFF_CHANNEL,
            LiveLocationRepositoryException.PermissionDenied(),
        )
    val viewModel = open(teammateMap(refusing, asUser = "boss"))
    assertEquals(listOf("alice", EVENT.organizerId), viewModel.people.value.map { it.userId })

    refusing.fail()
    runCurrent()

    assertEquals(listOf("alice"), viewModel.people.value.map { it.userId })
  }

  /** Opens the map as the screen does, following whether the positions can be read too. */
  private fun TestScope.openWithNotice(viewModel: MapViewModel): MapViewModel {
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      viewModel.peopleUnreadable.collect {}
    }
    return open(viewModel)
  }

  /** Lets the grace of [MapViewModel.peopleUnreadable] pass. */
  private fun TestScope.waitForTheGrace() {
    advanceTimeBy(MapViewModel.OFFLINE_GRACE_MILLIS + 1)
    runCurrent()
  }

  @Test
  fun peopleUnreadable_fromTheCache_saysSoAfterTheGrace() = runTest {
    share("alice", "bar", TENT.position)
    val viewModel = openWithNotice(volunteerMap())

    // Offline: the positions come from the cache.
    liveLocations.fromCache.value = true
    runCurrent()
    // Not at once: the cache also answers for a moment on every opening.
    assertFalse(viewModel.peopleUnreadable.value)
    waitForTheGrace()

    assertTrue(viewModel.peopleUnreadable.value)
    assertEquals("alice", viewModel.people.value.single().userId)
  }

  @Test
  fun peopleUnreadable_whileTheReadFails_staysAfterThePositionsAgeOut() = runTest {
    share("alice", "bar", TENT.position, minutesAgo = 8)
    val viewModel = openWithNotice(volunteerMap())

    teams.failure = IllegalStateException("offline")
    clock.advance(Duration.ofMinutes(1))
    waitForTheGrace()
    assertTrue(viewModel.peopleUnreadable.value)
    clock.advance(Duration.ofMinutes(60))
    runCurrent()

    // The map is empty, and still says why.
    assertTrue(viewModel.people.value.isEmpty())
    assertTrue(viewModel.peopleUnreadable.value)
  }

  @Test
  fun peopleUnreadable_onceReadAgain_isFalse() = runTest {
    share("alice", "bar", TENT.position)
    val viewModel = openWithNotice(volunteerMap())
    liveLocations.fromCache.value = true
    waitForTheGrace()
    assertTrue(viewModel.peopleUnreadable.value)

    liveLocations.fromCache.value = false
    runCurrent()

    assertFalse(viewModel.peopleUnreadable.value)
  }

  @Test
  fun peopleUnreadable_whenTheFirstAudienceReadFails_saysSo() = runTest {
    // Offline on a cold start: the audience was never read, so nobody knows the map follows
    // nobody.
    teams.failure = IllegalStateException("offline")

    val viewModel = openWithNotice(volunteerMap())
    waitForTheGrace()

    assertTrue(viewModel.peopleUnreadable.value)
  }

  @Test
  fun peopleUnreadable_withNoChannel_isFalse() = runTest {
    // A volunteer who manages no team follows nobody: a failure hides no position.
    userId = "dave"
    val viewModel = openWithNotice(volunteerMap())

    teams.failure = IllegalStateException("offline")
    clock.advance(Duration.ofMinutes(1))
    waitForTheGrace()

    assertFalse(viewModel.peopleUnreadable.value)
  }

  @Test
  fun peopleUnreadable_whenAChannelIsRefused_isFalse() = runTest {
    liveLocations.failure = LiveLocationRepositoryException.PermissionDenied()

    val viewModel = openWithNotice(volunteerMap())
    waitForTheGrace()

    assertFalse(viewModel.peopleUnreadable.value)
  }

  @Test
  fun peopleUnreadable_afterLeavingTheMap_isFalse() = runTest {
    share("alice", "bar", TENT.position)
    val viewModel = volunteerMap()
    val screen =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
          launch { viewModel.people.collect {} }
          viewModel.peopleUnreadable.collect {}
        }
    runCurrent()
    liveLocations.fromCache.value = true
    waitForTheGrace()
    assertTrue(viewModel.peopleUnreadable.value)

    screen.cancel()
    advanceTimeBy(MapViewModel.STOP_TIMEOUT_MILLIS + 1)

    // Coming back must not say so before the new read.
    assertFalse(viewModel.peopleUnreadable.value)
  }

  /** The id and the role of each person of this map, by id. */
  private fun MapViewModel.roles() = people.value.map { it.userId to it.role }

  @Test
  fun missions_ofTheOrganizer_showEveryMission() = runTest {
    missionsOfEachTeam()

    assertEquals(
        listOf("Bar", "Stage", "Parking", "General", "Parking for Alice"),
        organizerMap().markerTitles(),
    )
  }

  @Test
  fun missions_ofTheOrganizer_whenTheTeamsAreUnavailable_stillShowEveryMission() = runTest {
    missionsOfEachTeam()
    teams.failure = TeamRepositoryException.Unavailable()

    val viewModel = organizerMap()

    assertNull(viewModel.uiState.value.error)
    assertEquals(
        listOf("Bar", "Stage", "Parking", "General", "Parking for Alice"),
        viewModel.markerTitles(),
    )
  }

  @Test
  fun people_ofTheOrganizer_showEveryTeamsVolunteersAndManagers() = runTest {
    share("alice", "bar", TENT.position)
    share("carol", "stage", STAND.position)
    share("dave", "parking", STAND.position)
    share(USER, "bar", TENT.position)
    share("someone-else", "parking", STAND.position)

    assertEquals(
        listOf(
            "alice" to PersonRole.VOLUNTEER,
            "carol" to PersonRole.VOLUNTEER,
            "dave" to PersonRole.VOLUNTEER,
            "someone-else" to PersonRole.MANAGER,
            USER to PersonRole.MANAGER,
        ),
        open(organizerMap()).roles(),
    )
  }

  @Test
  fun people_ofTheOrganizer_managerOfOneTeamAndVolunteerOfAnother_keepsTheManagerRole() = runTest {
    teams.addMember(EVENT.id, "parking", USER)
    share(USER, "parking", STAND.position)

    assertEquals(listOf(USER to PersonRole.MANAGER), open(organizerMap()).roles())
  }

  @Test
  fun people_ofTheOrganizer_leaveOutThemselfAndThoseWhoShareNothing() = runTest {
    teams.addMember(EVENT.id, "bar", EVENT.organizerId)
    share(EVENT.organizerId, "bar", TENT.position)
    share("alice", "bar", TENT.position)

    // Bob, in the bar too, shares nothing.
    assertEquals(listOf("alice" to PersonRole.VOLUNTEER), open(organizerMap()).roles())
  }

  @Test
  fun people_ofTheOrganizer_leaveOutAnotherEventsStaff() = runTest {
    val otherEvent = "event-2"
    val otherTeam =
        teams.createTeam(team("other", manager = "zoe", "yann").copy(eventId = otherEvent)).value
    liveLocations.currentUserId = "yann"
    liveLocations.shareLocation(otherEvent, otherTeam.id, TENT.position, clock.now())
    share("alice", "bar", TENT.position)

    assertEquals(listOf("alice" to PersonRole.VOLUNTEER), open(organizerMap()).roles())
  }

  @Test
  fun people_ofTheOrganizer_showATeamAddedAfterTheNextRefresh() = runTest {
    val viewModel = open(organizerMap())
    assertTrue(viewModel.people.value.isEmpty())

    val added = teams.createTeam(team("first-aid", manager = "frank", "gina")).value
    share("frank", added.id, TENT.position)
    share("gina", added.id, STAND.position)
    clock.advance(Duration.ofMinutes(1))
    runCurrent()

    assertEquals(
        listOf("frank" to PersonRole.MANAGER, "gina" to PersonRole.VOLUNTEER),
        viewModel.roles(),
    )
  }

  @Test
  fun people_ofTheOrganizer_followAReplacedManagerAfterTheNextRefresh() = runTest {
    share("someone-else", "parking", STAND.position)
    share("hugo", "parking", TENT.position)
    val viewModel = open(organizerMap())
    assertEquals(listOf("someone-else" to PersonRole.MANAGER), viewModel.roles())

    teams.setManager(EVENT.id, "parking", "hugo")
    clock.advance(Duration.ofMinutes(1))
    runCurrent()

    // The manager replaced goes back among the team's volunteers.
    assertEquals(
        listOf("hugo" to PersonRole.MANAGER, "someone-else" to PersonRole.VOLUNTEER),
        viewModel.roles(),
    )
  }

  /**
   * Delegates to [repository], counting the team observations started and still running, and
   * recording the teams observed.
   */
  private class CountsObservations(private val repository: LiveLocationRepository) :
      LiveLocationRepository by repository {
    var observations = 0
    var active = 0
    val teamIds = mutableListOf<String>()

    override fun followTeamLocations(
        eventId: String,
        teamId: String,
    ): Flow<Synced<List<LiveLocation>>> = flow {
      observations++
      teamIds += teamId
      active++
      try {
        emitAll(repository.followTeamLocations(eventId, teamId))
      } finally {
        active--
      }
    }
  }

  /** Delegates to [repository], counting the events read. */
  private class CountsEvents(private val repository: EventRepository) :
      EventRepository by repository {
    var reads = 0

    override suspend fun getEvent(eventId: String): Event? {
      reads++
      return repository.getEvent(eventId)
    }
  }

  /** Delegates to [repository], recording the users whose profile is read, in order. */
  private class CountsProfiles(private val repository: UserRepository) :
      UserRepository by repository {
    val asked = mutableListOf<String>()

    override suspend fun getPublicProfile(uid: String): PublicProfile? {
      asked += uid
      return repository.getPublicProfile(uid)
    }
  }

  /**
   * Delegates to [repository], except that the observation of [teamId] running when [fail] is
   * called fails with [failure]. Later observations of it work again, like a connection that comes
   * back.
   */
  private class FailsTeam(
      private val repository: LiveLocationRepository,
      private val teamId: String,
      private val failure: Exception,
  ) : LiveLocationRepository by repository {
    /** How many times [teamId] was observed. */
    var observations = 0
    private var trigger: CompletableDeferred<Unit>? = CompletableDeferred()

    fun fail() {
      trigger?.complete(Unit)
    }

    override fun followTeamLocations(
        eventId: String,
        teamId: String,
    ): Flow<Synced<List<LiveLocation>>> =
        if (teamId != this.teamId) repository.followTeamLocations(eventId, teamId)
        else
            flow {
              observations++
              val failing = trigger
              coroutineScope {
                if (failing != null) {
                  launch {
                    failing.await()
                    trigger = null
                    throw failure
                  }
                }
                emitAll(repository.followTeamLocations(eventId, teamId))
              }
            }
  }

  private fun team(id: String, manager: String, vararg members: String) =
      Team(
          id = id,
          eventId = EVENT.id,
          name = "${id.replaceFirstChar { it.uppercase() }} team",
          description = "",
          icon = "",
          managerId = manager,
          memberIds = members.toList(),
          createdAt = DAY,
      )

  private fun mission(
      title: String,
      startHour: Int,
      endHour: Int,
      at: Place?,
      assignees: List<String> = emptyList(),
  ) =
      Mission(
          eventId = EVENT.id,
          title = title,
          description = "",
          volunteersNeeded = 2,
          startAt = DAY.plusSeconds(startHour * 3600L),
          endAt = DAY.plusSeconds(endHour * 3600L),
          location = at?.location,
          assigneeIds = assignees,
          createdAt = DAY,
      )

  /**
   * A place of these tests. Its [position] is never null, unlike the one of the [MissionLocation]
   * it builds, so the fixtures can give a point wherever they need one.
   */
  private data class Place(val address: String, val position: GeoPosition) {
    val location = MissionLocation(address, position)
  }

  private companion object {
    const val USER = "volunteer"
    val DAY: Instant = Instant.parse("2026-06-01T00:00:00Z")
    val NOON: Instant = DAY.plusSeconds(12 * 3600L)
    val TENT = Place("Tent", GeoPosition(46.521, 6.571))
    val STAND = Place("Stand", GeoPosition(46.519, 6.569))
    val EVENT =
        Event(
            id = "event-1",
            organizerId = "organizer",
            title = "City Marathon",
            description = "",
            type = EventType.SPORT,
            startAt = DAY,
            endAt = DAY.plusSeconds(86_400),
            location = EventLocation("Place Bellecour", GeoPosition(46.52, 6.57)),
            createdAt = DAY,
        )
  }
}
