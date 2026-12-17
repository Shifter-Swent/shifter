// Co-authored-by: Codex <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.e2e

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.R
import com.swent.shifter.e2e.EndToEndDriver.Companion.TIMEOUT_MILLIS
import com.swent.shifter.e2e.EndToEndDriver.GoogleAccount
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.mission.MissionLocation
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.ui.components.JoinCodeCardTestTags
import com.swent.shifter.ui.components.TeamFilterMenuTestTags
import com.swent.shifter.ui.event.CreateEventFlowTestTags
import com.swent.shifter.ui.event.CreateEventScreenTestTags
import com.swent.shifter.ui.events.MyEventsTestTags
import com.swent.shifter.ui.membership.MembershipRequestsTestTags
import com.swent.shifter.ui.mission.AddMissionScreenTestTags
import com.swent.shifter.ui.navigation.OrganizerTabs
import com.swent.shifter.ui.overview.OrganizerOverviewScreenTestTags
import com.swent.shifter.ui.people.MoveDialogTestTags
import com.swent.shifter.ui.people.ParticipantsListTestTags
import com.swent.shifter.ui.people.PeopleScreenTestTags
import com.swent.shifter.ui.team.TeamSetupScreenTestTags
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The M1 end-to-end recruitment flow, through the whole app as two people use it on one phone.
 *
 * An organizer signs in, creates an event with a cover photo and its team, and reads its join code.
 * A volunteer then signs in on the same phone, finds the event by that code and applies to the
 * team. The organizer comes back, adds a mission for the team from the event's Overview, rejects
 * the request by mistake and undoes it (#200), accepts it and sees the volunteer among the team's
 * participants, and the volunteer finally sees the event confirmed in My Events.
 *
 * A second flow recruits before the event has any team (#1083): the volunteer applies to none, and
 * the organizer accepts them, then puts them in a team from People.
 *
 * Everything goes through the screens and the production repositories, on the Auth and Firestore
 * emulators, driven by [EndToEndDriver]. Firestore is read along the way to check that what the
 * screens show is what was stored.
 */
@RunWith(AndroidJUnit4::class)
class RecruitmentEndToEndTest {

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
  fun recruitment_fromEventCreationToAcceptance_confirmsTheVolunteer() {
    app.launchApp()

    // ── 1. The organizer creates the event and its team, and gets the join code ──
    val organizerId = app.signInAs(organizer, chooses = UserMode.ORGANIZER)
    app.click(MyEventsTestTags.CREATE_EVENT_BUTTON)
    app.click(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON)
    // The photo is compressed before the form shows it, and before it can be submitted.
    app.waitForNode(CreateEventScreenTestTags.COVER_PHOTO)
    app.fillAndSubmitEventForm(
        "Paléo Festival",
        start = LocalDateTime.of(2099, 7, 21, EVENT_START_HOUR, 0),
        end = LocalDateTime.of(2099, 7, 26, 23, 30),
    )

    app.waitForNode(JoinCodeCardTestTags.CODE)
    val event = runBlocking {
      repositories.eventRepository.getEventsByOrganizer(organizerId).single()
    }
    app.createdPaths += "events/${event.id}"
    // Uploaded before its event was created, and deleted before it.
    app.createdPaths.add(0, "events/${event.id}/cover/image")
    assertEquals("Paléo Festival", event.title)
    assertTrue(event.hasCover)
    assertNotNull(runBlocking { repositories.eventCoverRepository.getCover(event.id) })

    // The code the volunteer types is the one the screen shows, which is the event's.
    val joinCode = app.textOf(composeTestRule.onNodeWithTag(JoinCodeCardTestTags.CODE))
    assertEquals(event.joinCode, joinCode)
    // Closing the code opens the teams of the event, which volunteers pick when they apply.
    app.click(CreateEventFlowTestTags.DONE_BUTTON)
    app.waitForNode(TeamSetupScreenTestTags.ACTIVE_FORM)

    app.createTeam("Logistics")
    val team = runBlocking { repositories.teamRepository.getTeamsByEvent(event.id).single() }
    // Deleted before its event, as Firestore does not cascade the deletion.
    app.createdPaths.add(0, "events/${event.id}/teams/${team.id}")
    app.waitForNode(TeamSetupScreenTestTags.savedTeam(team.id))
    app.click(TeamSetupScreenTestTags.PROCEED_BUTTON)
    app.waitForNode(MyEventsTestTags.eventCard(event.id))
    // The card shows the organizer's photo rather than the default cover of its type.
    app.waitForNode(MyEventsTestTags.coverPhoto(event.id))
    app.signOut()

    // ── 2. A volunteer finds the event by its code and applies to the team ──
    val volunteerId = app.signInAs(volunteer)
    // Deleted before the event, like everything the acceptance writes below.
    app.createdPaths.add(0, "events/${event.id}/membershipRequests/$volunteerId")
    app.createdPaths.add(0, "eventParticipants/${event.id}")
    app.waitForNode(MyEventsTestTags.EMPTY_STATE)
    app.applyWithCode(joinCode, event.title, team.id)

    assertEquals(MembershipRequestStatus.PENDING, requestOf(event.id, volunteerId).status)
    app.backTo(MyEventsTestTags.STAFF_SCREEN)
    // The list reloads on return and shows the event, awaiting the organizer's answer.
    app.waitForNode(MyEventsTestTags.eventCard(event.id))
    composeTestRule
        .onNodeWithTag(MyEventsTestTags.statusPill(event.id))
        .assertTextEquals(app.badge(R.string.my_events_badge_pending))
    app.signOut()

    // ── 3. The organizer plans a mission for the team on the event's Overview ──
    // From the Volunteer sign-in, the organizer still enters the mode saved on their profile.
    app.signInAs(organizer, enters = UserMode.ORGANIZER)
    app.waitForNode(MyEventsTestTags.eventCard(event.id))
    app.click(MyEventsTestTags.eventCard(event.id))
    app.waitForNode(OrganizerOverviewScreenTestTags.EMPTY_MISSIONS)
    // The team created in Team Setup is offered as a filter of the event's missions.
    app.click(TeamFilterMenuTestTags.MENU)
    app.waitForNode(OrganizerOverviewScreenTestTags.teamChip(team.id))
    app.click(OrganizerOverviewScreenTestTags.ALL_TEAMS_CHIP)

    app.click(OrganizerOverviewScreenTestTags.ADD_MISSION_BUTTON)
    app.waitForNode(AddMissionScreenTestTags.TITLE_FIELD)
    // The event title can join the merged tree after the form, so wait for it in the unmerged one.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(AddMissionScreenTestTags.EVENT_TITLE, useUnmergedTree = true)
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.EVENT_TITLE, useUnmergedTree = true)
        .assertTextContains(event.title)
    app.addMissionForTeam(
        team.id,
        "Set up the stage",
        EVENT_START_HOUR,
        address = "Grand-Rue 1, Nyon",
    )

    // Saving the mission returns to the Overview, which lists it among the missions to do.
    app.waitForNode(OrganizerOverviewScreenTestTags.SCREEN)
    val mission = runBlocking {
      repositories.missionRepository.getMissionsByEvent(event.id).single()
    }
    // Deleted before its event, as Firestore does not cascade the deletion.
    app.createdPaths.add(0, "events/${event.id}/missions/${mission.id}")
    assertEquals("Set up the stage", mission.title)
    assertEquals(team.id, mission.teamId)
    // Offline and with a screen reader the map cannot be used, so the address stands on its own.
    assertEquals(MissionLocation("Grand-Rue 1, Nyon"), mission.location)
    assertEquals(event.startAt, mission.startAt)
    assertEquals(mission.startAt.plus(Duration.ofHours(1)), mission.endAt)
    app.waitForNode(OrganizerOverviewScreenTestTags.mission(mission.id))
    composeTestRule
        .onNodeWithTag(OrganizerOverviewScreenTestTags.PROGRESS_COUNT)
        .assertTextEquals(
            context.resources.getQuantityString(R.plurals.overview_progress_count, 1, 0, 1)
        )
    // Filtering on its team still shows it.
    app.click(TeamFilterMenuTestTags.MENU)
    app.click(OrganizerOverviewScreenTestTags.teamChip(team.id))
    app.waitForNode(OrganizerOverviewScreenTestTags.mission(mission.id))

    // ── 4. The organizer rejects the request by mistake, undoes it, then accepts it ──
    app.click(OrganizerTabs.People.testTag)
    app.click(PeopleScreenTestTags.REQUESTS_TAB)

    app.click(MembershipRequestsTestTags.rejectButton(volunteerId))
    // Undone from the snackbar shown right after the rejection, the only way to undo it (#200).
    val undo = context.getString(R.string.membership_requests_undo)
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodesWithText(undo).fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText(undo).performClick()
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      runBlocking {
        repositories.membershipRequestRepository
            .getMembershipRequest(event.id, volunteerId)
            ?.status == MembershipRequestStatus.PENDING
      }
    }

    app.acceptRequests(volunteerId)

    val accepted = requestOf(event.id, volunteerId)
    assertEquals(MembershipRequestStatus.ACCEPTED, accepted.status)
    assertEquals(team.id, accepted.teamId)
    val acceptedTeam = runBlocking { repositories.teamRepository.getTeam(event.id, team.id) }
    assertEquals(listOf(volunteerId), acceptedTeam?.memberIds)

    app.click(PeopleScreenTestTags.PARTICIPANTS_TAB)
    app.waitForNode(ParticipantsListTestTags.participantCard(volunteerId))
    // The volunteer is counted in the team they applied to, its only member.
    composeTestRule
        .onNodeWithTag(ParticipantsListTestTags.teamBar(team.id))
        .assertTextContains("· 1", substring = true)
    app.backTo(MyEventsTestTags.ORGANIZER_SCREEN)
    app.signOut()

    // ── 5. The volunteer sees the event confirmed, under its cover photo ──
    app.signInAs(volunteer)
    app.waitForNode(MyEventsTestTags.eventCard(event.id))
    app.waitForNode(MyEventsTestTags.coverPhoto(event.id))
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      app.textOrNull(MyEventsTestTags.statusPill(event.id)) ==
          app.badge(R.string.my_events_badge_confirmed)
    }
  }

  @Test
  fun recruitment_beforeTheEventHasATeam_letsTheOrganizerPlaceTheVolunteerLater() {
    app.launchApp()

    // ── 1. The organizer has an event, without any team ──
    val organizerId = app.signInAs(organizer, chooses = UserMode.ORGANIZER)
    val event = runBlocking {
      repositories.eventRepository.createEvent(
          Event(
              organizerId = organizerId,
              title = "Paléo Festival",
              description = "A festival by the lake.",
              type = EventType.MUSIC,
              startAt = Instant.parse("2099-07-21T12:00:00Z"),
              endAt = Instant.parse("2099-07-26T20:00:00Z"),
              location = EventLocation("Nyon"),
              createdAt = Instant.now(),
          )
      )
    }
    app.createdPaths += "events/${event.id}"
    app.signOut()

    // ── 2. A volunteer applies to the event, without a team ──
    val volunteerId = app.signInAs(volunteer)
    app.createdPaths.add(0, "events/${event.id}/membershipRequests/$volunteerId")
    app.createdPaths.add(0, "eventParticipants/${event.id}")
    app.waitForNode(MyEventsTestTags.EMPTY_STATE)
    app.applyWithCode(event.joinCode, event.title, teamId = null)

    val pending = requestOf(event.id, volunteerId)
    assertEquals(MembershipRequestStatus.PENDING, pending.status)
    assertNull(pending.teamId)
    app.backTo(MyEventsTestTags.STAFF_SCREEN)
    app.signOut()

    // ── 3. The organizer creates a team, then accepts the volunteer, who is in none ──
    app.signInAs(organizer, enters = UserMode.ORGANIZER)
    val team = runBlocking {
      repositories.teamRepository
          .createTeam(
              Team(
                  eventId = event.id,
                  name = "Logistics",
                  description = "",
                  icon = "star",
                  createdAt = Instant.now(),
              )
          )
          .value
    }
    app.createdPaths.add(0, "events/${event.id}/teams/${team.id}")
    app.click(MyEventsTestTags.eventCard(event.id))
    app.acceptRequests(volunteerId)
    assertNull(requestOf(event.id, volunteerId).teamId)

    app.click(PeopleScreenTestTags.PARTICIPANTS_TAB)
    app.waitForNode(ParticipantsListTestTags.participantCard(volunteerId))
    composeTestRule
        .onNodeWithTag(ParticipantsListTestTags.teamBar(null))
        .assertTextContains("· 1", substring = true)

    // ── 4. The organizer puts them in the team from People ──
    app.click(ParticipantsListTestTags.participantCard(volunteerId))
    app.click(ParticipantsListTestTags.moveButton(volunteerId))
    app.click(MoveDialogTestTags.teamOption(team.id))
    app.click(MoveDialogTestTags.CONFIRM_BUTTON)

    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      app.textOrNull(ParticipantsListTestTags.teamBar(team.id))?.contains("· 1") == true
    }
    composeTestRule.onNodeWithTag(ParticipantsListTestTags.teamBar(null)).assertDoesNotExist()
    val placed = requestOf(event.id, volunteerId)
    assertEquals(MembershipRequestStatus.ACCEPTED, placed.status)
    assertEquals(team.id, placed.teamId)
    val joined = runBlocking { repositories.teamRepository.getTeam(event.id, team.id) }
    assertEquals(listOf(volunteerId), joined?.memberIds)
  }

  private fun requestOf(eventId: String, userId: String) =
      checkNotNull(
          runBlocking {
            repositories.membershipRequestRepository.getMembershipRequest(eventId, userId)
          }
      )

  private companion object {
    /** Hour the event starts at, which the mission's time pickers open on. */
    const val EVENT_START_HOUR = 14
  }
}
