// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.deleteShift
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.publicCard
import com.swent.shifter.firebase.publicSlot
import com.swent.shifter.firebase.setShift
import com.swent.shifter.firebase.setTeam
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.firebase.step
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepositoryFirestore
import com.swent.shifter.model.team.FirestoreTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.user.CURRENT_TERMS_VERSION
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
 * Security rules of an event being deleted (#799), run against the Firestore emulator: once the
 * organizer marks it `deleting`, every write under it is refused, except those its deletion needs,
 * which only the organizer may make. Outside a deletion the rules are those of the other tests.
 */
@RunWith(AndroidJUnit4::class)
class EventDeletionRulesTest {
  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val teams = FirestoreTeamRepository(db, auth)
  private val requests = MembershipRequestRepositoryFirestore(db, auth)

  /** Paths deleted in [cleanUp] through the emulator's admin API, whatever the rules allow. */
  private val paths = mutableSetOf<String>()

  // The event's dates, taken once: a notice must carry exactly these.
  private val eventStart = minutesFromNow(-60)
  private val eventEnd = minutesFromNow(60)

  /** Auth accounts deleted in [cleanUp], so the emulator does not keep them between tests. */
  private val accounts = mutableListOf<Account>()

  private lateinit var organizer: Account
  private lateinit var outsider: Account
  private lateinit var volunteer: Account
  private lateinit var applicant: Account
  private lateinit var eventId: String
  private lateinit var joinCode: String
  private lateinit var teamId: String

  @Before
  fun setUp() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        organizer = account()
        outsider = account()
        volunteer = account()
        applicant = account()
        eventId = event()
        teamId = createTeam()
        join(volunteer)
        apply(applicant)
      }

  @After
  fun cleanUp() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        try {
          step("cleanup") { paths.forEach { FirestoreEmulatorAdmin.deleteDocument(it) } }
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
  fun update_whileTheEventIsBeingDeleted_isRefused() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()

        assertDenied { eventRef().update("title", "Renamed").await() }
        // Nor is the deletion undone.
        assertDenied { eventRef().update(DELETING, false).await() }
      }

  @Test
  fun mark_whileTheEventIsBeingDeleted_isAllowedAgain() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()

        // As a deletion tried again does.
        markAsBeingDeleted()
      }

  @Test
  fun create_alreadyBeingDeleted_isRefused() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)
        val event = db.collection(EVENTS).document()
        paths += event.path

        assertDenied { event.set(mapOf("organizerId" to organizer.uid, DELETING to true)).await() }
      }

  @Test
  fun update_withADeletingThatIsNotABoolean_isRefused() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)

        assertDenied { eventRef().update(DELETING, "yes").await() }
      }

  @Test
  fun delete_ofAnEventNotMarked_isRefusedEvenToTheOrganizer() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)

        assertDenied { eventRef().delete().await() }
      }

  @Test
  fun delete_whileTheEventIsBeingDeleted_isAllowedToTheOrganizerOnly() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()

        signIn(outsider)
        assertDenied { eventRef().delete().await() }
        signIn(organizer)
        eventRef().delete().await()
        assertFalse(FirestoreEmulatorAdmin.documentExists(eventRef().path))
        // Again, as a deletion tried again after its last commit does.
        eventRef().delete().await()
      }

  @Test
  fun apply_whileTheEventIsBeingDeleted_isRefused() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()

        assertDenied { apply(outsider) }
      }

  @Test
  fun updateShifts_whileTheEventIsBeingDeleted_isRefused() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()

        signIn(applicant)
        assertDenied {
          requests.updateShifts(eventId, applicant.uid, emptyList(), listOf(AVAILABILITY))
        }
      }

  @Test
  fun withdraw_whileTheEventIsBeingDeleted_isRefused() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()

        signIn(volunteer)
        assertDenied { requests.withdraw(eventId, volunteer.uid) }
        signIn(applicant)
        assertDenied { requests.withdraw(eventId, applicant.uid) }
      }

  @Test
  fun decision_whileTheEventIsBeingDeleted_isRefused() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()

        // The applicant is neither a participant nor a member, so rejecting them writes the
        // request alone, which only the deletion refuses.
        assertDenied { requestRef(applicant).update(STATUS, "REJECTED").await() }
      }

  @Test
  fun move_whileTheEventIsBeingDeleted_isRefused() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        // The volunteer already in the other team and out of theirs, so moving them writes the
        // request alone, which only the deletion refuses.
        val otherTeamId = createTeam()
        step("change teams") {
          teamRef().update(MEMBER_IDS, FieldValue.arrayRemove(volunteer.uid)).await()
          eventRef()
              .collection(TEAMS)
              .document(otherTeamId)
              .update(MEMBER_IDS, FieldValue.arrayUnion(volunteer.uid))
              .await()
        }
        markAsBeingDeleted()

        assertDenied { requestRef(volunteer).update(TEAM_ID, otherTeamId).await() }
      }

  @Test
  fun request_whileTheEventIsBeingDeleted_isDeletedByTheOrganizerWhateverItsStatus() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val rejected = account()
        apply(rejected)
        signIn(organizer)
        step("reject") { requests.reject(eventId, rejected.uid) }
        markAsBeingDeleted()

        val all = listOf(volunteer, applicant, rejected).map { requestRef(it) }
        signIn(outsider)
        all.forEach { assertDenied { it.delete().await() } }
        signIn(organizer)
        all.forEach { it.delete().await() }
        all.forEach { assertFalse(FirestoreEmulatorAdmin.documentExists(it.path)) }
      }

  /**
   * Ten pending requests to as many teams gone go in one batch, as the deletion of #800 deletes
   * them. The production rules may read the team of each one, besides the event, and a batch may
   * read at most 20 documents, hence 10 at a time. The emulator does not show it: it accepts 21 in
   * one batch too, so no test here can pin that limit.
   */
  @Test
  fun pendingRequests_toTeamsGone_goTenPerBatch() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val stranded =
            (1..10).map { i ->
              eventRef().collection(REQUESTS).document("stranded-$i").also { paths += it.path }
            }
        FirestoreEmulatorAdmin.createDocuments(
            stranded
                .mapIndexed { i, request ->
                  request.path to mapOf(TEAM_ID to "team-gone-$i", STATUS to "PENDING")
                }
                .toMap()
        )
        markAsBeingDeleted()

        db.batch().apply { stranded.forEach { delete(it) } }.commit().await()

        stranded.forEach { assertFalse(FirestoreEmulatorAdmin.documentExists(it.path)) }
      }

  @Test
  fun notice_whileTheEventIsBeingDeleted_isLeftByTheOrganizerToAnyoneWithARequest() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()

        listOf(volunteer, applicant).forEach { noticeRef(it).set(notice()).await() }
        // As a deletion tried again does: the notice is there already.
        noticeRef(volunteer).set(notice()).await()

        listOf(volunteer, applicant).forEach {
          assertTrue(FirestoreEmulatorAdmin.documentExists(noticeRef(it).path))
        }
      }

  @Test
  fun notice_beforeTheEventIsBeingDeleted_isRefused() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)

        assertDenied { noticeRef(volunteer).set(notice()).await() }
      }

  @Test
  fun notice_leftByAnyoneButTheOrganizer_isRefused() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()

        // Not by the member either, for themself.
        listOf(outsider, volunteer).forEach {
          signIn(it)
          assertDenied { noticeRef(volunteer).set(notice()).await() }
        }
      }

  @Test
  fun notice_forSomeoneWithoutARequest_isRefused() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()

        assertDenied { noticeRef(outsider).set(notice()).await() }
      }

  @Test
  fun notice_withAnotherShape_isRefused() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()
        val ref = noticeRef(volunteer)

        assertDenied { ref.set(notice() + ("extra" to "x")).await() }
        assertDenied { ref.set(notice() - "endAt").await() }
        assertDenied { ref.set(notice() + ("title" to 1)).await() }
        // The title is the event's: the organizer writes nothing else in someone's space.
        assertDenied { ref.set(notice() + ("title" to "Win a prize")).await() }
        assertDenied { ref.set(notice() + ("startAt" to "soon")).await() }
        // The dates too: the end decides when the notice stops showing.
        assertDenied { ref.set(notice() + ("startAt" to minutesFromNow(-120))).await() }
        assertDenied { ref.set(notice() + ("endAt" to minutesFromNow(60 * 24 * 365))).await() }
      }

  @Test
  fun notice_isReadAndDeletedByItsUserOnly() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()
        noticeRef(volunteer).set(notice()).await()

        signIn(outsider)
        assertDenied { noticeRef(volunteer).get().await() }
        assertDenied { noticeRef(volunteer).delete().await() }
        signIn(volunteer)
        assertTrue(noticeRef(volunteer).get().await().exists())
        // The user never changes it.
        assertDenied { noticeRef(volunteer).update("title", "Mine").await() }
        noticeRef(volunteer).delete().await()
        assertFalse(FirestoreEmulatorAdmin.documentExists(noticeRef(volunteer).path))
      }

  @Test
  fun team_whileTheEventIsBeingDeleted_isNeitherCreatedNorChanged() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()

        assertDenied { createTeam() }
        assertDenied { teamRef().update("name", "Renamed").await() }
        // Not even along with the mark.
        assertDenied { teamRef().update(mapOf(DELETING to true, "name" to "Renamed")).await() }
      }

  @Test
  fun team_whileTheEventIsBeingDeleted_isMarkedAsBeingDeletedByTheOrganizer() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()

        signIn(outsider)
        assertDenied { teamRef().update(DELETING, true).await() }
        signIn(organizer)
        teamRef().update(DELETING, true).await()
        // Again, as a deletion tried again does.
        teamRef().update(DELETING, true).await()
        // But never unmarked.
        assertDenied { teamRef().update(DELETING, false).await() }
      }

  /**
   * A team written before the current rules, which they refuse, is still marked once the event is
   * being deleted (#800): nothing else of it changes, and refusing it would keep the event closed.
   */
  @Test
  fun team_refusedByTheCurrentRules_isStillMarkedWhileTheEventIsBeingDeleted() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val legacy = eventRef().collection(TEAMS).document("team-legacy")
        paths += legacy.path
        // A key outside TeamSchema, and its manager among its members.
        FirestoreEmulatorAdmin.createDocument(
            legacy.path,
            mapOf(
                "name" to "Legacy",
                "legacyField" to true,
                "managerId" to volunteer.uid,
                MEMBER_IDS to listOf(volunteer.uid),
            ),
        )
        signIn(organizer)
        assertDenied { legacy.update(DELETING, true).await() }

        markAsBeingDeleted()

        legacy.update(DELETING, true).await()
        // Nothing else, though.
        assertDenied { legacy.update("name", "Renamed").await() }
      }

  @Test
  fun leaveTeam_whileTheEventIsBeingDeleted_isRefused() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()
        // Without their request, as once the deletion took it: leaving the team alone would then
        // be a withdrawal.
        requestRef(volunteer).delete().await()

        signIn(volunteer)
        assertDenied { teamRef().update(MEMBER_IDS, FieldValue.arrayRemove(volunteer.uid)).await() }
      }

  @Test
  fun position_whileTheEventIsBeingDeleted_isRefusedButItsOwnerStillDeletesIt() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        shareLocation(volunteer)
        val position = teamRef().collection(LIVE_LOCATIONS).document(volunteer.uid)
        paths += position.path
        step("share") { position.set(location()).await() }
        markAsBeingDeleted()

        signIn(volunteer)
        assertDenied { position.set(location()).await() }
        position.delete().await()
      }

  @Test
  fun teamMessage_whileTheEventIsBeingDeleted_isRefused() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()

        signIn(volunteer)
        assertDenied {
          teamRef().collection(MESSAGES).document().set(messageFrom(volunteer)).await()
        }
      }

  @Test
  fun managerIndex_whileTheEventIsBeingDeleted_onlyLosesTheTeamsTheOrganizerDeletes() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)
        paths += managerEntry(volunteer).path
        step("appoint") { teams.setManager(eventId, teamId, volunteer.uid) }
        // Led by the volunteer but not indexed yet, so indexing it would be a valid change.
        val otherTeam = eventRef().collection(TEAMS).document()
        paths += listOf(otherTeam.path, otherTeam.publicCard().path)
        step("write other team") {
          otherTeam.setTeam(mapOf("name" to "Gate", "managerId" to volunteer.uid))
        }
        markAsBeingDeleted()

        assertDenied {
          managerEntry(volunteer)
              .set(mapOf(TEAM_IDS to FieldValue.arrayUnion(otherTeam.id)), SetOptions.merge())
              .await()
        }
        // The team and its index entry go together, as the deletion of a team does.
        db.batch()
            .delete(teamRef())
            .delete(teamRef().publicCard())
            .set(
                managerEntry(volunteer),
                mapOf(TEAM_IDS to FieldValue.arrayRemove(teamId)),
                SetOptions.merge(),
            )
            .commit()
            .await()
      }

  @Test
  fun managerIndex_whileTheEventIsBeingDeleted_isNotLeftByTheManager() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        // An entry listing a team that no longer exists, which leaving would be a valid change.
        paths += managerEntry(volunteer).path
        FirestoreEmulatorAdmin.createDocument(
            managerEntry(volunteer).path,
            mapOf(TEAM_IDS to listOf("gone")),
        )
        markAsBeingDeleted()

        signIn(volunteer)
        assertDenied {
          managerEntry(volunteer)
              .set(mapOf(TEAM_IDS to FieldValue.arrayRemove("gone")), SetOptions.merge())
              .await()
        }
      }

  @Test
  fun generalMessage_whileTheEventIsBeingDeleted_isNotSentAndIsDeletedByTheOrganizerOnly() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val channel = eventRef().collection(CHANNELS).document(GENERAL).collection(MESSAGES)
        signIn(volunteer)
        val sent = channel.document()
        paths += sent.path
        step("send") { sent.set(messageFrom(volunteer)).await() }
        markAsBeingDeleted()

        signIn(volunteer)
        assertDenied { channel.document().set(messageFrom(volunteer)).await() }
        assertDenied { sent.delete().await() }
        signIn(organizer)
        sent.delete().await()
        assertFalse(FirestoreEmulatorAdmin.documentExists(sent.path))
      }

  @Test
  fun adminMessage_whileTheEventIsBeingDeleted_isNotSentAndIsDeletedByTheOrganizerOnly() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val channel = eventRef().collection(CHANNELS).document(ADMIN).collection(MESSAGES)
        signIn(organizer)
        val sent = channel.document()
        paths += sent.path
        step("send") { sent.set(messageFrom(organizer)).await() }
        markAsBeingDeleted()

        assertDenied { channel.document().set(messageFrom(organizer)).await() }
        signIn(outsider)
        assertDenied { sent.delete().await() }
        signIn(organizer)
        sent.delete().await()
        assertFalse(FirestoreEmulatorAdmin.documentExists(sent.path))
      }

  @Test
  fun shift_whileTheEventIsBeingDeleted_isNotOpened() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        markAsBeingDeleted()

        assertDenied { openShift() }
      }

  @Test
  fun shift_whileTheEventIsBeingDeleted_isOnlyEmptiedAndClosedByTheOrganizer() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val shift = openShift()
        apply(outsider, shiftIds = listOf(shift.id))
        markAsBeingDeleted()

        shift.update(VOLUNTEER_IDS, FieldValue.arrayRemove(outsider.uid)).await()
        // Still listed by their request, so joining it again would be their own choice.
        signIn(outsider)
        assertDenied { shift.update(VOLUNTEER_IDS, FieldValue.arrayUnion(outsider.uid)).await() }
        signIn(organizer)
        // Alone, it would leave its public slot (#474).
        assertDenied { shift.delete().await() }
        shift.deleteShift()
        assertFalse(FirestoreEmulatorAdmin.documentExists(shift.path))
        assertFalse(FirestoreEmulatorAdmin.documentExists(shift.publicSlot().path))
      }

  @Test
  fun mission_whileTheEventIsBeingDeleted_isNeitherAddedNorChanged() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val mission = mission(teamId = null)
        markAsBeingDeleted()

        assertDenied { mission(teamId = null) }
        assertDenied { mission.update("title", "Renamed").await() }
      }

  @Test
  fun mission_whileTheEventIsBeingDeleted_isDeletedWithItsCheckInsByTheOrganizerOnly() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)
        paths += managerEntry(volunteer).path
        step("appoint") { teams.setManager(eventId, teamId, volunteer.uid) }
        val ofTheTeam = mission(teamId = teamId)
        val general = mission(teamId = null)
        val checkIn = general.collection(CHECK_INS).document(volunteer.uid)
        paths += checkIn.path
        step("check in") { checkIn.set(checkInOf(volunteer, by = organizer)).await() }
        markAsBeingDeleted()

        signIn(volunteer)
        assertDenied { ofTheTeam.delete().await() }
        signIn(organizer)
        db.batch().delete(checkIn).delete(general).commit().await()
        assertFalse(FirestoreEmulatorAdmin.documentExists(checkIn.path))
      }

  @Test
  fun checkIn_whileTheEventIsBeingDeleted_isRefused() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val checkIn = mission(teamId = null).collection(CHECK_INS).document(volunteer.uid)
        paths += checkIn.path
        markAsBeingDeleted()

        assertDenied { checkIn.set(checkInOf(volunteer, by = organizer)).await() }
        signIn(volunteer)
        assertDenied { checkIn.set(checkInOf(volunteer, by = volunteer)).await() }
      }

  @Test
  fun participants_whileTheEventIsBeingDeleted_areDeletedByTheOrganizerOnly() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val participants = db.collection(PARTICIPANTS).document(eventId)
        markAsBeingDeleted()
        // Without their request, as once the deletion took it: leaving the participants alone
        // would then be a withdrawal.
        requestRef(volunteer).delete().await()

        signIn(volunteer)
        assertDenied {
          participants.update(PARTICIPANT_IDS, FieldValue.arrayRemove(volunteer.uid)).await()
        }
        assertDenied { participants.delete().await() }
        signIn(organizer)
        participants.delete().await()
        assertFalse(FirestoreEmulatorAdmin.documentExists(participants.path))
      }

  @Test
  fun joinCode_whileTheEventIsBeingDeleted_isDeletedByTheOrganizerAndNotWrittenAgain() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val code = db.collection(JOIN_CODES).document(joinCode)
        signIn(organizer)
        step("reserve the code") { code.set(mapOf("eventId" to eventId)).await() }
        markAsBeingDeleted()

        signIn(outsider)
        assertDenied { code.delete().await() }
        signIn(organizer)
        code.delete().await()
        // Again, as a deletion tried again does.
        code.delete().await()
        assertDenied { code.set(mapOf("eventId" to eventId)).await() }
      }

  @Test
  fun deleteTeam_whileTheEventIsBeingDeleted_leavesNothingOfTheTeam() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        // The team holds one of everything its deletion writes to.
        val manager = account()
        join(manager)
        signIn(organizer)
        paths += managerEntry(manager).path
        step("appoint") { teams.setManager(eventId, teamId, manager.uid) }
        val mission = mission(teamId = teamId)
        val checkIn = mission.collection(CHECK_INS).document(volunteer.uid)
        paths += checkIn.path
        step("check in") { checkIn.set(checkInOf(volunteer, by = organizer)).await() }
        signIn(volunteer)
        val message = teamRef().collection(MESSAGES).document()
        paths += message.path
        step("send") { message.set(messageFrom(volunteer)).await() }
        shareLocation(volunteer)
        val position = teamRef().collection(LIVE_LOCATIONS).document(volunteer.uid)
        paths += position.path
        step("share") { position.set(location()).await() }
        val shift = openShift()
        apply(outsider, shiftIds = listOf(shift.id))
        markAsBeingDeleted()

        teams.deleteTeam(eventId, teamId)

        val gone =
            listOf(teamRef(), mission, checkIn, message, position) +
                listOf(outsider, applicant).map { requestRef(it) }
        for (document in gone) {
          assertFalse(
              "${document.path} is left",
              FirestoreEmulatorAdmin.documentExists(document.path),
          )
        }
        assertEquals(emptyList<String>(), shift.get().await().get(VOLUNTEER_IDS))
        assertEquals(emptyList<String>(), managerEntry(manager).get().await().get(TEAM_IDS))
      }

  /**
   * Creates an event of [organizer], running from an hour ago to an hour from now, with a join code
   * of its own that is not reserved yet.
   */
  private suspend fun event(): String {
    signIn(organizer)
    val ref = db.collection(EVENTS).document()
    joinCode = UUID.randomUUID().toString()
    paths += ref.path
    paths += db.collection(PARTICIPANTS).document(ref.id).path
    paths += db.collection(JOIN_CODES).document(joinCode).path
    step("write event") {
      ref.set(
              mapOf(
                  "organizerId" to organizer.uid,
                  "title" to "Summer fair",
                  "startAt" to eventStart,
                  "endAt" to eventEnd,
                  "joinCode" to joinCode,
              )
          )
          .await()
    }
    return ref.id
  }

  /** The organizer starts deleting the event, as the deletion of #800 does first. */
  private suspend fun markAsBeingDeleted() {
    signIn(organizer)
    step("mark as being deleted") { eventRef().update(DELETING, true).await() }
  }

  /** Creates a team of the event without members, as the organizer, and returns its id. */
  private suspend fun createTeam(): String {
    signIn(organizer)
    val team =
        step("create team") {
              teams.createTeam(
                  Team(
                      eventId = eventId,
                      name = "Bar",
                      description = "Serves the drinks",
                      icon = "wine",
                      createdAt = Instant.EPOCH,
                  )
              )
            }
            .value
    val ref = eventRef().collection(TEAMS).document(team.id)
    paths += listOf(ref.path, ref.publicCard().path)
    return team.id
  }

  /**
   * Opens a two-hour slot, as the organizer, starting on the quarter of an hour after the next one:
   * 15 to 30 minutes from now, so a volunteer may still join it for the whole test, and while the
   * event runs.
   */
  private suspend fun openShift(): DocumentReference {
    signIn(organizer)
    val startSeconds = (Instant.now().epochSecond / QUARTER_SECONDS + 2) * QUARTER_SECONDS
    val shift = eventRef().collection(SHIFTS).document((startSeconds * 1000).toString())
    paths += listOf(shift.path, shift.publicSlot().path)
    step("open shift") {
      shift.setShift(
          mapOf(
              VOLUNTEER_IDS to emptyList<String>(),
              "startAt" to Timestamp(startSeconds, 0),
              "endAt" to Timestamp(startSeconds + 2 * 3600, 0),
              "createdAt" to FieldValue.serverTimestamp(),
          )
      )
    }
    return shift
  }

  /**
   * Creates a mission of [teamId], or of no team when null, as the organizer, with the volunteer
   * assigned so they may be checked in.
   */
  private suspend fun mission(teamId: String?): DocumentReference {
    signIn(organizer)
    val mission = eventRef().collection(MISSIONS).document()
    paths += mission.path
    step("write mission") {
      mission
          .set(
              mapOf(
                  TEAM_ID to teamId,
                  "volunteersNeeded" to 1,
                  "assigneeIds" to listOf(volunteer.uid),
                  "completed" to false,
              )
          )
          .await()
    }
    return mission
  }

  /** The check-in of [user], recorded by [by]: by themself, or by the organizer as a manager. */
  private fun checkInOf(user: Account, by: Account): Map<String, Any> =
      mapOf(
          "userId" to user.uid,
          "method" to if (by == user) "SELF" else "MANAGER",
          "checkedInAt" to FieldValue.serverTimestamp(),
          "checkedInBy" to by.uid,
      )

  /** [user] applies to the team with [shiftIds], the way the app does it, and stays pending. */
  private suspend fun apply(user: Account, shiftIds: List<String> = emptyList()) {
    signIn(user)
    paths += requestRef(user).path
    step("apply") {
      requests.apply(
          eventId,
          MembershipRequest(
              userId = user.uid,
              teamId = teamId,
              availability = listOf(AVAILABILITY),
              shiftIds = shiftIds,
              createdAt = Instant.EPOCH,
          ),
      )
    }
  }

  /** [user] applies to the team and is accepted, the way the app does it. */
  private suspend fun join(user: Account) {
    apply(user)
    signIn(organizer)
    step("accept") { requests.accept(eventId, user.uid) }
  }

  /**
   * Gives [user] a profile that shares their location, turned on after it is created, as the app's
   * opt-in does: the rules only let a profile start with the consent off.
   */
  private suspend fun shareLocation(user: Account) {
    signIn(user)
    val profile = db.collection(USERS).document(user.uid)
    paths += profile.path
    step("share location") {
      profile
          .set(
              mapOf(
                  "displayName" to "Volunteer",
                  "email" to "${user.uid}@example.test",
                  LOCATION_SHARING_ENABLED to false,
                  "createdAt" to FieldValue.serverTimestamp(),
                  "acceptedTermsVersion" to CURRENT_TERMS_VERSION,
                  "termsAcceptedAt" to FieldValue.serverTimestamp(),
              )
          )
          .await()
      profile.update(LOCATION_SHARING_ENABLED, true).await()
    }
  }

  private fun eventRef(): DocumentReference = db.collection(EVENTS).document(eventId)

  private fun teamRef(): DocumentReference = eventRef().collection(TEAMS).document(teamId)

  private fun managerEntry(user: Account): DocumentReference =
      eventRef().collection(MANAGERS).document(user.uid)

  private fun requestRef(user: Account): DocumentReference =
      eventRef().collection(REQUESTS).document(user.uid)

  private fun noticeRef(user: Account): DocumentReference =
      db.collection(USERS).document(user.uid).collection(DELETED_EVENTS).document(eventId).also {
        paths += it.path
      }

  private fun notice(): Map<String, Any> =
      mapOf(
          "title" to "Summer fair",
          "startAt" to eventStart,
          "endAt" to eventEnd,
      )

  private fun minutesFromNow(minutes: Long) = Timestamp(Instant.now().epochSecond + minutes * 60, 0)

  private fun location(): Map<String, Any> =
      mapOf(
          "position" to mapOf("latitude" to GENEVA_LATITUDE, "longitude" to GENEVA_LONGITUDE),
          "measuredAt" to minutesFromNow(0),
      )

  private fun messageFrom(sender: Account): Map<String, Any> =
      mapOf(
          "senderId" to sender.uid,
          "text" to "Hello",
          "sentAt" to FieldValue.serverTimestamp(),
      )

  /**
   * Asserts that [block] fails on a refusal of the rules, thrown by the SDK itself or wrapped by a
   * repository.
   */
  private suspend fun assertDenied(block: suspend () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()
    assertTrue(
        "Expected permission denial, got $failure",
        generateSequence(failure) { it.cause }
            .any {
              it is FirebaseFirestoreException &&
                  it.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
            },
    )
  }

  /** A new account, signed in. */
  private suspend fun account(): Account {
    val email = "event-deletion-${UUID.randomUUID()}@example.test"
    val password = "test-password-123"
    val user =
        checkNotNull(
            auth
                .signInForFirestore { auth.createUserWithEmailAndPassword(email, password).await() }
                .user
        )
    return Account(user.uid, EmailAuthProvider.getCredential(email, password)).also {
      accounts += it
    }
  }

  private suspend fun signIn(user: Account) {
    auth.signInForFirestore { auth.signInWithCredential(user.credential).await() }
  }

  private data class Account(val uid: String, val credential: AuthCredential)

  private companion object {
    /** Room for a class whose every test signs a handful of accounts in and out. */
    const val TEST_TIMEOUT_MILLIS = 60_000L
    const val EVENTS = "events"
    const val TEAMS = "teams"
    const val REQUESTS = "membershipRequests"
    const val STATUS = "status"
    const val TEAM_ID = "teamId"
    const val MEMBER_IDS = "memberIds"
    const val PARTICIPANTS = "eventParticipants"
    const val PARTICIPANT_IDS = "participantIds"
    const val JOIN_CODES = "joinCodes"
    const val MANAGERS = "managers"
    const val TEAM_IDS = "teamIds"
    const val LIVE_LOCATIONS = "liveLocations"
    const val MESSAGES = "messages"
    const val MISSIONS = "missions"
    const val CHECK_INS = "checkIns"
    const val SHIFTS = "shifts"
    const val VOLUNTEER_IDS = "volunteerIds"
    const val QUARTER_SECONDS = 15 * 60L
    const val CHANNELS = "channels"
    const val GENERAL = "general"
    const val ADMIN = "admin"
    const val USERS = "users"
    const val LOCATION_SHARING_ENABLED = "locationSharingEnabled"
    const val DELETING = "deleting"
    const val DELETED_EVENTS = "deletedEvents"
    const val GENEVA_LATITUDE = 46.2044
    const val GENEVA_LONGITUDE = 6.1432
    val AVAILABILITY = AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(60))
  }
}
