// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.overview

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.Saved
import com.swent.shifter.model.Synced
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.EventRepositoryException
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.model.mission.AssigneeCandidates
import com.swent.shifter.model.mission.AssigneeOption
import com.swent.shifter.model.mission.FakeMissionRepository
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionRepository
import com.swent.shifter.model.mission.MissionRepositoryException
import com.swent.shifter.model.schedule.TimeSlot
import com.swent.shifter.model.sync.FakeSyncTimeRepository
import com.swent.shifter.model.sync.SyncScope
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.theme.FakeThemeRepository
import com.swent.shifter.model.time.clockReading
import com.swent.shifter.model.user.FakeAccountLocalData
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.PublicProfile
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.UserRepositoryException
import com.swent.shifter.ui.mission.AssignState
import io.mockk.mockk
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OrganizerOverviewViewModelTest {

  private val dispatcher = StandardTestDispatcher()
  private val eventId = "event-1"
  private val start = Instant.parse("2027-06-20T08:00:00Z")
  private var clock: Instant = start

  /** The organizer signed in, null once nobody is. */
  private var signedIn: String? = ORGANIZER

  /** Where the ViewModel keeps when the event last synced. */
  private val syncTimes = FakeSyncTimeRepository()

  /** The repositories a factory takes, with [missionRepository] and [eventRepository]. */
  private fun repositories(missionRepository: MissionRepository, eventRepository: EventRepository) =
      RepositoryProvider(
          mockk(),
          eventRepository,
          users,
          mockk(),
          missionRepository,
          teams,
          mockk(),
          mockk(),
          mockk(),
          mockk(),
          mockk(),
          mockk(),
          mockk(),
          mockk(),
          FakeAccountLocalData(),
          mockk(),
          syncTimes,
          FakeThemeRepository(),
      )

  private suspend fun storedSyncTime(): Instant? =
      syncTimes.lastSynced(ORGANIZER, SyncScope.Event(eventId)).first()

  private lateinit var missions: FakeMissionRepository
  private lateinit var repository: SlowMissionRepository
  private lateinit var teams: FakeTeamRepository
  private lateinit var events: FakeEventRepository
  private lateinit var eventReads: SlowEventRepository
  private lateinit var users: FlakyUserRepository
  private lateinit var viewModel: OrganizerOverviewViewModel

  /** Who may be assigned to a mission of each team; null is "General". */
  private var candidatesByTeam =
      mapOf(
          "logistics" to
              listOf(
                  AssigneeOption("ana", "Ana", shifts = null),
                  AssigneeOption("ben", "Ben", shifts = null),
              ),
          null to listOf(AssigneeOption("eva", "Eva", shifts = null)),
      )

  /** Thrown by every load of the candidates when set. */
  private var candidatesFailure: Exception? = null

  private val candidates = AssigneeCandidates { _, teamId ->
    candidatesFailure?.let { throw it }
    candidatesByTeam[teamId].orEmpty()
  }

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    missions = FakeMissionRepository(clockReading { clock })
    repository = SlowMissionRepository(missions)
    teams =
        FakeTeamRepository(
            listOf(team("logistics", "Logistics"), team("bar", "Bar"), team("other", "Other", "x"))
        )
    events = FakeEventRepository().apply { this.events += event() }
    eventReads = SlowEventRepository(events)
    users =
        FlakyUserRepository(
            FakeUserRepository(listOf(user("ana", "Ana"), user("ben", "Ben"), user("left", "Lea")))
        )
  }

  private fun user(uid: String, name: String) =
      User(uid = uid, displayName = name, email = "$uid@example.com")

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun team(id: String, name: String, eventId: String = this.eventId) =
      Team(
          id = id,
          eventId = eventId,
          name = name,
          description = "",
          icon = "truck",
          createdAt = start,
      )

  private fun event() =
      Event(
          id = eventId,
          organizerId = "organizer-1",
          title = "Paléo Festival",
          description = "",
          type = EventType.MUSIC,
          startAt = start,
          endAt = start.plus(Duration.ofDays(1)),
          location = EventLocation("Nyon"),
          joinCode = "ABC234",
          createdAt = start,
      )

  /** Adds a mission starting [hour] hours after [start], so tests control the order. */
  private suspend fun addMission(
      title: String,
      teamId: String?,
      hour: Long,
      eventId: String = this.eventId,
      volunteersNeeded: Int = 1,
      assigneeIds: List<String> = emptyList(),
  ) =
      missions
          .createMission(
              Mission(
                  eventId = eventId,
                  title = title,
                  description = "",
                  teamId = teamId,
                  volunteersNeeded = volunteersNeeded,
                  startAt = start.plus(Duration.ofHours(hour)),
                  endAt = start.plus(Duration.ofHours(hour + 1)),
                  assigneeIds = assigneeIds,
                  createdAt = start,
              )
          )
          .value

  private val assigning: AssignState?
    get() = viewModel.uiState.value.assigning

  private fun TestScope.open() {
    create()
    advanceUntilIdle()
  }

  /** Creates the ViewModel, its load still running. */
  private fun create(missionRepository: MissionRepository = repository) {
    viewModel =
        OrganizerOverviewViewModel(
            eventId,
            missionRepository,
            teams,
            candidates,
            eventReads,
            users,
            currentUserId = { signedIn },
            syncTimes = syncTimes,
            now = { clock },
        )
  }

  @Test
  fun init_startsLoading() {
    viewModel =
        OrganizerOverviewViewModel(
            eventId,
            missions,
            teams,
            candidates,
            events,
            users,
            { signedIn },
            syncTimes,
        )

    assertTrue(viewModel.uiState.value.isLoading)
  }

  @Test
  fun init_loadsTheEventsTeamsAndItsMissionsByStartTime() = runTest {
    addMission("Serve drinks", "bar", hour = 3)
    addMission("Set up", "logistics", hour = 1)
    addMission("Welcome", null, hour = 2)
    addMission("Elsewhere", null, hour = 0, eventId = "event-2")

    open()

    val state = viewModel.uiState.value
    assertFalse(state.isLoading)
    assertFalse(state.loadFailed)
    assertEquals(
        listOf(OverviewTeam("logistics", "Logistics"), OverviewTeam("bar", "Bar")),
        state.teams,
    )
    assertEquals(listOf("Set up", "Welcome", "Serve drinks"), state.missions.map { it.title })
    assertEquals(
        listOf("Logistics", null, "Bar"),
        state.missions.map { state.teamName(it.teamId) },
    )
  }

  @Test
  fun init_writesThePublicCardsOfTheEventOnce() = runTest {
    open()
    viewModel.refresh()
    advanceUntilIdle()

    assertEquals(listOf(eventId), teams.publicCardsEnsured)
  }

  @Test
  fun init_whenThePublicCardsFail_stillShowsTheTeamsAndMissions() = runTest {
    addMission("Set up", "logistics", hour = 1)
    teams.publicCardsFailure = TeamRepositoryException.PermissionDenied()

    open()

    val state = viewModel.uiState.value
    assertFalse(state.loadFailed)
    assertEquals(
        listOf(OverviewTeam("logistics", "Logistics"), OverviewTeam("bar", "Bar")),
        state.teams,
    )
    assertEquals(listOf("Set up"), state.missions.map { it.title })
  }

  @Test
  fun init_saysWhichMissionsWaitToBeSynced() = runTest {
    missions.offline = true
    addMission("Set up", "logistics", hour = 1)
    missions.offline = false
    addMission("Serve drinks", "bar", hour = 2)

    open()

    assertEquals(
        listOf("Set up" to true, "Serve drinks" to false),
        viewModel.uiState.value.missions.map { it.title to it.pending },
    )
  }

  @Test
  fun init_loadsTheNamesOfThePeopleAssigned() = runTest {
    addMission("Set up", "logistics", hour = 1, volunteersNeeded = 2, assigneeIds = listOf("ana"))
    addMission("Serve drinks", "bar", hour = 2, assigneeIds = listOf("ben"))
    addMission("Welcome", null, hour = 3)

    open()

    assertEquals(mapOf("ana" to "Ana", "ben" to "Ben"), viewModel.uiState.value.assigneeNames)
  }

  @Test
  fun init_withAProfileThatCannotBeRead_stillShowsTheMissionsAndTheOtherNames() = runTest {
    addMission(
        "Set up",
        "logistics",
        hour = 1,
        volunteersNeeded = 3,
        assigneeIds = listOf("ana", "gone", "broken"),
    )
    users.unreadable += "broken"

    open()

    val state = viewModel.uiState.value
    assertFalse(state.loadFailed)
    assertEquals(listOf("Set up"), state.missions.map { it.title })
    // No profile: a null name. Not read: no entry. The screen says "unknown" for both.
    assertEquals(mapOf("ana" to "Ana", "gone" to null), state.assigneeNames)
  }

  @Test
  fun refresh_readsTheNamesAgain() = runTest {
    addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ana"))
    open()
    users.fake.users["ana"] = user("ana", "Ana Lima")

    viewModel.refresh()
    advanceUntilIdle()

    assertEquals(mapOf("ana" to "Ana Lima"), viewModel.uiState.value.assigneeNames)
  }

  @Test
  fun refresh_withAProfileNoLongerReadable_keepsTheNameReadBefore() = runTest {
    addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ana"))
    open()
    users.unreadable += "ana"

    viewModel.refresh()
    advanceUntilIdle()

    assertEquals(mapOf("ana" to "Ana"), viewModel.uiState.value.assigneeNames)
  }

  @Test
  fun refresh_afterSomeoneWasUnassigned_dropsTheirName() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ana"))
    open()
    missions.updateAssignees(eventId, mission.id, listOf("ben"))

    viewModel.refresh()
    advanceUntilIdle()

    assertEquals(mapOf("ben" to "Ben"), viewModel.uiState.value.assigneeNames)
  }

  @Test
  fun teamName_ofAnUnknownTeam_isNull() = runTest {
    addMission("Orphan", "deleted", hour = 1)

    open()

    val state = viewModel.uiState.value
    assertEquals("deleted", state.missions.single().teamId)
    assertNull(state.teamName("deleted"))
  }

  @Test
  fun selectTeam_listsOnlyItsMissions() = runTest {
    addMission("Set up", "logistics", hour = 1)
    addMission("Serve drinks", "bar", hour = 2)
    addMission("Welcome", null, hour = 3)
    open()

    viewModel.selectTeam("bar")

    val state = viewModel.uiState.value
    assertEquals("bar", state.selectedTeamId)
    assertEquals(listOf("Serve drinks"), state.visibleMissions.map { it.title })
  }

  @Test
  fun selectTeam_withAll_listsEveryMissionAgain() = runTest {
    addMission("Set up", "logistics", hour = 1)
    addMission("Serve drinks", "bar", hour = 2)
    open()
    viewModel.selectTeam("bar")

    viewModel.selectTeam(null)

    assertNull(viewModel.uiState.value.selectedTeamId)
    assertEquals(2, viewModel.uiState.value.visibleMissions.size)
  }

  @Test
  fun selectTeam_withUnknownTeam_isIgnored() = runTest {
    open()
    viewModel.selectTeam("bar")

    viewModel.selectTeam("other")

    assertEquals("bar", viewModel.uiState.value.selectedTeamId)
  }

  @Test
  fun selectTeam_whenTheTeamsComeFromTheCacheWithoutIt_keepsTheTeam() = runTest {
    addMission("Set up", "logistics", hour = 1)
    addMission("Serve drinks", "bar", hour = 2)
    open()
    viewModel.selectTeam("bar")

    // The connection is lost and the cache answers first without them, as after the app was in
    // the background.
    val backendTeams = teams.teams.toList()
    teams.teams.clear()
    teams.fromCache = true
    teams.teamsChanged()
    advanceUntilIdle()
    val cached = viewModel.uiState.value
    assertTrue(cached.teams.isEmpty())
    assertEquals("bar", cached.selectedTeamId)
    assertEquals(listOf("Serve drinks"), cached.visibleMissions.map { it.title })

    teams.teams += backendTeams
    teams.fromCache = false
    teams.teamsChanged()
    advanceUntilIdle()

    assertEquals(listOf("Serve drinks"), viewModel.uiState.value.visibleMissions.map { it.title })
  }

  @Test
  fun selectTeam_whenTheBackendNoLongerListsTheTeam_clearsIt() = runTest {
    open()
    viewModel.selectTeam("bar")

    // Teams from the cache may simply be missing it.
    teams.teams.removeAll { it.id == "bar" }
    teams.fromCache = true
    teams.teamsChanged()
    advanceUntilIdle()
    assertEquals("bar", viewModel.uiState.value.selectedTeamId)

    teams.fromCache = false
    advanceUntilIdle()

    assertNull(viewModel.uiState.value.selectedTeamId)
  }

  @Test
  fun openTeam_onCachedTeamsWithoutIt_isKeptOnceTheBackendListsThem() = runTest {
    addMission("Set up", "logistics", hour = 1)
    addMission("Serve drinks", "bar", hour = 2)
    val backendTeams = teams.teams.toList()
    teams.teams.clear()
    teams.fromCache = true
    open()

    // As a notification about the Bar team asks, with the cached teams already shown.
    viewModel.openTeam("bar")
    assertEquals("bar", viewModel.uiState.value.selectedTeamId)

    teams.teams += backendTeams
    teams.fromCache = false
    teams.teamsChanged()
    advanceUntilIdle()

    assertEquals(listOf("Serve drinks"), viewModel.uiState.value.visibleMissions.map { it.title })
  }

  @Test
  fun openTeam_whileTheTeamsLoad_isKeptOnceTheyAreRead() = runTest {
    addMission("Set up", "logistics", hour = 1)
    addMission("Serve drinks", "bar", hour = 2)
    create()

    // As a notification about the Bar team asks, before the teams are read.
    viewModel.openTeam("bar")
    advanceUntilIdle()

    assertEquals(listOf("Serve drinks"), viewModel.uiState.value.visibleMissions.map { it.title })
  }

  @Test
  fun openTeam_ofATeamNotInTheEvent_isDroppedByTheLoad() = runTest {
    create()

    viewModel.openTeam("deleted")
    advanceUntilIdle()

    assertNull(viewModel.uiState.value.selectedTeamId)
  }

  @Test
  fun openTeam_afterAFailedLoad_isKeptForTheRetry() = runTest {
    addMission("Set up", "logistics", hour = 1)
    addMission("Serve drinks", "bar", hour = 2)
    missions.failure = IllegalStateException("offline")
    open()

    // The notification's team arrives once the first load has failed.
    viewModel.openTeam("bar")
    missions.failure = null
    viewModel.refresh()
    advanceUntilIdle()

    assertEquals(listOf("Serve drinks"), viewModel.uiState.value.visibleMissions.map { it.title })
  }

  @Test
  fun openTeam_onceTheTeamsAreRead_ignoresAnUnknownOne() = runTest {
    open()

    viewModel.openTeam("deleted")

    assertNull(viewModel.uiState.value.selectedTeamId)
  }

  @Test
  fun openMission_whileTheMissionsLoad_isRevealedOnceTheyAreRead() = runTest {
    val drinks = addMission("Serve drinks", "bar", hour = 2)
    create()

    // As a notification about the mission asks, before the missions are read.
    viewModel.openMission(drinks.id)
    advanceUntilIdle()

    assertEquals(drinks.id, viewModel.uiState.value.revealMissionId)
  }

  @Test
  fun openMission_listsEveryTeam() = runTest {
    addMission("Set up", "logistics", hour = 1)
    val drinks = addMission("Serve drinks", "bar", hour = 2)
    open()
    viewModel.selectTeam("logistics")

    viewModel.openMission(drinks.id)

    assertNull(viewModel.uiState.value.selectedTeamId)
    assertEquals(drinks.id, viewModel.uiState.value.revealMissionId)
  }

  @Test
  fun openMission_ofAMissionNotInTheEvent_isDroppedByTheLoad() = runTest {
    addMission("Set up", "logistics", hour = 1)
    create()

    viewModel.openMission("deleted")
    advanceUntilIdle()
    // Nor shown by a later load.
    viewModel.refresh()
    advanceUntilIdle()

    assertNull(viewModel.uiState.value.revealMissionId)
  }

  @Test
  fun openMission_afterAFailedLoad_isKeptForTheRetry() = runTest {
    val drinks = addMission("Serve drinks", "bar", hour = 2)
    missions.failure = IllegalStateException("offline")
    open()

    viewModel.openMission(drinks.id)
    missions.failure = null
    viewModel.refresh()
    advanceUntilIdle()

    assertEquals(drinks.id, viewModel.uiState.value.revealMissionId)
  }

  @Test
  fun openMission_onceTheMissionsAreRead_ignoresAnUnknownOne() = runTest {
    addMission("Set up", "logistics", hour = 1)
    open()
    viewModel.selectTeam("logistics")

    viewModel.openMission("deleted")

    assertNull(viewModel.uiState.value.revealMissionId)
    assertEquals("logistics", viewModel.uiState.value.selectedTeamId)
  }

  @Test
  fun openMission_beforeACacheWithoutIt_isRevealedOnceTheBackendHasIt() = runTest {
    // #809: opened from a notification, the cache answers first and misses the recent mission.
    val followed = cachedWithoutTheRecentMission()
    create(followed.repository)

    viewModel.openMission(RECENT)
    advanceUntilIdle()
    assertNull(viewModel.uiState.value.revealMissionId)

    followed.backendAnswers()
    advanceUntilIdle()

    assertEquals(RECENT, viewModel.uiState.value.revealMissionId)
  }

  @Test
  fun openMission_onCachedMissionsWithoutIt_isRevealedOnceTheBackendHasIt() = runTest {
    val followed = cachedWithoutTheRecentMission()
    create(followed.repository)
    advanceUntilIdle()

    // The cached missions are already shown when the notification is opened.
    viewModel.openMission(RECENT)
    assertNull(viewModel.uiState.value.revealMissionId)

    followed.backendAnswers()
    advanceUntilIdle()

    assertEquals(RECENT, viewModel.uiState.value.revealMissionId)
  }

  @Test
  fun openMission_thatTheBackendDoesNotList_isDropped() = runTest {
    val followed = cachedWithoutTheRecentMission()
    create(followed.repository)
    viewModel.openMission("deleted")
    advanceUntilIdle()

    followed.backendAnswers()
    advanceUntilIdle()
    // Nor shown by later missions.
    followed.missions.value =
        Synced(followed.missions.value.value + followed.recent.copy(id = "deleted"))
    advanceUntilIdle()

    assertNull(viewModel.uiState.value.revealMissionId)
  }

  /**
   * Missions followed by hand: first from a cache without [RECENT], then as the backend has them.
   */
  private inner class CachedMissions(known: Mission) {
    val recent = known.copy(id = RECENT, title = "Serve drinks")
    val missions = MutableStateFlow(Synced(listOf(known), fromCache = true))
    val repository =
        object : MissionRepository by this@OrganizerOverviewViewModelTest.repository {
          override fun observeMissionsByEvent(eventId: String) = missions
        }

    fun backendAnswers() {
      missions.value = Synced(listOf(missions.value.value.first(), recent), fromCache = false)
    }
  }

  private suspend fun cachedWithoutTheRecentMission() =
      CachedMissions(addMission("Set up", "logistics", hour = 1))

  @Test
  fun missionRevealed_forgetsTheMission() = runTest {
    val drinks = addMission("Serve drinks", "bar", hour = 2)
    open()
    viewModel.openMission(drinks.id)

    viewModel.missionRevealed()

    assertNull(viewModel.uiState.value.revealMissionId)
  }

  @Test
  fun progress_coversEveryMissionWhateverTheFilter() = runTest {
    addMission("Set up", "logistics", hour = 1)
    addMission("Serve drinks", "bar", hour = 2)
    open()

    viewModel.selectTeam("bar")

    val state = viewModel.uiState.value
    assertEquals(2, state.missions.size)
    // Neither has ended, and neither was closed by hand.
    assertEquals(0, state.completedCount)
    assertEquals(0f, state.progress)
  }

  @Test
  fun progress_countsMissionsClosedByHandOrPastTheirEnd() = runTest {
    addMission("Set up", "logistics", hour = 1)
    val closed = addMission("Serve drinks", "bar", hour = 3)
    addMission("Clean up", "bar", hour = 5)
    missions.markCompleted(eventId, closed.id)
    // Past the end of "Set up" only, and before the end of the other two.
    clock = start.plus(Duration.ofHours(2).plusMinutes(30))
    open()

    assertEquals(
        listOf(true, true, false),
        viewModel.uiState.value.missions.map { it.isCompleted },
    )
    assertEquals(2, viewModel.uiState.value.completedCount)
  }

  @Test
  fun progress_ofCompletedMissions_isTheirShare() {
    val state =
        OrganizerOverviewUiState(
            missions =
                listOf(
                    OverviewMission(
                        "1",
                        "A",
                        null,
                        isCompleted = true,
                        startAt = start,
                        endAt = start,
                    ),
                    OverviewMission(
                        "2",
                        "B",
                        null,
                        isCompleted = false,
                        startAt = start,
                        endAt = start,
                    ),
                    OverviewMission(
                        "3",
                        "C",
                        null,
                        isCompleted = true,
                        startAt = start,
                        endAt = start,
                    ),
                    OverviewMission(
                        "4",
                        "D",
                        null,
                        isCompleted = false,
                        startAt = start,
                        endAt = start,
                    ),
                )
        )

    assertEquals(2, state.completedCount)
    assertEquals(0.5f, state.progress)
  }

  @Test
  fun eventWithoutMissions_hasNoProgress() = runTest {
    open()

    assertEquals(0f, viewModel.uiState.value.progress)
    assertTrue(viewModel.uiState.value.visibleMissions.isEmpty())
  }

  @Test
  fun noScheduleYet_whileNoMissionHasAnyone() = runTest {
    addMission("Set up", "logistics", hour = 1)
    addMission("Serve drinks", "bar", hour = 2)
    open()

    assertTrue(viewModel.uiState.value.noScheduleYet)
  }

  @Test
  fun noScheduleYet_endsWithOnePersonOnAnyTeamsMission() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1)
    addMission("Serve drinks", "bar", hour = 2)
    open()
    assertTrue(viewModel.uiState.value.noScheduleYet)

    viewModel.openAssign(setUp.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ana")
    viewModel.saveAssignees()
    advanceUntilIdle()
    // The team picked has nobody yet, but the event's schedule has started.
    viewModel.selectTeam("bar")

    assertFalse(viewModel.uiState.value.noScheduleYet)
  }

  @Test
  fun noScheduleYet_isFalseOnceEveryMissionIsOver() = runTest {
    addMission("Set up", "logistics", hour = 1)
    addMission("Serve drinks", "bar", hour = 2)
    clock = start.plus(Duration.ofHours(4))
    open()

    assertFalse(viewModel.uiState.value.noScheduleYet)
  }

  @Test
  fun noScheduleYet_isFalseAfterAFailedRefresh() = runTest {
    addMission("Set up", "logistics", hour = 1)
    open()

    teams.failure = IllegalStateException("offline")
    viewModel.refresh()
    advanceUntilIdle()

    // The missions kept may be out of date: no claim about the schedule.
    assertTrue(viewModel.uiState.value.loadFailed)
    assertFalse(viewModel.uiState.value.noScheduleYet)
  }

  @Test
  fun noScheduleYet_isFalseWithoutMissions() = runTest {
    create()
    // Still loading: no missions known yet.
    assertFalse(viewModel.uiState.value.noScheduleYet)

    advanceUntilIdle()

    assertFalse(viewModel.uiState.value.noScheduleYet)
  }

  @Test
  fun failedLoad_isReportedAndRetrySucceeds() = runTest {
    addMission("Set up", "logistics", hour = 1)
    missions.failure = IllegalStateException("offline")
    open()

    assertTrue(viewModel.uiState.value.loadFailed)
    assertFalse(viewModel.uiState.value.isLoading)

    missions.failure = null
    viewModel.refresh()
    advanceUntilIdle()

    assertFalse(viewModel.uiState.value.loadFailed)
    assertEquals(listOf("Set up"), viewModel.uiState.value.missions.map { it.title })
  }

  @Test
  fun refresh_onFailure_keepsWhatWasShown() = runTest {
    addMission("Set up", "logistics", hour = 1)
    open()

    teams.failure = IllegalStateException("offline")
    viewModel.refresh()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(state.loadFailed)
    assertEquals(listOf("Set up"), state.missions.map { it.title })
    assertEquals(2, state.teams.size)
  }

  @Test
  fun refresh_showsAMissionAddedSince() = runTest {
    open()

    addMission("Set up", "logistics", hour = 1)
    viewModel.refresh()
    advanceUntilIdle()

    assertEquals(listOf("Set up"), viewModel.uiState.value.missions.map { it.title })
  }

  @Test
  fun refresh_dropsTheFilterOfARemovedTeam() = runTest {
    open()
    viewModel.selectTeam("bar")

    teams.teams.removeAll { it.id == "bar" }
    viewModel.refresh()
    advanceUntilIdle()

    assertNull(viewModel.uiState.value.selectedTeamId)
  }

  @Test
  fun init_loadsWhoIsAssignedAndHowManyAreNeeded() = runTest {
    addMission("Set up", "logistics", hour = 1, volunteersNeeded = 3, assigneeIds = listOf("ana"))

    open()

    val mission = viewModel.uiState.value.missions.single()
    assertEquals(3, mission.volunteersNeeded)
    assertEquals(listOf("ana"), mission.assigneeIds)
  }

  @Test
  fun openAssign_preselectsTheAssigneesAndLoadsTheTeamsCandidates() = runTest {
    val mission =
        addMission(
            "Set up",
            "logistics",
            hour = 1,
            volunteersNeeded = 2,
            assigneeIds = listOf("ben"),
        )
    open()

    viewModel.openAssign(mission.id)
    assertTrue("the candidates are loading", assigning!!.selection.isLoading)
    advanceUntilIdle()

    val state = assigning!!
    assertEquals(mission.id, state.missionId)
    assertEquals("Set up", state.title)
    assertEquals(2, state.limit)
    assertEquals(listOf("ben"), state.selection.selectedIds)
    assertEquals(candidatesByTeam["logistics"], state.selection.candidates)
    assertFalse(state.selection.isLoading)
  }

  @Test
  fun openAssign_forAGeneralMission_loadsTheParticipants() = runTest {
    val mission = addMission("Welcome", null, hour = 1)
    open()

    viewModel.openAssign(mission.id)
    advanceUntilIdle()

    assertEquals(
        listOf(AssigneeOption("eva", "Eva", shifts = null)),
        assigning!!.selection.candidates,
    )
  }

  @Test
  fun openAssign_withAFormerMember_keepsThemToBeUnassigned() = runTest {
    val mission =
        addMission(
            "Set up",
            "logistics",
            hour = 1,
            volunteersNeeded = 2,
            assigneeIds = listOf("ana", "left"),
        )
    open()

    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("left")

    assertEquals(
        AssigneeOption("left", null, shifts = null),
        assigning!!.selection.candidates.last(),
    )
    assertEquals(listOf("ana"), assigning!!.selection.selectedIds)
  }

  @Test
  fun openAssign_outsideTheirShifts_onlyWhoIsAlreadyAssignedStays() = runTest {
    val mission =
        addMission(
            "Set up",
            "logistics",
            hour = 1,
            volunteersNeeded = 3,
            assigneeIds = listOf("ana"),
        )
    // They chose the two hours after the mission; Cléo is free during it.
    val later = listOf(TimeSlot(mission.endAt, mission.endAt.plus(Duration.ofHours(2))))
    val during = listOf(TimeSlot(mission.startAt, mission.endAt))
    candidatesByTeam =
        mapOf(
            "logistics" to
                listOf(
                    AssigneeOption("ana", "Ana", shifts = later),
                    AssigneeOption("ben", "Ben", shifts = later),
                    AssigneeOption("cleo", "Cléo", shifts = during),
                )
        )
    open()

    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ben")
    viewModel.toggleAssignee("cleo")
    viewModel.saveAssignees()
    advanceUntilIdle()

    assertEquals(listOf("ana", "cleo"), missions.getMission(eventId, mission.id)?.assigneeIds)
  }

  @Test
  fun retryAssignees_afterTheMissionMoved_checksItsNewTime() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    candidatesByTeam =
        mapOf(
            "logistics" to
                listOf(
                    AssigneeOption(
                        "ana",
                        "Ana",
                        shifts = listOf(TimeSlot(mission.startAt, mission.endAt)),
                    )
                )
        )
    candidatesFailure = IllegalStateException("offline")
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()

    val twoHours = Duration.ofHours(2)
    missions.updateMission(
        mission.copy(startAt = mission.startAt + twoHours, endAt = mission.endAt + twoHours)
    )
    advanceUntilIdle()
    candidatesFailure = null
    viewModel.retryAssignees()
    advanceUntilIdle()
    viewModel.toggleAssignee("ana")

    assertFalse(assigning!!.selection.loadFailed)
    assertEquals(emptyList<String>(), assigning!!.selection.selectedIds)
  }

  @Test
  fun saveAssignees_afterTheMissionMoved_refusesOnlyWhoIsNewlyOutsideTheirShifts() = runTest {
    val mission =
        addMission(
            "Set up",
            "logistics",
            hour = 1,
            volunteersNeeded = 2,
            assigneeIds = listOf("ana"),
        )
    val during = listOf(TimeSlot(mission.startAt, mission.endAt))
    candidatesByTeam =
        mapOf(
            "logistics" to
                listOf(
                    AssigneeOption("ana", "Ana", shifts = during),
                    AssigneeOption("ben", "Ben", shifts = during),
                )
        )
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ben")

    // Someone else moves the mission out of their shifts while the dialog is open.
    val twoHours = Duration.ofHours(2)
    val moved = TimeSlot(mission.startAt + twoHours, mission.endAt + twoHours)
    missions.updateMission(missions.created.single().copy(startAt = moved.start, endAt = moved.end))
    advanceUntilIdle()
    viewModel.saveAssignees()
    advanceUntilIdle()

    assertEquals(moved, assigning!!.selection.slot)
    assertTrue(assigning!!.outsideShiftsRefused)
    assertEquals(listOf("ana"), missions.created.single().assigneeIds)

    viewModel.toggleAssignee("ben")
    assertFalse(assigning!!.outsideShiftsRefused)
    viewModel.saveAssignees()
    advanceUntilIdle()

    // Ana was already assigned: she stays, though her shifts no longer cover it.
    assertNull(assigning)
    assertEquals(listOf("ana"), missions.created.single().assigneeIds)
  }

  @Test
  fun openAssign_withUnknownMission_isIgnored() = runTest {
    open()

    viewModel.openAssign("missing")

    assertNull(assigning)
  }

  @Test
  fun openAssign_onCandidatesFailure_canBeRetried() = runTest {
    val mission =
        addMission(
            "Set up",
            "logistics",
            hour = 1,
            volunteersNeeded = 2,
            assigneeIds = listOf("ana"),
        )
    open()
    candidatesFailure = IllegalStateException("offline")

    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    assertTrue(assigning!!.selection.loadFailed)

    candidatesFailure = null
    viewModel.retryAssignees()
    advanceUntilIdle()

    assertFalse(assigning!!.selection.loadFailed)
    assertEquals(candidatesByTeam["logistics"], assigning!!.selection.candidates)
    assertEquals(listOf("ana"), assigning!!.selection.selectedIds)
  }

  @Test
  fun toggleAssignee_picksNoMorePeopleThanNeeded() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()

    viewModel.toggleAssignee("ana")
    viewModel.toggleAssignee("ben")

    assertEquals(listOf("ana"), assigning!!.selection.selectedIds)
  }

  @Test
  fun saveAssignees_storesTheSelectionAndShowsIt() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1, volunteersNeeded = 2)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ben")
    viewModel.toggleAssignee("ana")

    viewModel.saveAssignees()
    advanceUntilIdle()

    assertEquals(listOf("ben", "ana"), missions.created.single().assigneeIds)
    assertNull(assigning)
    assertEquals(listOf("ben", "ana"), viewModel.uiState.value.missions.single().assigneeIds)
  }

  @Test
  fun saveAssignees_onFailure_keepsTheDialogAndTheSelection() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ana")
    repository.saveFailure = IllegalStateException("offline")

    viewModel.saveAssignees()
    advanceUntilIdle()

    val state = assigning!!
    assertTrue(state.saveFailed)
    assertFalse(state.saveNeedsConnection)
    assertFalse(state.isSaving)
    assertEquals(listOf("ana"), state.selection.selectedIds)
    assertEquals(emptyList<String>(), missions.created.single().assigneeIds)
  }

  @Test
  fun saveAssignees_offline_closesAndShowsTheMissionPending() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ana")
    missions.offline = true
    // The missions followed do not show the save yet: the mission must be pending at once.
    repository.delivery = CompletableDeferred()

    viewModel.saveAssignees()
    advanceUntilIdle()

    assertNull(assigning)
    val shown = viewModel.uiState.value.missions.single()
    assertEquals(listOf("ana"), shown.assigneeIds)
    assertTrue("a save kept offline waits to be sent", shown.pending)

    repository.delivery!!.complete(Unit)
    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.missions.single().pending)
  }

  @Test
  fun saveAssignees_confirmedBeforeItAnswers_staysSynced() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ana")
    missions.offline = true
    repository.answer = CompletableDeferred()

    viewModel.saveAssignees()
    advanceUntilIdle()
    // The backend confirms the save before its answer, kept offline, reaches the screen.
    repository.backend.emit(Synced(listOf(mission.copy(assigneeIds = listOf("ana")))))
    advanceUntilIdle()
    repository.answer!!.complete(Unit)
    advanceUntilIdle()

    assertNull(assigning)
    val shown = viewModel.uiState.value.missions.single()
    assertEquals(listOf("ana"), shown.assigneeIds)
    assertFalse("the answer must not mark a confirmed save pending again", shown.pending)
  }

  @Test
  fun saveAssignees_rolledBackBeforeItAnswers_showsTheRollback() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ana")
    missions.offline = true
    repository.answer = CompletableDeferred()

    viewModel.saveAssignees()
    advanceUntilIdle()
    // The backend refuses the save, rolled back on the phone, before its answer reaches the screen.
    repository.backend.emit(Synced(listOf(mission)))
    advanceUntilIdle()
    repository.answer!!.complete(Unit)
    advanceUntilIdle()

    val shown = viewModel.uiState.value.missions.single()
    assertEquals("the answer must not undo the rollback", emptyList<String>(), shown.assigneeIds)
    assertFalse(shown.pending)
  }

  @Test
  fun saveAssignees_online_showsTheMissionSynced() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ana")

    viewModel.saveAssignees()
    advanceUntilIdle()

    assertFalse(viewModel.uiState.value.missions.single().pending)
  }

  @Test
  fun saveAssignees_missionNotOnThePhone_saysItNeedsAConnection() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ana")
    repository.saveFailure = MissionRepositoryException.Unavailable()

    viewModel.saveAssignees()
    advanceUntilIdle()

    val state = assigning!!
    assertTrue(state.saveFailed)
    assertTrue(state.saveNeedsConnection)
    assertFalse(state.isSaving)
    assertEquals(listOf("ana"), state.selection.selectedIds)

    // Another failure after it is no longer for want of a connection.
    repository.saveFailure = IllegalStateException("denied")
    viewModel.saveAssignees()
    advanceUntilIdle()

    assertTrue(assigning!!.saveFailed)
    assertFalse(assigning!!.saveNeedsConnection)
  }

  @Test
  fun dismissAssign_writesNothing() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ana")

    viewModel.dismissAssign()
    advanceUntilIdle()

    assertNull(assigning)
    assertEquals(emptyList<String>(), missions.created.single().assigneeIds)
  }

  @Test
  fun saveAssignees_beforeTheMissionsFollowedShowIt_updatesTheMission() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1, volunteersNeeded = 2)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ana")
    repository.delivery = CompletableDeferred()

    viewModel.saveAssignees()
    advanceUntilIdle()
    // The missions followed do not show the save yet: reopening must not offer the old assignees.
    viewModel.openAssign(mission.id)

    assertEquals(listOf("ana"), assigning!!.selection.selectedIds)
    repository.delivery!!.complete(Unit)
  }

  @Test
  fun saveAssignees_beforeTheMissionsFollowedShowIt_hasTheNamesOfThePeoplePicked() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ben")
    repository.delivery = CompletableDeferred()

    viewModel.saveAssignees()
    advanceUntilIdle()

    // From the candidates: the missions followed do not show the save yet.
    assertEquals("Ben", viewModel.uiState.value.assigneeNames["ben"])
    repository.delivery!!.complete(Unit)
  }

  @Test
  fun saveAssignees_keepingAFormerMember_keepsTheirName() = runTest {
    val mission =
        addMission(
            "Set up",
            "logistics",
            hour = 1,
            volunteersNeeded = 2,
            assigneeIds = listOf("left"),
        )
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ana")
    repository.delivery = CompletableDeferred()

    viewModel.saveAssignees()
    advanceUntilIdle()

    // "left" is no longer a candidate, so the dialog had no name for them: the one read stays.
    assertEquals(mapOf("left" to "Lea", "ana" to "Ana"), viewModel.uiState.value.assigneeNames)
    repository.delivery!!.complete(Unit)
  }

  @Test
  fun saveAssignees_afterARefreshWhileOpen_keepsTheNameReadSince() = runTest {
    addMission("Serve drinks", "bar", hour = 1, assigneeIds = listOf("ben"))
    val mission = addMission("Set up", "logistics", hour = 2)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    // Renamed while the dialog is open: its candidates still say "Ben".
    users.fake.users["ben"] = user("ben", "Ben Lima")
    viewModel.refresh()
    advanceUntilIdle()
    viewModel.toggleAssignee("ben")
    repository.delivery = CompletableDeferred()

    viewModel.saveAssignees()
    advanceUntilIdle()

    assertEquals("Ben Lima", viewModel.uiState.value.assigneeNames["ben"])
    repository.delivery!!.complete(Unit)
  }

  @Test
  fun dismissAssign_whileSaving_isIgnored() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ana")
    repository.save = CompletableDeferred()
    viewModel.saveAssignees()
    advanceUntilIdle()

    viewModel.dismissAssign()

    assertTrue(assigning!!.isSaving)
    repository.save!!.complete(Unit)
    advanceUntilIdle()
    assertNull(assigning)
    assertEquals(listOf("ana"), missions.created.single().assigneeIds)
  }

  @Test
  fun saveAssignees_afterAnotherMissionOpened_leavesItsDialog() = runTest {
    val first = addMission("Set up", "logistics", hour = 1)
    val second = addMission("Pack up", "logistics", hour = 3)
    open()
    viewModel.openAssign(first.id)
    advanceUntilIdle()
    repository.save = CompletableDeferred()
    viewModel.saveAssignees()
    advanceUntilIdle()

    viewModel.openAssign(second.id)
    advanceUntilIdle()
    repository.save!!.completeExceptionally(IllegalStateException("offline"))
    advanceUntilIdle()

    assertEquals(second.id, assigning!!.missionId)
    assertFalse(assigning!!.saveFailed)
  }

  @Test
  fun saveAssignees_refusedAfterAnotherMissionOpened_leavesItsDialog() = runTest {
    val first = addMission("Set up", "logistics", hour = 1, volunteersNeeded = 2)
    val second = addMission("Pack up", "logistics", hour = 3, volunteersNeeded = 3)
    open()
    viewModel.openAssign(first.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ana")
    viewModel.toggleAssignee("ben")
    missions.updateMission(missions.created.first().copy(volunteersNeeded = 1))
    repository.save = CompletableDeferred()
    viewModel.saveAssignees()
    advanceUntilIdle()

    viewModel.openAssign(second.id)
    advanceUntilIdle()
    repository.save!!.complete(Unit)
    advanceUntilIdle()

    val state = assigning!!
    assertEquals(second.id, state.missionId)
    assertEquals(3, state.limit)
    assertFalse(state.isSaving)
  }

  @Test
  fun saveAssignees_whileSaving_storesOnce() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ana")
    repository.save = CompletableDeferred()
    viewModel.saveAssignees()
    advanceUntilIdle()

    viewModel.saveAssignees()
    repository.save!!.complete(Unit)
    advanceUntilIdle()

    assertEquals(1, repository.saves)
  }

  @Test
  fun saveAssignees_beforeTheCandidatesLoaded_isIgnored() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open()
    viewModel.openAssign(mission.id)

    viewModel.saveAssignees()

    assertTrue(assigning!!.selection.isLoading)
    assertFalse(assigning!!.isSaving)
    advanceUntilIdle()
    assertEquals(0, repository.saves)
  }

  @Test
  fun saveAssignees_whenTheCandidatesFailed_isIgnored() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ana"))
    open()
    candidatesFailure = IllegalStateException("offline")
    viewModel.openAssign(mission.id)
    advanceUntilIdle()

    viewModel.saveAssignees()
    advanceUntilIdle()

    assertTrue(assigning!!.selection.loadFailed)
    assertFalse(assigning!!.isSaving)
  }

  @Test
  fun saveAssignees_ofADeletedMission_closesAndSaysSoOnce() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    repository.saveFailure = MissionRepositoryException.NotFound()

    viewModel.saveAssignees()
    advanceUntilIdle()

    assertNull(assigning)
    assertTrue(viewModel.uiState.value.assignedMissionDeleted)
    viewModel.deletedMissionShown()
    assertFalse(viewModel.uiState.value.assignedMissionDeleted)
  }

  @Test
  fun saveAssignees_aboveTheLoweredNeed_keepsThePickWithTheNewLimit() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1, volunteersNeeded = 2)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ana")
    viewModel.toggleAssignee("ben")
    // Someone else lowers the need while the dialog is open.
    missions.updateMission(missions.created.single().copy(volunteersNeeded = 1))

    viewModel.saveAssignees()
    advanceUntilIdle()

    val state = assigning!!
    assertEquals(1, state.limit)
    assertTrue(state.overLimit)
    assertFalse(state.isSaving)
    assertEquals(listOf("ana", "ben"), state.selection.selectedIds)
    assertEquals(1, viewModel.uiState.value.missions.single().volunteersNeeded)
    assertEquals(emptyList<String>(), missions.created.single().assigneeIds)
  }

  @Test
  fun saveAssignees_whileOverTheLimit_waitsForAnUnpick() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1, volunteersNeeded = 2)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    viewModel.toggleAssignee("ana")
    viewModel.toggleAssignee("ben")
    missions.updateMission(missions.created.single().copy(volunteersNeeded = 1))
    viewModel.saveAssignees()
    advanceUntilIdle()

    viewModel.saveAssignees()
    assertFalse(assigning!!.isSaving)
    viewModel.toggleAssignee("ben")
    viewModel.saveAssignees()
    advanceUntilIdle()

    assertNull(assigning)
    assertEquals(listOf("ana"), missions.created.single().assigneeIds)
  }

  @Test
  fun saveAssignees_onAnotherRefusal_closes() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open()
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    // Refused for a reason the dialog cannot fix, such as someone listed twice.
    repository.saveFailure = IllegalArgumentException()

    viewModel.saveAssignees()
    advanceUntilIdle()

    assertNull(assigning)
    assertFalse(viewModel.uiState.value.assignedMissionDeleted)
  }

  @Test
  fun retryAssignees_afterAReload_keepsTheFormerPick() = runTest {
    val mission =
        addMission(
            "Set up",
            "logistics",
            hour = 1,
            volunteersNeeded = 2,
            assigneeIds = listOf("left"),
        )
    open()
    candidatesFailure = IllegalStateException("offline")
    viewModel.openAssign(mission.id)
    advanceUntilIdle()
    // Someone else unassigned them meanwhile; they are still picked here.
    missions.updateAssignees(eventId, mission.id, emptyList())
    viewModel.refresh()
    advanceUntilIdle()

    candidatesFailure = null
    viewModel.retryAssignees()
    advanceUntilIdle()

    assertEquals(listOf("left"), assigning!!.selection.selectedIds)
    assertEquals(
        AssigneeOption("left", null, shifts = null),
        assigning!!.selection.candidates.last(),
    )
  }

  @Test
  fun factory_createsAViewModelLoadingTheEvent() = runTest {
    addMission("Set up", "logistics", hour = 1)

    viewModel =
        OrganizerOverviewViewModel.factory(
                eventId,
                repositories(missions, events),
                candidates,
                { signedIn },
            )
            .create(OrganizerOverviewViewModel::class.java, CreationExtras.Empty)
    advanceUntilIdle()

    assertEquals(listOf("Set up"), viewModel.uiState.value.missions.map { it.title })
  }

  @Test
  fun init_keepsTheEventPeriodAndTheMissionsStarts_forTheDaysOfTheScreen() = runTest {
    addMission("Set up", "logistics", hour = 26)

    open()

    val state = viewModel.uiState.value
    assertEquals(start..start.plus(Duration.ofDays(1)), state.eventPeriod)
    assertEquals(listOf(start.plus(Duration.ofHours(26))), state.missions.map { it.startAt })
  }

  @Test
  fun init_keepsWhenEachMissionEnds_forItsSlot() = runTest {
    addMission("Set up", "logistics", hour = 2)

    open()

    assertEquals(
        listOf(start.plus(Duration.ofHours(3))),
        viewModel.uiState.value.missions.map { it.endAt },
    )
  }

  @Test
  fun eventPeriod_whenTheEventCannotBeRead_isUnknownAndTheMissionsStillLoad() = runTest {
    addMission("Set up", "logistics", hour = 1)
    events.failure = EventRepositoryException.Unavailable()

    open()

    assertNull(viewModel.uiState.value.eventPeriod)
    assertEquals(listOf("Set up"), viewModel.uiState.value.missions.map { it.title })
    assertFalse(viewModel.uiState.value.loadFailed)
  }

  @Test
  fun eventPeriod_whenTheMissionsFail_isKept() = runTest {
    missions.failure = IllegalStateException("offline")

    open()

    assertTrue(viewModel.uiState.value.loadFailed)
    assertEquals(start..start.plus(Duration.ofDays(1)), viewModel.uiState.value.eventPeriod)
  }

  @Test
  fun missions_doNotWaitForTheEventToBeRead() = runTest {
    addMission("Set up", "logistics", hour = 1)
    eventReads.read = CompletableDeferred()

    open()

    assertFalse(viewModel.uiState.value.isLoading)
    assertEquals(listOf("Set up"), viewModel.uiState.value.missions.map { it.title })
    assertNull(viewModel.uiState.value.eventPeriod)

    eventReads.read!!.complete(Unit)
    advanceUntilIdle()

    assertEquals(start..start.plus(Duration.ofDays(1)), viewModel.uiState.value.eventPeriod)
  }

  @Test
  fun refresh_whileAnotherRuns_isNotOverwrittenByIt() = runTest {
    open()
    // The older load reads the teams with "bar", then waits for the missions.
    val olderLoad = CompletableDeferred<Unit>()
    repository.reload = olderLoad
    viewModel.refresh()
    advanceUntilIdle()

    teams.teams.removeAll { it.id == "bar" }
    repository.reload = null
    viewModel.refresh()
    advanceUntilIdle()
    olderLoad.complete(Unit)
    advanceUntilIdle()

    assertEquals(listOf("logistics"), viewModel.uiState.value.teams.map { it.id })
  }

  @Test
  fun teamsFromAPartialCache_sayItAndShowTheTeamsOnceTheServerAnswers() = runTest {
    // #809: offline, the cache holds the missions a notification's check read, but no team.
    addMission("Serve drinks", "bar", hour = 1)
    val serverTeams = teams.teams.toList()
    teams.teams.clear()
    teams.fromCache = true
    missions.eventMissionsFromCache = true

    open()

    val cached = viewModel.uiState.value
    assertEquals(listOf("Serve drinks"), cached.missions.map { it.title })
    assertNull(cached.teamName("bar"))
    assertTrue("the screen must say the data may be incomplete", cached.offline)

    // The backend answers once the network is back.
    teams.teams += serverTeams
    teams.fromCache = false
    missions.eventMissionsFromCache = false
    teams.teamsChanged()
    advanceUntilIdle()

    val confirmed = viewModel.uiState.value
    assertEquals("Bar", confirmed.teamName("bar"))
    assertFalse(confirmed.offline)
  }

  @Test
  fun listsThatEnd_stayAsTheyWereLastShown() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    val oneTeam = teams.teams.filter { it.eventId == eventId }
    // Lists that end after one answer, which a Firestore listener never does.
    val finiteMissions =
        object : MissionRepository by repository {
          override fun observeMissionsByEvent(eventId: String) = flowOf(Synced(listOf(mission)))
        }
    val finiteTeams =
        object : TeamRepository by teams {
          override fun observeTeamsByEvent(eventId: String) = flowOf(Synced(oneTeam))
        }
    viewModel =
        OrganizerOverviewViewModel(
            eventId,
            finiteMissions,
            finiteTeams,
            candidates,
            eventReads,
            users,
            currentUserId = { signedIn },
            syncTimes = syncTimes,
            now = { clock },
        )
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.isLoading)
    assertFalse(state.loadFailed)
    assertEquals(listOf("Set up"), state.missions.map { it.title })
    assertEquals("Logistics", state.teamName("logistics"))
  }

  @Test
  fun cacheAnsweringFirstForAMoment_doesNotSayOffline() = runTest {
    addMission("Set up", "logistics", hour = 1)
    missions.eventMissionsFromCache = true
    create()
    advanceTimeBy(OrganizerOverviewViewModel.OFFLINE_GRACE_MILLIS - 500)

    missions.eventMissionsFromCache = false
    advanceUntilIdle()

    assertFalse(viewModel.uiState.value.offline)
    assertEquals(listOf("Set up"), viewModel.uiState.value.missions.map { it.title })
  }

  @Test
  fun backOnline_whileTheSyncTimeIsSaved_clearsTheNoticeAtOnce() = runTest {
    // A slow write of the time must not let the grace of the read from the cache say offline.
    addMission("Set up", "logistics", hour = 1)
    missions.eventMissionsFromCache = true
    create()
    advanceTimeBy(OrganizerOverviewViewModel.OFFLINE_GRACE_MILLIS - 500)
    val write = CompletableDeferred<Unit>()
    syncTimes.writeGate = write

    missions.eventMissionsFromCache = false
    advanceTimeBy(OrganizerOverviewViewModel.OFFLINE_GRACE_MILLIS)

    assertFalse(viewModel.uiState.value.offline)
    write.complete(Unit)
    advanceUntilIdle()
    assertEquals(clock, storedSyncTime())
  }

  @Test
  fun missionAddedElsewhere_showsWithoutReload() = runTest {
    open()

    addMission("Set up", "logistics", hour = 1)
    advanceUntilIdle()

    assertEquals(listOf("Set up"), viewModel.uiState.value.missions.map { it.title })
  }

  @Test
  fun teamRenamedElsewhere_showsWithoutReload() = runTest {
    addMission("Serve drinks", "bar", hour = 1)
    open()

    teams.updateTeam(eventId, "bar", name = "Drinks", description = "", icon = "truck")
    advanceUntilIdle()

    assertEquals("Drinks", viewModel.uiState.value.teamName("bar"))
  }

  @Test
  fun connectionLost_afterTheLists_keepsThemWithTheNotice_andFollowsThemAgain() = runTest {
    addMission("Set up", "logistics", hour = 1)
    open()

    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    val failed = viewModel.uiState.value
    assertTrue(failed.offline)
    assertFalse("the lists shown stay usable", failed.loadFailed)
    assertEquals(listOf("Set up"), failed.missions.map { it.title })

    missions.failure = null
    addMission("Serve drinks", "bar", hour = 2)
    advanceTimeBy(OrganizerOverviewViewModel.RETRY_DELAY_MILLIS + 1)

    val followed = viewModel.uiState.value
    assertFalse(followed.offline)
    assertEquals(listOf("Set up", "Serve drinks"), followed.missions.map { it.title })
  }

  @Test
  fun listsFromTheServer_keepTheSyncTime_withoutAnyNotice() = runTest {
    addMission("Set up", "logistics", hour = 1)
    open()

    assertEquals(start, storedSyncTime())
    assertEquals(start, viewModel.uiState.value.lastSyncedAt)
    assertFalse(viewModel.uiState.value.offline)
  }

  @Test
  fun connectionLost_afterASync_saysWhenItWentOffline_untilItSyncsAgain() = runTest {
    addMission("Set up", "logistics", hour = 1)
    open()
    clock = start.plus(Duration.ofMinutes(30))
    val lostAt = clock

    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    assertTrue(viewModel.uiState.value.offline)
    assertEquals(lostAt, viewModel.uiState.value.lastSyncedAt)

    clock = start.plus(Duration.ofMinutes(45))
    missions.failure = null
    advanceTimeBy(OrganizerOverviewViewModel.RETRY_DELAY_MILLIS + 1)

    assertFalse(viewModel.uiState.value.offline)
    assertEquals(clock, viewModel.uiState.value.lastSyncedAt)
  }

  @Test
  fun listsFromTheCacheOnly_haveNoSyncTime() = runTest {
    addMission("Set up", "logistics", hour = 1)
    missions.eventMissionsFromCache = true

    open()

    assertTrue(viewModel.uiState.value.offline)
    assertNull(viewModel.uiState.value.lastSyncedAt)
    assertNull(storedSyncTime())
  }

  @Test
  fun nobodySignedIn_keepsNoSyncTime() = runTest {
    signedIn = null
    addMission("Set up", "logistics", hour = 1)

    open()

    assertEquals(listOf("Set up"), viewModel.uiState.value.missions.map { it.title })
    assertNull(viewModel.uiState.value.lastSyncedAt)
    assertNull(storedSyncTime())
  }

  @Test
  fun listenerRefused_afterTheLists_keepsThemWithTheError_andStopsFollowing() = runTest {
    addMission("Set up", "logistics", hour = 1)
    open()

    // Not a lost connection, e.g. the organizer's access was removed: following again would fail.
    missions.failure = MissionRepositoryException.PermissionDenied()
    runCurrent()

    val failed = viewModel.uiState.value
    assertTrue(failed.loadFailed)
    assertFalse("the phone is not offline", failed.offline)
    assertEquals(listOf("Set up"), failed.missions.map { it.title })

    missions.failure = null
    addMission("Serve drinks", "bar", hour = 2)
    advanceTimeBy(OrganizerOverviewViewModel.RETRY_DELAY_MILLIS + 1)

    assertEquals(listOf("Set up"), viewModel.uiState.value.missions.map { it.title })
  }

  @Test
  fun openMission_listedAfterARefusedListener_isRevealedAtOnce() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1)
    open()
    missions.failure = MissionRepositoryException.PermissionDenied()
    runCurrent()
    assertTrue(viewModel.uiState.value.loadFailed)

    // The lists are still shown with the error: a notification about one of them shows it.
    viewModel.openMission(setUp.id)

    assertEquals(setUp.id, viewModel.uiState.value.revealMissionId)
  }

  private val deletion: EventDeletion
    get() = viewModel.uiState.value.deletion

  /** Opens the Overview, then confirms the deletion of the event. */
  private fun TestScope.confirmDeletion() {
    open()
    viewModel.askToDelete()
    viewModel.deleteEvent()
    advanceUntilIdle()
  }

  /**
   * Like [confirmDeletion], but only runs what is due now: the virtual time stays before
   * [OrganizerOverviewViewModel.DELETION_SLOW_MILLIS], which `advanceUntilIdle` would pass.
   */
  private fun TestScope.confirmDeletionNow() {
    open()
    viewModel.askToDelete()
    viewModel.deleteEvent()
    runCurrent()
  }

  @Test
  fun open_withAnEventDeletedHalfway_showsTheDeletionUnfinished() = runTest {
    eventReads.markDeleting(eventId)

    open()

    assertEquals(EventDeletion.UNFINISHED, deletion)
  }

  @Test
  fun open_withAnEventThatCouldNotBeRead_readsItAgainOnceTheBackendAnswers() = runTest {
    // #1074: a notification opened another tab offline, so the first reading failed.
    eventReads.markDeleting(eventId)
    eventReads.readFailure = IllegalStateException("offline")
    teams.fromCache = true
    missions.eventMissionsFromCache = true

    open()

    assertEquals(EventDeletion.NONE, deletion)

    eventReads.readFailure = null
    teams.fromCache = false
    missions.eventMissionsFromCache = false
    teams.teamsChanged()
    advanceUntilIdle()

    assertEquals(EventDeletion.UNFINISHED, deletion)
  }

  @Test
  fun backendAnswers_afterTheEventWasRead_doNotReadItAgain() = runTest {
    teams.fromCache = true
    missions.eventMissionsFromCache = true
    open()
    // A deletion stopped from another device after the reading is not looked for again.
    eventReads.markDeleting(eventId)

    teams.fromCache = false
    missions.eventMissionsFromCache = false
    teams.teamsChanged()
    advanceUntilIdle()

    assertEquals(EventDeletion.NONE, deletion)
  }

  @Test
  fun askToDelete_asksToConfirm() = runTest {
    open()

    viewModel.askToDelete()

    assertEquals(EventDeletion.CONFIRMING, deletion)
  }

  @Test
  fun keepEvent_afterTheConfirmation_deletesNothing() = runTest {
    open()
    viewModel.askToDelete()

    viewModel.keepEvent()
    advanceUntilIdle()

    assertEquals(EventDeletion.NONE, deletion)
    assertEquals(0, eventReads.deletions)
  }

  @Test
  fun deleteEvent_withoutConfirmation_isIgnored() = runTest {
    open()

    viewModel.deleteEvent()
    advanceUntilIdle()

    assertEquals(EventDeletion.NONE, deletion)
    assertEquals(0, eventReads.deletions)
  }

  @Test
  fun deleteEvent_onceConfirmed_deletesTheEvent() = runTest {
    confirmDeletion()

    assertEquals(EventDeletion.DELETED, deletion)
    assertTrue(events.events.isEmpty())
  }

  @Test
  fun deleteEvent_whileItRuns_cannotBeCalledOffNorStartedTwice() = runTest {
    eventReads.deletion = CompletableDeferred()
    confirmDeletion()
    assertEquals(EventDeletion.DELETING, deletion)

    viewModel.keepEvent()
    viewModel.deleteEvent()
    advanceUntilIdle()
    assertEquals(EventDeletion.DELETING, deletion)

    eventReads.deletion!!.complete(Unit)
    advanceUntilIdle()
    assertEquals(EventDeletion.DELETED, deletion)
    assertEquals(1, eventReads.deletions)
  }

  @Test
  fun deleteEvent_whenItLastsLongerThanExpected_saysSo_andGoesOn() = runTest {
    eventReads.deletion = CompletableDeferred()
    confirmDeletionNow()
    assertFalse(viewModel.uiState.value.deletionSlow)

    advanceTimeBy(OrganizerOverviewViewModel.DELETION_SLOW_MILLIS - 1)
    assertFalse("not before the wait is over", viewModel.uiState.value.deletionSlow)
    advanceTimeBy(1)
    runCurrent()
    assertTrue(viewModel.uiState.value.deletionSlow)
    assertEquals(EventDeletion.DELETING, deletion)

    // Going back leaves it running: it still ends, and the message goes with it.
    eventReads.deletion!!.complete(Unit)
    advanceUntilIdle()
    assertEquals(EventDeletion.DELETED, deletion)
    assertFalse(viewModel.uiState.value.deletionSlow)
  }

  @Test
  fun deleteEvent_thatEndsInTime_neverSaysItIsSlow() = runTest {
    eventReads.deletion = CompletableDeferred()
    confirmDeletionNow()
    advanceTimeBy(OrganizerOverviewViewModel.DELETION_SLOW_MILLIS - 1)

    eventReads.deletion!!.complete(Unit)
    advanceUntilIdle()

    assertEquals(EventDeletion.DELETED, deletion)
    assertFalse(viewModel.uiState.value.deletionSlow)
  }

  @Test
  fun deleteEvent_thatFailsAfterBeingSlow_andIsTriedAgain_startsTheWaitAgain() = runTest {
    eventReads.deletion = CompletableDeferred()
    eventReads.deletionFailure = EventRepositoryException.Unavailable()
    confirmDeletionNow()
    advanceTimeBy(OrganizerOverviewViewModel.DELETION_SLOW_MILLIS)
    runCurrent()
    assertTrue(viewModel.uiState.value.deletionSlow)

    eventReads.deletion!!.complete(Unit)
    advanceUntilIdle()
    assertEquals(EventDeletion.NOT_DELETED, deletion)
    assertFalse("the failure dialog is not a slow deletion", viewModel.uiState.value.deletionSlow)

    eventReads.deletion = CompletableDeferred()
    eventReads.deletionFailure = null
    viewModel.deleteEvent()
    runCurrent()
    assertFalse("the wait starts again", viewModel.uiState.value.deletionSlow)
    advanceTimeBy(OrganizerOverviewViewModel.DELETION_SLOW_MILLIS)
    runCurrent()
    assertTrue(viewModel.uiState.value.deletionSlow)
  }

  @Test
  fun deleteEvent_whenOffline_doesNotStart() = runTest {
    open()
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()
    assertTrue(viewModel.uiState.value.offline)

    viewModel.askToDelete()
    viewModel.deleteEvent()
    // Not idle: the lists are followed again for ever while the connection is lost.
    runCurrent()

    assertEquals(EventDeletion.CONFIRMING, deletion)
    assertEquals(0, eventReads.deletions)
    // The test ends once the connection is back: until then the lists are followed again.
    missions.failure = null
    advanceTimeBy(OrganizerOverviewViewModel.RETRY_DELAY_MILLIS + 1)
  }

  @Test
  fun deleteEvent_onceTheConnectionIsBack_canBeConfirmed() = runTest {
    open()
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()
    viewModel.askToDelete()
    viewModel.deleteEvent()
    assertEquals(EventDeletion.CONFIRMING, deletion)

    missions.failure = null
    advanceTimeBy(OrganizerOverviewViewModel.RETRY_DELAY_MILLIS + 1)
    assertFalse(viewModel.uiState.value.offline)
    viewModel.deleteEvent()
    advanceUntilIdle()

    assertEquals(EventDeletion.DELETED, deletion)
  }

  @Test
  fun deleteEvent_afterAFailureWhileOffline_canBeTriedAgain() = runTest {
    eventReads.deletionFailure = EventRepositoryException.Unavailable()
    confirmDeletion()
    assertEquals(EventDeletion.NOT_DELETED, deletion)
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()
    assertTrue(viewModel.uiState.value.offline)
    eventReads.deletionFailure = null

    viewModel.deleteEvent()
    runCurrent()

    // "Try again" is never a silent tap, even offline: it may well work, or becomes slow.
    assertEquals(EventDeletion.DELETED, deletion)
    missions.failure = null
    advanceTimeBy(OrganizerOverviewViewModel.RETRY_DELAY_MILLIS + 1)
  }

  @Test
  fun deleteEvent_whenTheScreenIsLeft_stillDeletesTheEvent() = runTest {
    eventReads.deletion = CompletableDeferred()
    val store = ViewModelStore()
    viewModel =
        ViewModelProvider(
            store,
            OrganizerOverviewViewModel.factory(
                eventId,
                repositories(repository, eventReads),
                candidates,
                { signedIn },
            ),
        )[OrganizerOverviewViewModel::class.java]
    advanceUntilIdle()
    viewModel.askToDelete()
    viewModel.deleteEvent()
    advanceUntilIdle()

    store.clear()
    eventReads.deletion!!.complete(Unit)
    advanceUntilIdle()

    // Stopped between two of its writes, it would have left the event partly deleted.
    assertEquals(1, eventReads.deletions)
    assertTrue(events.events.isEmpty())
  }

  @Test
  fun askToDelete_onAnEventDeletedHalfway_isIgnored() = runTest {
    eventReads.markDeleting(eventId)
    open()

    viewModel.askToDelete()

    assertEquals(EventDeletion.UNFINISHED, deletion)
  }

  @Test
  fun refresh_whileTheEventIsBeingDeleted_keepsTheDeletionRunning() = runTest {
    eventReads.deletion = CompletableDeferred()
    confirmDeletion()

    // The deletion marked the event: reading it again must not take it for one that stopped.
    eventReads.markDeleting(eventId)
    viewModel.refresh()
    advanceUntilIdle()

    assertEquals(EventDeletion.DELETING, deletion)
  }

  @Test
  fun deleteEvent_whenNothingWasDeleted_offersToTryAgain() = runTest {
    eventReads.deletionFailure = EventRepositoryException.Unavailable()
    confirmDeletion()
    assertEquals(EventDeletion.NOT_DELETED, deletion)

    eventReads.deletionFailure = null
    viewModel.deleteEvent()
    advanceUntilIdle()

    assertEquals(EventDeletion.DELETED, deletion)
  }

  @Test
  fun keepEvent_afterAFailureThatDeletedNothing_keepsTheEvent() = runTest {
    eventReads.deletionFailure = EventRepositoryException.Unavailable()
    confirmDeletion()

    viewModel.keepEvent()

    assertEquals(EventDeletion.NONE, deletion)
    assertEquals(1, events.events.size)
  }

  @Test
  fun deleteEvent_whenItStopsMidway_canOnlyBeFinished() = runTest {
    eventReads.deletionFailure = EventRepositoryException.Unknown()
    eventReads.stopsMidway = true
    confirmDeletion()
    assertEquals(EventDeletion.UNFINISHED, deletion)

    viewModel.keepEvent()
    viewModel.deleteEvent()
    advanceUntilIdle()

    assertEquals(EventDeletion.UNFINISHED, deletion)
    assertEquals(1, eventReads.deletions)
  }

  @Test
  fun deleteEvent_whenTheEventCannotBeReadAgain_canOnlyBeFinished() = runTest {
    open()
    eventReads.deletionFailure = EventRepositoryException.Unavailable()
    eventReads.readFailure = EventRepositoryException.Unavailable()

    viewModel.askToDelete()
    viewModel.deleteEvent()
    advanceUntilIdle()

    // Nothing tells that the event was not marked: saying that nothing was deleted could be wrong,
    // while finishing the deletion the organizer confirmed is safe either way.
    assertEquals(EventDeletion.UNFINISHED, deletion)
  }

  @Test
  fun finishDeletion_whenNothingStoppedMidway_isIgnored() = runTest {
    open()

    viewModel.finishDeletion()
    advanceUntilIdle()

    assertEquals(EventDeletion.NONE, deletion)
    assertEquals(0, eventReads.deletions)
  }

  @Test
  fun finishDeletion_ofAnEventDeletedHalfway_deletesIt() = runTest {
    eventReads.markDeleting(eventId)
    open()
    eventReads.deletion = CompletableDeferred()

    viewModel.finishDeletion()
    advanceUntilIdle()
    assertEquals(EventDeletion.FINISHING, deletion)

    eventReads.deletion!!.complete(Unit)
    advanceUntilIdle()
    assertEquals(EventDeletion.DELETED, deletion)
    assertTrue(events.events.isEmpty())
  }

  @Test
  fun finishDeletion_whenItLastsLongerThanExpected_saysSo_andGoesOn() = runTest {
    eventReads.markDeleting(eventId)
    open()
    eventReads.deletion = CompletableDeferred()

    viewModel.finishDeletion()
    runCurrent()
    advanceTimeBy(OrganizerOverviewViewModel.DELETION_SLOW_MILLIS - 1)
    assertFalse("not before the wait is over", viewModel.uiState.value.deletionSlow)
    advanceTimeBy(1)
    runCurrent()
    assertTrue(viewModel.uiState.value.deletionSlow)
    assertEquals(EventDeletion.FINISHING, deletion)

    eventReads.deletion!!.complete(Unit)
    advanceUntilIdle()
    assertEquals(EventDeletion.DELETED, deletion)
    assertFalse(viewModel.uiState.value.deletionSlow)
  }

  @Test
  fun finishDeletion_whenItFailsAgain_saysSoAndOffersItAgain() = runTest {
    eventReads.markDeleting(eventId)
    open()
    eventReads.deletionFailure = EventRepositoryException.Unavailable()

    viewModel.finishDeletion()
    advanceUntilIdle()
    assertEquals(EventDeletion.STILL_UNFINISHED, deletion)

    eventReads.deletionFailure = null
    viewModel.finishDeletion()
    advanceUntilIdle()
    assertEquals(EventDeletion.DELETED, deletion)
  }

  @Test
  fun finishDeletion_whenOffline_doesNotStart() = runTest {
    eventReads.markDeleting(eventId)
    open()
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()
    assertTrue(viewModel.uiState.value.offline)

    viewModel.finishDeletion()
    // Not idle: the lists are followed again for ever while the connection is lost.
    runCurrent()

    assertEquals(EventDeletion.UNFINISHED, deletion)
    assertEquals(0, eventReads.deletions)
    // The test ends once the connection is back: until then the lists are followed again.
    missions.failure = null
    advanceTimeBy(OrganizerOverviewViewModel.RETRY_DELAY_MILLIS + 1)
  }

  @Test
  fun finishDeletion_untilTheListsComeFromTheBackend_doesNotStart() = runTest {
    eventReads.markDeleting(eventId)
    addMission("Set up", "logistics", hour = 1)
    missions.eventMissionsFromCache = true
    create()
    advanceTimeBy(OrganizerOverviewViewModel.OFFLINE_GRACE_MILLIS - 500)
    // The cache answered, but the grace of the offline notice has not run out: the connection is
    // not known to work, so there would be a try in vain.
    assertEquals(EventDeletion.UNFINISHED, deletion)
    assertFalse(viewModel.uiState.value.connected)
    assertFalse(viewModel.uiState.value.offline)

    viewModel.finishDeletion()
    runCurrent()
    assertEquals(EventDeletion.UNFINISHED, deletion)
    assertEquals(0, eventReads.deletions)

    // The backend answers: the connection is known to work.
    missions.eventMissionsFromCache = false
    runCurrent()
    assertTrue(viewModel.uiState.value.connected)
    viewModel.finishDeletion()
    advanceUntilIdle()
    assertEquals(EventDeletion.DELETED, deletion)
  }

  @Test
  fun finishDeletion_whenTheListsCannotBeRead_isNotRefused() = runTest {
    eventReads.markDeleting(eventId)
    teams.failure = IllegalStateException("access lost")
    open()
    advanceUntilIdle()
    assertTrue(viewModel.uiState.value.loadFailed)
    assertFalse(viewModel.uiState.value.connected)

    viewModel.finishDeletion()
    advanceUntilIdle()

    assertEquals(EventDeletion.DELETED, deletion)
  }

  @Test
  fun finishDeletion_onceTheConnectionIsBack_canBeFinished() = runTest {
    eventReads.markDeleting(eventId)
    open()
    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()
    viewModel.finishDeletion()
    assertEquals(EventDeletion.UNFINISHED, deletion)

    missions.failure = null
    advanceTimeBy(OrganizerOverviewViewModel.RETRY_DELAY_MILLIS + 1)
    assertFalse(viewModel.uiState.value.offline)
    viewModel.finishDeletion()
    advanceUntilIdle()

    assertEquals(EventDeletion.DELETED, deletion)
  }

  @Test
  fun finishDeletion_afterAFailureWhileOffline_doesNotStartAgain() = runTest {
    eventReads.markDeleting(eventId)
    open()
    eventReads.deletionFailure = EventRepositoryException.Unavailable()
    viewModel.finishDeletion()
    advanceUntilIdle()
    assertEquals(EventDeletion.STILL_UNFINISHED, deletion)
    val deletions = eventReads.deletions

    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()
    viewModel.finishDeletion()
    runCurrent()

    assertEquals(EventDeletion.STILL_UNFINISHED, deletion)
    assertEquals(deletions, eventReads.deletions)
    missions.failure = null
    advanceTimeBy(OrganizerOverviewViewModel.RETRY_DELAY_MILLIS + 1)
  }

  private companion object {
    /** A mission the backend has, but not the cache. */
    const val RECENT = "recent"

    /** The organizer signed in. */
    const val ORGANIZER = "organizer"
  }
}

/**
 * Delegates to [events], and lets a test hold the read of the event or its deletion, as a slow
 * network would, or fail either alone: the fake's own failure would fail both, and the missions.
 *
 * @property deletionFailure thrown by each deletion when set, which then deletes nothing, or only
 *   marks the event as being deleted with [stopsMidway].
 * @property stopsMidway whether a failed deletion marks the event first, as one that stopped midway
 *   leaves it.
 * @property deletions how many deletions were asked for.
 */
private class SlowEventRepository(private val events: FakeEventRepository) :
    EventRepository by events {

  var read: CompletableDeferred<Unit>? = null
  var readFailure: Exception? = null
  var deletion: CompletableDeferred<Unit>? = null
  var deletionFailure: Exception? = null
  var stopsMidway = false
  var deletions = 0

  override suspend fun getEvent(eventId: String): Event? {
    read?.await()
    readFailure?.let { throw it }
    return events.getEvent(eventId)
  }

  override suspend fun deleteEvent(eventId: String) {
    deletions++
    deletion?.await()
    deletionFailure?.let { failure ->
      if (stopsMidway) markDeleting(eventId)
      throw failure
    }
    events.deleteEvent(eventId)
  }

  /** Marks the event [eventId] as being deleted, as the first step of its deletion does. */
  fun markDeleting(eventId: String) {
    events.events.replaceAll { if (it.id == eventId) it.copy(deleting = true) else it }
  }
}

/**
 * Delegates to [missions], and lets a test hold the reload of the missions, the next change they
 * deliver once followed, or the save of the assignees, as a slow network would, or fail the save
 * alone with [saveFailure]: the fake's own failure would end the missions followed too. A test can
 * also hold the answer of a save already written with [answer], and deliver to the missions
 * followed what the backend says meanwhile with [backend], such as its confirmation or rollback.
 */
private class SlowMissionRepository(private val missions: FakeMissionRepository) :
    MissionRepository by missions {

  var reload: CompletableDeferred<Unit>? = null
  var delivery: CompletableDeferred<Unit>? = null
  var save: CompletableDeferred<Unit>? = null
  var answer: CompletableDeferred<Unit>? = null

  val backend = MutableSharedFlow<Synced<List<Mission>>>(extraBufferCapacity = 1)

  var saveFailure: Exception? = null

  /** How many saves of the assignees were asked for. */
  var saves = 0

  override fun observeMissionsByEvent(eventId: String): Flow<Synced<List<Mission>>> = flow {
    reload?.await()
    emitAll(merge(missions.observeMissionsByEvent(eventId).onEach { delivery?.await() }, backend))
  }

  override suspend fun getMissionsByEvent(eventId: String): List<Mission> {
    reload?.await()
    return missions.getMissionsByEvent(eventId)
  }

  override suspend fun updateAssignees(
      eventId: String,
      missionId: String,
      assigneeIds: List<String>,
  ): Saved<Unit> {
    saves++
    save?.await()
    saveFailure?.let { throw it }
    return missions.updateAssignees(eventId, missionId, assigneeIds).also { answer?.await() }
  }
}

/** Delegates to [fake], and fails to read the profiles in [unreadable], as a lost read would. */
private class FlakyUserRepository(val fake: FakeUserRepository) : UserRepository by fake {

  val unreadable = mutableSetOf<String>()

  override suspend fun getPublicProfile(uid: String): PublicProfile? {
    if (uid in unreadable) throw UserRepositoryException.Unavailable()
    return fake.getPublicProfile(uid)
  }
}
