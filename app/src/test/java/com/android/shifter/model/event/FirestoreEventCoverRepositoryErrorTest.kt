// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.Blob
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import io.mockk.every
import io.mockk.mockk
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [FirestoreEventCoverRepository] with Firestore mocked, for what the emulator cannot produce: an
 * upload left unconfirmed offline, each error translated, and a malformed cover. The emulator test
 * covers the real SDK and the rules.
 */
class FirestoreEventCoverRepositoryErrorTest {

  private val cover = mockk<DocumentReference>()
  private val firestore =
      mockk<FirebaseFirestore> {
        every {
          collection("events").document(EVENT_ID).collection("cover").document("image")
        } returns cover
      }
  private val auth = mockk<FirebaseAuth> { every { currentUser?.uid } returns "organizer" }
  private val repository = FirestoreEventCoverRepository(firestore, auth, uploadTimeout = 5.seconds)

  @Test
  fun toRepositoryException_translatesFirestoreErrors() {
    fun map(code: Code) =
        FirestoreEventCoverRepository.toRepositoryException(FirebaseFirestoreException("", code))

    assertTrue(map(Code.PERMISSION_DENIED) is EventCoverRepositoryException.PermissionDenied)
    assertTrue(map(Code.UNAUTHENTICATED) is EventCoverRepositoryException.PermissionDenied)
    assertTrue(map(Code.UNAVAILABLE) is EventCoverRepositoryException.Unavailable)
    assertTrue(map(Code.DEADLINE_EXCEEDED) is EventCoverRepositoryException.Unavailable)
    assertTrue(map(Code.INTERNAL) is EventCoverRepositoryException.Unknown)
  }

  @Test
  fun upload_neverConfirmedOffline_isUnavailable() = runTest {
    every { cover.set(any()) } returns TaskCompletionSource<Void>().task

    val thrown = runCatching { repository.upload(EVENT_ID, byteArrayOf(1)) }.exceptionOrNull()

    assertTrue(
        "expected Unavailable, got $thrown",
        thrown is EventCoverRepositoryException.Unavailable,
    )
  }

  @Test
  fun upload_refusedByTheRules_isPermissionDenied() = runTest {
    every { cover.set(any()) } returns
        Tasks.forException(FirebaseFirestoreException("denied", Code.PERMISSION_DENIED))

    val thrown = runCatching { repository.upload(EVENT_ID, byteArrayOf(1)) }.exceptionOrNull()

    assertTrue(
        "expected PermissionDenied, got $thrown",
        thrown is EventCoverRepositoryException.PermissionDenied,
    )
  }

  @Test
  fun upload_withNobodySignedIn_isPermissionDenied() = runTest {
    every { auth.currentUser } returns null

    val thrown = runCatching { repository.upload(EVENT_ID, byteArrayOf(1)) }.exceptionOrNull()

    assertTrue(
        "expected PermissionDenied, got $thrown",
        thrown is EventCoverRepositoryException.PermissionDenied,
    )
  }

  @Test
  fun upload_overTheLargestCover_isRefusedBeforeSendingIt() = runTest {
    val image = ByteArray(EventCoverRepository.MAX_COVER_BYTES + 1)

    val thrown = runCatching { repository.upload(EVENT_ID, image) }.exceptionOrNull()

    assertTrue("expected IllegalArgumentException, got $thrown", thrown is IllegalArgumentException)
  }

  @Test
  fun upload_ofAnEmptyImage_isRefusedBeforeSendingIt() = runTest {
    val thrown = runCatching { repository.upload(EVENT_ID, ByteArray(0)) }.exceptionOrNull()

    assertTrue("expected IllegalArgumentException, got $thrown", thrown is IllegalArgumentException)
  }

  @Test
  fun upload_withABlankEventId_isRefused() = runTest {
    val thrown = runCatching { repository.upload(" ", byteArrayOf(1)) }.exceptionOrNull()

    assertTrue("expected IllegalArgumentException, got $thrown", thrown is IllegalArgumentException)
  }

  @Test
  fun getCover_returnsTheStoredBytes() = runTest {
    val stored = mockk<DocumentSnapshot>()
    every { stored.exists() } returns true
    every { stored.get("jpeg") } returns Blob.fromBytes(byteArrayOf(4, 2))
    every { cover.get() } returns Tasks.forResult(stored)

    assertArrayEquals(byteArrayOf(4, 2), repository.getCover(EVENT_ID))
  }

  @Test
  fun getCover_ofAnEventWithoutOne_isNull() = runTest {
    val absent = mockk<DocumentSnapshot> { every { exists() } returns false }
    every { cover.get() } returns Tasks.forResult(absent)

    assertNull(repository.getCover(EVENT_ID))
  }

  @Test
  fun getCover_withoutItsJpeg_isUnknown() = runTest {
    val malformed = mockk<DocumentSnapshot>()
    every { malformed.exists() } returns true
    every { malformed.get("jpeg") } returns "not bytes"
    every { cover.get() } returns Tasks.forResult(malformed)

    val thrown = runCatching { repository.getCover(EVENT_ID) }.exceptionOrNull()

    assertTrue("expected Unknown, got $thrown", thrown is EventCoverRepositoryException.Unknown)
  }

  @Test
  fun delete_whenFirestoreFailsUnexpectedly_isUnknown() = runTest {
    val error = FirebaseFirestoreException("boom", Code.INTERNAL)
    every { cover.delete() } returns Tasks.forException(error)

    val thrown = runCatching { repository.delete(EVENT_ID) }.exceptionOrNull()

    assertTrue("expected Unknown, got $thrown", thrown is EventCoverRepositoryException.Unknown)
    assertEquals(error, thrown!!.cause)
  }

  private companion object {
    const val EVENT_ID = "event-1"
  }
}
