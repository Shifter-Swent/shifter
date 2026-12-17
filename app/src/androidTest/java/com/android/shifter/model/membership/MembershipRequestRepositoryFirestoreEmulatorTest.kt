// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.membership

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.Account
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.createTestAccount
import com.swent.shifter.firebase.deleteTeam
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.publicCard
import com.swent.shifter.firebase.publicSlot
import com.swent.shifter.firebase.setTeam
import com.swent.shifter.firebase.signIn
import com.swent.shifter.firebase.step
import com.swent.shifter.model.Synced
import com.swent.shifter.model.checkin.CheckInMethod.MANAGER
import com.swent.shifter.model.checkin.FirestoreCheckInRepository
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.FirestoreEventRepository
import com.swent.shifter.model.mission.FirestoreMissionRepository
import com.swent.shifter.model.mission.MissionRepositoryException
import com.swent.shifter.model.notification.InboxDocs
import com.swent.shifter.model.notification.InboxNotification
import com.swent.shifter.model.notification.NotificationData
import com.swent.shifter.model.notification.NotificationKind
import com.swent.shifter.model.notification.toInboxNotification
import com.swent.shifter.model.shift.ShiftSchema
import com.swent.shifter.model.team.FirestoreTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.toFirestoreMap
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MembershipRequestRepositoryFirestoreEmulatorTest {
  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val repository = MembershipRequestRepositoryFirestore(db, auth)
  private val teamRepository = FirestoreTeamRepository(db, auth)
  private val missionRepository = FirestoreMissionRepository(db, auth)
  private val checkInRepository = FirestoreCheckInRepository(db, auth)
  private val paths = mutableSetOf<String>()
  /** Every account a test creates, whose inbox the cleanup empties. */
  private val accounts = mutableListOf<Account>()
  private lateinit var organizer: Account
  private lateinit var volunteer: Account

  @Before
  fun setUp() = emulatorTest {
    organizer = account()
    volunteer = account()
  }

  @After
  fun cleanUp() = emulatorTest {
    try {
      step("cleanup") {
        // A decision notifies the volunteer and the manager: their inboxes are cleaned up too.
        accounts.forEach { inboxOf(it) }
        paths.forEach { FirestoreEmulatorAdmin.deleteDocument(it) }
      }
    } finally {
      auth.signOut()
    }
  }

  @Test
  fun accept_createsParticipantsAndPreservesOthersWithoutDuplicates() = emulatorTest {
    val eventId = event()
    val pending = apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    assertEquals(listOf(volunteer.uid), participantIds(eventId))
    val other = account()
    apply(eventId, other)
    signIn(organizer)
    repository.accept(eventId, other.uid)
    repository.accept(eventId, volunteer.uid)
    assertEquals(listOf(volunteer.uid, other.uid), participantIds(eventId))
    assertEquals(listOf(volunteer.uid, other.uid), memberIds(eventId, TEAM_ID))
    assertEquals(emptyList<String>(), memberIds(eventId, OTHER_TEAM_ID))
    val accepted = pending.copy(status = MembershipRequestStatus.ACCEPTED)
    assertEquals(
        accepted,
        repository.getMembershipRequestsByEId(eventId).first { it.userId == volunteer.uid },
    )
    signIn(volunteer)
    assertEquals(accepted, repository.apply(eventId, request(volunteer)))
  }

  @Test
  fun accept_dropsOneAcceptanceInTheVolunteersInbox() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    // Accepted again: nothing new to tell.
    repository.accept(eventId, volunteer.uid)

    val received = inboxOf(volunteer).single()
    assertDecision(eventId, NotificationData.Value.ACCEPTED, received)
  }

  @Test
  fun reject_dropsOneRejectionInTheVolunteersInbox() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.reject(eventId, volunteer.uid)
    // Rejected again: nothing new to tell.
    repository.reject(eventId, volunteer.uid)

    val received = inboxOf(volunteer).single()
    assertDecision(eventId, NotificationData.Value.REJECTED, received)
  }

  @Test
  fun apply_dropsOneApplicationInTheOrganizersInbox() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    // Applied again: the request already exists, nothing new to tell.
    apply(eventId, volunteer)

    val received = inboxOf(organizer).single()
    assertEquals(NotificationKind.NEW_APPLICATION, received.kind)
    assertEquals(eventId, received.eventId)
    assertEquals(EVENT_TITLE, received.eventTitle)
    assertEquals(volunteer.uid, received.senderId)
  }

  @Test
  fun apply_byTheOrganizer_dropsNothingInTheirOwnInbox() = emulatorTest {
    val eventId = event()

    apply(eventId, organizer)

    assertEquals(emptyList<InboxNotification>(), inboxOf(organizer))
  }

  @Test
  fun decisions_canBeReversedWithoutLosingRequestsOrOtherParticipants() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10)
    val pending = applyWithShifts(eventId, SHIFT_10)
    val other = account()
    apply(eventId, other)
    signIn(organizer)
    repository.accept(eventId, other.uid)
    repository.accept(eventId, volunteer.uid)
    repository.reject(eventId, volunteer.uid)
    repository.reject(eventId, volunteer.uid)
    assertEquals(
        pending.copy(status = MembershipRequestStatus.REJECTED),
        requestRef(eventId, volunteer).get(Source.SERVER).await().toMembershipRequest(),
    )
    assertEquals(listOf(other.uid), participantIds(eventId))
    assertEquals(listOf(other.uid), memberIds(eventId, TEAM_ID))
    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_10))
    repository.accept(eventId, volunteer.uid)
    repository.accept(eventId, volunteer.uid)
    assertEquals(listOf(other.uid, volunteer.uid), participantIds(eventId))
    assertEquals(listOf(other.uid, volunteer.uid), memberIds(eventId, TEAM_ID))
    // Accepted again, the volunteer gets back the shift the rejection took them out of (#200).
    assertEquals(listOf(volunteer.uid), volunteerIds(eventId, SHIFT_10))
    assertEquals(
        pending.copy(status = MembershipRequestStatus.ACCEPTED),
        requestRef(eventId, volunteer).get(Source.SERVER).await().toMembershipRequest(),
    )
  }

  // ── Undoing a rejection (#200) ──

  @Test
  fun undoRejection_ofARejectedRequest_makesItPendingAndRejoinsItsShifts() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10, SHIFT_12, SHIFT_14)
    val pending = applyWithShifts(eventId, SHIFT_10, SHIFT_12, SHIFT_14)
    signIn(organizer)
    repository.reject(eventId, volunteer.uid)
    closeShift(eventId, SHIFT_14)

    repository.undoRejection(eventId, volunteer.uid)

    assertEquals(
        pending,
        requestRef(eventId, volunteer).get(Source.SERVER).await().toMembershipRequest(),
    )
    assertEquals(listOf(volunteer.uid), volunteerIds(eventId, SHIFT_10))
    assertEquals(listOf(volunteer.uid), volunteerIds(eventId, SHIFT_12))
    // Still out of the event and its team, until accepted; and free to withdraw again.
    assertEquals(emptyList<String>(), participantIds(eventId))
    assertEquals(emptyList<String>(), memberIds(eventId, TEAM_ID))
    signIn(volunteer)
    repository.withdraw(eventId, volunteer.uid)
    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_10))
  }

  @Test
  fun undoRejection_byTheVolunteerOrAnotherUser_isDenied() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.reject(eventId, volunteer.uid)

    signIn(volunteer)
    assertDenied { repository.undoRejection(eventId, volunteer.uid) }
    signIn(account())
    assertDenied { repository.undoRejection(eventId, volunteer.uid) }

    signIn(organizer)
    assertEquals(
        MembershipRequestStatus.REJECTED,
        repository.getMembershipRequest(eventId, volunteer.uid)?.status,
    )
  }

  @Test
  fun undoRejection_ofAnAcceptedRequest_failsWithConflict() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)

    repository.accept(eventId, volunteer.uid)
    assertConflict(MembershipRequestStatus.ACCEPTED) {
      repository.undoRejection(eventId, volunteer.uid)
    }

    assertEquals(listOf(volunteer.uid), participantIds(eventId))
  }

  @Test
  fun undoRejection_repeated_succeedsAndThenTheRequestCanBeAccepted() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.reject(eventId, volunteer.uid, MembershipRequestStatus.PENDING)

    repository.undoRejection(eventId, volunteer.uid)
    // A second undo, as after a lost answer, writes nothing the rules would refuse.
    repository.undoRejection(eventId, volunteer.uid)
    repository.accept(eventId, volunteer.uid, MembershipRequestStatus.PENDING)

    assertEquals(
        MembershipRequestStatus.ACCEPTED,
        repository.getMembershipRequest(eventId, volunteer.uid)?.status,
    )
    assertEquals(listOf(volunteer.uid), participantIds(eventId))
  }

  @Test
  fun accept_ofARequestRejectedMeanwhile_failsWithConflict() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.reject(eventId, volunteer.uid)

    assertConflict(MembershipRequestStatus.REJECTED) {
      repository.accept(eventId, volunteer.uid, MembershipRequestStatus.PENDING)
    }

    assertEquals(
        MembershipRequestStatus.REJECTED,
        repository.getMembershipRequest(eventId, volunteer.uid)?.status,
    )
    assertEquals(emptyList<String>(), participantIds(eventId))
  }

  @Test
  fun reject_ofARequestAcceptedMeanwhile_failsWithConflict() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)

    assertConflict(MembershipRequestStatus.ACCEPTED) {
      repository.reject(eventId, volunteer.uid, MembershipRequestStatus.PENDING)
    }
    // The same decision taken twice is no conflict.
    repository.accept(eventId, volunteer.uid, MembershipRequestStatus.PENDING)

    assertEquals(listOf(volunteer.uid), participantIds(eventId))
  }

  @Test
  fun undoRejection_onceTheEventHasEnded_isDenied() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.reject(eventId, volunteer.uid)
    endAt(eventId, Instant.now().minusSeconds(3_600))

    assertDenied { repository.undoRejection(eventId, volunteer.uid) }
  }

  @Test
  fun reject_withPendingRequest_createsEmptyParticipantsAndPreservesTheRequest() = emulatorTest {
    val eventId = event()
    val pending = apply(eventId, volunteer)
    signIn(organizer)
    repository.reject(eventId, volunteer.uid)
    repository.reject(eventId, volunteer.uid)
    assertEquals(emptyList<String>(), participantIds(eventId))
    assertEquals(
        pending.copy(status = MembershipRequestStatus.REJECTED),
        requestRef(eventId, volunteer).get(Source.SERVER).await().toMembershipRequest(),
    )
    repository.accept(eventId, volunteer.uid)
    assertEquals(listOf(volunteer.uid), participantIds(eventId))
  }

  @Test
  fun reject_onceTheRequestedTeamIsDeleted_stillWorks() = emulatorTest {
    val eventId = event()
    val pending = apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    team(eventId, TEAM_ID).deleteTeam()

    repository.reject(eventId, volunteer.uid)

    assertEquals(emptyList<String>(), participantIds(eventId))
    assertFalse(team(eventId, TEAM_ID).get(Source.SERVER).await().exists())
    assertEquals(
        pending.copy(status = MembershipRequestStatus.REJECTED),
        requestRef(eventId, volunteer).get(Source.SERVER).await().toMembershipRequest(),
    )
  }

  @Test
  fun reject_requiresConsistentStatusAndParticipantRemoval() = emulatorTest {
    val eventId = event()
    val pending = apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    assertDenied { requestRef(eventId, volunteer).update("status", "REJECTED").await() }
    assertDenied {
      participants(eventId).update("participantIds", FieldValue.arrayRemove(volunteer.uid)).await()
    }
    // Rejecting must also take the volunteer out of their team.
    assertDenied {
      db.batch()
          .update(requestRef(eventId, volunteer), "status", "REJECTED")
          .update(participants(eventId), "participantIds", FieldValue.arrayRemove(volunteer.uid))
          .commit()
          .await()
    }
    assertEquals(listOf(volunteer.uid), participantIds(eventId))
    assertEquals(listOf(volunteer.uid), memberIds(eventId, TEAM_ID))
    assertEquals(
        pending.copy(status = MembershipRequestStatus.ACCEPTED),
        requestRef(eventId, volunteer).get(Source.SERVER).await().toMembershipRequest(),
    )
  }

  @Test
  fun decisions_onAMissingRequest_doNotCreateParticipants() = emulatorTest {
    val eventId = event()
    signIn(organizer)
    for (decision in
        listOf<suspend () -> Unit>(
            { repository.accept(eventId, volunteer.uid) },
            { repository.reject(eventId, volunteer.uid) },
        )) {
      val failure = runCatching { decision() }.exceptionOrNull()
      assertTrue(
          "Expected an unknown request, got $failure",
          failure is MembershipRequestRepositoryException.Unknown,
      )
    }
    assertFalse(participants(eventId).get(Source.SERVER).await().exists())
    assertEquals(emptyList<String>(), memberIds(eventId, TEAM_ID))
  }

  @Test
  fun queries_findOwnRequestsAcrossEventsAndLetTheOrganizerListEventRequests() = emulatorTest {
    val first = event()
    val second = event()
    val unrelated = event()
    val one = apply(first, volunteer)
    val two = apply(second, volunteer, OTHER_TEAM_ID)
    val other = account()
    apply(unrelated, other)
    signIn(volunteer)
    assertEquals(
        mapOf(first to one, second to two),
        repository.getMembershipRequestsByUId(volunteer.uid),
    )
    assertDenied { repository.getMembershipRequestsByUId(other.uid) }
    assertDenied { repository.getMembershipRequestsByEId(unrelated) }
    signIn(organizer)
    assertEquals(listOf(one), repository.getMembershipRequestsByEId(first))
    assertTrue(repository.getMembershipRequestsByEId(event()).isEmpty())
  }

  @Test
  fun observeMembershipRequestsByEId_emitsAgainWhenARequestIsDecidedThenRemoved() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    val statuses = mutableListOf<MembershipRequestStatus>()

    // Rejects the request once the listener has emitted it, then deletes it, as a withdrawal does,
    // once the listener has seen the rejection, and waits for the listener to see the list empty.
    repository
        .observeMembershipRequestsByEId(eventId)
        .onEach { requests ->
          val status = requests.singleOrNull()?.status ?: return@onEach
          statuses += status
          when (status) {
            MembershipRequestStatus.PENDING -> repository.reject(eventId, volunteer.uid)
            MembershipRequestStatus.REJECTED ->
                FirestoreEmulatorAdmin.deleteDocument(requestRef(eventId, volunteer).path)
            MembershipRequestStatus.ACCEPTED -> Unit
          }
        }
        .first { it.isEmpty() }

    assertEquals(
        listOf(MembershipRequestStatus.PENDING, MembershipRequestStatus.REJECTED),
        statuses.distinct(),
    )
  }

  @Test
  fun observeMembershipRequestsByEId_isDeniedToAVolunteer() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)

    // Collects until the flow ends: the listener may first emit the request this client just wrote,
    // from its local cache, before the server's refusal closes the flow.
    val failure = runCatching { repository.observeMembershipRequestsByEId(eventId).collect {} }

    assertDenied { failure.getOrThrow() }
  }

  @Test
  fun observeMembershipRequestsByUId_emitsAgainWhenARequestIsDecided() = emulatorTest {
    val eventId = event()
    val pending = apply(eventId, volunteer)
    val path = requestRef(eventId, volunteer).path
    var decided = false

    // Accepts the request once the volunteer's listener has seen it pending. As an admin, which
    // cannot overwrite a document: signing the organizer in would get the listener denied.
    val requests =
        repository
            .observeMembershipRequestsByUId(volunteer.uid)
            .onEach { requests ->
              if (!decided && requests.value[eventId]?.status == MembershipRequestStatus.PENDING) {
                decided = true
                FirestoreEmulatorAdmin.deleteDocument(path)
                FirestoreEmulatorAdmin.createDocument(
                    path,
                    pending.copy(status = MembershipRequestStatus.ACCEPTED).toFirestoreMap(),
                )
              }
            }
            .first { it.value[eventId]?.status == MembershipRequestStatus.ACCEPTED }

    assertEquals(
        pending.copy(status = MembershipRequestStatus.ACCEPTED),
        requests.value[eventId],
    )
  }

  @Test
  fun observeMembershipRequestsByUId_offline_saysTheRequestsComeFromTheCacheUntilTheServerConfirms() =
      emulatorTest {
        val eventId = event()
        val pending = apply(eventId, volunteer)
        // Written as an admin, so never read on this phone: missing from its cache.
        val other = event()
        val otherPath = requestRef(other, volunteer).path
        paths += otherPath
        FirestoreEmulatorAdmin.createDocument(otherPath, pending.toFirestoreMap())
        // event() signed the organizer in: only the volunteer may follow their requests.
        signIn(volunteer)
        db.disableNetwork().await()
        try {
          val cached = mutableListOf<Synced<Map<String, MembershipRequest>>>()
          val confirmed =
              repository
                  .observeMembershipRequestsByUId(volunteer.uid)
                  .onEach {
                    if (it.fromCache) {
                      cached += it
                      db.enableNetwork().await()
                    }
                  }
                  .first { !it.fromCache }

          assertTrue("offline, the requests must come from the cache", cached.isNotEmpty())
          assertTrue(cached.none { other in it.value })
          assertEquals(mapOf(eventId to pending, other to pending), confirmed.value)
        } finally {
          db.enableNetwork().await()
        }
      }

  @Test
  fun observeMembershipRequestsByUId_skipsUnreadableRequests() = emulatorTest {
    val eventId = event()
    val pending = apply(eventId, volunteer)
    val malformed = event()
    val malformedPath = requestRef(malformed, volunteer).path
    // A collection group reaches a request at the top level too, which names no event.
    val orphanPath = "membershipRequests/${volunteer.uid}"
    paths += listOf(malformedPath, orphanPath)
    FirestoreEmulatorAdmin.createDocument(malformedPath, mapOf("userId" to volunteer.uid))
    FirestoreEmulatorAdmin.createDocument(orphanPath, pending.toFirestoreMap())
    // Only the server knows this one, so a list holding it is the server's, not the local cache's.
    val other = event()
    val otherPath = requestRef(other, volunteer).path
    paths += otherPath
    FirestoreEmulatorAdmin.createDocument(otherPath, pending.toFirestoreMap())
    // event() signed the organizer in: only the volunteer may follow their requests.
    signIn(volunteer)

    val requests =
        repository.observeMembershipRequestsByUId(volunteer.uid).first { other in it.value }.value

    assertEquals(mapOf(eventId to pending, other to pending), requests)
  }

  @Test
  fun observeMembershipRequestsByUId_isDeniedForAnotherUser() = emulatorTest {
    apply(event(), volunteer)
    signIn(organizer)

    // Collects until the flow ends, as the listener only ends once the server refused it.
    val failure = runCatching {
      repository.observeMembershipRequestsByUId(volunteer.uid).collect {}
    }

    assertDenied { failure.getOrThrow() }
  }

  @Test
  fun volunteer_cannotDecideOrChangeOwnApplication() = emulatorTest {
    val eventId = event()
    val pending = apply(eventId, volunteer)
    assertDenied { repository.accept(eventId, volunteer.uid) }
    assertDenied { repository.reject(eventId, volunteer.uid) }
    assertDenied { requestRef(eventId, volunteer).update("teamId", OTHER_TEAM_ID).await() }
    assertDenied {
      participants(eventId).set(mapOf("participantIds" to listOf(volunteer.uid))).await()
    }
    assertEquals(
        pending,
        requestRef(eventId, volunteer).get(Source.SERVER).await().toMembershipRequest(),
    )
  }

  @Test
  fun withdraw_whenAccepted_keepsOtherParticipantsAndAllowsApplyingAgain() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    val other = account()
    apply(eventId, other)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    repository.accept(eventId, other.uid)
    signIn(volunteer)
    repository.withdraw(eventId, volunteer.uid)
    assertFalse(requestRef(eventId, volunteer).get(Source.SERVER).await().exists())
    assertTrue(repository.getMembershipRequestsByUId(volunteer.uid).isEmpty())
    assertEquals(MembershipRequestStatus.PENDING, apply(eventId, volunteer).status)
    // Only the organizer may read the participants.
    signIn(organizer)
    assertEquals(listOf(other.uid), participantIds(eventId))
    assertEquals(listOf(other.uid), memberIds(eventId, TEAM_ID))
  }

  @Test
  fun withdraw_byTheManagerOfTheirTeam_leavesItWithoutManager() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    teamRepository.setManager(eventId, TEAM_ID, volunteer.uid)
    assertEquals(listOf(TEAM_ID), managedTeams(eventId, volunteer))
    signIn(volunteer)

    repository.withdraw(eventId, volunteer.uid)

    // Only the organizer may read the participants.
    signIn(organizer)
    assertTeamLeftWithoutManager(eventId)
  }

  @Test
  fun withdraw_whenNoLongerInTheirTeam_stillWorks() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    // The organizer edits the team: the volunteer is neither a member nor its manager anymore.
    team(eventId, TEAM_ID).update("memberIds", FieldValue.arrayRemove(volunteer.uid)).await()
    signIn(volunteer)

    repository.withdraw(eventId, volunteer.uid)

    assertFalse(requestRef(eventId, volunteer).get(Source.SERVER).await().exists())
    // Only the organizer may read the participants.
    signIn(organizer)
    assertEquals(emptyList<String>(), participantIds(eventId))
  }

  @Test
  fun reject_ofTheManagerOfTheirTeam_leavesItWithoutManager() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    teamRepository.setManager(eventId, TEAM_ID, volunteer.uid)
    assertEquals(listOf(TEAM_ID), managedTeams(eventId, volunteer))

    repository.reject(eventId, volunteer.uid)

    assertTeamLeftWithoutManager(eventId)
  }

  @Test
  fun withdraw_whenPending_createsNoParticipants() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    repository.withdraw(eventId, volunteer.uid)
    repository.withdraw(eventId, volunteer.uid)
    assertFalse(requestRef(eventId, volunteer).get(Source.SERVER).await().exists())
    signIn(organizer)
    assertFalse(participants(eventId).get(Source.SERVER).await().exists())
  }

  @Test
  fun withdrawAndApply_whenRejected_areDenied() = emulatorTest {
    val eventId = event()
    val pending = apply(eventId, volunteer)
    signIn(organizer)
    repository.reject(eventId, volunteer.uid)
    signIn(volunteer)
    assertDenied { repository.withdraw(eventId, volunteer.uid) }
    assertDenied { requestRef(eventId, volunteer).delete().await() }
    assertDenied { requestRef(eventId, volunteer).set(pending.toFirestoreMap()).await() }
    assertEquals(MembershipRequestStatus.REJECTED, apply(eventId, volunteer).status)
    assertEquals(
        pending.copy(status = MembershipRequestStatus.REJECTED),
        requestRef(eventId, volunteer).get(Source.SERVER).await().toMembershipRequest(),
    )
  }

  @Test
  fun withdraw_needsBothWritesAndOnlyTheVolunteerThemself() = emulatorTest {
    val eventId = event()
    val pending = apply(eventId, volunteer)
    val other = account()
    apply(eventId, other)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    repository.accept(eventId, other.uid)
    signIn(volunteer)
    assertDenied { requestRef(eventId, volunteer).delete().await() }
    assertDenied {
      participants(eventId).update("participantIds", FieldValue.arrayRemove(volunteer.uid)).await()
    }
    // Leaving the event must also mean leaving the team.
    assertDenied {
      db.batch()
          .delete(requestRef(eventId, volunteer))
          .update(participants(eventId), "participantIds", FieldValue.arrayRemove(volunteer.uid))
          .commit()
          .await()
    }
    assertDenied { repository.withdraw(eventId, other.uid) }
    signIn(organizer)
    assertDenied { repository.withdraw(eventId, volunteer.uid) }
    assertEquals(listOf(volunteer.uid, other.uid), participantIds(eventId))
    assertEquals(listOf(volunteer.uid, other.uid), memberIds(eventId, TEAM_ID))
    assertEquals(
        pending.copy(status = MembershipRequestStatus.ACCEPTED),
        requestRef(eventId, volunteer).get(Source.SERVER).await().toMembershipRequest(),
    )
  }

  @Test
  fun organizer_cannotAlterRequestFieldsResetStatusOrDeleteRequest() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    val ref = requestRef(eventId, volunteer)
    assertDenied { ref.update("userId", organizer.uid).await() }
    assertDenied { ref.update("availability", emptyList<Any>()).await() }
    assertDenied { ref.update("status", "INVALID").await() }
    // Only a rejection is undone (#200): an accepted request never goes back to pending.
    repository.accept(eventId, volunteer.uid)
    assertDenied { ref.update("status", "PENDING").await() }
    assertDenied { ref.delete().await() }
  }

  @Test
  fun accept_requiresBothWritesAndCannotAddUnacceptedUsers() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    val ref = requestRef(eventId, volunteer)
    assertDenied { ref.update("status", "ACCEPTED").await() }
    assertDenied {
      participants(eventId).set(mapOf("participantIds" to listOf(volunteer.uid))).await()
    }
    // Accepting must also add the volunteer to the team they applied to, and only to that one.
    assertDenied {
      db.batch()
          .update(ref, "status", "ACCEPTED")
          .set(participants(eventId), mapOf("participantIds" to listOf(volunteer.uid)))
          .commit()
          .await()
    }
    assertDenied {
      db.batch()
          .update(ref, "status", "ACCEPTED")
          .set(participants(eventId), mapOf("participantIds" to listOf(volunteer.uid)))
          .update(team(eventId, OTHER_TEAM_ID), "memberIds", FieldValue.arrayUnion(volunteer.uid))
          .commit()
          .await()
    }
    assertEquals("PENDING", ref.get(Source.SERVER).await().getString("status"))
    assertFalse(participants(eventId).get(Source.SERVER).await().exists())
    repository.accept(eventId, volunteer.uid)
    assertDenied {
      participants(eventId).update("participantIds", FieldValue.arrayUnion("stranger")).await()
    }
    assertDenied { participants(eventId).update("participantIds", emptyList<String>()).await() }
    assertDenied {
      participants(eventId).update("participantIds", listOf(volunteer.uid, volunteer.uid)).await()
    }
    assertDenied { participants(eventId).update("note", "unexpected").await() }
    assertDenied { participants(eventId).delete().await() }
    assertEquals(listOf(volunteer.uid), participantIds(eventId))
  }

  @Test
  fun getMembershipRequest_findsTheRequestOnlyForTheVolunteerAndTheOrganizer() = emulatorTest {
    val eventId = event()
    signIn(volunteer)
    assertNull(repository.getMembershipRequest(eventId, volunteer.uid))
    val sent = apply(eventId, volunteer)
    assertEquals(sent, repository.getMembershipRequest(eventId, volunteer.uid))
    signIn(organizer)
    assertEquals(sent, repository.getMembershipRequest(eventId, volunteer.uid))
    signIn(account())
    assertDenied { repository.getMembershipRequest(eventId, volunteer.uid) }
  }

  @Test
  fun unrelatedUser_cannotReadRequestsOrTakeOverEvent() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    val other = account()
    assertDenied { requestRef(eventId, volunteer).get(Source.SERVER).await() }
    assertDenied { repository.accept(eventId, volunteer.uid) }
    assertDenied { repository.reject(eventId, volunteer.uid) }
    val event = db.collection("events").document(eventId)
    assertDenied { event.update("organizerId", other.uid).await() }
    assertDenied { event.update("title", "changed").await() }
    assertDenied { event.delete().await() }
    assertDenied { event.set(mapOf("organizerId" to other.uid)).await() }
    signIn(organizer)
    assertDenied { event.update("organizerId", other.uid).await() }
    event.update("title", "Updated title").await()
    assertEquals("Updated title", event.get(Source.SERVER).await().getString("title"))
    // Marked first, as the deletion of an event must be (#799).
    event.update("deleting", true).await()
    event.delete().await()
  }

  @Test
  fun create_validatesOwnerEventStatusAndFields() = emulatorTest {
    val eventId = event()
    signIn(volunteer)
    assertDenied { repository.apply(eventId, request(organizer)) }
    assertDenied { repository.apply("missing-${UUID.randomUUID()}", request(volunteer)) }
    val ref = requestRef(eventId, volunteer)
    paths += ref.path
    val valid = request(volunteer).toFirestoreMap()
    for (invalid in
        listOf(
            valid + ("status" to "ACCEPTED"),
            valid + ("availability" to emptyList<Any>()),
            valid + ("unexpected" to true),
            valid - "createdAt",
            // Without a team, the field is absent (#1083): never null nor blank.
            valid + ("teamId" to null),
            valid + ("teamId" to ""),
            valid + ("teamId" to "missing-team"),
            valid + ("teamId" to listOf(TEAM_ID)),
            valid + ("preferredTeamIds" to listOf(TEAM_ID)),
        )) {
      assertDenied { ref.set(invalid).await() }
    }
    val bogusEvent = db.collection("events").document()
    paths += bogusEvent.path
    assertDenied { bogusEvent.set(mapOf("organizerId" to organizer.uid)).await() }
  }

  @Test
  fun signedOutUser_cannotReadOrWrite() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    auth.signOut()
    assertDenied { db.collection("events").document(eventId).get(Source.SERVER).await() }
    assertDenied { requestRef(eventId, volunteer).get(Source.SERVER).await() }
    assertDenied { participants(eventId).get(Source.SERVER).await() }
    assertDenied { repository.reject(eventId, volunteer.uid) }
    assertDenied { repository.accept(eventId, volunteer.uid) }
  }

  @Test
  fun apply_storesPendingRequestForEventFoundByJoinCode() = emulatorTest {
    signIn(organizer)
    val events = FirestoreEventRepository(db, FirestoreTeamRepository(db, auth))
    val event =
        events.createEvent(
            Event(
                organizerId = organizer.uid,
                title = "Lakeside",
                description = "A festival by the lake.",
                type = EventType.MUSIC,
                startAt = Instant.parse("2100-01-01T09:00:00Z"),
                endAt = Instant.parse("2100-01-01T18:00:00Z"),
                location = EventLocation("Lausanne"),
                createdAt = Instant.ofEpochSecond(500),
            )
        )
    paths += "events/${event.id}"
    createTeam(event.id, TEAM_ID)
    signIn(volunteer)
    val found = checkNotNull(events.getEventByJoinCode(event.joinCode))
    val sent = apply(found.id, volunteer)
    assertEquals(MembershipRequestStatus.PENDING, sent.status)
    assertEquals(
        sent,
        requestRef(found.id, volunteer).get(Source.SERVER).await().toMembershipRequest(),
    )
  }

  @Test
  fun apply_withExistingPendingRequest_returnsItWithoutChangingItsTeam() = emulatorTest {
    val eventId = event()
    val first = apply(eventId, volunteer)
    val second = repository.apply(eventId, request(volunteer, OTHER_TEAM_ID))
    assertEquals(first, second)
  }

  @Test
  fun moveToTeam_movesTheVolunteerAndTakesThemOffTheOldTeamsMissions() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    val oldMission = mission(eventId, TEAM_ID, volunteer)
    val generalMission = mission(eventId, null, volunteer)

    repository.moveToTeam(eventId, volunteer.uid, OTHER_TEAM_ID)

    assertEquals(emptyList<String>(), memberIds(eventId, TEAM_ID))
    assertEquals(listOf(volunteer.uid), memberIds(eventId, OTHER_TEAM_ID))
    assertEquals(OTHER_TEAM_ID, repository.getMembershipRequest(eventId, volunteer.uid)?.teamId)
    assertEquals(emptyList<String>(), assigneeIds(oldMission))
    // A mission of no team is not the old team's, so the volunteer stays on it.
    assertEquals(listOf(volunteer.uid), assigneeIds(generalMission))
    assertEquals(listOf(volunteer.uid), participantIds(eventId))
  }

  @Test
  fun withdraw_afterAMove_leavesTheNewTeam() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    repository.moveToTeam(eventId, volunteer.uid, OTHER_TEAM_ID)
    signIn(volunteer)

    repository.withdraw(eventId, volunteer.uid)

    signIn(organizer)
    assertEquals(emptyList<String>(), memberIds(eventId, OTHER_TEAM_ID))
    assertEquals(emptyList<String>(), participantIds(eventId))
  }

  @Test
  fun moveToTeam_onceTheirTeamIsDeleted_putsTheVolunteerIntoTheNewOne() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    team(eventId, TEAM_ID).deleteTeam()

    repository.moveToTeam(eventId, volunteer.uid, OTHER_TEAM_ID)

    assertEquals(listOf(volunteer.uid), memberIds(eventId, OTHER_TEAM_ID))
    assertFalse(team(eventId, TEAM_ID).get(Source.SERVER).await().exists())
  }

  @Test
  fun moveToTeam_byAnyoneButTheOrganizer_isDenied() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    val other = account()
    apply(eventId, other, OTHER_TEAM_ID)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    repository.accept(eventId, other.uid)
    teamRepository.setManager(eventId, OTHER_TEAM_ID, other.uid)

    // Neither the volunteer, nor a participant, even the manager of the team they would join:
    // through the repository, nor by writing the team of the request directly.
    for (user in listOf(volunteer, other)) {
      signIn(user)
      assertDenied { repository.moveToTeam(eventId, volunteer.uid, OTHER_TEAM_ID) }
      assertDenied { requestRef(eventId, volunteer).update("teamId", OTHER_TEAM_ID).await() }
    }
    signIn(organizer)
    // The organizer cannot change the team of a request without moving the volunteer.
    assertDenied { requestRef(eventId, volunteer).update("teamId", OTHER_TEAM_ID).await() }
    assertEquals(listOf(volunteer.uid), memberIds(eventId, TEAM_ID))
    assertEquals(TEAM_ID, repository.getMembershipRequest(eventId, volunteer.uid)?.teamId)
  }

  @Test
  fun moveToTeam_ofAManagerAPendingVolunteerOrToAMissingTeam_fails() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    assertUnknown { repository.moveToTeam(eventId, volunteer.uid, OTHER_TEAM_ID) }
    repository.accept(eventId, volunteer.uid)
    assertUnknown { repository.moveToTeam(eventId, volunteer.uid, "team-missing") }
    teamRepository.setManager(eventId, TEAM_ID, volunteer.uid)
    assertUnknown { repository.moveToTeam(eventId, volunteer.uid, OTHER_TEAM_ID) }
    assertEquals(emptyList<String>(), memberIds(eventId, OTHER_TEAM_ID))
    assertEquals(TEAM_ID, repository.getMembershipRequest(eventId, volunteer.uid)?.teamId)
  }

  @Test
  fun moveToTeam_keepsTheVolunteerOnTheMissionsTheyAlreadyWorked() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    val over =
        mission(eventId, TEAM_ID, volunteer, endAt = Timestamp(Instant.now().epochSecond - 60, 0))
    val closed = mission(eventId, TEAM_ID, volunteer, completed = true)
    val open = mission(eventId, TEAM_ID, volunteer)

    repository.moveToTeam(eventId, volunteer.uid, OTHER_TEAM_ID)

    // Their attendance is built from the assignees, so the missions they worked keep them.
    assertEquals(listOf(volunteer.uid), assigneeIds(over))
    assertEquals(listOf(volunteer.uid), assigneeIds(closed))
    assertEquals(emptyList<String>(), assigneeIds(open))
  }

  @Test
  fun moveToTeam_intoTheTeamTheirRequestNames_putsThemBackAmongItsMembers() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)

    // Already a member: nothing changes.
    repository.moveToTeam(eventId, volunteer.uid, TEAM_ID)
    assertEquals(listOf(volunteer.uid), memberIds(eventId, TEAM_ID))

    // Taken out of the team behind the request's back, as by removeMember: the move puts them back.
    team(eventId, TEAM_ID).update("memberIds", FieldValue.arrayRemove(volunteer.uid)).await()
    repository.moveToTeam(eventId, volunteer.uid, TEAM_ID)

    assertEquals(listOf(volunteer.uid), memberIds(eventId, TEAM_ID))
    assertEquals(emptyList<String>(), memberIds(eventId, OTHER_TEAM_ID))
    assertEquals(TEAM_ID, repository.getMembershipRequest(eventId, volunteer.uid)?.teamId)
  }

  @Test
  fun moveRule_deniesAPendingRequestAStatusChangeOrAManagerKeptOnTheOldTeam() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)

    // A pending request is not moved, even with the teams written as a move would.
    assertDenied { directMove(eventId) }

    repository.accept(eventId, volunteer.uid)
    // The status and the team cannot change in the same write.
    assertDenied {
      db.runBatch {
            it.update(
                requestRef(eventId, volunteer),
                mapOf("teamId" to OTHER_TEAM_ID, "status" to "REJECTED"),
            )
            it.update(team(eventId, TEAM_ID), "memberIds", FieldValue.arrayRemove(volunteer.uid))
            it.update(
                team(eventId, OTHER_TEAM_ID),
                "memberIds",
                FieldValue.arrayUnion(volunteer.uid),
            )
          }
          .await()
    }

    // A manager is not among the members of the team they lead, but still leaves it when moved.
    teamRepository.setManager(eventId, TEAM_ID, volunteer.uid)
    assertDenied { directMove(eventId) }
    assertEquals(TEAM_ID, repository.getMembershipRequest(eventId, volunteer.uid)?.teamId)
  }

  /**
   * An account deletion takes everything of the volunteer out of the event in one commit, and tells
   * nobody: their request, the participants, every team they are in or manage — including one the
   * request does not name — the positions shared with those teams, their shifts, and their entry in
   * the index of the event's managers.
   */
  @Test
  fun leaveEveryEvent_takesTheVolunteerOutOfTheEventWithoutTellingAnyone() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10)
    applyWithShifts(eventId, SHIFT_10)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    teamRepository.addMember(eventId, OTHER_TEAM_ID, volunteer.uid)
    teamRepository.setManager(eventId, OTHER_TEAM_ID, volunteer.uid)
    // Someone to tell: the manager of the team the volunteer is a member of, appointed among its
    // members as the repository requires, and before any change the deletion makes.
    val manager = account()
    signIn(organizer)
    teamRepository.addMember(eventId, TEAM_ID, manager.uid)
    teamRepository.setManager(eventId, TEAM_ID, manager.uid)
    sharePosition(eventId, TEAM_ID)
    tombstone(volunteer)
    // The application is already in the organizer's inbox and the acceptance in the volunteer's:
    // the deletion adds nothing to any of the three, rather than leaving them all empty.
    val toldBefore = inboxPathsOf(manager, organizer, volunteer)
    assertEquals("the application and the acceptance were told", 2, toldBefore.size)

    signIn(volunteer)
    repository.leaveEveryEvent(volunteer.uid)

    // The participants and the teams are the organizer's to read.
    val toldAfter = inboxPathsOf(manager, organizer, volunteer)
    signIn(organizer)
    assertFalse(requestRef(eventId, volunteer).get(Source.SERVER).await().exists())
    assertEquals(emptyList<String>(), participantIds(eventId))
    assertEquals(emptyList<String>(), memberIds(eventId, TEAM_ID))
    assertNull(team(eventId, OTHER_TEAM_ID).get(Source.SERVER).await().get("managerId"))
    assertNull(managedTeams(eventId, volunteer))
    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_10))
    // Read as an admin: a position is for the team's manager and its owner, not the organizer.
    assertFalse(FirestoreEmulatorAdmin.documentExists(position(eventId, TEAM_ID).path))
    assertEquals(toldBefore, toldAfter)
  }

  /**
   * The event a deletion only reaches through a mission its attendance preserves: no request is
   * left to delete with the participants, which the rules allow only while the account is being
   * deleted. Running it again then takes nothing out and still succeeds.
   */
  @Test
  fun leaveEveryEvent_ofAnEventReachedOnlyByAMission_takesTheVolunteerOffTheParticipants() =
      emulatorTest {
        val eventId = event()
        apply(eventId, volunteer)
        signIn(organizer)
        repository.accept(eventId, volunteer.uid)
        val path = mission(eventId, TEAM_ID, volunteer, completed = true)
        // The state an interrupted sweep leaves: no request, the participation still there.
        FirestoreEmulatorAdmin.deleteDocument(requestRef(eventId, volunteer).path)
        tombstone(volunteer)

        signIn(volunteer)
        val reached = missionRepository.assignedMissionEvents(volunteer.uid)
        repository.leaveEveryEvent(volunteer.uid, reached)
        repository.leaveEveryEvent(volunteer.uid, reached)

        signIn(organizer)
        assertEquals(setOf(eventId), reached)
        assertEquals(emptyList<String>(), participantIds(eventId))
        assertEquals(listOf(volunteer.uid), assigneeIds(path))
      }

  /**
   * An event the backend keeps refusing blocks itself, not the ones after it: an accepted request
   * left under an event that no longer exists, whose participants the rules let nobody write. The
   * other event is left all the same, and the call still fails, so a sweep never reports success
   * while an event is left behind.
   */
  @Test
  fun leaveEveryEvent_withAnEventTheBackendRefuses_leavesTheOthersAndStillFails() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    // Swept first: the collection group orders by path, and '-' sorts below every generated id.
    val gone = "0-deleted-${UUID.randomUUID()}"
    val orphan = "events/$gone/${MembershipRequestSchema.COLLECTION}/${volunteer.uid}"
    paths += orphan
    FirestoreEmulatorAdmin.createDocument(
        orphan,
        mapOf(
            MembershipRequestSchema.USER_ID to volunteer.uid,
            MembershipRequestSchema.TEAM_ID to TEAM_ID,
            MembershipRequestSchema.STATUS to "ACCEPTED",
            MembershipRequestSchema.CREATED_AT to Instant.EPOCH,
        ),
    )
    tombstone(volunteer)

    signIn(volunteer)
    assertDenied { repository.leaveEveryEvent(volunteer.uid) }

    signIn(organizer)
    assertFalse(requestRef(eventId, volunteer).get(Source.SERVER).await().exists())
    assertEquals(emptyList<String>(), participantIds(eventId))
  }

  /**
   * A rejected request is deleted too: the uid can never apply again, so it protects nothing. A
   * pending one goes as well, and its event has no participants document to take anybody out of,
   * since nobody was ever accepted to it. Neither volunteer is a participant, so they may not list
   * the event's teams (#474): the deletion only queries the teams they are in or manage.
   */
  @Test
  fun leaveEveryEvent_ofARejectedOrPendingRequest_deletesBoth() = emulatorTest {
    val rejected = event()
    apply(rejected, volunteer)
    signIn(organizer)
    repository.reject(rejected, volunteer.uid)
    val pending = event()
    apply(pending, volunteer)
    tombstone(volunteer)

    signIn(volunteer)
    repository.leaveEveryEvent(volunteer.uid)

    signIn(organizer)
    assertFalse(requestRef(rejected, volunteer).get(Source.SERVER).await().exists())
    assertFalse(requestRef(pending, volunteer).get(Source.SERVER).await().exists())
    assertEquals(emptyList<String>(), participantIds(rejected))
    assertFalse(participants(pending).get(Source.SERVER).await().exists())
  }

  /** Neither sweep runs for anybody but the signed-in user, whatever the rules would say. */
  @Test
  fun theSweeps_ofAnotherUser_areNotAllowed() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    val path = mission(eventId, TEAM_ID, volunteer)
    tombstone(volunteer)

    assertDenied { repository.leaveEveryEvent(volunteer.uid) }
    val thrown = runCatching { missionRepository.leaveAssignedMissions(volunteer.uid) }
    assertTrue(thrown.exceptionOrNull() is MissionRepositoryException.PermissionDenied)
    assertEquals(listOf(volunteer.uid), participantIds(eventId))
    assertEquals(listOf(volunteer.uid), assigneeIds(path))
  }

  /**
   * The missions that record nothing are freed; one completed, one over and one holding the
   * volunteer's check-in keep them among the assignees, and the check-in itself is kept. Once the
   * participants no longer hold them, that preserved assignment lets nobody check them in.
   */
  @Test
  fun leaveAssignedMissions_freesTheOpenOnesAndKeepsWhatRecordsTheVolunteer() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    val open = mission(eventId, TEAM_ID, volunteer)
    val completed = mission(eventId, TEAM_ID, volunteer, completed = true)
    val over = mission(eventId, TEAM_ID, volunteer, endAt = Timestamp(Instant.EPOCH.epochSecond, 0))
    val attended = mission(eventId, TEAM_ID, volunteer)
    val checkIn = db.document(attended).collection("checkIns").document(volunteer.uid)
    paths += checkIn.path
    checkInRepository.checkIn(
        eventId,
        attended.substringAfterLast('/'),
        volunteer.uid,
        MANAGER,
        Instant.now(),
    )
    tombstone(volunteer)

    signIn(volunteer)
    repository.leaveEveryEvent(
        volunteer.uid,
        missionRepository.assignedMissionEvents(volunteer.uid),
    )
    missionRepository.leaveAssignedMissions(volunteer.uid)

    signIn(organizer)
    assertEquals(emptyList<String>(), assigneeIds(open))
    assertEquals(listOf(volunteer.uid), assigneeIds(completed))
    assertEquals(listOf(volunteer.uid), assigneeIds(over))
    assertEquals(listOf(volunteer.uid), assigneeIds(attended))
    assertTrue(checkIn.get(Source.SERVER).await().exists())
    // Checking in needs the volunteer among the participants, whoever writes it.
    assertTrue(
        runCatching {
          checkInRepository.checkIn(
              eventId,
              completed.substringAfterLast('/'),
              volunteer.uid,
              MANAGER,
              Instant.now(),
          )
        }
            .isFailure
    )
  }

  /**
   * Writes a move of [volunteer] from [TEAM_ID] to [OTHER_TEAM_ID] directly, without the
   * repository: the request and both teams, in one batch.
   */
  private suspend fun directMove(eventId: String) {
    db.runBatch {
          it.update(requestRef(eventId, volunteer), "teamId", OTHER_TEAM_ID)
          it.update(team(eventId, TEAM_ID), "memberIds", FieldValue.arrayRemove(volunteer.uid))
          it.update(team(eventId, OTHER_TEAM_ID), "memberIds", FieldValue.arrayUnion(volunteer.uid))
        }
        .await()
  }

  // ── A request of no team (#1083) ──

  @Test
  fun apply_withoutTeam_leavesTheFieldOut() = emulatorTest {
    val eventId = event()

    val pending = apply(eventId, volunteer, teamId = null)

    val stored = requestRef(eventId, volunteer).get(Source.SERVER).await()
    assertFalse(stored.contains("teamId"))
    assertEquals(pending, stored.toMembershipRequest())
  }

  @Test
  fun decisions_onARequestWithoutTeam_checkTheParticipantsAlone() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer, teamId = null)
    signIn(organizer)

    // Accepted without joining the participants, which exist: denied, as with a team.
    participants(eventId).set(mapOf("participantIds" to emptyList<String>())).await()
    assertDenied { requestRef(eventId, volunteer).update("status", "ACCEPTED").await() }
    setStatusWithParticipants(eventId, "ACCEPTED", listOf(volunteer.uid))
    // Rejected while still a participant: denied, the participants being its only check.
    assertDenied { requestRef(eventId, volunteer).update("status", "REJECTED").await() }
    setStatusWithParticipants(eventId, "REJECTED", emptyList())
    requestRef(eventId, volunteer).update("status", "PENDING").await()

    assertEquals(
        MembershipRequestStatus.PENDING,
        requestRef(eventId, volunteer).get(Source.SERVER).await().toMembershipRequest().status,
    )
    assertEquals(emptyList<String>(), participantIds(eventId))
  }

  @Test
  fun accept_ofARequestWithoutTeam_addsTheParticipantAlone() = emulatorTest {
    val eventId = event()
    val pending = apply(eventId, volunteer, teamId = null)
    signIn(organizer)

    repository.accept(eventId, volunteer.uid)

    assertEquals(listOf(volunteer.uid), participantIds(eventId))
    assertEquals(emptyList<String>(), memberIds(eventId, TEAM_ID))
    // Still of no team: the field is not written by the decision.
    assertEquals(
        pending.copy(status = MembershipRequestStatus.ACCEPTED),
        requestRef(eventId, volunteer).get(Source.SERVER).await().toMembershipRequest(),
    )
    assertDecision(eventId, NotificationData.Value.ACCEPTED, inboxOf(volunteer).single())
  }

  @Test
  fun reject_ofARequestWithoutTeam_takesTheParticipantOut() = emulatorTest {
    val eventId = event()
    val pending = apply(eventId, volunteer, teamId = null)
    // The manager of a team of the event, which the volunteer is not in.
    val manager = account()
    signIn(organizer)
    teamRepository.addMember(eventId, TEAM_ID, manager.uid)
    teamRepository.setManager(eventId, TEAM_ID, manager.uid)
    repository.accept(eventId, volunteer.uid)
    val managerToldBefore = inboxPathsOf(manager)
    signIn(organizer)

    repository.reject(eventId, volunteer.uid)

    assertEquals(emptyList<String>(), participantIds(eventId))
    assertEquals(
        pending.copy(status = MembershipRequestStatus.REJECTED),
        requestRef(eventId, volunteer).get(Source.SERVER).await().toMembershipRequest(),
    )
    // The volunteer is told of the rejection, as of the acceptance before it, and no manager is.
    val rejection =
        inboxOf(volunteer).single {
          it.data[NotificationData.Key.DECISION] == NotificationData.Value.REJECTED
        }
    assertDecision(eventId, NotificationData.Value.REJECTED, rejection)
    assertEquals(managerToldBefore, inboxPathsOf(manager))
  }

  @Test
  fun withdraw_onceAcceptedWithoutTeam_takesTheParticipantOut() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer, teamId = null)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    signIn(volunteer)

    repository.withdraw(eventId, volunteer.uid)

    assertFalse(requestRef(eventId, volunteer).get(Source.SERVER).await().exists())
    signIn(organizer)
    assertEquals(emptyList<String>(), participantIds(eventId))
  }

  @Test
  fun moveToTeam_ofAVolunteerWithoutTeam_keepsThemOnTheirGeneralMissions() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer, teamId = null)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    val generalMission = mission(eventId, null, volunteer)

    repository.moveToTeam(eventId, volunteer.uid, TEAM_ID)

    assertEquals(listOf(volunteer.uid), memberIds(eventId, TEAM_ID))
    assertEquals(TEAM_ID, repository.getMembershipRequest(eventId, volunteer.uid)?.teamId)
    // A General mission is of no team, as they were, but it is not a team's they leave.
    assertEquals(listOf(volunteer.uid), assigneeIds(generalMission))
  }

  @Test
  fun move_ofAVolunteerWithoutTeam_intoATeam_isAllowed_butNotBackToNone() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer, teamId = null)
    signIn(organizer)
    setStatusWithParticipants(eventId, "ACCEPTED", listOf(volunteer.uid))

    // Into a team without joining its members: denied.
    assertDenied { requestRef(eventId, volunteer).update("teamId", TEAM_ID).await() }
    placeInTeam(eventId)
    assertDenied {
      db.runBatch {
            it.update(requestRef(eventId, volunteer), "teamId", FieldValue.delete())
            it.update(team(eventId, TEAM_ID), "memberIds", FieldValue.arrayRemove(volunteer.uid))
          }
          .await()
    }

    assertEquals(TEAM_ID, requestRef(eventId, volunteer).get(Source.SERVER).await().get("teamId"))
    assertEquals(listOf(volunteer.uid), memberIds(eventId, TEAM_ID))
  }

  @Test
  fun volunteer_cannotPlaceThemselfInATeam_fromARequestWithoutTeam() = emulatorTest {
    val eventId = event()
    val pending = apply(eventId, volunteer, teamId = null)

    assertDenied { requestRef(eventId, volunteer).update("teamId", TEAM_ID).await() }
    // Nor by joining the team's members in the same batch, which the team's rules deny as well.
    assertDenied { placeInTeam(eventId) }
    // Nor does the organizer move one still pending: only an accepted volunteer is moved.
    signIn(organizer)
    assertDenied { placeInTeam(eventId) }

    assertEquals(
        pending,
        requestRef(eventId, volunteer).get(Source.SERVER).await().toMembershipRequest(),
    )
    assertEquals(emptyList<String>(), memberIds(eventId, TEAM_ID))
  }

  @Test
  fun volunteer_changesTheAvailabilityOfARequestWithoutTeam_andWithdrawsIt() = emulatorTest {
    val eventId = event()
    apply(eventId, volunteer, teamId = null)
    val later = listOf(mapOf("startAt" to Timestamp(7200, 0), "endAt" to Timestamp(10800, 0)))

    requestRef(eventId, volunteer).update("availability", later).await()
    repository.withdraw(eventId, volunteer.uid)

    assertFalse(requestRef(eventId, volunteer).get(Source.SERVER).await().exists())
  }

  @Test
  fun organizer_cannotDeleteAPendingRequestWithoutTeam() = emulatorTest {
    // Outside an event's deletion, the organizer decides a pending request, never deletes it
    // (#581), with a team or without.
    val eventId = event()
    val pending = apply(eventId, volunteer, teamId = null)
    signIn(organizer)

    assertDenied { requestRef(eventId, volunteer).delete().await() }

    assertEquals(
        pending,
        requestRef(eventId, volunteer).get(Source.SERVER).await().toMembershipRequest(),
    )
  }

  /**
   * Writes [status] on the volunteer's request with [participantIds] as the participants, in one
   * batch, as the organizer, who must be signed in: what a decision commits, without the
   * repository, so the rules alone are checked.
   */
  private suspend fun setStatusWithParticipants(
      eventId: String,
      status: String,
      participantIds: List<String>,
  ) {
    db.runBatch {
          it.update(requestRef(eventId, volunteer), "status", status)
          it.set(participants(eventId), mapOf("participantIds" to participantIds))
        }
        .await()
  }

  /**
   * Writes the volunteer into [TEAM_ID] directly, without the repository: their request names it
   * and they join its members, in one batch, as a move from no team commits it.
   */
  private suspend fun placeInTeam(eventId: String) {
    db.runBatch {
          it.update(requestRef(eventId, volunteer), "teamId", TEAM_ID)
          it.update(team(eventId, TEAM_ID), "memberIds", FieldValue.arrayUnion(volunteer.uid))
        }
        .await()
  }

  // ── An event that has ended (#409) ──

  /** Sets the end of [eventId], as its organizer, who must be signed in. */
  private suspend fun endAt(eventId: String, end: Instant) {
    step("set endAt") {
      db.collection("events")
          .document(eventId)
          .update("endAt", com.google.firebase.Timestamp(end.epochSecond, 0))
          .await()
    }
  }

  @Test
  fun apply_toAnEventThatHasEnded_isDenied() = emulatorTest {
    val running = event()
    endAt(running, Instant.now().plusSeconds(86_400))
    val ended = event()
    endAt(ended, Instant.now().minusSeconds(3_600))

    // The same request is taken while the event runs, and refused once it has ended.
    apply(running, volunteer)
    signIn(volunteer)
    paths += requestRef(ended, volunteer).path
    assertDenied { repository.apply(ended, request(volunteer)) }
    // The refused transaction leaves no notification: only the taken request told the organizer.
    assertEquals(listOf(running), inboxOf(organizer).map { it.eventId })
  }

  @Test
  fun accept_onceTheEventHasEnded_isDeniedButRejectStillWorks() = emulatorTest {
    val eventId = event()
    endAt(eventId, Instant.now().plusSeconds(86_400))
    apply(eventId, volunteer)
    val other = account()
    apply(eventId, other)
    signIn(organizer)
    // Accepting works while the event runs.
    repository.accept(eventId, other.uid)
    endAt(eventId, Instant.now().minusSeconds(3_600))

    assertDenied { repository.accept(eventId, volunteer.uid) }
    repository.reject(eventId, volunteer.uid)

    assertEquals(
        MembershipRequestStatus.REJECTED,
        repository.getMembershipRequestsByEId(eventId).first { it.userId == volunteer.uid }.status,
    )
  }

  @Test
  fun apply_withShifts_putsTheVolunteerInThem() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10, SHIFT_12)

    applyWithShifts(eventId, SHIFT_10, SHIFT_12)

    assertEquals(listOf(volunteer.uid), volunteerIds(eventId, SHIFT_10))
    assertEquals(listOf(volunteer.uid), volunteerIds(eventId, SHIFT_12))
  }

  @Test
  fun apply_withAShiftClosedMeanwhile_failsAndSendsNothing() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10)

    assertShiftClosed(SHIFT_12) { applyWithShifts(eventId, SHIFT_10, SHIFT_12) }

    assertFalse(requestRef(eventId, volunteer).get(Source.SERVER).await().exists())
    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_10))
  }

  @Test
  fun updateShifts_whilePending_movesTheVolunteer() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10, SHIFT_12)
    applyWithShifts(eventId, SHIFT_10)

    repository.updateShifts(eventId, volunteer.uid, listOf(SHIFT_12), slotOf(SHIFT_12))

    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_10))
    assertEquals(listOf(volunteer.uid), volunteerIds(eventId, SHIFT_12))
    val stored = requestRef(eventId, volunteer).get(Source.SERVER).await().toMembershipRequest()
    assertEquals(listOf(SHIFT_12), stored.shiftIds)
    assertEquals(slotOf(SHIFT_12), stored.availability)
  }

  @Test
  fun updateShifts_withoutAPendingRequest_fails() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10)
    signIn(volunteer)
    assertUnknown { repository.updateShifts(eventId, volunteer.uid, listOf(SHIFT_10), SLOT) }

    applyWithShifts(eventId)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    signIn(volunteer)

    assertUnknown { repository.updateShifts(eventId, volunteer.uid, listOf(SHIFT_10), SLOT) }

    signIn(organizer)
    repository.reject(eventId, volunteer.uid)
    signIn(volunteer)

    assertUnknown { repository.updateShifts(eventId, volunteer.uid, listOf(SHIFT_10), SLOT) }
    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_10))
  }

  @Test
  fun updateShiftsAndWithdraw_skipTheShiftsThatAreGone() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10, SHIFT_12, SHIFT_14)
    applyWithShifts(eventId, SHIFT_10, SHIFT_12)
    // The organizer took the volunteer out of a shift and closed it, which no write can update.
    closeShift(eventId, SHIFT_10)
    // Choosing it again is refused: it is closed.
    assertShiftClosed(SHIFT_10) {
      repository.updateShifts(eventId, volunteer.uid, listOf(SHIFT_10), SLOT)
    }

    repository.updateShifts(eventId, volunteer.uid, listOf(SHIFT_14), slotOf(SHIFT_14))
    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_12))
    assertEquals(listOf(volunteer.uid), volunteerIds(eventId, SHIFT_14))

    closeShift(eventId, SHIFT_14)
    repository.withdraw(eventId, volunteer.uid)
    assertFalse(requestRef(eventId, volunteer).get(Source.SERVER).await().exists())
  }

  /**
   * A pending volunteer may not read a shift they are no longer in (#474), yet their request may
   * still list it: one the organizer took them out of, and one closed since. Leaving checks those
   * through their public slots, so neither blocks the withdrawal.
   */
  @Test
  fun withdraw_whilePending_withAShiftTheyWereTakenOutOfAndAClosedOne_takesThemOut() =
      emulatorTest {
        val eventId = event()
        openShifts(eventId, SHIFT_10, SHIFT_12, SHIFT_14)
        applyWithShifts(eventId, SHIFT_10, SHIFT_12, SHIFT_14)
        takeOut(eventId, SHIFT_10)
        takeOut(eventId, SHIFT_12)
        closeShift(eventId, SHIFT_12)
        signIn(volunteer)

        repository.withdraw(eventId, volunteer.uid)

        assertFalse(FirestoreEmulatorAdmin.documentExists(requestRef(eventId, volunteer).path))
        assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_10))
        assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_14))
      }

  @Test
  fun updateShifts_whilePending_awayFromAShiftTheyWereTakenOutOf_movesThem() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10, SHIFT_12)
    applyWithShifts(eventId, SHIFT_10)
    takeOut(eventId, SHIFT_10)
    signIn(volunteer)

    repository.updateShifts(eventId, volunteer.uid, listOf(SHIFT_12), slotOf(SHIFT_12))

    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_10))
    assertEquals(listOf(volunteer.uid), volunteerIds(eventId, SHIFT_12))
  }

  /** A shift opened before the public slots has none, but the volunteer still in it reads it. */
  @Test
  fun withdraw_fromAShiftWithoutAPublicSlot_takesThemOut() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10)
    applyWithShifts(eventId, SHIFT_10)
    step("drop the slot") {
      FirestoreEmulatorAdmin.deleteDocument(shift(eventId, SHIFT_10).publicSlot().path)
    }

    repository.withdraw(eventId, volunteer.uid)

    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_10))
  }

  @Test
  fun leaveEveryEvent_ofAPendingRequest_withAShiftTheyWereTakenOutOfAndAClosedOne_deletesIt() =
      emulatorTest {
        val eventId = event()
        openShifts(eventId, SHIFT_10, SHIFT_12, SHIFT_14)
        applyWithShifts(eventId, SHIFT_10, SHIFT_12, SHIFT_14)
        takeOut(eventId, SHIFT_10)
        takeOut(eventId, SHIFT_12)
        closeShift(eventId, SHIFT_12)
        tombstone(volunteer)
        signIn(volunteer)

        repository.leaveEveryEvent(volunteer.uid)

        assertFalse(FirestoreEmulatorAdmin.documentExists(requestRef(eventId, volunteer).path))
        assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_14))
      }

  @Test
  fun withdraw_takesTheVolunteerOutOfTheirShifts() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10, SHIFT_12)
    applyWithShifts(eventId, SHIFT_10, SHIFT_12)

    repository.withdraw(eventId, volunteer.uid)

    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_10))
    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_12))
  }

  @Test
  fun withdraw_onceAccepted_takesTheVolunteerOutOfTheirShifts() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10)
    applyWithShifts(eventId, SHIFT_10)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)
    signIn(volunteer)

    repository.withdraw(eventId, volunteer.uid)

    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_10))
  }

  @Test
  fun withdraw_fromAShiftTheirRequestNoLongerLists_takesThemOut() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10)
    applyWithShifts(eventId, SHIFT_10)
    dropShiftsKeepingThem(eventId)

    repository.withdraw(eventId, volunteer.uid)

    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_10))
  }

  @Test
  fun reject_fromAShiftTheirRequestNoLongerLists_takesThemOut() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10)
    applyWithShifts(eventId, SHIFT_10)
    dropShiftsKeepingThem(eventId)
    signIn(organizer)

    repository.reject(eventId, volunteer.uid)

    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_10))
  }

  @Test
  fun apply_withAnExistingRequest_leavesTheShiftsAlone() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10, SHIFT_12)
    val first = applyWithShifts(eventId, SHIFT_10)

    assertEquals(first, applyWithShifts(eventId, SHIFT_12))

    assertEquals(listOf(volunteer.uid), volunteerIds(eventId, SHIFT_10))
    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_12))
  }

  @Test
  fun reject_onceAccepted_takesTheVolunteerOutOfTheirShifts() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10)
    applyWithShifts(eventId, SHIFT_10)
    signIn(organizer)
    repository.accept(eventId, volunteer.uid)

    repository.reject(eventId, volunteer.uid)

    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_10))
  }

  @Test
  fun reject_takesTheVolunteerOutOfTheirShifts() = emulatorTest {
    val eventId = event()
    openShifts(eventId, SHIFT_10)
    applyWithShifts(eventId, SHIFT_10)
    signIn(organizer)

    repository.reject(eventId, volunteer.uid)

    assertEquals(emptyList<String>(), volunteerIds(eventId, SHIFT_10))
  }

  private suspend fun event(): String {
    signIn(organizer)
    val ref = db.collection("events").document()
    paths += ref.path
    paths += participants(ref.id).path
    step("write event") {
      ref.set(mapOf("organizerId" to organizer.uid, "title" to EVENT_TITLE)).await()
    }
    createTeam(ref.id, TEAM_ID)
    createTeam(ref.id, OTHER_TEAM_ID)
    return ref.id
  }

  /**
   * Creates an empty team of [eventId] as its organizer, who must be signed in. Complete, so the
   * team repository can read it too.
   */
  private suspend fun createTeam(eventId: String, teamId: String) {
    val ref = team(eventId, teamId)
    paths += listOf(ref.path, ref.publicCard().path)
    val team =
        Team(
            eventId = eventId,
            name = teamId,
            description = "The $teamId team",
            icon = "wine",
            createdAt = Instant.EPOCH,
        )
    step("write team") { ref.setTeam(team.toFirestoreMap()) }
  }

  /**
   * The volunteer is out of the requested team, as a member and as its manager, in the index of the
   * event's managers too, and out of the event.
   */
  private suspend fun assertTeamLeftWithoutManager(eventId: String) {
    val team = team(eventId, TEAM_ID).get(Source.SERVER).await()
    assertNull(team.get("managerId"))
    assertEquals(emptyList<String>(), team.get("memberIds"))
    assertEquals(emptyList<String>(), managedTeams(eventId, volunteer))
    assertEquals(emptyList<String>(), participantIds(eventId))
  }

  /** The teams [user] manages in [eventId], as the index of its managers says. */
  private suspend fun managedTeams(eventId: String, user: Account): Any? {
    val entry = db.collection("events").document(eventId).collection("managers").document(user.uid)
    paths += entry.path
    return entry.get(Source.SERVER).await().get("teamIds")
  }

  private suspend fun apply(
      eventId: String,
      user: Account,
      teamId: String? = TEAM_ID,
  ): MembershipRequest {
    signIn(user)
    paths += requestRef(eventId, user).path
    return step("apply") { repository.apply(eventId, request(user, teamId)) }
  }

  /**
   * The tombstone of [user], as the commit that starts a deletion leaves it, written as an admin:
   * the rules only accept it together with the two other writes of that commit.
   */
  private suspend fun tombstone(user: Account) {
    val path = "publicProfiles/${user.uid}"
    paths += path
    FirestoreEmulatorAdmin.createDocument(
        path,
        mapOf("displayName" to "Deleted user", "deleted" to true),
    )
  }

  private fun position(eventId: String, teamId: String) =
      team(eventId, teamId).collection("liveLocations").document(volunteer.uid)

  /** A position the volunteer shared with [teamId], written as an admin: sharing is opt-in. */
  private suspend fun sharePosition(eventId: String, teamId: String) {
    val ref = position(eventId, teamId)
    paths += ref.path
    FirestoreEmulatorAdmin.createDocument(
        ref.path,
        mapOf(
            "position" to mapOf("latitude" to 46.5, "longitude" to 6.6),
            "measuredAt" to Timestamp.now(),
        ),
    )
  }

  /** The paths of the documents in the inboxes of [users], in order, each read as its owner. */
  private suspend fun inboxPathsOf(vararg users: Account): List<String> = users.flatMap { user ->
    inboxDocumentsOf(user).map { it.reference.path }
  }

  private suspend fun account() = createTestAccount("membership").also { accounts += it }

  /** The documents of [owner]'s inbox, read from the server as them; they are cleaned up. */
  private suspend fun inboxDocumentsOf(owner: Account): List<DocumentSnapshot> {
    signIn(owner)
    val documents = InboxDocs.inbox(db, owner.uid).get(Source.SERVER).await().documents
    paths += documents.map { it.reference.path }
    return documents
  }

  /** The notifications of [owner]'s inbox this app can show. */
  private suspend fun inboxOf(owner: Account): List<InboxNotification> =
      inboxDocumentsOf(owner).mapNotNull { it.toInboxNotification() }

  /** That [received] tells the volunteer of the [decision] of the organizer on [eventId]. */
  private fun assertDecision(eventId: String, decision: String, received: InboxNotification) {
    assertEquals(NotificationKind.APPLICATION_DECIDED, received.kind)
    assertEquals(eventId, received.eventId)
    assertEquals(EVENT_TITLE, received.eventTitle)
    assertEquals(organizer.uid, received.senderId)
    assertEquals(mapOf(NotificationData.Key.DECISION to decision), received.data)
  }

  private fun participants(eventId: String) = db.collection("eventParticipants").document(eventId)

  private suspend fun participantIds(eventId: String) =
      participants(eventId).get(Source.SERVER).await().get("participantIds")

  private fun team(eventId: String, teamId: String) =
      db.collection("events").document(eventId).collection("teams").document(teamId)

  private suspend fun memberIds(eventId: String, teamId: String) =
      team(eventId, teamId).get(Source.SERVER).await().get("memberIds")

  private fun requestRef(eventId: String, user: Account) =
      db.collection("events").document(eventId).collection("membershipRequests").document(user.uid)

  private fun request(user: Account, teamId: String? = TEAM_ID) =
      MembershipRequest(
          userId = user.uid,
          teamId = teamId,
          availability = listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(3600))),
          createdAt = Instant.EPOCH,
      )

  /**
   * Opens the shifts [shiftIds] of [eventId] as an admin, since [event] gives the event no period,
   * which the rules need to open one, each with its public slot (#474), which tells the repository
   * the shift is open.
   */
  private suspend fun openShifts(eventId: String, vararg shiftIds: String) {
    for (shiftId in shiftIds) {
      val shift = shift(eventId, shiftId)
      paths += listOf(shift.path, shift.publicSlot().path)
      val startAt = Instant.ofEpochMilli(shiftId.toLong())
      val slot =
          mapOf(ShiftSchema.START_AT to startAt, ShiftSchema.END_AT to startAt.plusSeconds(7200))
      step("open shift") {
        FirestoreEmulatorAdmin.createDocument(
            shift.path,
            slot +
                mapOf(
                    ShiftSchema.VOLUNTEER_IDS to emptyList<String>(),
                    ShiftSchema.CREATED_AT to Instant.EPOCH,
                ),
        )
        FirestoreEmulatorAdmin.createDocument(shift.publicSlot().path, slot)
      }
    }
  }

  /** Empties the volunteer's `shiftIds` without leaving the shifts, which the rules allow. */
  private suspend fun dropShiftsKeepingThem(eventId: String) {
    step("drop shifts") {
      requestRef(eventId, volunteer)
          .update(MembershipRequestSchema.SHIFT_IDS, emptyList<String>())
          .await()
    }
  }

  /**
   * Takes the volunteer out of the shift [shiftId] as the organizer does, leaving their request
   * listing it; the organizer stays signed in.
   */
  private suspend fun takeOut(eventId: String, shiftId: String) {
    signIn(organizer)
    step("take out") {
      shift(eventId, shiftId)
          .update(ShiftSchema.VOLUNTEER_IDS, FieldValue.arrayRemove(volunteer.uid))
          .await()
    }
  }

  /** Closes the shift [shiftId] of [eventId] as an admin, with its public slot (#474). */
  private suspend fun closeShift(eventId: String, shiftId: String) {
    step("close shift") {
      FirestoreEmulatorAdmin.deleteDocument(shift(eventId, shiftId).path)
      FirestoreEmulatorAdmin.deleteDocument(shift(eventId, shiftId).publicSlot().path)
    }
  }

  /** Applies as the volunteer to the team [TEAM_ID] of [eventId], choosing [shiftIds]. */
  private suspend fun applyWithShifts(eventId: String, vararg shiftIds: String): MembershipRequest {
    signIn(volunteer)
    paths += requestRef(eventId, volunteer).path
    val request = request(volunteer).copy(shiftIds = shiftIds.toList())
    return step("apply") { repository.apply(eventId, request) }
  }

  private fun shift(eventId: String, shiftId: String) =
      db.collection("events").document(eventId).collection("shifts").document(shiftId)

  /**
   * Who chose the shift, read as an admin: a pending volunteer may not read a shift they left
   * (#474), and the test checks it whoever is signed in.
   */
  private suspend fun volunteerIds(eventId: String, shiftId: String) =
      FirestoreEmulatorAdmin.stringList(shift(eventId, shiftId).path, ShiftSchema.VOLUNTEER_IDS)

  private fun slotOf(shiftId: String): List<AvailabilitySlot> {
    val startAt = Instant.ofEpochMilli(shiftId.toLong())
    return listOf(AvailabilitySlot(startAt, startAt.plusSeconds(7200)))
  }

  private companion object {
    const val TEAM_ID = "team-bar"
    const val OTHER_TEAM_ID = "team-logistics"
    const val EVENT_TITLE = "Summer Festival"

    // 10:00, 12:00 and 14:00 UTC on 1 January 2100.
    const val SHIFT_10 = "4102480800000"
    const val SHIFT_12 = "4102488000000"
    const val SHIFT_14 = "4102495200000"
    val SLOT = listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(3600)))
  }

  /**
   * A mission of [teamId], or of no team, that [assignee] is on, written by the organizer. It ends
   * in an hour unless [endAt] says otherwise.
   */
  private suspend fun mission(
      eventId: String,
      teamId: String?,
      assignee: Account,
      endAt: Timestamp = Timestamp(Instant.now().epochSecond + 3600, 0),
      completed: Boolean = false,
  ): String {
    val ref = db.collection("events").document(eventId).collection("missions").document()
    paths += ref.path
    val mission =
        mapOf(
            "title" to "Serve",
            "description" to "Serve drinks",
            "teamId" to teamId,
            "volunteersNeeded" to 2,
            "assigneeIds" to listOf(assignee.uid),
            "startAt" to Timestamp(endAt.seconds - 3600, 0),
            "endAt" to endAt,
            "completed" to completed,
            "createdAt" to Timestamp.now(),
        )
    step("write mission") { ref.set(mission).await() }
    return ref.path
  }

  private suspend fun assigneeIds(path: String) =
      db.document(path).get(Source.SERVER).await().get("assigneeIds")

  private suspend fun assertUnknown(block: suspend () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()
    assertTrue(
        "Expected an unknown failure, got $failure",
        failure is MembershipRequestRepositoryException.Unknown,
    )
  }

  private suspend fun assertConflict(
      current: MembershipRequestStatus,
      block: suspend () -> Unit,
  ) {
    val failure = runCatching { block() }.exceptionOrNull()
    assertEquals(
        "Expected a conflict with $current, got $failure",
        current,
        (failure as? MembershipRequestRepositoryException.Conflict)?.current,
    )
  }

  private suspend fun assertShiftClosed(shiftId: String, block: suspend () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()
    assertEquals(
        "Expected the shift $shiftId closed, got $failure",
        shiftId,
        (failure as? MembershipRequestRepositoryException.ShiftClosed)?.shiftId,
    )
  }

  private suspend fun assertDenied(block: suspend () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()
    assertTrue(
        "Expected permission denial, got $failure",
        failure is MembershipRequestRepositoryException.PermissionDenied ||
            (failure is FirebaseFirestoreException &&
                failure.code == FirebaseFirestoreException.Code.PERMISSION_DENIED),
    )
  }
}
