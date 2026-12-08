// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import com.google.android.gms.tasks.Tasks
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Error translation with Storage mocked, for the errors the emulator cannot produce; the emulator
 * test covers the real SDK.
 */
class FirebaseEventCoverRepositoryErrorTest {

  @Test
  fun delete_whenStorageFailsUnexpectedly_isUnknown() = runTest {
    val error =
        mockk<StorageException> {
          every { errorCode } returns StorageException.ERROR_UNKNOWN
          every { cause } returns null
        }
    val storage = mockk<FirebaseStorage>(relaxed = true)
    every { storage.reference.child("eventCovers/o1/e1.jpg").delete() } returns
        Tasks.forException(error)
    val repository = FirebaseEventCoverRepository(storage, mockk())

    val thrown = runCatching { repository.delete("e1", "o1") }.exceptionOrNull()

    assertTrue("expected Unknown, got $thrown", thrown is EventCoverRepositoryException.Unknown)
    assertEquals(error, thrown!!.cause)
  }
}
