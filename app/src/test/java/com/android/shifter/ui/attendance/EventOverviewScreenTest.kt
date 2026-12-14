// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.swent.shifter.ui.attendance

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.Synced
import com.swent.shifter.model.checkin.CheckInMethod
import com.swent.shifter.model.checkin.FakeCheckInRepository
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventRepositoryException
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.model.mission.FakeMissionRepository
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.sync.FakeSyncTimeRepository
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.time.FakeMinuteClock
import com.swent.shifter.model.time.clockReading
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.User
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The role-aware Overview: which screen the signed-in user is shown, and what happens while that is
 * not known yet. The attendance itself is covered by [ManagerOverviewContentTest].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EventOverviewScreenTest {

  @get:Rule val compose = createComposeRule()

  private val start = Instant.parse("2027-06-20T08:00:00Z")
  private val events = FakeEventRepository()
  private val missions = FakeMissionRepository(clockReading { clock.now() })
  private val teams = FakeTeamRepository()
  private val users = FakeUserRepository(listOf(User("ann", "Ann", "ann@x.org")))
  private val checkIns = FakeCheckInRepository()
  private val clock = FakeMinuteClock(Instant.now())

  init {
    events.events +=
        Event(
            id = "event-1",
            organizerId = "organizer",
            title = "City Marathon",
            description = "",
            type = EventType.MUSIC,
            startAt = start,
            endAt = start.plus(Duration.ofDays(1)),
            location = EventLocation("Lausanne"),
            createdAt = start,
        )
    teams.teams +=
        Team(
            id = "logistics",
            eventId = "event-1",
            name = "Logistics",
            description = "",
            icon = "truck",
            managerId = "manager",
            createdAt = start,
        )
  }

  @After fun tearDown() = Dispatchers.resetMain()

  /** The screen for [userId], loaded, with a stand-in for the volunteer's planning of #204. */
  private fun show(
      userId: String,
      onAddMission: () -> Unit = {},
      onEditMission: ((String) -> Unit)? = null,
      onViewOnMap: () -> Unit = {},
  ) {
    // Unconfined, so the load the ViewModel starts has answered by the time the screen is read.
    Dispatchers.setMain(UnconfinedTestDispatcher())
    val viewModel =
        AttendanceViewModel(
            "event-1",
            userId,
            events,
            missions,
            teams,
            users,
            checkIns,
            FakeSyncTimeRepository(),
        )
    compose.setContent {
      ShifterTheme {
        EventOverviewScreen(
            viewModel = viewModel,
            volunteerOverview = { Text("Volunteer planning") },
            managerAutoCheckIn = { Text(OWN_CHECK_IN) },
            clock = clock,
            onViewOnMap = onViewOnMap,
            onAddMission = onAddMission,
            onEditMission = onEditMission,
        )
      }
    }
  }

  @Test
  fun managerOfATeam_isShownTheAttendanceOfTheEvent() {
    show("manager")

    compose.onNodeWithTag(ManagerOverviewTestTags.SCREEN).assertIsDisplayed()
    // Theirs rather than the organizer's: they are offered the mission form, and no subtitle.
    compose.onNodeWithTag(ManagerOverviewTestTags.ADD_MISSION_BUTTON).assertIsDisplayed()
    compose.onNodeWithTag(ManagerOverviewTestTags.SUBTITLE).assertDoesNotExist()
    compose.onNodeWithText("Volunteer planning").assertDoesNotExist()
  }

  @Test
  fun managerOfATeam_isShownTheirOwnCheckInAboveTheAttendance() {
    show("manager")

    val checkIn = compose.onNodeWithText(OWN_CHECK_IN).assertIsDisplayed().getBoundsInRoot()
    val attendance =
        compose.onNodeWithTag(ManagerOverviewTestTags.SCREEN).assertIsDisplayed().getBoundsInRoot()
    assertTrue(checkIn.bottom <= attendance.top)
  }

  @Test
  fun volunteerOfNoTeam_isNotShownTheManagersCheckIn() {
    show("ann")

    compose.onNodeWithText("Volunteer planning").assertIsDisplayed()
    compose.onNodeWithText(OWN_CHECK_IN).assertDoesNotExist()
  }

  @Test
  fun organizer_isShownTheAttendanceToo() {
    show("organizer")

    compose.onNodeWithTag(ManagerOverviewTestTags.SCREEN).assertIsDisplayed()
  }

  @Test
  fun volunteerOfNoTeam_isShownTheirOwnOverviewInstead() {
    show("ann")

    compose.onNodeWithText("Volunteer planning").assertIsDisplayed()
    compose.onNodeWithTag(ManagerOverviewTestTags.SCREEN).assertDoesNotExist()
  }

  @Test
  fun addMission_asAManager_opensTheForm() {
    var opened = 0
    show("manager", onAddMission = { opened++ })

    compose.onNodeWithTag(ManagerOverviewTestTags.ADD_MISSION_BUTTON).performClick()

    assertEquals(1, opened)
  }

  @Test
  fun addMission_asAVolunteerWhoManagesNoTeam_isNotShown() {
    show("ann")

    compose.onNodeWithText("Volunteer planning").assertIsDisplayed()
    compose.onNodeWithTag(ManagerOverviewTestTags.ADD_MISSION_BUTTON).assertDoesNotExist()
  }

  @Test
  fun editMission_asAManager_givesTheMissionId() {
    val mission = upcomingMission()
    val edited = mutableListOf<String>()
    show("manager", onEditMission = { edited += it })

    compose.onNodeWithTag(ManagerOverviewTestTags.edit(mission.id)).performClick()

    assertEquals(listOf(mission.id), edited)
  }

  @Test
  fun editMission_withoutCallback_isNotOffered() {
    val mission = upcomingMission()
    show("manager")

    compose.onNodeWithTag(ManagerOverviewTestTags.mission(mission.id)).assertIsDisplayed()
    compose.onNodeWithTag(ManagerOverviewTestTags.edit(mission.id)).assertDoesNotExist()
  }

  @Test
  fun whileTheRoleIsRead_neitherScreenIsShown() {
    // The dispatcher is left paused, so the load has not come back yet.
    Dispatchers.setMain(StandardTestDispatcher())
    val viewModel =
        AttendanceViewModel(
            "event-1",
            "manager",
            events,
            missions,
            teams,
            users,
            checkIns,
            FakeSyncTimeRepository(),
        )
    compose.setContent {
      ShifterTheme {
        EventOverviewScreen(
            viewModel = viewModel,
            volunteerOverview = { Text("Volunteer planning") },
            managerAutoCheckIn = {},
            clock = clock,
        )
      }
    }

    compose.onNodeWithText("Volunteer planning").assertDoesNotExist()
    compose.onNodeWithTag(ManagerOverviewTestTags.SCREEN).assertDoesNotExist()
    // The wait of the whole screen sits in its middle, not in a corner.
    val screen = compose.onRoot().getBoundsInRoot()
    val indicator = compose.onNodeWithContentDescription("Loading").getBoundsInRoot()
    assertEquals(screen.centerX.value, indicator.centerX.value, 1f)
    assertEquals(screen.centerY.value, indicator.centerY.value, 1f)
  }

  @Test
  fun whenTheRoleCannotBeRead_retryLoadsItAgain() {
    events.failure = EventRepositoryException.Unavailable()
    show("manager")

    // Nothing is assumed about someone whose part in the event is unknown.
    compose
        .onNodeWithTag(EventOverviewScreenTestTags.ROLE_LOAD_ERROR)
        .assertTextEquals("Could not load the missions.")
    compose.onNodeWithTag(ManagerOverviewTestTags.SCREEN).assertDoesNotExist()
    compose.onNodeWithText("Volunteer planning").assertDoesNotExist()

    events.failure = null
    compose.onNodeWithTag(EventOverviewScreenTestTags.ROLE_RETRY).performClick()

    compose.onNodeWithTag(ManagerOverviewTestTags.SCREEN).assertIsDisplayed()
  }

  @Test
  fun teamsOnlySaved_showThePlanningAfterTheGrace_thenTheAttendanceOnceTheirsIsListed() {
    // #809: back from the background, offline, with teams the phone never cached.
    val dispatcher = UnconfinedTestDispatcher()
    Dispatchers.setMain(dispatcher)
    val cachedTeams = MutableStateFlow(Synced(emptyList<Team>(), fromCache = true))
    val partial =
        object : TeamRepository by teams {
          override fun observeTeamsByEvent(eventId: String) = cachedTeams
        }
    val viewModel =
        AttendanceViewModel(
            "event-1",
            "manager",
            events,
            missions,
            partial,
            users,
            checkIns,
            FakeSyncTimeRepository(),
        )
    compose.setContent {
      ShifterTheme {
        EventOverviewScreen(
            viewModel = viewModel,
            volunteerOverview = { Text("Volunteer planning") },
            managerAutoCheckIn = {},
            clock = clock,
            onViewOnMap = {},
            onAddMission = {},
            onEditMission = null,
        )
      }
    }

    // The saved teams may only miss theirs for a moment: nothing is assumed yet.
    dispatcher.scheduler.advanceTimeBy(AttendanceViewModel.OFFLINE_GRACE_MILLIS - 500)
    compose.onNodeWithText("Volunteer planning").assertDoesNotExist()

    // Offline that long, the user gets the Planning rather than a spinner for as long as it lasts.
    dispatcher.scheduler.advanceTimeBy(501)
    compose.onNodeWithText("Volunteer planning").assertIsDisplayed()

    cachedTeams.value = Synced(teams.teams.toList(), fromCache = false)
    compose.onNodeWithTag(ManagerOverviewTestTags.SCREEN).assertIsDisplayed()
    compose.onNodeWithText("Volunteer planning").assertDoesNotExist()
  }

  @Test
  fun leavingTheScreen_sendsTheCheckInStillUndoable() {
    val mission = runningMissionWithAnn()
    var shown by mutableStateOf(true)
    Dispatchers.setMain(UnconfinedTestDispatcher())
    val viewModel =
        AttendanceViewModel(
            "event-1",
            "manager",
            events,
            missions,
            teams,
            users,
            checkIns,
            FakeSyncTimeRepository(),
        )
    compose.setContent {
      ShifterTheme {
        if (shown)
            EventOverviewScreen(
                viewModel = viewModel,
                volunteerOverview = {},
                managerAutoCheckIn = {},
                clock = clock,
            )
      }
    }
    scrollTo(ManagerOverviewTestTags.missionHeader(mission.id)).performClick()
    compose.waitForIdle()
    scrollTo(ManagerOverviewTestTags.checkIn(mission.id, "ann"))
    // Held, so the "Undo" snackbar cannot time out and send the check-in on its own.
    compose.mainClock.autoAdvance = false

    compose.onNodeWithTag(ManagerOverviewTestTags.checkIn(mission.id, "ann")).performClick()
    compose.mainClock.advanceTimeBy(SNACKBAR_SHOWN_MILLIS)
    compose.onNodeWithText("Undo").assertIsDisplayed()
    assertTrue("nothing is sent while it can be undone", checkIns.checkIns.isEmpty())

    // Gone with the screen, the snackbar can no longer send it: only leaving the screen can.
    shown = false
    compose.mainClock.autoAdvance = true
    compose.waitForIdle()

    val sent = checkIns.checkIns.single()
    assertEquals("ann", sent.userId)
    assertEquals(CheckInMethod.MANAGER, sent.method)
  }

  @Test
  fun undoTappedWhileShown_sendsNothing() {
    val mission = runningMissionWithAnn()
    show("manager")
    scrollTo(ManagerOverviewTestTags.missionHeader(mission.id)).performClick()
    compose.waitForIdle()
    scrollTo(ManagerOverviewTestTags.checkIn(mission.id, "ann"))
    compose.mainClock.autoAdvance = false

    compose.onNodeWithTag(ManagerOverviewTestTags.checkIn(mission.id, "ann")).performClick()
    compose.mainClock.advanceTimeBy(SNACKBAR_SHOWN_MILLIS)
    compose.onNodeWithText("Undo").performClick()
    compose.mainClock.advanceTimeBy(AttendanceViewModel.UNDO_TIMEOUT_MILLIS)

    assertTrue(checkIns.checkIns.isEmpty())
    // The clock runs again: scrolling her row back into view is an animation of its own.
    compose.mainClock.autoAdvance = true
    scrollTo(ManagerOverviewTestTags.checkIn(mission.id, "ann")).assertIsDisplayed()
  }

  @Test
  fun clockMovingOn_opensTheCheckInWindowOnItsOwn() {
    // Its check-in opens 15 min before the start, so 5 min from now.
    val mission = missionWithAnnStartingIn(Duration.ofMinutes(20))
    show("manager")
    scrollTo(ManagerOverviewTestTags.mission(mission.id))
    compose.onNodeWithText("Check-in not open yet").assertIsDisplayed()

    clock.advance(Duration.ofMinutes(6))

    scrollTo(ManagerOverviewTestTags.mission(mission.id)).assertIsDisplayed()
    compose.onNodeWithText("Check-in not open yet").assertDoesNotExist()
    scrollTo(ManagerOverviewTestTags.missionHeader(mission.id)).performClick()
    scrollTo(ManagerOverviewTestTags.checkIn(mission.id, "ann")).assertIsDisplayed()
  }

  @Test
  fun nowCard_checkIn_goesThroughTheSameUndoAsTheMissionList() {
    // Ten minutes in, past its grace period: the card reports Ann missing, with the one tap that
    // checks her in. It is the screen's one check-in path, so it is the same "Undo" as below.
    val mission = runningMissionWithAnn()
    show("manager")
    compose.mainClock.autoAdvance = false

    compose.onNodeWithTag(TeamNowCardTestTags.checkIn(mission.id, "ann")).performClick()
    compose.mainClock.advanceTimeBy(SNACKBAR_SHOWN_MILLIS)

    // Shown at once, kept a moment in green on the card, and not written while it can be undone.
    compose.onNodeWithText("Ann checked in").assertIsDisplayed()
    compose.onNodeWithTag(TeamNowCardTestTags.justCheckedIn(mission.id, "ann")).assertExists()
    assertTrue("nothing is sent while it can be undone", checkIns.checkIns.isEmpty())

    compose.onNodeWithText("Undo").performClick()
    compose.mainClock.advanceTimeBy(AttendanceViewModel.UNDO_TIMEOUT_MILLIS)

    // Undone: nothing was written, and the card reports her missing again.
    assertTrue(checkIns.checkIns.isEmpty())
    compose.onNodeWithTag(TeamNowCardTestTags.checkIn(mission.id, "ann")).assertExists()
  }

  @Test
  fun nowCard_viewOnMap_opensTheMap() {
    runningMissionWithAnn()
    var opened = 0
    show("manager", onViewOnMap = { opened++ })

    compose.onNodeWithTag(TeamNowCardTestTags.ACTION).performClick()

    assertEquals(1, opened)
  }

  /** Brings [tag] into the lazy list: the now card at the top can push a mission below the fold. */
  private fun scrollTo(tag: String): SemanticsNodeInteraction {
    compose.onNodeWithTag(ManagerOverviewTestTags.SCREEN).performScrollToNode(hasTestTag(tag))
    return compose.onNodeWithTag(tag)
  }

  private companion object {
    /** Long enough for the snackbar to be on screen, far shorter than it stays there. */
    const val SNACKBAR_SHOWN_MILLIS = 500L

    /** What the test draws in the manager's automatic check-in slot. */
    const val OWN_CHECK_IN = "Own check-in"
  }

  /**
   * A mission of the manager's team running now, as the screen's own clock reads it, with Ann
   * assigned and not checked in.
   */
  private fun runningMissionWithAnn() = runBlocking {
    missions
        .createMission(
            Mission(
                eventId = "event-1",
                title = "Set up",
                description = "",
                teamId = "logistics",
                volunteersNeeded = 1,
                startAt = Instant.now().minus(Duration.ofMinutes(10)),
                endAt = Instant.now().plus(Duration.ofHours(1)),
                assigneeIds = listOf("ann"),
                createdAt = start,
            )
        )
        .value
  }

  /**
   * A mission of the manager's team still to come, so it can be changed. Dated from now, as the
   * screen reads the real clock: a fixed date would make it completed once that date has passed.
   */
  private fun upcomingMission() = runBlocking {
    val startAt = Instant.now().plus(Duration.ofDays(1))
    missions
        .createMission(
            Mission(
                eventId = "event-1",
                title = "Set up",
                description = "",
                teamId = "logistics",
                volunteersNeeded = 1,
                startAt = startAt,
                endAt = startAt.plus(Duration.ofHours(1)),
                createdAt = start,
            )
        )
        .value
  }

  /** A mission of the manager's team starting [startsIn] after the fake clock's now, with Ann. */
  private fun missionWithAnnStartingIn(startsIn: Duration) = runBlocking {
    val startAt = clock.now().plus(startsIn)
    missions
        .createMission(
            Mission(
                eventId = "event-1",
                title = "Set up",
                description = "",
                teamId = "logistics",
                volunteersNeeded = 1,
                startAt = startAt,
                endAt = startAt.plus(Duration.ofHours(1)),
                assigneeIds = listOf("ann"),
                createdAt = start,
            )
        )
        .value
  }
}

private val DpRect.centerX: Dp
  get() = (left + right) / 2

private val DpRect.centerY: Dp
  get() = (top + bottom) / 2
