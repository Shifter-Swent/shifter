// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.checkin

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.publicCard
import com.swent.shifter.firebase.setTeam
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestRepositoryFirestore
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The `firestore.rules` of `events/{eventId}/missions/{missionId}/checkIns/{uid}`, written with the
 * raw SDK so they are checked on their own, whatever the repository does.
 */
@RunWith(AndroidJUnit4::class)
class CheckInRulesTest {
  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val paths = mutableSetOf<String>()
  private lateinit var organizer: Account
  private lateinit var manager: Account
  private lateinit var volunteer: Account
  private lateinit var otherVolunteer: Account
  private lateinit var outsider: Account
  private lateinit var eventId: String

  /**
   * When [MISSION_ID] starts: an hour ago, so it is going on. [GENERAL_MISSION_ID] has no start.
   */
  private val missionStart = Instant.now().minus(Duration.ofHours(1))

  @Before
  fun setUp() = emulatorTest {
    organizer = account()
    manager = account()
    volunteer = account()
    otherVolunteer = account()
    outsider = account()
    eventId = event()
  }

  @After
  fun cleanUp() = emulatorTest {
    try {
      paths.forEach { FirestoreEmulatorAdmin.deleteDocument(it) }
    } finally {
      auth.signOut()
    }
  }

  @Test
  fun create_bySelf_withAssignedVolunteer_storesTheCheckIn() = emulatorTest {
    signIn(volunteer)

    checkInRef(volunteer).set(checkIn(volunteer, SELF, by = volunteer)).await()

    val stored = checkInRef(volunteer).get(Source.SERVER).await()
    assertEquals(volunteer.uid, stored.getString("userId"))
    assertEquals(SELF, stored.getString("method"))
    assertEquals(volunteer.uid, stored.getString("checkedInBy"))
    assertTrue(stored.get("checkedInAt") is Timestamp)
  }

  @Test
  fun create_byManagerOfTheMissionsTeam_isAllowed() = emulatorTest {
    signIn(manager)

    checkInRef(volunteer).set(checkIn(volunteer, MANAGER, by = manager)).await()

    assertTrue(checkInRef(volunteer).get(Source.SERVER).await().exists())
  }

  @Test
  fun create_byOrganizer_isAllowed() = emulatorTest {
    signIn(organizer)

    checkInRef(volunteer).set(checkIn(volunteer, MANAGER, by = organizer)).await()
    checkInRef(otherVolunteer, GENERAL_MISSION_ID)
        .set(checkIn(otherVolunteer, MANAGER, by = organizer))
        .await()

    assertTrue(checkInRef(volunteer).get(Source.SERVER).await().exists())
    assertTrue(checkInRef(otherVolunteer, GENERAL_MISSION_ID).get(Source.SERVER).await().exists())
  }

  @Test
  fun create_withUnassignedVolunteer_isDenied() = emulatorTest {
    signIn(outsider)
    assertDenied { checkInRef(outsider).set(checkIn(outsider, SELF, by = outsider)).await() }

    signIn(manager)
    assertDenied { checkInRef(outsider).set(checkIn(outsider, MANAGER, by = manager)).await() }

    signIn(organizer)
    assertDenied { checkInRef(outsider).set(checkIn(outsider, MANAGER, by = organizer)).await() }
  }

  @Test
  fun create_forAnAssigneeWhoWithdrew_isDenied() = emulatorTest {
    val former = formerParticipant { user ->
      signIn(user)
      withdraw(eventId, user.uid)
    }

    assertNobodyChecksIn(former)
  }

  @Test
  fun create_forAnAssigneeWhoWasRejected_isDenied() = emulatorTest {
    val former = formerParticipant { user -> reject(eventId, user.uid) }

    assertNobodyChecksIn(former)
  }

  @Test
  fun create_bySelf_forSomeoneElse_isDenied() = emulatorTest {
    signIn(otherVolunteer)

    assertDenied {
      checkInRef(volunteer).set(checkIn(volunteer, SELF, by = otherVolunteer)).await()
    }
  }

  @Test
  fun create_asManager_byNeitherTheTeamsManagerNorTheOrganizer_isDenied() = emulatorTest {
    // A volunteer of the mission cannot check a teammate in either.
    signIn(otherVolunteer)
    assertDenied {
      checkInRef(volunteer).set(checkIn(volunteer, MANAGER, by = otherVolunteer)).await()
    }

    signIn(outsider)
    assertDenied { checkInRef(volunteer).set(checkIn(volunteer, MANAGER, by = outsider)).await() }
  }

  @Test
  fun create_byManagerOfAnotherTeam_isDenied() = emulatorTest {
    val otherManager = account()
    createTeam(OTHER_TEAM_ID, otherManager)
    signIn(otherManager)

    assertDenied {
      checkInRef(volunteer).set(checkIn(volunteer, MANAGER, by = otherManager)).await()
    }
    // A mission of no team has no manager, so no team's manager may check in to it.
    signIn(manager)
    assertDenied {
      checkInRef(otherVolunteer, GENERAL_MISSION_ID)
          .set(checkIn(otherVolunteer, MANAGER, by = manager))
          .await()
    }
  }

  @Test
  fun create_toMissingMission_isDenied() = emulatorTest {
    signIn(organizer)

    assertDenied {
      checkInRef(volunteer, "missing-${UUID.randomUUID()}")
          .set(checkIn(volunteer, MANAGER, by = organizer))
          .await()
    }
  }

  @Test
  fun create_withForgedOrMalformedFields_isDenied() = emulatorTest {
    signIn(volunteer)
    val valid = checkIn(volunteer, SELF, by = volunteer)
    for (invalid in
        listOf(
            valid + ("checkedInBy" to manager.uid),
            valid + ("checkedInAt" to Timestamp(1_000, 0)),
            valid + ("userId" to otherVolunteer.uid),
            valid + ("method" to "GPS"),
            valid + ("unexpected" to true),
            valid - "userId",
            valid - "method",
            valid - "checkedInAt",
            valid - "checkedInBy",
        )) {
      assertDenied { checkInRef(volunteer).set(invalid).await() }
    }
  }

  @Test
  fun create_withOccurredAtInTheWindow_storesIt() = emulatorTest {
    signIn(volunteer)
    // As the window opens, long before the check-in reaches the server.
    val occurredAt = Timestamp(missionStart.minus(Duration.ofMinutes(15)))

    checkInRef(volunteer)
        .set(checkIn(volunteer, SELF, by = volunteer) + ("occurredAt" to occurredAt))
        .await()

    assertEquals(occurredAt, checkInRef(volunteer).get(Source.SERVER).await().get("occurredAt"))
  }

  @Test
  fun create_withOccurredAtAhead_isAllowed() = emulatorTest {
    signIn(volunteer)
    // A phone whose clock runs fast: never refused, the time is read as the server's (#341).
    val occurredAt = Timestamp(Instant.now().plus(Duration.ofMinutes(10)))

    checkInRef(volunteer)
        .set(checkIn(volunteer, SELF, by = volunteer) + ("occurredAt" to occurredAt))
        .await()

    assertEquals(occurredAt, checkInRef(volunteer).get(Source.SERVER).await().get("occurredAt"))
  }

  @Test
  fun create_withOccurredAtBeforeTheWindow_isDenied() = emulatorTest {
    signIn(volunteer)
    val occurredAt = Timestamp(missionStart.minus(Duration.ofMinutes(16)))

    assertDenied {
      checkInRef(volunteer)
          .set(checkIn(volunteer, SELF, by = volunteer) + ("occurredAt" to occurredAt))
          .await()
    }
  }

  @Test
  fun create_withOccurredAtNotATimestamp_isDenied() = emulatorTest {
    signIn(volunteer)

    assertDenied {
      checkInRef(volunteer)
          .set(checkIn(volunteer, SELF, by = volunteer) + ("occurredAt" to "18:00"))
          .await()
    }
  }

  @Test
  fun create_withOccurredAtForAMissionWithoutStart_isAllowed() = emulatorTest {
    signIn(volunteer)
    val occurredAt = Timestamp(Instant.now().minus(Duration.ofDays(1)))

    checkInRef(volunteer, GENERAL_MISSION_ID)
        .set(checkIn(volunteer, SELF, by = volunteer) + ("occurredAt" to occurredAt))
        .await()

    assertTrue(checkInRef(volunteer, GENERAL_MISSION_ID).get(Source.SERVER).await().exists())
  }

  @Test
  fun create_twice_isDeniedAndKeepsTheFirstCheckIn() = emulatorTest {
    signIn(volunteer)
    checkInRef(volunteer).set(checkIn(volunteer, SELF, by = volunteer)).await()
    val first = checkInRef(volunteer).get(Source.SERVER).await()

    assertDenied { checkInRef(volunteer).set(checkIn(volunteer, SELF, by = volunteer)).await() }
    signIn(manager)
    assertDenied { checkInRef(volunteer).set(checkIn(volunteer, MANAGER, by = manager)).await() }

    assertEquals(first.data, checkInRef(volunteer).get(Source.SERVER).await().data)
  }

  @Test
  fun updateAndDelete_whileTheMissionExists_areDeniedToEveryone() = emulatorTest {
    signIn(volunteer)
    checkInRef(volunteer).set(checkIn(volunteer, SELF, by = volunteer)).await()

    for (user in listOf(volunteer, manager, organizer)) {
      signIn(user)
      assertDenied { checkInRef(volunteer).update("method", MANAGER).await() }
      assertDenied { checkInRef(volunteer).delete().await() }
    }
  }

  /** As when the organizer deletes the mission's team (#398). */
  @Test
  fun delete_withItsMission_byTheOrganizer_isAllowed() = emulatorTest {
    signIn(volunteer)
    checkInRef(volunteer).set(checkIn(volunteer, SELF, by = volunteer)).await()

    signIn(organizer)
    db.batch().delete(checkInRef(volunteer)).delete(missionRef(MISSION_ID)).commit().await()

    assertFalse(checkInRef(volunteer).get(Source.SERVER).await().exists())
    assertFalse(missionRef(MISSION_ID).get(Source.SERVER).await().exists())
  }

  /** The manager may delete their team's mission, but not the proof of presence with it. */
  @Test
  fun delete_withItsMission_byTheManager_isDenied() = emulatorTest {
    signIn(volunteer)
    checkInRef(volunteer).set(checkIn(volunteer, SELF, by = volunteer)).await()

    signIn(manager)
    assertDenied {
      db.batch().delete(checkInRef(volunteer)).delete(missionRef(MISSION_ID)).commit().await()
    }

    assertTrue(checkInRef(volunteer).get(Source.SERVER).await().exists())
  }

  @Test
  fun get_byTheVolunteerTheManagerOrTheOrganizer_isAllowed() = emulatorTest {
    signIn(volunteer)
    // Reading a check-in that does not exist yet is allowed too: it tells "not checked in" apart
    // from "not allowed".
    assertFalse(checkInRef(volunteer).get(Source.SERVER).await().exists())
    checkInRef(volunteer).set(checkIn(volunteer, SELF, by = volunteer)).await()

    for (user in listOf(volunteer, manager, organizer)) {
      signIn(user)
      assertTrue(checkInRef(volunteer).get(Source.SERVER).await().exists())
    }
  }

  @Test
  fun get_byAnotherVolunteerOrAnOutsider_isDenied() = emulatorTest {
    signIn(volunteer)
    checkInRef(volunteer).set(checkIn(volunteer, SELF, by = volunteer)).await()

    for (user in listOf(otherVolunteer, outsider)) {
      signIn(user)
      assertDenied { checkInRef(volunteer).get(Source.SERVER).await() }
    }
  }

  @Test
  fun get_byAnAssigneeWhoWithdrew_isDenied() = emulatorTest {
    val former = formerParticipant { user ->
      signIn(user)
      withdraw(eventId, user.uid)
    }

    assertReadsNothingDirectly(former)
  }

  @Test
  fun get_byAnAssigneeWhoWasRejected_isDenied() = emulatorTest {
    val former = formerParticipant { user -> reject(eventId, user.uid) }

    assertReadsNothingDirectly(former)
  }

  @Test
  fun get_ofTheMissionAndTheirCheckIn_byACurrentAssignee_isAllowed() = emulatorTest {
    signIn(volunteer)
    checkInRef(volunteer).set(checkIn(volunteer, SELF, by = volunteer)).await()

    assertTrue(missionRef(MISSION_ID).get(Source.SERVER).await().exists())
    assertTrue(checkInRef(volunteer).get(Source.SERVER).await().exists())
  }

  @Test
  fun collectionGroupQueries_byAFormerAssignee_stillListTheirMissionsAndCheckIns() = emulatorTest {
    val former = formerParticipant { user ->
      signIn(user)
      withdraw(eventId, user.uid)
    }
    signIn(former)

    // The gap #337 leaves, in "Known gaps" of docs/firestore-schema.md: a query cannot check
    // participation, as nothing in it binds the event of each document. Only the lists remain.
    val missions =
        db.collectionGroup("missions")
            .whereArrayContains("assigneeIds", former.uid)
            .get(Source.SERVER)
            .await()
    assertEquals(setOf(MISSION_ID, GENERAL_MISSION_ID), missions.documents.map { it.id }.toSet())
    val checkIns =
        db.collectionGroup(CHECK_INS).whereEqualTo("userId", former.uid).get(Source.SERVER).await()
    assertEquals(
        listOf(checkInRef(former, GENERAL_MISSION_ID).path),
        checkIns.documents.map { it.reference.path },
    )
  }

  @Test
  fun list_ofAMission_isAllowedToTheManagerAndTheOrganizerOnly() = emulatorTest {
    signIn(volunteer)
    checkInRef(volunteer).set(checkIn(volunteer, SELF, by = volunteer)).await()
    signIn(otherVolunteer)
    checkInRef(otherVolunteer).set(checkIn(otherVolunteer, SELF, by = otherVolunteer)).await()

    for (user in listOf(manager, organizer)) {
      signIn(user)
      assertEquals(
          setOf(volunteer.uid, otherVolunteer.uid),
          checkIns(MISSION_ID).get(Source.SERVER).await().documents.map { it.id }.toSet(),
      )
    }
    for (user in listOf(volunteer, outsider)) {
      signIn(user)
      assertDenied { checkIns(MISSION_ID).get(Source.SERVER).await() }
    }
  }

  @Test
  fun collectionGroupQuery_byUserId_returnsOnlyTheirOwnCheckIns() = emulatorTest {
    val otherEventId = event()
    signIn(volunteer)
    checkInRef(volunteer).set(checkIn(volunteer, SELF, by = volunteer)).await()
    checkInRef(volunteer, eventId = otherEventId)
        .set(checkIn(volunteer, SELF, by = volunteer))
        .await()
    signIn(otherVolunteer)
    checkInRef(otherVolunteer).set(checkIn(otherVolunteer, SELF, by = otherVolunteer)).await()

    signIn(volunteer)
    val mine =
        db.collectionGroup(CHECK_INS)
            .whereEqualTo("userId", volunteer.uid)
            .get(Source.SERVER)
            .await()
            .documents
            .map { it.reference.path }
            .toSet()

    assertEquals(
        setOf(checkInRef(volunteer).path, checkInRef(volunteer, eventId = otherEventId).path),
        mine,
    )
    assertDenied {
      db.collectionGroup(CHECK_INS)
          .whereEqualTo("userId", otherVolunteer.uid)
          .get(Source.SERVER)
          .await()
    }
  }

  @Test
  fun signedOutUser_cannotReadOrWrite() = emulatorTest {
    signIn(volunteer)
    checkInRef(volunteer).set(checkIn(volunteer, SELF, by = volunteer)).await()
    auth.signOut()

    assertDenied { checkInRef(volunteer).get(Source.SERVER).await() }
    assertDenied {
      checkInRef(otherVolunteer).set(checkIn(otherVolunteer, SELF, by = otherVolunteer)).await()
    }
  }

  /**
   * Makes a new volunteer a participant and a member of [TEAM_ID] through the real flow, assigns
   * them to both missions, then lets them [leave] the event, as [MembershipRequestRepository] does.
   * They stay in the missions' `assigneeIds`, like after a withdrawal or a rejection in the app.
   *
   * They check in at [GENERAL_MISSION_ID] before leaving, which fails the test if this setup breaks
   * and so proves that only leaving denies them afterwards. Not at [MISSION_ID]: a check-in is
   * final, so a second one there would be denied whether or not they left.
   */
  private suspend fun formerParticipant(
      leave: suspend MembershipRequestRepository.(Account) -> Unit
  ): Account {
    val user = account()
    val requests = MembershipRequestRepositoryFirestore(db, auth)
    paths += "events/$eventId/membershipRequests/${user.uid}"
    signIn(user)
    requests.apply(
        eventId,
        MembershipRequest(
            userId = user.uid,
            teamId = TEAM_ID,
            availability = listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(3600))),
            createdAt = Instant.EPOCH,
        ),
    )
    signIn(organizer)
    requests.accept(eventId, user.uid)
    for (missionId in listOf(MISSION_ID, GENERAL_MISSION_ID)) {
      db.collection("events")
          .document(eventId)
          .collection("missions")
          .document(missionId)
          .update("assigneeIds", FieldValue.arrayUnion(user.uid))
          .await()
    }
    signIn(user)
    checkInRef(user, GENERAL_MISSION_ID).set(checkIn(user, SELF, by = user)).await()
    signIn(organizer)
    requests.leave(user)
    return user
  }

  /**
   * Creates an event of [organizer] with the team [TEAM_ID] led by [manager], a mission of that
   * team and a mission of no team, both with [volunteer] and [otherVolunteer] assigned and
   * participants.
   */
  private suspend fun event(): String {
    signIn(organizer)
    val ref = db.collection("events").document()
    paths += ref.path
    ref.set(mapOf("organizerId" to organizer.uid)).await()
    paths +=
        FirestoreEmulatorAdmin.createParticipants(ref.id, listOf(volunteer.uid, otherVolunteer.uid))
    createTeam(TEAM_ID, manager, ref.id)
    createMission(ref.id, MISSION_ID, TEAM_ID, startAt = missionStart)
    createMission(ref.id, GENERAL_MISSION_ID, teamId = null)
    return ref.id
  }

  private suspend fun createTeam(teamId: String, manager: Account, eventId: String = this.eventId) {
    signIn(organizer)
    val ref = db.collection("events").document(eventId).collection("teams").document(teamId)
    paths += listOf(ref.path, ref.publicCard().path)
    ref.setTeam(mapOf("managerId" to manager.uid, "memberIds" to emptyList<String>()))
  }

  /** A mission of [teamId] starting at [startAt], or with no start when it is null. */
  private suspend fun createMission(
      eventId: String,
      missionId: String,
      teamId: String?,
      startAt: Instant? = null,
  ) {
    val ref = db.collection("events").document(eventId).collection("missions").document(missionId)
    paths += ref.path
    ref.set(
            mapOf(
                "teamId" to teamId,
                "assigneeIds" to listOf(volunteer.uid, otherVolunteer.uid),
                // Room for one more, whom some tests assign as the organizer (#753).
                "volunteersNeeded" to 3,
                "completed" to false,
            ) + listOfNotNull(startAt?.let { "startAt" to Timestamp(it) })
        )
        .await()
  }

  private fun missionRef(missionId: String, eventId: String = this.eventId) =
      db.collection("events").document(eventId).collection("missions").document(missionId)

  private fun checkIns(missionId: String, eventId: String = this.eventId) =
      missionRef(missionId, eventId).collection(CHECK_INS)

  private fun checkInRef(
      user: Account,
      missionId: String = MISSION_ID,
      eventId: String = this.eventId,
  ): DocumentReference = checkIns(missionId, eventId).document(user.uid).also { paths += it.path }

  private fun checkIn(user: Account, method: String, by: Account): Map<String, Any> =
      mapOf(
          "userId" to user.uid,
          "method" to method,
          "checkedInAt" to FieldValue.serverTimestamp(),
          "checkedInBy" to by.uid,
      )

  private suspend fun account(): Account {
    val email = "check-in-${UUID.randomUUID()}@example.test"
    val password = "test-password-123"
    val user =
        checkNotNull(
            auth
                .signInForFirestore { auth.createUserWithEmailAndPassword(email, password).await() }
                .user
        )
    return Account(user.uid, EmailAuthProvider.getCredential(email, password))
  }

  private suspend fun signIn(user: Account) {
    auth.signInForFirestore { auth.signInWithCredential(user.credential).await() }
  }

  private data class Account(val uid: String, val credential: AuthCredential)

  private companion object {
    const val CHECK_INS = "checkIns"
    const val TEAM_ID = "team-bar"
    const val OTHER_TEAM_ID = "team-logistics"
    const val MISSION_ID = "mission-bar"
    const val GENERAL_MISSION_ID = "mission-general"
    const val SELF = "SELF"
    const val MANAGER = "MANAGER"
  }

  /**
   * [former] still sits in both missions' `assigneeIds`, with a check-in at [GENERAL_MISSION_ID],
   * but no longer gets either mission nor their check-ins directly (#337).
   */
  private suspend fun assertReadsNothingDirectly(former: Account) {
    signIn(former)
    for (missionId in listOf(MISSION_ID, GENERAL_MISSION_ID)) {
      assertDenied { missionRef(missionId).get(Source.SERVER).await() }
      assertDenied { checkInRef(former, missionId).get(Source.SERVER).await() }
    }
    // The organizer still reads them: what was denied is the former participant, not the reads.
    signIn(organizer)
    assertTrue(checkInRef(former, GENERAL_MISSION_ID).get(Source.SERVER).await().exists())
  }

  /** Neither [user] themself, the team's manager nor the organizer may check [user] in. */
  private suspend fun assertNobodyChecksIn(user: Account) {
    for ((by, method) in listOf(user to SELF, manager to MANAGER, organizer to MANAGER)) {
      signIn(by)
      assertDenied { checkInRef(user).set(checkIn(user, method, by = by)).await() }
    }
  }

  private suspend fun assertDenied(block: suspend () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()
    assertTrue(
        "Expected permission denial, got $failure",
        failure is FirebaseFirestoreException &&
            failure.code == FirebaseFirestoreException.Code.PERMISSION_DENIED,
    )
  }
}
