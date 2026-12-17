// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.e2e

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.e2e.EndToEndDriver.Companion.TIMEOUT_MILLIS
import com.swent.shifter.e2e.EndToEndDriver.GoogleAccount
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.model.firestore.WRITE_CONFIRMATION_TIMEOUT
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.ui.components.JoinCodeCardTestTags
import com.swent.shifter.ui.event.CreateEventFlowTestTags
import com.swent.shifter.ui.events.MyEventsTestTags
import com.swent.shifter.ui.mission.AddMissionScreenTestTags
import com.swent.shifter.ui.overview.OrganizerOverviewScreenTestTags
import com.swent.shifter.ui.team.TeamSetupScreenTestTags
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * An organizer's change kept on the phone offline, through the whole app (#1108, #181).
 *
 * An organizer creates an event and its team, opens the form of a new mission, then loses the
 * connection before saving it. The mission is kept on the phone: the Overview shows it as not
 * synced yet, while the backend has nothing. Back online, it reaches the backend on its own, and
 * the label goes once the backend confirms it.
 *
 * Everything goes through the screens and the production repositories, on the Auth and Firestore
 * emulators, driven by [EndToEndDriver]; the backend is read as an admin, so the phone's cache
 * cannot answer for it.
 */
@RunWith(AndroidJUnit4::class)
class OrganizerOfflineEndToEndTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private val app = EndToEndDriver(composeTestRule)
  private val repositories = app.repositories

  private val organizer = GoogleAccount("Odile")

  @After
  fun tearDown() {
    app.cleanUp()
  }

  @Test
  fun missionCreatedOffline_isPendingThenReachesTheBackendOnceOnline() {
    app.launchApp()

    // ── 1. The organizer creates the event and its team ──
    val organizerId = app.signInAs(organizer, chooses = UserMode.ORGANIZER)
    app.click(MyEventsTestTags.CREATE_EVENT_BUTTON)
    app.fillAndSubmitEventForm(
        "Fête de la Musique",
        start = EVENT_DAY.atTime(EVENT_START_HOUR, 0),
        end = EVENT_DAY.plusDays(1).atTime(EVENT_START_HOUR, 0),
    )
    app.waitForNode(JoinCodeCardTestTags.CODE)
    val event = runBlocking {
      repositories.eventRepository.getEventsByOrganizer(organizerId).single()
    }
    app.createdPaths += "events/${event.id}"
    // Closing the code opens the teams of the event.
    app.click(CreateEventFlowTestTags.DONE_BUTTON)
    app.waitForNode(TeamSetupScreenTestTags.ACTIVE_FORM)
    app.createTeam("Stage")
    val team = runBlocking { repositories.teamRepository.getTeamsByEvent(event.id).single() }
    // Deleted before its event, as Firestore does not cascade the deletion.
    app.createdPaths.add(0, "events/${event.id}/teams/${team.id}")
    app.waitForNode(TeamSetupScreenTestTags.savedTeam(team.id))
    app.click(TeamSetupScreenTestTags.PROCEED_BUTTON)

    // ── 2. The organizer opens the form of a new mission, then loses the connection ──
    app.click(MyEventsTestTags.eventCard(event.id))
    app.click(OrganizerOverviewScreenTestTags.ADD_MISSION_BUTTON)
    // The teams are loaded while still online, as when the form was opened before the loss.
    app.waitForNode(AddMissionScreenTestTags.teamChip(team.id))

    lateinit var mission: Mission
    app.withoutConnection {
      app.addMissionForTeam(team.id, MISSION, EVENT_START_HOUR)

      // The backend does not answer offline: past WRITE_CONFIRMATION_TIMEOUT at most, the form
      // closes on the Overview, so this wait allows it on top. The mission is then kept on the
      // phone, read here from the phone's cache.
      app.waitForNode(
          OrganizerOverviewScreenTestTags.SCREEN,
          timeoutMillis = TIMEOUT_MILLIS + WRITE_CONFIRMATION_TIMEOUT.inWholeMilliseconds,
      )
      composeTestRule.waitUntil(TIMEOUT_MILLIS) {
        val kept = runBlocking {
          repositories.missionRepository.getMissionsByEvent(event.id)
        }
            .singleOrNull { it.title == MISSION }
        if (kept != null) mission = kept
        kept != null
      }
      app.createdPaths.add(0, "events/${event.id}/missions/${mission.id}")
      app.waitForNode(OrganizerOverviewScreenTestTags.pendingSync(mission.id))
      assertFalse(
          "The mission reached the backend offline",
          runBlocking { FirestoreEmulatorAdmin.documentExists(missionPath(event.id, mission.id)) },
      )
    }

    // ── 3. Back online, the mission reaches the backend on its own and the label goes ──
    // Firestore only sends a user's pending writes while they are signed in: the organizer stays
    // signed in until the backend confirms it.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodes(
              hasTestTag(OrganizerOverviewScreenTestTags.pendingSync(mission.id)),
              useUnmergedTree = true,
          )
          .fetchSemanticsNodes()
          .isEmpty()
    }
    composeTestRule
        .onNodeWithTag(OrganizerOverviewScreenTestTags.mission(mission.id))
        .assertExists()
    assertTrue(
        "The confirmed mission is not on the backend",
        runBlocking { FirestoreEmulatorAdmin.documentExists(missionPath(event.id, mission.id)) },
    )
    val stored = runBlocking { repositories.missionRepository.getMission(event.id, mission.id) }
    assertEquals(MISSION, stored?.title)
    assertEquals(team.id, stored?.teamId)

    app.backTo(MyEventsTestTags.ORGANIZER_SCREEN)
    app.signOut()
  }

  private fun missionPath(eventId: String, missionId: String) =
      "events/$eventId/missions/$missionId"

  private companion object {
    /** The event's only day, far ahead, so that its mission is still to come. */
    val EVENT_DAY: LocalDate = LocalDate.of(2099, 6, 21)

    /** When the event starts, and its mission with it, as in the other end-to-end tests. */
    const val EVENT_START_HOUR = 4

    /** The mission created offline. */
    const val MISSION = "Set up the sound system"
  }
}
