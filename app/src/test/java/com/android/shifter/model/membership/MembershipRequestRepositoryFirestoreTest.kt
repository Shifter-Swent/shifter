// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.membership

import com.google.android.gms.tasks.Tasks
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import com.swent.shifter.model.notification.NotificationData
import com.swent.shifter.model.notification.NotificationKind
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Repository logic with Firestore mocked; the emulator test covers the real SDK and the rules. */
class MembershipRequestRepositoryFirestoreTest {
  private val db = mockk<FirebaseFirestore>()
  private val requests = mockk<CollectionReference>()
  private val ref = mockk<DocumentReference>()
  private val query = mockk<Query>()
  private val result = mockk<QuerySnapshot>()
  private val transaction = mockk<Transaction>(relaxed = true)
  private val participants = mockk<DocumentReference>()
  private val team = mockk<DocumentReference>()
  private val location = mockk<DocumentReference>()
  private val managerEntry = mockk<DocumentReference>()
  private val shifts = mockk<CollectionReference>()
  private val event = mockk<DocumentReference>()
  private val eventSnapshot = mockk<DocumentSnapshot>()
  /** Where the volunteer's next notification goes, in their inbox. */
  private val notification = mockk<DocumentReference>()
  /** Where the organizer's next notification goes, in their inbox. */
  private val organizerNotification = mockk<DocumentReference>()
  private val publicProfile = mockk<DocumentReference>()
  private val auth =
      mockk<FirebaseAuth> {
        every { currentUser } returns
            mockk<FirebaseUser> {
              every { uid } returns ORGANIZER
              every { displayName } returns null
            }
      }
  private val repository = MembershipRequestRepositoryFirestore(db, auth)
  /** The repository at [NOW], for the shifts given back with an undone rejection. */
  private val clocked = MembershipRequestRepositoryFirestore(db, auth) { NOW }
  private val request =
      MembershipRequest(
          userId = "volunteer",
          teamId = "welcome",
          availability = listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(3600))),
          createdAt = Instant.EPOCH,
      )

  @Before
  fun setUp() {
    val events = mockk<CollectionReference>()
    val group = mockk<Query>()
    val participantCollection = mockk<CollectionReference>()
    every { db.collection("eventParticipants") } returns participantCollection
    every { participantCollection.document("event") } returns participants
    every { db.collection("events") } returns events
    every { events.document("event") } returns event
    // The organizer decides, about an event they named.
    every { eventSnapshot.get("title") } returns EVENT_TITLE
    every { eventSnapshot.getString("organizerId") } returns ORGANIZER
    every { transaction.get(event) } returns eventSnapshot
    val users = mockk<CollectionReference>()
    val volunteer = mockk<DocumentReference>()
    val inbox = mockk<CollectionReference>()
    every { db.collection("users") } returns users
    every { users.document(request.userId) } returns volunteer
    every { volunteer.collection("notifications") } returns inbox
    every { inbox.document() } returns notification
    val organizer = mockk<DocumentReference>()
    val organizerInbox = mockk<CollectionReference>()
    every { users.document(ORGANIZER) } returns organizer
    every { organizer.collection("notifications") } returns organizerInbox
    every { organizerInbox.document() } returns organizerNotification
    val teams = mockk<CollectionReference>()
    every { event.collection("membershipRequests") } returns requests
    every { event.collection("teams") } returns teams
    val teamId = requireNotNull(request.teamId)
    every { teams.document(teamId) } returns team
    val liveLocations = mockk<CollectionReference>()
    every { team.collection("liveLocations") } returns liveLocations
    every { liveLocations.document(request.userId) } returns location
    // The index of the event's managers, reached from the team as the repository does.
    every { team.id } returns teamId
    every { team.parent } returns teams
    every { teams.parent } returns event
    val managers = mockk<CollectionReference>()
    every { event.collection("managers") } returns managers
    every { managers.document(request.userId) } returns managerEntry
    every { requests.document(request.userId) } returns ref
    // What a decision reads before its commit, for the notification of a team's change.
    every { event.get() } returns
        Tasks.forResult(
            mockk<DocumentSnapshot>().also { every { it.get("title") } returns "Festival" }
        )
    val publicProfiles = mockk<CollectionReference>()
    every { db.collection("publicProfiles") } returns publicProfiles
    every { publicProfiles.document(request.userId) } returns publicProfile
    every { publicProfile.get() } returns
        Tasks.forResult(
            mockk<DocumentSnapshot>().also {
              every { it.get("displayName") } returns "Alice Martin"
            }
        )
    // The volunteer is in no shift: the emulator tests cover the shifts.
    val shiftsListing = mockk<Query>()
    every { event.collection("shifts") } returns shifts
    every { shifts.whereArrayContains("volunteerIds", request.userId) } returns shiftsListing
    every { shiftsListing.get() } returns
        Tasks.forResult(mockk<QuerySnapshot> { every { documents } returns emptyList() })
    every { ref.get() } returns Tasks.forResult(snapshot(request.copy(id = request.userId)))
    every { requests.get() } returns Tasks.forResult(result)
    every { db.collectionGroup("membershipRequests") } returns group
    every { group.whereEqualTo("userId", request.userId) } returns query
    every { query.get() } returns Tasks.forResult(result)
    every { ref.update("status", any<String>()) } returns Tasks.forResult(null)
    // Any result: a decision returns the request it refuses, an undo the error itself.
    every { db.runTransaction(any<Transaction.Function<Any?>>()) } answers
        {
          Tasks.forResult(firstArg<Transaction.Function<Any?>>().apply(transaction))
        }
  }

  @Test
  fun apply_createsPendingRequestWithUserId() = runTest {
    val missing = mockk<DocumentSnapshot>()
    every { missing.exists() } returns false
    every { transaction.get(ref) } returns missing
    // The volunteer applies, signed in under their own name.
    every { auth.currentUser } returns
        mockk<FirebaseUser> {
          every { uid } returns request.userId
          every { displayName } returns APPLICANT_NAME
        }
    val actual =
        repository.apply(
            "event",
            request.copy(id = "ignored", status = MembershipRequestStatus.ACCEPTED),
        )
    assertEquals(request.copy(id = request.userId), actual)
    verify { transaction.set(ref, actual.toFirestoreMap()) }
    // The organizer is told in the same transaction, with the applicant's name.
    verify {
      transaction.set(
          organizerNotification,
          mapOf(
              "kind" to NotificationKind.NEW_APPLICATION.name,
              "eventId" to "event",
              "eventTitle" to EVENT_TITLE,
              "senderId" to request.userId,
              "data" to mapOf(NotificationData.Key.USER_NAME to APPLICANT_NAME),
              "createdAt" to FieldValue.serverTimestamp(),
          ),
      )
    }
  }

  @Test
  fun apply_preservesExistingDecisions() = runTest {
    for (status in MembershipRequestStatus.entries) {
      val existing = request.copy(id = request.userId, status = status)
      every { transaction.get(ref) } returns snapshot(existing)
      assertEquals(
          existing,
          repository.apply("event", request.copy(teamId = "catering")),
      )
    }
    verify(exactly = 0) { transaction.set(any<DocumentReference>(), any()) }
    // A repeat application has nobody to tell, so it does not read the event.
    verify(exactly = 0) { transaction.get(event) }
  }

  /** One writer stands for all of them: they share the repository's signed-in user reading. */
  @Test
  fun accept_whenNobodyIsSignedIn_isNotAllowedWithoutReading() = runTest {
    every { auth.currentUser } returns null

    val thrown = runCatching { repository.accept("event", request.userId) }.exceptionOrNull()

    assertTrue("Got $thrown", thrown is MembershipRequestRepositoryException.PermissionDenied)
    verify(exactly = 0) { db.collection(any()) }
  }

  @Test
  fun accept_atomicallyUpdatesStatusAndUnionsParticipantsAndTeamMembers() = runTest {
    // Firestore FieldValue uses identity equality, so verify the factory call and its result.
    val union = FieldValue.arrayUnion(request.userId)
    every { transaction.get(ref) } returns snapshot(request.copy(id = request.userId))
    every { transaction.get(team) } returns teamSnapshot(exists = true)
    mockkStatic(FieldValue::class) {
      every { FieldValue.arrayUnion(request.userId) } returns union
      repository.accept("event", request.userId)
      repository.accept("event", request.userId)
      verify(exactly = 2) { transaction.update(ref, "status", "ACCEPTED") }
      verify(exactly = 2) {
        transaction.set(
            participants,
            match<Map<String, Any>> {
              it.keys == setOf("participantIds") && it["participantIds"] === union
            },
            SetOptions.merge(),
        )
      }
      verify(exactly = 2) { transaction.update(team, "memberIds", union) }
      verify(exactly = 0) { ref.update(any<String>(), any()) }
      verify(exactly = 4) { FieldValue.arrayUnion(request.userId) }
    }
  }

  @Test
  fun reject_updatesStatusAndRemovesOnlyApplicantFromParticipantsAndTeamInOneTransaction() =
      runTest {
        val removal = FieldValue.arrayRemove(request.userId)
        every { transaction.get(ref) } returns snapshot(request.copy(id = request.userId))
        every { transaction.get(team) } returns
            teamSnapshot(exists = true, memberIds = listOf(request.userId))
        mockkStatic(FieldValue::class) {
          every { FieldValue.arrayRemove(request.userId) } returns removal
          repository.reject("event", request.userId)
          verify { transaction.update(ref, "status", "REJECTED") }
          verify {
            transaction.set(
                participants,
                match<Map<String, Any>> {
                  it.keys == setOf("participantIds") && it["participantIds"] === removal
                },
                SetOptions.merge(),
            )
          }
          verify { transaction.update(team, "memberIds", removal) }
          // The position they shared with this team's manager goes in the same transaction (#305),
          // while the request itself stays: being rejected is recorded, not forgotten.
          verify { transaction.delete(location) }
          verify(exactly = 0) { transaction.delete(ref) }
        }
      }

  @Test
  fun accept_dropsAnAcceptanceInTheVolunteersInbox() = runTest {
    every { transaction.get(ref) } returns snapshot(request.copy(id = request.userId))
    every { transaction.get(team) } returns teamSnapshot(exists = true)

    repository.accept("event", request.userId)

    verify { transaction.set(notification, match<Map<String, Any>> { it.isDecision("ACCEPTED") }) }
  }

  @Test
  fun accept_ofAnAcceptedRequest_notifiesNobody() = runTest {
    val accepted = request.copy(id = request.userId, status = MembershipRequestStatus.ACCEPTED)
    every { transaction.get(ref) } returns snapshot(accepted)
    every { transaction.get(team) } returns
        teamSnapshot(exists = true, memberIds = listOf(request.userId))

    repository.accept("event", request.userId)

    verify { transaction.update(ref, "status", "ACCEPTED") }
    verify(exactly = 0) { transaction.set(notification, any()) }
    verify(exactly = 0) { transaction.get(event) }
  }

  @Test
  fun reject_dropsARejectionInTheVolunteersInbox() = runTest {
    every { transaction.get(ref) } returns snapshot(request.copy(id = request.userId))
    every { transaction.get(team) } returns teamSnapshot(exists = false)

    repository.reject("event", request.userId)

    verify { transaction.set(notification, match<Map<String, Any>> { it.isDecision("REJECTED") }) }
  }

  @Test
  fun reject_ofARejectedRequest_notifiesNobody() = runTest {
    val rejected = request.copy(id = request.userId, status = MembershipRequestStatus.REJECTED)
    every { transaction.get(ref) } returns snapshot(rejected)
    every { transaction.get(team) } returns teamSnapshot(exists = false)

    repository.reject("event", request.userId)

    verify { transaction.update(ref, "status", "REJECTED") }
    verify(exactly = 0) { transaction.set(notification, any()) }
    verify(exactly = 0) { transaction.get(event) }
  }

  @Test
  fun decisions_withNobodySignedIn_failWithoutWriting() = runTest {
    every { auth.currentUser } returns null
    for (operation in
        listOf<suspend () -> Unit>(
            { repository.accept("event", request.userId) },
            { repository.reject("event", request.userId) },
        )) {
      val failure = runCatching { operation() }.exceptionOrNull()
      assertTrue(failure is MembershipRequestRepositoryException.PermissionDenied)
    }
    verify(exactly = 0) { db.runTransaction(any<Transaction.Function<DocumentSnapshot?>>()) }
  }

  @Test
  fun decisions_onAnEventWithoutTitle_decideWithoutNotifying() = runTest {
    every { eventSnapshot.get("title") } returns null
    every { transaction.get(ref) } returns snapshot(request.copy(id = request.userId))
    every { transaction.get(team) } returns teamSnapshot(exists = true)

    repository.accept("event", request.userId)
    repository.reject("event", request.userId)

    verify { transaction.update(ref, "status", "ACCEPTED") }
    verify { transaction.update(ref, "status", "REJECTED") }
    verify(exactly = 0) { transaction.set(notification, any()) }
  }

  @Test
  fun undoRejection_ofARejectedRequest_setsItPendingAndRejoinsItsShifts() = runTest {
    val shift = shiftStarting("1", NOW.plusSeconds(3600))
    every { transaction.get(ref) } returns snapshot(rejected(listOf("1")))

    clocked.undoRejection("event", request.userId)

    verify { transaction.update(ref, "status", "PENDING") }
    verify { transaction.update(shift, "volunteerIds", any()) }
    // The volunteer stays out of the participants and their team until accepted, and is not told.
    verify(exactly = 0) { transaction.set(participants, any(), any()) }
    verify(exactly = 0) { transaction.update(team, any<String>(), any()) }
    verify(exactly = 0) { transaction.set(notification, any()) }
  }

  @Test
  fun undoRejection_withShiftsGoneSoonOrJoined_skipsThem() = runTest {
    val gone = shiftStarting("1", null)
    val soon = shiftStarting("2", NOW.plusSeconds(4 * 60))
    val joined = shiftStarting("3", NOW.plusSeconds(3600), volunteerIds = listOf(request.userId))
    val later = shiftStarting("4", NOW.plusSeconds(6 * 60))
    every { transaction.get(ref) } returns snapshot(rejected(listOf("1", "2", "3", "4")))

    clocked.undoRejection("event", request.userId)

    listOf(gone, soon, joined).forEach {
      verify(exactly = 0) { transaction.update(it, any<String>(), any()) }
    }
    verify { transaction.update(later, "volunteerIds", any()) }
  }

  @Test
  fun undoRejection_ofAnAcceptedRequest_reportsConflictWithoutWriting() = runTest {
    every { transaction.get(ref) } returns
        snapshot(request.copy(id = request.userId, status = MembershipRequestStatus.ACCEPTED))

    val failure = runCatching { clocked.undoRejection("event", request.userId) }.exceptionOrNull()

    assertEquals(
        MembershipRequestStatus.ACCEPTED,
        (failure as MembershipRequestRepositoryException.Conflict).current,
    )
    verify(exactly = 0) { transaction.update(any<DocumentReference>(), any<String>(), any()) }
  }

  @Test
  fun undoRejection_ofAPendingRequest_succeedsWithoutWriting() = runTest {
    // Undone already, by a call whose answer was lost.
    every { transaction.get(ref) } returns snapshot(request.copy(id = request.userId))

    clocked.undoRejection("event", request.userId)

    verify(exactly = 0) { transaction.update(any<DocumentReference>(), any<String>(), any()) }
  }

  @Test
  fun decisions_ofARequestDecidedOtherwiseMeanwhile_reportConflictWithoutReadingOrWriting() =
      runTest {
        every { transaction.get(ref) } returns
            snapshot(request.copy(id = request.userId, status = MembershipRequestStatus.REJECTED))
        val accepting = runCatching {
          repository.accept("event", request.userId, MembershipRequestStatus.PENDING)
        }
            .exceptionOrNull()
        every { transaction.get(ref) } returns
            snapshot(request.copy(id = request.userId, status = MembershipRequestStatus.ACCEPTED))
        val rejecting = runCatching {
          repository.reject("event", request.userId, MembershipRequestStatus.PENDING)
        }
            .exceptionOrNull()

        assertEquals(
            MembershipRequestStatus.REJECTED,
            (accepting as MembershipRequestRepositoryException.Conflict).current,
        )
        assertEquals(
            MembershipRequestStatus.ACCEPTED,
            (rejecting as MembershipRequestRepositoryException.Conflict).current,
        )
        // Refused before reading the event, the team or the shifts it would decide on.
        verify(exactly = 0) { transaction.get(team) }
        verify(exactly = 0) { transaction.update(any<DocumentReference>(), any<String>(), any()) }
      }

  @Test
  fun decisions_ofARequestDecidedTheSameWayMeanwhile_succeed() = runTest {
    every { transaction.get(team) } returns teamSnapshot(exists = true)
    every { transaction.get(ref) } returns
        snapshot(request.copy(id = request.userId, status = MembershipRequestStatus.ACCEPTED))
    repository.accept("event", request.userId, MembershipRequestStatus.PENDING)
    every { transaction.get(ref) } returns
        snapshot(request.copy(id = request.userId, status = MembershipRequestStatus.REJECTED))
    repository.reject("event", request.userId, MembershipRequestStatus.PENDING)

    verify(exactly = 2) { transaction.update(ref, "status", any()) }
  }

  @Test
  fun undoRejection_ofAMissingOrMalformedRequest_reportsUnknownWithoutWriting() = runTest {
    val missing = mockk<DocumentSnapshot> { every { exists() } returns false }
    val malformed = snapshot(rejected(emptyList()))
    every { malformed.get("status") } returns "UNDECIDED"
    for (stored in listOf(missing, malformed)) {
      every { transaction.get(ref) } returns stored

      val failure = runCatching { clocked.undoRejection("event", request.userId) }.exceptionOrNull()

      assertTrue("got $failure", failure is MembershipRequestRepositoryException.Unknown)
    }
    verify(exactly = 0) { transaction.update(any<DocumentReference>(), any<String>(), any()) }
  }

  @Test
  fun accept_ofARejectedRequest_rejoinsItsShifts() = runTest {
    val shift = shiftStarting("1", NOW.plusSeconds(3600))
    every { transaction.get(team) } returns teamSnapshot(exists = true)
    // A pending request has no shift to get back: its shifts are not even read.
    every { transaction.get(ref) } returns
        snapshot(request.copy(id = request.userId, shiftIds = listOf("1")))
    clocked.accept("event", request.userId)
    verify(exactly = 0) { transaction.get(shift) }

    every { transaction.get(ref) } returns snapshot(rejected(listOf("1")))
    clocked.accept("event", request.userId)

    verify { transaction.update(shift, "volunteerIds", any()) }
  }

  /** The volunteer's request, rejected, having chosen [shiftIds]. */
  private fun rejected(shiftIds: List<String>): MembershipRequest =
      request.copy(
          id = request.userId,
          status = MembershipRequestStatus.REJECTED,
          shiftIds = shiftIds,
      )

  /**
   * The shift [id] as the transaction reads it: starting at [startAt], or gone when it is null,
   * with [volunteerIds].
   */
  private fun shiftStarting(
      id: String,
      startAt: Instant?,
      volunteerIds: List<String> = emptyList(),
  ): DocumentReference {
    val shift = mockk<DocumentReference>()
    every { shifts.document(id) } returns shift
    val read = mockk<DocumentSnapshot>()
    every { read.get("startAt") } returns startAt?.let { Timestamp(it) }
    every { read.get("volunteerIds") } returns volunteerIds.takeIf { startAt != null }
    every { read.reference } returns shift
    every { transaction.get(shift) } returns read
    return shift
  }

  /** Whether these fields are an APPLICATION_DECIDED of [decision], from the organizer. */
  private fun Map<String, Any>.isDecision(decision: String): Boolean =
      get("kind") == NotificationKind.APPLICATION_DECIDED.name &&
          get("eventId") == "event" &&
          get("eventTitle") == EVENT_TITLE &&
          get("senderId") == ORGANIZER &&
          get("data") == mapOf(NotificationData.Key.DECISION to decision)

  @Test
  fun reject_ofTheTeamManager_leavesTheTeamWithoutManager() = runTest {
    every { transaction.get(ref) } returns snapshot(request.copy(id = request.userId))
    every { transaction.get(team) } returns teamSnapshot(exists = true, managerId = request.userId)

    val removal = leavingTheIndex { repository.reject("event", request.userId) }

    verify { transaction.update(team, "managerId", null) }
    verifyLeftTheIndex(removal)
  }

  @Test
  fun apply_whenAShiftClosesDuringTheCommit_reportsIt() = runTest {
    val slot = publicSlotOf(SHIFT_ID, existsOnEachRead = listOf(true, false))
    every { db.runTransaction(any<Transaction.Function<DocumentSnapshot?>>()) } returns
        Tasks.forException(FirebaseFirestoreException("gone", Code.NOT_FOUND))

    val failure = runCatching {
      repository.apply("event", request.copy(shiftIds = listOf(SHIFT_ID)))
    }
        .exceptionOrNull()

    assertEquals(SHIFT_ID, (failure as? MembershipRequestRepositoryException.ShiftClosed)?.shiftId)
    verify(exactly = 2) { slot.get(Source.SERVER) }
  }

  @Test
  fun apply_whenTheClosedCheckFailsAfterTheCommit_reportsTheCommitFailure() = runTest {
    val slot = publicSlotOf(SHIFT_ID, existsOnEachRead = listOf(true))
    every { slot.get(Source.SERVER) } returnsMany
        listOf(
            Tasks.forResult(mockk<DocumentSnapshot> { every { exists() } returns true }),
            Tasks.forException(FirebaseFirestoreException("offline", Code.UNAVAILABLE)),
        )
    val error = FirebaseFirestoreException("gone", Code.NOT_FOUND)
    every { db.runTransaction(any<Transaction.Function<DocumentSnapshot?>>()) } returns
        Tasks.forException(error)

    val failure = runCatching {
      repository.apply("event", request.copy(shiftIds = listOf(SHIFT_ID)))
    }
        .exceptionOrNull()

    assertTrue(failure is MembershipRequestRepositoryException.Unknown)
    assertSame(error, failure?.cause)
  }

  @Test
  fun apply_withMoreThanTheShiftsARequestHolds_isRefused() = runTest {
    val shiftIds = (0L until 491L).map { (it * 7_200_000L).toString() }

    val failure = runCatching {
      repository.apply("event", request.copy(shiftIds = shiftIds))
    }
        .exceptionOrNull()

    assertTrue(
        "expected IllegalArgumentException, got $failure",
        failure is IllegalArgumentException,
    )
  }

  @Test
  fun reject_withShiftIdsThatAreNoShifts_leavesThemOut() = runTest {
    // Written by a modified app: "" or "a/b" would make no document path.
    val stored = request.copy(id = request.userId, shiftIds = listOf("", "a/b"))
    every { transaction.get(ref) } returns snapshot(stored)
    every { transaction.get(team) } returns teamSnapshot(exists = false)

    repository.reject("event", request.userId)

    verify { transaction.update(ref, "status", "REJECTED") }
    verify(exactly = 0) { shifts.document(any()) }
  }

  @Test
  fun reject_withADeletedTeam_leavesItAlone() = runTest {
    every { transaction.get(ref) } returns snapshot(request.copy(id = request.userId))
    every { transaction.get(team) } returns teamSnapshot(exists = false)

    repository.reject("event", request.userId)

    verify { transaction.update(ref, "status", "REJECTED") }
    verify(exactly = 0) { transaction.update(team, any<String>(), any()) }
  }

  @Test
  fun withdraw_removesAParticipantFromEventAndTeamAndDeletesTheRequestInOneTransaction() = runTest {
    val removal = FieldValue.arrayRemove(request.userId)
    every { transaction.get(ref) } returns statusSnapshot("ACCEPTED", request.teamId)
    every { transaction.get(team) } returns
        teamSnapshot(exists = true, memberIds = listOf(request.userId))
    // The title and the name a notification would carry are stored as numbers here: what it shows
    // is read with a safe cast, so a malformed field leaves it poorer and never refuses the
    // withdrawal, which the typed getters would.
    every { event.get() } returns Tasks.forResult(malformedField("title"))
    every { publicProfile.get() } returns Tasks.forResult(malformedField("displayName"))
    mockkStatic(FieldValue::class) {
      every { FieldValue.arrayRemove(request.userId) } returns removal
      repository.withdraw("event", request.userId)
      verify { transaction.update(participants, "participantIds", removal) }
      verify { transaction.update(team, "memberIds", removal) }
      verify { transaction.delete(ref) }
      // And the position they shared with the team's manager, in that same transaction (#305).
      verify { transaction.delete(location) }
    }
    // The volunteer may not be allowed to read the participants document.
    verify(exactly = 0) { transaction.get(participants) }
    // A member only: they are in no entry of the index, which is left alone.
    verify(exactly = 0) { transaction.set(managerEntry, any(), any()) }
  }

  @Test
  fun withdraw_byTheManagerOfTheirTeam_leavesItWithoutManager() = runTest {
    every { transaction.get(ref) } returns statusSnapshot("ACCEPTED", request.teamId)
    every { transaction.get(team) } returns teamSnapshot(exists = true, managerId = request.userId)

    val removal = leavingTheIndex { repository.withdraw("event", request.userId) }

    verify { transaction.update(team, "managerId", null) }
    verifyLeftTheIndex(removal)
    verify { transaction.delete(ref) }
  }

  @Test
  fun withdraw_whenNoLongerInTheirTeam_leavesTheTeamAlone() = runTest {
    // The rules refuse a team write that changes nothing, which would fail the whole withdrawal.
    every { transaction.get(ref) } returns statusSnapshot("ACCEPTED", request.teamId)
    every { transaction.get(team) } returns teamSnapshot(exists = true, memberIds = listOf("other"))

    repository.withdraw("event", request.userId)

    verify(exactly = 0) { transaction.update(team, any<String>(), any()) }
    verify { transaction.delete(ref) }
    // Still worth a delete: a position may have been left behind by a memberIds written directly,
    // and deleting a document that is not there costs nothing.
    verify { transaction.delete(location) }
  }

  @Test
  fun withdraw_onlyDeletesAPendingOrMissingRequest() = runTest {
    // A rejected request cannot be withdrawn: the rules deny it, see the emulator tests.
    for (status in listOf(null, "PENDING")) {
      every { transaction.get(ref) } returns statusSnapshot(status)
      repository.withdraw("event", request.userId)
    }
    verify(exactly = 2) { transaction.delete(ref) }
    verify(exactly = 0) { transaction.update(any<DocumentReference>(), any<String>(), any()) }
  }

  @Test
  fun withdraw_translatesARefusal() = runTest {
    val error = FirebaseFirestoreException("denied", Code.PERMISSION_DENIED)
    every { db.runTransaction(any<Transaction.Function<DocumentSnapshot?>>()) } returns
        Tasks.forException(error)
    val failure = runCatching { repository.withdraw("event", request.userId) }.exceptionOrNull()
    assertTrue(failure is MembershipRequestRepositoryException.PermissionDenied)
    assertSame(error, failure?.cause)
  }

  @Test
  fun decisions_translateMissingRequestFailure() = runTest {
    val error = FirebaseFirestoreException("missing", Code.NOT_FOUND)
    every { ref.update("status", any<String>()) } returns Tasks.forException(error)
    every { db.runTransaction(any<Transaction.Function<DocumentSnapshot?>>()) } returns
        Tasks.forException(error)
    for (operation in
        listOf<suspend () -> Unit>(
            { repository.accept("event", request.userId) },
            { repository.reject("event", request.userId) },
        )) {
      val failure = runCatching { operation() }.exceptionOrNull()
      assertTrue(failure is MembershipRequestRepositoryException.Unknown)
      assertSame(error, failure?.cause)
    }
  }

  @Test
  fun accept_ofARequestMalformedBeyondItsTeam_reportsUnknownWithoutWriting() = runTest {
    // The whole request is mapped, as it was before the decision read it in its transaction: one
    // no screen could show is refused rather than accepted.
    val malformed = snapshot(request.copy(id = request.userId))
    every { malformed.get("availability") } returns null
    every { transaction.get(ref) } returns malformed

    val failure = runCatching { repository.accept("event", request.userId) }.exceptionOrNull()

    assertTrue(failure is MembershipRequestRepositoryException.Unknown)
    assertTrue(failure?.cause is IllegalStateException)
    verify(exactly = 0) { transaction.update(any<DocumentReference>(), any<String>(), any()) }
  }

  @Test
  fun getMembershipRequest_returnsTheRequestOrNullWhenMissing() = runTest {
    val stored = request.copy(id = request.userId, status = MembershipRequestStatus.ACCEPTED)
    every { ref.get() } returns Tasks.forResult(snapshot(stored))
    assertEquals(stored, repository.getMembershipRequest("event", request.userId))

    val missing = mockk<DocumentSnapshot>()
    every { missing.exists() } returns false
    every { ref.get() } returns Tasks.forResult(missing)
    assertNull(repository.getMembershipRequest("event", request.userId))
  }

  @Test
  fun decisions_onAMissingRequest_failWithoutWriting() = runTest {
    val missing = mockk<DocumentSnapshot>()
    every { missing.exists() } returns false
    every { missing.get(any<String>()) } returns null
    every { ref.get() } returns Tasks.forResult(missing)
    every { transaction.get(ref) } returns missing
    for (operation in
        listOf<suspend () -> Unit>(
            { repository.accept("event", request.userId) },
            { repository.reject("event", request.userId) },
        )) {
      val failure = runCatching { operation() }.exceptionOrNull()
      assertTrue(failure is MembershipRequestRepositoryException.Unknown)
      assertTrue(failure?.cause is NoSuchElementException)
    }
    verify(exactly = 0) { transaction.update(any<DocumentReference>(), any<String>(), any()) }
  }

  @Test
  fun decisions_onARequestWhoseTeamIsMalformed_reportUnknownWithoutWriting() = runTest {
    // Blank or of another type, the team is malformed, not none (#1083): decided as none, the
    // volunteer would be left out of, or in, the team the document meant.
    for (teamId in listOf("", 1)) {
      val malformed = snapshot(request.copy(id = request.userId))
      every { malformed.get("teamId") } returns teamId
      every { transaction.get(ref) } returns malformed
      for (operation in
          listOf<suspend () -> Unit>(
              { repository.accept("event", request.userId) },
              { repository.reject("event", request.userId) },
          )) {
        val failure = runCatching { operation() }.exceptionOrNull()
        assertTrue(failure is MembershipRequestRepositoryException.Unknown)
        assertTrue(failure?.cause is IllegalStateException)
      }
    }
    verify(exactly = 0) { transaction.update(any<DocumentReference>(), any<String>(), any()) }
  }

  @Test
  fun decisions_onARequestWithoutTeam_writeNoTeamAndNotifyTheVolunteerAlone() = runTest {
    every { transaction.get(ref) } returns
        snapshot(request.copy(id = request.userId, teamId = null))

    repository.accept("event", request.userId)
    repository.reject("event", request.userId)

    verify { transaction.update(ref, "status", "ACCEPTED") }
    verify { transaction.update(ref, "status", "REJECTED") }
    verify(exactly = 2) { transaction.set(participants, any(), SetOptions.merge()) }
    verify { transaction.set(notification, match<Map<String, Any>> { it.isDecision("ACCEPTED") }) }
    verify { transaction.set(notification, match<Map<String, Any>> { it.isDecision("REJECTED") }) }
    // Nothing else is written: no team, no position, no one else's inbox.
    verify(exactly = 2) { transaction.update(any<DocumentReference>(), any<String>(), any()) }
    verify(exactly = 2) { transaction.set(any<DocumentReference>(), any()) }
    verify(exactly = 0) { transaction.delete(any()) }
  }

  @Test
  fun getMembershipRequestsByEId_mapsAllFieldsAndHandlesEmptyResults() = runTest {
    val stored =
        listOf(
            request.copy(id = request.userId),
            request.copy(
                id = "second",
                userId = "second",
                status = MembershipRequestStatus.REJECTED,
            ),
        )
    every { result.documents } returns stored.map { snapshot(it) }
    assertEquals(stored, repository.getMembershipRequestsByEId("event"))
    every { result.documents } returns emptyList()
    assertTrue(repository.getMembershipRequestsByEId("event").isEmpty())
  }

  @Test
  fun getMembershipRequestsByUId_keepsRequestsWithTheSameUidDistinctAcrossEvents() = runTest {
    val pending = request.copy(id = request.userId)
    val rejected = pending.copy(status = MembershipRequestStatus.REJECTED)
    every { result.documents } returns
        listOf(snapshot(pending, "event-a"), snapshot(rejected, "event-b"))

    assertEquals(
        mapOf("event-a" to pending, "event-b" to rejected),
        repository.getMembershipRequestsByUId(request.userId),
    )
    verify { db.collectionGroup("membershipRequests") }
    verify { query.get() }
    every { result.documents } returns emptyList()
    assertTrue(repository.getMembershipRequestsByUId(request.userId).isEmpty())
  }

  @Test
  fun getMembershipRequestsByUId_withMissingParentEvent_reportsUnknown() = runTest {
    every { result.documents } returns listOf(snapshot(request, null))
    val failure = runCatching {
      repository.getMembershipRequestsByUId(request.userId)
    }
        .exceptionOrNull()
    assertTrue(failure is MembershipRequestRepositoryException.Unknown)
    assertTrue(failure?.cause is IllegalStateException)
  }

  @Test
  fun queries_rejectMalformedDocuments() = runTest {
    val malformed = snapshot(request)
    every { malformed.get("status") } returns "invalid"
    every { result.documents } returns listOf(malformed)
    every { ref.get() } returns Tasks.forResult(malformed)
    assertTrue(
        runCatching { repository.getMembershipRequest("event", request.userId) }.exceptionOrNull()
            is MembershipRequestRepositoryException.Unknown
    )
    assertTrue(
        runCatching { repository.getMembershipRequestsByUId(request.userId) }.exceptionOrNull()
            is MembershipRequestRepositoryException.Unknown
    )
  }

  @Test
  fun getMembershipRequestsByEId_leavesOutAMalformedRequest() = runTest {
    val stored = request.copy(id = request.userId)
    // The rules only check that shiftIds is a list, so a volunteer may store numbers in it.
    val malformed = snapshot(request.copy(id = "other", userId = "other"))
    every { malformed.get("shiftIds") } returns listOf(1)
    every { result.documents } returns listOf(malformed, snapshot(stored))

    assertEquals(listOf(stored), repository.getMembershipRequestsByEId("event"))
  }

  @Test
  fun everyOperation_translatesBackendFailures() = runTest {
    val error = FirebaseFirestoreException("denied", Code.PERMISSION_DENIED)
    every { requests.get() } returns Tasks.forException(error)
    every { query.get() } returns Tasks.forException(error)
    every { ref.get() } returns Tasks.forException(error)
    every { ref.update("status", any<String>()) } returns Tasks.forException(error)
    every { db.runTransaction(any<Transaction.Function<DocumentSnapshot?>>()) } returns
        Tasks.forException(error)
    val operations =
        listOf<suspend () -> Any>(
            { repository.apply("event", request) },
            { repository.accept("event", request.userId) },
            { repository.reject("event", request.userId) },
            { repository.undoRejection("event", request.userId) },
            { repository.withdraw("event", request.userId) },
            { repository.updateShifts("event", request.userId, emptyList(), request.availability) },
            { repository.getMembershipRequest("event", request.userId) ?: Unit },
            { repository.getMembershipRequestsByEId("event") },
            { repository.getMembershipRequestsByUId(request.userId) },
        )
    operations.forEach {
      val failure = runCatching { it() }.exceptionOrNull()
      assertTrue(failure is MembershipRequestRepositoryException.PermissionDenied)
      assertSame(error, failure?.cause)
    }
  }

  @Test
  fun queries_preserveCancellation() = runTest {
    val cancellation = CancellationException("cancelled")
    every { requests.get() } throws cancellation
    every { query.get() } throws cancellation
    assertSame(
        cancellation,
        runCatching { repository.getMembershipRequestsByEId("event") }.exceptionOrNull(),
    )
    assertSame(
        cancellation,
        runCatching { repository.getMembershipRequestsByUId(request.userId) }.exceptionOrNull(),
    )
  }

  @Test
  fun apply_preservesTaskCancellation() = runTest {
    every { db.runTransaction(any<Transaction.Function<DocumentSnapshot?>>()) } returns
        Tasks.forCanceled()
    val thrown = runCatching { repository.apply("event", request) }.exceptionOrNull()
    assertTrue(thrown is CancellationException)
  }

  @Test
  fun apply_withMalformedExistingDocument_reportsUnknown() = runTest {
    val malformed = snapshot(request)
    every { malformed.get(any<String>()) } returns null
    every { transaction.get(ref) } returns malformed
    val thrown = runCatching { repository.apply("event", request) }.exceptionOrNull()
    assertTrue(thrown is MembershipRequestRepositoryException.Unknown)
  }

  @Test
  fun toRepositoryException_translatesFirestoreErrors() = runTest {
    fun map(code: Code) =
        MembershipRequestRepositoryFirestore.toRepositoryException(
            FirebaseFirestoreException("", code)
        )
    assertTrue(map(Code.PERMISSION_DENIED) is MembershipRequestRepositoryException.PermissionDenied)
    assertTrue(map(Code.UNAUTHENTICATED) is MembershipRequestRepositoryException.PermissionDenied)
    assertTrue(map(Code.UNAVAILABLE) is MembershipRequestRepositoryException.Unavailable)
    assertTrue(map(Code.DEADLINE_EXCEEDED) is MembershipRequestRepositoryException.Unavailable)
    assertTrue(map(Code.INTERNAL) is MembershipRequestRepositoryException.Unknown)

    val error = FirebaseFirestoreException("offline", Code.UNAVAILABLE)
    every { db.runTransaction(any<Transaction.Function<DocumentSnapshot?>>()) } returns
        Tasks.forException(error)
    val thrown = runCatching { repository.apply("event", request) }.exceptionOrNull()
    assertTrue(thrown is MembershipRequestRepositoryException.Unavailable)
    assertEquals(error, thrown!!.cause)
  }

  /**
   * Runs [action] with `arrayRemove` of the team returning a value of its own, which it returns:
   * `FieldValue` has no equality, so only that instance tells the removal of this team apart.
   */
  private inline fun leavingTheIndex(action: () -> Unit): FieldValue {
    val removal = FieldValue.arrayRemove(request.teamId)
    mockkStatic(FieldValue::class) {
      every { FieldValue.arrayRemove(request.teamId) } returns removal
      action()
    }
    return removal
  }

  /** The team was taken out of the volunteer's entry in the index of the managers, merged. */
  private fun verifyLeftTheIndex(removal: FieldValue) {
    verify { transaction.set(managerEntry, mapOf("teamIds" to removal), SetOptions.merge()) }
  }

  /** A document whose [field] holds a number, where a notification expects a string. */
  private fun malformedField(field: String): DocumentSnapshot =
      mockk<DocumentSnapshot>().also { every { it.get(field) } returns 1 }

  private fun teamSnapshot(
      exists: Boolean,
      managerId: String? = null,
      memberIds: List<String> = emptyList(),
  ): DocumentSnapshot =
      mockk<DocumentSnapshot>().also {
        every { it.exists() } returns exists
        // leaveTeam and rejoin read it with the typed getter, a notification with a safe cast.
        every { it.getString("managerId") } returns managerId
        every { it.get("managerId") } returns managerId
        every { it.get("memberIds") } returns memberIds
      }

  /**
   * The shift [id], which exists on each of its reads from the server as [existsOnEachRead] says.
   */
  /**
   * The public slot of the shift [id], which tells whether the shift is still open (#474), found on
   * each read as [existsOnEachRead] says. The shift itself is only written, never read.
   */
  private fun publicSlotOf(id: String, existsOnEachRead: List<Boolean>): DocumentReference {
    val publicSlots = mockk<CollectionReference>()
    val slot = mockk<DocumentReference>()
    every { event.collection("publicShifts") } returns publicSlots
    every { publicSlots.document(id) } returns slot
    every { shifts.document(id) } returns mockk<DocumentReference>()
    every { slot.id } returns id
    every { slot.get(Source.SERVER) } returnsMany
        existsOnEachRead.map { exists ->
          Tasks.forResult(mockk<DocumentSnapshot> { every { exists() } returns exists })
        }
    return slot
  }

  /**
   * The volunteer's request, missing when [status] is null, applying to [teamId] with no shifts:
   * the emulator tests cover the shifts.
   */
  private fun statusSnapshot(status: String?, teamId: String? = null): DocumentSnapshot =
      mockk<DocumentSnapshot>().also {
        every { it.getString("status") } returns status
        every { it.getString("teamId") } returns teamId
        every { it.get("shiftIds") } returns null
      }

  private fun snapshot(value: MembershipRequest, eventId: String? = "event"): DocumentSnapshot {
    val snapshot = mockk<DocumentSnapshot>()
    val document = mockk<DocumentReference>()
    val collection = mockk<CollectionReference>()
    val event = eventId?.let { id ->
      mockk<DocumentReference>().also { every { it.id } returns id }
    }
    every { snapshot.reference } returns document
    every { document.parent } returns collection
    every { collection.parent } returns event
    val fields = value.toFirestoreMap()
    every { snapshot.id } returns value.id
    every { snapshot.exists() } returns true
    every { snapshot.get(any<String>()) } answers { fields[firstArg<String>()] }
    every { snapshot.contains(any<String>()) } answers { fields.containsKey(firstArg<String>()) }
    return snapshot
  }

  @Test
  fun updateShifts_withNoAvailability_failsBeforeReachingFirestore() = runTest {
    val failure = runCatching {
      repository.updateShifts("event", request.userId, emptyList(), emptyList())
    }
        .exceptionOrNull()

    assertTrue(
        "expected IllegalArgumentException, but was: $failure",
        failure is IllegalArgumentException,
    )
  }

  private companion object {
    const val SHIFT_ID = "1784448000000"
    const val ORGANIZER = "organizer"
    const val EVENT_TITLE = "Summer Festival"
    const val APPLICANT_NAME = "Alice Martin"
    val NOW: Instant = Instant.parse("2026-07-01T10:00:00Z")
  }
}
