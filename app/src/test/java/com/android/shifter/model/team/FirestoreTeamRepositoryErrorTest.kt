// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.team

import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.WriteBatch
import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.WriteKind
import com.swent.shifter.model.event.EventSchema
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Error translation with Firestore mocked; the emulator tests cover the real SDK. */
class FirestoreTeamRepositoryErrorTest {

  @Test
  fun toRepositoryException_translatesFirestoreErrors() {
    fun map(code: Code) =
        FirestoreTeamRepository.toRepositoryException(FirebaseFirestoreException("", code))
    assertTrue(map(Code.NOT_FOUND) is TeamRepositoryException.NotFound)
    assertTrue(map(Code.PERMISSION_DENIED) is TeamRepositoryException.PermissionDenied)
    assertTrue(map(Code.UNAUTHENTICATED) is TeamRepositoryException.PermissionDenied)
    assertTrue(map(Code.UNAVAILABLE) is TeamRepositoryException.Unavailable)
    assertTrue(map(Code.DEADLINE_EXCEEDED) is TeamRepositoryException.Unavailable)
    assertTrue(map(Code.INTERNAL) is TeamRepositoryException.Unknown)
  }

  /** One writer stands for all of them: they share [FirestoreTeamRepository.signedInUserId]. */
  @Test
  fun addMember_whenNobodyIsSignedIn_isNotAllowedWithoutReading() = runTest {
    val firestore = mockk<FirebaseFirestore>()
    val auth = mockk<FirebaseAuth> { every { currentUser } returns null }

    val thrown = runCatching {
      FirestoreTeamRepository(firestore, auth).addMember("event-1", "team-1", "volunteer")
    }
        .exceptionOrNull()

    assertTrue("Got $thrown", thrown is TeamRepositoryException.PermissionDenied)
    verify(exactly = 0) { firestore.collection(any()) }
  }

  @Test
  fun getTeamsByEvent_onFirestoreError_throwsTheDomainError() = runTest {
    val error = FirebaseFirestoreException("offline", Code.UNAVAILABLE)
    val firestore = mockk<FirebaseFirestore>()
    every {
      firestore
          .collection(EventSchema.COLLECTION)
          .document("event-1")
          .collection(TeamSchema.COLLECTION)
          .get()
    } returns Tasks.forException(error)

    val thrown = runCatching {
      FirestoreTeamRepository(firestore, mockk()).getTeamsByEvent("event-1")
    }
        .exceptionOrNull()

    assertTrue(thrown is TeamRepositoryException.Unavailable)
    assertEquals(error, thrown!!.cause)
  }

  /** A team saved pending and refused on reconnect is reported, with its name (#1058). */
  @Test
  fun createTeam_whenRefusedAfterTheWait_reportsItWithItsName() = runTest {
    val write = TaskCompletionSource<Void>()
    val refusedWrites = RefusedWrites()
    val repository = repositoryCommitting(write, refusedWrites)
    val team =
        Team(
            id = "team-1",
            eventId = "event-1",
            name = "Bar",
            description = "",
            icon = "bar",
            createdAt = Instant.parse("2026-05-01T08:00:00Z"),
        )

    assertTrue(repository.createTeam(team).pending)
    write.setException(FirebaseFirestoreException("refused", Code.PERMISSION_DENIED))

    assertEquals(listOf(RefusedWrite(WriteKind.TEAM_CREATED, "Bar")), refusedWrites.refused.value)
  }

  /** A renamed team is reported under its new name, the one the user just typed. */
  @Test
  fun updateTeam_whenRenamedAndRefusedAfterTheWait_reportsItWithTheNewName() = runTest {
    val write = TaskCompletionSource<Void>()
    val refusedWrites = RefusedWrites()

    val saved = repositoryCommitting(write, refusedWrites).updateTeam("event-1", "team-1", "Bar")
    write.setException(FirebaseFirestoreException("refused", Code.PERMISSION_DENIED))

    assertTrue(saved.pending)
    assertEquals(listOf(RefusedWrite(WriteKind.TEAM_UPDATED, "Bar")), refusedWrites.refused.value)
  }

  /** A team keeping its name is reported under the one it has, when the caller gives it. */
  @Test
  fun updateTeam_whenTheNameIsKept_reportsItWithTheTeamsName() = runTest {
    val write = TaskCompletionSource<Void>()
    val refusedWrites = RefusedWrites()
    val updated =
        Team(
            id = "team-1",
            eventId = "event-1",
            name = "Bar",
            description = "Drinks",
            icon = "bar",
            createdAt = Instant.parse("2026-05-01T08:00:00Z"),
        )

    repositoryCommitting(write, refusedWrites)
        .updateTeam("event-1", "team-1", description = "Drinks", updated = updated)
    write.setException(FirebaseFirestoreException("refused", Code.PERMISSION_DENIED))

    assertEquals(listOf(RefusedWrite(WriteKind.TEAM_UPDATED, "Bar")), refusedWrites.refused.value)
  }

  /**
   * A repository whose batches the server answers only when [write] completes, and which reports
   * its refused writes to [refusedWrites]. Where the batch writes is the emulator tests' concern.
   */
  private fun repositoryCommitting(
      write: TaskCompletionSource<Void>,
      refusedWrites: RefusedWrites,
  ): FirestoreTeamRepository {
    val batch = mockk<WriteBatch>()
    every { batch.set(any(), any()) } returns batch
    every { batch.set(any(), any(), any<SetOptions>()) } returns batch
    every { batch.update(any(), any<Map<String, Any>>()) } returns batch
    every { batch.commit() } returns write.task
    val firestore = mockk<FirebaseFirestore>(relaxed = true)
    every { firestore.batch() } returns batch
    return FirestoreTeamRepository(
        firestore,
        mockk(),
        writeTimeout = 1.seconds,
        refusedWrites = refusedWrites,
    )
  }
}
