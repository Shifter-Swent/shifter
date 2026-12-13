// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.location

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
import com.swent.shifter.firebase.deleteTeam
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.publicCard
import com.swent.shifter.firebase.setTeam
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.model.user.CURRENT_TERMS_VERSION
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The `firestore.rules` of `events/{eventId}/teams/{teamId}/liveLocations/{uid}`, written with the
 * raw SDK so they are checked on their own, whatever the repository does.
 *
 * Every account shares its location by default ([account] turns the consent on), the event of
 * [event] is ongoing and nobody has blocked anybody, so a test that ends in a denial shows the
 * boundary it is about rather than a missing consent, a period that has not come or a stray block.
 */
@RunWith(AndroidJUnit4::class)
class LiveLocationRulesTest {
  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val paths = mutableSetOf<String>()

  /** Auth accounts deleted in [cleanUp], so the emulator does not keep them between tests. */
  private val accounts = mutableListOf<Account>()

  private lateinit var organizer: Account
  private lateinit var manager: Account
  private lateinit var volunteer: Account
  private lateinit var otherVolunteer: Account
  private lateinit var otherManager: Account
  private lateinit var outsider: Account
  private lateinit var eventId: String

  @Before
  fun setUp() = emulatorTest {
    organizer = account()
    manager = account()
    volunteer = account()
    otherVolunteer = account()
    otherManager = account()
    outsider = account()
    eventId = event()
  }

  @After
  fun cleanUp() = emulatorTest {
    try {
      paths.forEach { FirestoreEmulatorAdmin.deleteDocument(it) }
    } finally {
      try {
        // Only an account itself may delete it, so each one is signed in again first.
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
  fun createAndUpdate_byAMemberSharingTheirLocation_keepTheLastPosition() = emulatorTest {
    signIn(volunteer)

    locationRef(volunteer).set(location()).await()
    locationRef(volunteer).set(location(LAUSANNE_LATITUDE, LAUSANNE_LONGITUDE)).await()

    // Read back as the manager, one of those the position is shared with.
    signIn(manager)
    val stored = locationRef(volunteer).get(Source.SERVER).await()
    assertEquals(LAUSANNE_LATITUDE, stored.getDouble("position.latitude"))
    assertEquals(LAUSANNE_LONGITUDE, stored.getDouble("position.longitude"))
    assertEquals(MEASURED_AT, stored.getTimestamp("measuredAt"))
  }

  @Test
  fun write_withoutTheConsent_isDenied() = emulatorTest {
    signIn(volunteer)
    locationRef(volunteer).set(location()).await()

    // Turning the consent off stops the updates,
    setSharing(volunteer, false)
    assertDenied {
      locationRef(volunteer).set(location(LAUSANNE_LATITUDE, LAUSANNE_LONGITUDE)).await()
    }

    // and a volunteer who never gave it cannot share a position at all.
    setSharing(otherVolunteer, false)
    assertDenied { locationRef(otherVolunteer).set(location()).await() }
  }

  @Test
  fun write_ofAnotherVolunteersPosition_isDenied() = emulatorTest {
    signIn(volunteer)
    locationRef(volunteer).set(location()).await()

    // Neither a teammate who shares a position of their own, nor the manager, nor the organizer:
    // only the volunteer a position belongs to ever writes it. Who may take one out is a separate
    // question, and a separate test: the organizer may, as the cleanup of #305 needs, which
    // delete_byTheOrganizer_isAllowedWithTheRemovalFromTheTeam pins together with the denials.
    for (user in listOf(otherVolunteer, manager, organizer)) {
      signIn(user)
      assertDenied {
        locationRef(volunteer).set(location(LAUSANNE_LATITUDE, LAUSANNE_LONGITUDE)).await()
      }
    }
  }

  @Test
  fun create_underATeamOneIsNotIn_isDenied() = emulatorTest {
    // The outsider belongs to no team, and another team's manager does not lead this one.
    for (user in listOf(outsider, otherManager)) {
      signIn(user)
      assertDenied { locationRef(user).set(location()).await() }
    }

    // A member of this team is no member of the other one either, nor is its manager.
    for (user in listOf(volunteer, manager)) {
      signIn(user)
      assertDenied { locationRef(user, OTHER_TEAM_ID).set(location()).await() }
    }
  }

  @Test
  fun createAndUpdate_byTheTeamsManager_keepTheLastPosition() = emulatorTest {
    signIn(manager)

    locationRef(manager).set(location()).await()
    locationRef(manager).set(location(LAUSANNE_LATITUDE, LAUSANNE_LONGITUDE)).await()

    // Read back as the organizer, who reads every position of the event.
    signIn(organizer)
    val stored = locationRef(manager).get(Source.SERVER).await()
    assertEquals(LAUSANNE_LATITUDE, stored.getDouble("position.latitude"))
    assertEquals(MEASURED_AT, stored.getTimestamp("measuredAt"))
  }

  @Test
  fun write_byTheTeamsManagerWithoutTheConsent_isDenied() = emulatorTest {
    setSharing(manager, false)

    assertDenied { locationRef(manager).set(location()).await() }
  }

  @Test
  fun read_ofTheManagersPosition_byTheTeamsVolunteers_isAllowed() = emulatorTest {
    shareTeamPositions()
    signIn(manager)
    locationRef(manager).set(location()).await()

    signIn(volunteer)
    assertTrue(locationRef(manager).get(Source.SERVER).await().exists())
  }

  @Test
  fun read_ofTheManagersPosition_byAnotherManagerOfTheEvent_isAllowedForThatPositionOnly() =
      emulatorTest {
        shareTeamPositions()
        signIn(manager)
        locationRef(manager).set(location()).await()
        makeEventManager(otherManager, OTHER_TEAM_ID)

        signIn(otherManager)
        assertTrue(locationRef(manager).get(Source.SERVER).await().exists())
        // Another team's volunteers are still that team's manager's business.
        assertDenied { locationRef(volunteer).get(Source.SERVER).await() }
        assertDenied { liveLocations().get(Source.SERVER).await() }
      }

  @Test
  fun read_ofTheManagersPosition_byAManagerWhoIsNotAParticipant_isDenied() = emulatorTest {
    signIn(manager)
    locationRef(manager).set(location()).await()
    // In the managers index, as a manager who withdrew without the index catching up would be.
    val entry = "events/$eventId/managers/${otherManager.uid}"
    FirestoreEmulatorAdmin.createDocument(entry, mapOf("teamIds" to listOf(OTHER_TEAM_ID)))
    paths += entry

    signIn(otherManager)
    assertDenied { locationRef(manager).get(Source.SERVER).await() }
  }

  @Test
  fun read_ofTheManagersPosition_byAParticipantWhoManagesNoTeam_isDenied() = emulatorTest {
    signIn(manager)
    locationRef(manager).set(location()).await()
    paths += FirestoreEmulatorAdmin.createParticipants(eventId, listOf(outsider.uid))

    signIn(outsider)
    assertDenied { locationRef(manager).get(Source.SERVER).await() }
  }

  @Test
  fun read_ofAReplacedManagersPosition_byAnotherManagerOfTheEvent_isDenied() = emulatorTest {
    signIn(manager)
    locationRef(manager).set(location()).await()
    makeEventManager(otherManager, OTHER_TEAM_ID)
    signIn(organizer)
    teamRef(TEAM_ID).update("managerId", outsider.uid).await()

    // The position is no longer a manager's, so it is only the team's to read.
    signIn(otherManager)
    assertDenied { locationRef(manager).get(Source.SERVER).await() }
  }

  @Test
  fun create_withAMeasureInTheFuture_isDenied() = emulatorTest {
    signIn(volunteer)

    // Staleness is read off measuredAt, so a device clock running days ahead would otherwise pin
    // the volunteer at a place every reader considers fresh for ever. A wrong clock is enough.
    assertDenied { locationRef(volunteer).set(location(measuredAt = minutesFromNow(60))).await() }

    // A clock a little ahead is still tolerated, so a slightly off device can share its position.
    locationRef(volunteer).set(location(measuredAt = minutesFromNow(1))).await()
  }

  @Test
  fun update_withAnOlderMeasure_isDeniedAndANewerOneIsAccepted() = emulatorTest {
    signIn(volunteer)
    locationRef(volunteer).set(location()).await()

    // Two devices, a replayed write or offline writes sent out of order must not move the position
    // back to where the volunteer was ten minutes ago.
    assertDenied {
      locationRef(volunteer)
          .set(location(LAUSANNE_LATITUDE, LAUSANNE_LONGITUDE, EARLIER_MEASURE))
          .await()
    }

    // Refused means nothing was written: the volunteer reads their own position back from the
    // server, which is the only place that knows, since the cache may still hold the refused write.
    val afterDenial = locationRef(volunteer).get(Source.SERVER).await()
    assertEquals(MEASURED_AT, afterDenial.getTimestamp("measuredAt"))
    assertEquals(GENEVA_LATITUDE, afterDenial.getDouble("position.latitude"))

    // The same measure again is a retry rather than a regression, and a newer one goes through.
    locationRef(volunteer).set(location()).await()
    locationRef(volunteer)
        .set(location(LAUSANNE_LATITUDE, LAUSANNE_LONGITUDE, LATER_MEASURE))
        .await()

    signIn(manager)
    val stored = locationRef(volunteer).get(Source.SERVER).await()
    assertEquals(LATER_MEASURE, stored.getTimestamp("measuredAt"))
    assertEquals(LAUSANNE_LATITUDE, stored.getDouble("position.latitude"))
  }

  @Test
  fun access_beforeTheEventStarts_isDenied() = emulatorTest {
    setEventPeriod(minutesFromNow(24 * 60), minutesFromNow(48 * 60))

    // A position is the event day's: nothing is published nor read the day before, neither by the
    // manager nor by a teammate.
    signIn(volunteer)
    assertDenied { locationRef(volunteer).set(location()).await() }
    for (user in listOf(manager, otherVolunteer)) {
      signIn(user)
      assertDenied { locationRef(volunteer).get(Source.SERVER).await() }
      assertDenied { liveLocations().get(Source.SERVER).await() }
    }
  }

  @Test
  fun access_afterTheEventEnds_isDeniedExceptTheVolunteersOwnDelete() = emulatorTest {
    signIn(volunteer)
    locationRef(volunteer).set(location()).await()

    setEventPeriod(minutesFromNow(-48 * 60), minutesFromNow(-24 * 60))

    // A volunteer who leaves sharing on does not keep publishing days later, and neither their
    // team nor the organizer keeps reading what is already there.
    for (user in listOf(manager, otherVolunteer)) {
      signIn(user)
      assertDenied { locationRef(volunteer).get(Source.SERVER).await() }
      assertDenied { liveLocations().get(Source.SERVER).await() }
    }
    signIn(organizer)
    assertDenied { liveLocations().get(Source.SERVER).await() }

    signIn(volunteer)
    assertDenied {
      locationRef(volunteer).set(location(LAUSANNE_LATITUDE, LAUSANNE_LONGITUDE)).await()
    }

    // The cleanup stays possible. Nobody may read it back now, so the call going through without a
    // denial is the whole assertion.
    locationRef(volunteer).delete().await()
  }

  @Test
  fun access_withinTheMarginAroundTheEvent_isAllowed() = emulatorTest {
    // The margin covers a volunteer arriving early; the ongoing case is the fixture of every other
    // test here.
    setEventPeriod(minutesFromNow(30), minutesFromNow(4 * 60))
    signIn(volunteer)
    locationRef(volunteer).set(location()).await()

    // And one leaving late, half an hour after the end being still inside the hour of margin.
    setEventPeriod(minutesFromNow(-4 * 60), minutesFromNow(-30))
    signIn(volunteer)
    locationRef(volunteer).set(location()).await()

    signIn(manager)
    assertEquals(setOf(volunteer.uid), sharedUids())
  }

  @Test
  fun read_byTheTeamsMembersManagerOrTheOrganizer_isAllowedForOnePosition() = emulatorTest {
    shareTeamPositions()

    // A member sees their teammates, as the manager and the organizer see the team.
    for (user in listOf(volunteer, manager, organizer)) {
      signIn(user)
      val teammate = locationRef(otherVolunteer).get(Source.SERVER).await()
      assertEquals(LAUSANNE_LATITUDE, teammate.getDouble("position.latitude"))
    }
  }

  @Test
  fun list_ofTheTeamsPositions_isTheManagersAndTheOrganizersOnly() = emulatorTest {
    shareTeamPositions()

    for (user in listOf(manager, organizer)) {
      signIn(user)
      assertEquals(setOf(volunteer.uid, otherVolunteer.uid), sharedUids())
    }

    // A query is checked on the path, so it can leave no position out: a member blocked by one
    // teammate would read either every position or none.
    signIn(volunteer)
    assertDenied { liveLocations().get(Source.SERVER).await() }
  }

  @Test
  fun read_ofAPositionWhoseOwnerBlockedTheReader_isDeniedUntilTheyUnblock() = emulatorTest {
    shareTeamPositions()
    signIn(manager)
    locationRef(manager).set(location()).await()
    block(blocker = otherVolunteer, blocked = volunteer)

    // Still in the team and still reading its other positions, so the denial is the block alone.
    signIn(volunteer)
    assertDenied { locationRef(otherVolunteer).get(Source.SERVER).await() }
    assertTrue(locationRef(manager).get(Source.SERVER).await().exists())

    // The block is read as it is now, so unblocking needs nothing written to the position.
    signIn(otherVolunteer)
    blockRef(otherVolunteer, volunteer).delete().await()
    signIn(volunteer)
    assertTrue(locationRef(otherVolunteer).get(Source.SERVER).await().exists())
  }

  @Test
  fun read_ofABlockedTeammatesPosition_byTheBlocker_isAllowed() = emulatorTest {
    shareTeamPositions()
    block(blocker = otherVolunteer, blocked = volunteer)

    // One way only: a rule reading the two uids the wrong way round fails here and nowhere else.
    signIn(otherVolunteer)
    assertTrue(locationRef(volunteer).get(Source.SERVER).await().exists())
  }

  @Test
  fun read_afterTheVolunteerBlockedTheManagerAndTheOrganizer_isAllowed() = emulatorTest {
    shareTeamPositions()
    block(blocker = volunteer, blocked = manager)
    block(blocker = volunteer, blocked = organizer)

    // A block is between teammates, so these two keep the position, by get and by the query.
    for (user in listOf(manager, organizer)) {
      signIn(user)
      assertTrue(locationRef(volunteer).get(Source.SERVER).await().exists())
      assertEquals(setOf(volunteer.uid, otherVolunteer.uid), sharedUids())
    }
  }

  @Test
  fun read_ofTheManagersPosition_afterTheyBlockedItsReaders_isAllowed() = emulatorTest {
    signIn(manager)
    locationRef(manager).set(location()).await()
    makeEventManager(otherManager, OTHER_TEAM_ID)
    block(blocker = manager, blocked = volunteer)
    block(blocker = manager, blocked = otherManager)

    // A block never hides a manager's own position. The second reader is also the heaviest case
    // the get rule has, so going over the ten document accesses it may make fails here first.
    for (user in listOf(volunteer, otherManager)) {
      signIn(user)
      assertTrue(locationRef(manager).get(Source.SERVER).await().exists())
    }
  }

  @Test
  fun write_byABlockedTeammate_isAllowed() = emulatorTest {
    block(blocker = otherVolunteer, blocked = volunteer)

    // A block takes a position away from the person blocked; it never stops them sharing theirs.
    signIn(volunteer)
    locationRef(volunteer).set(location()).await()
    signIn(manager)
    assertTrue(locationRef(volunteer).get(Source.SERVER).await().exists())
  }

  /**
   * The read already open, which the one-shot reads cannot stand for: the listener is live and
   * served by the server, since a position written there reaches it; no position reaches it once
   * the block is stored; and a fresh read is then refused with `PERMISSION_DENIED`.
   *
   * **When** an open listener is refused is not asserted. Firestore bills a rule evaluation "any
   * time you update the dependent documents in your rules"
   * (https://firebase.google.com/docs/firestore/pricing), the block being one of them, so the
   * refusal is expected without a position being written - but silence would not prove it.
   *
   * The block and the positions go through the admin API: signing the owner in would take this
   * listener's own permission away and prove nothing.
   */
  @Test
  fun listen_whenTheOwnerBlocksTheReader_isRefusedAndDeliversNoPosition() =
      emulatorTest(LISTENER_TEST_TIMEOUT_MILLIS) {
        shareTeamPositions()
        signIn(volunteer)
        val events = Channel<Result<Double?>>(Channel.UNLIMITED)
        val listener =
            locationRef(otherVolunteer).addSnapshotListener { snapshot, error ->
              events.trySend(
                  if (error != null) Result.failure(error)
                  else Result.success(snapshot?.getDouble("position.latitude"))
              )
            }
        try {
          // Live and served by the server, which the cache could not have supplied.
          moveAsAdmin(otherVolunteer, GENEVA_LATITUDE)
          assertEquals(GENEVA_LATITUDE, events.next(LAUSANNE_LATITUDE)?.getOrThrow())

          // The block alone, with nothing written to the position.
          blockAsAdmin(blocker = otherVolunteer, blocked = volunteer)
          val onTheBlock = events.next(GENEVA_LATITUDE)
          assertDeniedOrSilent("the block alone", onTheBlock)

          // A refused listener is closed and says nothing more, so it is waited on again only
          // when the block alone left it open.
          moveAsAdmin(otherVolunteer, LAUSANNE_LATITUDE)
          if (onTheBlock == null) {
            assertDeniedOrSilent("the position after it", events.next(GENEVA_LATITUDE))
          }
          assertDenied { locationRef(otherVolunteer).get(Source.SERVER).await() }
        } finally {
          listener.remove()
        }
      }

  @Test
  fun read_byAVolunteerTakenOutOfTheTeam_isDeniedExceptTheirOwnPosition() = emulatorTest {
    shareTeamPositions()

    signIn(organizer)
    teamRef(TEAM_ID).update("memberIds", listOf(otherVolunteer.uid)).await()

    // The team is read as it is now, so a former member no longer sees their teammates,
    signIn(volunteer)
    assertDenied { locationRef(otherVolunteer).get(Source.SERVER).await() }
    assertDenied { liveLocations().get(Source.SERVER).await() }
    // but still reads back the position they shared, until they delete it.
    assertTrue(locationRef(volunteer).get(Source.SERVER).await().exists())
  }

  @Test
  fun read_byAnotherTeamsMemberOrManagerOrAnOutsider_isDenied() = emulatorTest {
    val otherTeamMember = account()
    signIn(organizer)
    teamRef(OTHER_TEAM_ID).update("memberIds", listOf(otherTeamMember.uid)).await()
    shareTeamPositions()

    // Being a member of a team of the same event is not enough: only this team's members read it.
    for (user in listOf(otherTeamMember, otherManager, outsider)) {
      signIn(user)
      assertDenied { locationRef(volunteer).get(Source.SERVER).await() }
      assertDenied { liveLocations().get(Source.SERVER).await() }
    }
  }

  @Test
  fun read_afterATeammateTurnedTheConsentOff_stillAnswersTheQuery() = emulatorTest {
    shareTeamPositions()

    setSharing(otherVolunteer, false)

    // The rules read the path only, so one volunteer's consent cannot break the manager's query.
    // Their last position is still there: withdrawing the consent stops the updates, and it is the
    // volunteer's app that removes what was already shared.
    signIn(manager)
    assertEquals(setOf(volunteer.uid, otherVolunteer.uid), sharedUids())

    signIn(otherVolunteer)
    locationRef(otherVolunteer).delete().await()

    signIn(manager)
    assertEquals(setOf(volunteer.uid), sharedUids())
  }

  @Test
  fun delete_byTheVolunteer_isAllowedAfterLeavingTheTeam() = emulatorTest {
    signIn(volunteer)
    locationRef(volunteer).set(location()).await()

    signIn(organizer)
    teamRef(TEAM_ID).update("memberIds", listOf(otherVolunteer.uid)).await()

    signIn(volunteer)
    locationRef(volunteer).delete().await()

    signIn(manager)
    assertFalse(locationRef(volunteer).get(Source.SERVER).await().exists())
  }

  /**
   * The cleanup of #305: taking a volunteer out of a team is the organizer's doing, so the delete
   * that goes with it has to be theirs as well. The volunteer's own delete cannot cover it, their
   * device being offline, killed or uninstalled at that moment. It is that removal the delete is
   * allowed with: on its own, on a volunteer the team still has, it is refused, so no valid
   * position is taken off the manager's map while its owner stays in the team.
   */
  @Test
  fun delete_byTheOrganizer_isAllowedWithTheRemovalFromTheTeam() = emulatorTest {
    signIn(volunteer)
    locationRef(volunteer).set(location()).await()

    // The manager reads their team's positions but takes none out: they may write neither
    // memberIds nor managerId, so no removal of theirs needs it. Nor may a teammate, the manager
    // of another team, or a stranger.
    for (user in listOf(manager, otherVolunteer, otherManager, outsider)) {
      signIn(user)
      assertDenied { locationRef(volunteer).delete().await() }
    }
    // Nor the organizer, as long as the commit leaves the volunteer among the members, and not
    // by taking another member out in the same commit: it is this uid the condition reads.
    signIn(organizer)
    assertDenied { locationRef(volunteer).delete().await() }
    assertDenied {
      db.batch()
          .update(teamRef(TEAM_ID), "memberIds", FieldValue.arrayRemove(otherVolunteer.uid))
          .delete(locationRef(volunteer))
          .commit()
          .await()
    }
    signIn(manager)
    assertTrue(locationRef(volunteer).get(Source.SERVER).await().exists())

    // Both in one commit, as every path that takes a volunteer out of a team does.
    signIn(organizer)
    db.batch()
        .update(teamRef(TEAM_ID), "memberIds", FieldValue.arrayRemove(volunteer.uid))
        .delete(locationRef(volunteer))
        .commit()
        .await()

    signIn(manager)
    assertFalse(locationRef(volunteer).get(Source.SERVER).await().exists())
  }

  /**
   * The condition is the team the commit leaves behind, not its members alone: the manager's own
   * position, which their team and the event's other managers read, is held back like a member's.
   * The organizer takes it out in the commit that takes them out of the management, as a withdrawal
   * or a rejection does, and never on its own.
   */
  @Test
  fun delete_byTheOrganizer_ofTheManagersPosition_needsTheirRemoval() = emulatorTest {
    signIn(manager)
    locationRef(manager).set(location()).await()

    signIn(organizer)
    assertDenied { locationRef(manager).delete().await() }
    assertTrue(locationRef(manager).get(Source.SERVER).await().exists())

    db.batch()
        .update(teamRef(TEAM_ID), "managerId", null)
        .delete(locationRef(manager))
        .commit()
        .await()

    assertEquals(emptySet<String>(), sharedUids())
  }

  /**
   * A team written before these rules may hold a memberIds that is not a list, which holds nobody
   * rather than failing the request, as the team's own managerIsNotAMember reads it too. Its
   * positions can still be taken out, instead of the team keeping them until the event's period is
   * over.
   */
  @Test
  fun delete_byTheOrganizer_underATeamWithAMalformedMemberIds_isAllowed() = emulatorTest {
    signIn(volunteer)
    locationRef(volunteer).set(location()).await()

    // Written by the admin API: the rules refuse a memberIds that is not a list (isValidTeam).
    FirestoreEmulatorAdmin.writeDocument(
        teamRef(TEAM_ID).path,
        mapOf("managerId" to manager.uid, "memberIds" to volunteer.uid),
    )

    signIn(organizer)
    locationRef(volunteer).delete().await()

    signIn(manager)
    assertEquals(emptySet<String>(), sharedUids())
  }

  /**
   * What is left to the organizer is a position outside the team: one whose owner has no place in
   * it any more, which their own app may no longer be there to clear, and one under a team that is
   * gone, which is how deleting a team or its event takes the positions with it.
   */
  @Test
  fun delete_byTheOrganizer_ofAPositionOutsideTheTeam_isAllowed() = emulatorTest {
    signIn(volunteer)
    locationRef(volunteer).set(location()).await()

    // What a volunteer taken out of the team without their position leaves behind, and what a
    // pending applicant, who is in no team either, would leave.
    signIn(organizer)
    teamRef(TEAM_ID).update("memberIds", FieldValue.arrayRemove(volunteer.uid)).await()
    locationRef(volunteer).delete().await()
    signIn(manager)
    assertEquals(emptySet<String>(), sharedUids())

    // And one under a team that is gone: the team goes with its public card, and the position is
    // left under it, as a Firestore delete leaves every subcollection. Nobody reads it back then,
    // so the call going through without a denial is the whole assertion.
    signIn(otherVolunteer)
    locationRef(otherVolunteer).set(location()).await()
    signIn(organizer)
    teamRef(TEAM_ID).deleteTeam()
    locationRef(otherVolunteer).delete().await()
  }

  @Test
  fun access_afterTheEventIsDeleted_isDeniedExceptTheVolunteersOwnDelete() = emulatorTest {
    signIn(volunteer)
    locationRef(volunteer).set(location()).await()

    signIn(organizer)
    // Marked first, as the deletion of an event must be (#799).
    db.collection(EVENTS).document(eventId).update("deleting", true).await()
    db.collection(EVENTS).document(eventId).delete().await()
    // Deleting a document leaves its subcollections behind, so the team and the position are both
    // still stored under an event that is gone. Read as an admin: with the event gone, nobody is
    // its organizer any more, so nobody reads the team (#474).
    assertTrue(FirestoreEmulatorAdmin.documentExists(teamRef(TEAM_ID).path))

    // Neither the manager nor a member of that team reads the position or the collection any more.
    for (user in listOf(manager, otherVolunteer)) {
      signIn(user)
      assertDenied { locationRef(volunteer).get(Source.SERVER).await() }
      assertDenied { liveLocations().get(Source.SERVER).await() }
    }

    // Nor does a volunteer share a position under it, whether a first one or an update.
    signIn(otherVolunteer)
    assertDenied { locationRef(otherVolunteer).set(location()).await() }
    signIn(volunteer)
    assertDenied {
      locationRef(volunteer).set(location(LAUSANNE_LATITUDE, LAUSANNE_LONGITUDE)).await()
    }

    // The cleanup stays possible: the volunteer still deletes what they shared. Nobody may read it
    // back now, so the call going through without a denial is the whole assertion.
    locationRef(volunteer).delete().await()
  }

  // ── The staff channel (#889) ──

  @Test
  fun staff_shareByTheOrganizer_isReadByTheEventsManagers() = emulatorTest {
    signIn(organizer)
    staffRef(organizer).set(location()).await()
    staffRef(organizer).set(location(LAUSANNE_LATITUDE, LAUSANNE_LONGITUDE)).await()
    makeEventManagers(mapOf(manager to TEAM_ID, otherManager to OTHER_TEAM_ID))

    for (user in listOf(manager, otherManager, organizer)) {
      signIn(user)
      val stored = staffRef(organizer).get(Source.SERVER).await()
      assertEquals(LAUSANNE_LATITUDE, stored.getDouble("position.latitude"))
      assertEquals(
          setOf(organizer.uid),
          liveLocations(STAFF).get(Source.SERVER).await().documents.map { it.id }.toSet(),
      )
    }
  }

  @Test
  fun staff_write_byAnyoneButTheOrganizer_isDenied() = emulatorTest {
    makeEventManagers(mapOf(manager to TEAM_ID), alsoTakingPart = listOf(volunteer))

    // Each one with sharing on and under their own uid: only being the organizer is missing.
    for (user in listOf(manager, volunteer, outsider)) {
      signIn(user)
      assertDenied { staffRef(user).set(location()).await() }
    }
  }

  @Test
  fun staff_write_byTheOrganizerWithoutTheConsent_isDenied() = emulatorTest {
    setSharing(organizer, false)

    assertDenied { staffRef(organizer).set(location()).await() }
  }

  @Test
  fun staff_read_byAVolunteerAManagerNotParticipatingOrAnOutsider_isDenied() = emulatorTest {
    signIn(organizer)
    staffRef(organizer).set(location()).await()
    paths += FirestoreEmulatorAdmin.createParticipants(eventId, listOf(volunteer.uid))
    // In the managers index without taking part, as a manager who withdrew would be.
    val entry = "events/$eventId/managers/${otherManager.uid}"
    FirestoreEmulatorAdmin.createDocument(entry, mapOf("teamIds" to listOf(OTHER_TEAM_ID)))
    paths += entry

    for (user in listOf(volunteer, otherManager, outsider)) {
      signIn(user)
      assertDenied { staffRef(organizer).get(Source.SERVER).await() }
      assertDenied { liveLocations(STAFF).get(Source.SERVER).await() }
    }
  }

  @Test
  fun staff_access_afterTheEventEnds_isDeniedExceptTheOrganizersDelete() = emulatorTest {
    signIn(organizer)
    staffRef(organizer).set(location()).await()
    makeEventManager(manager, TEAM_ID)
    setEventPeriod(minutesFromNow(-240), minutesFromNow(-120))

    signIn(manager)
    assertDenied { staffRef(organizer).get(Source.SERVER).await() }
    signIn(organizer)
    assertDenied { staffRef(organizer).set(location(measuredAt = LATER_MEASURE)).await() }
    staffRef(organizer).delete().await()
  }

  @Test
  fun createTeam_underTheIdOfTheStaffChannel_isDenied() = emulatorTest {
    signIn(organizer)

    // With its public card, as the rules require of any team (#474), so only the id is refused.
    assertDenied {
      teamRef(STAFF).setTeam(mapOf("managerId" to manager.uid, "memberIds" to emptyList<String>()))
    }
  }

  @Test
  fun create_withMalformedOrUnexpectedFields_isDenied() = emulatorTest {
    signIn(volunteer)
    val valid = location()
    for (invalid in
        listOf(
            location(latitude = 90.1),
            location(longitude = -180.1),
            location(measuredAt = "2026-10-31T09:00:00Z"),
            // The uid is the document id: storing it again would be a second source of truth.
            valid + ("userId" to volunteer.uid),
            valid - "measuredAt",
            valid - "position",
            mapOf("position" to GENEVA_LATITUDE, "measuredAt" to MEASURED_AT),
            mapOf("position" to mapOf("latitude" to GENEVA_LATITUDE), "measuredAt" to MEASURED_AT),
            mapOf(
                "position" to
                    mapOf(
                        "latitude" to GENEVA_LATITUDE,
                        "longitude" to GENEVA_LONGITUDE,
                        "accuracyMeters" to 5.0,
                    ),
                "measuredAt" to MEASURED_AT,
            ),
        )) {
      assertDenied { locationRef(volunteer).set(invalid).await() }
    }

    // The valid position is accepted, so the rules do not simply refuse everything.
    locationRef(volunteer).set(valid).await()
  }

  @Test
  fun signedOutUser_cannotReadOrWrite() = emulatorTest {
    signIn(volunteer)
    locationRef(volunteer).set(location()).await()
    auth.signOut()

    assertDenied { locationRef(volunteer).get(Source.SERVER).await() }
    assertDenied { liveLocations().get(Source.SERVER).await() }
    assertDenied { locationRef(volunteer).set(location()).await() }
    assertDenied { locationRef(volunteer).delete().await() }
  }

  /**
   * Creates an event of [organizer], ongoing so its positions may be shared, with [TEAM_ID], led by
   * [manager] with [volunteer] and [otherVolunteer] as members, and [OTHER_TEAM_ID], led by
   * [otherManager] with no member.
   */
  private suspend fun event(): String {
    signIn(organizer)
    val ref = db.collection(EVENTS).document()
    paths += ref.path
    ref.set(
            mapOf(
                "organizerId" to organizer.uid,
                "startAt" to minutesFromNow(-60),
                "endAt" to minutesFromNow(60),
            )
        )
        .await()
    createTeam(TEAM_ID, manager, listOf(volunteer.uid, otherVolunteer.uid), ref.id)
    createTeam(OTHER_TEAM_ID, otherManager, emptyList(), ref.id)
    return ref.id
  }

  /**
   * Makes [user] a manager of the event, as the admin channel knows them: a participant whose entry
   * in the managers index lists [teamId]. Both are written by the admin API, whatever the rules
   * say.
   */
  private suspend fun makeEventManager(user: Account, teamId: String) =
      makeEventManagers(mapOf(user to teamId))

  /**
   * Makes each user of [teamIds] a manager of the event, as [makeEventManager] does, and the users
   * of [alsoTakingPart] its participants. The event has one participants document, so a test writes
   * them all at once rather than calling [makeEventManager] twice, which would create it twice.
   */
  private suspend fun makeEventManagers(
      teamIds: Map<Account, String>,
      alsoTakingPart: List<Account> = emptyList(),
  ) {
    val participants = (teamIds.keys + alsoTakingPart).map { it.uid }
    paths += FirestoreEmulatorAdmin.createParticipants(eventId, participants)
    for ((user, teamId) in teamIds) {
      val entry = "events/$eventId/managers/${user.uid}"
      FirestoreEmulatorAdmin.createDocument(entry, mapOf("teamIds" to listOf(teamId)))
      paths += entry
    }
  }

  /** Moves the event's period, the way a test places itself before, during or after it. */
  private suspend fun setEventPeriod(startAt: Timestamp, endAt: Timestamp) {
    signIn(organizer)
    db.collection(EVENTS).document(eventId).update("startAt", startAt, "endAt", endAt).await()
  }

  /** A timestamp [minutes] from now, negative for the past, to place a period or a measure. */
  private fun minutesFromNow(minutes: Long) = Timestamp(Instant.now().epochSecond + minutes * 60, 0)

  private suspend fun createTeam(
      teamId: String,
      manager: Account,
      memberIds: List<String>,
      eventId: String,
  ) {
    val ref = teamRef(teamId, eventId)
    paths += listOf(ref.path, ref.publicCard().path)
    ref.setTeam(mapOf("managerId" to manager.uid, "memberIds" to memberIds))
  }

  /** Shares a position for both members of [TEAM_ID], each signed in as themself. */
  private suspend fun shareTeamPositions() {
    signIn(volunteer)
    locationRef(volunteer).set(location()).await()
    signIn(otherVolunteer)
    locationRef(otherVolunteer).set(location(LAUSANNE_LATITUDE, LAUSANNE_LONGITUDE)).await()
  }

  /** The uids the signed-in user sees in the collection of [TEAM_ID]. */
  private suspend fun sharedUids(): Set<String> =
      liveLocations().get(Source.SERVER).await().documents.map { it.id }.toSet()

  private fun teamRef(teamId: String, eventId: String = this.eventId) =
      db.collection(EVENTS).document(eventId).collection(TEAMS).document(teamId)

  private fun liveLocations(teamId: String = TEAM_ID) = teamRef(teamId).collection(LIVE_LOCATIONS)

  private fun locationRef(user: Account, teamId: String = TEAM_ID): DocumentReference =
      liveLocations(teamId).document(user.uid).also { paths += it.path }

  /** [user]'s position in the staff channel, under no team document. */
  private fun staffRef(user: Account): DocumentReference = locationRef(user, STAFF)

  private fun location(
      latitude: Double = GENEVA_LATITUDE,
      longitude: Double = GENEVA_LONGITUDE,
      measuredAt: Any = MEASURED_AT,
  ): Map<String, Any> =
      mapOf(
          "position" to mapOf("latitude" to latitude, "longitude" to longitude),
          "measuredAt" to measuredAt,
      )

  /**
   * The next event that says something new: a refusal, or a position other than [seen]. A
   * re-delivery of [seen] is skipped, a listener answering from the cache and then from the server,
   * as is a snapshot with no position, which a document the cache does not hold is raised with.
   * Null when nothing else arrives within [LISTENER_WAIT_MILLIS].
   */
  private suspend fun Channel<Result<Double?>>.next(seen: Double): Result<Double?>? =
      withTimeoutOrNull(LISTENER_WAIT_MILLIS) {
        var event = receive()
        while (event.isSuccess && event.getOrNull().let { it == null || it == seen }) {
          event = receive()
        }
        event
      }

  /** Fails unless [event] is a permission denial or nothing at all, never a position. */
  private fun assertDeniedOrSilent(after: String, event: Result<Double?>?) =
      assertTrue(
          "Expected a permission denial or nothing after $after, got $event",
          event == null || isDenial(event.exceptionOrNull()),
      )

  /** Blocks [blocked] for [blocker], which signs [blocker] in. */
  private suspend fun block(blocker: Account, blocked: Account) {
    signIn(blocker)
    blockRef(blocker, blocked).set(mapOf(BLOCKED_AT to FieldValue.serverTimestamp())).await()
  }

  /** Blocks [blocked] for [blocker] without touching who is signed in. */
  private suspend fun blockAsAdmin(blocker: Account, blocked: Account) =
      FirestoreEmulatorAdmin.writeDocument(
          blockRef(blocker, blocked).path,
          mapOf(BLOCKED_AT to MEASURED_AT),
      )

  private fun blockRef(blocker: Account, blocked: Account): DocumentReference =
      db.collection(USERS)
          .document(blocker.uid)
          .collection(BLOCKED_USERS)
          .document(blocked.uid)
          .also { paths += it.path }

  /** Moves [user]'s position to [latitude] in place, signing nobody in. */
  private suspend fun moveAsAdmin(user: Account, latitude: Double) =
      FirestoreEmulatorAdmin.writeDocument(
          locationRef(user).path,
          location(latitude = latitude, measuredAt = LATER_MEASURE),
      )

  /** Signs [user] in and sets the consent in their own profile, the way the settings would. */
  private suspend fun setSharing(user: Account, enabled: Boolean) {
    signIn(user)
    db.collection(USERS).document(user.uid).update(LOCATION_SHARING_ENABLED, enabled).await()
  }

  /** A new account, signed in, with a profile that shares its location. */
  private suspend fun account(): Account {
    val email = "live-location-${UUID.randomUUID()}@example.test"
    val password = "test-password-123"
    val user =
        checkNotNull(
            auth
                .signInForFirestore { auth.createUserWithEmailAndPassword(email, password).await() }
                .user
        )
    val profile = db.collection(USERS).document(user.uid)
    paths += profile.path
    // The rules only let a profile start with the consent off, as the app's opt-in does.
    profile
        .set(
            mapOf(
                "displayName" to "Volunteer",
                "email" to email,
                LOCATION_SHARING_ENABLED to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "acceptedTermsVersion" to CURRENT_TERMS_VERSION,
                "termsAcceptedAt" to FieldValue.serverTimestamp(),
            )
        )
        .await()
    profile.update(LOCATION_SHARING_ENABLED, true).await()
    return Account(user.uid, EmailAuthProvider.getCredential(email, password)).also {
      accounts += it
    }
  }

  private suspend fun signIn(user: Account) {
    auth.signInForFirestore { auth.signInWithCredential(user.credential).await() }
  }

  private suspend fun assertDenied(block: suspend () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()
    assertTrue("Expected permission denial, got $failure", isDenial(failure))
  }

  private fun isDenial(failure: Throwable?) =
      failure is FirebaseFirestoreException &&
          failure.code == FirebaseFirestoreException.Code.PERMISSION_DENIED

  private data class Account(val uid: String, val credential: AuthCredential)

  private companion object {
    const val EVENTS = "events"
    const val TEAMS = "teams"
    const val LIVE_LOCATIONS = "liveLocations"
    const val USERS = "users"
    const val BLOCKED_USERS = "blockedUsers"
    const val BLOCKED_AT = "blockedAt"
    const val LOCATION_SHARING_ENABLED = "locationSharingEnabled"
    const val TEAM_ID = "team-bar"
    const val OTHER_TEAM_ID = "team-logistics"
    const val STAFF = LiveLocationTarget.STAFF_CHANNEL
    const val GENEVA_LATITUDE = 46.2044
    const val GENEVA_LONGITUDE = 6.1432
    const val LAUSANNE_LATITUDE = 46.5197
    const val LAUSANNE_LONGITUDE = 6.6323
    val MEASURED_AT = Timestamp(1_762_000_000, 0)
    val EARLIER_MEASURE = Timestamp(MEASURED_AT.seconds - 600, 0)
    val LATER_MEASURE = Timestamp(MEASURED_AT.seconds + 600, 0)

    /** How long a listener is given to answer a change, or to be refused one. */
    const val LISTENER_WAIT_MILLIS = 10_000L

    /** Room for two of those waits, the admin writes and a slow CI emulator. */
    const val LISTENER_TEST_TIMEOUT_MILLIS = 60_000L
  }
}
