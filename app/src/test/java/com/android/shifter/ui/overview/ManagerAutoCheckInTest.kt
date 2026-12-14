// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.overview

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.checkin.CheckInEligibility
import com.swent.shifter.model.checkin.FakeCheckInRepository
import com.swent.shifter.model.location.FakeLocationProvider
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.location.LocationStatus
import com.swent.shifter.model.location.accurate
import com.swent.shifter.model.mission.FakeMissionRepository
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionLocation
import com.swent.shifter.model.mission.MissionRepositoryException
import com.swent.shifter.ui.checkin.AutoCheckInViewModel
import com.swent.shifter.ui.location.LocationPermissionTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The automatic check-in of a manager, above the attendance of their Overview (#319). */
@RunWith(AndroidJUnit4::class)
class ManagerAutoCheckInTest {

  @get:Rule val compose = createComposeRule()

  private val missions = FakeMissionRepository()
  private val checkIns = FakeCheckInRepository(currentUserId = MANAGER)

  @After fun tearDown() = Dispatchers.resetMain()

  /** The manager's check-in, every position eligible, with the location as [location] gives it. */
  private fun show(location: FakeLocationProvider = FakeLocationProvider()) {
    // Unconfined, so the missions the ViewModel follows have come by the time the screen is read.
    Dispatchers.setMain(UnconfinedTestDispatcher())
    val autoCheckIn =
        AutoCheckInViewModel(
            missions,
            checkIns,
            location,
            { MANAGER },
            { _, _, _ -> CheckInEligibility.Eligible },
            { NOW },
        )
    compose.setContent { ShifterTheme { ManagerAutoCheckIn(autoCheckIn) } }
  }

  /** A mission of the manager's running now, with a place, or without one when [at] is null. */
  private fun managerMission(at: MissionLocation? = DESK) = runBlocking {
    missions
        .createMission(
            Mission(
                eventId = EVENT,
                title = "Welcome desk",
                description = "",
                volunteersNeeded = 1,
                startAt = NOW,
                endAt = NOW.plus(Duration.ofHours(1)),
                location = at,
                assigneeIds = listOf(MANAGER),
                createdAt = NOW,
            )
        )
        .value
  }

  @Test
  fun withAnOpenMission_checksTheManagerIn() {
    val mission = managerMission()
    val location = FakeLocationProvider()
    show(location)

    runBlocking { location.emit(accurate(DESK_POINT)) }
    compose.waitForIdle()

    assertEquals(listOf(mission.id), checkIns.checkIns.map { it.missionId })
  }

  @Test
  fun withAnOpenMission_andTheLocationDenied_asksForIt() {
    managerMission()
    show(FakeLocationProvider(LocationStatus.DENIED))

    compose.onNodeWithTag(VolunteerOverviewTestTags.LOCATION_GATE).assertIsDisplayed()
  }

  @Test
  fun withAnOpenMission_andTheLocationDenied_asksWithTheCompactGate() {
    managerMission()
    show(FakeLocationProvider(LocationStatus.DENIED))

    // The compact gate puts its action on the row of its message, so the attendance keeps room.
    val message = compose.onNodeWithTag(LocationPermissionTestTags.MESSAGE).getBoundsInRoot()
    val action = compose.onNodeWithTag(LocationPermissionTestTags.ACTION).getBoundsInRoot()
    assertTrue(action.top < message.bottom)
  }

  @Test
  fun withoutAMissionToCheckInTo_asksNothing() {
    // A mission without a place has no automatic check-in.
    managerMission(at = null)
    show(FakeLocationProvider(LocationStatus.DENIED))

    compose.onNodeWithTag(VolunteerOverviewTestTags.LOCATION_GATE).assertDoesNotExist()
  }

  @Test
  fun missionsFailing_withAnOpenMission_showTheNotice() {
    managerMission()
    show()

    missions.failure = MissionRepositoryException.Unavailable()
    compose.waitForIdle()

    compose.onNodeWithTag(VolunteerOverviewTestTags.CHECK_IN_STOPPED).assertIsDisplayed()
  }

  private companion object {
    const val EVENT = "event-1"
    const val MANAGER = "manager"
    val NOW: Instant = Instant.parse("2027-06-20T10:00:00Z")
    val DESK_POINT = GeoPosition(46.52, 6.57)
    val DESK = MissionLocation("Welcome desk", DESK_POINT)
  }
}
