// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.chat

import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.WriteBatch
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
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

  /** A repository whose every batch commit fails with [error], or succeeds when it is null. */
  private fun committing(error: Exception?): FirestoreChatRepository {
    val commit = if (error == null) Tasks.forResult<Void>(null) else Tasks.forException(error)
    val batch = mockk<WriteBatch>(relaxed = true) { every { commit() } returns commit }
    val firestore = mockk<FirebaseFirestore>(relaxed = true) { every { batch() } returns batch }
    val auth = mockk<FirebaseAuth> { every { currentUser?.uid } returns "user-1" }
    return FirestoreChatRepository(firestore, auth)
  }
}
