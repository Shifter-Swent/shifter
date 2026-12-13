// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.mission

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.ScratchEvents
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.firebase.step
import com.swent.shifter.model.event.EventSchema
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Integration tests for [FirestoreMissionRepository.updateAssignees], running the real Firestore
 * SDK against the Firestore emulator through [FirestoreEmulator].
 *
 * Kept apart from [FirestoreMissionRepositoryTest] so assignment has its own suite. Every test
 * builds its mission under a fresh event owned by the signed-in user, since `firestore.rules` only
 * lets an event's organizer write its missions, and every document created is deleted in
 * [tearDown].
 */
@RunWith(AndroidJUnit4::class)
class FirestoreMissionAssigneesTest {

  private val auth = FirestoreEmulator.auth
  private val firestore = FirestoreEmulator.firestore
  private val repository = FirestoreMissionRepository(firestore, auth)

  /** The documents this test created, deleted in [tearDown]. */
  private val createdDocuments = mutableListOf<DocumentReference>()

  @Before
  fun signIn() = emulatorTest { auth.signInForFirestore { auth.signInAnonymously().await() } }

  @After
  fun tearDown() = emulatorTest {
    // Children first: once its event is gone, the rules refuse to delete them.
    step("cleanup") { createdDocuments.asReversed().forEach { ScratchEvents.delete(it) } }
    createdDocuments.clear()
    auth.signOut()
  }

  @Test
  fun updateAssignees_replacesTheAssigneesInTheGivenOrder() = emulatorTest {
    val created = create(mission(volunteersNeeded = 3, "user-1"))

    repository.updateAssignees(created.eventId, created.id, listOf("user-3", "user-2"))

    assertEquals(listOf("user-3", "user-2"), stored(created).assigneeIds)
  }

  @Test
  fun updateAssignees_leavesTheOtherFieldsUntouched() = emulatorTest {
    val created = create(mission(volunteersNeeded = 2, "user-1"))

    repository.updateAssignees(created.eventId, created.id, listOf("user-2"))

    assertEquals(created.copy(assigneeIds = listOf("user-2")), stored(created))
  }

  @Test
  fun updateAssignees_withAnEmptyList_leavesNobodyAssigned() = emulatorTest {
    val created = create(mission(volunteersNeeded = 2, "user-1", "user-2"))

    repository.updateAssignees(created.eventId, created.id, emptyList())

    assertEquals(emptyList<String>(), stored(created).assigneeIds)
  }

  @Test
  fun updateAssignees_acceptsExactlyAsManyPeopleAsNeeded() = emulatorTest {
    val created = create(mission(volunteersNeeded = 2))

    repository.updateAssignees(created.eventId, created.id, listOf("user-1", "user-2"))

    assertEquals(listOf("user-1", "user-2"), stored(created).assigneeIds)
  }

  @Test
  fun updateAssignees_refusesMorePeopleThanNeededAndWritesNothing() = emulatorTest {
    val created = create(mission(volunteersNeeded = 1, "user-1"))

    val failure = runCatching {
      repository.updateAssignees(created.eventId, created.id, listOf("user-1", "user-2"))
    }
        .exceptionOrNull()

    assertTrue(
        "expected AssigneesAboveVolunteersException, but was: $failure",
        failure is AssigneesAboveVolunteersException,
    )
    // The stored need, so the screen can say how many people the mission takes.
    assertEquals(1, (failure as AssigneesAboveVolunteersException).volunteersNeeded)
    assertEquals(listOf("user-1"), stored(created).assigneeIds)
  }

  @Test
  fun updateAssignees_refusesAnAssigneeListedTwiceAndWritesNothing() = emulatorTest {
    val created = create(mission(volunteersNeeded = 3))

    val failure = runCatching {
      repository.updateAssignees(created.eventId, created.id, listOf("user-1", "user-1"))
    }
        .exceptionOrNull()

    assertTrue(
        "expected IllegalArgumentException, but was: $failure",
        failure is IllegalArgumentException,
    )
    assertEquals(emptyList<String>(), stored(created).assigneeIds)
  }

  @Test
  fun updateAssignees_failsOnAMissingMission() = emulatorTest {
    val failure = runCatching {
      repository.updateAssignees(newEvent(), "missing", listOf("user-1"))
    }
        .exceptionOrNull()

    assertTrue(
        "a missing mission must fail with NotFound, but was: $failure",
        failure is MissionRepositoryException.NotFound,
    )
  }

  @Test
  fun updateAssignees_online_isConfirmed() = emulatorTest {
    val created = create(mission(volunteersNeeded = 2))

    val saved = repository.updateAssignees(created.eventId, created.id, listOf("user-1"))

    assertFalse("online, the backend confirms the assignees", saved.pending)
  }

  @Test
  fun updateAssignees_offline_isKeptPendingThenReachesTheServer() = emulatorTest {
    val created = create(mission(volunteersNeeded = 2, "user-1"))
    firestore.disableNetwork().await()
    val (saved, shown) =
        try {
          // A short bound, so the test does not wait the default one. "user-2" is told, so the
          // event's title is read from the cache too.
          val saved =
              step("assign offline") {
                FirestoreMissionRepository(firestore, auth, writeTimeout = 1.seconds)
                    .updateAssignees(created.eventId, created.id, listOf("user-2"))
              }
          saved to repository.observeMissionsByEvent(created.eventId).first().value.single()
        } finally {
          firestore.enableNetwork().await()
        }

    assertTrue("offline, the assignees are kept on the phone", saved.pending)
    assertEquals(listOf("user-2"), shown.assigneeIds)
    assertTrue("the mission shows it waits to be sent", shown.pending)
    step("sync") { firestore.waitForPendingWrites().await() }
    val onServer = missionDocument(created).get(Source.SERVER).await()
    assertEquals(listOf("user-2"), onServer.get(MissionSchema.ASSIGNEE_IDS))
  }

  @Test
  fun updateAssignees_offline_ofAMissionNotOnThePhone_failsUnavailable() = emulatorTest {
    val eventId = newEvent()
    firestore.disableNetwork().await()
    val failure =
        try {
          runCatching {
            FirestoreMissionRepository(firestore, auth, writeTimeout = 1.seconds)
                .updateAssignees(eventId, "never-read", listOf("user-1"))
          }
              .exceptionOrNull()
        } finally {
          firestore.enableNetwork().await()
        }

    assertTrue(
        "a mission the phone does not hold cannot be checked offline, but was: $failure",
        failure is MissionRepositoryException.Unavailable,
    )
  }

  private fun missionDocument(mission: Mission): DocumentReference =
      firestore
          .collection(EventSchema.COLLECTION)
          .document(mission.eventId)
          .collection(MissionSchema.COLLECTION)
          .document(mission.id)

  private suspend fun create(mission: Mission): Mission =
      step("create") { repository.createMission(mission).value }
          .also { createdDocuments += missionDocument(it) }

  private suspend fun stored(mission: Mission): Mission =
      checkNotNull(step("read") { repository.getMission(mission.eventId, mission.id) })

  private suspend fun newEvent(): String = ScratchEvents.create().also { createdDocuments += it }.id

  /**
   * A mission of a fresh event, needing [volunteersNeeded] people and assigned to [assigneeIds].
   */
  private suspend fun mission(volunteersNeeded: Int, vararg assigneeIds: String) =
      Mission(
          eventId = newEvent(),
          title = "Trier les dons alimentaires",
          description = "Trier les produits collectés.",
          teamId = "team-logistics",
          volunteersNeeded = volunteersNeeded,
          startAt = Instant.parse("2030-06-20T12:00:00Z"),
          endAt = Instant.parse("2030-06-20T13:30:00Z"),
          assigneeIds = assigneeIds.toList(),
          createdAt = Instant.parse("2026-05-02T08:15:00Z"),
      )
}
