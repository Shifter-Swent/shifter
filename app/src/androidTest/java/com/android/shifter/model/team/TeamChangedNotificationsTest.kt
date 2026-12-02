// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.model.team

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.firebase.step
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepositoryException
import com.swent.shifter.model.membership.MembershipRequestRepositoryFirestore
import com.swent.shifter.model.notification.InboxDocs
import com.swent.shifter.model.notification.InboxNotification
import com.swent.shifter.model.notification.MissionLine
import com.swent.shifter.model.notification.NotificationData.Key
import com.swent.shifter.model.notification.NotificationData.Value
import com.swent.shifter.model.notification.NotificationKind
import com.swent.shifter.model.notification.toInboxNotification
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The TEAM_CHANGED notifications the six writers of a team's members drop in its manager's inbox,
 * against the emulators and the real `firestore.rules`: [FirestoreTeamRepository.addMember] and
 * [FirestoreTeamRepository.removeMember], and the decisions of
 * [MembershipRequestRepositoryFirestore].
 *
 * Each test has its own accounts and its own event, so an inbox holds only what that test sent, and
 * reads it signed in as its owner, the only one the rules let read it. Every test asserts the
 * change it writes as well, so a notification is never read as the proof of something the commit
 * did not do.
 */
@RunWith(AndroidJUnit4::class)
class TeamChangedNotificationsTest {

  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val teams = FirestoreTeamRepository(db, auth)
  private val requests = MembershipRequestRepositoryFirestore(db, auth)

  /** Every document this test created or read, deleted in [cleanUp]. */
  private val paths = mutableSetOf<String>()

  /** Every account this test created, deleted in [cleanUp]. */
  private val accounts = mutableListOf<Account>()

  private lateinit var organizer: Account
  private lateinit var manager: Account
  private lateinit var volunteer: Account
  private lateinit var eventId: String

  /** Tomorrow, so a mission of this test is still open and its assignees may change. */
  private val start = Instant.now().truncatedTo(ChronoUnit.SECONDS) + Duration.ofDays(1)

  @Before
  fun setUp() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        organizer = account("Olivia Blanc")
        manager = account("Marc Dupont")
        volunteer = account("Alice Martin")
        eventId = "event-" + UUID.randomUUID()
        val event = "$EVENTS/$eventId"
        FirestoreEmulatorAdmin.createDocument(
            event,
            mapOf(
                "organizerId" to organizer.uid,
                "title" to EVENT_TITLE,
                "startAt" to Timestamp(Instant.now().epochSecond - 3600, 0),
                "endAt" to Timestamp(Instant.now().epochSecond + 3600, 0),
            ),
        )
        paths += event
        paths += "$PARTICIPANTS/$eventId"
        createTeam(TEAM_ID, manager.uid)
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
  fun accept_tellsTheManagerWhoJoinedTheirTeamOnlyOnce() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        apply(volunteer, TEAM_ID)

        signIn(organizer)
        requests.accept(eventId, volunteer.uid)
        // Decided again: it changes no members, so it tells nobody more, which the single
        // notification below is what proves.
        requests.accept(eventId, volunteer.uid)

        assertEquals(listOf(volunteer.uid), memberIds(TEAM_ID))
        val received = inboxOf(manager).single()
        assertEquals(NotificationKind.TEAM_CHANGED, received.kind)
        assertEquals(eventId, received.eventId)
        assertEquals(EVENT_TITLE, received.eventTitle)
        assertEquals(organizer.uid, received.senderId)
        assertEquals(Value.JOINED, received.data[Key.CHANGE])
        assertEquals(TEAM_ID, received.data[Key.TEAM_ID])
        assertEquals("The $TEAM_ID team", received.data[Key.TEAM_NAME])
        assertEquals("Alice Martin", received.data[Key.USER_NAME])
        // Nothing left a mission, and nobody else is concerned by one team's members: the
        // volunteer is told of the decision itself, which is another notification.
        assertNull(received.data[Key.MISSIONS])
        assertTrue(inboxOf(volunteer).none { it.kind == NotificationKind.TEAM_CHANGED })
      }

  /**
   * The notification goes in the commit that changes the members, so a refused change leaves none
   * behind: the volunteer manages the team here, which the rules refuse to have among its members,
   * and the notification of their own joining is refused with it.
   */
  @Test
  fun accept_refusedByTheRules_leavesNoNotificationBehind() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        createTeam(OWN_TEAM_ID, managerId = volunteer.uid)
        apply(volunteer, OWN_TEAM_ID)

        signIn(organizer)
        val failure = runCatching { requests.accept(eventId, volunteer.uid) }

        assertTrue(
            "Expected PermissionDenied, got ${failure.exceptionOrNull()}",
            failure.exceptionOrNull() is MembershipRequestRepositoryException.PermissionDenied,
        )
        assertEquals(emptyList<String>(), memberIds(OWN_TEAM_ID))
        assertTrue(inboxOf(volunteer).none { it.kind == NotificationKind.TEAM_CHANGED })
      }

  @Test
  fun addMember_tellsTheManagerWhoJoinedTheirTeam() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)
        teams.addMember(eventId, TEAM_ID, volunteer.uid)
        // Added again, it unions nothing into the members, so it tells nobody more.
        teams.addMember(eventId, TEAM_ID, volunteer.uid)

        assertEquals(listOf(volunteer.uid), memberIds(TEAM_ID))
        val received = inboxOf(manager).single()
        assertEquals(Value.JOINED, received.data[Key.CHANGE])
      }

  @Test
  fun addMember_withNoManagerToTell_tellsNobody() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)
        createTeam(UNLED_TEAM_ID, managerId = null)

        teams.addMember(eventId, UNLED_TEAM_ID, volunteer.uid)

        assertEquals(listOf(volunteer.uid), memberIds(UNLED_TEAM_ID))
        assertTrue(inboxOf(manager).none { it.kind == NotificationKind.TEAM_CHANGED })
      }

  @Test
  fun addMember_byTheManagerOfTheTeam_tellsNobody() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)
        // A small event whose organizer runs a team of their own.
        createTeam(OWN_TEAM_ID, managerId = organizer.uid)

        teams.addMember(eventId, OWN_TEAM_ID, volunteer.uid)

        assertEquals(listOf(volunteer.uid), memberIds(OWN_TEAM_ID))
        assertTrue(inboxOf(organizer).none { it.kind == NotificationKind.TEAM_CHANGED })
      }

  @Test
  fun addMember_toATeamWithNoNameToShow_tellsNobody() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)
        // The rules accept a blank name, which no notification can say which team changed with.
        createTeam(NAMELESS_TEAM_ID, managerId = manager.uid, name = "")

        teams.addMember(eventId, NAMELESS_TEAM_ID, volunteer.uid)

        assertEquals(listOf(volunteer.uid), memberIds(NAMELESS_TEAM_ID))
        // No document at all, not just none this app can show.
        assertEquals(emptyList<String>(), inboxDocumentsOf(manager).map { it.reference.path })
      }

  @Test
  fun removeMember_tellsTheManagerWhoIsNoLongerInTheirTeam() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)
        teams.addMember(eventId, TEAM_ID, volunteer.uid)
        drain(manager)

        signIn(organizer)
        teams.removeMember(eventId, TEAM_ID, volunteer.uid)

        assertEquals(emptyList<String>(), memberIds(TEAM_ID))
        val departure = inboxOf(manager).single()
        assertEquals(Value.LEFT, departure.data[Key.CHANGE])
        // This removal took the volunteer off no mission, so it names none.
        assertNull(departure.data[Key.MISSIONS])
      }

  @Test
  fun removeMember_ofSomeoneWhoIsNotAMember_tellsNobody() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        signIn(organizer)
        teams.removeMember(eventId, TEAM_ID, volunteer.uid)

        assertEquals(emptyList<String>(), memberIds(TEAM_ID))
        assertTrue(inboxOf(manager).isEmpty())
      }

  @Test
  fun reject_ofAnAcceptedVolunteer_tellsTheManagerTheyAreNoLongerInTheTeam() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        join(volunteer, TEAM_ID)

        signIn(organizer)
        requests.reject(eventId, volunteer.uid)

        assertEquals(emptyList<String>(), memberIds(TEAM_ID))
        assertEquals(Value.LEFT, inboxOf(manager).single().data[Key.CHANGE])
      }

  @Test
  fun reject_ofAPendingApplicant_tellsNobody() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        apply(volunteer, TEAM_ID)

        signIn(organizer)
        requests.reject(eventId, volunteer.uid)

        // They never were in the team, so its members do not change and its manager is told
        // nothing: the application alone is no membership.
        assertEquals(emptyList<String>(), memberIds(TEAM_ID))
        assertTrue(inboxOf(manager).isEmpty())
      }

  @Test
  fun withdraw_byTheVolunteer_tellsTheirManagerTheyAreNoLongerInTheTeam() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        join(volunteer, TEAM_ID)

        signIn(volunteer)
        requests.withdraw(eventId, volunteer.uid)

        assertEquals(emptyList<String>(), memberIds(TEAM_ID))
        val departure = inboxOf(manager).single()
        assertEquals(Value.LEFT, departure.data[Key.CHANGE])
        assertEquals(volunteer.uid, departure.senderId)
      }

  /** An account being deleted withdraws from every event, and names itself in no inbox. */
  @Test
  fun withdraw_withoutNotifying_leavesTheTeamAndTellsNobody() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        join(volunteer, TEAM_ID)

        signIn(volunteer)
        requests.withdraw(eventId, volunteer.uid, notifyManager = false)

        assertEquals(emptyList<String>(), memberIds(TEAM_ID))
        assertEquals(emptyList<InboxNotification>(), inboxOf(manager))
      }

  /**
   * The move is the only change that takes a volunteer off missions, and the only one that concerns
   * two managers: each is told of their own team, and only the missions this move really freed are
   * named.
   */
  @Test
  fun moveToTeam_tellsBothManagersAndNamesOnlyTheMissionsItFreed() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        join(volunteer, TEAM_ID)
        val otherManager = account("Nadia Rey")
        signIn(organizer)
        createTeam(OTHER_TEAM_ID, otherManager.uid)
        val left = mission("Serve at the bar", TEAM_ID)
        // A mission of the team they are moved to, which the move leaves them on.
        val kept = mission("Set up the stage", OTHER_TEAM_ID)

        requests.moveToTeam(eventId, volunteer.uid, OTHER_TEAM_ID)

        assertEquals(emptyList<String>(), memberIds(TEAM_ID))
        assertEquals(listOf(volunteer.uid), memberIds(OTHER_TEAM_ID))
        val departure = inboxOf(manager).single()
        assertEquals(Value.LEFT, departure.data[Key.CHANGE])
        assertEquals(listOf(left), MissionLine.decodeAll(departure.data.getValue(Key.MISSIONS)))
        val arrival = inboxOf(otherManager).single()
        assertEquals(Value.JOINED, arrival.data[Key.CHANGE])
        assertEquals(TEAM_ID, departure.data[Key.TEAM_ID])
        assertEquals(OTHER_TEAM_ID, arrival.data[Key.TEAM_ID])
        // The mission it names is the one it really freed, and the one of the new team was not
        // touched, so nothing says they left it.
        assertNull(arrival.data[Key.MISSIONS])
        assertEquals(emptyList<String>(), assigneeIdsOf(left.id))
        assertEquals(listOf(volunteer.uid), assigneeIdsOf(kept.id))
      }

  /**
   * A volunteer whose membership was lost, moved to the team their request already names: they are
   * put back among its members, which its manager is told of as any other arrival.
   */
  @Test
  fun moveToTeam_toTheTeamTheyAlreadyApplied_tellsTheManagerTheyJoinedAgain() =
      emulatorTest(TEST_TIMEOUT_MILLIS) {
        join(volunteer, TEAM_ID)
        // Taken out of the members while their accepted request still names the team.
        signIn(organizer)
        teams.removeMember(eventId, TEAM_ID, volunteer.uid)
        drain(manager)

        signIn(organizer)
        requests.moveToTeam(eventId, volunteer.uid, TEAM_ID)

        assertEquals(listOf(volunteer.uid), memberIds(TEAM_ID))
        assertEquals(Value.JOINED, inboxOf(manager).single().data[Key.CHANGE])
      }

  /** The volunteer applies to [teamId], signed in as themself. */
  private suspend fun apply(user: Account, teamId: String) {
    signIn(user)
    paths += "$EVENTS/$eventId/$REQUESTS/${user.uid}"
    step("apply") {
      requests.apply(
          eventId,
          MembershipRequest(
              userId = user.uid,
              teamId = teamId,
              availability = listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(60))),
              createdAt = Instant.EPOCH,
          ),
      )
    }
  }

  /** Puts [user] in [teamId] the way the app does: they apply, the organizer accepts. */
  private suspend fun join(user: Account, teamId: String) {
    apply(user, teamId)
    signIn(organizer)
    step("accept") { requests.accept(eventId, user.uid) }
    // The notification of the join is covered on its own; emptied here, so what a test reads is
    // what the change it makes told.
    drain(manager)
  }

  /** Creates [teamId] of this event without members, led by [managerId] if anyone leads it. */
  private suspend fun createTeam(
      teamId: String,
      managerId: String?,
      name: String = "The $teamId team",
  ) {
    val path = "$EVENTS/$eventId/$TEAMS/$teamId"
    paths += path
    FirestoreEmulatorAdmin.createDocument(
        path,
        mapOf(
            "name" to name,
            "description" to "A team of this event",
            "icon" to "wine",
            "managerId" to managerId,
            "memberIds" to emptyList<String>(),
            "createdAt" to start,
        ),
    )
  }

  /** An open mission of [teamId] the volunteer is assigned to, as the line a departure names it. */
  private suspend fun mission(title: String, teamId: String): MissionLine {
    val id = "mission-" + UUID.randomUUID()
    val endAt = start + Duration.ofHours(2)
    paths += "$EVENTS/$eventId/$MISSIONS/$id"
    FirestoreEmulatorAdmin.createDocument(
        "$EVENTS/$eventId/$MISSIONS/$id",
        mapOf(
            "title" to title,
            "description" to "",
            "teamId" to teamId,
            "volunteersNeeded" to 3,
            "startAt" to start,
            "endAt" to endAt,
            "location" to null,
            "assigneeIds" to listOf(volunteer.uid),
            "createdAt" to start,
            "completed" to false,
        ),
    )
    return MissionLine(id, title, start, endAt)
  }

  /** Empties the inbox of [owner], so only what a test does afterwards is left in it. */
  private suspend fun drain(owner: Account) {
    step("drain") {
      inboxOf(owner).forEach {
        FirestoreEmulatorAdmin.deleteDocument(InboxDocs.inbox(db, owner.uid).document(it.id).path)
      }
    }
  }

  /** Who [missionId] is assigned to, read from the server as the organizer, who may read it. */
  private suspend fun assigneeIdsOf(missionId: String): List<*> {
    signIn(organizer)
    return db.document("$EVENTS/$eventId/$MISSIONS/$missionId")
        .get(Source.SERVER)
        .await()
        .get("assigneeIds") as List<*>
  }

  /** The inbox of [owner], read from the server signed in as them; its documents are cleaned up. */
  private suspend fun inboxDocumentsOf(owner: Account): List<DocumentSnapshot> {
    signIn(owner)
    val documents = InboxDocs.inbox(db, owner.uid).get(Source.SERVER).await().documents
    paths += documents.map { it.reference.path }
    return documents
  }

  /** The notifications of [owner]'s inbox this app can show. */
  private suspend fun inboxOf(owner: Account): List<InboxNotification> =
      inboxDocumentsOf(owner).mapNotNull { it.toInboxNotification() }

  private suspend fun memberIds(teamId: String): List<*> {
    signIn(organizer)
    return db.document("$EVENTS/$eventId/$TEAMS/$teamId")
        .get(Source.SERVER)
        .await()
        .get("memberIds") as List<*>
  }

  /** A new account with the public name a notification carries, set up as the event is. */
  private suspend fun account(displayName: String): Account {
    val email = "team-changed-${UUID.randomUUID()}@example.test"
    val password = "test-password-123"
    val user =
        checkNotNull(
            auth
                .signInForFirestore { auth.createUserWithEmailAndPassword(email, password).await() }
                .user
        )
    val profile = "$PUBLIC_PROFILES/${user.uid}"
    paths += profile
    FirestoreEmulatorAdmin.createDocument(profile, mapOf("displayName" to displayName))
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
    const val MISSIONS = "missions"
    const val REQUESTS = "membershipRequests"
    const val PARTICIPANTS = "eventParticipants"
    const val PUBLIC_PROFILES = "publicProfiles"
    const val EVENT_TITLE = "Summer Festival"
    const val TEAM_ID = "team-bar"
    const val OTHER_TEAM_ID = "team-stage"
    const val UNLED_TEAM_ID = "team-no-manager"
    const val OWN_TEAM_ID = "team-organizer"
    const val NAMELESS_TEAM_ID = "team-no-name"
  }
}
