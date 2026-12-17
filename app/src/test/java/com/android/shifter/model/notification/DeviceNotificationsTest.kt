// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.notification

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.checkin.FakeCheckInRepository
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.FakeMembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.mission.FakeMissionRepository
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.notification.NotificationData.Key
import com.swent.shifter.model.notification.NotificationData.Value
import com.swent.shifter.model.sync.FakeSyncTimeRepository
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.theme.FakeThemeRepository
import com.swent.shifter.model.user.FakeAccountLocalData
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.User
import io.mockk.mockk
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Covers what the engine of the phone is built from: its formats, its checks, its notifier and its
 * stores.
 */
@RunWith(RobolectricTestRunner::class)
class DeviceNotificationsTest {

  private val context: Context = ApplicationProvider.getApplicationContext()
  private val manager = context.getSystemService(NotificationManager::class.java)
  private val events = FakeEventRepository()
  private val missions = FakeMissionRepository(Clock.fixed(NOW, ZoneOffset.UTC))
  private val inbox = FakeNotificationInbox(clock = { NOW })
  private val requests = FakeMembershipRequestRepository()
  private val teams = FakeTeamRepository()
  private val repositories =
      RepositoryProvider(
          mockk(),
          events,
          FakeUserRepository(listOf(User(uid = "bob", displayName = "Bob", email = "bob@x.ch"))),
          requests,
          missions,
          teams,
          FakeCheckInRepository(),
          mockk(),
          mockk(),
          inbox,
          mockk(),
          mockk(),
          mockk(),
          mockk(),
          FakeAccountLocalData(),
          mockk(),
          FakeSyncTimeRepository(),
          FakeThemeRepository(),
          mockk(),
      )

  @Before
  fun setUp() {
    // The missed check-in asks WorkManager for its next runs, as in the app.
    WorkManagerTestInitHelper.initializeTestWorkManager(context)
  }

  @Test
  fun runChecks_showsAMissionShortOfVolunteers_inTheStatusBar() = runTest {
    val missionId = createShortMission()

    DeviceNotifications(context, repositories).engine.runChecks(ORGANIZER, NOW)

    assertTrue("OPEN_SPOTS:$missionId" in manager.activeNotifications.map { it.tag })
  }

  @Test
  fun handleInbox_showsTheMissionAndDecisionNotifications_inTheStatusBar() = runTest {
    val line = MissionLine("m1", "Serve at the bar", NOW, NOW + Duration.ofHours(2))
    inbox.deliver(
        listOf(VOLUNTEER),
        NotificationKind.MISSION_ASSIGNED,
        "e1",
        "Food drive",
        ORGANIZER,
        mapOf(Key.CHANGE to Value.ADDED, Key.MISSIONS to line.encode()),
    )
    inbox.deliver(
        listOf(VOLUNTEER),
        NotificationKind.MISSION_CHANGED,
        "e2",
        "Marathon",
        ORGANIZER,
        mapOf(Key.WHAT to Value.TIME, Key.MISSIONS to line.encode()),
    )
    inbox.deliver(
        listOf(VOLUNTEER),
        NotificationKind.APPLICATION_DECIDED,
        "e3",
        "Summer Festival",
        ORGANIZER,
        mapOf(Key.DECISION to Value.ACCEPTED),
    )

    DeviceNotifications(context, repositories).engine.handleInbox(VOLUNTEER, NOW)

    val shown = manager.activeNotifications.map { it.tag }
    assertTrue("MISSION_ASSIGNED:e1" in shown)
    assertTrue("MISSION_CHANGED:e2" in shown)
    assertTrue("APPLICATION_DECIDED:e3" in shown)
  }

  @Test
  fun handleInbox_showsATeamChange_inTheStatusBar() = runTest {
    val delivered =
        inbox
            .deliver(
                listOf(MANAGER),
                NotificationKind.TEAM_CHANGED,
                "e3",
                "Summer Festival",
                ORGANIZER,
                mapOf(
                    Key.CHANGE to Value.JOINED,
                    Key.USER_NAME to "Alice Martin",
                    Key.TEAM_NAME to "Bar",
                ),
            )
            .single()

    DeviceNotifications(context, repositories).engine.handleInbox(MANAGER, NOW)

    assertTrue("TEAM_CHANGED:${delivered.id}" in manager.activeNotifications.map { it.tag })
  }

  @Test
  fun handleInbox_showsAnAnnouncement_inTheStatusBar() = runTest {
    inbox.deliver(
        listOf(VOLUNTEER),
        NotificationKind.ANNOUNCEMENT,
        "e4",
        "Summer Festival",
        ORGANIZER,
        mapOf(Key.CHANNEL to "GENERAL", Key.PREVIEW to "Gates open at 18:00."),
    )

    DeviceNotifications(context, repositories).engine.handleInbox(VOLUNTEER, NOW)

    assertTrue("ANNOUNCEMENT:e4/GENERAL" in manager.activeNotifications.map { it.tag })
  }

  @Test
  fun runChecks_showsAVolunteerMissingTheirCheckIn_inTheStatusBar() = runTest {
    val missionId = createMissedMission()

    DeviceNotifications(context, repositories).engine.runChecks(MANAGER, NOW)

    assertTrue("MISSED_CHECK_IN:$missionId:bob" in manager.activeNotifications.map { it.tag })
  }

  @Test
  fun runChecks_inANewProcess_remembersWhatWasShown() = runTest {
    createShortMission()
    DeviceNotifications(context, repositories).engine.runChecks(ORGANIZER, NOW)
    manager.cancelAll()

    DeviceNotifications(context, repositories).engine.runChecks(ORGANIZER, NOW)

    assertEquals(emptyList<String>(), manager.activeNotifications.map { it.tag })
  }

  /** Creates an event of [ORGANIZER] with a mission in an hour still needing a volunteer. */
  private suspend fun createShortMission(): String {
    val event = createEvent()
    val startAt = NOW + Duration.ofHours(1)
    return missions
        .createMission(mission(event.id, "team", startAt, assigneeIds = emptyList()))
        .value
        .id
  }

  /**
   * Creates an event where [MANAGER] was accepted and manages a team, whose mission started 15 min
   * ago without Bob, its assignee, checking in.
   */
  private suspend fun createMissedMission(): String {
    val event = createEvent()
    requests.add(
        event.id,
        MembershipRequest(
            userId = MANAGER,
            teamId = "any",
            availability = listOf(AvailabilitySlot(NOW, NOW + Duration.ofHours(4))),
            status = MembershipRequestStatus.ACCEPTED,
            createdAt = NOW - Duration.ofDays(10),
        ),
    )
    val team =
        teams
            .createTeam(
                Team(
                    eventId = event.id,
                    name = "Bar",
                    description = "",
                    icon = "bar",
                    managerId = MANAGER,
                    createdAt = NOW - Duration.ofDays(20),
                )
            )
            .value
    val startAt = NOW - Duration.ofMinutes(15)
    return missions.createMission(mission(event.id, team.id, startAt, listOf("bob"))).value.id
  }

  private suspend fun createEvent() =
      events.createEvent(
          Event(
              organizerId = ORGANIZER,
              title = "Food drive",
              description = "",
              type = EventType.MARKET,
              startAt = NOW - Duration.ofDays(1),
              endAt = NOW + Duration.ofDays(1),
              location = EventLocation("Rue du Marché 1, Lausanne"),
              createdAt = NOW - Duration.ofDays(30),
          )
      )

  /** A mission of [teamId] needing one volunteer, from [startAt] for 2 h. */
  private fun mission(
      eventId: String,
      teamId: String,
      startAt: Instant,
      assigneeIds: List<String>,
  ) =
      Mission(
          eventId = eventId,
          title = "Set up the stands",
          description = "",
          teamId = teamId,
          volunteersNeeded = 1,
          startAt = startAt,
          endAt = startAt + Duration.ofHours(2),
          assigneeIds = assigneeIds,
          createdAt = NOW - Duration.ofDays(7),
          completed = false,
      )

  private companion object {
    const val ORGANIZER = "organizer"
    const val VOLUNTEER = "volunteer"
    const val MANAGER = "manager"
    val NOW: Instant = Instant.parse("2026-11-27T08:00:00Z")
  }
}
