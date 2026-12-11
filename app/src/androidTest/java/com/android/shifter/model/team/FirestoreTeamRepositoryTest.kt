// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.team

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.ScratchEvents
import com.swent.shifter.firebase.deleteTeam
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.publicCard
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.firebase.step
import com.swent.shifter.model.Saved
import com.swent.shifter.model.event.EventSchema
import java.time.Instant
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Integration tests for [FirestoreTeamRepository], running the real Firestore SDK against the
 * Firestore emulator through [FirestoreEmulator]. Field-level mapping is covered by
 * [TeamFirestoreMapperTest]; these tests cover the repository's queries and membership writes.
 *
 * Isolation: every test builds its teams under a fresh event of its own, so no test can observe
 * another test's data and the order they run in does not matter. Every document created is
 * remembered and deleted in [tearDown], which JUnit runs even when an assertion fails.
 */
@RunWith(AndroidJUnit4::class)
class FirestoreTeamRepositoryTest {

  private val auth = FirestoreEmulator.auth
  private val firestore = FirestoreEmulator.firestore
  private val repository = FirestoreTeamRepository(firestore, auth)

  /** The documents this test created, deleted in [tearDown]. */
  private val createdDocuments = mutableListOf<DocumentReference>()

  /** `firestore.rules` only lets the organizer of an existing event write its teams. */
  @Before
  fun signIn() = emulatorTest { auth.signInForFirestore { auth.signInAnonymously().await() } }

  @After
  fun tearDown() = emulatorTest {
    // Children first: once its event is gone, the rules refuse to delete them. A team goes with
    // its public card, in one batch, as the rules require (#474).
    step("cleanup") {
      createdDocuments.asReversed().forEach {
        if (it.parent.id == TeamSchema.COLLECTION) it.deleteTeam() else ScratchEvents.delete(it)
      }
    }
    createdDocuments.clear()
    auth.signOut()
  }

  @Test
  fun createTeam_storesTheTeamUnderItsEventWithAGeneratedId() = emulatorTest {
    val created = create(richTeam(newEvent()))

    assertTrue("the generated id must not be empty", created.id.isNotEmpty())
    val document = teamDocument(created.eventId, created.id).get(Source.SERVER).await()
    assertTrue("the team must be stored in its event's subcollection", document.exists())
  }

  @Test
  fun createTeam_offline_isKeptPendingThenReachesTheServer() = emulatorTest {
    val eventId = newEvent()
    // No manager, so there is no index entry to clean up.
    val team = richTeam(eventId).copy(id = "offline-" + UUID.randomUUID(), managerId = null)
    createdDocuments += teamDocument(eventId, team.id)
    firestore.disableNetwork().await()
    val saved =
        try {
          // Waits for the bounded confirmation, then answers instead of hanging (#181). A short
          // bound, so the test does not wait the default one.
          step("create offline") {
            FirestoreTeamRepository(firestore, auth, writeTimeout = 1.seconds).createTeam(team)
          }
        } finally {
          firestore.enableNetwork().await()
        }

    assertTrue("offline, the team is kept on the phone", saved.pending)
    assertEquals(team, saved.value)
    step("sync") { firestore.waitForPendingWrites().await() }
    assertEquals(team, reload(team))
    assertEquals(cardOf(team.name, team.description, team.icon), card(team))
  }

  @Test
  fun createTeam_online_isConfirmedUnderItsOwnId() = emulatorTest {
    val eventId = newEvent()
    val team = richTeam(eventId).copy(id = "own-" + UUID.randomUUID(), managerId = null)
    createdDocuments += teamDocument(eventId, team.id)

    val saved = step("create") { repository.createTeam(team) }

    assertEquals(Saved(team, pending = false), saved)
  }

  @Test
  fun createTeam_twiceWithTheSameId_storesOneTeam() = emulatorTest {
    val eventId = newEvent()
    val team = richTeam(eventId).copy(id = "retried-" + UUID.randomUUID(), managerId = null)
    createdDocuments += teamDocument(eventId, team.id)

    // A retry of a creation the backend already stored, e.g. after its answer was lost.
    step("create") { repository.createTeam(team) }
    step("create again") { repository.createTeam(team) }

    assertEquals(listOf(team), teamsOf(eventId))
    assertEquals(cardOf(team.name, team.description, team.icon), card(team))
  }

  @Test
  fun getTeam_returnsTheStoredTeam() = emulatorTest {
    val eventId = newEvent()
    val created = create(richTeam(eventId))

    assertEquals(created, repository.getTeam(eventId, created.id))
  }

  @Test
  fun getTeam_withUnknownId_returnsNull() = emulatorTest {
    assertNull(repository.getTeam(newEvent(), "missing-" + UUID.randomUUID()))
  }

  @Test
  fun createTeam_withoutAnEvent_isRejected() = emulatorTest {
    val failure = runCatching { repository.createTeam(richTeam(eventId = "")) }.exceptionOrNull()

    assertTrue(
        "an event-less team must fail with IllegalArgumentException, but was: $failure",
        failure is IllegalArgumentException,
    )
  }

  @Test
  fun createTeam_withManagerAmongTheMembers_isRejected() = emulatorTest {
    val eventId = newEvent()
    val team = richTeam(eventId).copy(memberIds = listOf(MANAGER_ID, VOLUNTEER_ID))

    val failure = runCatching { repository.createTeam(team) }.exceptionOrNull()

    assertTrue(
        "a manager among the members must fail with IllegalArgumentException, but was: $failure",
        failure is IllegalArgumentException,
    )
    assertEquals("nothing must have been written", emptyList<Team>(), teamsOf(eventId))
  }

  @Test
  fun getTeamsByEvent_returnsOnlyTheTeamsOfThatEvent() = emulatorTest {
    val eventId = newEvent()
    val mine =
        listOf(
            create(richTeam(eventId).copy(name = "Logistics")),
            create(richTeam(eventId).copy(name = "Bar")),
        )
    val theirs = create(richTeam(newEvent()))

    val found = repository.getTeamsByEvent(eventId)

    assertEquals(mine.toSet(), found.toSet())
    assertTrue("another event's team leaked in", found.none { it.id == theirs.id })
  }

  @Test
  fun getTeamsByEvent_withoutTeams_returnsAnEmptyList() = emulatorTest {
    // A fresh id no team was ever created under, so "no teams" cannot be confused with "the other
    // tests' teams were cleaned up".
    assertEquals(emptyList<Team>(), repository.getTeamsByEvent(newEvent()))
  }

  @Test
  fun observeTeamsByEvent_emitsTheEventsTeamsThenTheOneAdded() = emulatorTest {
    val eventId = newEvent()
    val logistics = create(richTeam(eventId).copy(name = "Logistics"))
    create(richTeam(newEvent()))
    var bar: Team? = null

    // Adds a team once the listener has emitted the first one, then waits for it to see both,
    // confirmed by the server.
    val emitted =
        repository
            .observeTeamsByEvent(eventId)
            .onEach { if (bar == null) bar = create(richTeam(eventId).copy(name = "Bar")) }
            .first { it.value.size == 2 && it.value.none { team -> team.pending } }

    assertEquals(setOf(logistics, bar), emitted.value.toSet())
  }

  @Test
  fun observeTeamsByEvent_offline_saysTheyComeFromTheCacheUntilTheServerConfirms() = emulatorTest {
    val team = create(richTeam(newEvent()))
    firestore.disableNetwork().await()
    try {
      val cached = mutableListOf<List<Team>>()
      // One listener, as the Overview keeps: offline it reads the cache, then the server
      // confirms the same teams once the network is back.
      val confirmed =
          repository
              .observeTeamsByEvent(team.eventId)
              .onEach {
                if (it.fromCache) {
                  cached += it.value
                  firestore.enableNetwork().await()
                }
              }
              .first { !it.fromCache }

      assertEquals(listOf(listOf(team)), cached.distinct())
      assertEquals(listOf(team), confirmed.value)
    } finally {
      firestore.enableNetwork().await()
    }
  }

  @Test
  fun observeTeamsByEvent_withATeamWrittenOffline_saysItIsPendingUntilTheServerConfirms() =
      emulatorTest {
        val eventId = newEvent()
        val document = teamDocument(eventId, "offline-" + UUID.randomUUID())
        createdDocuments += document
        // No manager, so the team is one document, with no index to write alongside.
        val team = richTeam(eventId).copy(id = document.id, managerId = null)
        firestore.disableNetwork().await()
        try {
          // Queued, as a write made offline: never acknowledged while the network is off. With
          // its public card, which the rules require (#474).
          firestore
              .batch()
              .set(document, team.toFirestoreMap())
              .set(document.publicCard(), publicCardOf(team.name, team.description, team.icon))
              .commit()
          val pending = mutableListOf<List<Team>>()
          val confirmed =
              repository
                  .observeTeamsByEvent(eventId)
                  .onEach {
                    if (it.value.any { team -> team.pending }) {
                      pending += it.value
                      firestore.enableNetwork().await()
                    }
                  }
                  .first { it.value.isNotEmpty() && it.value.none { team -> team.pending } }

          assertEquals(listOf(listOf(team.copy(pending = true))), pending.distinct())
          assertEquals(listOf(team), confirmed.value)
        } finally {
          firestore.enableNetwork().await()
        }
      }

  @Test
  fun observeTeamsByEvent_withAMalformedTeam_failsWithUnknown() = emulatorTest {
    val eventId = newEvent()
    val document = teamDocument(eventId, "malformed-" + UUID.randomUUID())
    createdDocuments += document
    // As an admin: the rules refuse a team without a name.
    step("write") {
      FirestoreEmulatorAdmin.createDocument(
          document.path,
          richTeam(eventId).toFirestoreMap() - TeamSchema.NAME,
      )
    }

    val failure = runCatching {
      repository.observeTeamsByEvent(eventId).collect {}
    }
        .exceptionOrNull()

    assertTrue(
        "a malformed team must end the flow with Unknown, but was: $failure",
        failure is TeamRepositoryException.Unknown,
    )
  }

  @Test
  fun getTeamsOfMember_returnsOnlyTheTeamsTheVolunteerBelongsTo() = emulatorTest {
    val eventId = newEvent()
    val mine =
        listOf(
            create(richTeam(eventId).copy(memberIds = listOf(VOLUNTEER_ID))),
            // Not the first member of the array, so the query cannot be passing by accident.
            create(richTeam(eventId).copy(memberIds = listOf(OTHER_VOLUNTEER_ID, VOLUNTEER_ID))),
        )
    create(richTeam(eventId).copy(memberIds = listOf(OTHER_VOLUNTEER_ID)))
    // Managing a team is not belonging to it.
    create(richTeam(eventId).copy(managerId = VOLUNTEER_ID, memberIds = emptyList()))
    // The same volunteer in another event's team must not leak into this event.
    create(richTeam(newEvent()).copy(memberIds = listOf(VOLUNTEER_ID)))

    val found = repository.getTeamsOfMember(eventId, VOLUNTEER_ID)

    assertEquals(mine.toSet(), found.toSet())
  }

  @Test
  fun getTeamsManagedBy_returnsOnlyTheTeamsThatUserManages() = emulatorTest {
    val eventId = newEvent()
    val mine = create(richTeam(eventId).copy(managerId = MANAGER_ID))
    create(richTeam(eventId).copy(managerId = "other-manager"))
    create(richTeam(eventId).copy(managerId = null))
    create(richTeam(eventId).copy(managerId = null, memberIds = listOf(MANAGER_ID)))
    create(richTeam(newEvent()).copy(managerId = MANAGER_ID))

    assertEquals(listOf(mine), repository.getTeamsManagedBy(eventId, MANAGER_ID))
  }

  @Test
  fun setManager_withSomeoneOutsideTheTeam_isRejected() = emulatorTest {
    val team = create(richTeam(newEvent()))

    val failure = runCatching {
      repository.setManager(team.eventId, team.id, "outsider")
    }
        .exceptionOrNull()

    assertTrue(
        "appointing a non-member must fail with IllegalArgumentException, but was: $failure",
        failure is IllegalArgumentException,
    )
    assertEquals("the team must be left unchanged", team, reload(team))
  }

  @Test
  fun setManager_withAMemberOfATeamWithoutManager_promotesThemOutOfTheMembers() = emulatorTest {
    val team =
        create(
            richTeam(newEvent())
                .copy(managerId = null, memberIds = listOf(VOLUNTEER_ID, OTHER_VOLUNTEER_ID))
        )

    repository.setManager(team.eventId, team.id, VOLUNTEER_ID)

    assertEquals(
        team.copy(managerId = VOLUNTEER_ID, memberIds = listOf(OTHER_VOLUNTEER_ID)),
        reload(team),
    )
    assertEquals(listOf(team.id), managedTeams(team.eventId, VOLUNTEER_ID))
  }

  @Test
  fun setManager_withAMember_replacesTheManagerWhoGoesBackToTheMembers() = emulatorTest {
    val team =
        create(
            richTeam(newEvent())
                .copy(managerId = MANAGER_ID, memberIds = listOf(VOLUNTEER_ID, OTHER_VOLUNTEER_ID))
        )

    repository.setManager(team.eventId, team.id, VOLUNTEER_ID)

    assertEquals(
        team.copy(managerId = VOLUNTEER_ID, memberIds = listOf(OTHER_VOLUNTEER_ID, MANAGER_ID)),
        reload(team),
    )
    // The team moves to the new manager in the index, in the same commit.
    assertEquals(emptyList<String>(), managedTeams(team.eventId, MANAGER_ID))
    assertEquals(listOf(team.id), managedTeams(team.eventId, VOLUNTEER_ID))
  }

  @Test
  fun setManager_withTheCurrentManager_leavesTheTeamUnchanged() = emulatorTest {
    val team = create(richTeam(newEvent()))

    repository.setManager(team.eventId, team.id, MANAGER_ID)

    assertEquals(team, reload(team))
  }

  @Test
  fun setManager_withTheCurrentManager_indexesAManagerAppointedBeforeTheIndex() = emulatorTest {
    val team = create(richTeam(newEvent()))
    // Appointed before the index existed: the team has its manager, the index does not list them.
    index(team.eventId, MANAGER_ID).delete().await()

    repository.setManager(team.eventId, team.id, MANAGER_ID)

    assertEquals(listOf(team.id), managedTeams(team.eventId, MANAGER_ID))
  }

  @Test
  fun setManager_withNull_putsTheManagerBackInTheMembers() = emulatorTest {
    val team = create(richTeam(newEvent()))

    repository.setManager(team.eventId, team.id, null)

    assertEquals(
        team.copy(managerId = null, memberIds = listOf(VOLUNTEER_ID, MANAGER_ID)),
        reload(team),
    )
    assertEquals(emptyList<String>(), managedTeams(team.eventId, MANAGER_ID))
  }

  @Test
  fun createTeam_withAManager_indexesTheTeamUnderThem() = emulatorTest {
    val eventId = newEvent()
    val first = create(richTeam(eventId))
    val second = create(richTeam(eventId).copy(memberIds = emptyList()))

    // A manager of two teams has both listed, the second added to the first.
    assertEquals(listOf(first.id, second.id), managedTeams(eventId, MANAGER_ID))
  }

  @Test
  fun createTeam_writesItsPublicCard() = emulatorTest {
    val team = create(richTeam(newEvent()))

    assertEquals(cardOf("Logistics", "Move the equipment around the site", "truck"), card(team))
  }

  @Test
  fun updateTeam_changesItsPublicCardToo() = emulatorTest {
    val team = create(richTeam(newEvent()))

    repository.updateTeam(team.eventId, team.id, "Supply", "Bring the water", "wine")

    assertEquals(cardOf("Supply", "Bring the water", "wine"), card(team))
  }

  @Test
  fun membershipWrites_leaveThePublicCardAsItIs() = emulatorTest {
    val team = create(richTeam(newEvent()))
    val before = card(team)
    // Remembered for cleanup, as they are appointed below.
    index(team.eventId, OTHER_VOLUNTEER_ID)

    repository.addMember(team.eventId, team.id, OTHER_VOLUNTEER_ID)
    repository.setManager(team.eventId, team.id, OTHER_VOLUNTEER_ID)
    repository.removeMember(team.eventId, team.id, VOLUNTEER_ID)

    assertEquals(before, card(team))
  }

  @Test
  fun deleteTeam_deletesItsPublicCard() = emulatorTest {
    val team = create(richTeam(newEvent()))

    repository.deleteTeam(team.eventId, team.id)

    assertNull(card(team))
  }

  @Test
  fun addMember_appendsTheVolunteerOnlyOnce() = emulatorTest {
    val team = create(richTeam(newEvent()).copy(memberIds = listOf(OTHER_VOLUNTEER_ID)))

    repository.addMember(team.eventId, team.id, VOLUNTEER_ID)
    repository.addMember(team.eventId, team.id, VOLUNTEER_ID)

    assertEquals(team.copy(memberIds = listOf(OTHER_VOLUNTEER_ID, VOLUNTEER_ID)), reload(team))
  }

  @Test
  fun addMember_withTheManagerOfTheTeam_isRejected() = emulatorTest {
    val team = create(richTeam(newEvent()))

    val failure = runCatching {
      repository.addMember(team.eventId, team.id, MANAGER_ID)
    }
        .exceptionOrNull()

    assertTrue(
        "adding the manager must fail with IllegalArgumentException, but was: $failure",
        failure is IllegalArgumentException,
    )
    assertEquals("the team must be left unchanged", team, reload(team))
  }

  @Test
  fun removeMember_removesOnlyThatVolunteer() = emulatorTest {
    val team =
        create(richTeam(newEvent()).copy(memberIds = listOf(VOLUNTEER_ID, OTHER_VOLUNTEER_ID)))

    repository.removeMember(team.eventId, team.id, VOLUNTEER_ID)
    // Removing someone who is no longer a member is harmless.
    repository.removeMember(team.eventId, team.id, VOLUNTEER_ID)

    assertEquals(team.copy(memberIds = listOf(OTHER_VOLUNTEER_ID)), reload(team))
  }

  @Test
  fun updateTeam_changesTheNameDescriptionAndIconOnly() = emulatorTest {
    val team = create(richTeam(newEvent()))

    repository.updateTeam(team.eventId, team.id, "Supply", "Bring the water", "wine")

    // The members and the manager are left as they were.
    assertEquals(
        team.copy(name = "Supply", description = "Bring the water", icon = "wine"),
        reload(team),
    )
  }

  @Test
  fun updateTeam_ofOneField_leavesTheOthersAndKeepsTheCardEqualToTheTeam() = emulatorTest {
    val team = create(richTeam(newEvent()))
    // Another organizer rewrites the description, which this edit did not touch.
    repository.updateTeam(team.eventId, team.id, description = "Keep the stock")

    val saved = repository.updateTeam(team.eventId, team.id, name = "Supply")

    assertEquals(Saved(Unit, pending = false), saved)
    assertEquals(team.copy(name = "Supply", description = "Keep the stock"), reload(team))
    assertEquals(cardOf("Supply", "Keep the stock", "truck"), card(team))
  }

  @Test
  fun updateTeam_offline_isKeptPendingThenReachesTheServer() = emulatorTest {
    val team = create(richTeam(newEvent()))
    firestore.disableNetwork().await()
    val saved =
        try {
          step("update offline") {
            FirestoreTeamRepository(firestore, auth, writeTimeout = 1.seconds)
                .updateTeam(team.eventId, team.id, icon = "wine")
          }
        } finally {
          firestore.enableNetwork().await()
        }

    assertTrue("offline, the change is kept on the phone", saved.pending)
    step("sync") { firestore.waitForPendingWrites().await() }
    assertEquals(team.copy(icon = "wine"), reload(team))
    assertEquals(cardOf(team.name, team.description, "wine"), card(team))
  }

  @Test
  fun updateTeam_withNoField_writesNothing() = emulatorTest {
    val eventId = newEvent()
    val teamId = "missing-" + UUID.randomUUID()
    createdDocuments += teamDocument(eventId, teamId)

    // A write would fail with NotFound on this missing team: none is sent.
    assertEquals(Saved(Unit, pending = false), repository.updateTeam(eventId, teamId))
    assertNull(repository.getTeam(eventId, teamId))
  }

  @Test
  fun writes_onAMissingTeam_failWithoutCreatingIt() = emulatorTest {
    val eventId = newEvent()
    val teamId = "missing-" + UUID.randomUUID()
    // Remembered in case a write wrongly creates the team.
    createdDocuments += teamDocument(eventId, teamId)

    assertNotFound { repository.setManager(eventId, teamId, MANAGER_ID) }
    assertNotFound { repository.addMember(eventId, teamId, VOLUNTEER_ID) }
    assertNotFound { repository.removeMember(eventId, teamId, VOLUNTEER_ID) }
    assertNotFound { repository.updateTeam(eventId, teamId, "Supply", "Bring the water", "wine") }
    assertNull("no write may create the team", repository.getTeam(eventId, teamId))
  }

  /**
   * Creates [team] through the repository and remembers it, with its manager's index, for cleanup,
   * which deletes its public card with it.
   */
  private suspend fun create(team: Team): Team =
      step("create") { repository.createTeam(team) }
          .value
          .also {
            createdDocuments += teamDocument(it.eventId, it.id)
            it.managerId?.let { managerId -> index(it.eventId, managerId) }
          }

  private fun cardDocument(team: Team): DocumentReference =
      firestore
          .collection(EventSchema.COLLECTION)
          .document(team.eventId)
          .collection(PublicTeamSchema.COLLECTION)
          .document(team.id)

  /** The public card of [team] as stored on the server, or null when it has none. */
  private suspend fun card(team: Team): Map<String, Any>? =
      cardDocument(team).get(Source.SERVER).await().data

  private fun cardOf(name: String, description: String, icon: String) =
      mapOf("name" to name, "description" to description, "icon" to icon)

  /**
   * The index entry of [userId] in [eventId], remembered for cleanup: deleted before its event,
   * once at most.
   */
  private fun index(eventId: String, userId: String): DocumentReference =
      firestore
          .collection(EventSchema.COLLECTION)
          .document(eventId)
          .collection(ManagerIndexSchema.COLLECTION)
          .document(userId)
          .also { if (it !in createdDocuments) createdDocuments += it }

  /** The teams [userId] manages in [eventId], as the index says on the server. */
  private suspend fun managedTeams(eventId: String, userId: String): Any? =
      index(eventId, userId).get(Source.SERVER).await().get(ManagerIndexSchema.TEAM_IDS)

  /** Reads [team] back from the server, so the assertion sees what was really stored. */
  private suspend fun reload(team: Team): Team =
      step("read") { teamDocument(team.eventId, team.id).get(Source.SERVER).await() }.toTeam()

  private suspend fun teamsOf(eventId: String): List<Team> =
      firestore
          .collection(EventSchema.COLLECTION)
          .document(eventId)
          .collection(TeamSchema.COLLECTION)
          .get(Source.SERVER)
          .await()
          .documents
          .map { it.toTeam() }

  private suspend fun assertNotFound(block: suspend () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()

    assertTrue(
        "a write to a missing team must fail with NotFound, but was: $failure",
        failure is TeamRepositoryException.NotFound,
    )
  }

  private fun teamDocument(eventId: String, teamId: String) =
      firestore
          .collection(EventSchema.COLLECTION)
          .document(eventId)
          .collection(TeamSchema.COLLECTION)
          .document(teamId)

  /**
   * Creates a fresh event owned by the signed-in user, which `firestore.rules` requires before any
   * team can be written under it, and remembers it for cleanup.
   */
  private suspend fun newEvent(): String = ScratchEvents.create().also { createdDocuments += it }.id

  /** Whole-second instants on purpose: Firestore keeps microseconds, not nanoseconds. */
  private fun richTeam(eventId: String) =
      Team(
          eventId = eventId,
          name = "Logistics",
          description = "Move the equipment around the site",
          icon = "truck",
          managerId = MANAGER_ID,
          memberIds = listOf(VOLUNTEER_ID),
          volunteersNeeded = 12,
          createdAt = Instant.parse("2026-01-15T09:00:00Z"),
      )

  private companion object {
    const val MANAGER_ID = "user-manager-1"
    const val VOLUNTEER_ID = "user-volunteer-1"
    const val OTHER_VOLUNTEER_ID = "user-volunteer-2"
  }
}
