// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.Account
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.assertDenied
import com.swent.shifter.firebase.createTestAccount
import com.swent.shifter.firebase.deleteTeam
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.publicCard
import com.swent.shifter.firebase.setTeam
import com.swent.shifter.firebase.signIn
import com.swent.shifter.firebase.step
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepositoryFirestore
import com.swent.shifter.model.team.FirestoreTeamRepository
import com.swent.shifter.model.team.PublicTeamSchema
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.team.TeamSchema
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
 * Security rules of the `teams` and `missions` subcollections of an event, run against the
 * Firestore emulator: the organizer writes them, the organizer and the accepted participants read
 * them, and nobody else does either, except the teams, which any signed-in user reads to pick one
 * before applying. The shifts, never edited, have their own `ShiftRulesTest`. Only the organizer
 * reads the event's participants, and a volunteer leaves their team only by withdrawing.
 *
 * Documents are written as raw maps with only what the rules look at (see [content]): the mappers
 * are covered by their own tests.
 */
@RunWith(AndroidJUnit4::class)
class EventSubcollectionRulesTest {

  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore

  /** Paths deleted in [cleanUp] through the emulator's admin API, whatever the rules allow. */
  private val paths = mutableSetOf<String>()

  /** Auth accounts deleted in [cleanUp], so the emulator does not keep them between tests. */
  private val accounts = mutableListOf<Account>()

  private lateinit var organizer: Account
  private lateinit var participant: Account
  private lateinit var outsider: Account
  private lateinit var eventId: String
  private lateinit var teamId: String

  @Before
  fun setUp() = emulatorTest {
    organizer = account()
    participant = account()
    outsider = account()
    eventId = event()
    acceptAsParticipant(participant)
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
  fun theOrganizerWritesAndReadsEverySubcollection() = emulatorTest {
    signIn(organizer)

    SUBCOLLECTIONS.forEach { subcollection ->
      val document = newDocument(subcollection)
      create(subcollection, document, "created")
      rename(subcollection, document, "updated")

      assertEquals(
          "updated",
          document.get(Source.SERVER).await().getString(textField(subcollection)),
      )
      assertTrue(document.id in ids(subcollection))
      if (subcollection == "teams") document.deleteTeam() else document.delete().await()
    }
  }

  @Test
  fun theOrganizerCreatesAndDeletesATeamOnlyWithItsPublicCard() = emulatorTest {
    signIn(organizer)
    val team = newDocument("teams")
    paths += team.publicCard().path

    assertDenied { team.set(mapOf("name" to "Bar")).await() }
    assertDenied {
      db.batch()
          .set(team, mapOf("name" to "Bar"))
          .set(team.publicCard(), mapOf("name" to "Pub", "description" to null, "icon" to null))
          .commit()
          .await()
    }
    team.setTeam(mapOf("name" to "Bar"))

    assertDenied { team.delete().await() }
    team.deleteTeam()
    assertFalse(team.get(Source.SERVER).await().exists())
  }

  @Test
  fun theOrganizerDeletesATeamCreatedBeforeThePublicCards() = emulatorTest {
    // A team written before #474 has no card: deleting it alone leaves none, so it never blocks
    // the deletion of its event.
    val team = newDocument("teams")
    step("write a team without a card") {
      FirestoreEmulatorAdmin.createDocument(team.path, mapOf("name" to "Bar"))
    }
    signIn(organizer)

    team.delete().await()

    assertFalse(team.get(Source.SERVER).await().exists())
  }

  @Test
  fun aParticipantReadsEverySubcollectionButCannotWrite() = emulatorTest {
    val documents = SUBCOLLECTIONS.associateWith { writeAsOrganizer(it) }
    signIn(participant)

    documents.forEach { (subcollection, document) ->
      assertTrue(document.get(Source.SERVER).await().exists())
      assertTrue(document.id in ids(subcollection))
      assertDenied { document.update(textField(subcollection), "changed").await() }
      assertDenied { document.delete().await() }
      assertDenied { newDocument(subcollection).set(content(subcollection, "mine")).await() }
    }
  }

  @Test
  fun anOutsiderCanNeitherReadNorWriteTeamsOrMissions() = emulatorTest {
    val documents = PRIVATE_SUBCOLLECTIONS.associateWith { writeAsOrganizer(it) }
    signIn(outsider)

    documents.forEach { (subcollection, document) ->
      assertDenied { document.get(Source.SERVER).await() }
      assertDenied { collection(subcollection).get(Source.SERVER).await() }
      assertDenied { document.update(textField(subcollection), "changed").await() }
      assertDenied { newDocument(subcollection).set(content(subcollection, "mine")).await() }
    }
  }

  @Test
  fun anOutsiderReadsTheTeamsPublicCardsOnly() = emulatorTest {
    val team = writeAsOrganizer("teams")
    signIn(outsider)

    assertEquals(
        "original",
        team.publicCard().get(Source.SERVER).await().getString(TeamSchema.NAME),
    )
    assertTrue(team.id in ids(PublicTeamSchema.COLLECTION))
    assertDenied { team.get(Source.SERVER).await() }
    assertDenied { collection("teams").get(Source.SERVER).await() }
    assertDenied { team.deleteTeam() }
    assertDenied { newDocument("teams").setTeam(mapOf("name" to "mine")) }
  }

  @Test
  fun aPendingCandidateReadsTheCardsButNotTheTeams() = emulatorTest {
    signIn(outsider)
    paths += "${EventSchema.COLLECTION}/$eventId/membershipRequests/${outsider.uid}"
    MembershipRequestRepositoryFirestore(db, auth).apply(eventId, request(outsider))

    assertEquals(
        listOf(teamId),
        FirestoreTeamRepository(db, auth).getTeamChoices(eventId).map { it.id },
    )
    assertDenied { collection("teams").document(teamId).get(Source.SERVER).await() }
    assertDenied { collection("teams").get(Source.SERVER).await() }
  }

  @Test
  fun aTeamsManagerWhoIsNoParticipantReadsTheTeamTheyManage() = emulatorTest {
    signIn(organizer)
    val other = newDocument("teams").also { it.setTeam(mapOf("name" to "Other")) }
    paths += other.publicCard().path
    collection("teams").document(teamId).update("managerId", outsider.uid).await()

    signIn(outsider)
    // The query of TeamRepository.getTeamsManagedBy.
    val managed = collection("teams").whereEqualTo(TeamSchema.MANAGER_ID, outsider.uid)
    assertEquals(listOf(teamId), managed.get(Source.SERVER).await().documents.map { it.id })
    assertTrue(collection("teams").document(teamId).get(Source.SERVER).await().exists())
    assertDenied { other.get(Source.SERVER).await() }
  }

  @Test
  fun aTeamsMemberWhoIsNoParticipantReadsTheTeamTheyAreIn() = emulatorTest {
    signIn(organizer)
    val other = newDocument("teams").also { it.setTeam(mapOf("name" to "Other")) }
    paths += other.publicCard().path
    collection("teams")
        .document(teamId)
        .update("memberIds", FieldValue.arrayUnion(outsider.uid))
        .await()

    signIn(outsider)
    // The query of TeamRepository.getTeamsOfMember, and of the account deletion.
    val joined = collection("teams").whereArrayContains(TeamSchema.MEMBER_IDS, outsider.uid)
    assertEquals(listOf(teamId), joined.get(Source.SERVER).await().documents.map { it.id })
    assertTrue(collection("teams").document(teamId).get(Source.SERVER).await().exists())
    assertDenied { other.get(Source.SERVER).await() }
  }

  @Test
  fun onlyTheOrganizerReadsTheParticipants() = emulatorTest {
    val participants = db.collection("eventParticipants").document(eventId)

    signIn(organizer)
    assertEquals(
        listOf(participant.uid),
        participants.get(Source.SERVER).await().get("participantIds"),
    )

    signIn(participant)
    assertDenied { participants.get(Source.SERVER).await() }

    signIn(outsider)
    assertDenied { participants.get(Source.SERVER).await() }
  }

  @Test
  fun aParticipantLeavesTheirTeamOnlyByWithdrawing() = emulatorTest {
    val team = collection("teams").document(teamId)

    signIn(outsider)
    assertDenied { team.update("memberIds", FieldValue.arrayRemove(participant.uid)).await() }
    // Removing themself, who is not a member, changes nothing: still not a withdrawal.
    assertDenied { team.update("memberIds", FieldValue.arrayRemove(outsider.uid)).await() }

    signIn(participant)
    // Their request still exists, and they may not change anyone else's membership.
    assertDenied { team.update("memberIds", FieldValue.arrayRemove(participant.uid)).await() }
    assertDenied { team.update("memberIds", FieldValue.arrayUnion(outsider.uid)).await() }
    MembershipRequestRepositoryFirestore(db, auth).withdraw(eventId, participant.uid)

    signIn(organizer)
    assertEquals(emptyList<String>(), team.get(Source.SERVER).await().get("memberIds"))
  }

  @Test
  fun aManagerLeavesTheirTeamOnlyByWithdrawing() = emulatorTest {
    val team = collection("teams").document(teamId)
    signIn(organizer)
    // What setManager writes: the manager leaves the members to lead them.
    team.update(mapOf("managerId" to participant.uid, "memberIds" to emptyList<String>())).await()

    signIn(outsider)
    assertDenied { team.update("managerId", null).await() }

    signIn(participant)
    // Their request still exists, and they may not hand the team over to someone else.
    assertDenied { team.update("managerId", null).await() }
    assertDenied { team.update("managerId", outsider.uid).await() }
    MembershipRequestRepositoryFirestore(db, auth).withdraw(eventId, participant.uid)

    signIn(organizer)
    val stored = team.get(Source.SERVER).await()
    assertEquals(null, stored.get("managerId"))
    assertEquals(emptyList<String>(), stored.get("memberIds"))
  }

  @Test
  fun onlyTheOrganizerSetsATeamsManager() = emulatorTest {
    val teams = FirestoreTeamRepository(db, auth)
    signIn(organizer)
    val team =
        teams
            .createTeam(
                Team(
                    eventId = eventId,
                    name = "Logistics",
                    description = "Move the equipment around the site",
                    icon = "truck",
                    memberIds = listOf(participant.uid),
                    createdAt = Instant.EPOCH,
                )
            )
            .value
    paths += "${EventSchema.COLLECTION}/$eventId/teams/${team.id}"

    signIn(participant)
    assertManagerDenied { teams.setManager(eventId, team.id, participant.uid) }
    signIn(outsider)
    assertManagerDenied { teams.setManager(eventId, team.id, participant.uid) }

    signIn(organizer)
    teams.setManager(eventId, team.id, participant.uid)
    assertEquals(participant.uid, teams.getTeam(eventId, team.id)?.managerId)
  }

  @Test
  fun theOrganizerNeverPutsTheManagerAmongTheMembers() = emulatorTest {
    val team = collection("teams").document(teamId)
    signIn(organizer)

    assertDenied {
      newDocument("teams")
          .setTeam(mapOf("managerId" to participant.uid, "memberIds" to listOf(participant.uid)))
    }
    // participant is already a member of the team: appointing them must take them out of it.
    assertDenied { team.update("managerId", participant.uid).await() }
    assertDenied {
      team.update(mapOf("managerId" to outsider.uid, "memberIds" to listOf(outsider.uid))).await()
    }
    team.update(mapOf("managerId" to participant.uid, "memberIds" to emptyList<String>())).await()

    assertEquals(participant.uid, team.get(Source.SERVER).await().getString("managerId"))
  }

  @Test
  fun theOrganizerCreatesTeamsWithTheirEventInOneCommit() = emulatorTest {
    // The event creation writes its teams with it (#415): the rules read the organizer as the
    // commit leaves the event, which does not exist before it.
    signIn(organizer)
    val event = db.collection(EventSchema.COLLECTION).document()
    val team = event.collection("teams").document()
    paths += listOf(event.path, team.path, team.publicCard().path)
    val fields =
        mapOf(TeamSchema.NAME to "Bar", TeamSchema.DESCRIPTION to "", TeamSchema.ICON to "star")

    db.batch()
        .set(event, mapOf(EventSchema.ORGANIZER_ID to organizer.uid))
        .set(team, fields)
        .set(team.publicCard(), fields)
        .commit()
        .await()

    assertTrue(team.get(Source.SERVER).await().exists())
    assertTrue(team.publicCard().get(Source.SERVER).await().exists())
  }

  @Test
  fun aTeamWithItsCardUnderAMissingEvent_isRefused() = emulatorTest {
    // Read after the commit, the event is still missing: nobody organizes it.
    signIn(organizer)
    val team = collection("teams", "missing-" + UUID.randomUUID()).document()
    paths += listOf(team.path, team.publicCard().path)
    val fields =
        mapOf(TeamSchema.NAME to "Bar", TeamSchema.DESCRIPTION to "", TeamSchema.ICON to "star")

    assertDenied { db.batch().set(team, fields).set(team.publicCard(), fields).commit().await() }
  }

  @Test
  fun anOutsiderCreatesNoTeamUnderTheEventOfAnother() = emulatorTest {
    signIn(outsider)
    val team = newDocument("teams")
    paths += team.publicCard().path
    val fields =
        mapOf(TeamSchema.NAME to "Bar", TeamSchema.DESCRIPTION to "", TeamSchema.ICON to "star")

    assertDenied { db.batch().set(team, fields).set(team.publicCard(), fields).commit().await() }
  }

  @Test
  fun nobodyWritesOrReadsUnderAMissingEvent() = emulatorTest {
    // Without an event there is no organizer, so not even the user writing first may claim it.
    val missingEventId = "missing-" + UUID.randomUUID()
    signIn(organizer)

    SUBCOLLECTIONS.forEach { subcollection ->
      val document = collection(subcollection, missingEventId).document()
      paths += document.path
      assertDenied { document.set(content(subcollection, "orphan")).await() }
    }
    PRIVATE_SUBCOLLECTIONS.forEach { subcollection ->
      assertDenied { collection(subcollection, missingEventId).get(Source.SERVER).await() }
    }
  }

  /** Creates the event, owned by [organizer], with the team its volunteers apply to. */
  private suspend fun event(): String {
    signIn(organizer)
    val event = db.collection(EventSchema.COLLECTION).document()
    paths += event.path
    paths += "eventParticipants/${event.id}"
    event.set(mapOf(EventSchema.ORGANIZER_ID to organizer.uid)).await()
    val team = event.collection("teams").document()
    paths += listOf(team.path, team.publicCard().path)
    team.setTeam(
        mapOf(
            TeamSchema.NAME to "Welcome",
            TeamSchema.DESCRIPTION to "",
            TeamSchema.ICON to "star",
            TeamSchema.MEMBER_IDS to emptyList<String>(),
        )
    )
    teamId = team.id
    return event.id
  }

  /** Makes [user] a participant through the real flow: they apply, the organizer accepts. */
  private suspend fun acceptAsParticipant(user: Account) {
    val requests = MembershipRequestRepositoryFirestore(db, auth)
    signIn(user)
    paths += "${EventSchema.COLLECTION}/$eventId/membershipRequests/${user.uid}"
    requests.apply(eventId, request(user))
    signIn(organizer)
    requests.accept(eventId, user.uid)
  }

  /** The request of [user] to join the event's team. */
  private fun request(user: Account) =
      MembershipRequest(
          userId = user.uid,
          teamId = teamId,
          availability = listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(3600))),
          createdAt = Instant.EPOCH,
      )

  private suspend fun writeAsOrganizer(subcollection: String): DocumentReference {
    signIn(organizer)
    return newDocument(subcollection).also { create(subcollection, it, "original") }
  }

  /** Creates [document] in [subcollection], a team with its public card, as the rules require. */
  private suspend fun create(subcollection: String, document: DocumentReference, name: String) {
    if (subcollection == "teams") {
      paths += document.publicCard().path
      document.setTeam(content(subcollection, name))
    } else {
      document.set(content(subcollection, name)).await()
    }
  }

  /**
   * A valid document of [subcollection]: the rules require a mission to say whether it is
   * completed, so a denial in these tests comes from who writes, not from a missing field.
   */
  private fun content(subcollection: String, name: String): Map<String, Any> =
      if (subcollection == "missions") mapOf(textField(subcollection) to name, "completed" to false)
      else mapOf(textField(subcollection) to name)

  /** A string field of [subcollection]'s schema, which the rules let the organizer write. */
  private fun textField(subcollection: String): String =
      when (subcollection) {
        "missions" -> "title"
        else -> "name"
      }

  /**
   * Sets the text field of [document], in [subcollection], to [name]. A team's new name goes with
   * its public card in the same commit, as the rules require (#474). The card copies the team's
   * description and icon, which these tests never write, so null.
   */
  private suspend fun rename(subcollection: String, document: DocumentReference, name: String) {
    val batch = db.batch().update(document, textField(subcollection), name)
    if (subcollection == "teams") {
      val card = collection(PublicTeamSchema.COLLECTION).document(document.id)
      paths += card.path
      batch.set(
          card,
          mapOf(TeamSchema.NAME to name, TeamSchema.DESCRIPTION to null, TeamSchema.ICON to null),
      )
    }
    batch.commit().await()
  }

  private fun collection(subcollection: String, eventId: String = this.eventId) =
      db.collection(EventSchema.COLLECTION).document(eventId).collection(subcollection)

  private suspend fun ids(subcollection: String): List<String> =
      collection(subcollection).get(Source.SERVER).await().documents.map { it.id }

  private fun newDocument(subcollection: String): DocumentReference =
      collection(subcollection).document().also { paths += it.path }

  private suspend fun account() = createTestAccount("rules").also { accounts += it }

  /** setManager reads the team, then writes it: only the write is denied. */
  private suspend fun assertManagerDenied(block: suspend () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()
    assertTrue(
        "expected a permission denial, but was: $failure",
        failure is TeamRepositoryException.PermissionDenied,
    )
  }

  private companion object {
    val SUBCOLLECTIONS = listOf("teams", "missions")

    /**
     * The subcollections only the organizer and the participants read: a team, also its manager and
     * members, whom these tests read with their own queries.
     */
    val PRIVATE_SUBCOLLECTIONS = listOf("teams", "missions")
  }
}
