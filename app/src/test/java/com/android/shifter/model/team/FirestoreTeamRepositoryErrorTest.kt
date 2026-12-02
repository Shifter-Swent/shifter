// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.team

import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.swent.shifter.model.event.EventSchema
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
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
}
