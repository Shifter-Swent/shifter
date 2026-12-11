// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.team

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signInForFirestore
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
 * The public cards of the teams, `events/{eventId}/publicTeams/{teamId}` (#474): their
 * `firestore.rules`, written with the raw SDK so they are checked on their own, and
 * [FirestoreTeamRepository.ensurePublicCards], which writes those of the teams created before them.
 *
 * Every denial has an allowed counterpart, so a test cannot pass because its setup is broken.
 */
@RunWith(AndroidJUnit4::class)
class PublicTeamCardsTest {
  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val repository = FirestoreTeamRepository(db, auth)
  private val paths = mutableSetOf<String>()
  private lateinit var organizer: Account
  private lateinit var stranger: Account
  private lateinit var eventId: String

  @Before
  fun setUp() = emulatorTest {
    organizer = account()
    stranger = account()
    eventId = "event-${UUID.randomUUID()}"
    paths += "events/$eventId"
    FirestoreEmulatorAdmin.createDocument("events/$eventId", mapOf("organizerId" to organizer.uid))
    teamAsAdmin(TEAM_ID)
  }

  @After
  fun cleanUp() = emulatorTest {
    try {
      // In one commit: a test of many teams leaves too many documents to delete one by one.
      FirestoreEmulatorAdmin.deleteDocuments(paths.toList())
    } finally {
      auth.signOut()
    }
  }

  @Test
  fun card_equalToItsTeam_isWrittenByTheOrganizerOnly() = emulatorTest {
    signIn(stranger)
    assertDenied { card(TEAM_ID).set(BAR).await() }

    signIn(organizer)
    card(TEAM_ID).set(BAR).await()
  }

  @Test
  fun card_thatDiffersFromItsTeam_isDenied() = emulatorTest {
    signIn(organizer)

    assertDenied { card(TEAM_ID).set(BAR + ("name" to "Kitchen")).await() }
    assertDenied { card(TEAM_ID).set(BAR + ("memberIds" to listOf("someone"))).await() }
    assertDenied { card(TEAM_ID).set(BAR - "icon").await() }
    card(TEAM_ID).set(BAR).await()
  }

  @Test
  fun card_withoutItsTeam_isDenied() = emulatorTest {
    signIn(organizer)

    assertDenied { card("team-missing").set(BAR).await() }
  }

  @Test
  fun card_isReadByAnySignedInUser() = emulatorTest {
    cardAsAdmin(TEAM_ID)
    signIn(stranger)

    assertEquals(BAR, card(TEAM_ID).get(Source.SERVER).await().data)
    assertEquals(1, cards().get(Source.SERVER).await().size())
  }

  @Test
  fun rename_needsTheCardInTheSameCommit() = emulatorTest {
    signIn(organizer)

    assertDenied { team(TEAM_ID).update("name", "Kitchen").await() }
    assertDenied { team(TEAM_ID).update("icon", "pot").await() }

    val kitchen = BAR + ("name" to "Kitchen")
    db.batch().update(team(TEAM_ID), "name", "Kitchen").set(card(TEAM_ID), kitchen).commit().await()
    assertEquals(kitchen, card(TEAM_ID).get(Source.SERVER).await().data)
  }

  @Test
  fun membersAndManager_changeWithoutTheCard() = emulatorTest {
    signIn(organizer)

    team(TEAM_ID).update("memberIds", listOf("volunteer-1", "volunteer-2")).await()
    team(TEAM_ID)
        .update(mapOf("managerId" to "volunteer-1", "memberIds" to listOf("volunteer-2")))
        .await()
    team(TEAM_ID).update("volunteersNeeded", 4).await()
  }

  @Test
  fun card_isDeletedByTheOrganizerOnlyWithItsTeam() = emulatorTest {
    cardAsAdmin(TEAM_ID)
    signIn(organizer)
    assertDenied { card(TEAM_ID).delete().await() }

    db.batch().delete(team(TEAM_ID)).delete(card(TEAM_ID)).commit().await()

    assertFalse(FirestoreEmulatorAdmin.documentExists(card(TEAM_ID).path))
  }

  @Test
  fun card_leftWithoutItsTeam_isDeletedByTheOrganizerOnly() = emulatorTest {
    cardAsAdmin("team-gone")
    signIn(stranger)
    assertDenied { card("team-gone").delete().await() }

    signIn(organizer)
    card("team-gone").delete().await()
  }

  @Test
  fun ensurePublicCards_writesTheMissingAndDifferingCardsOnly() = emulatorTest {
    teamAsAdmin(OTHER_TEAM_ID)
    teamAsAdmin(THIRD_TEAM_ID)
    // The first team has none, the second an outdated one, the third the right one.
    FirestoreEmulatorAdmin.createDocument(card(OTHER_TEAM_ID).path, BAR + ("name" to "Old"))
    cardAsAdmin(THIRD_TEAM_ID)
    signIn(organizer)

    repository.ensurePublicCards(eventId)

    for (teamId in listOf(TEAM_ID, OTHER_TEAM_ID, THIRD_TEAM_ID)) {
      assertEquals(BAR, card(teamId).get(Source.SERVER).await().data)
    }
    // Nothing is left to write, so even someone who may write no card can call it again, from a
    // new session, as this repository reads nothing more once it succeeded: a participant, who
    // reads the teams (#474) but writes no card.
    paths += FirestoreEmulatorAdmin.createParticipants(eventId, listOf(stranger.uid))
    signIn(stranger)
    FirestoreTeamRepository(db, auth).ensurePublicCards(eventId)
  }

  /** The rules of a batch read at most 20 documents, and each card reads its team (#474). */
  @Test
  fun ensurePublicCards_withMoreTeamsThanOneBatchHolds_writesEveryCard() = emulatorTest {
    val others = (2..MANY_TEAMS).map { "team-$it" }
    // In one commit, as one request per team would take most of the test's time.
    FirestoreEmulatorAdmin.createDocuments(others.associate { team(it).path to TEAM_FIELDS })
    paths += others.map { team(it).path }
    signIn(organizer)

    repository.ensurePublicCards(eventId)

    val written = cards().get(Source.SERVER).await().documents.associate { it.id to it.data }
    paths += written.keys.map { card(it).path }
    assertEquals((listOf(TEAM_ID) + others).associateWith { BAR }, written)
  }

  @Test
  fun ensurePublicCards_onceItSucceeded_readsTheEventNoMore() = emulatorTest {
    signIn(organizer)
    repository.ensurePublicCards(eventId)
    FirestoreEmulatorAdmin.deleteDocument(card(TEAM_ID).path)

    repository.ensurePublicCards(eventId)
    assertFalse(FirestoreEmulatorAdmin.documentExists(card(TEAM_ID).path))

    // A new session, as after the app restarts, writes it again.
    FirestoreTeamRepository(db, auth).ensurePublicCards(eventId)
    assertTrue(FirestoreEmulatorAdmin.documentExists(card(TEAM_ID).path))
  }

  @Test
  fun ensurePublicCards_byAnyoneButTheOrganizer_isDenied() = emulatorTest {
    signIn(stranger)

    val failure = runCatching { repository.ensurePublicCards(eventId) }.exceptionOrNull()

    assertTrue(
        "expected PermissionDenied, got $failure",
        failure is TeamRepositoryException.PermissionDenied,
    )
    assertFalse(FirestoreEmulatorAdmin.documentExists(card(TEAM_ID).path))
  }

  @Test
  fun updateTeam_ofATeamWithoutACard_writesItsCardInFull() = emulatorTest {
    // Team setup opened offline, so ensurePublicCards could not run: the team still has no card.
    signIn(organizer)

    repository.updateTeam(eventId, TEAM_ID, name = "Kitchen", updated = bar.copy(name = "Kitchen"))

    assertEquals(BAR + ("name" to "Kitchen"), card(TEAM_ID).get(Source.SERVER).await().data)
    assertEquals("Kitchen", team(TEAM_ID).get(Source.SERVER).await().getString("name"))
  }

  @Test
  fun updateTeam_onceTheCardsAreWritten_mergesOnlyTheFieldsChanged() = emulatorTest {
    signIn(organizer)
    repository.ensurePublicCards(eventId)
    // Another organizer changes the description after this edit started from the team.
    repository.updateTeam(eventId, TEAM_ID, description = "Pours the drinks")

    repository.updateTeam(eventId, TEAM_ID, name = "Kitchen", updated = bar.copy(name = "Kitchen"))

    // Their description stays, on the card as on the team, which the rules require equal.
    assertEquals(
        BAR + mapOf("name" to "Kitchen", "description" to "Pours the drinks"),
        card(TEAM_ID).get(Source.SERVER).await().data,
    )
  }

  /** The team [TEAM_ID] as [teamAsAdmin] stores it. */
  private val bar
    get() =
        Team(
            id = TEAM_ID,
            eventId = eventId,
            name = "Bar",
            description = "Serves the drinks",
            icon = "wine",
            createdAt = Instant.EPOCH,
        )

  /** Stores the team [teamId] through the admin API, named Bar, without a card. */
  private suspend fun teamAsAdmin(teamId: String) {
    val path = team(teamId).path
    paths += path
    FirestoreEmulatorAdmin.createDocument(path, TEAM_FIELDS)
  }

  /** Stores the card of the team [teamId] through the admin API, equal to the team. */
  private suspend fun cardAsAdmin(teamId: String) {
    FirestoreEmulatorAdmin.createDocument(card(teamId).path, BAR)
  }

  private fun team(teamId: String): DocumentReference =
      db.collection("events").document(eventId).collection("teams").document(teamId)

  private fun cards() = db.collection("events").document(eventId).collection("publicTeams")

  private fun card(teamId: String): DocumentReference =
      cards().document(teamId).also { paths += it.path }

  private suspend fun account(): Account {
    val email = "public-team-${UUID.randomUUID()}@example.test"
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

  private suspend fun assertDenied(block: suspend () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()
    assertTrue(
        "Expected permission denial, got $failure",
        failure is FirebaseFirestoreException &&
            failure.code == FirebaseFirestoreException.Code.PERMISSION_DENIED,
    )
  }

  private data class Account(val uid: String, val credential: AuthCredential)

  private companion object {
    const val TEAM_ID = "team-bar"
    const val OTHER_TEAM_ID = "team-kitchen"
    const val THIRD_TEAM_ID = "team-gate"

    /** More teams than one batch of cards would pass the rules with (#474). */
    const val MANY_TEAMS = 25
    val BAR: Map<String, Any> =
        mapOf("name" to "Bar", "description" to "Serves the drinks", "icon" to "wine")

    /** A team named Bar, stored through the admin API. */
    val TEAM_FIELDS: Map<String, Any> =
        BAR + mapOf("memberIds" to emptyList<String>(), "createdAt" to Instant.EPOCH)
  }
}
