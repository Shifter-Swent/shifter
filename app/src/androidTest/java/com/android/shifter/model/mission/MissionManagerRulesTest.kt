// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.mission

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.Account
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.assertDenied
import com.swent.shifter.firebase.createTestAccount
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.publicCard
import com.swent.shifter.firebase.setTeam
import com.swent.shifter.firebase.signIn
import com.swent.shifter.firebase.step
import com.swent.shifter.model.checkin.CheckInMethod
import com.swent.shifter.model.checkin.FirestoreCheckInRepository
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepositoryFirestore
import com.swent.shifter.model.notification.InboxDocs
import com.swent.shifter.model.notification.InboxNotification
import com.swent.shifter.model.notification.NotificationData
import com.swent.shifter.model.notification.NotificationKind
import com.swent.shifter.model.notification.toInboxNotification
import com.swent.shifter.model.team.FirestoreTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.toFirestoreMap
import java.time.Duration
import java.time.Instant
import java.util.Date
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The `firestore.rules` of `events/{eventId}/missions` for a team's manager, run against the
 * Firestore emulator: they write the missions of their team, only add its members as assignees,
 * never more than needed, and cannot move a mission to a team they do not manage. Missions of no
 * team ("General") stay the organizer's, whose assignments are checked too (#753): nobody listed
 * twice, never above the need, only participants of the event or the organizer themself added, at
 * creation too (#1121), and, for anyone, nobody added to a completed mission.
 *
 * Most writes use raw maps, so the rules are checked on their own; the others go through
 * [FirestoreMissionRepository], the way the app writes. The fields a mission is written with are
 * checked here too, such as the location of a place kept by its address alone.
 */
@RunWith(AndroidJUnit4::class)
class MissionManagerRulesTest {

  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val missions = FirestoreMissionRepository(db, auth)

  /** Paths deleted in [cleanUp] through the emulator's admin API, whatever the rules allow. */
  private val paths = mutableSetOf<String>()

  /** Auth accounts deleted in [cleanUp], so the emulator does not keep them between tests. */
  private val accounts = mutableListOf<Account>()

  private lateinit var organizer: Account
  private lateinit var manager: Account
  private lateinit var member: Account
  private lateinit var formerMember: Account
  private lateinit var otherManager: Account
  private lateinit var eventId: String

  @Before
  fun setUp() = emulatorTest {
    organizer = account()
    manager = account()
    member = account()
    formerMember = account()
    otherManager = account()
    eventId = event()
    accept(manager, TEAM_ID)
    accept(member, TEAM_ID)
    accept(otherManager, OTHER_TEAM_ID)
    // The organizer appoints the managers among the members, who then leave the members.
    val teams = FirestoreTeamRepository(db, auth)
    signIn(organizer)
    teams.setManager(eventId, TEAM_ID, manager.uid)
    teams.setManager(eventId, OTHER_TEAM_ID, otherManager.uid)
  }

  @After
  fun cleanUp() = emulatorTest {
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
  fun create_byTheManager_forTheirTeam_isAllowed() = emulatorTest {
    signIn(manager)

    val created = newMission()
    created.set(mission(TEAM_ID, member.uid)).await()

    assertTrue(created.get(Source.SERVER).await().exists())
  }

  @Test
  fun create_byTheManager_forAnotherTeamOrNone_isDenied() = emulatorTest {
    signIn(manager)

    assertDenied { newMission().set(mission(OTHER_TEAM_ID)).await() }
    assertDenied { newMission().set(mission(teamId = null)).await() }
    assertDenied { newMission().set(mission(TEAM_ID) - "teamId").await() }
  }

  @Test
  fun create_byAMemberOfTheTeam_isDenied() = emulatorTest {
    signIn(member)

    assertDenied { newMission().set(mission(TEAM_ID)).await() }
  }

  @Test
  fun create_byTheManager_withANonMemberAssignee_isDenied() = emulatorTest {
    signIn(manager)

    assertDenied { newMission().set(mission(TEAM_ID, formerMember.uid)).await() }
    assertDenied { newMission().set(mission(TEAM_ID, manager.uid)).await() }
  }

  @Test
  fun create_byTheManager_withMoreAssigneesThanNeeded_isDenied() = emulatorTest {
    signIn(manager)

    assertDenied {
      newMission().set(mission(TEAM_ID, member.uid) + ("volunteersNeeded" to 0)).await()
    }
  }

  @Test
  fun create_byTheManager_withADuplicateAssignee_isDenied() = emulatorTest {
    signIn(manager)

    assertDenied { newMission().set(mission(TEAM_ID, member.uid, member.uid)).await() }
  }

  @Test
  fun update_byTheManager_toAnotherTeam_isDenied() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID)
    signIn(manager)

    assertDenied { mission.update("teamId", OTHER_TEAM_ID).await() }
    assertDenied { mission.update("teamId", null).await() }
  }

  @Test
  fun update_byTheManager_keepsAFormerMemberAssigned() = emulatorTest {
    // formerMember is not, or no longer, in the team, as on a mission assigned before #1121.
    val mission = storedMission(mission(TEAM_ID, formerMember.uid, member.uid))
    signIn(manager)

    mission.update("assigneeIds", listOf(formerMember.uid)).await()

    assertEquals(listOf(formerMember.uid), mission.get(Source.SERVER).await().get("assigneeIds"))
  }

  @Test
  fun update_byTheManager_addingANonMember_isDenied() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID)
    signIn(manager)

    assertDenied { mission.update("assigneeIds", listOf(formerMember.uid)).await() }
  }

  @Test
  fun update_byTheManager_duplicatingAnAssignee_isDenied() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID, member.uid)
    signIn(manager)

    assertDenied { mission.update("assigneeIds", listOf(member.uid, member.uid)).await() }
  }

  @Test
  fun update_byTheManager_withMoreAssigneesThanNeeded_isDenied() = emulatorTest {
    // The need is set first; assigning afterwards, as updateAssignees does, cannot exceed it. The
    // one place left goes to someone outside the team, as on a mission assigned before #1121.
    val mission = storedMission(mission(TEAM_ID, formerMember.uid) + ("volunteersNeeded" to 1))
    signIn(manager)

    assertDenied { mission.update("assigneeIds", listOf(formerMember.uid, member.uid)).await() }
  }

  @Test
  fun markCompleted_byTheManager_closesTheMissionForGood() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID, member.uid)
    signIn(manager)

    val saved = missions.markCompleted(eventId, mission.id)

    assertFalse("online, the backend confirms the completion", saved.pending)
    assertEquals(true, mission.get(Source.SERVER).await().getBoolean("completed"))
    assertDenied { mission.update("completed", false).await() }
  }

  @Test
  fun markCompleted_offline_isKeptPendingThenReachesTheServer() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID, member.uid)
    signIn(manager)
    db.disableNetwork().await()
    val saved =
        try {
          // Waits for the bounded confirmation, then answers instead of hanging (#181). A short
          // bound, so the test does not wait the default one.
          step("complete offline") {
            FirestoreMissionRepository(db, auth, writeTimeout = 1.seconds)
                .markCompleted(eventId, mission.id)
          }
        } finally {
          db.enableNetwork().await()
        }

    assertTrue("offline, the completion is kept on the phone", saved.pending)
    step("sync") { db.waitForPendingWrites().await() }
    assertEquals(true, mission.get(Source.SERVER).await().getBoolean("completed"))
  }

  @Test
  fun markCompleted_byAVolunteerOrAnotherManager_isDenied() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID, member.uid)

    signIn(member)
    assertDenied { mission.update("completed", true).await() }

    signIn(otherManager)
    assertDenied { mission.update("completed", true).await() }
  }

  @Test
  fun create_withoutCompleted_isDenied() = emulatorTest {
    signIn(organizer)

    assertDenied { newMission().set(mission(TEAM_ID) - "completed").await() }
  }

  @Test
  fun create_withALocationKeptByItsAddress_isAllowed() = emulatorTest {
    signIn(organizer)
    val document = newMission()

    document.set(mission(TEAM_ID) + locatedAt(latitude = null, longitude = null)).await()

    assertTrue(document.get(Source.SERVER).await().exists())
  }

  @Test
  fun create_withAMalformedLocation_isDenied() = emulatorTest {
    signIn(organizer)

    // Half a point, a coordinate of another type, one out of range and a blank address: each
    // would place the mission at a wrong point, or in no place at all.
    assertDenied { createLocated(latitude = 46.21, longitude = null) }
    assertDenied { createLocated(latitude = null, longitude = 6.14) }
    assertDenied { createLocated(latitude = "46.21", longitude = 6.14) }
    assertDenied { createLocated(latitude = 91.0, longitude = 6.14) }
    assertDenied { createLocated(latitude = null, longitude = null, address = " ") }
  }

  @Test
  fun update_withACompletedThatIsNotABoolean_isDenied() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID)

    assertDenied { mission.update("completed", "yes").await() }
  }

  @Test
  fun update_byTheManagerOfAnotherTeam_isDenied() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID)
    signIn(otherManager)

    assertDenied { mission.update("title", "Taken over").await() }
    assertDenied { mission.delete().await() }
  }

  @Test
  fun delete_byTheManager_removesTheMissionOfTheirTeam() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID)
    signIn(manager)

    mission.delete().await()

    signIn(organizer)
    assertFalse(mission.get(Source.SERVER).await().exists())
  }

  @Test
  fun write_byTheManager_onAGeneralMission_isDenied() = emulatorTest {
    val mission = missionByOrganizer(teamId = null)
    signIn(manager)

    assertDenied { mission.update("title", "Mine").await() }
    assertDenied { mission.delete().await() }
  }

  @Test
  fun createMissionAndUpdateAssignees_byTheManager_writeThroughTheRepository() = emulatorTest {
    signIn(manager)

    val created =
        missions
            .createMission(
                Mission(
                    eventId = eventId,
                    title = "Trier les dons alimentaires",
                    description = "Trier les produits collectés.",
                    teamId = TEAM_ID,
                    volunteersNeeded = 1,
                    startAt = Instant.parse("2030-06-20T12:00:00Z"),
                    endAt = Instant.parse("2030-06-20T13:30:00Z"),
                    createdAt = Instant.parse("2026-05-02T08:15:00Z"),
                )
            )
            .value
    paths += "${EventSchema.COLLECTION}/$eventId/missions/${created.id}"
    missions.updateAssignees(eventId, created.id, listOf(member.uid))

    assertEquals(listOf(member.uid), missions.getMission(eventId, created.id)?.assigneeIds)
  }

  @Test
  fun updateAssignees_byTheManager_tellsTheMemberWithTheManagerAsSender() = emulatorTest {
    val created = missionThroughRepository(assigneeIds = emptyList())

    signIn(manager)
    missions.updateAssignees(eventId, created.id, listOf(member.uid))

    // Their acceptance into the event told them too (#603).
    val received = inboxOf(member).single { it.kind == NotificationKind.MISSION_ASSIGNED }
    assertEquals(NotificationData.Value.ADDED, received.data[NotificationData.Key.CHANGE])
    assertEquals(manager.uid, received.senderId)
  }

  @Test
  fun updateAssignees_byTheManager_addingANonMember_writesNothing() = emulatorTest {
    // The inbox rules let the manager tell anyone: only the transaction keeps the notification of
    // a refused change out of the inbox.
    val created = missionThroughRepository()

    signIn(manager)
    assertDeniedByTheRepository {
      missions.updateAssignees(eventId, created.id, listOf(member.uid, formerMember.uid))
    }

    assertEquals(listOf(member.uid), missions.getMission(eventId, created.id)?.assigneeIds)
    assertTrue(inboxOf(formerMember).isEmpty())
  }

  @Test
  fun updateMission_byTheOrganizer_isAllowed() = emulatorTest {
    val created = missionThroughRepository()

    signIn(organizer)
    missions.updateMission(created.copy(title = "Renamed by the organizer"))

    assertEquals("Renamed by the organizer", missions.getMission(eventId, created.id)?.title)
  }

  @Test
  fun updateMission_byTheManagerOfTheMissionTeam_isAllowed() = emulatorTest {
    val created = missionThroughRepository()

    signIn(manager)
    missions.updateMission(created.copy(title = "Renamed by the manager", volunteersNeeded = 3))

    val stored = missions.getMission(eventId, created.id)
    assertEquals("Renamed by the manager", stored?.title)
    assertEquals(3, stored?.volunteersNeeded)
  }

  @Test
  fun updateMission_byTheManagerOfAnotherTeam_isDenied() = emulatorTest {
    val created = missionThroughRepository()

    signIn(otherManager)

    assertDeniedByTheRepository { missions.updateMission(created.copy(title = "Not mine")) }
  }

  @Test
  fun updateMission_byAVolunteer_isDenied() = emulatorTest {
    val created = missionThroughRepository()

    signIn(member)

    assertDeniedByTheRepository { missions.updateMission(created.copy(title = "Not mine")) }
  }

  @Test
  fun updateMission_withVolunteersAlreadyCheckedIn_isAllowedAndKeepsTheirCheckIns() = emulatorTest {
    // Going on, so the manager can check the member in now.
    val created = missionThroughRepository(startAt = Instant.now())
    val checkIn = "${EventSchema.COLLECTION}/$eventId/missions/${created.id}/checkIns/${member.uid}"
    paths += checkIn
    signIn(manager)
    FirestoreCheckInRepository(db, auth)
        .checkIn(eventId, created.id, member.uid, CheckInMethod.MANAGER, Instant.now())

    missions.updateMission(created.copy(title = "Renamed after the check-in"))

    assertEquals("Renamed after the check-in", missions.getMission(eventId, created.id)?.title)
    assertTrue(db.document(checkIn).get(Source.SERVER).await().exists())
  }

  @Test
  fun update_ofAMissionPastItsEnd_changingItsDetails_isDenied() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID, endAt = Timestamp(Date(0)))

    assertDenied { mission.update("title", "Too late").await() }
    signIn(manager)
    assertDenied { mission.update("volunteersNeeded", 5).await() }
  }

  @Test
  fun update_ofAMissionClosedByHand_changingItsDetails_isDenied() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID)
    mission.update("completed", true).await()

    assertDenied { mission.update("title", "Too late").await() }
    signIn(manager)
    assertDenied { mission.update("description", "Too late").await() }
  }

  @Test
  fun update_ofACompletedMission_changingItsAssigneesOnly_isAllowed() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID, member.uid, endAt = Timestamp(Date(0)))
    mission.update("completed", true).await()

    signIn(manager)
    mission.update("assigneeIds", emptyList<String>()).await()

    signIn(organizer)
    assertEquals(
        emptyList<String>(),
        mission.get(Source.SERVER).await().get("assigneeIds"),
    )
  }

  @Test
  fun update_ofAMissionPastItsEnd_markingItCompleted_isAllowed() = emulatorTest {
    // Over but not closed by hand yet: closing it is the one change markCompleted relies on.
    val mission = missionByOrganizer(TEAM_ID, endAt = Timestamp(Date(0)))

    signIn(manager)
    mission.update("completed", true).await()

    signIn(organizer)
    assertEquals(true, mission.get(Source.SERVER).await().getBoolean("completed"))
  }

  @Test
  fun update_ofACompletedMission_changingItsTeam_isDenied() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID, endAt = Timestamp(Date(0)))

    assertDenied { mission.update("teamId", OTHER_TEAM_ID).await() }
    assertDenied { mission.update("teamId", null).await() }
  }

  // ── A mission written after the fact (#1122) ──

  /**
   * A mission written after the fact keeps the assignees it is created with, by the organizer as by
   * the team's manager: recording a shift already over, so its volunteers show in the attendance,
   * is allowed on purpose, by the app and the rules alike (#1122).
   */
  @Test
  fun create_ofAMissionAlreadyOver_keepsItsAssignees() = emulatorTest {
    for (author in listOf(organizer, manager)) {
      val created = missionThroughRepository(startAt = LONG_AGO, author = author)

      assertEquals(listOf(member.uid), assigneesOnTheServer(created.id))
    }
  }

  @Test
  fun create_ofAMissionClosedByHand_keepsItsAssignees() = emulatorTest {
    for (author in listOf(organizer, manager)) {
      val created = missionThroughRepository(author = author, completed = true)

      assertEquals(listOf(member.uid), assigneesOnTheServer(created.id))
    }
  }

  /** From its very end by the server's clock, the mission is completed, and still allowed. */
  @Test
  fun create_ofAMissionEndingAtTheServersTime_keepsItsAssignees() = emulatorTest {
    for (author in listOf(organizer, manager)) {
      signIn(author)
      val created = newMission()
      created
          .set(
              mission(TEAM_ID, member.uid) +
                  mapOf("startAt" to Timestamp(Date(0)), "endAt" to FieldValue.serverTimestamp())
          )
          .await()

      assertEquals(listOf(member.uid), assigneesOnTheServer(created.id))
    }
  }

  // ── The organizer's assignments (#753) ──

  @Test
  fun create_byTheOrganizerAboveTheNeed_isDenied() = emulatorTest {
    signIn(organizer)

    // Participants all, so only the need refuses it.
    assertDenied {
      newMission().set(mission(TEAM_ID, member.uid, manager.uid, otherManager.uid)).await()
    }
    // A mission that declares no need has one of zero, so even a single assignee is above it.
    assertDenied { newMission().set(mission(TEAM_ID, member.uid) - "volunteersNeeded").await() }
  }

  @Test
  fun create_byTheOrganizerListingSomeoneTwice_isDenied() = emulatorTest {
    signIn(organizer)

    assertDenied { newMission().set(mission(TEAM_ID, member.uid, member.uid)).await() }
  }

  @Test
  fun create_byTheOrganizerWithinTheNeed_isAllowed() = emulatorTest {
    signIn(organizer)
    val assigned = newMission()
    val atTheNeed = newMission()
    val unassigned = newMission()

    assigned.set(mission(TEAM_ID, member.uid)).await()
    // Exactly as many as the mission needs still fits, so the bound stays inclusive.
    atTheNeed.set(mission(TEAM_ID, member.uid) + ("volunteersNeeded" to 1)).await()
    // A mission written with nobody on it needs no volunteersNeeded to be bounded by.
    unassigned.set(mission(TEAM_ID) - "volunteersNeeded").await()

    assertTrue(assigned.get(Source.SERVER).await().exists())
    assertTrue(atTheNeed.get(Source.SERVER).await().exists())
    assertTrue(unassigned.get(Source.SERVER).await().exists())
  }

  @Test
  fun update_byTheOrganizerAboveTheNeed_isDenied() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID, member.uid)

    // Participants all, so only the need refuses it.
    assertDenied {
      mission.update("assigneeIds", listOf(member.uid, manager.uid, otherManager.uid)).await()
    }
  }

  // ── Only the event's participants are added by the organizer (#1121) ──

  @Test
  fun create_byTheOrganizerAssigningAParticipantOrThemself_isAllowed() = emulatorTest {
    signIn(organizer)
    val mission = newMission()

    mission.set(mission(TEAM_ID, member.uid, organizer.uid)).await()

    assertEquals(
        listOf(member.uid, organizer.uid),
        mission.get(Source.SERVER).await().get("assigneeIds"),
    )
  }

  @Test
  fun create_byTheOrganizerAssigningSomeoneWhoNeverJoined_isDenied() = emulatorTest {
    signIn(organizer)

    assertDenied { newMission().set(mission(TEAM_ID, formerMember.uid)).await() }
    assertDenied { newMission().set(mission(TEAM_ID, member.uid, formerMember.uid)).await() }
  }

  @Test
  fun update_byTheOrganizerAddingAParticipant_isAllowed() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID)

    mission.update("assigneeIds", listOf(member.uid)).await()

    assertEquals(listOf(member.uid), mission.get(Source.SERVER).await().get("assigneeIds"))
  }

  @Test
  fun update_byTheOrganizerAddingSomeoneWhoNeverJoined_isDenied() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID)

    assertDenied { mission.update("assigneeIds", listOf(formerMember.uid)).await() }
  }

  @Test
  fun update_byTheOrganizerAddingSomeoneWhoLeftTheEvent_isDenied() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID)
    signIn(member)
    MembershipRequestRepositoryFirestore(db, auth).withdraw(eventId, member.uid)
    signIn(organizer)

    assertDenied { mission.update("assigneeIds", listOf(member.uid)).await() }
  }

  @Test
  fun update_byTheOrganizerKeepingSomeoneWhoNeverJoined_isAllowed() = emulatorTest {
    // Assigned before #1121: they may stay while a participant is added. Taking them off is
    // covered by the removals above.
    val mission = storedMission(mission(TEAM_ID, formerMember.uid))
    signIn(organizer)

    mission.update("assigneeIds", listOf(formerMember.uid, member.uid)).await()

    assertEquals(
        listOf(formerMember.uid, member.uid),
        mission.get(Source.SERVER).await().get("assigneeIds"),
    )
  }

  @Test
  fun updateAssignees_byTheOrganizer_addingSomeoneWhoLeftTheEvent_writesNothing() = emulatorTest {
    // As a save sent after the cleanup that took them off: the mission keeps its assignees, and
    // nobody is told.
    val created = missionThroughRepository(assigneeIds = listOf(manager.uid))
    signIn(member)
    MembershipRequestRepositoryFirestore(db, auth).withdraw(eventId, member.uid)
    val before = inboxOf(member).size

    signIn(organizer)
    assertDeniedByTheRepository {
      missions.updateAssignees(eventId, created.id, listOf(manager.uid, member.uid))
    }

    assertEquals(listOf(manager.uid), missions.getMission(eventId, created.id)?.assigneeIds)
    assertEquals(before, inboxOf(member).size)
  }

  @Test
  fun update_byTheOrganizerListingSomeoneTwice_isDenied() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID)

    assertDenied { mission.update("assigneeIds", listOf(member.uid, member.uid)).await() }
  }

  @Test
  fun update_addingToAMissionClosedByHand_isDenied() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID)
    mission.update("completed", true).await()

    assertDenied { mission.update("assigneeIds", FieldValue.arrayUnion(member.uid)).await() }
  }

  @Test
  fun update_addingToAMissionPastItsEnd_isDenied() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID, endAt = Timestamp(Date(0)))

    assertDenied { mission.update("assigneeIds", FieldValue.arrayUnion(member.uid)).await() }
    // Nor through the manager's branch.
    signIn(manager)
    assertDenied { mission.update("assigneeIds", FieldValue.arrayUnion(member.uid)).await() }
  }

  @Test
  fun update_addingWhileClosingIt_isDenied() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID)

    assertDenied {
      mission
          .update(mapOf("completed" to true, "assigneeIds" to FieldValue.arrayUnion(member.uid)))
          .await()
    }
  }

  @Test
  fun update_byTheOrganizerRemovingFromACompletedMission_isAllowed() = emulatorTest {
    val mission = missionByOrganizer(TEAM_ID, member.uid, endAt = Timestamp(Date(0)))
    mission.update("completed", true).await()

    // As a move to another team takes a volunteer off their missions.
    mission.update("assigneeIds", FieldValue.arrayRemove(member.uid)).await()

    assertEquals(emptyList<String>(), mission.get(Source.SERVER).await().get("assigneeIds"))
  }

  @Test
  fun update_removingFromAMissionAboveItsNeed_isAllowed() = emulatorTest {
    // Written above its need by an older app or from outside it, as an admin: it can still shrink.
    val mission = newMission()
    FirestoreEmulatorAdmin.createDocument(
        mission.path,
        mission(TEAM_ID, "volunteer-a", "volunteer-b", "volunteer-c"),
    )
    signIn(organizer)

    mission.update("assigneeIds", listOf("volunteer-a", "volunteer-b")).await()

    assertEquals(
        listOf("volunteer-a", "volunteer-b"),
        mission.get(Source.SERVER).await().get("assigneeIds"),
    )
  }

  /**
   * Creates the event, owned by [organizer], with the two teams its volunteers apply to. The teams
   * are complete, so the team repository can read them.
   */
  private suspend fun event(): String {
    signIn(organizer)
    val event = db.collection(EventSchema.COLLECTION).document()
    paths += event.path
    paths += "eventParticipants/${event.id}"
    // The title is what the notifications of updateAssignees name the event by (#617).
    event
        .set(mapOf(EventSchema.ORGANIZER_ID to organizer.uid, EventSchema.TITLE to "Food bank"))
        .await()
    listOf(TEAM_ID, OTHER_TEAM_ID).forEach { teamId ->
      val team = event.collection("teams").document(teamId)
      paths += listOf(team.path, team.publicCard().path)
      team.setTeam(
          Team(
                  eventId = event.id,
                  name = teamId,
                  description = "The $teamId team",
                  icon = "wine",
                  createdAt = Instant.EPOCH,
              )
              .toFirestoreMap()
      )
    }
    return event.id
  }

  /**
   * Makes [user] a participant and a member of [teamId] through the real flow: they apply, the
   * organizer accepts. The manager reads the missions of the event as a participant.
   */
  private suspend fun accept(user: Account, teamId: String) {
    val requests = MembershipRequestRepositoryFirestore(db, auth)
    signIn(user)
    paths += "${EventSchema.COLLECTION}/$eventId/membershipRequests/${user.uid}"
    requests.apply(
        eventId,
        MembershipRequest(
            userId = user.uid,
            teamId = teamId,
            availability = listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(3600))),
            createdAt = Instant.EPOCH,
        ),
    )
    signIn(organizer)
    requests.accept(eventId, user.uid)
  }

  /**
   * The `location` field of a mission, as the rules take it: an address with the coordinates given,
   * both null for a place kept by its address alone.
   */
  private fun locatedAt(
      latitude: Any?,
      longitude: Any?,
      address: String = "Rue de Lausanne 1, 1201 Genève",
  ) = "location" to mapOf("address" to address, "latitude" to latitude, "longitude" to longitude)

  /** Creates a mission of [TEAM_ID] held at [locatedAt], as the signed-in user. */
  private suspend fun createLocated(
      latitude: Any?,
      longitude: Any?,
      address: String = "Rue de Lausanne 1, 1201 Genève",
  ) {
    newMission().set(mission(TEAM_ID) + locatedAt(latitude, longitude, address)).await()
  }

  private suspend fun missionByOrganizer(
      teamId: String?,
      vararg assigneeIds: String,
      endAt: Timestamp? = null,
  ): DocumentReference {
    signIn(organizer)
    return newMission().also { it.set(mission(teamId, *assigneeIds, endAt = endAt)).await() }
  }

  /**
   * A new mission holding [fields], stored as an admin, as one assigned before the rules checked
   * the participants (#1121) could be.
   */
  private suspend fun storedMission(fields: Map<String, Any?>): DocumentReference =
      newMission().also { FirestoreEmulatorAdmin.createDocument(it.path, fields) }

  /**
   * The fields the rules look at, plus a title for the updates that change something else. With no
   * [endAt], the mission never ends for the rules.
   */
  private fun mission(
      teamId: String?,
      vararg assigneeIds: String,
      endAt: Timestamp? = null,
  ): Map<String, Any?> =
      mapOf(
          "title" to "Accueil",
          "teamId" to teamId,
          "volunteersNeeded" to 2,
          "assigneeIds" to assigneeIds.toList(),
          "completed" to false,
      ) + listOfNotNull(endAt?.let { "endAt" to it })

  /**
   * A complete mission of [TEAM_ID], created by [author], the organizer by default, assigned to
   * [assigneeIds], [member] by default, starting at [startAt], in 2030 by default, and closed by
   * hand from the start when [completed].
   */
  private suspend fun missionThroughRepository(
      assigneeIds: List<String> = listOf(member.uid),
      startAt: Instant = Instant.parse("2030-06-20T12:00:00Z"),
      author: Account = organizer,
      completed: Boolean = false,
  ): Mission {
    signIn(author)
    return missions
        .createMission(
            Mission(
                eventId = eventId,
                title = "Trier les dons alimentaires",
                description = "Trier les produits collectés.",
                teamId = TEAM_ID,
                volunteersNeeded = 2,
                startAt = startAt,
                endAt = startAt.plus(Duration.ofMinutes(90)),
                assigneeIds = assigneeIds,
                createdAt = Instant.parse("2030-05-02T08:15:00Z"),
                completed = completed,
            )
        )
        .value
        .also { paths += "${EventSchema.COLLECTION}/$eventId/missions/${it.id}" }
  }

  /** The assignees of the mission [missionId], read from the server by the organizer. */
  private suspend fun assigneesOnTheServer(missionId: String): Any? {
    signIn(organizer)
    return db.collection(EventSchema.COLLECTION)
        .document(eventId)
        .collection("missions")
        .document(missionId)
        .get(Source.SERVER)
        .await()
        .get("assigneeIds")
  }

  /** The inbox of [owner], read from the server signed in as them; its documents are cleaned up. */
  private suspend fun inboxOf(owner: Account): List<InboxNotification> {
    signIn(owner)
    val documents = InboxDocs.inbox(db, owner.uid).get(Source.SERVER).await().documents
    paths += documents.map { it.reference.path }
    return documents.mapNotNull { it.toInboxNotification() }
  }

  private suspend fun assertDeniedByTheRepository(block: suspend () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()
    assertTrue(
        "expected a permission denial, but was: $failure",
        failure is MissionRepositoryException.PermissionDenied,
    )
  }

  private fun newMission(): DocumentReference =
      db.collection(EventSchema.COLLECTION)
          .document(eventId)
          .collection("missions")
          .document()
          .also { paths += it.path }

  private suspend fun account() = createTestAccount("rules").also { accounts += it }

  private companion object {
    const val TEAM_ID = "team-logistics"
    const val OTHER_TEAM_ID = "team-welcome"

    /** When a mission written after the fact starts: long over by any clock. */
    val LONG_AGO: Instant = Instant.parse("2020-06-20T12:00:00Z")
  }
}
