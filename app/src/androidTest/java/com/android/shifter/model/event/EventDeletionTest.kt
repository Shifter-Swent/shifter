// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.Account
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.createTestAccount
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signIn
import com.swent.shifter.firebase.step
import com.swent.shifter.model.team.FirestoreTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.toFirestoreMap
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [FirestoreEventRepository.deleteEvent] against the emulators and the real `firestore.rules`
 * (#800): nothing of the event is left, an interrupted deletion is completed by trying again, the
 * other events are untouched, and only the organizer may delete an event.
 *
 * Each event is stored with [FirestoreEmulatorAdmin] in one commit, holding a document of every
 * kind the deletion removes, so a test only depends on what the rules let the deletion do. The
 * volunteers other than [volunteer] are only uids: the rules of a deletion never read their
 * accounts.
 */
@RunWith(AndroidJUnit4::class)
class EventDeletionTest {
  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val teams = FirestoreTeamRepository(db, auth)
  private val events = FirestoreEventRepository(db, teams)

  /** Paths deleted in [cleanUp] through the emulator's admin API, whatever the rules allow. */
  private val paths = mutableSetOf<String>()
  private val accounts = mutableListOf<Account>()
  private lateinit var organizer: Account
  private lateinit var volunteer: Account

  @Before
  fun setUp() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        organizer = account()
        volunteer = account()
      }

  @After
  fun cleanUp() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        try {
          step("cleanup") { FirestoreEmulatorAdmin.deleteDocuments(paths.toList()) }
        } finally {
          try {
            accounts.forEach { account ->
              signIn(account)
              checkNotNull(auth.currentUser).delete().await()
            }
          } finally {
            auth.signOut()
          }
        }
      }

  @Test
  fun deleteEvent_leavesNothingOfTheEventBehind() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val event = storeEvent()

        signIn(organizer)
        events.deleteEvent(event.id)

        event.documents.forEach { assertGone(it) }
        assertNull(FirestoreEventCoverRepository(db, auth).getCover(event.id))
        assertNoCheckInLeftOf(event)
      }

  @Test
  fun deleteEvent_withoutACover_leavesNothingBehind() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val event = storeEvent(withCover = false)

        signIn(organizer)
        events.deleteEvent(event.id)

        event.documents.forEach { assertGone(it) }
      }

  /**
   * Several teams with several missions each and one manager, missions of no team and more shifts
   * than one batch holds: the deletion runs them at the same time (#1101), and leaves none of them
   * behind, the manager's entry in the index included.
   */
  @Test
  fun deleteEvent_withSeveralTeamsAndMissions_leavesNothingBehind() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val event = storeEvent(crowded = true)

        signIn(organizer)
        events.deleteEvent(event.id)

        event.documents.forEach { assertGone(it) }
        assertNoCheckInLeftOf(event)
      }

  /**
   * Interrupted halfway, as a killed app would leave it: the event and its team marked, the team
   * not deleted yet, the shift emptied but not deleted, and the general mission gone. Trying again
   * deletes the rest, and once more, as a retry whose attempt had in fact gone through, does
   * nothing.
   */
  @Test
  fun deleteEvent_interruptedHalfway_isCompletedByTryingAgain() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val event = storeEvent()
        signIn(organizer)
        val document = db.collection(EventSchema.COLLECTION).document(event.id)
        document.update(EventSchema.DELETING, true).await()
        document.collection("teams").document(TEAM_ID).update("deleting", true).await()
        document
            .collection("shifts")
            .document(SHIFT_ID)
            .update("volunteerIds", emptyList<String>())
            .await()
        val general = document.collection(MISSIONS).document(GENERAL_MISSION_ID)
        db.batch()
            .delete(general.collection(CHECK_INS).document(volunteer.uid))
            .delete(general)
            .commit()
            .await()

        events.deleteEvent(event.id)
        events.deleteEvent(event.id)

        event.documents.forEach { assertGone(it) }
        assertNoCheckInLeftOf(event)
      }

  @Test
  fun deleteEvent_leavesTheOtherEventsAlone() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val deleted = storeEvent()
        val other = storeEvent()

        signIn(organizer)
        events.deleteEvent(deleted.id)

        other.documents.forEach {
          assertTrue("$it must stay", FirestoreEmulatorAdmin.documentExists(it))
        }
        val stored =
            db.collection(EventSchema.COLLECTION).document(other.id).get(Source.SERVER).await()
        assertFalse(stored.getBoolean(EventSchema.DELETING) ?: false)
      }

  @Test
  fun deleteEvent_byAnyoneButTheOrganizer_deletesNothing() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val event = storeEvent()

        signIn(volunteer)
        val failure = runCatching { events.deleteEvent(event.id) }.exceptionOrNull()

        assertTrue(
            "Expected PermissionDenied, got $failure",
            failure is EventRepositoryException.PermissionDenied,
        )
        event.documents.forEach {
          assertTrue("$it must stay", FirestoreEmulatorAdmin.documentExists(it))
        }
      }

  @Test
  fun deleteEvent_ofAnEventThatDoesNotExist_doesNothing() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)
        val eventId = "event-${UUID.randomUUID()}"

        events.deleteEvent(eventId)

        assertFalse(FirestoreEmulatorAdmin.documentExists("events/$eventId"))
      }

  @Test
  fun deleteEvent_ofAnUpcomingEvent_leavesANoticeToEachAcceptedAndPendingMember() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        // More members than the 10 notices of a batch, so the deletion must write several.
        val event = storeEvent()

        signIn(organizer)
        events.deleteEvent(event.id)

        event.notices.forEach {
          assertTrue("$it must be left", FirestoreEmulatorAdmin.documentExists(it))
        }
        assertFalse(
            FirestoreEmulatorAdmin.documentExists("users/rejected/deletedEvents/${event.id}")
        )
        signIn(volunteer)
        val notice = events.getDeletedEvents(volunteer.uid).single()
        assertEquals(event.id, notice.eventId)
        assertEquals(EVENT_TITLE, notice.title)
      }

  @Test
  fun deleteEvent_ofAnEventThatIsOver_leavesNoNotice() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val event = storeEvent(over = true)

        signIn(organizer)
        events.deleteEvent(event.id)

        event.documents.forEach { assertGone(it) }
        event.notices.forEach { assertGone(it) }
      }

  @Test
  fun deleteEvent_ofAnEventWithoutATitle_stillDeletesItAndLeavesNoNotice() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val event = storeEvent(titled = false)

        signIn(organizer)
        events.deleteEvent(event.id)

        event.documents.forEach { assertGone(it) }
        event.notices.forEach { assertGone(it) }
      }

  /** A notice left by an attempt that was interrupted is written again, not refused or doubled. */
  @Test
  fun deleteEvent_withANoticeAlreadyLeft_writesItAgain() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val event = storeEvent()
        val notice = event.notices.first()
        FirestoreEmulatorAdmin.createDocuments(
            mapOf(
                notice to
                    mapOf(
                        DeletedEventSchema.TITLE to "Old title",
                        DeletedEventSchema.START_AT to Instant.EPOCH,
                        DeletedEventSchema.END_AT to Instant.EPOCH,
                    )
            )
        )

        signIn(organizer)
        events.deleteEvent(event.id)

        signIn(volunteer)
        assertEquals(EVENT_TITLE, events.getDeletedEvents(volunteer.uid).single().title)
      }

  @Test
  fun removeDeletedEvent_removesOnlyThatNotice() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val first = storeEvent()
        val second = storeEvent()
        signIn(organizer)
        events.deleteEvent(first.id)
        events.deleteEvent(second.id)

        signIn(volunteer)
        events.removeDeletedEvent(volunteer.uid, first.id)

        assertEquals(listOf(second.id), events.getDeletedEvents(volunteer.uid).map { it.eventId })
      }

  @Test
  fun removeAllDeletedEvents_removesEveryNotice() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)
        repeat(2) { events.deleteEvent(storeEvent().id) }

        signIn(volunteer)
        events.removeAllDeletedEvents(volunteer.uid)

        assertEquals(emptyList<DeletedEvent>(), events.getDeletedEvents(volunteer.uid))
      }

  @Test
  fun removeAllDeletedEvents_ofSomeoneElse_isNotAllowedAndDeletesNothing() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val event = storeEvent()
        signIn(organizer)
        events.deleteEvent(event.id)

        val failure = runCatching { events.removeAllDeletedEvents(volunteer.uid) }.exceptionOrNull()

        assertTrue("Got $failure", failure is EventRepositoryException.PermissionDenied)
        assertTrue(FirestoreEmulatorAdmin.documentExists(event.notices.first()))
      }

  /** No check-in of [volunteer] in [event] is found by the query of their history. */
  private suspend fun assertNoCheckInLeftOf(event: StoredEvent) {
    signIn(volunteer)
    val checkIns =
        db.collectionGroup(CHECK_INS)
            .whereEqualTo("userId", volunteer.uid)
            .get(Source.SERVER)
            .await()
    assertEquals(
        emptyList<String>(),
        checkIns.documents
            .map { it.reference.path }
            .filter { it.startsWith("events/${event.id}/") },
    )
  }

  private suspend fun assertGone(path: String) {
    assertFalse("$path must be deleted", FirestoreEmulatorAdmin.documentExists(path))
  }

  /**
   * Stores an event of [organizer] with a document of every kind under it: a team with a manager, a
   * member, its public card, a message, a shared position, a mission and a check-in; the public
   * card of a team already gone; a mission of no team with a check-in; a shift a volunteer is in; a
   * message in each event channel; a report; an accepted, a pending and a rejected request, and
   * [STRANDED_REQUESTS] pending to teams already gone; its managers index, its participants and its
   * join code; a team the current rules refuse, led by one of its members, with a shared position;
   * the organizer's position in the staff channel (#889), under no team document; and, unless
   * [withCover] is false, its cover (#923). It ends an hour from now, or an hour ago when [over],
   * and has a title unless [titled] is false. When [crowded], it also holds what [crowdOf] lists.
   */
  private suspend fun storeEvent(
      withCover: Boolean = true,
      over: Boolean = false,
      titled: Boolean = true,
      crowded: Boolean = false,
  ): StoredEvent {
    val eventId = "event-${UUID.randomUUID()}"
    val joinCode = "CODE-${UUID.randomUUID()}"
    val manager = "manager-${UUID.randomUUID()}"
    val event = "events/$eventId"
    val team = "$event/teams/$TEAM_ID"
    val legacyTeam = "$event/teams/team-legacy"
    val teamMission = "$event/$MISSIONS/team-mission"
    val generalMission = "$event/$MISSIONS/$GENERAL_MISSION_ID"
    val now = Instant.now()
    val title = if (titled) mapOf(EventSchema.TITLE to EVENT_TITLE) else emptyMap()
    val owned =
        mapOf(
            event to
                title +
                    mapOf(
                        EventSchema.ORGANIZER_ID to organizer.uid,
                        EventSchema.START_AT to now.minusSeconds(7200),
                        EventSchema.END_AT to
                            if (over) now.minusSeconds(3600) else now.plusSeconds(3600),
                        EventSchema.JOIN_CODE to joinCode,
                    ),
            team to
                Team(
                        eventId = eventId,
                        name = "Bar",
                        description = "Serves the drinks",
                        icon = "wine",
                        managerId = manager,
                        memberIds = listOf(volunteer.uid),
                        createdAt = Instant.EPOCH,
                    )
                    .toFirestoreMap(),
            "$event/publicTeams/$TEAM_ID" to
                mapOf("name" to "Bar", "description" to "Serves the drinks", "icon" to "wine"),
            // The card of a team deleted outside the repositories, left without its team.
            "$event/publicTeams/team-gone" to
                mapOf("name" to "Gone", "description" to "", "icon" to "truck"),
            "$team/messages/team-message" to message(volunteer.uid),
            "$team/liveLocations/${volunteer.uid}" to
                mapOf(
                    "position" to mapOf("latitude" to 46.2, "longitude" to 6.1),
                    "measuredAt" to now,
                ),
            teamMission to mission(TEAM_ID),
            "$teamMission/$CHECK_INS/${volunteer.uid}" to checkIn(),
            generalMission to mission(null),
            "$generalMission/$CHECK_INS/${volunteer.uid}" to checkIn(),
            "$event/shifts/$SHIFT_ID" to
                mapOf(
                    "volunteerIds" to listOf(volunteer.uid),
                    "startAt" to Instant.ofEpochMilli(4102480800000),
                    "endAt" to Instant.ofEpochMilli(4102488000000),
                    "createdAt" to Instant.EPOCH,
                ),
            "$event/publicShifts/$SHIFT_ID" to
                mapOf(
                    "startAt" to Instant.ofEpochMilli(4102480800000),
                    "endAt" to Instant.ofEpochMilli(4102488000000),
                ),
            // The slot of a shift deleted outside the repositories, left without its shift.
            "$event/publicShifts/4102488000000" to
                mapOf(
                    "startAt" to Instant.ofEpochMilli(4102488000000),
                    "endAt" to Instant.ofEpochMilli(4102495200000),
                ),
            "$event/channels/general/messages/general-message" to message(volunteer.uid),
            "$event/channels/admin/messages/admin-message" to message(organizer.uid),
            "$event/reports/report" to mapOf("reporterId" to volunteer.uid),
            "$event/membershipRequests/${volunteer.uid}" to request(TEAM_ID, "ACCEPTED"),
            "$event/membershipRequests/applicant" to request(TEAM_ID, "PENDING"),
            "$event/membershipRequests/rejected" to request(TEAM_ID, "REJECTED"),
            "$event/managers/$manager" to mapOf("teamIds" to listOf(TEAM_ID)),
            // Written before the current rules, which refuse a key outside TeamSchema and a
            // manager among the members: its deletion must not keep the event closed.
            legacyTeam to
                mapOf(
                    "name" to "Legacy",
                    "legacyField" to true,
                    "managerId" to volunteer.uid,
                    "memberIds" to listOf(volunteer.uid),
                ),
            "$legacyTeam/liveLocations/${volunteer.uid}" to
                mapOf(
                    "position" to mapOf("latitude" to 46.2, "longitude" to 6.1),
                    "measuredAt" to now,
                ),
            "$event/managers/${volunteer.uid}" to mapOf("teamIds" to listOf("team-legacy")),
            "$event/teams/staff/liveLocations/${organizer.uid}" to
                mapOf(
                    "position" to mapOf("latitude" to 46.2, "longitude" to 6.1),
                    "measuredAt" to now,
                ),
            "eventParticipants/$eventId" to
                mapOf("participantIds" to listOf(volunteer.uid, manager)),
            "joinCodes/$joinCode" to mapOf(JoinCodeSchema.EVENT_ID to eventId),
        )
    // Pending requests to teams gone, as a team deleted outside the repositories leaves them: the
    // deletion deletes every one of them.
    val stranded =
        (1..STRANDED_REQUESTS).associate {
          "$event/membershipRequests/stranded-$it" to request("team-gone-$it", "PENDING")
        }
    // Only the fields its deletion's rules read: the admin API cannot write the JPEG's bytes.
    val cover =
        if (withCover) mapOf("$event/cover/image" to mapOf("organizerId" to organizer.uid))
        else emptyMap()
    val documents = owned + stranded + cover + if (crowded) crowdOf(eventId) else emptyMap()
    // The notices its deletion leaves: a request each, but the rejected one's.
    val notices =
        (listOf(volunteer.uid, "applicant") + stranded.keys.map { it.substringAfterLast('/') })
            .map { "users/$it/deletedEvents/$eventId" }
    paths += documents.keys + notices
    step("store event") { FirestoreEmulatorAdmin.createDocuments(documents) }
    return StoredEvent(eventId, documents.keys.toList(), notices)
  }

  /**
   * [CROWD_TEAMS] more teams of the event [eventId], with their cards and [CROWD_MISSIONS] missions
   * each, as many missions of no team, each mission with a check-in, and [CROWD_SHIFTS] shifts the
   * volunteer is in, with their slots: more than one batch of shifts. The teams share one manager,
   * whose entry in the managers index lists them all, so their deletions, running at the same time,
   * each take their team out of the same entry.
   */
  private fun crowdOf(eventId: String): Map<String, Map<String, Any?>> {
    val event = "events/$eventId"
    val manager = "crowd-manager-${UUID.randomUUID()}"
    val teamIds = (1..CROWD_TEAMS).map { "team-crowd-$it" }
    val teams =
        teamIds.withIndex().flatMap { (i, teamId) ->
          val t = i + 1
          val card = mapOf("name" to "Team $t", "description" to "Helps", "icon" to "truck")
          listOf(
              "$event/teams/$teamId" to
                  Team(
                          eventId = eventId,
                          name = "Team $t",
                          description = "Helps",
                          icon = "truck",
                          managerId = manager,
                          memberIds = listOf(volunteer.uid),
                          createdAt = Instant.EPOCH,
                      )
                      .toFirestoreMap(),
              "$event/publicTeams/$teamId" to card,
          ) + missionsWithCheckIns("$event/$MISSIONS/crowd-$t", teamId)
        }
    val shifts =
        (0 until CROWD_SHIFTS).flatMap { k ->
          // After the shift and the slot of storeEvent, two hours apart.
          val start = FIRST_CROWD_SHIFT + k * TWO_HOURS_MILLIS
          val period =
              mapOf(
                  "startAt" to Instant.ofEpochMilli(start),
                  "endAt" to Instant.ofEpochMilli(start + TWO_HOURS_MILLIS),
              )
          listOf(
              "$event/shifts/$start" to
                  period +
                      mapOf("volunteerIds" to listOf(volunteer.uid), "createdAt" to Instant.EPOCH),
              "$event/publicShifts/$start" to period,
          )
        }
    val index = "$event/managers/$manager" to mapOf("teamIds" to teamIds)
    return (teams + index + missionsWithCheckIns("$event/$MISSIONS/crowd-general", null) + shifts)
        .toMap()
  }

  /** [CROWD_MISSIONS] missions of the team [teamId], under ids starting with [prefix]. */
  private fun missionsWithCheckIns(prefix: String, teamId: String?) =
      (1..CROWD_MISSIONS).flatMap {
        listOf(
            "$prefix-$it" to mission(teamId),
            "$prefix-$it/$CHECK_INS/${volunteer.uid}" to checkIn(),
        )
      }

  private fun mission(teamId: String?): Map<String, Any?> =
      mapOf("teamId" to teamId, "assigneeIds" to listOf(volunteer.uid), "completed" to false)

  private fun checkIn(): Map<String, Any?> =
      mapOf(
          "userId" to volunteer.uid,
          "method" to "MANAGER",
          "checkedInAt" to Instant.now(),
          "checkedInBy" to organizer.uid,
      )

  private fun message(senderId: String): Map<String, Any?> =
      mapOf("senderId" to senderId, "text" to "Hello", "sentAt" to Instant.now())

  private fun request(teamId: String, status: String): Map<String, Any?> =
      mapOf("teamId" to teamId, "status" to status, "createdAt" to Instant.EPOCH)

  private suspend fun account() = createTestAccount("event-delete").also { accounts += it }

  /**
   * An event [id] stored by [storeEvent], the paths of everything it holds, itself included, and
   * those of the [notices] its deletion leaves while it is not over.
   */
  private data class StoredEvent(
      val id: String,
      val documents: List<String>,
      val notices: List<String>,
  )

  private companion object {
    /** Room for a deletion of a dozen commits, between sign-ins. */
    const val TEST_TIMEOUT_MILLIS = 60_000L
    const val TEAM_ID = "team-bar"
    const val EVENT_TITLE = "Summer fair"
    const val GENERAL_MISSION_ID = "general-mission"

    /** 10:00 UTC on 1 January 2100. */
    const val SHIFT_ID = "4102480800000"
    const val MISSIONS = "missions"
    const val CHECK_INS = "checkIns"

    /** Pending requests to teams gone, as a team deleted outside the repositories leaves them. */
    const val STRANDED_REQUESTS = 25

    const val CROWD_TEAMS = 3
    const val CROWD_MISSIONS = 3

    /** More than the 8 shifts one batch deletes. */
    const val CROWD_SHIFTS = 10

    /** 14:00 UTC on 1 January 2100, after the shift and the slot every event has. */
    const val FIRST_CROWD_SHIFT = 4102495200000
    const val TWO_HOURS_MILLIS = 7_200_000L
  }
}
