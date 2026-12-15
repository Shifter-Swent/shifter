// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QueryDocumentSnapshot
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.team.TeamSchema
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verifyOrder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Error translation with Firestore mocked; the emulator test covers the real SDK. */
class FirestoreEventRepositoryErrorTest {

  @Test
  fun toRepositoryException_translatesFirestoreErrors() = runTest {
    fun map(code: Code) =
        FirestoreEventRepository.toRepositoryException(FirebaseFirestoreException("", code))
    assertTrue(map(Code.PERMISSION_DENIED) is EventRepositoryException.PermissionDenied)
    assertTrue(map(Code.UNAUTHENTICATED) is EventRepositoryException.PermissionDenied)
    assertTrue(map(Code.UNAVAILABLE) is EventRepositoryException.Unavailable)
    assertTrue(map(Code.DEADLINE_EXCEEDED) is EventRepositoryException.Unavailable)
    assertTrue(map(Code.INTERNAL) is EventRepositoryException.Unknown)

    val error = FirebaseFirestoreException("offline", Code.UNAVAILABLE)
    val firestore = mockk<FirebaseFirestore>()
    every { firestore.collection(JoinCodeSchema.COLLECTION).document("ABC234").get() } returns
        Tasks.forException(error)
    val repository = FirestoreEventRepository(firestore, mockk<TeamRepository>())

    val thrown = runCatching { repository.getEventByJoinCode("ABC234") }.exceptionOrNull()

    assertTrue(thrown is EventRepositoryException.Unavailable)
    assertEquals(error, thrown!!.cause)
  }

  @Test
  fun getEventsByOrganizerFromServer_settlesThisDevicesWritesBeforeReadingTheServer() = runTest {
    val firestore = mockk<FirebaseFirestore>()
    val query = mockk<Query>()
    val documents = mockk<QuerySnapshot>()
    every { firestore.waitForPendingWrites() } returns Tasks.forResult(null)
    every {
      firestore.collection(EventSchema.COLLECTION).whereEqualTo(EventSchema.ORGANIZER_ID, "o1")
    } returns query
    every { query.get(Source.SERVER) } returns Tasks.forResult(documents)
    every { documents.documents } returns emptyList()

    assertEquals(
        emptyList<Event>(),
        FirestoreEventRepository(firestore, mockk<TeamRepository>())
            .getEventsByOrganizerFromServer("o1"),
    )

    // An event deletion this device has queued would otherwise hide the event from the answer,
    // and the backend puts it back if it refuses the deletion.
    verifyOrder {
      firestore.waitForPendingWrites()
      query.get(Source.SERVER)
    }
  }

  @Test
  fun deleteEvent_whenATeamCannotBeDeleted_failsWithTheMatchingError() = runTest {
    val expected =
        mapOf(
            TeamRepositoryException.PermissionDenied() to
                EventRepositoryException.PermissionDenied::class,
            TeamRepositoryException.Unavailable() to EventRepositoryException.Unavailable::class,
            TeamRepositoryException.NotFound() to EventRepositoryException.Unknown::class,
            TeamRepositoryException.Unknown() to EventRepositoryException.Unknown::class,
        )
    for ((failure, translated) in expected) {
      val teams = mockk<TeamRepository>()
      coEvery { teams.deleteTeam(EVENT_ID, TEAM_ID) } throws failure

      val thrown = runCatching {
        FirestoreEventRepository(eventWithOneTeam(), teams).deleteEvent(EVENT_ID)
      }
          .exceptionOrNull()

      assertEquals(translated, thrown!!::class)
      assertEquals(failure, thrown.cause)
    }
  }

  @Test
  fun deleteEvent_refusedOnceAnotherDeletionFinishedIt_succeeds() = runTest {
    val teams = mockk<TeamRepository>()
    coEvery { teams.deleteTeam(EVENT_ID, TEAM_ID) } throws
        TeamRepositoryException.PermissionDenied()
    val gone = mockk<DocumentSnapshot>()
    every { gone.exists() } returns false

    FirestoreEventRepository(eventWithOneTeam(afterwards = Tasks.forResult(gone)), teams)
        .deleteEvent(EVENT_ID)
  }

  @Test
  fun deleteEvent_refusedAndUnableToCheckTheEvent_throwsTheCheckWithTheRefusal() = runTest {
    val teams = mockk<TeamRepository>()
    val refusal = TeamRepositoryException.PermissionDenied()
    coEvery { teams.deleteTeam(EVENT_ID, TEAM_ID) } throws refusal
    val offline = FirebaseFirestoreException("offline", Code.UNAVAILABLE)

    val thrown = runCatching {
      FirestoreEventRepository(
              eventWithOneTeam(afterwards = Tasks.forException(offline)),
              teams,
          )
          .deleteEvent(EVENT_ID)
    }
        .exceptionOrNull()

    assertTrue(thrown is EventRepositoryException.Unavailable)
    assertEquals(refusal, thrown!!.suppressed.single().cause)
  }

  @Test
  fun deleteEvent_tappedTwice_runsOneDeletionAtATime() = runTest {
    var running = 0
    var mostAtOnce = 0
    val teams = mockk<TeamRepository>()
    coEvery { teams.deleteTeam(EVENT_ID, TEAM_ID) } coAnswers
        {
          running++
          mostAtOnce = maxOf(mostAtOnce, running)
          delay(1_000)
          running--
          throw TeamRepositoryException.PermissionDenied()
        }
    val repository = FirestoreEventRepository(eventWithOneTeam(), teams)

    val taps = List(2) { async { runCatching { repository.deleteEvent(EVENT_ID) } } }
    taps.awaitAll()

    assertEquals(1, mostAtOnce)
  }

  /**
   * A Firestore holding the event [EVENT_ID], which marking succeeds on, with the team [TEAM_ID].
   * The first two reads of the event, before the mark and for the notices, find it; every later one
   * answers [afterwards] when it is set, such as the event deleted by a deletion running at the
   * same time.
   */
  private fun eventWithOneTeam(afterwards: Task<DocumentSnapshot>? = null): FirebaseFirestore {
    val event = mockk<DocumentReference>()
    every { event.id } returns EVENT_ID
    val stored = mockk<DocumentSnapshot>()
    every { stored.exists() } returns true
    // No title, so the deletion leaves no notice: these tests are about the teams.
    every { stored.id } returns EVENT_ID
    every { stored.get(any<String>()) } returns null
    val found = Tasks.forResult(stored)
    every { event.get(Source.SERVER) } returnsMany listOf(found, found, afterwards ?: found)
    every { event.update(EventSchema.DELETING, true) } returns Tasks.forResult(null)
    val team = mockk<QueryDocumentSnapshot>()
    every { team.id } returns TEAM_ID
    val teams = mockk<QuerySnapshot>()
    every { teams.iterator() } answers { mutableListOf(team).iterator() }
    every { event.collection(TeamSchema.COLLECTION).get(Source.SERVER) } returns
        Tasks.forResult(teams)
    val firestore = mockk<FirebaseFirestore>()
    every { firestore.collection(EventSchema.COLLECTION).document(EVENT_ID) } returns event
    return firestore
  }

  private companion object {
    const val EVENT_ID = "event-1"
    const val TEAM_ID = "team-1"
  }
}
