// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.mission

import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.WriteKind
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.location.GeoPosition
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Error translation and the bound of [FirestoreMissionRepository.createMission] with Firestore
 * mocked; the emulator tests cover the real SDK.
 */
class FirestoreMissionRepositoryErrorTest {

  @Test
  fun toRepositoryException_translatesFirestoreErrors() {
    fun map(code: Code) =
        FirestoreMissionRepository.toRepositoryException(FirebaseFirestoreException("", code))
    assertTrue(map(Code.NOT_FOUND) is MissionRepositoryException.NotFound)
    assertTrue(map(Code.PERMISSION_DENIED) is MissionRepositoryException.PermissionDenied)
    assertTrue(map(Code.UNAUTHENTICATED) is MissionRepositoryException.PermissionDenied)
    assertTrue(map(Code.UNAVAILABLE) is MissionRepositoryException.Unavailable)
    assertTrue(map(Code.DEADLINE_EXCEEDED) is MissionRepositoryException.Unavailable)
    assertTrue(map(Code.INTERNAL) is MissionRepositoryException.Unknown)
  }

  @Test
  fun getMissionsByEvent_onFirestoreError_throwsTheDomainError() = runTest {
    val error = FirebaseFirestoreException("offline", Code.UNAVAILABLE)
    val firestore = mockk<FirebaseFirestore>()
    every {
      firestore
          .collection(EventSchema.COLLECTION)
          .document("event-1")
          .collection(MissionSchema.COLLECTION)
          .get()
    } returns Tasks.forException(error)

    val thrown = runCatching {
      FirestoreMissionRepository(firestore, mockk()).getMissionsByEvent("event-1")
    }
        .exceptionOrNull()

    assertTrue(thrown is MissionRepositoryException.Unavailable)
    assertEquals(error, thrown!!.cause)
  }

  /**
   * When the phone has just lost the network, the overlap check waits for the server too: the
   * timeout bounds the whole call, not only the write (#181). In real time, as the deadline is, and
   * failing rather than hanging for a call that would wait for ever.
   */
  @Test(timeout = HANG_LIMIT_MILLIS)
  fun createMission_whenTheServerNeverAnswers_isPendingWithinOneTimeout() = runBlocking {
    val document = unansweredDocument()
    val repository = repositoryWith(document, cached = emptyList())
    val mission = geoTimedMission()

    val start = TimeSource.Monotonic.markNow()
    val saved = repository.createMission(mission)
    val elapsed = start.elapsedNow()

    // Without one deadline, the read and the write would each wait the whole timeout: below twice
    // it, with room for a slow machine.
    assertTrue("took $elapsed", elapsed < TIMEOUT * 1.95)
    assertTrue(saved.pending)
    assertEquals(mission, saved.value)
    verify { document.set(any()) }
  }

  /** Past the deadline, a conflict found in the cache still refuses the mission, unwritten. */
  @Test(timeout = HANG_LIMIT_MILLIS)
  fun createMission_whenTheCacheHoldsAnOverlap_throwsAndWritesNothing() = runBlocking {
    val document = unansweredDocument()
    val other = geoTimedMission().copy(id = "mission-2", title = "Tear down")
    val repository = repositoryWith(document, cached = listOf(snapshotOf(other)))

    val thrown = runCatching { repository.createMission(geoTimedMission()) }.exceptionOrNull()

    assertTrue("threw $thrown", thrown is MissionOverlapException)
    verify(exactly = 0) { document.set(any()) }
  }

  /** A mission saved pending and refused on reconnect is reported, with its title (#1058). */
  @Test(timeout = HANG_LIMIT_MILLIS)
  fun createMission_whenRefusedAfterTheWait_reportsItWithItsTitle() = runBlocking {
    val write = TaskCompletionSource<Void>()
    val refusedWrites = RefusedWrites()
    val repository = repositoryWith(unansweredDocument(write), emptyList(), refusedWrites)

    assertTrue(repository.createMission(geoTimedMission()).pending)
    write.setException(FirebaseFirestoreException("refused", Code.PERMISSION_DENIED))

    assertEquals(
        listOf(RefusedWrite(WriteKind.MISSION_CREATED, "Set up")),
        refusedWrites.refused.value,
    )
  }

  @Test
  fun markCompleted_whenRefusedAfterTheWait_reportsIt() = runTest {
    val write = TaskCompletionSource<Void>()
    val document = mockk<DocumentReference>()
    every { document.update(MissionSchema.COMPLETED, true) } returns write.task
    val firestore = mockk<FirebaseFirestore>()
    every {
      firestore
          .collection(EventSchema.COLLECTION)
          .document(EVENT_ID)
          .collection(MissionSchema.COLLECTION)
          .document(MISSION_ID)
    } returns document
    val refusedWrites = RefusedWrites()
    val repository =
        FirestoreMissionRepository(
            firestore,
            mockk(),
            writeTimeout = TIMEOUT,
            refusedWrites = refusedWrites,
        )

    assertTrue(repository.markCompleted(EVENT_ID, MISSION_ID).pending)
    write.setException(FirebaseFirestoreException("refused", Code.PERMISSION_DENIED))

    assertEquals(listOf(RefusedWrite(WriteKind.MISSION_COMPLETED)), refusedWrites.refused.value)
  }

  /** The mission's document, whose [write] the server does not answer unless the test does. */
  private fun unansweredDocument(
      write: TaskCompletionSource<Void> = TaskCompletionSource()
  ): DocumentReference {
    val document = mockk<DocumentReference>()
    every { document.id } returns MISSION_ID
    every { document.set(any()) } returns write.task
    return document
  }

  /**
   * A repository whose server never answers the read of the team's missions, while the cache holds
   * [cached], whose new mission is [document], and which reports its refused writes to
   * [refusedWrites].
   */
  private fun repositoryWith(
      document: DocumentReference,
      cached: List<DocumentSnapshot>,
      refusedWrites: RefusedWrites = RefusedWrites(),
  ): FirestoreMissionRepository {
    val teamMissions = mockk<Query>()
    every { teamMissions.get(Source.DEFAULT) } returns TaskCompletionSource<QuerySnapshot>().task
    val cache = mockk<QuerySnapshot>()
    every { cache.documents } returns cached
    every { teamMissions.get(Source.CACHE) } returns Tasks.forResult(cache)
    val missions = mockk<CollectionReference>()
    every { missions.document(MISSION_ID) } returns document
    every { missions.whereEqualTo(MissionSchema.TEAM_ID, TEAM_ID) } returns teamMissions
    val firestore = mockk<FirebaseFirestore>()
    every {
      firestore
          .collection(EventSchema.COLLECTION)
          .document(EVENT_ID)
          .collection(MissionSchema.COLLECTION)
    } returns missions
    return FirestoreMissionRepository(
        firestore,
        mockk(),
        writeTimeout = TIMEOUT,
        refusedWrites = refusedWrites,
    )
  }

  /** A snapshot of [mission] as stored, under its event. */
  private fun snapshotOf(mission: Mission): DocumentSnapshot {
    val fields = mission.toFirestoreMap()
    val snapshot = mockk<DocumentSnapshot>()
    every { snapshot.id } returns mission.id
    every { snapshot.reference.parent.parent?.id } returns mission.eventId
    every { snapshot.get(any<String>()) } answers { fields[firstArg()] }
    every { snapshot.contains(any<String>()) } answers { firstArg<String>() in fields }
    return snapshot
  }

  private fun geoTimedMission() =
      Mission(
          id = MISSION_ID,
          eventId = EVENT_ID,
          title = "Set up",
          description = "",
          teamId = TEAM_ID,
          volunteersNeeded = 1,
          startAt = Instant.parse("2026-06-20T12:00:00Z"),
          endAt = Instant.parse("2026-06-20T13:00:00Z"),
          location = MissionLocation("Rue du Lac 1", GeoPosition(46.5, 6.6)),
          createdAt = Instant.parse("2026-05-01T08:00:00Z"),
      )

  private companion object {
    const val EVENT_ID = "event-1"
    const val TEAM_ID = "team-1"
    const val MISSION_ID = "mission-1"
    val TIMEOUT = 1.seconds

    /**
     * Fails a call that would wait for ever, with room for the first mocks of Firebase classes,
     * which take several seconds to set up.
     */
    const val HANG_LIMIT_MILLIS = 30_000L
  }
}
