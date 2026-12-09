// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.StorageEmulator
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.step
import com.swent.shifter.model.event.EventCoverTestUsers.Companion.download
import com.swent.shifter.model.event.EventCoverTestUsers.Companion.image
import java.util.UUID
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Integration tests for [FirebaseEventCoverRepository], running the real Storage SDK against the
 * Storage emulator, which enforces `storage.rules`. Each test signs up fresh users through [users],
 * which deletes the covers they uploaded in [tearDown].
 */
@RunWith(AndroidJUnit4::class)
class FirebaseEventCoverRepositoryTest {

  private val auth = FirestoreEmulator.auth
  private val storage = StorageEmulator.storage
  private val repository = FirebaseEventCoverRepository(storage, auth)
  private val users = EventCoverTestUsers()

  @After fun tearDown() = emulatorTest { users.deleteCovers() }

  @Test
  fun upload_returnsAUrlThatDownloadsTheCover() = emulatorTest {
    val organizerId = users.signUp()
    val eventId = newEventId()

    val url = upload(organizerId, eventId, image(seed = 3))

    assertArrayEquals(image(seed = 3), step("download") { download(url) })
  }

  @Test
  fun upload_storesTheCoverUnderItsOrganizerAndEvent() = emulatorTest {
    val organizerId = users.signUp()
    val eventId = newEventId()

    upload(organizerId, eventId, image(seed = 3))

    val stored =
        step("metadata") {
          storage.reference.child("eventCovers/$organizerId/$eventId.jpg").metadata.await()
        }
    assertEquals("image/jpeg", stored.contentType)
  }

  @Test
  fun upload_again_replacesTheCover() = emulatorTest {
    val organizerId = users.signUp()
    val eventId = newEventId()
    upload(organizerId, eventId, image(seed = 3))

    val url = upload(organizerId, eventId, image(seed = 5))

    assertArrayEquals(image(seed = 5), step("download") { download(url) })
  }

  @Test
  fun upload_withNobodySignedIn_isDenied() = emulatorTest {
    auth.signOut()

    val failure = runCatching { repository.upload(newEventId(), image(seed = 3)) }.exceptionOrNull()

    assertTrue(
        "expected PermissionDenied, got $failure",
        failure is EventCoverRepositoryException.PermissionDenied,
    )
  }

  @Test
  fun upload_whenStorageCannotBeReached_isUnavailable() = emulatorTest {
    users.signUp()
    val offline = FirebaseEventCoverRepository(unreachableStorage, auth, retryMillis = 1_000)

    val failure =
        step("upload") { runCatching { offline.upload(newEventId(), image(seed = 3)) } }
            .exceptionOrNull()

    assertTrue(
        "expected Unavailable, got $failure",
        failure is EventCoverRepositoryException.Unavailable,
    )
  }

  @Test
  fun upload_whenTheCallerIsCancelled_cancelsTheUpload() = emulatorTest {
    val organizerId = users.signUp()
    val eventId = newEventId()
    // Unreachable, so the upload keeps retrying, for longer than the test's timeout.
    val offline = FirebaseEventCoverRepository(unreachableStorage, auth, retryMillis = 60_000)

    val task = coroutineScope {
      val caller =
          launch(start = CoroutineStart.UNDISPATCHED) { offline.upload(eventId, image(seed = 3)) }
      val task =
          unreachableStorage.reference
              .child("eventCovers/$organizerId/$eventId.jpg")
              .activeUploadTasks
              .single()
      caller.cancelAndJoin()
      task
    }

    step("cancel") { runCatching { task.await() } }
    assertTrue(task.isCanceled)
  }

  @Test
  fun upload_withABlankEventId_isRefusedBeforeReachingStorage() = emulatorTest {
    users.signUp()

    val failure = runCatching { repository.upload(" ", image(seed = 3)) }.exceptionOrNull()

    assertTrue(
        "expected IllegalArgumentException, got $failure",
        failure is IllegalArgumentException,
    )
  }

  @Test
  fun delete_removesTheCover() = emulatorTest {
    val organizerId = users.signUp()
    val eventId = newEventId()
    upload(organizerId, eventId, image(seed = 3))

    step("delete") { repository.delete(eventId, organizerId) }

    val failure =
        step("metadata") {
          runCatching {
            storage.reference.child("eventCovers/$organizerId/$eventId.jpg").metadata.await()
          }
              .exceptionOrNull()
        }
    assertEquals(
        StorageException.ERROR_OBJECT_NOT_FOUND,
        (failure as? StorageException)?.errorCode,
    )
  }

  @Test
  fun delete_ofACoverThatDoesNotExist_succeeds() = emulatorTest {
    val organizerId = users.signUp()

    step("delete") { repository.delete(newEventId(), organizerId) }
  }

  @Test
  fun delete_ofSomeoneElsesCover_isDenied() = emulatorTest {
    val organizerId = users.signUp()
    val eventId = newEventId()
    upload(organizerId, eventId, image(seed = 3))
    users.signUp()

    val failure = runCatching { repository.delete(eventId, organizerId) }.exceptionOrNull()

    assertTrue(
        "expected PermissionDenied, got $failure",
        failure is EventCoverRepositoryException.PermissionDenied,
    )
  }

  @Test
  fun delete_withABlankEventId_isRefusedBeforeReachingStorage() = emulatorTest {
    val organizerId = users.signUp()

    val failure = runCatching { repository.delete(" ", organizerId) }.exceptionOrNull()

    assertTrue(
        "expected IllegalArgumentException, got $failure",
        failure is IllegalArgumentException,
    )
  }

  /** Uploads [image] as the cover of [eventId] by [organizerId], signed in, and tracks it. */
  private suspend fun upload(organizerId: String, eventId: String, image: ByteArray): String {
    users.track(organizerId, eventId)
    return step("upload") { repository.upload(eventId, image) }
  }

  private fun newEventId() = "event-${UUID.randomUUID()}"

  private companion object {
    /** A port of the host nothing listens on, so every call fails to connect. */
    const val UNUSED_PORT = 9198

    /**
     * A Storage instance of a second Firebase app, pointed at [UNUSED_PORT]: the emulator's own
     * instance may only be pointed at an emulator once per process, and it is at the real one.
     */
    val unreachableStorage: FirebaseStorage by
        lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
          val app =
              FirebaseApp.initializeApp(
                  InstrumentationRegistry.getInstrumentation().targetContext,
                  FirebaseApp.getInstance().options,
                  "unreachable-storage",
              )
          FirebaseStorage.getInstance(app).apply {
            useEmulator(FirestoreEmulator.HOST, UNUSED_PORT)
          }
        }
  }
}
