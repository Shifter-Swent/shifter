// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.attendance

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.Saved
import com.swent.shifter.model.Synced
import com.swent.shifter.model.checkin.CheckIn
import com.swent.shifter.model.checkin.CheckInMethod
import com.swent.shifter.model.checkin.CheckInRepository
import com.swent.shifter.model.checkin.CheckInRepositoryException
import com.swent.shifter.model.checkin.FakeCheckInRepository
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventRepositoryException
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.mission.FakeMissionRepository
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionLocation
import com.swent.shifter.model.mission.MissionRepository
import com.swent.shifter.model.mission.MissionRepositoryException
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
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserRepositoryException
import io.mockk.mockk
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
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
class AttendanceViewModelTest {

  private val start = Instant.parse("2027-06-20T08:00:00Z")
  private val events = FakeEventRepository()
  // Reads the screen's clock, so a mission is completed only as the screen sees it.
  private val missions = FakeMissionRepository(clockReading { screenTime })
  private val teams = FakeTeamRepository()
  private val users =
      FakeUserRepository(listOf(User("ann", "Ann", "ann@x.org"), User("bob", "Bob", "bob@x.org")))
  private val checkIns = FakeCheckInRepository()

  /** Where the ViewModel keeps when the event last synced. */
  private val syncTimes = FakeSyncTimeRepository()

  private suspend fun storedSyncTime(userId: String): Instant? =
      syncTimes.lastSynced(userId, SyncScope.Event("event-1")).first()

  private lateinit var viewModel: AttendanceViewModel

  @Before
  fun setUp() {
    Dispatchers.setMain(StandardTestDispatcher())
    events.events +=
        Event(
            id = "event-1",
            organizerId = "organizer",
            title = "Festival",
            description = "",
            type = EventType.MUSIC,
            startAt = start,
            endAt = start.plus(Duration.ofDays(1)),
            location = EventLocation("Lausanne"),
            createdAt = start,
        )
    // "manager" manages two of the teams, "other-manager" the third.
    teams.teams +=
        listOf(
            team("logistics", "Logistics", "manager"),
            team("bar", "Bar", "manager"),
            team("security", "Security", "other-manager"),
        )
  }

  @After fun tearDown() = Dispatchers.resetMain()

  private fun team(id: String, name: String, managerId: String) =
      Team(
          id = id,
          eventId = "event-1",
          name = name,
          description = "",
          icon = "truck",
          managerId = managerId,
          createdAt = start,
      )

  /** Adds a mission starting [hour] hours after [start], so a test controls the order. */
  private suspend fun addMission(
      title: String,
      teamId: String?,
      hour: Long,
      assigneeIds: List<String> = emptyList(),
      eventId: String = "event-1",
      location: MissionLocation? = null,
  ) =
      missions
          .createMission(
              Mission(
                  eventId = eventId,
                  title = title,
                  description = "",
                  teamId = teamId,
                  volunteersNeeded = 3,
                  startAt = start.plus(Duration.ofHours(hour)),
                  endAt = start.plus(Duration.ofHours(hour + 1)),
                  assigneeIds = assigneeIds,
                  location = location,
                  createdAt = start,
              )
          )
          .value

  /** Records [userId] as having arrived at [missionId], [minute] minutes after [start]. */
  private fun arrive(
      missionId: String,
      userId: String,
      minute: Long = 0,
      eventId: String = "event-1",
  ) =
      checkIns.add(
          CheckIn(
              eventId = eventId,
              missionId = missionId,
              userId = userId,
              checkedInAt = start.plus(Duration.ofMinutes(minute)),
              method = CheckInMethod.SELF,
              checkedInBy = userId,
          )
      )

  /** When a manual check-in is made in the tests below, as the screen's clock reads it. */
  private val tapTime = start.plus(Duration.ofMinutes(65))

  /** What the screen's clock reads, [tapTime] unless a test moves it on. */
  private var screenTime = tapTime

  private fun TestScope.open(userId: String) {
    viewModel =
        AttendanceViewModel(
            "event-1",
            userId,
            events,
            missions,
            teams,
            users,
            checkIns,
            syncTimes,
            now = { screenTime },
        )
    advanceUntilIdle()
  }

  /** The assignee [userId] of the only mission loaded. */
  private fun assignee(userId: String) =
      viewModel.uiState.value.missions.single().assignees.single { it.userId == userId }

  /**
   * Lets a manual check-in wait until it is sent anyway, as when the screen never says its "Undo"
   * is gone. The tests of the screen cover the snackbar ending the window instead.
   */
  private fun TestScope.waitForTheUndoWindow() {
    advanceTimeBy(AttendanceViewModel.UNDO_TIMEOUT_MILLIS + 1)
    runCurrent()
  }

  private fun titles() = viewModel.uiState.value.missions.map { it.title }

  @Test
  fun load_asOrganizer_listsEveryMissionByStartTimeWithItsTeamAndAssignees() = runTest {
    addMission("Serve drinks", "bar", hour = 3)
    addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("bob", "ann"))
    addMission("Welcome", null, hour = 2)
    // Starts first, so it would head the list if the event were not filtered on.
    addMission("Elsewhere", "logistics", hour = 0, eventId = "event-2")

    open("organizer")

    val state = viewModel.uiState.value
    assertFalse(state.isLoading)
    assertFalse(state.loadFailed)
    assertTrue(state.isOrganizer)
    // The organizer watches the whole event, so they may watch its attendance.
    assertEquals(true, state.canViewAttendance)
    assertEquals(listOf("Set up", "Welcome", "Serve drinks"), titles())
    assertEquals(listOf("Logistics", null, "Bar"), state.missions.map { it.teamName })
    val setUp = state.missions.first()
    // The assignees keep the order of the mission, and are not a count of who is present.
    assertEquals(
        listOf(AttendanceVolunteer("bob", "Bob"), AttendanceVolunteer("ann", "Ann")),
        setUp.assignees,
    )
    assertEquals(3, setUp.volunteersNeeded)
  }

  @Test
  fun load_readsTheAddressOfTheMissionsThatHaveOne() = runTest {
    // The now card names where the team is expected, which is the mission's own address and not
    // its team; a mission with no fixed place has none to name.
    addMission(
        "Set up",
        "logistics",
        hour = 1,
        location = MissionLocation("Hall B", GeoPosition(46.52, 6.57)),
    )
    addMission("Welcome", "logistics", hour = 2)

    open("manager")

    assertEquals(listOf("Hall B", null), viewModel.uiState.value.missions.map { it.address })
  }

  @Test
  fun load_keepsTheEventPeriod_forTheDaysOfTheScreen() = runTest {
    open("manager")

    // From the event already read to decide the role, so the strip offers its days.
    assertEquals(start..start.plus(Duration.ofDays(1)), viewModel.uiState.value.eventPeriod)
  }

  @Test
  fun load_asManager_listsOnlyTheMissionsOfTheirTeams() = runTest {
    addMission("Set up", "logistics", hour = 1)
    addMission("Serve drinks", "bar", hour = 2)
    addMission("Guard the gate", "security", hour = 3)
    addMission("Welcome", null, hour = 4)
    addMission("Elsewhere", "logistics", hour = 0, eventId = "event-2")

    open("manager")

    assertFalse(viewModel.uiState.value.isOrganizer)
    assertEquals(listOf("Set up", "Serve drinks"), titles())
  }

  @Test
  fun load_asManager_showsOnlyTheirTeamsMissions() = runTest {
    addMission("Set up", "logistics", hour = 1)
    addMission("Patrol", "security", hour = 2)
    addMission("Welcome", null, hour = 3)

    open("manager")

    // The event's missions are all followed, but only those of the teams they manage are theirs:
    // neither another manager's team nor the "General" ones of no team.
    assertEquals(listOf("Set up"), titles())
  }

  @Test
  fun load_withoutAnyManagedTeam_listsNone() = runTest {
    addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    addMission("Welcome", null, hour = 2)

    open("ann")

    val state = viewModel.uiState.value
    assertFalse(state.isOrganizer)
    assertFalse(state.loadFailed)
    // Managing no team is no attendance to watch, whatever the missions of the event.
    assertEquals(false, state.canViewAttendance)
    assertTrue(state.isEmpty)
  }

  @Test
  fun load_asManagerOfTeamsWithoutAnyMission_isStillAManager() = runTest {
    open("manager")

    val state = viewModel.uiState.value
    // It comes from the teams they manage, never from having missions to show.
    assertEquals(true, state.canViewAttendance)
    assertTrue(state.isEmpty)
  }

  @Test
  fun load_failingBeforeTheRoleIsRead_leavesItUnknown() = runTest {
    events.failure = EventRepositoryException.Unavailable()

    open("manager")

    val state = viewModel.uiState.value
    assertTrue(state.loadFailed)
    // Unknown rather than false, so the attendance is neither offered nor denied on a guess.
    assertNull(state.canViewAttendance)
  }

  @Test
  fun load_withoutAPublicProfile_keepsTheAssigneeWithoutAName() = runTest {
    addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann", "ghost"))

    open("manager")

    assertFalse(viewModel.uiState.value.loadFailed)
    assertEquals(
        listOf(AttendanceVolunteer("ann", "Ann"), AttendanceVolunteer("ghost", null)),
        viewModel.uiState.value.missions.single().assignees,
    )
  }

  @Test
  fun load_whenThePublicProfileReadFails_keepsTheAssigneeWithoutAName() = runTest {
    addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    users.failure = UserRepositoryException.Unavailable()

    open("manager")

    assertFalse(viewModel.uiState.value.loadFailed)
    assertEquals(
        listOf(AttendanceVolunteer("ann", null)),
        viewModel.uiState.value.missions.single().assignees,
    )
  }

  @Test
  fun load_withoutAnyMission_loadsThenShowsAnEmptyState() = runTest {
    viewModel =
        AttendanceViewModel(
            "event-1",
            "organizer",
            events,
            missions,
            teams,
            users,
            checkIns,
            syncTimes,
        )
    assertTrue(viewModel.uiState.value.isLoading)
    assertFalse(viewModel.uiState.value.isEmpty)

    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.isLoading)
    assertFalse(state.loadFailed)
    assertTrue(state.isEmpty)
  }

  @Test
  fun refresh_whenAReadFails_keepsTheMissionsStillFollowed() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    open("manager")
    events.failure = EventRepositoryException.Unavailable()

    viewModel.refresh()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.isLoading)
    assertTrue(state.loadFailed)
    assertFalse(state.isEmpty)
    assertEquals(listOf("Set up"), titles())
    // Their check-ins are still collected: an arrival after the failure shows up.
    arrive(setUp.id, "ann")
    advanceUntilIdle()
    assertEquals(listOf("ann"), viewModel.uiState.value.presentIds())
  }

  @Test
  fun refresh_keepsTheAttendanceShownUntilTheNewCheckInsArrive() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann", "bob"))
    arrive(setUp.id, "bob")
    val silentOnReload = SilentAfterFirstCollection()
    viewModel =
        AttendanceViewModel(
            "event-1",
            "manager",
            events,
            missions,
            teams,
            users,
            silentOnReload,
            syncTimes,
            now = { tapTime },
        )
    advanceUntilIdle()
    viewModel.checkIn(setUp.id, "ann")
    runCurrent()

    viewModel.refresh()
    // Not past the undo window, which would send Ann's check-in.
    runCurrent()

    // The new collection has not delivered: Bob's arrival and Ann's check-in, still in its undo
    // window, are kept rather than shown as not known.
    val mission = viewModel.uiState.value.missions.single()
    assertTrue(mission.attendanceKnown)
    assertEquals(setOf("ann", "bob"), mission.presentAssignees.mapTo(mutableSetOf()) { it.userId })
    assertEquals("ann", viewModel.uiState.value.undoableCheckIn?.userId)
  }

  /** The user ids present on the only mission loaded. */
  private fun AttendanceUiState.presentIds() = missions.single().presentAssignees.map { it.userId }

  @Test
  fun refresh_listsTheMissionsAddedSince() = runTest {
    addMission("Set up", "logistics", hour = 1)
    open("manager")
    addMission("Serve drinks", "bar", hour = 2, assigneeIds = listOf("ann"))

    viewModel.refresh()
    advanceUntilIdle()

    assertEquals(listOf("Set up", "Serve drinks"), titles())
    assertEquals(
        listOf(AttendanceVolunteer("ann", "Ann")),
        viewModel.uiState.value.missions.last().assignees,
    )
  }

  @Test
  fun refresh_stopsTheFollowingItReplaces() = runTest {
    addMission("Set up", "logistics", hour = 1)
    val following = FollowedMissions()
    viewModel =
        AttendanceViewModel(
            "event-1",
            "manager",
            events,
            following,
            teams,
            users,
            checkIns,
            syncTimes,
        )
    advanceUntilIdle()

    viewModel.refresh()
    advanceUntilIdle()

    // The missions are followed again, and never twice.
    assertEquals(2, following.followings)
    assertEquals(1, following.active)
    assertEquals(listOf("Set up"), titles())
  }

  @Test
  fun load_withoutAnyCheckIn_hasNobodyPresentAndEveryAssigneeMissing() = runTest {
    addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("bob", "ann"))

    open("manager")

    val mission = viewModel.uiState.value.missions.single()
    assertTrue("the check-ins of the mission have arrived", mission.attendanceKnown)
    assertEquals(0, mission.presentCount)
    assertEquals(emptyList<AttendanceVolunteer>(), mission.presentAssignees)
    // Missing in the order the mission lists them, and nobody is present out of the three needed.
    assertEquals(listOf("bob", "ann"), mission.missingAssignees.map { it.userId })
    assertTrue(mission.isUnderstaffed)
  }

  @Test
  fun arrival_whileWatching_updatesTheAttendanceWithoutARefresh() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("bob", "ann"))
    open("manager")

    arrive(setUp.id, "ann", minute = 5)
    advanceUntilIdle()

    val mission = viewModel.uiState.value.missions.single()
    assertEquals(1, mission.presentCount)
    assertEquals(listOf("ann"), mission.presentAssignees.map { it.userId })
    assertEquals(start.plus(Duration.ofMinutes(5)), mission.presentAssignees.single().checkedInAt)
    assertEquals(listOf("bob"), mission.missingAssignees.map { it.userId })
    assertTrue(mission.isUnderstaffed)
  }

  @Test
  fun arrival_atOneMission_leavesTheOtherMissionsAttendanceAlone() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    val drinks = addMission("Serve drinks", "bar", hour = 2, assigneeIds = listOf("bob"))
    open("manager")
    arrive(drinks.id, "bob")
    advanceUntilIdle()

    arrive(setUp.id, "ann")
    advanceUntilIdle()

    val byTitle = viewModel.uiState.value.missions.associateBy { it.title }
    assertEquals(listOf("ann"), byTitle.getValue("Set up").presentAssignees.map { it.userId })
    assertEquals(listOf("bob"), byTitle.getValue("Serve drinks").presentAssignees.map { it.userId })
  }

  @Test
  fun arrival_ofSomeoneUnassignedOrElsewhere_isNotCounted() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    val drinks = addMission("Serve drinks", "bar", hour = 2, assigneeIds = listOf("bob"))
    open("manager")

    arrive(setUp.id, "bob") // Assigned to the other mission, so not present on this one.
    arrive(setUp.id, "ann", minute = 5) // Counted.
    arrive(setUp.id, "ann", minute = 1, eventId = "event-2") // Another event's mission.
    advanceUntilIdle()

    val byTitle = viewModel.uiState.value.missions.associateBy { it.title }
    val mission = byTitle.getValue("Set up")
    assertEquals(1, mission.presentCount)
    assertEquals(start.plus(Duration.ofMinutes(5)), mission.presentAssignees.single().checkedInAt)
    assertEquals(0, byTitle.getValue("Serve drinks").presentCount)
  }

  @Test
  fun arrivals_reachingTheVolunteersNeeded_clearTheUnderstaffedWarning() = runTest {
    // Three needed and three assigned, so everyone arriving is enough.
    val setUp =
        addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann", "bob", "cat"))
    open("manager")
    arrive(setUp.id, "ann")
    advanceUntilIdle()
    assertTrue(viewModel.uiState.value.missions.single().isUnderstaffed)

    arrive(setUp.id, "bob")
    arrive(setUp.id, "cat")
    advanceUntilIdle()

    val mission = viewModel.uiState.value.missions.single()
    assertEquals(3, mission.presentCount)
    assertEquals(emptyList<AttendanceVolunteer>(), mission.missingAssignees)
    assertFalse(mission.isUnderstaffed)
  }

  @Test
  fun refresh_keepsFollowingTheCheckInsOfTheMissionsStillListed() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    val observing = RecordingCheckIns()
    viewModel =
        AttendanceViewModel(
            "event-1",
            "manager",
            events,
            missions,
            teams,
            users,
            observing,
            syncTimes,
        )
    advanceUntilIdle()
    arrive(setUp.id, "ann")
    advanceUntilIdle()
    assertEquals(1, observing.active)

    viewModel.refresh()
    advanceUntilIdle()

    // The mission is still listed, so its check-ins are still followed by the same collection.
    assertEquals(listOf(setUp.id), observing.observed)
    assertEquals(1, observing.active)
    assertEquals(
        listOf("ann"),
        viewModel.uiState.value.missions.single().presentAssignees.map { it.userId },
    )
  }

  @Test
  fun load_withoutAnyMission_collectsNoCheckIns() = runTest {
    val observing = RecordingCheckIns()

    viewModel =
        AttendanceViewModel(
            "event-1",
            "organizer",
            events,
            missions,
            teams,
            users,
            observing,
            syncTimes,
        )
    advanceUntilIdle()

    assertEquals(emptyList<String>(), observing.observed)
    assertEquals(0, observing.active)
  }

  @Test
  fun clearing_stopsTheCheckInCollections() = runTest {
    addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    val observing = RecordingCheckIns()
    val store = ViewModelStore()
    ViewModelProvider(
        store,
        AttendanceViewModel.factory(
            "event-1",
            "manager",
            RepositoryProvider(
                mockk(),
                events,
                users,
                mockk(),
                missions,
                teams,
                observing,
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
                mockk(),
            ),
        ),
    )[AttendanceViewModel::class.java]
    advanceUntilIdle()
    assertEquals(1, observing.active)

    store.clear()
    advanceUntilIdle()

    assertEquals(0, observing.active)
  }

  @Test
  fun checkIn_showsThemPresentAtOnceAndSendsItOnceTheUndoWindowIsOver() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann", "bob"))
    checkIns.currentUserId = "manager"
    open("manager")

    viewModel.checkIn(setUp.id, "ann")
    runCurrent()

    // Green right away, marked as not confirmed, and nothing sent while it can be undone.
    assertEquals(
        AttendanceVolunteer("ann", "Ann", tapTime, checkInPending = true, checkedInManually = true),
        assignee("ann"),
    )
    assertEquals(UndoableCheckIn(setUp.id, "ann", "Ann"), viewModel.uiState.value.undoableCheckIn)
    assertTrue(checkIns.checkIns.isEmpty())

    waitForTheUndoWindow()

    val sent = checkIns.checkIns.single()
    assertEquals("ann", sent.userId)
    assertEquals(CheckInMethod.MANAGER, sent.method)
    assertEquals("manager", sent.checkedInBy)
    assertNull(viewModel.uiState.value.undoableCheckIn)
    assertFalse(assignee("ann").checkInPending)
    assertTrue(assignee("ann").checkedInManually)
  }

  @Test
  fun undoCheckIn_withinTheWindow_sendsNothingAndPutsThemBackMissing() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    open("manager")
    viewModel.checkIn(setUp.id, "ann")
    runCurrent()

    viewModel.undoCheckIn()
    waitForTheUndoWindow()

    assertTrue(checkIns.checkIns.isEmpty())
    assertNull(viewModel.uiState.value.undoableCheckIn)
    assertEquals(
        listOf("ann"),
        viewModel.uiState.value.missions.single().missingAssignees.map { it.userId },
    )
  }

  @Test
  fun checkIn_twiceOrOfSomeonePresent_sendsOnlyOneCheckIn() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann", "bob"))
    arrive(setUp.id, "bob")
    open("manager")

    // A double tap, and a tap on someone already there.
    viewModel.checkIn(setUp.id, "ann")
    viewModel.checkIn(setUp.id, "ann")
    viewModel.checkIn(setUp.id, "bob")
    waitForTheUndoWindow()

    assertEquals(listOf("bob", "ann"), checkIns.checkIns.map { it.userId })
    assertEquals(CheckInMethod.SELF, checkIns.checkIns.first().method)
  }

  @Test
  fun checkIn_ofAnotherVolunteer_sendsThePreviousOneAtOnce() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann", "bob"))
    open("manager")

    viewModel.checkIn(setUp.id, "ann")
    runCurrent()
    viewModel.checkIn(setUp.id, "bob")
    runCurrent()

    // Only the last one can still be undone: the first one is no longer what "Undo" would undo.
    assertEquals(listOf("ann"), checkIns.checkIns.map { it.userId })
    assertEquals("bob", viewModel.uiState.value.undoableCheckIn?.userId)
  }

  @Test
  fun sendUndoableCheckIn_sendsItWithoutWaitingForTheWindow() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    open("manager")
    viewModel.checkIn(setUp.id, "ann")
    runCurrent()

    // What the screen does when it is left.
    viewModel.sendUndoableCheckIn()

    assertEquals(listOf("ann"), checkIns.checkIns.map { it.userId })
    assertNull(viewModel.uiState.value.undoableCheckIn)
  }

  @Test
  fun checkIn_sentAfterTheUndoWindow_recordsTheTimeOfTheTap() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    checkIns.currentUserId = "manager"
    open("manager")

    viewModel.checkIn(setUp.id, "ann")
    runCurrent()
    screenTime = tapTime.plus(Duration.ofMinutes(1))
    waitForTheUndoWindow()

    assertEquals(tapTime, checkIns.checkIns.single().occurredAt)
    assertEquals(tapTime, assignee("ann").checkedInAt)
  }

  @Test
  fun checkIns_syncedLate_showWhenTheyHappened() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    val arrivedAt = start.plus(Duration.ofMinutes(55))
    checkIns.add(
        CheckIn(
            eventId = "event-1",
            missionId = setUp.id,
            userId = "ann",
            checkedInAt = arrivedAt.plus(Duration.ofMinutes(90)),
            method = CheckInMethod.SELF,
            checkedInBy = "ann",
            occurredAt = arrivedAt,
        )
    )

    open("manager")

    assertEquals(arrivedAt, assignee("ann").checkedInAt)
  }

  @Test
  fun checkIn_waitingForTheNetwork_staysPendingUntilTheBackendConfirmsIt() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    val network = CompletableDeferred<Unit>()
    checkIns.confirmation = network
    open("manager")

    viewModel.checkIn(setUp.id, "ann")
    waitForTheUndoWindow()

    // Sent, but only queued: it stays marked, and is counted for the banner.
    assertEquals(1, checkIns.checkIns.size)
    assertTrue(assignee("ann").checkInPending)
    assertEquals(1, viewModel.uiState.value.pendingCheckInCount)

    network.complete(Unit)
    advanceUntilIdle()

    assertFalse(assignee("ann").checkInPending)
    assertEquals(0, viewModel.uiState.value.pendingCheckInCount)
  }

  @Test
  fun checkIn_refusedOnceBackOnline_putsThemBackMissingAndNamesThem() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    val network = CompletableDeferred<Unit>()
    checkIns.confirmation = network
    open("manager")
    viewModel.checkIn(setUp.id, "ann")
    waitForTheUndoWindow()
    assertTrue(assignee("ann").checkInPending)

    // Queued offline, then refused once online: Firestore rolls the write back.
    network.completeExceptionally(CheckInRepositoryException.NotAllowed())
    advanceUntilIdle()

    assertEquals(
        ManualCheckInFailure(ManualCheckInError.NOT_ALLOWED, "Ann"),
        viewModel.uiState.value.checkInErrors.firstOrNull(),
    )
    assertEquals(AttendanceVolunteer("ann", "Ann"), assignee("ann"))
    assertEquals(0, viewModel.uiState.value.pendingCheckInCount)
  }

  @Test
  fun checkIn_refusedBecauseTheyCheckedInFirst_staysSilent() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    val network = CompletableDeferred<Unit>()
    checkIns.confirmation = network
    open("manager")
    viewModel.checkIn(setUp.id, "ann")
    waitForTheUndoWindow()

    // Their own check-in reached the backend first: nothing for the manager to act on.
    network.completeExceptionally(CheckInRepositoryException.AlreadyCheckedIn())
    advanceUntilIdle()

    assertNull(viewModel.uiState.value.checkInErrors.firstOrNull())
    assertEquals(0, viewModel.uiState.value.pendingCheckInCount)
  }

  @Test
  fun checkIn_ofSomeoneWhoCheckedInThemselfMeanwhile_isSilentAndKeepsTheirCheckIn() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    open("manager")
    viewModel.checkIn(setUp.id, "ann")
    runCurrent()

    // Their own phone checks them in during the undo window: the manual one is then refused.
    arrive(setUp.id, "ann", minute = 6)
    waitForTheUndoWindow()

    assertNull(viewModel.uiState.value.checkInErrors.firstOrNull())
    assertEquals(CheckInMethod.SELF, checkIns.checkIns.single().method)
    assertEquals(
        AttendanceVolunteer("ann", "Ann", start.plus(Duration.ofMinutes(6))),
        assignee("ann"),
    )
  }

  @Test
  fun checkIn_refusedByTheBackend_showsWhyAndPutsThemBackMissing() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    open("manager")
    // Set once the check-ins are observed, so only the check-in itself fails.
    checkIns.failure = CheckInRepositoryException.NotAllowed()

    viewModel.checkIn(setUp.id, "ann")
    waitForTheUndoWindow()

    // Named, since several check-ins may fail at once when the device is back online.
    assertEquals(
        ManualCheckInFailure(ManualCheckInError.NOT_ALLOWED, "Ann"),
        viewModel.uiState.value.checkInErrors.firstOrNull(),
    )
    assertEquals(AttendanceVolunteer("ann", "Ann"), assignee("ann"))

    viewModel.onCheckInErrorShown()
    assertNull(viewModel.uiState.value.checkInErrors.firstOrNull())
  }

  @Test
  fun checkIn_ofSomeoneElse_keepsAFailureNotShownYet() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann", "bob"))
    open("manager")
    checkIns.failure = CheckInRepositoryException.NotAllowed()
    viewModel.checkIn(setUp.id, "ann")
    waitForTheUndoWindow()
    checkIns.failure = null

    viewModel.checkIn(setUp.id, "bob")
    runCurrent()

    // Ann's failure is still there for the screen to show, though Bob's check-in came after it.
    assertEquals(
        ManualCheckInFailure(ManualCheckInError.NOT_ALLOWED, "Ann"),
        viewModel.uiState.value.checkInErrors.firstOrNull(),
    )
  }

  @Test
  fun checkIn_afterTheMissionIsOver_sendsNothingAndSaysWhy() = runTest {
    // Over three hours before the tap: a check-in would record the tap, not an arrival.
    val over = addMission("Set up", "logistics", hour = -3, assigneeIds = listOf("ann"))
    open("manager")

    viewModel.checkIn(over.id, "ann")
    waitForTheUndoWindow()

    assertTrue(checkIns.checkIns.isEmpty())
    assertNull(viewModel.uiState.value.undoableCheckIn)
    // The screen, moved on once a minute, may still have shown it open.
    assertEquals(
        listOf(ManualCheckInFailure(ManualCheckInError.OUTSIDE_WINDOW, "Ann")),
        viewModel.uiState.value.checkInErrors,
    )
  }

  @Test
  fun checkIn_ofAMissionClosedByHand_sendsNothing() = runTest {
    // Still running, but its manager closed it: its attendance is history.
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    missions.markCompleted("event-1", setUp.id)
    open("manager")

    viewModel.checkIn(setUp.id, "ann")
    waitForTheUndoWindow()

    assertTrue(checkIns.checkIns.isEmpty())
    assertNull(viewModel.uiState.value.undoableCheckIn)
    // The screen no longer offers the tap, so there is nothing to explain.
    assertTrue(viewModel.uiState.value.checkInErrors.isEmpty())
  }

  @Test
  fun checkIn_beforeTheWindowOpens_sendsNothingAndSaysWhy() = runTest {
    // Starts almost two hours after the tap, while check-in opens 15 minutes before the start.
    val later = addMission("Clean up", "logistics", hour = 3, assigneeIds = listOf("ann"))
    open("manager")

    viewModel.checkIn(later.id, "ann")
    waitForTheUndoWindow()

    assertTrue(checkIns.checkIns.isEmpty())
    assertNull(viewModel.uiState.value.undoableCheckIn)
    assertEquals(AttendanceVolunteer("ann", "Ann"), assignee("ann"))
    assertEquals(
        listOf(ManualCheckInFailure(ManualCheckInError.OUTSIDE_WINDOW, "Ann")),
        viewModel.uiState.value.checkInErrors,
    )
  }

  /**
   * Taps repeated while the screen's clock lags would stack the same message ahead of an "Undo".
   */
  @Test
  fun checkIn_tappedAgainOutsideTheWindow_saysWhyOnce() = runTest {
    val later = addMission("Clean up", "logistics", hour = 3, assigneeIds = listOf("ann", "bob"))
    open("manager")

    repeat(3) { viewModel.checkIn(later.id, "ann") }
    viewModel.checkIn(later.id, "bob")
    runCurrent()

    assertEquals(
        listOf(
            ManualCheckInFailure(ManualCheckInError.OUTSIDE_WINDOW, "Ann"),
            ManualCheckInFailure(ManualCheckInError.OUTSIDE_WINDOW, "Bob"),
        ),
        viewModel.uiState.value.checkInErrors,
    )
  }

  @Test
  fun checkIn_outsideTheWindowAgainOnceShown_saysWhyAgain() = runTest {
    val later = addMission("Clean up", "logistics", hour = 3, assigneeIds = listOf("ann"))
    open("manager")

    viewModel.checkIn(later.id, "ann")
    viewModel.onCheckInErrorShown()
    viewModel.checkIn(later.id, "ann")

    assertEquals(
        listOf(ManualCheckInFailure(ManualCheckInError.OUTSIDE_WINDOW, "Ann")),
        viewModel.uiState.value.checkInErrors,
    )
  }

  /** Other failures of the same volunteer are each about a check-in sent, so each is told. */
  @Test
  fun checkIn_refusedTwiceForTheSameVolunteer_saysItTwice() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    open("manager")
    checkIns.failure = CheckInRepositoryException.NotAllowed()

    repeat(2) {
      viewModel.checkIn(setUp.id, "ann")
      viewModel.sendUndoableCheckIn()
      runCurrent()
    }

    assertEquals(
        List(2) { ManualCheckInFailure(ManualCheckInError.NOT_ALLOWED, "Ann") },
        viewModel.uiState.value.checkInErrors,
    )
  }

  /** The name lets the whole app say who was refused, once this screen is gone (#391). */
  @Test
  fun checkIn_sent_namesTheVolunteerToTheRepository() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    open("manager")

    viewModel.checkIn(setUp.id, "ann")
    viewModel.sendUndoableCheckIn()
    runCurrent()

    assertEquals(listOf<String?>("Ann"), checkIns.volunteerNames)
  }

  /**
   * Android's longest "Time to take action" keeps a snackbar 2 minutes, and the "Undo" may wait
   * behind a failure as long: the fallback must not send the check-in while "Undo" may be offered.
   */
  @Test
  fun checkIn_duringTwoOfTheLongestSnackbars_staysUndoable() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    open("manager")

    viewModel.checkIn(setUp.id, "ann")
    advanceTimeBy(2 * LONGEST_ACCESSIBLE_SNACKBAR_MILLIS)
    runCurrent()

    assertTrue(checkIns.checkIns.isEmpty())
    assertEquals(
        UndoableCheckIn(setUp.id, "ann", "Ann"),
        viewModel.uiState.value.undoableCheckIn,
    )
    viewModel.undoCheckIn()
    waitForTheUndoWindow()
    assertTrue(checkIns.checkIns.isEmpty())
  }

  @Test
  fun checkIn_twoRefusedOnceBackOnline_reportsBothInTurn() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann", "bob"))
    val network = CompletableDeferred<Unit>()
    checkIns.confirmation = network
    open("manager")
    viewModel.checkIn(setUp.id, "ann")
    viewModel.checkIn(setUp.id, "bob")
    waitForTheUndoWindow()

    // Both were queued offline, and both are refused once back online.
    network.completeExceptionally(CheckInRepositoryException.NotAllowed())
    advanceUntilIdle()

    assertEquals(
        listOf(
            ManualCheckInFailure(ManualCheckInError.NOT_ALLOWED, "Ann"),
            ManualCheckInFailure(ManualCheckInError.NOT_ALLOWED, "Bob"),
        ),
        viewModel.uiState.value.checkInErrors,
    )
    viewModel.onCheckInErrorShown()
    assertEquals(
        listOf(ManualCheckInFailure(ManualCheckInError.NOT_ALLOWED, "Bob")),
        viewModel.uiState.value.checkInErrors,
    )
  }

  @Test
  fun pendingCheckInCount_leavesOutTheCheckInStillUndoable() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    val network = CompletableDeferred<Unit>()
    checkIns.confirmation = network
    open("manager")

    viewModel.checkIn(setUp.id, "ann")
    runCurrent()

    // Shown pending, but nothing was sent yet, so nothing is waiting for the network.
    assertTrue(assignee("ann").checkInPending)
    assertEquals(0, viewModel.uiState.value.pendingCheckInCount)

    viewModel.sendUndoableCheckIn()
    runCurrent()

    assertEquals(1, viewModel.uiState.value.pendingCheckInCount)
  }

  @Test
  fun sendUndoableCheckIn_beforeTheScreenIsCleared_isStillConfirmed() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    val network = CompletableDeferred<Unit>()
    checkIns.confirmation = network
    val store = ViewModelStore()
    val screen =
        ViewModelProvider(
            store,
            viewModelFactory {
              initializer {
                AttendanceViewModel(
                    "event-1",
                    "manager",
                    events,
                    missions,
                    teams,
                    users,
                    checkIns,
                    syncTimes,
                    now = { tapTime },
                )
              }
            },
        )[AttendanceViewModel::class.java]
    advanceUntilIdle()
    screen.checkIn(setUp.id, "ann")

    // What the screen does when it is left, offline: the write is queued, then the screen goes.
    screen.sendUndoableCheckIn()
    store.clear()
    advanceUntilIdle()
    network.complete(Unit)

    val sent = checkIns.checkIns.single()
    assertEquals(CheckInMethod.MANAGER, sent.method)
    assertFalse(sent.pending)
  }

  @Test
  fun checkIn_failingOtherwise_reportsAFailure() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    open("manager")
    checkIns.failure = CheckInRepositoryException.Unavailable()

    viewModel.checkIn(setUp.id, "ann")
    waitForTheUndoWindow()

    assertEquals(
        ManualCheckInFailure(ManualCheckInError.FAILED, "Ann"),
        viewModel.uiState.value.checkInErrors.firstOrNull(),
    )
    assertEquals(AttendanceVolunteer("ann", "Ann"), assignee("ann"))
  }

  @Test
  fun checkIn_whileTheAttendanceIsNotKnown_doesNothing() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    checkIns.failure = CheckInRepositoryException.Unavailable()
    open("manager")
    checkIns.failure = null

    viewModel.checkIn(setUp.id, "ann")
    waitForTheUndoWindow()

    // Nobody is known to be missing, so nobody can be checked in.
    assertTrue(checkIns.checkIns.isEmpty())
    assertNull(viewModel.uiState.value.undoableCheckIn)
  }

  @Test
  fun load_whenTheCheckInsCannotBeObserved_marksThatMissionWithoutFailingTheLoad() = runTest {
    addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    checkIns.failure = CheckInRepositoryException.Unavailable()

    open("manager")

    val state = viewModel.uiState.value
    // The missions did load: only their attendance did not, which is the mission's own failure.
    assertFalse(state.loadFailed)
    // The mission stays listed, with an attendance that is unknown rather than read as empty.
    val mission = state.missions.single()
    assertTrue(mission.attendanceFailed)
    assertFalse(mission.attendanceKnown)
    assertEquals(0, mission.presentCount)
    // Nobody unseen is reported late, and nothing is warned about as short of volunteers.
    assertEquals(emptyList<AttendanceVolunteer>(), mission.missingAssignees)
    assertFalse(mission.isUnderstaffed)
  }

  @Test
  fun observation_failingAfterAnEmission_stopsThatMissionsAttendanceBeingKnown() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    addMission("Serve drinks", "bar", hour = 2, assigneeIds = listOf("bob"))
    viewModel =
        AttendanceViewModel(
            "event-1",
            "manager",
            events,
            missions,
            teams,
            users,
            FailingOnArrival(),
            syncTimes,
        )
    advanceUntilIdle()
    // The first snapshot came through, so the attendance is known at this point.
    assertTrue(viewModel.uiState.value.missions.all { it.attendanceKnown })

    arrive(setUp.id, "ann")
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.loadFailed)
    val byTitle = state.missions.associateBy { it.title }
    // What was collected may be out of date now, so it is no longer presented as the attendance.
    assertFalse(byTitle.getValue("Set up").attendanceKnown)
    assertTrue(byTitle.getValue("Set up").attendanceFailed)
    // The mission that is still being followed keeps its attendance.
    assertTrue(byTitle.getValue("Serve drinks").attendanceKnown)
    assertFalse(byTitle.getValue("Serve drinks").attendanceFailed)
  }

  @Test
  fun observation_failingWithACheckInPending_stopsShowingIt() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    checkIns.confirmation = CompletableDeferred()
    viewModel =
        AttendanceViewModel(
            "event-1",
            "manager",
            events,
            missions,
            teams,
            users,
            FailingOnArrival(),
            syncTimes,
            now = { tapTime },
        )
    advanceUntilIdle()

    // Sent and queued: the snapshot holding it makes the observation fail.
    viewModel.checkIn(setUp.id, "ann")
    viewModel.sendUndoableCheckIn()
    advanceUntilIdle()

    // The attendance is no longer known, so nobody is shown present nor waiting for the network.
    assertFalse(viewModel.uiState.value.missions.single().attendanceKnown)
    assertEquals(AttendanceVolunteer("ann", "Ann"), assignee("ann"))
    assertEquals(0, viewModel.uiState.value.pendingCheckInCount)
  }

  /** A [CheckInRepository] whose observation emits the first snapshot, then fails on the next. */
  private inner class FailingOnArrival : CheckInRepository by checkIns {
    override fun observeCheckIns(eventId: String, missionId: String): Flow<List<CheckIn>> =
        checkIns.observeCheckIns(eventId, missionId).onEach {
          if (it.isNotEmpty()) throw CheckInRepositoryException.Unavailable()
        }
  }

  /**
   * Delivers the check-ins to the first collection of each mission only, as a slow reload would.
   */
  private inner class SilentAfterFirstCollection : CheckInRepository by checkIns {
    private val collected = mutableSetOf<String>()

    override fun observeCheckIns(eventId: String, missionId: String): Flow<List<CheckIn>> =
        if (collected.add(missionId)) checkIns.observeCheckIns(eventId, missionId)
        else flow { awaitCancellation() }
  }

  /** Counts the check-in collections, to check a load replaces those of the one it supersedes. */
  private inner class RecordingCheckIns : CheckInRepository by checkIns {
    val observed = mutableListOf<String>()
    var active = 0

    override fun observeCheckIns(eventId: String, missionId: String): Flow<List<CheckIn>> {
      observed += missionId
      return checkIns
          .observeCheckIns(eventId, missionId)
          .onStart { active++ }
          .onCompletion { active-- }
    }
  }

  @Test
  fun load_keepsWhetherTheMissionWasClosedByHand() = runTest {
    val closed = addMission("Set up", "logistics", hour = 1)
    addMission("Serve drinks", "bar", hour = 2)
    missions.markCompleted("event-1", closed.id)

    open("manager")

    assertEquals(listOf(true, false), viewModel.uiState.value.missions.map { it.completed })
  }

  @Test
  fun markCompleted_showsCompletedBeforeConfirmation() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open("manager")

    viewModel.markCompleted(mission.id)

    assertEquals(setOf(mission.id), viewModel.uiState.value.markingCompletedIds)
    assertTrue(viewModel.uiState.value.missions.single().completed)

    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.missions.single().completed)
    assertTrue(viewModel.uiState.value.markingCompletedIds.isEmpty())
    assertEquals(true, missions.getMission("event-1", mission.id)?.completed)
  }

  @Test
  fun markCompleted_whenItFails_reportsItAndLeavesTheMissionAsItWas() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open("manager")
    missions.failure = IllegalStateException("backend down")

    viewModel.markCompleted(mission.id)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(mission.id, state.completionFailedMissionId)
    assertFalse(state.missions.single().completed)
    assertTrue(state.markingCompletedIds.isEmpty())

    viewModel.onCompletionFailureShown()

    assertNull(viewModel.uiState.value.completionFailedMissionId)
  }

  @Test
  fun markCompleted_offline_releasesTheButtonAndShowsTheMissionPending() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    open("manager")
    missions.offline = true

    viewModel.markCompleted(mission.id)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(
        "the wait is bounded, so the button is released",
        state.markingCompletedIds.isEmpty(),
    )
    assertTrue(state.missions.single().completed)
    assertTrue(state.missions.single().pending)
    assertNull("a completion kept on the phone is not a failure", state.completionFailedMissionId)
  }

  @Test
  fun markCompleted_whileTheBackendAnswers_staysCompletedAcrossRefreshThenConfirms() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    val pending = PendingCompletion()
    viewModel =
        AttendanceViewModel(
            "event-1",
            "manager",
            events,
            pending,
            teams,
            users,
            checkIns,
            syncTimes,
        )
    advanceUntilIdle()

    viewModel.markCompleted(mission.id)
    advanceTimeBy(60_000)
    viewModel.refresh()
    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.missions.single().completed)
    assertNull(viewModel.uiState.value.completionFailedMissionId)
    assertEquals(setOf(mission.id), viewModel.uiState.value.markingCompletedIds)

    // Neither a second tap while queued nor one after confirmation sends another write.
    viewModel.markCompleted(mission.id)
    pending.confirmation.complete(Unit)
    advanceUntilIdle()
    viewModel.markCompleted(mission.id)
    advanceUntilIdle()

    assertEquals(1, pending.calls)
    assertTrue(viewModel.uiState.value.missions.single().completed)
    assertTrue(viewModel.uiState.value.markingCompletedIds.isEmpty())
    assertEquals(true, missions.getMission("event-1", mission.id)?.completed)
  }

  @Test
  fun markCompleted_refusedByTheBackend_restoresMissionAndReportsFailure() = runTest {
    val mission = addMission("Set up", "logistics", hour = 1)
    val pending = PendingCompletion()
    viewModel =
        AttendanceViewModel(
            "event-1",
            "manager",
            events,
            pending,
            teams,
            users,
            checkIns,
            syncTimes,
        )
    advanceUntilIdle()

    viewModel.markCompleted(mission.id)
    advanceTimeBy(60_000)
    assertTrue(viewModel.uiState.value.missions.single().completed)

    pending.confirmation.completeExceptionally(MissionRepositoryException.PermissionDenied())
    advanceUntilIdle()

    assertFalse(viewModel.uiState.value.missions.single().completed)
    assertEquals(mission.id, viewModel.uiState.value.completionFailedMissionId)
    assertTrue(viewModel.uiState.value.markingCompletedIds.isEmpty())
  }

  /** A write waiting for the backend's answer, which may accept or refuse it. */
  private inner class PendingCompletion : MissionRepository by missions {
    val confirmation = CompletableDeferred<Unit>()
    var calls = 0

    override suspend fun markCompleted(eventId: String, missionId: String): Saved<Unit> {
      calls++
      confirmation.await()
      return missions.markCompleted(eventId, missionId)
    }
  }

  @Test
  fun canBeMarkedCompleted_isTrueOnlyWhileTheMissionRuns() {
    val mission =
        AttendanceMission(
            id = "m",
            title = "Set up",
            teamId = null,
            teamName = null,
            volunteersNeeded = 1,
            startAt = start,
            endAt = start.plus(Duration.ofHours(1)),
            assignees = emptyList(),
        )

    assertFalse(mission.canBeMarkedCompleted(start.minusSeconds(1)))
    assertTrue(mission.canBeMarkedCompleted(start))
    assertFalse(mission.canBeMarkedCompleted(mission.endAt))
    assertFalse(mission.copy(completed = true).canBeMarkedCompleted(start))
  }

  @Test
  fun teamsFromAPartialCache_giveTheVolunteerViewWithTheNotice_untilTheServerListsTheirs() =
      runTest {
        // #809: back from the background, Firestore answers from a cache that has the missions,
        // read by the notification's check, but not the teams, never read.
        addMission("Set up", "logistics", hour = 1)
        val cachedTeams = MutableStateFlow(Synced(emptyList<Team>(), fromCache = true))
        val partial =
            object : TeamRepository by teams {
              override fun observeTeamsByEvent(eventId: String) = cachedTeams
            }
        viewModel =
            AttendanceViewModel(
                "event-1",
                "manager",
                events,
                missions,
                partial,
                users,
                checkIns,
                syncTimes,
            )
        advanceTimeBy(AttendanceViewModel.OFFLINE_GRACE_MILLIS - 500)
        // Not "no team of theirs" at once: the cache may only miss them for a moment.
        assertNull(viewModel.uiState.value.canViewAttendance)

        advanceTimeBy(501)
        val cached = viewModel.uiState.value
        // Not silent: the volunteer's view says it shows saved data.
        assertEquals(false, cached.canViewAttendance)
        assertTrue("says it shows saved data", cached.offline)

        cachedTeams.value = Synced(teams.teams.toList(), fromCache = false)
        runCurrent()

        val confirmed = viewModel.uiState.value
        assertEquals(true, confirmed.canViewAttendance)
        assertEquals(listOf("Set up"), titles())
        assertFalse(confirmed.offline)
      }

  @Test
  fun volunteer_withTeamsOnlyFromTheCache_getsTheirViewAfterTheGrace() = runTest {
    addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    teams.fromCache = true

    open("ann")
    advanceTimeBy(AttendanceViewModel.OFFLINE_GRACE_MILLIS + 1)

    // Offline for as long as the phone is, a volunteer still gets their schedule.
    val state = viewModel.uiState.value
    assertEquals(false, state.canViewAttendance)
    assertTrue(state.offline)
    assertTrue(state.isEmpty)
  }

  @Test
  fun teamsFromTheCache_withOneOfTheirs_showTheirMissionsAtOnce() = runTest {
    addMission("Set up", "logistics", hour = 1)
    teams.fromCache = true

    open("manager")

    // Offline on event day, the teams cached are enough to watch the attendance.
    assertEquals(true, viewModel.uiState.value.canViewAttendance)
    assertEquals(listOf("Set up"), titles())
    assertTrue(viewModel.uiState.value.offline)
  }

  @Test
  fun cacheAnsweringFirstForAMoment_doesNotSayOffline() = runTest {
    addMission("Set up", "logistics", hour = 1)
    missions.eventMissionsFromCache = true
    viewModel =
        AttendanceViewModel(
            "event-1",
            "manager",
            events,
            missions,
            teams,
            users,
            checkIns,
            syncTimes,
        )
    advanceTimeBy(AttendanceViewModel.OFFLINE_GRACE_MILLIS - 500)

    missions.eventMissionsFromCache = false
    advanceTimeBy(AttendanceViewModel.OFFLINE_GRACE_MILLIS)

    assertFalse(viewModel.uiState.value.offline)
    assertTrue(viewModel.uiState.value.missionsConfirmed)
  }

  @Test
  fun missionsFromTheCache_areNotConfirmed_untilTheServerAnswers() = runTest {
    addMission("Set up", "logistics", hour = 1)
    missions.eventMissionsFromCache = true
    open("manager")
    assertFalse(viewModel.uiState.value.missionsConfirmed)

    missions.eventMissionsFromCache = false
    runCurrent()

    assertTrue(viewModel.uiState.value.missionsConfirmed)
  }

  @Test
  fun missionAddedElsewhere_showsWithoutReload() = runTest {
    addMission("Set up", "logistics", hour = 1)
    open("manager")

    addMission("Serve drinks", "bar", hour = 2, assigneeIds = listOf("ann"))
    runCurrent()

    assertEquals(listOf("Set up", "Serve drinks"), titles())
    assertEquals(
        listOf(AttendanceVolunteer("ann", "Ann")),
        viewModel.uiState.value.missions.last().assignees,
    )
  }

  @Test
  fun teamAppointedElsewhere_showsItsMissions() = runTest {
    addMission("Set up", "logistics", hour = 1)
    addMission("Patrol", "security", hour = 2)
    open("manager")

    val security = teams.teams.indexOfFirst { it.id == "security" }
    teams.teams[security] = teams.teams[security].copy(managerId = "manager")
    teams.teamsChanged()
    runCurrent()

    assertEquals(listOf("Set up", "Patrol"), titles())
    assertEquals("Security", viewModel.uiState.value.missions.last().teamName)
  }

  @Test
  fun teamTakenAway_hidesItsMissions_andStopsFollowingTheirCheckIns() = runTest {
    addMission("Set up", "logistics", hour = 1)
    addMission("Serve drinks", "bar", hour = 2)
    val observing = RecordingCheckIns()
    viewModel =
        AttendanceViewModel(
            "event-1",
            "manager",
            events,
            missions,
            teams,
            users,
            observing,
            syncTimes,
        )
    advanceUntilIdle()
    assertEquals(2, observing.active)

    val bar = teams.teams.indexOfFirst { it.id == "bar" }
    teams.teams[bar] = teams.teams[bar].copy(managerId = "other-manager")
    teams.teamsChanged()
    runCurrent()

    assertEquals(listOf("Set up"), titles())
    assertEquals(1, observing.active)
  }

  @Test
  fun lastTeamTakenAway_byTheServer_leavesNoAttendanceToWatch() = runTest {
    addMission("Set up", "logistics", hour = 1)
    open("manager")

    teams.teams.replaceAll { if (it.managerId == "manager") it.copy(managerId = null) else it }
    teams.teamsChanged()
    runCurrent()

    assertEquals(false, viewModel.uiState.value.canViewAttendance)
    assertTrue(viewModel.uiState.value.missions.isEmpty())
  }

  @Test
  fun checkIns_ofAMissionStillListed_keepTheirCollection_whenTheListChanges() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    val observing = RecordingCheckIns()
    viewModel =
        AttendanceViewModel(
            "event-1",
            "manager",
            events,
            missions,
            teams,
            users,
            observing,
            syncTimes,
        )
    advanceUntilIdle()
    arrive(setUp.id, "ann")
    runCurrent()

    val drinks = addMission("Serve drinks", "bar", hour = 2)
    runCurrent()

    // The new mission gets its collection; the one still listed keeps its own, and who arrived.
    assertEquals(listOf(setUp.id, drinks.id), observing.observed)
    assertEquals(
        listOf("ann"),
        viewModel.uiState.value.missions.first().presentAssignees.map { it.userId },
    )
  }

  @Test
  fun checkInsThatFailed_stayFailedWhenTheListChanges_untilRetry() = runTest {
    val setUp = addMission("Set up", "logistics", hour = 1, assigneeIds = listOf("ann"))
    val failing = FailingOnArrival()
    viewModel =
        AttendanceViewModel(
            "event-1",
            "manager",
            events,
            missions,
            teams,
            users,
            failing,
            syncTimes,
        )
    advanceUntilIdle()
    arrive(setUp.id, "ann")
    runCurrent()

    addMission("Serve drinks", "bar", hour = 2)
    runCurrent()

    assertTrue(viewModel.uiState.value.missions.first().attendanceFailed)
  }

  @Test
  fun listsFromTheServer_keepTheSyncTime_withoutAnyNotice() = runTest {
    addMission("Set up", "logistics", hour = 1)

    open("manager")

    assertEquals(screenTime, storedSyncTime("manager"))
    assertEquals(screenTime, viewModel.uiState.value.lastSyncedAt)
    assertFalse(viewModel.uiState.value.offline)
  }

  @Test
  fun connectionLost_afterASync_saysWhenItWentOffline_untilItSyncsAgain() = runTest {
    addMission("Set up", "logistics", hour = 1)
    open("manager")
    screenTime = tapTime.plus(Duration.ofMinutes(30))
    val lostAt = screenTime

    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    assertTrue(viewModel.uiState.value.offline)
    assertEquals(lostAt, viewModel.uiState.value.lastSyncedAt)

    screenTime = tapTime.plus(Duration.ofMinutes(45))
    missions.failure = null
    advanceTimeBy(AttendanceViewModel.RETRY_DELAY_MILLIS + 1)

    assertFalse(viewModel.uiState.value.offline)
    assertEquals(screenTime, viewModel.uiState.value.lastSyncedAt)
  }

  @Test
  fun listsFromTheCacheOnly_haveNoSyncTime() = runTest {
    addMission("Set up", "logistics", hour = 1)
    missions.eventMissionsFromCache = true

    open("manager")
    advanceTimeBy(AttendanceViewModel.OFFLINE_GRACE_MILLIS + 1)

    assertTrue(viewModel.uiState.value.offline)
    assertNull(viewModel.uiState.value.lastSyncedAt)
    assertNull(storedSyncTime("manager"))
  }

  @Test
  fun connectionLost_afterTheLists_keepsThemWithTheNotice_andFollowsThemAgain() = runTest {
    addMission("Set up", "logistics", hour = 1)
    open("manager")

    missions.failure = MissionRepositoryException.Unavailable()
    runCurrent()

    val lost = viewModel.uiState.value
    assertTrue(lost.offline)
    assertFalse(lost.loadFailed)
    assertEquals(listOf("Set up"), titles())

    missions.failure = null
    addMission("Serve drinks", "bar", hour = 2)
    advanceTimeBy(AttendanceViewModel.RETRY_DELAY_MILLIS + 1)

    assertEquals(listOf("Set up", "Serve drinks"), titles())
    assertFalse(viewModel.uiState.value.offline)
  }

  @Test
  fun listenerRefused_afterTheLists_keepsThemWithTheError_andStopsFollowing() = runTest {
    addMission("Set up", "logistics", hour = 1)
    open("manager")

    // Not a lost connection, e.g. their access was removed: following again would fail the same
    // way.
    teams.failure = TeamRepositoryException.PermissionDenied()
    runCurrent()

    val refused = viewModel.uiState.value
    assertTrue(refused.loadFailed)
    assertFalse("the phone is not offline", refused.offline)
    assertEquals(listOf("Set up"), titles())

    teams.failure = null
    addMission("Serve drinks", "bar", hour = 2)
    advanceTimeBy(AttendanceViewModel.RETRY_DELAY_MILLIS + 1)

    assertEquals(listOf("Set up"), titles())
  }

  /**
   * Counts the followings of the event's missions, to check a refresh replaces the previous one.
   */
  private inner class FollowedMissions : MissionRepository by missions {
    var followings = 0
    var active = 0

    override fun observeMissionsByEvent(eventId: String): Flow<Synced<List<Mission>>> {
      followings++
      return missions.observeMissionsByEvent(eventId).onStart { active++ }.onCompletion { active-- }
    }
  }

  private companion object {
    /** The longest a snackbar stays, with Android's accessibility "Time to take action" at most. */
    const val LONGEST_ACCESSIBLE_SNACKBAR_MILLIS = 120_000L
  }
}
