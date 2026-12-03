// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.QueryDocumentSnapshot
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.team.TeamSchema
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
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

    FirestoreEventRepository(eventWithOneTeam(goneAfterwards = true), teams).deleteEvent(EVENT_ID)
  }

  /**
   * A Firestore holding the event [EVENT_ID], which marking succeeds on, with the team [TEAM_ID].
   * When [goneAfterwards], every read of the event after the first finds it deleted, as by a
   * deletion running at the same time.
   */
  private fun eventWithOneTeam(goneAfterwards: Boolean = false): FirebaseFirestore {
    val event = mockk<DocumentReference>()
    every { event.id } returns EVENT_ID
    val stored = mockk<DocumentSnapshot>()
    every { stored.exists() } returns true
    val gone = mockk<DocumentSnapshot>()
    every { gone.exists() } returns false
    every { event.get(Source.SERVER) } returnsMany
        listOf(stored, if (goneAfterwards) gone else stored).map { Tasks.forResult(it) }
    every { event.update(EventSchema.DELETING, true) } returns Tasks.forResult(null)
    val team = mockk<QueryDocumentSnapshot>()
    every { team.id } returns TEAM_ID
    val teams = mockk<QuerySnapshot>()
    every { teams.iterator() } returns mutableListOf(team).iterator()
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
