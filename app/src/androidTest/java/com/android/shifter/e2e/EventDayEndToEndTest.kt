// Co-authored-by: Codex <codex@openai.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.e2e

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.R
import com.swent.shifter.e2e.EndToEndDriver.Companion.TIMEOUT_MILLIS
import com.swent.shifter.e2e.EndToEndDriver.GoogleAccount
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.model.checkin.CheckIn
import com.swent.shifter.model.checkin.CheckInMethod
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.location.accurate
import com.swent.shifter.model.mission.MissionLocation
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.ui.attendance.ManagerOverviewTestTags
import com.swent.shifter.ui.components.JoinCodeCardTestTags
import com.swent.shifter.ui.components.OfflineNoticeTestTags
import com.swent.shifter.ui.components.nowcard.NowCardTestTags
import com.swent.shifter.ui.event.CreateEventFlowTestTags
import com.swent.shifter.ui.events.MyEventsTestTags
import com.swent.shifter.ui.navigation.OrganizerTabs
import com.swent.shifter.ui.overview.OrganizerOverviewScreenTestTags
import com.swent.shifter.ui.overview.VolunteerOverviewTestTags
import com.swent.shifter.ui.people.ManagerDialogTestTags
import com.swent.shifter.ui.people.ParticipantsListTestTags
import com.swent.shifter.ui.people.PeopleScreenTestTags
import com.swent.shifter.ui.planning.PlanningScreenTestTags
import com.swent.shifter.ui.planning.PlanningTestTags
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The M2 end-to-end event day, through the whole app as three people use it on one phone.
 *
 * An organizer creates an event starting in a few minutes and its team. A future manager and a
 * volunteer apply to the team with its code. The organizer accepts both, appoints the manager, and
 * adds a mission assigned to the volunteer, then places it at the desk. The volunteer then finds
 * the mission in their Planning, and is checked in automatically once their position reaches it,
 * but not while they are still away. The manager finally sees them present in the Attendance. The
 * same day is also played with the volunteer offline when they reach the mission: the check-in is
 * kept on the phone and reaches the manager once the connection is back. Last, the volunteer opens
 * their event once online, then again without a connection, as on site: My Events, their role,
 * their Planning with the mission's address and what they do there still show, saying since when
 * they were saved (#35).
 *
 * Everything goes through the screens and the production repositories, on the Auth and Firestore
 * emulators, driven by [EndToEndDriver]. Only the position is a fake, [MovableLocationProvider], as
 * the GPS cannot be moved; Firestore is read along the way to check what was stored.
 */
@RunWith(AndroidJUnit4::class)
class EventDayEndToEndTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private val app = EndToEndDriver(composeTestRule)
  private val repositories = app.repositories
  private val context = app.context

  private val organizer = GoogleAccount("Olga")
  private val manager = GoogleAccount("Maya")
  private val volunteer = GoogleAccount("Victor")

  /** The volunteer's phone, far from the mission at first. */
  private val location = MovableLocationProvider(start = accurate(AWAY))

  @After
  fun tearDown() {
    app.cleanUp()
  }

  @Test
  fun eventDay_fromAssignmentToAttendance_showsTheVolunteerPresent() {
    val day = prepareEventDay()

    // ── 5. The volunteer finds the mission in their Planning, and is checked in on arrival ──
    openPlanningAsVolunteer(day)

    // Away from the desk, the positions read leave the volunteer unchecked.
    val readAway = location.emitted.get()
    composeTestRule.waitUntil(TIMEOUT_MILLIS) { location.emitted.get() >= readAway + 3 }
    assertNoNode(PlanningTestTags.checkIn(day.missionId))
    assertEquals(emptyList<CheckIn>(), checkInsOf(day.eventId, day.volunteerId))

    // At the desk, they are checked in on their own, and the Planning and the now card say so.
    location.position = accurate(DESK_POINT)
    app.waitForNode(PlanningTestTags.checkIn(day.missionId), useUnmergedTree = true)
    val checkedInAt = context.getString(R.string.now_card_checked_in_at, "").trim()
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodes(
              hasText(checkedInAt, substring = true) and
                  hasAnyAncestor(hasTestTag(NowCardTestTags.CARD)),
              useUnmergedTree = true,
          )
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    assertConfirmedCheckIn(day)
    app.backTo(MyEventsTestTags.STAFF_SCREEN)
    app.signOut()

    // ── 6. The manager sees the volunteer present in the Attendance ──
    assertPresentForTheManager(day)
  }

  @Test
  fun eventDay_checkInOffline_reachesTheManagerOnceBackOnline() {
    val day = prepareEventDay()

    // ── 5. The volunteer opens their Planning, then loses the connection on the way to the desk ──
    openPlanningAsVolunteer(day)
    app.withoutConnection {
      location.position = accurate(DESK_POINT)
      // The check-in is kept on the phone: the Planning shows it, but the backend has nothing yet.
      app.waitForNode(PlanningTestTags.checkIn(day.missionId), useUnmergedTree = true)
      val kept = checkInsOf(day.eventId, day.volunteerId).single()
      assertEquals(day.missionId, kept.missionId)
      assertTrue("The check-in was confirmed while offline", kept.pending)
      assertFalse(
          "The check-in reached the backend offline",
          runBlocking { FirestoreEmulatorAdmin.documentExists(day.checkInPath) },
      )
      // The volunteer walks on before the connection is back: had the offline check-in been lost,
      // no position at the desk could make a new one, online, in its place.
      location.position = accurate(AWAY)
      val readAway = location.emitted.get()
      composeTestRule.waitUntil(TIMEOUT_MILLIS) { location.emitted.get() >= readAway + 3 }
    }

    // ── 6. Back online, the check-in reaches the backend on its own ──
    // Firestore only sends a user's pending writes while they are signed in: the volunteer stays
    // signed in until it is confirmed.
    assertConfirmedCheckIn(day)
    assertTrue(
        "The confirmed check-in is not on the backend",
        runBlocking { FirestoreEmulatorAdmin.documentExists(day.checkInPath) },
    )
    app.backTo(MyEventsTestTags.STAFF_SCREEN)
    app.signOut()

    // ── 7. The manager sees the volunteer present in the Attendance ──
    assertPresentForTheManager(day)
  }

  @Test
  fun eventDay_offlineAfterOneOpening_showsTheVolunteersEssentials() {
    val day = prepareEventDay()

    // ── 5. The volunteer opens their event once online, then loses the connection on site ──
    openPlanningAsVolunteer(day)
    app.backTo(MyEventsTestTags.STAFF_SCREEN)
    app.withoutConnection {
      // My Events says its cards were saved, since when, and still names the volunteer's role.
      waitForNodeIn(hasTestTag(OfflineNoticeTestTags.LAST_SYNCED), MyEventsTestTags.OFFLINE_NOTICE)
      waitForNodeIn(
          hasText(context.getString(R.string.my_events_role_volunteer)),
          MyEventsTestTags.eventCard(day.eventId),
      )

      // The event opens on the volunteer's Overview, not on an endless wait for their role.
      app.click(MyEventsTestTags.eventCard(day.eventId))
      app.waitForNode(VolunteerOverviewTestTags.SCREEN)
      app.waitForNode(PlanningTestTags.mission(day.missionId))
      composeTestRule
          .onNodeWithTag(PlanningTestTags.address(day.missionId), useUnmergedTree = true)
          .assertTextContains(DESK.address)
      // What they do there, under the mission once expanded.
      composeTestRule
          .onNodeWithTag(PlanningTestTags.mission(day.missionId))
          .performScrollTo()
          .performClick()
      app.waitForNode(PlanningTestTags.description(day.missionId), useUnmergedTree = true)
      waitForNodeIn(
          hasTestTag(OfflineNoticeTestTags.LAST_SYNCED),
          PlanningScreenTestTags.OFFLINE_NOTICE,
      )
      assertNoNode(PlanningScreenTestTags.LOADING)
      assertNoNode(PlanningScreenTestTags.ERROR)
    }

    // ── 6. Back online, the Planning is followed from the backend again, on its own ──
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(PlanningScreenTestTags.OFFLINE_NOTICE)
          .fetchSemanticsNodes()
          .isEmpty()
    }
    app.waitForNode(PlanningTestTags.mission(day.missionId))
    app.backTo(MyEventsTestTags.STAFF_SCREEN)
    app.signOut()
  }

  /** What [prepareEventDay] set up, for the steps that follow. */
  private class EventDay(val eventId: String, val missionId: String, val volunteerId: String) {
    /** Where the volunteer's check-in to the mission is stored. */
    val checkInPath = "events/$eventId/missions/$missionId/checkIns/$volunteerId"
  }

  /**
   * Launches the app and goes through the steps every event day starts with: the organizer creates
   * an event starting soon and its team, the manager and the volunteer apply to it, the organizer
   * accepts both, appoints the manager, and adds a mission assigned to the volunteer, then places
   * it at the [DESK]. Leaves the app signed out.
   */
  private fun prepareEventDay(): EventDay {
    // Near the start of an event day (DAY_STARTS_AT_HOUR), the mission falls on the next day and
    // the card has nothing to show for it.
    assumeFalse(LocalTime.now() in LocalTime.of(3, 30)..LocalTime.of(4, 0))
    app.launchApp(location)

    // ── 1. The organizer creates an event starting soon and its team, and gets the join code ──
    // Soon, as the check-in opens shortly before a mission starts: in 10 to 14 minutes, on a
    // fifth minute, as the time picker's dial only offers those.
    val soon = LocalDateTime.now(ZoneId.systemDefault()).plusMinutes(10)
    val start = soon.truncatedTo(ChronoUnit.MINUTES).plusMinutes((5 - soon.minute % 5) % 5L)
    val organizerId = app.signInAs(organizer, chooses = UserMode.ORGANIZER)
    app.click(MyEventsTestTags.CREATE_EVENT_BUTTON)
    app.fillAndSubmitEventForm(
        "Paléo Festival",
        start = start,
        end = start.plusDays(1),
        team = "Welcome",
    )

    // The event and its team are written once Create is tapped, then the join code shows.
    app.waitForNode(JoinCodeCardTestTags.CODE)
    val event = runBlocking {
      repositories.eventRepository.getEventsByOrganizer(organizerId).single()
    }
    app.registerEvent(event.id)
    assertEquals(start.atZone(ZoneId.systemDefault()).toInstant(), event.startAt)
    // The event starts within minutes, so the slot opened as it was created (#1157) has started
    // by the time the volunteers apply, and nobody could pick it. The organizer closes it, as from
    // the Shifts tab, so they apply to the team alone, as to an event with no shift.
    runBlocking {
      repositories.shiftRepository.getShifts(event.id).forEach {
        repositories.shiftRepository.closeSlot(event.id, it.id)
      }
    }

    val team = runBlocking { repositories.teamRepository.getTeamsByEvent(event.id).single() }
    // Deleted before its event, as Firestore does not cascade the deletion.
    app.createdPaths.add(0, "events/${event.id}/teams/${team.id}")
    val joinCode = app.textOf(composeTestRule.onNodeWithTag(JoinCodeCardTestTags.CODE))
    app.click(CreateEventFlowTestTags.DONE_BUTTON)
    app.waitForNode(MyEventsTestTags.eventCard(event.id))
    app.signOut()

    // ── 2. The future manager and the volunteer apply to the team with the code ──
    val managerId = applyAs(manager, joinCode, event.title, team.id)
    val volunteerId = applyAs(volunteer, joinCode, event.title, team.id)
    app.createdPaths.add(0, "eventParticipants/${event.id}")
    for (id in listOf(managerId, volunteerId)) {
      app.createdPaths.add(0, "events/${event.id}/membershipRequests/$id")
    }

    // ── 3. The organizer accepts both, and appoints the manager of the team ──
    app.signInAs(organizer, enters = UserMode.ORGANIZER)
    app.click(MyEventsTestTags.eventCard(event.id))
    app.acceptRequests(managerId, volunteerId)

    app.click(PeopleScreenTestTags.PARTICIPANTS_TAB)
    app.click(ParticipantsListTestTags.participantCard(managerId))
    app.click(ParticipantsListTestTags.managerButton(managerId))
    app.click(ManagerDialogTestTags.CONFIRM_BUTTON)
    // The card merges its badge into itself.
    app.waitForNode(ParticipantsListTestTags.managerBadge(managerId), useUnmergedTree = true)
    val managed = runBlocking { repositories.teamRepository.getTeam(event.id, team.id) }
    assertEquals(managerId, managed?.managerId)
    // A manager leads the members without being one of them: only the volunteer can be assigned.
    assertEquals(listOf(volunteerId), managed?.memberIds)

    // ── 4. The organizer adds a mission assigned to the volunteer, then places it at the desk ──
    app.click(OrganizerTabs.Overview.testTag)
    app.click(OrganizerOverviewScreenTestTags.ADD_MISSION_BUTTON)
    app.addMissionForTeam(
        team.id,
        "Welcome desk",
        startHour = start.hour,
        assigneeId = volunteerId,
    )

    app.waitForNode(OrganizerOverviewScreenTestTags.SCREEN)
    val mission = runBlocking {
      repositories.missionRepository.getMissionsByEvent(event.id).single()
    }
    // Deleted before its event, and its check-ins before it.
    app.createdPaths.add(0, "events/${event.id}/missions/${mission.id}")
    assertEquals("Welcome desk", mission.title)
    // The form gives no place: it is chosen on a map, which a Compose test cannot tap (#747). The
    // organizer places it through the repository instead, while still signed in, which also tells
    // the volunteer that the place changed.
    assertNull(mission.location)
    runBlocking { repositories.missionRepository.updateMission(mission.copy(location = DESK)) }
    assertEquals(
        DESK,
        runBlocking { repositories.missionRepository.getMission(event.id, mission.id) }?.location,
    )
    assertEquals(listOf(volunteerId), mission.assigneeIds)
    assertEquals(event.startAt, mission.startAt)
    assertEquals(mission.startAt.plus(Duration.ofHours(1)), mission.endAt)
    app.waitForNode(OrganizerOverviewScreenTestTags.mission(mission.id))
    app.backTo(MyEventsTestTags.ORGANIZER_SCREEN)
    app.signOut()
    return EventDay(event.id, mission.id, volunteerId).also {
      app.createdPaths.add(0, it.checkInPath)
    }
  }

  /** Signs the volunteer in and opens the event, where their Planning shows the mission. */
  private fun openPlanningAsVolunteer(day: EventDay) {
    app.signInAs(volunteer)
    app.click(MyEventsTestTags.eventCard(day.eventId))
    app.waitForNode(PlanningTestTags.mission(day.missionId))
    composeTestRule
        .onNodeWithTag(PlanningTestTags.address(day.missionId), useUnmergedTree = true)
        .assertTextContains(DESK.address)
    app.waitForNode(NowCardTestTags.CARD)
  }

  /**
   * Waits until the backend has confirmed the volunteer's check-in to the mission, and checks it is
   * the one they made themselves.
   */
  private fun assertConfirmedCheckIn(day: EventDay) {
    val checkIn = runBlocking {
      withTimeout(TIMEOUT_MILLIS) {
        repositories.checkInRepository
            .observeMyCheckIns(day.eventId, day.volunteerId)
            .first { checkIns -> checkIns.any { !it.pending } }
            .single()
      }
    }
    assertEquals(day.missionId, checkIn.missionId)
    assertEquals(CheckInMethod.SELF, checkIn.method)
    assertEquals(day.volunteerId, checkIn.checkedInBy)
  }

  /** Signs the manager in, who sees the volunteer present at the mission in the Attendance. */
  private fun assertPresentForTheManager(day: EventDay) {
    app.signInAs(manager)
    app.click(MyEventsTestTags.eventCard(day.eventId))
    app.waitForNode(ManagerOverviewTestTags.SCREEN)
    // The now card, drawn above the missions as soon as they arrive, leaves the mission below the
    // fold, where the lazy list has not composed it: its counter is read once scrolled to.
    app.waitForNode(NowCardTestTags.CARD)
    composeTestRule
        .onNodeWithTag(ManagerOverviewTestTags.SCREEN)
        .performScrollToNode(hasTestTag(ManagerOverviewTestTags.missionHeader(day.missionId)))
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      // The card's header merges its counter into itself.
      app.textOrNull(ManagerOverviewTestTags.counter(day.missionId), useUnmergedTree = true) ==
          context.getString(R.string.attendance_counter, "1", 1)
    }
    app.click(ManagerOverviewTestTags.missionHeader(day.missionId))
    app.waitForNode(ManagerOverviewTestTags.present(day.missionId))
    composeTestRule
        .onNode(
            hasText(volunteer.name) and
                hasAnyAncestor(hasTestTag(ManagerOverviewTestTags.present(day.missionId))),
            useUnmergedTree = true,
        )
        .assertExists()
    assertNoNode(ManagerOverviewTestTags.expected(day.missionId))
    assertNoNode(ManagerOverviewTestTags.missing(day.missionId))
    composeTestRule
        .onNodeWithTag(ManagerOverviewTestTags.counter(day.missionId), useUnmergedTree = true)
        .assertTextEquals(context.getString(R.string.attendance_counter, "1", 1))
  }

  /** Signs [account] in, applies to [teamId] with [joinCode], signs out, and returns their id. */
  private fun applyAs(
      account: GoogleAccount,
      joinCode: String,
      eventTitle: String,
      teamId: String,
  ): String {
    val id = app.signInAs(account)
    app.waitForNode(MyEventsTestTags.EMPTY_STATE)
    app.applyWithCode(joinCode, eventTitle, teamId)
    app.backTo(MyEventsTestTags.STAFF_SCREEN)
    app.signOut()
    return id
  }

  /**
   * The check-ins of [userId] in [eventId], as this phone's Firestore has them now: from its cache,
   * pending ones included, while offline.
   */
  private fun checkInsOf(eventId: String, userId: String): List<CheckIn> = runBlocking {
    withTimeout(TIMEOUT_MILLIS) {
      repositories.checkInRepository.observeMyCheckIns(eventId, userId).first()
    }
  }

  /**
   * Waits until a node matching [matcher] shows inside the node tagged [ancestorTag], which may
   * merge it into itself, as a card or a notice does.
   */
  private fun waitForNodeIn(matcher: SemanticsMatcher, ancestorTag: String) {
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodes(matcher and hasAnyAncestor(hasTestTag(ancestorTag)), useUnmergedTree = true)
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
  }

  private fun assertNoNode(tag: String) {
    assertTrue(
        "Unexpected node $tag",
        composeTestRule
            .onAllNodesWithTag(tag, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .isEmpty(),
    )
  }

  private companion object {
    /** Where the welcome desk is, in Nyon. */
    val DESK_POINT = GeoPosition(46.3820, 6.2390)
    val DESK = MissionLocation("Place du Château, Nyon", DESK_POINT)

    /** About 2 km north of the desk, far outside the check-in radius. */
    val AWAY = GeoPosition(46.4000, 6.2390)
  }
}
