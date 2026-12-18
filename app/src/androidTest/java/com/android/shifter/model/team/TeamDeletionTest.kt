// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.team

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.WriteBatch
import com.swent.shifter.firebase.Account
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.assertDenied
import com.swent.shifter.firebase.createTestAccount
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.publicCard
import com.swent.shifter.firebase.publicSlot
import com.swent.shifter.firebase.signIn
import com.swent.shifter.firebase.step
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepositoryFirestore
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.membership.toFirestoreMap
import com.swent.shifter.model.shift.ShiftSchema
import com.swent.shifter.model.user.CURRENT_TERMS_VERSION
import java.time.Instant
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [FirestoreTeamRepository.deleteTeam] against the emulators and the real `firestore.rules` (#398):
 * nothing of the team is left, its members stay participants, its pending applications stay without
 * a team (#581), an interrupted deletion is completed by trying again, and only the organizer may
 * delete a team.
 *
 * The data is built through the real flows where the rules depend on it (applying, accepting), and
 * with the raw SDK elsewhere. What is left is checked through [FirestoreEmulatorAdmin], since
 * nobody may read the messages of a team that is gone.
 */
@RunWith(AndroidJUnit4::class)
class TeamDeletionTest {
  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val teams = FirestoreTeamRepository(db, auth)
  private val requests = MembershipRequestRepositoryFirestore(db, auth)
  private val paths = mutableSetOf<String>()
  private val accounts = mutableListOf<Account>()
  private lateinit var organizer: Account
  private lateinit var manager: Account
  private lateinit var volunteer: Account
  private lateinit var teammate: Account
  private lateinit var applicant: Account
  private lateinit var eventId: String

  @Before
  fun setUp() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        organizer = account()
        manager = account()
        volunteer = account()
        teammate = account()
        applicant = account()
        eventId = event()
        // Appointed among the accepted members, as in the app, so they are a participant: the
        // admin channel requires it.
        join(manager)
        signIn(organizer)
        step("appoint") { teams.setManager(eventId, TEAM_ID, manager.uid) }
        join(volunteer)
        join(teammate)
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
  fun deleteTeam_leavesNothingOfTheTeamBehind() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val team = fillTeam(TEAM_ID)

        signIn(organizer)
        // The applicant's, the one pending application.
        assertEquals(1, teams.deleteTeam(eventId, TEAM_ID))

        team.forEach { assertGone(it) }
        assertKeptWithoutTeam(applicant)
        // The manager no longer manages it, from the same commit on.
        assertEquals(emptyList<String>(), managedTeams())
      }

  @Test
  fun deleteTeam_leavesTheOtherTeamsAndTheEventAlone() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        // Led by the same manager, so their entry lists both teams.
        signIn(organizer)
        createTeam(OTHER_TEAM_ID)
        val otherMember = account()
        join(otherMember, OTHER_TEAM_ID)
        val other = fillTeam(OTHER_TEAM_ID, otherMember)
        val general = mission(MISSION_ID + "-general", teamId = null, assignee = volunteer)
        val event = db.collection(EVENTS).document(eventId)

        teams.deleteTeam(eventId, TEAM_ID)

        (other + general + event).forEach { assertTrue("$it must stay", exists(it)) }
        assertEquals(listOf(OTHER_TEAM_ID), managedTeams())
        assertEquals(
            setOf(manager.uid, volunteer.uid, teammate.uid, otherMember.uid),
            participants(),
        )
      }

  @Test
  fun deleteTeam_keepsItsMembersAsParticipantsWhoCanStillWithdraw() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)
        teams.deleteTeam(eventId, TEAM_ID)

        // Still participants, with their accepted request, without a team.
        assertEquals(setOf(manager.uid, volunteer.uid, teammate.uid), participants())
        signIn(volunteer)
        assertEquals(
            MembershipRequestStatus.ACCEPTED,
            requests.getMembershipRequest(eventId, volunteer.uid)?.status,
        )

        requests.withdraw(eventId, volunteer.uid)

        assertEquals(setOf(manager.uid, teammate.uid), participants())
      }

  /**
   * Interrupted after the team was marked and its mission deleted, as a killed app would leave it:
   * trying again deletes the rest.
   */
  @Test
  fun deleteTeam_interruptedHalfway_isCompletedByTryingAgain() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val team = fillTeam(TEAM_ID)
        signIn(organizer)
        teamRef(TEAM_ID).update(TeamSchema.DELETING, true).await()
        val mission = missionRef(TEAM_ID)
        db.batch()
            .delete(mission.collection(CHECK_INS).document(volunteer.uid))
            .delete(mission)
            .commit()
            .await()

        assertEquals(1, teams.deleteTeam(eventId, TEAM_ID))
        // Once more, as a retry whose first attempt had in fact gone through: nothing to do, and
        // nothing more kept to tell.
        assertEquals(0, teams.deleteTeam(eventId, TEAM_ID))

        team.forEach { assertGone(it) }
        assertEquals(emptyList<String>(), managedTeams())
      }

  /** The one team the app cannot show is the one the organizer most needs to remove. */
  @Test
  fun deleteTeam_ofATeamMalformedElsewhere_stillDeletesIt() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val malformed = teamRef("team-malformed")
        paths += malformed.path
        // No name, description, icon nor createdAt: only what the deletion reads.
        FirestoreEmulatorAdmin.createDocument(
            malformed.path,
            mapOf("memberIds" to listOf(volunteer.uid)),
        )

        signIn(organizer)
        teams.deleteTeam(eventId, malformed.id)

        assertGone(malformed)
      }

  /** Interrupted right after its first write, the most likely place: nothing else is gone yet. */
  @Test
  fun deleteTeam_interruptedAfterTheMark_isCompletedByTryingAgain() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val team = fillTeam(TEAM_ID)
        signIn(organizer)
        teamRef(TEAM_ID).update(TeamSchema.DELETING, true).await()

        teams.deleteTeam(eventId, TEAM_ID)

        team.forEach { assertGone(it) }
        assertKeptWithoutTeam(applicant)
        assertEquals(emptyList<String>(), managedTeams())
      }

  /**
   * An application withdrawn after the deletion read it makes the last batch fail, as it updates a
   * request that is gone; trying again reads the applications anew and completes the deletion.
   */
  @Test
  fun deleteTeam_afterAnApplicationIsWithdrawnMidway_isCompletedByTryingAgain() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val team = fillTeam(TEAM_ID)
        signIn(organizer)
        teamRef(TEAM_ID).update(TeamSchema.DELETING, true).await()
        signIn(applicant)
        step("withdraw") { requests.withdraw(eventId, applicant.uid) }

        signIn(organizer)
        assertDenied {
          deleteTeamWith { it.update(requestRef(applicant), TEAM, FieldValue.delete()) }
        }
        assertTrue(exists(teamRef(TEAM_ID)))
        // The withdrawn application is no longer pending: none kept.
        assertEquals(0, teams.deleteTeam(eventId, TEAM_ID))

        team.forEach { assertGone(it) }
        assertGone(requestRef(applicant))
        assertEquals(emptyList<String>(), managedTeams())
      }

  @Test
  fun deleteTeam_byAnyoneButTheOrganizer_deletesNothing() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val team = fillTeam(TEAM_ID)

        for (user in listOf(manager, volunteer)) {
          signIn(user)
          val failure = runCatching { teams.deleteTeam(eventId, TEAM_ID) }.exceptionOrNull()
          assertTrue(
              "Expected PermissionDenied, got $failure",
              failure is TeamRepositoryException.PermissionDenied,
          )
        }

        team.forEach { assertTrue("$it must stay", exists(it)) }
        assertTrue(exists(requestRef(applicant)))
      }

  /**
   * #581: the pending applications stay, without a team, with the shifts they chose, and the
   * organizer can then accept them: the volunteer joins the event in no team.
   */
  @Test
  fun deleteTeam_keepsItsApplicationsPendingWithoutATeam_inTheirShifts() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val chooser = account()
        val shift = db.document("events/$eventId/${ShiftSchema.COLLECTION}/$SHIFT_ID")
        paths += listOf(shift.path, shift.publicSlot().path)
        val startAt = Instant.ofEpochMilli(SHIFT_ID.toLong())
        val slot =
            mapOf(ShiftSchema.START_AT to startAt, ShiftSchema.END_AT to startAt.plusSeconds(7200))
        step("open shift") {
          FirestoreEmulatorAdmin.createDocument(
              shift.path,
              slot +
                  mapOf(
                      ShiftSchema.VOLUNTEER_IDS to listOf(volunteer.uid),
                      ShiftSchema.CREATED_AT to Instant.EPOCH,
                  ),
          )
          // Its public slot (#474), which tells the applications the shift is open.
          FirestoreEmulatorAdmin.createDocument(shift.publicSlot().path, slot)
        }
        apply(chooser, shiftIds = listOf(SHIFT_ID))

        signIn(organizer)
        teams.deleteTeam(eventId, TEAM_ID)

        val kept = assertKeptWithoutTeam(chooser)
        assertEquals(listOf(SHIFT_ID), kept.get("shiftIds"))
        assertEquals(
            listOf(volunteer.uid, chooser.uid),
            shift.get(Source.SERVER).await().get(ShiftSchema.VOLUNTEER_IDS),
        )
        step("accept") { requests.accept(eventId, chooser.uid) }
        assertEquals(
            MembershipRequestStatus.ACCEPTED.name,
            requestRef(chooser).get(Source.SERVER).await().getString("status"),
        )
        assertTrue(chooser.uid in participants())
      }

  /** A pending application no longer goes with its team: it is kept, never deleted. */
  @Test
  fun pendingApplication_cannotBeDeletedWithItsTeam() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)

        assertDenied {
          db.batch()
              .delete(teamRef(TEAM_ID))
              .delete(teamRef(TEAM_ID).publicCard())
              .delete(requestRef(applicant))
              .commit()
              .await()
        }
      }

  /** An application loses its team only in the commit that deletes that team. */
  @Test
  fun pendingApplication_cannotLoseItsTeamWhileItExists() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)

        assertDenied { requestRef(applicant).update(TEAM, FieldValue.delete()).await() }
      }

  /**
   * In the commit that deletes the team, the organizer takes only the team out of a pending
   * application: nothing else rides along, the application names no other team instead, and the
   * field is removed rather than set to null. The last batch, which does only that, goes through.
   */
  @Test
  fun pendingApplication_losesOnlyItsTeam_withIt() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)
        teamRef(TEAM_ID).update(TeamSchema.DELETING, true).await()

        assertDenied {
          deleteTeamWith {
            it.update(
                requestRef(applicant),
                mapOf(TEAM to FieldValue.delete(), "shiftIds" to listOf(SHIFT_ID)),
            )
          }
        }
        assertDenied { deleteTeamWith { it.update(requestRef(applicant), TEAM, OTHER_TEAM_ID) } }
        // Removed, never null: no request of no team holds the field.
        assertDenied { deleteTeamWith { it.update(requestRef(applicant), TEAM, null) } }
        deleteTeamWith { it.update(requestRef(applicant), TEAM, FieldValue.delete()) }

        assertGone(teamRef(TEAM_ID))
        assertKeptWithoutTeam(applicant)
      }

  /** An accepted request names the team its volunteer is a member of: it is not taken away. */
  @Test
  fun acceptedRequest_cannotLoseItsTeamWithIt() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)

        assertDenied {
          deleteTeamWith { it.update(requestRef(volunteer), TEAM, FieldValue.delete()) }
        }
      }

  /** A rejected request keeps its team too: only a pending one is left to decide without it. */
  @Test
  fun rejectedRequest_cannotLoseItsTeamWithIt() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val rejected = account()
        apply(rejected)
        signIn(organizer)
        step("reject") { requests.reject(eventId, rejected.uid) }

        assertDenied {
          deleteTeamWith { it.update(requestRef(rejected), TEAM, FieldValue.delete()) }
        }
      }

  /**
   * Only the organizer takes the team out of a pending application: its volunteer cannot, even once
   * the team is gone.
   */
  @Test
  fun pendingApplication_cannotLoseItsTeamByItsVolunteer() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)
        deleteTeamWith {}

        signIn(applicant)
        assertDenied { requestRef(applicant).update(TEAM, FieldValue.delete()).await() }
      }

  /** Outside an event's deletion, the organizer decides a pending application, never deletes it. */
  @Test
  fun pendingApplication_cannotBeDeletedByTheOrganizer() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)

        assertDenied { requestRef(applicant).delete().await() }
      }

  /** An accepted request stays when its team goes: its volunteer is still a participant. */
  @Test
  fun acceptedRequest_cannotBeDeletedWithItsTeam() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)

        assertDenied {
          db.batch()
              .delete(teamRef(TEAM_ID))
              .delete(teamRef(TEAM_ID).publicCard())
              .delete(requestRef(volunteer))
              .commit()
              .await()
        }
      }

  /** A mission added once the team's missions were read would outlive the team. */
  @Test
  fun mission_inATeamBeingDeleted_cannotBeCreated() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        // Both may create one until the deletion starts.
        for (user in listOf(organizer, manager)) {
          signIn(user)
          newMission().set(missionOf(TEAM_ID)).await()
        }

        signIn(organizer)
        teamRef(TEAM_ID).update(TeamSchema.DELETING, true).await()

        for (user in listOf(organizer, manager)) {
          signIn(user)
          assertDenied { newMission().set(missionOf(TEAM_ID)).await() }
        }
      }

  @Test
  fun mission_cannotBeMovedToATeamBeingDeleted() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)
        val general = newMission().also { it.set(missionOf(teamId = null)).await() }
        teamRef(TEAM_ID).update(TeamSchema.DELETING, true).await()

        assertDenied { general.update("teamId", TEAM_ID).await() }
      }

  /**
   * An application sent once the team's pending applications were read would keep naming the team
   * once it is gone.
   */
  @Test
  fun application_toATeamBeingDeleted_isRefused() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val late = account()
        signIn(organizer)
        teamRef(TEAM_ID).update(TeamSchema.DELETING, true).await()

        // Written directly, as the repository turns the denial into its own error.
        signIn(late)
        paths += requestRef(late).path
        assertDenied { requestRef(late).set(applicationOf(late)).await() }
      }

  /** #888: a manager shares their position too, which must not outlive their team. */
  @Test
  fun deleteTeam_deletesItsManagersPosition() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(manager)
        val position =
            teamRef(TEAM_ID).collection(LIVE_LOCATIONS).document(manager.uid).also {
              paths += it.path
            }
        step("share") { position.set(location()).await() }

        signIn(organizer)
        teams.deleteTeam(eventId, TEAM_ID)

        assertGone(position)
      }

  /** #426: the admin channel lets in whoever the index lists, so the deletion shuts them out. */
  @Test
  fun deleteTeam_shutsItsManagerOutOfTheAdminChannelAtOnce() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(manager)
        adminChannel().get(Source.SERVER).await()

        signIn(organizer)
        teams.deleteTeam(eventId, TEAM_ID)

        signIn(manager)
        assertDenied { adminChannel().get(Source.SERVER).await() }
      }

  /** A rejected request stays too, so its volunteer still cannot apply again. */
  @Test
  fun rejectedRequest_cannotBeDeletedWithItsTeam() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        val rejected = account()
        apply(rejected)
        signIn(organizer)
        step("reject") { requests.reject(eventId, rejected.uid) }

        assertDenied {
          db.batch()
              .delete(teamRef(TEAM_ID))
              .delete(teamRef(TEAM_ID).publicCard())
              .delete(requestRef(rejected))
              .commit()
              .await()
        }
      }

  /** The manager's entry only loses the team in the commit that deletes it. */
  @Test
  fun managerEntry_cannotLoseTheTeamWhileItExists() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)

        assertDenied {
          managerEntry()
              .update(ManagerIndexSchema.TEAM_IDS, FieldValue.arrayRemove(TEAM_ID))
              .await()
        }
      }

  /**
   * Gives [teamId], of which [member] is a member, a mission with a check-in, a message and a
   * shared position, and returns the documents that must go with the team, the team included.
   */
  private suspend fun fillTeam(
      teamId: String,
      member: Account = volunteer,
  ): List<DocumentReference> {
    signIn(member)
    val position = teamRef(teamId).collection(LIVE_LOCATIONS).document(member.uid)
    step("share") { position.set(location()).await() }
    val message = teamRef(teamId).collection(MESSAGES).document()
    step("send") { message.set(messageFrom(member)).await() }
    signIn(organizer)
    val mission = mission(MISSION_ID + "-" + teamId, teamId, assignee = member)
    val checkIn = mission.collection(CHECK_INS).document(member.uid)
    step("check in") { checkIn.set(checkInOf(member)).await() }
    return listOf(teamRef(teamId), mission, checkIn, message, position).onEach { paths += it.path }
  }

  /** A mission of [teamId], or of no team, with [assignee] assigned, written as the organizer. */
  private suspend fun mission(
      missionId: String,
      teamId: String?,
      assignee: Account,
  ): DocumentReference {
    signIn(organizer)
    val ref = db.collection(EVENTS).document(eventId).collection(MISSIONS).document(missionId)
    paths += ref.path
    step("write mission") {
      ref.set(
              mapOf(
                  "teamId" to teamId,
                  "volunteersNeeded" to 1,
                  "assigneeIds" to listOf(assignee.uid),
                  "completed" to false,
              )
          )
          .await()
    }
    return ref
  }

  private fun newMission(): DocumentReference =
      db.collection(EVENTS).document(eventId).collection(MISSIONS).document().also {
        paths += it.path
      }

  /** A mission of [teamId] with nobody assigned, which its manager may write too. */
  private fun missionOf(teamId: String?): Map<String, Any?> =
      mapOf("teamId" to teamId, "assigneeIds" to emptyList<String>(), "completed" to false)

  /** An ongoing event of [organizer] with [TEAM_ID], still without a manager or members. */
  private suspend fun event(): String {
    signIn(organizer)
    val ref = db.collection(EVENTS).document()
    paths += ref.path
    paths += db.collection(PARTICIPANTS).document(ref.id).path
    step("write event") {
      ref.set(
              mapOf(
                  "organizerId" to organizer.uid,
                  "startAt" to minutesFromNow(-60),
                  "endAt" to minutesFromNow(60),
              )
          )
          .await()
    }
    eventId = ref.id
    createTeam(TEAM_ID, leader = null)
    return ref.id
  }

  /**
   * Creates [teamId] without members, led by [leader] and indexed as such if there is one, as the
   * organizer, who must be signed in.
   */
  private suspend fun createTeam(teamId: String, leader: Account? = manager) {
    val team = teamRef(teamId)
    paths += team.path
    paths += team.publicCard().path
    paths += managerEntry().path
    step("write team") {
      val batch =
          db.batch()
              .set(
                  team,
                  Team(
                          eventId = eventId,
                          name = teamId,
                          description = "The $teamId team",
                          icon = "wine",
                          managerId = leader?.uid,
                          createdAt = Instant.EPOCH,
                      )
                      .toFirestoreMap(),
              )
      // The card the rules require with the team (#474), as the repository writes it.
      batch.set(team.publicCard(), publicCardOf(teamId, "The $teamId team", "wine"))
      leader?.let { batch.indexManager(team, it.uid) }
      batch.commit().await()
    }
  }

  /** [user] applies to [teamId] and is accepted, the way the app does it. */
  private suspend fun join(user: Account, teamId: String = TEAM_ID) {
    apply(user, teamId)
    signIn(organizer)
    step("accept") { requests.accept(eventId, user.uid) }
  }

  /** The pending application of [user] to [teamId], as the repository writes it. */
  private fun applicationOf(user: Account, teamId: String = TEAM_ID): Map<String, Any?> =
      MembershipRequest(
              userId = user.uid,
              teamId = teamId,
              availability = listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(60))),
              status = MembershipRequestStatus.PENDING,
              createdAt = Instant.EPOCH,
          )
          .toFirestoreMap()

  /** [user] applies to [teamId], choosing [shiftIds], and stays pending. */
  private suspend fun apply(
      user: Account,
      teamId: String = TEAM_ID,
      shiftIds: List<String> = emptyList(),
  ) {
    signIn(user)
    paths += requestRef(user).path
    step("apply") {
      requests.apply(
          eventId,
          MembershipRequest(
              userId = user.uid,
              teamId = teamId,
              availability = listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(60))),
              shiftIds = shiftIds,
              createdAt = Instant.EPOCH,
          ),
      )
    }
  }

  private suspend fun participants(): Set<String> {
    signIn(organizer)
    val document = db.collection(PARTICIPANTS).document(eventId).get(Source.SERVER).await()
    return (document.get("participantIds") as List<*>).map { it as String }.toSet()
  }

  private suspend fun managedTeams(): List<*> {
    signIn(organizer)
    return managerEntry().get(Source.SERVER).await().get(ManagerIndexSchema.TEAM_IDS) as List<*>
  }

  private suspend fun exists(document: DocumentReference) =
      FirestoreEmulatorAdmin.documentExists(document.path)

  private suspend fun assertGone(document: DocumentReference) {
    assertFalse("${document.path} must be deleted", exists(document))
  }

  /** Checks that the request of [user] is still pending, of no team, and returns it. */
  private suspend fun assertKeptWithoutTeam(user: Account): DocumentSnapshot {
    signIn(organizer)
    val request = requestRef(user).get(Source.SERVER).await()
    assertTrue("${request.reference.path} must stay", request.exists())
    assertEquals(MembershipRequestStatus.PENDING.name, request.getString("status"))
    assertFalse("${request.reference.path} must have no team", request.contains(TEAM))
    return request
  }

  /**
   * Deletes the team [TEAM_ID] with its public card, as the signed-in user, in one batch with
   * [write]: what the last commit of a deletion sends, without the repository.
   */
  private suspend fun deleteTeamWith(write: (WriteBatch) -> Unit) {
    val batch = db.batch().delete(teamRef(TEAM_ID)).delete(teamRef(TEAM_ID).publicCard())
    write(batch)
    batch.commit().await()
  }

  private fun teamRef(teamId: String) =
      db.collection(EVENTS).document(eventId).collection(TEAMS).document(teamId)

  private fun missionRef(teamId: String) =
      db.collection(EVENTS).document(eventId).collection(MISSIONS).document("$MISSION_ID-$teamId")

  private fun adminChannel() =
      db.collection(EVENTS)
          .document(eventId)
          .collection("channels")
          .document("admin")
          .collection(MESSAGES)

  private fun managerEntry() =
      db.collection(EVENTS)
          .document(eventId)
          .collection(ManagerIndexSchema.COLLECTION)
          .document(manager.uid)

  private fun requestRef(user: Account) =
      db.collection(EVENTS).document(eventId).collection(REQUESTS).document(user.uid)

  private fun minutesFromNow(minutes: Long) = Timestamp(Instant.now().epochSecond + minutes * 60, 0)

  private fun location(): Map<String, Any> =
      mapOf(
          "position" to mapOf("latitude" to GENEVA_LATITUDE, "longitude" to GENEVA_LONGITUDE),
          "measuredAt" to MEASURED_AT,
      )

  private fun messageFrom(sender: Account): Map<String, Any> =
      mapOf(
          "senderId" to sender.uid,
          "text" to "Hello team",
          "sentAt" to FieldValue.serverTimestamp(),
      )

  private fun checkInOf(user: Account): Map<String, Any> =
      mapOf(
          "userId" to user.uid,
          "method" to "MANAGER",
          "checkedInAt" to FieldValue.serverTimestamp(),
          "checkedInBy" to organizer.uid,
      )

  /** A new account, signed in, with a profile that shares its location. */
  private suspend fun account(): Account {
    val account = createTestAccount("team-deletion")
    val profile = db.collection(USERS).document(account.uid)
    paths += profile.path
    // The rules only let a profile start with the consent off, as the app's opt-in does.
    profile
        .set(
            mapOf(
                "displayName" to "Volunteer",
                "email" to account.email,
                LOCATION_SHARING_ENABLED to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "acceptedTermsVersion" to CURRENT_TERMS_VERSION,
                "termsAcceptedAt" to FieldValue.serverTimestamp(),
            )
        )
        .await()
    profile.update(LOCATION_SHARING_ENABLED, true).await()
    return account.also { accounts += it }
  }

  private companion object {
    /** Room for a class whose every test signs a handful of accounts in and out. */
    const val TEST_TIMEOUT_MILLIS = 60_000L
    const val EVENTS = "events"
    const val TEAMS = "teams"
    const val MISSIONS = "missions"
    const val CHECK_INS = "checkIns"
    const val MESSAGES = "messages"
    const val REQUESTS = "membershipRequests"
    const val TEAM = "teamId"
    const val PARTICIPANTS = "eventParticipants"
    const val LIVE_LOCATIONS = "liveLocations"
    const val USERS = "users"
    const val LOCATION_SHARING_ENABLED = "locationSharingEnabled"
    const val TEAM_ID = "team-bar"
    const val OTHER_TEAM_ID = "team-logistics"

    /** 10:00 UTC on 1 January 2100. */
    const val SHIFT_ID = "4102480800000"
    const val MISSION_ID = "mission"
    const val GENEVA_LATITUDE = 46.2044
    const val GENEVA_LONGITUDE = 6.1432
    val MEASURED_AT = Timestamp(1_762_000_000, 0)
  }
}
