// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.WriteBatch
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signInForFirestore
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
 * The `firestore.rules` of the account deletion state, written with the raw SDK so they are checked
 * on their own, whatever a repository does.
 *
 * Starting a deletion is three writes — the private profile deleted, the public one turned into a
 * tombstone, the administrative request created — and the rules make them inseparable: each one
 * demands the other two in the same commit, so no subset of them ever lands. Once the tombstone is
 * stored the deletion cannot be taken back, and the uid opens no profile, no event and no
 * application again.
 */
@RunWith(AndroidJUnit4::class)
class AccountDeletionRulesTest {
  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val paths = mutableSetOf<String>()
  private val accounts = mutableListOf<Account>()

  private lateinit var user: Account
  private lateinit var other: Account

  @Before
  fun setUp() = emulatorTest {
    user = account()
    other = account()
  }

  @After
  fun cleanUp() = emulatorTest {
    try {
      paths.forEach { FirestoreEmulatorAdmin.deleteDocument(it) }
    } finally {
      try {
        accounts.forEach { account ->
          signIn(account)
          auth.currentUser?.delete()?.await()
        }
      } finally {
        auth.signOut()
      }
    }
  }

  @Test
  fun deletion_asThreeWritesInOneCommit_isAllowed() = emulatorTest {
    signIn(user)

    deletionBatch(user).commit().await()

    // The private profile is gone, the public one is the tombstone every screen then shows.
    assertFalse(userRef(user).get(Source.SERVER).await().exists())
    val tombstone = publicRef(user).get(Source.SERVER).await()
    assertEquals(DELETED_NAME, tombstone.getString(DISPLAY_NAME))
    assertEquals(true, tombstone.getBoolean(DELETED))
    // And the third write: the cleanup has its entry, which no client may read back.
    assertTrue(FirestoreEmulatorAdmin.documentExists(requestRef(user).path))
  }

  @Test
  fun deletion_withoutAllThreeWrites_isDenied() = emulatorTest {
    signIn(user)

    // Every incomplete combination: one write alone, then each pair. None of them may land, or a
    // deletion could leave a tombstone nobody is told to clean up, or clear the private profile
    // while the uid keeps its identity.
    for (writes in INCOMPLETE_COMBINATIONS) {
      assertDenied { deletionBatch(user, writes).commit().await() }
    }

    // Nothing of the deletion happened: the profile is still there and still named by its owner.
    assertTrue(userRef(user).get(Source.SERVER).await().exists())
    assertEquals(NAME, publicRef(user).get(Source.SERVER).await().getString(DISPLAY_NAME))
    assertFalse(FirestoreEmulatorAdmin.documentExists(requestRef(user).path))
  }

  @Test
  fun deletion_withAMalformedTombstone_isDenied() = emulatorTest {
    signIn(user)

    // The commit that starts the deletion writes the tombstone as it is or not at all: a name kept,
    // a flag left off or turned off, and any other field are all refused, so the uid cannot come
    // out of its own deletion holding something it chose.
    for (tombstone in
        listOf(
            mapOf(DISPLAY_NAME to NAME, DELETED to true),
            mapOf(DISPLAY_NAME to DELETED_NAME, DELETED to false),
            mapOf(DISPLAY_NAME to DELETED_NAME),
            mapOf(DELETED to true),
            mapOf(DISPLAY_NAME to DELETED_NAME, DELETED to true, "email" to "ada@example.test"),
        )) {
      assertDenied { deletionBatch(user, tombstone = tombstone).commit().await() }
    }

    assertTrue(userRef(user).get(Source.SERVER).await().exists())
    assertEquals(NAME, publicRef(user).get(Source.SERVER).await().getString(DISPLAY_NAME))
  }

  @Test
  fun deletion_openingAnEventInTheSameCommit_isDenied() = emulatorTest {
    signIn(user)

    // The refusal reads the public profile as the commit leaves it. Read as it was before, the
    // batch that writes the tombstone would still be free to open an event beside it, leaving one
    // whose organizer no longer exists: the very thing the refusal is there to prevent.
    assertDenied {
      deletionBatch(user).set(eventRef(), mapOf(ORGANIZER_ID to user.uid)).commit().await()
    }

    assertTrue(userRef(user).get(Source.SERVER).await().exists())
    assertEquals(NAME, publicRef(user).get(Source.SERVER).await().getString(DISPLAY_NAME))
  }

  @Test
  fun deletionRequest_afterTheCleanupRemovedIt_cannotBeWrittenAgain() = emulatorTest {
    signIn(user)
    deletionBatch(user).commit().await()
    // The cleanup takes the entry off its queue once it is done, with the Admin SDK.
    FirestoreEmulatorAdmin.deleteDocument(requestRef(user).path)

    // The tombstone stays for ever, so it cannot be what lets a request be written: a uid already
    // handled would otherwise queue itself again and again.
    assertDenied {
      requestRef(user).set(mapOf(REQUESTED_AT to FieldValue.serverTimestamp())).await()
    }
    assertFalse(FirestoreEmulatorAdmin.documentExists(requestRef(user).path))
  }

  @Test
  fun deletion_ofAProfileWithoutAPublicOne_isAllowed() = emulatorTest {
    // A profile from before public profiles existed: the tombstone is created rather than
    // updated, so the deletion still goes through in one commit.
    val old = accountWithoutPublicProfile()
    signIn(old)

    deletionBatch(old).commit().await()

    assertFalse(userRef(old).get(Source.SERVER).await().exists())
    assertEquals(true, publicRef(old).get(Source.SERVER).await().getBoolean(DELETED))
  }

  @Test
  fun deletion_ofAnotherUser_isDenied() = emulatorTest {
    signIn(other)

    assertDenied { deletionBatch(user).commit().await() }

    signIn(user)
    assertTrue(userRef(user).get(Source.SERVER).await().exists())
    assertEquals(NAME, publicRef(user).get(Source.SERVER).await().getString(DISPLAY_NAME))
  }

  @Test
  fun tombstone_cannotBeReversedChangedOrRemoved() = emulatorTest {
    signIn(user)
    deletionBatch(user).commit().await()

    // Turning the flag off, dropping it, renaming the tombstone, or deleting the document: a
    // deletion that could be taken back would let the uid rent the permissions it gates.
    assertDenied {
      publicRef(user).set(mapOf(DISPLAY_NAME to DELETED_NAME, DELETED to false)).await()
    }
    assertDenied { publicRef(user).set(mapOf(DISPLAY_NAME to DELETED_NAME)).await() }
    assertDenied { publicRef(user).update(DELETED, false).await() }
    assertDenied { publicRef(user).set(mapOf(DISPLAY_NAME to NAME, DELETED to true)).await() }
    assertDenied { publicRef(user).delete().await() }
    // Not even the same tombstone again: a stored one is the end of the document's life, and the
    // administrative request that the deletion wrote does not reopen it.
    assertDenied {
      publicRef(user).set(mapOf(DISPLAY_NAME to DELETED_NAME, DELETED to true)).await()
    }

    val tombstone = publicRef(user).get(Source.SERVER).await()
    assertEquals(DELETED_NAME, tombstone.getString(DISPLAY_NAME))
    assertEquals(true, tombstone.getBoolean(DELETED))
  }

  @Test
  fun tombstonedUser_createsNoProfileNoEventAndNoApplication() = emulatorTest {
    val eventId = recruitingEvent()
    signIn(user)
    deletionBatch(user).commit().await()

    // The owner may recreate their private profile, so the deletion state is the tombstone rather
    // than the absence of that document: both doors stay shut while it is there.
    assertDenied { userRef(user).set(profileFields()).await() }
    assertDenied { eventRef().set(mapOf(ORGANIZER_ID to user.uid)).await() }
    // And the third one #689 asks for: a uid being deleted submits no new application.
    assertDenied { applicationRef(eventId, user).set(applicationFields(user)).await() }
  }

  @Test
  fun deletion_withAnApplicationInTheSameCommit_isDenied() = emulatorTest {
    val eventId = recruitingEvent()
    signIn(user)

    // The refusal reads the profile as the commit leaves it, so the deletion cannot send an
    // application in beside itself and leave one from a uid that no longer answers for it.
    assertDenied {
      deletionBatch(user)
          .set(applicationRef(eventId, user), applicationFields(user))
          .commit()
          .await()
    }

    assertTrue(userRef(user).get(Source.SERVER).await().exists())
  }

  @Test
  fun deletionRequest_malformedOrUnauthorized_isDenied() = emulatorTest {
    signIn(user)

    // The queue entry only ever carries the server's time, so nothing a client chooses rides in it.
    for (fields in
        listOf(
            mapOf(REQUESTED_AT to FieldValue.serverTimestamp(), "uid" to user.uid),
            mapOf(REQUESTED_AT to "2026-11-30T09:00:00Z"),
            mapOf("eventIds" to listOf("event-1")),
            emptyMap(),
        )) {
      assertDenied { deletionBatch(user, request = fields).commit().await() }
    }

    // Nor does anyone write one for somebody else, even with their own deletion going through.
    assertDenied { deletionBatch(user, requestOwner = other).commit().await() }

    // The queue belongs to the cleanup: no client reads it back, not even its own subject.
    deletionBatch(user).commit().await()
    assertDenied { requestRef(user).get(Source.SERVER).await() }
    assertDenied { requestRef(user).delete().await() }
    assertDenied { requestRef(user).update(REQUESTED_AT, FieldValue.serverTimestamp()).await() }
  }

  @Test
  fun ordinaryProfileWritesEventAndApplication_stillWork() = emulatorTest {
    val eventId = recruitingEvent()
    signIn(user)

    // The new branches must not cost an ordinary user anything: a rename still writes both
    // profiles in one commit, an event is still opened, and an application still goes through.
    db.batch()
        .update(userRef(user), DISPLAY_NAME, "Ada Lovelace")
        .set(publicRef(user), mapOf(DISPLAY_NAME to "Ada Lovelace"))
        .commit()
        .await()
    assertEquals(
        "Ada Lovelace",
        publicRef(user).get(Source.SERVER).await().getString(DISPLAY_NAME),
    )

    eventRef().set(mapOf(ORGANIZER_ID to user.uid)).await()
    applicationRef(eventId, user).set(applicationFields(user)).await()
  }

  @Test
  fun tombstonedUser_deletesTheirRejectedApplication() = emulatorTest {
    val eventId = recruitingEvent()
    storedApplication(eventId, user, REJECTED)
    signIn(user)
    deletionBatch(user).commit().await()

    applicationRef(eventId, user).delete().await()

    assertFalse(FirestoreEmulatorAdmin.documentExists(applicationRef(eventId, user).path))
  }

  @Test
  fun applicationsOutsideTheDeletionPermission_areKept() = emulatorTest {
    val eventId = recruitingEvent()
    storedApplication(eventId, user, REJECTED)
    storedApplication(eventId, other, REJECTED)

    // A live volunteer may not drop their rejection and apply again.
    signIn(user)
    assertDenied { applicationRef(eventId, user).delete().await() }

    deletionBatch(user).commit().await()
    // The deletion drops the applicant's own record, never anyone else's.
    assertDenied { applicationRef(eventId, other).delete().await() }
    // And only a rejected one: an accepted request still goes with the participation it stands
    // for, which the existing rule keeps until the volunteer is no longer a participant.
    val joined = recruitingEvent()
    paths += FirestoreEmulatorAdmin.createParticipants(joined, listOf(user.uid))
    storedApplication(joined, user, ACCEPTED)
    assertDenied { applicationRef(joined, user).delete().await() }
  }

  @Test
  fun tombstonedUser_deletesTheirOwnManagerIndexEntryOnly() = emulatorTest {
    val eventId = recruitingEvent()
    storedManagerEntry(eventId, user)
    storedManagerEntry(eventId, other)
    signIn(user)
    deletionBatch(user).commit().await()

    // A live manager is already refused by ManagerIndexRulesTest.delete_byTheOrganizerOnly.
    assertDenied { managerRef(eventId, other).delete().await() }
    managerRef(eventId, user).delete().await()

    assertFalse(FirestoreEmulatorAdmin.documentExists(managerRef(eventId, user).path))
  }

  @Test
  fun tombstonedUser_freesAnOpenMission() = emulatorTest {
    val eventId = recruitingEvent()
    val missionId = storedMission(eventId, listOf(other.uid, user.uid, STRANGER))
    signIn(user)
    deletionBatch(user).commit().await()

    missionRef(eventId, missionId).update(ASSIGNEE_IDS, FieldValue.arrayRemove(user.uid)).await()

    // Only their own place went; the others keep theirs, in their order. Read as the organizer:
    // off the mission, the volunteer may no longer read it.
    signIn(other)
    val assignees = missionRef(eventId, missionId).get(Source.SERVER).await().get(ASSIGNEE_IDS)
    assertEquals(listOf(other.uid, STRANGER), assignees)
  }

  @Test
  fun tombstonedUser_readsTheMissionsItIsOnAndItsCheckInThere() = emulatorTest {
    // The user is not a participant of the event, as after the deletion left it (#337).
    val eventId = recruitingEvent()
    val mine = storedMission(eventId, listOf(other.uid, user.uid))
    val notMine = storedMission(eventId, listOf(other.uid))
    signIn(user)
    assertDenied { missionRef(eventId, mine).get(Source.SERVER).await() }
    assertDenied { checkInRef(eventId, mine, user).get(Source.SERVER).await() }

    deletionBatch(user).commit().await()

    // What FirestoreMissionRepository.leaveMission reads to free the mission, and only that.
    assertTrue(missionRef(eventId, mine).get(Source.SERVER).await().exists())
    assertFalse(checkInRef(eventId, mine, user).get(Source.SERVER).await().exists())
    assertDenied { missionRef(eventId, notMine).get(Source.SERVER).await() }
  }

  @Test
  fun tombstonedUser_whileTheEventIsBeingDeleted_freesNoMission() = emulatorTest {
    // The same write frees the mission of an event that is not being deleted, as above.
    val eventId = recruitingEvent(beingDeleted = true)
    val missionId = storedMission(eventId, listOf(other.uid, user.uid, STRANGER))
    signIn(user)
    deletionBatch(user).commit().await()

    assertDenied {
      missionRef(eventId, missionId).update(ASSIGNEE_IDS, FieldValue.arrayRemove(user.uid)).await()
    }
  }

  @Test
  fun missionsRecordingAttendance_areNotFreed() = emulatorTest {
    val eventId = recruitingEvent()
    val over = storedMission(eventId, listOf(user.uid), endsIn = ONE_HOUR.negated())
    val closed = storedMission(eventId, listOf(user.uid), completed = true)
    val endless = storedMission(eventId, listOf(user.uid), endsIn = null)
    val attended = storedMission(eventId, listOf(user.uid))
    FirestoreEmulatorAdmin.createDocument(
        checkInRef(eventId, attended, user).path,
        checkInFields(user, EPOCH),
    )
    signIn(user)
    deletionBatch(user).commit().await()

    // The missions that keep their assignees: attendance is built from them, so dropping one would
    // unstaff a mission that is covered. A mission with no end cannot be told apart from those.
    for (missionId in listOf(over, closed, endless, attended)) {
      assertDenied {
        missionRef(eventId, missionId)
            .update(ASSIGNEE_IDS, FieldValue.arrayRemove(user.uid))
            .await()
      }
    }

    // The same write on an open, unattended mission is allowed, so each refusal above is its own
    // clause and not the empty list they all leave behind.
    val open = storedMission(eventId, listOf(user.uid))
    missionRef(eventId, open).update(ASSIGNEE_IDS, FieldValue.arrayRemove(user.uid)).await()
  }

  @Test
  fun missionWrites_otherThanOwnUnassignment_areDenied() = emulatorTest {
    val eventId = recruitingEvent()
    val missionId = storedMission(eventId, listOf(other.uid, user.uid, STRANGER))
    val mission = missionRef(eventId, missionId)

    // A live volunteer never drops a mission: the permission is the deletion's alone.
    signIn(user)
    assertDenied { mission.update(ASSIGNEE_IDS, FieldValue.arrayRemove(user.uid)).await() }

    deletionBatch(user).commit().await()
    // Nor does the permission reach a mission they are not on, even to write what changes nothing.
    val theirs = missionRef(eventId, storedMission(eventId, listOf(other.uid)))
    assertDenied { theirs.update(ASSIGNEE_IDS, FieldValue.arrayRemove(user.uid)).await() }
    // Their own place only, nothing else: no other assignee dropped, nobody added, no other order
    // and no other field. A list is the only shape that can equal the one before minus their uid.
    for (change in
        listOf(
            mapOf(ASSIGNEE_IDS to listOf<String>()),
            mapOf(ASSIGNEE_IDS to listOf(other.uid)),
            mapOf(ASSIGNEE_IDS to listOf(other.uid, user.uid)),
            mapOf(ASSIGNEE_IDS to listOf(STRANGER, other.uid)),
            mapOf(ASSIGNEE_IDS to listOf(other.uid, STRANGER, "newcomer")),
            mapOf(ASSIGNEE_IDS to other.uid),
            mapOf(ASSIGNEE_IDS to FieldValue.arrayRemove(user.uid), "title" to "Renamed"),
        )) {
      assertDenied { mission.update(change).await() }
    }
  }

  @Test
  fun deletion_checkingInAndFreeingAMissionInOneCommit_isDenied() = emulatorTest {
    val eventId = recruitingEvent()
    paths += FirestoreEmulatorAdmin.createParticipants(eventId, listOf(user.uid))
    val missionId = storedMission(eventId, listOf(user.uid))
    signIn(user)
    deletionBatch(user).commit().await()
    val checkIn = checkInRef(eventId, missionId, user)

    // Both writes are valid on their own, and the unassignment alone is tombstonedUser_freesAnOpen
    // Mission. Together they would leave a check-in nothing counts, on a mission reported short of
    // a volunteer who was there: the check-in is read as the commit leaves it, so neither lands.
    assertDenied {
      db.batch()
          .set(checkIn, checkInFields(user))
          .update(missionRef(eventId, missionId), ASSIGNEE_IDS, FieldValue.arrayRemove(user.uid))
          .commit()
          .await()
    }

    checkIn.set(checkInFields(user)).await()
  }

  /**
   * The participants of an event hold the uids of its accepted volunteers, and nobody but their
   * organizer reads them. A uid giving up its identity still takes itself out of that list, and out
   * of nothing when it is not on it, so an event it only reaches through a mission, or a sweep that
   * runs again, is not refused. It may touch no other participant, and only with the tombstone.
   */
  @Test
  fun tombstonedUser_takesOnlyItselfOffTheParticipants() = emulatorTest {
    // The organizer of the event is `other`: this is the volunteer's own write.
    signIn(user)
    val eventId = recruitingEvent()
    val roster = participantsRef(eventId)
    FirestoreEmulatorAdmin.createDocument(roster.path, mapOf(PARTICIPANT_IDS to listOf(other.uid)))

    // Without the tombstone, even taking out nothing is refused.
    assertDenied { roster.update(PARTICIPANT_IDS, FieldValue.arrayRemove(user.uid)).await() }
    deletionBatch(user).commit().await()
    for (next in
        listOf(
            listOf(other.uid, user.uid),
            listOf<String>(),
            listOf(other.uid, other.uid),
        )) {
      assertDenied { roster.update(PARTICIPANT_IDS, next).await() }
    }
    roster.update(PARTICIPANT_IDS, FieldValue.arrayRemove(user.uid)).await()
    FirestoreEmulatorAdmin.deleteDocument(roster.path)
    // No document at all: only the empty list, and only under an event that exists.
    assertDenied { roster.set(mapOf(PARTICIPANT_IDS to listOf(other.uid))).await() }
    assertDenied {
      participantsRef("no-such-event").set(mapOf(PARTICIPANT_IDS to emptyList<String>())).await()
    }
    roster
        .set(mapOf(PARTICIPANT_IDS to FieldValue.arrayRemove(user.uid)), SetOptions.merge())
        .await()

    assertEquals(emptyList<String>(), stored(roster))
  }

  /**
   * A volunteer withdrawing leaves the participants in the same commit as their request, as the
   * repository writes it with `arrayRemove`. The list it leaves must be the stored one without them
   * and nothing else, so the commit cannot duplicate, drop or reorder the others on the way.
   */
  @Test
  fun withdrawal_takesOnlyItselfOffTheParticipants() = emulatorTest {
    // The organizer of the event is `other`: this is the volunteer's own write.
    signIn(user)
    val eventId = recruitingEvent()
    val roster = participantsRef(eventId)
    storedApplication(eventId, user, ACCEPTED)
    FirestoreEmulatorAdmin.createDocument(
        roster.path,
        mapOf(PARTICIPANT_IDS to listOf(other.uid, user.uid, THIRD_UID)),
    )

    // Each really takes the caller out, and deletes their request in the same commit, as a
    // withdrawal does; each also changes another participant, which is refused.
    for (next in
        listOf(
            listOf(other.uid, other.uid, THIRD_UID),
            listOf(THIRD_UID, other.uid),
            listOf(other.uid),
        )) {
      assertDenied {
        db.batch()
            .delete(applicationRef(eventId, user))
            .update(roster, PARTICIPANT_IDS, next)
            .commit()
            .await()
      }
    }
    db.batch()
        .delete(applicationRef(eventId, user))
        .update(roster, PARTICIPANT_IDS, FieldValue.arrayRemove(user.uid))
        .commit()
        .await()

    assertEquals(listOf(other.uid, THIRD_UID), stored(roster))
  }

  private fun participantsRef(eventId: String): DocumentReference =
      db.collection("eventParticipants").document(eventId).also { paths += it.path }

  /** Read as the organizer of [recruitingEvent], the only one the rules let list them. */
  private suspend fun stored(roster: DocumentReference): Any? {
    signIn(other)
    return roster.get(Source.SERVER).await().get(PARTICIPANT_IDS)
  }

  /**
   * The batch that starts a deletion, holding only the [writes] asked for: the private profile
   * deleted, the tombstone, and the administrative request, written for [requestOwner] when a test
   * checks that it must be the deleted uid's own.
   */
  private fun deletionBatch(
      account: Account,
      writes: Set<Write> = Write.entries.toSet(),
      request: Map<String, Any> = mapOf(REQUESTED_AT to FieldValue.serverTimestamp()),
      requestOwner: Account = account,
      tombstone: Map<String, Any> = mapOf(DISPLAY_NAME to DELETED_NAME, DELETED to true),
  ): WriteBatch {
    var batch = db.batch()
    if (Write.DELETE_PROFILE in writes) batch = batch.delete(userRef(account))
    if (Write.TOMBSTONE in writes) batch = batch.set(publicRef(account), tombstone)
    if (Write.REQUEST in writes) batch = batch.set(requestRef(requestOwner), request)
    return batch
  }

  /** A new account, signed in, with the private and public profiles a sign-in writes. */
  private suspend fun account(): Account {
    val account = newAccount()
    db.batch()
        .set(userRef(account), profileFields())
        .set(publicRef(account), mapOf(DISPLAY_NAME to NAME))
        .commit()
        .await()
    return account
  }

  /** A new Firebase account, signed in, with no document of its own yet. */
  private suspend fun newAccount(): Account {
    val email = "deletion-${UUID.randomUUID()}@example.test"
    val password = "test-password-123"
    val created =
        checkNotNull(
            auth
                .signInForFirestore { auth.createUserWithEmailAndPassword(email, password).await() }
                .user
        )
    return Account(created.uid, EmailAuthProvider.getCredential(email, password)).also {
      accounts += it
    }
  }

  /** An account whose public profile was never written, as one from before they existed. */
  private suspend fun accountWithoutPublicProfile(): Account {
    val account = newAccount()
    userRef(account).set(profileFields()).await()
    return account
  }

  private fun profileFields() =
      mapOf(
          DISPLAY_NAME to NAME,
          "email" to "ada@example.test",
          "locationSharingEnabled" to false,
          "createdAt" to FieldValue.serverTimestamp(),
          // A profile is only created with the terms accepted.
          "acceptedTermsVersion" to CURRENT_TERMS_VERSION,
          "termsAcceptedAt" to FieldValue.serverTimestamp(),
      )

  private fun userRef(account: Account): DocumentReference =
      db.collection(USERS).document(account.uid).also { paths += it.path }

  private fun publicRef(account: Account): DocumentReference =
      db.collection(PUBLIC_PROFILES).document(account.uid).also { paths += it.path }

  private fun requestRef(account: Account): DocumentReference =
      db.collection(DELETION_REQUESTS).document(account.uid).also { paths += it.path }

  private fun eventRef(): DocumentReference =
      db.collection(EVENTS).document().also { paths += it.path }

  /**
   * An event recruiting for one team, written as an admin so the application rules are checked
   * without the ones that open an event and its teams, and [beingDeleted] by its organizer (#799)
   * if asked. Returns the event id.
   */
  private suspend fun recruitingEvent(beingDeleted: Boolean = false): String {
    val eventId = "deletion-${UUID.randomUUID()}"
    val event = "$EVENTS/$eventId"
    val team = "$event/$TEAMS/$TEAM"
    FirestoreEmulatorAdmin.createDocuments(
        mapOf(
            event to mapOf(ORGANIZER_ID to other.uid, "deleting" to beingDeleted),
            team to mapOf(DISPLAY_NAME to "Bar"),
        )
    )
    paths += listOf(event, team)
    return eventId
  }

  private fun applicationRef(eventId: String, account: Account): DocumentReference =
      db.collection(EVENTS)
          .document(eventId)
          .collection(MEMBERSHIP_REQUESTS)
          .document(account.uid)
          .also { paths += it.path }

  /**
   * The fields of a pending application of [account] to the team of [recruitingEvent], with
   * [createdAt] the request's time for a client write, or a stored one for an admin write.
   */
  private fun applicationFields(account: Account, createdAt: Any = FieldValue.serverTimestamp()) =
      mapOf(
          "userId" to account.uid,
          "teamId" to TEAM,
          "availability" to listOf(mapOf("startAt" to EPOCH, "endAt" to Timestamp(7_200, 0))),
          STATUS to "PENDING",
          "createdAt" to createdAt,
      )

  /** Stores an application of [account] with [status]: the rules never create a rejected one. */
  private suspend fun storedApplication(eventId: String, account: Account, status: String) {
    val path = applicationRef(eventId, account).path
    FirestoreEmulatorAdmin.createDocument(
        path,
        applicationFields(account, EPOCH) + mapOf(STATUS to status),
    )
  }

  /**
   * Stores a mission of the team of [recruitingEvent] assigned to [assignees], ending in [endsIn]
   * or without an end when it is null, as an admin. Returns its id.
   */
  private suspend fun storedMission(
      eventId: String,
      assignees: List<String>,
      endsIn: Duration? = ONE_HOUR,
      completed: Boolean = false,
  ): String {
    val missionId = "mission-${UUID.randomUUID()}"
    val now = Instant.now()
    val fields =
        mapOf(
            "title" to "Bar",
            "description" to "",
            "volunteersNeeded" to assignees.size,
            "startAt" to now.minus(ONE_HOUR),
            ASSIGNEE_IDS to assignees,
            "createdAt" to now.minus(ONE_HOUR),
            "completed" to completed,
        ) + (endsIn?.let { mapOf("endAt" to now.plus(it)) } ?: emptyMap())
    FirestoreEmulatorAdmin.createDocument(missionRef(eventId, missionId).path, fields)
    return missionId
  }

  private fun missionRef(eventId: String, missionId: String): DocumentReference =
      db.collection(EVENTS).document(eventId).collection(MISSIONS).document(missionId).also {
        paths += it.path
      }

  private fun checkInRef(eventId: String, missionId: String, account: Account): DocumentReference =
      missionRef(eventId, missionId).collection(CHECK_INS).document(account.uid).also {
        paths += it.path
      }

  /** A check-in of [account] to themself, as the rules require it, at [checkedInAt]. */
  private fun checkInFields(account: Account, checkedInAt: Any = FieldValue.serverTimestamp()) =
      mapOf(
          "userId" to account.uid,
          "method" to "SELF",
          "checkedInAt" to checkedInAt,
          "checkedInBy" to account.uid,
      )

  private fun managerRef(eventId: String, account: Account): DocumentReference =
      db.collection(EVENTS).document(eventId).collection(MANAGERS).document(account.uid).also {
        paths += it.path
      }

  private suspend fun storedManagerEntry(eventId: String, account: Account) {
    FirestoreEmulatorAdmin.createDocument(
        managerRef(eventId, account).path,
        mapOf("teamIds" to listOf(TEAM)),
    )
  }

  private suspend fun signIn(account: Account) {
    auth.signInForFirestore { auth.signInWithCredential(account.credential).await() }
  }

  private suspend fun assertDenied(block: suspend () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()
    assertTrue(
        "Expected permission denial, got $failure",
        failure is FirebaseFirestoreException &&
            failure.code == FirebaseFirestoreException.Code.PERMISSION_DENIED,
    )
  }

  private data class Account(val uid: String, val credential: AuthCredential)

  /** One of the three writes that start a deletion, so a test can leave some of them out. */
  private enum class Write {
    DELETE_PROFILE,
    TOMBSTONE,
    REQUEST,
  }

  private companion object {
    const val USERS = "users"
    const val PUBLIC_PROFILES = "publicProfiles"
    const val DELETION_REQUESTS = "deletionRequests"
    const val EVENTS = "events"
    const val TEAMS = "teams"
    const val TEAM = "team-1"
    const val MEMBERSHIP_REQUESTS = "membershipRequests"
    const val MISSIONS = "missions"
    const val CHECK_INS = "checkIns"
    const val MANAGERS = "managers"
    const val ASSIGNEE_IDS = "assigneeIds"
    const val STATUS = "status"
    const val REJECTED = "REJECTED"
    const val ACCEPTED = "ACCEPTED"
    const val PARTICIPANT_IDS = "participantIds"

    /** A participant this test never signs in as: only the list it sits in is checked. */
    const val THIRD_UID = "participant-of-this-event"
    const val STRANGER = "someone-else"
    val ONE_HOUR: Duration = Duration.ofHours(1)
    val EPOCH: Timestamp = Timestamp(0, 0)
    const val DISPLAY_NAME = "displayName"
    const val DELETED = "deleted"
    const val REQUESTED_AT = "requestedAt"
    const val ORGANIZER_ID = "organizerId"
    const val NAME = "Ada"
    const val DELETED_NAME = "Deleted user"

    /** Each write alone, then each pair: everything but the three together. */
    val INCOMPLETE_COMBINATIONS: List<Set<Write>> =
        Write.entries.map { setOf(it) } + Write.entries.map { Write.entries.toSet() - it }
  }
}
