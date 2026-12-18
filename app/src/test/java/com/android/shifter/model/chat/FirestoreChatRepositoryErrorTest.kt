// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.chat

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.WriteBatch
import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.WriteKind
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.team.TeamSchema
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Error translation with Firestore mocked; the emulator tests cover the real SDK.
 *
 * In the `send` tests of a text or a user that cannot send, the mocked Firestore answers no call,
 * so reaching it would throw a `MockKException` instead of the expected error: they fail if it
 * writes before checking. The others let every batch commit end with a chosen answer.
 */
class FirestoreChatRepositoryErrorTest {

  @Test
  fun toRepositoryException_translatesFirestoreErrors() {
    fun map(code: Code) =
        FirestoreChatRepository.toRepositoryException(FirebaseFirestoreException("", code))
    assertTrue(map(Code.PERMISSION_DENIED) is ChatRepositoryException.NotAllowed)
    assertTrue(map(Code.UNAUTHENTICATED) is ChatRepositoryException.NotAllowed)
    assertTrue(map(Code.UNAVAILABLE) is ChatRepositoryException.Unavailable)
    assertTrue(map(Code.DEADLINE_EXCEEDED) is ChatRepositoryException.Unavailable)
    assertTrue(map(Code.INTERNAL) is ChatRepositoryException.Unknown)
  }

  @Test
  fun send_withABlankText_throwsWithoutWriting() = runTest {
    val auth = mockk<FirebaseAuth> { every { currentUser?.uid } returns "user-1" }
    val repository = FirestoreChatRepository(mockk<FirebaseFirestore>(), auth)

    val thrown = runCatching {
      repository.send(ChatChannelId.Team("event-1", "team-1"), "   ")
    }
        .exceptionOrNull()

    assertTrue("Expected IllegalArgumentException, got $thrown", thrown is IllegalArgumentException)
  }

  @Test
  fun send_whenSignedOut_throwsNotAllowedWithoutWriting() = runTest {
    val auth = mockk<FirebaseAuth> { every { currentUser } returns null }
    val repository = FirestoreChatRepository(mockk<FirebaseFirestore>(), auth)

    val thrown = runCatching {
      repository.send(ChatChannelId.Team("event-1", "team-1"), "Hello")
    }
        .exceptionOrNull()

    assertTrue("Expected NotAllowed, got $thrown", thrown is ChatRepositoryException.NotAllowed)
  }

  /**
   * Known offline, an announcement is not tried: its members could only be read from the server
   * (#823). The mocked Firestore answers no call, so this fails if it reads or writes first.
   */
  @Test
  fun send_anAnnouncementKnownOffline_throwsNeedsConnectionWithoutWriting() = runTest {
    val auth = mockk<FirebaseAuth> { every { currentUser?.uid } returns "user-1" }
    val repository =
        FirestoreChatRepository(mockk<FirebaseFirestore>(), auth, connectivity = { true })

    val thrown = runCatching {
      repository.send(ChatChannelId.Team("event-1", "team-1"), "Gates open", announce = true)
    }
        .exceptionOrNull()

    assertTrue(
        "Expected NeedsConnection, got $thrown",
        thrown is ChatRepositoryException.NeedsConnection,
    )
  }

  /** The members of an announcement cannot be read, the backend being out of reach: not sent. */
  @Test
  fun send_anAnnouncementWhoseMembersAreUnavailable_throwsNeedsConnectionWithoutWriting() =
      runTest {
        assertAnnouncementNeedsAConnection(
            Tasks.forException(FirebaseFirestoreException("offline", Code.UNAVAILABLE))
        )
      }

  @Test
  fun send_anAnnouncementWhoseMembersReadTooLong_throwsNeedsConnectionWithoutWriting() = runTest {
    assertAnnouncementNeedsAConnection(
        Tasks.forException(FirebaseFirestoreException("slow", Code.DEADLINE_EXCEEDED))
    )
  }

  /** The members' read never answers, as on a phone that does not know it is offline yet. */
  @Test
  fun send_anAnnouncementWhoseMembersNeverAnswer_throwsNeedsConnectionWithoutWriting() = runTest {
    assertAnnouncementNeedsAConnection(TaskCompletionSource<DocumentSnapshot>().task)
  }

  /** The backend refuses the message in time: its refusal is thrown, translated. */
  @Test
  fun send_refusedInTime_throwsNotAllowed() = runTest {
    val thrown = runCatching {
      committing(FirebaseFirestoreException("refused", Code.PERMISSION_DENIED))
          .send(ChatChannelId.Team("event-1", "team-1"), "Hello")
    }
        .exceptionOrNull()

    assertTrue("Expected NotAllowed, got $thrown", thrown is ChatRepositoryException.NotAllowed)
  }

  @Test
  fun send_failingOutsideFirestore_throwsUnknown() = runTest {
    val thrown = runCatching {
      committing(IllegalStateException("broken"))
          .send(ChatChannelId.Team("event-1", "team-1"), "Hi")
    }
        .exceptionOrNull()

    assertTrue("Expected Unknown, got $thrown", thrown is ChatRepositoryException.Unknown)
  }

  @Test
  fun send_confirmedInTime_returnsACompletedAnswer() = runTest {
    val answer = committing(null).send(ChatChannelId.Team("event-1", "team-1"), "Hello")

    assertTrue(answer.isCompleted)
  }

  /**
   * The sender's coroutine cancelled while the backend has not answered, as when they leave the
   * chat: the cancellation goes on as such, rather than as a failed message.
   */
  @Test
  fun send_cancelledWhileWaiting_staysCancelled() = runTest {
    val repository = committing(TaskCompletionSource<Void>().task)
    var thrown: Throwable? = null
    val sending = launch {
      try {
        repository.send(ChatChannelId.Team("event-1", "team-1"), "Hello")
      } catch (e: Throwable) {
        thrown = e
        throw e
      }
    }
    runCurrent()

    sending.cancel()
    runCurrent()

    assertTrue(sending.isCancelled)
    assertTrue("Expected a cancellation, got $thrown", thrown is CancellationException)
  }

  @Test
  fun remove_refused_reportsIt() = runTest {
    val refusedWrites = RefusedWrites()
    val update = TaskCompletionSource<Void>()

    removing(update, refusedWrites).remove(ChatChannelId.Team("event-1", "team-1"), "message-1")
    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)
    update.setException(FirebaseFirestoreException("refused", Code.PERMISSION_DENIED))

    assertEquals(listOf(RefusedWrite(WriteKind.MESSAGE_REMOVED)), refusedWrites.refused.value)
  }

  @Test
  fun remove_confirmed_reportsNothing() = runTest {
    val refusedWrites = RefusedWrites()
    val update = TaskCompletionSource<Void>()

    removing(update, refusedWrites).remove(ChatChannelId.Team("event-1", "team-1"), "message-1")
    update.setResult(null)

    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)
  }

  /** A repository whose removal of `message-1` in `team-1` answers with [update]. */
  private fun removing(
      update: TaskCompletionSource<Void>,
      refusedWrites: RefusedWrites,
  ): FirestoreChatRepository {
    val firestore = mockk<FirebaseFirestore>()
    every {
      firestore
          .collection(EventSchema.COLLECTION)
          .document("event-1")
          .collection(TeamSchema.COLLECTION)
          .document("team-1")
          .collection(ChatMessageSchema.COLLECTION)
          .document("message-1")
          .update(any<Map<String, Any>>())
    } returns update.task
    return FirestoreChatRepository(firestore, mockk(), refusedWrites = refusedWrites)
  }

  /**
   * Sends an announcement while every document of the event, the team's included, is read as [read]
   * does, and checks that it throws [ChatRepositoryException.NeedsConnection] without committing
   * anything.
   */
  private suspend fun assertAnnouncementNeedsAConnection(read: Task<DocumentSnapshot>) {
    val document = mockk<DocumentReference>(relaxed = true)
    every { document.get(Source.SERVER) } returns read
    every { document.collection(any()).document(any()) } returns document
    val batch = mockk<WriteBatch>(relaxed = true)
    val firestore =
        mockk<FirebaseFirestore>(relaxed = true) {
          every { collection(any()).document(any()) } returns document
          every { batch() } returns batch
        }
    val auth = mockk<FirebaseAuth> { every { currentUser?.uid } returns "user-1" }

    val thrown = runCatching {
      FirestoreChatRepository(firestore, auth)
          .send(ChatChannelId.Team("event-1", "team-1"), "Gates open", announce = true)
    }
        .exceptionOrNull()

    assertTrue(
        "Expected NeedsConnection, got $thrown",
        thrown is ChatRepositoryException.NeedsConnection,
    )
    verify(exactly = 0) { batch.commit() }
  }

  /** A repository whose every batch commit fails with [error], or succeeds when it is null. */
  private fun committing(error: Exception?): FirestoreChatRepository =
      committing(if (error == null) Tasks.forResult(null) else Tasks.forException(error))

  /** A repository whose every batch commit ends as [commit] does. */
  private fun committing(commit: Task<Void>): FirestoreChatRepository {
    val batch = mockk<WriteBatch>(relaxed = true) { every { commit() } returns commit }
    val firestore = mockk<FirebaseFirestore>(relaxed = true) { every { batch() } returns batch }
    val auth = mockk<FirebaseAuth> { every { currentUser?.uid } returns "user-1" }
    return FirestoreChatRepository(firestore, auth)
  }
}
