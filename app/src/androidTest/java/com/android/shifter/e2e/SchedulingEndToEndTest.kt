// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.e2e

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.R
import com.swent.shifter.e2e.EndToEndDriver.Companion.TIMEOUT_MILLIS
import com.swent.shifter.e2e.EndToEndDriver.GoogleAccount
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.shift.ShiftSchema
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.ui.event.EventCreatedScreenTestTags
import com.swent.shifter.ui.events.MyEventsTestTags
import com.swent.shifter.ui.membership.MembershipRequestsTestTags
import com.swent.shifter.ui.navigation.OrganizerTabs
import com.swent.shifter.ui.overview.OrganizerOverviewScreenTestTags
import com.swent.shifter.ui.people.PeopleScreenTestTags
import com.swent.shifter.ui.planning.PlanningTestTags
import com.swent.shifter.ui.team.TeamSetupScreenTestTags
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The M3 end-to-end scheduling, through the whole app as two people use it on one phone.
 *
 * An organizer creates an event and its team, and opens two of its shifts. A volunteer applies to
 * the team, choosing only the first shift: that is when they can work. The organizer accepts them
 * and adds two missions, unassigned, one in each shift. Generating the schedule proposes the
 * volunteer for the one in their shift only, and accepting the proposal assigns them to it and
 * leaves the other one empty. The volunteer then finds the mission in their Planning.
 *
 * Everything goes through the screens and the production repositories, on the Auth and Firestore
 * emulators, driven by [EndToEndDriver]; Firestore is read along the way to check what was stored.
 */
@RunWith(AndroidJUnit4::class)
class SchedulingEndToEndTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private val app = EndToEndDriver(composeTestRule)
  private val repositories = app.repositories
  private val context = app.context

  private val organizer = GoogleAccount("Olga")
  private val volunteer = GoogleAccount("Victor")

  @After
  fun tearDown() {
    app.cleanUp()
  }

  @Test
  fun schedule_fromChosenShiftsToAcceptance_putsTheMissionInTheVolunteersPlanning() {
    app.launchApp()

    // ── 1. The organizer creates the event and its team, and gets the join code ──
    val organizerId = app.signInAs(organizer, chooses = UserMode.ORGANIZER)
    app.click(MyEventsTestTags.CREATE_EVENT_BUTTON)
    app.fillAndSubmitEventForm(
        "Paléo Festival",
        start = EVENT_DAY.atTime(EVENT_START_HOUR, 0),
        end = EVENT_DAY.plusDays(1).atTime(EVENT_START_HOUR, 0),
    )

    app.waitForNode(TeamSetupScreenTestTags.ACTIVE_FORM)
    val event = runBlocking {
      repositories.eventRepository.getEventsByOrganizer(organizerId).single()
    }
    app.createdPaths += "events/${event.id}"

    app.createTeam("Logistics")
    val team = runBlocking { repositories.teamRepository.getTeamsByEvent(event.id).single() }
    // Deleted before its event, as Firestore does not cascade the deletion.
    app.createdPaths.add(0, "events/${event.id}/teams/${team.id}")
    app.waitForNode(TeamSetupScreenTestTags.savedTeam(team.id))
    app.click(TeamSetupScreenTestTags.PROCEED_BUTTON)

    app.waitForNode(EventCreatedScreenTestTags.JOIN_CODE)
    val joinCode = app.textOf(composeTestRule.onNodeWithTag(EventCreatedScreenTestTags.JOIN_CODE))
    app.click(EventCreatedScreenTestTags.DONE_BUTTON)

    // ── 2. The organizer opens two shifts of the event ──
    app.click(MyEventsTestTags.eventCard(event.id))
    val (chosenShift, otherShift) =
        app.openShifts(event.id, EVENT_DAY, listOf(EVENT_START_HOUR, EVENT_START_HOUR + 2))
    app.backTo(MyEventsTestTags.ORGANIZER_SCREEN)
    app.signOut()

    // ── 3. The volunteer applies to the team, free only during the first shift ──
    val volunteerId = app.signInAs(volunteer)
    app.createdPaths.add(0, "events/${event.id}/membershipRequests/$volunteerId")
    app.createdPaths.add(0, "eventParticipants/${event.id}")
    app.waitForNode(MyEventsTestTags.EMPTY_STATE)
    app.applyWithCode(
        joinCode,
        event.title,
        team.id,
        shifts = listOf(EVENT_DAY to EVENT_START_HOUR),
    )

    val pending = requestOf(event.id, volunteerId)
    assertEquals(MembershipRequestStatus.PENDING, pending.status)
    assertEquals(listOf(chosenShift), pending.shiftIds)
    // Read as an admin: a candidate reads only the shifts they are in (#474).
    val volunteersOf = { shiftId: String ->
      runBlocking {
        FirestoreEmulatorAdmin.stringList(
            "${EventSchema.COLLECTION}/${event.id}/${ShiftSchema.COLLECTION}/$shiftId",
            ShiftSchema.VOLUNTEER_IDS,
        )
      }
    }
    assertEquals(listOf(volunteerId), volunteersOf(chosenShift))
    assertEquals(emptyList<String>(), volunteersOf(otherShift))
    app.backTo(MyEventsTestTags.STAFF_SCREEN)
    app.signOut()

    // ── 4. The organizer accepts the volunteer, then adds a mission in each shift ──
    app.signInAs(organizer, enters = UserMode.ORGANIZER)
    app.click(MyEventsTestTags.eventCard(event.id))
    app.click(OrganizerTabs.People.testTag)
    app.click(PeopleScreenTestTags.REQUESTS_TAB)
    app.click(MembershipRequestsTestTags.acceptButton(volunteerId))
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      app.textOrNull(MembershipRequestsTestTags.status(volunteerId), useUnmergedTree = true) ==
          context.getString(R.string.membership_requests_status_accepted)
    }

    app.click(OrganizerTabs.Overview.testTag)
    app.click(OrganizerOverviewScreenTestTags.ADD_MISSION_BUTTON)
    app.addMissionForTeam(team.id, MISSION, EVENT_START_HOUR)
    app.waitForNode(OrganizerOverviewScreenTestTags.SCREEN)
    // In the shift the volunteer did not choose: the schedule must leave it to fill by hand.
    app.click(OrganizerOverviewScreenTestTags.ADD_MISSION_BUTTON)
    app.addMissionForTeam(
        team.id,
        UNSTAFFED_MISSION,
        startHour = EVENT_START_HOUR + 2,
        eventStartHour = EVENT_START_HOUR,
    )
    app.waitForNode(OrganizerOverviewScreenTestTags.SCREEN)

    var missions = emptyList<Mission>()
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      missions = runBlocking { repositories.missionRepository.getMissionsByEvent(event.id) }
      missions.size == 2
    }
    val mission = missions.single { it.title == MISSION }
    val unstaffed = missions.single { it.title == UNSTAFFED_MISSION }
    // Deleted before their event, as Firestore does not cascade the deletion.
    app.createdPaths.add(0, "events/${event.id}/missions/${mission.id}")
    app.createdPaths.add(0, "events/${event.id}/missions/${unstaffed.id}")
    // Nobody is on them yet: only the schedule can put the volunteer there.
    assertEquals(emptyList<String>(), mission.assigneeIds)
    assertEquals(emptyList<String>(), unstaffed.assigneeIds)
    app.waitForNode(OrganizerOverviewScreenTestTags.mission(mission.id))
    app.waitForNode(OrganizerOverviewScreenTestTags.mission(unstaffed.id))

    // ── 5. The organizer generates the schedule, which proposes the volunteer only in their
    // shift, lets nobody pick them by hand for the other one, and accepts it ──
    app.generateAndAcceptSchedule(
        mission.id,
        volunteer.name,
        unstaffedMissionId = unstaffed.id,
        unavailableId = volunteerId,
    )
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      runBlocking { repositories.missionRepository.getMission(event.id, mission.id) }
          ?.assigneeIds == listOf(volunteerId)
    }
    // Accepting the schedule left it as it was: still nobody on it.
    assertEquals(
        emptyList<String>(),
        runBlocking { repositories.missionRepository.getMission(event.id, unstaffed.id) }
            ?.assigneeIds,
    )
    app.backTo(MyEventsTestTags.ORGANIZER_SCREEN)
    app.signOut()

    // ── 6. The volunteer finds the mission in their Planning ──
    app.signInAs(volunteer)
    app.click(MyEventsTestTags.eventCard(event.id))
    app.waitForNode(PlanningTestTags.mission(mission.id))
    // The row merges its texts only when it can be expanded, so its title is read unmerged.
    composeTestRule
        .onNode(
            hasText(mission.title) and
                hasAnyAncestor(hasTestTag(PlanningTestTags.mission(mission.id))),
            useUnmergedTree = true,
        )
        .assertExists()
  }

  private fun requestOf(eventId: String, userId: String) =
      checkNotNull(
          runBlocking {
            repositories.membershipRequestRepository.getMembershipRequest(eventId, userId)
          }
      )

  private companion object {
    /**
     * The event's only day, far ahead, so that its mission is still to come and the schedule
     * proposes someone for it.
     */
    val EVENT_DAY: LocalDate = LocalDate.of(2099, 7, 21)

    /**
     * When the event starts and ends, the next day. At the hour an event day starts
     * (`DAY_STARTS_AT_HOUR`), the event and its mission fall on that one day. It is also the third
     * row of the Shifts grid, on screen on any phone, which only lets a cell on screen be tapped.
     */
    const val EVENT_START_HOUR = 4

    /** The mission in the shift the volunteer chose, at the event's start. */
    const val MISSION = "Set up the stage"

    /** The mission in the shift the volunteer did not choose, two hours later. */
    const val UNSTAFFED_MISSION = "Clear the backstage"
  }
}
