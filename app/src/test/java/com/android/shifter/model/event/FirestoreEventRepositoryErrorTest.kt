// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QueryDocumentSnapshot
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import com.swent.shifter.model.chat.ChatMessageSchema
import com.swent.shifter.model.membership.MembershipRequestSchema
import com.swent.shifter.model.mission.MissionSchema
import com.swent.shifter.model.report.ReportSchema
import com.swent.shifter.model.shift.PublicShiftSchema
import com.swent.shifter.model.shift.ShiftSchema
import com.swent.shifter.model.team.ManagerIndexSchema
import com.swent.shifter.model.team.PublicTeamSchema
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.team.TeamSchema
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        FirestoreEventRepository(eventWithTeams(TEAM_ID), teams).deleteEvent(EVENT_ID)
      }
          .exceptionOrNull()

      assertEquals(translated, thrown!!::class)
      assertTrue(thrown.isCausedBy(failure))
    }
  }

  @Test
  fun deleteEvent_refusedOnceAnotherDeletionFinishedIt_succeeds() = runTest {
    val teams = mockk<TeamRepository>()
    coEvery { teams.deleteTeam(EVENT_ID, TEAM_ID) } throws
        TeamRepositoryException.PermissionDenied()
    val gone = mockk<DocumentSnapshot>()
    every { gone.exists() } returns false

    FirestoreEventRepository(eventWithTeams(TEAM_ID, afterwards = Tasks.forResult(gone)), teams)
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
              eventWithTeams(TEAM_ID, afterwards = Tasks.forException(offline)),
              teams,
          )
          .deleteEvent(EVENT_ID)
    }
        .exceptionOrNull()

    assertTrue(thrown is EventRepositoryException.Unavailable)
    assertTrue(thrown!!.suppressed.single().isCausedBy(refusal))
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
    val repository = FirestoreEventRepository(eventWithTeams(TEAM_ID), teams)

    val taps = List(2) { async { runCatching { repository.deleteEvent(EVENT_ID) } } }
    taps.awaitAll()

    assertEquals(1, mostAtOnce)
  }

  @Test
  fun deleteEvent_deletesTheTeamsAtTheSameTime() = runTest {
    var running = 0
    var mostAtOnce = 0
    val teams = mockk<TeamRepository>()
    coEvery { teams.deleteTeam(EVENT_ID, any()) } coAnswers
        {
          running++
          mostAtOnce = maxOf(mostAtOnce, running)
          delay(1_000)
          running--
          // Stops the deletion here: what follows the teams is not what this test is about.
          throw TeamRepositoryException.Unavailable()
        }

    runCatching {
      FirestoreEventRepository(eventWithTeams(TEAM_ID, OTHER_TEAM_ID), teams).deleteEvent(EVENT_ID)
    }

    assertEquals(2, mostAtOnce)
  }

  @Test
  fun deleteEvent_whenOneTeamFails_cancelsTheOthersAndKeepsTheEvent() = runTest {
    val failure = TeamRepositoryException.Unavailable()
    var firstFinished = false
    val teams = mockk<TeamRepository>()
    // The first team is the slow one, so deleting the teams one after the other would finish it
    // before the second one even starts and fails.
    coEvery { teams.deleteTeam(EVENT_ID, TEAM_ID) } coAnswers
        {
          delay(1_000)
          firstFinished = true
          0
        }
    coEvery { teams.deleteTeam(EVENT_ID, OTHER_TEAM_ID) } coAnswers
        {
          delay(100)
          throw failure
        }
    val firestore = eventWithTeams(TEAM_ID, OTHER_TEAM_ID)

    val thrown = runCatching {
      FirestoreEventRepository(firestore, teams).deleteEvent(EVENT_ID)
    }
        .exceptionOrNull()

    assertTrue(thrown is EventRepositoryException.Unavailable)
    assertTrue(thrown!!.isCausedBy(failure))
    assertFalse(firstFinished)
    // The event, deleted in the last batch, is still there and still marked.
    verify(exactly = 0) { firestore.batch() }
  }

  @Test
  fun deleteEvent_readsWhatTheTeamsLeaveOnlyOnceTheyAreGone() = runTest {
    // No application kept: the count does not matter here.
    val teamDeleted = CompletableDeferred<Int>()
    val teams = mockk<TeamRepository>()
    coEvery { teams.deleteTeam(EVENT_ID, TEAM_ID) } coAnswers { teamDeleted.await() }
    // Gone once the waves are done, so the test stops before the last batch.
    val gone = mockk<DocumentSnapshot>()
    every { gone.exists() } returns false
    val firestore = eventWithTeams(TEAM_ID, afterwards = Tasks.forResult(gone))
    val event = firestore.collection(EventSchema.COLLECTION).document(EVENT_ID)
    val requests = event.collection(MembershipRequestSchema.COLLECTION)
    val index = event.collection(ManagerIndexSchema.COLLECTION)

    val deletion = launch { FirestoreEventRepository(firestore, teams).deleteEvent(EVENT_ID) }
    runCurrent()

    // A team's deletion takes its pending requests out of it and its manager out of the index.
    verify(exactly = 0) { requests.get(Source.SERVER) }
    verify(exactly = 0) { index.get(Source.SERVER) }
    teamDeleted.complete(0)
    deletion.join()
    verify { requests.get(Source.SERVER) }
    verify { index.get(Source.SERVER) }
  }

  @Test
  fun deleteEvent_interruptedWhileDeletingTheTeams_stopsThemAndKeepsTheEvent() = runTest {
    var started = 0
    var finished = 0
    val teams = mockk<TeamRepository>()
    coEvery { teams.deleteTeam(EVENT_ID, any()) } coAnswers
        {
          started++
          delay(1_000)
          finished++
        }
    val firestore = eventWithTeams(TEAM_ID, OTHER_TEAM_ID)

    val deletion = launch { FirestoreEventRepository(firestore, teams).deleteEvent(EVENT_ID) }
    advanceTimeBy(500)
    deletion.cancelAndJoin()

    assertEquals(2, started)
    assertEquals(0, finished)
    verify(exactly = 0) { firestore.batch() }
  }

  /**
   * A Firestore holding the event [EVENT_ID], which marking succeeds on, with the teams [teamIds]
   * and no message in its general and admin channels nor any report, which are deleted alongside
   * the teams, nor anything of what is deleted once the teams are gone. The first two reads of the
   * event, before the mark and for the notices, find it; every later one answers [afterwards] when
   * it is set, such as the event deleted by a deletion running at the same time.
   */
  private fun eventWithTeams(
      vararg teamIds: String,
      afterwards: Task<DocumentSnapshot>? = null,
  ): FirebaseFirestore {
    val firestore = mockk<FirebaseFirestore>()
    every { firestore.waitForPendingWrites() } returns Tasks.forResult(null)
    val event = mockk<DocumentReference>()
    every { event.id } returns EVENT_ID
    val stored = mockk<DocumentSnapshot>()
    every { stored.exists() } returns true
    // No title, so the deletion leaves no notice, and no organizer, so no position in the staff
    // channel: these tests are about the teams.
    every { stored.id } returns EVENT_ID
    every { stored.get(any<String>()) } returns null
    val found = Tasks.forResult(stored)
    every { event.get(Source.SERVER) } returnsMany listOf(found, found, afterwards ?: found)
    every { event.update(EventSchema.DELETING, true) } returns Tasks.forResult(null)
    val teams = mockk<QuerySnapshot>()
    every { teams.iterator() } answers
        {
          teamIds
              .map { id -> mockk<QueryDocumentSnapshot>().also { every { it.id } returns id } }
              .toMutableList()
              .iterator()
        }
    every { event.collection(TeamSchema.COLLECTION).get(Source.SERVER) } returns
        Tasks.forResult(teams)
    every {
      event
          .collection(ChatMessageSchema.CHANNELS)
          .document(any())
          .collection(ChatMessageSchema.COLLECTION)
    } returns emptyOnServer(firestore)
    every { event.collection(ReportSchema.COLLECTION) } returns emptyOnServer(firestore)
    for (left in
        listOf(
            PublicTeamSchema.COLLECTION,
            MissionSchema.COLLECTION,
            ShiftSchema.COLLECTION,
            PublicShiftSchema.COLLECTION,
            MembershipRequestSchema.COLLECTION,
            ManagerIndexSchema.COLLECTION,
        )) {
      every { event.collection(left) } returns emptyOnServer(firestore)
    }
    every { firestore.collection(EventSchema.COLLECTION).document(EVENT_ID) } returns event
    return firestore
  }

  /**
   * Whether [cause] is behind this error. On its way out of the coroutines of the deletion, an
   * error may be copied to recover its stack trace, the copy caused by the original, as when the
   * tests run with the assertions on.
   */
  private fun Throwable.isCausedBy(cause: Throwable): Boolean =
      generateSequence(this) { it.cause }.any { it === cause }

  /** A collection of [firestore] that the server finds empty. */
  private fun emptyOnServer(firestore: FirebaseFirestore): CollectionReference {
    val collection = mockk<CollectionReference>()
    every { collection.firestore } returns firestore
    val empty = mockk<QuerySnapshot>()
    every { empty.documents } returns emptyList()
    every { empty.iterator() } answers { mutableListOf<QueryDocumentSnapshot>().iterator() }
    every { collection.get(Source.SERVER) } returns Tasks.forResult(empty)
    return collection
  }

  private companion object {
    const val EVENT_ID = "event-1"
    const val TEAM_ID = "team-1"
    const val OTHER_TEAM_ID = "team-2"
  }
}
