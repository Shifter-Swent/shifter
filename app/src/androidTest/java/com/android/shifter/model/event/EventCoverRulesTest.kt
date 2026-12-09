// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Task
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.StorageMetadata
import com.google.firebase.storage.StorageReference
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.StorageEmulator
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.step
import com.swent.shifter.model.event.EventCoverTestUsers.Companion.image
import java.util.UUID
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Checks `storage.rules` on `eventCovers/{userId}/{fileName}` against the Storage emulator, writing
 * through the Storage SDK directly, since [FirebaseEventCoverRepository] only ever writes what the
 * rules allow.
 */
@RunWith(AndroidJUnit4::class)
class EventCoverRulesTest {

  private val auth = FirestoreEmulator.auth
  private val storage = StorageEmulator.storage
  private val repository = FirebaseEventCoverRepository(storage, auth)
  private val users = EventCoverTestUsers()

  @After fun tearDown() = emulatorTest { users.deleteCovers() }

  @Test
  fun write_byTheOwner_isAllowed() = emulatorTest {
    val ownerId = users.signUp()
    val eventId = newEventId()
    users.track(ownerId, eventId)

    step("write") { cover(ownerId, "$eventId.jpg").putBytes(image(seed = 3), JPEG).await() }
  }

  @Test
  fun write_underSomeoneElsesPrefix_isDenied() = emulatorTest {
    val ownerId = users.signUp()
    users.signUp()

    assertDenied { cover(ownerId, "${newEventId()}.jpg").putBytes(image(seed = 3), JPEG) }
  }

  @Test
  fun write_byNobodySignedIn_isDenied() = emulatorTest {
    val ownerId = users.signUp()
    auth.signOut()

    assertDenied { cover(ownerId, "${newEventId()}.jpg").putBytes(image(seed = 3), JPEG) }
  }

  @Test
  fun write_ofAFileThatIsNotAnImage_isDenied() = emulatorTest {
    val ownerId = users.signUp()
    val text = StorageMetadata.Builder().setContentType("text/plain").build()

    assertDenied { cover(ownerId, "${newEventId()}.jpg").putBytes(image(seed = 3), text) }
  }

  @Test
  fun write_ofAnImageThatIsNotAJpeg_isDenied() = emulatorTest {
    val ownerId = users.signUp()
    val svg = StorageMetadata.Builder().setContentType("image/svg+xml").build()

    assertDenied { cover(ownerId, "${newEventId()}.jpg").putBytes(image(seed = 3), svg) }
  }

  @Test
  fun write_ofAnImageOf5MegabytesOrMore_isDenied() = emulatorTest {
    val ownerId = users.signUp()

    assertDenied { cover(ownerId, "${newEventId()}.jpg").putBytes(ByteArray(FIVE_MB), JPEG) }
  }

  @Test
  fun write_ofAnImageJustUnder5Megabytes_isAllowed() = emulatorTest {
    val ownerId = users.signUp()
    val eventId = newEventId()
    users.track(ownerId, eventId)

    step("write") { cover(ownerId, "$eventId.jpg").putBytes(ByteArray(FIVE_MB - 1), JPEG).await() }
  }

  @Test
  fun write_ofAFileNotNamedAsACover_isDenied() = emulatorTest {
    val ownerId = users.signUp()

    assertDenied { cover(ownerId, "${newEventId()}.png").putBytes(image(seed = 3), JPEG) }
  }

  @Test
  fun write_outsideTheCovers_isDenied() = emulatorTest {
    users.signUp()

    assertDenied { storage.reference.child("${newEventId()}.jpg").putBytes(image(seed = 3), JPEG) }
  }

  @Test
  fun get_bySomeoneElseSignedIn_isAllowed() = emulatorTest {
    val ownerId = users.signUp()
    val eventId = newEventId()
    users.track(ownerId, eventId)
    step("upload") { repository.upload(eventId, image(seed = 3)) }
    users.signUp()

    val bytes = step("read") { cover(ownerId, "$eventId.jpg").getBytes(FIVE_MB.toLong()).await() }

    assertEquals(image(seed = 3).toList(), bytes.toList())
  }

  @Test
  fun get_byNobodySignedIn_isDenied() = emulatorTest {
    val ownerId = users.signUp()
    val eventId = newEventId()
    users.track(ownerId, eventId)
    step("upload") { repository.upload(eventId, image(seed = 3)) }
    auth.signOut()

    assertDenied { cover(ownerId, "$eventId.jpg").getBytes(FIVE_MB.toLong()) }
  }

  @Test
  fun list_byTheOwner_isAllowed() = emulatorTest {
    val ownerId = users.signUp()
    val eventId = newEventId()
    users.track(ownerId, eventId)
    step("upload") { repository.upload(eventId, image(seed = 3)) }

    val listed = step("list") { storage.reference.child("eventCovers/$ownerId").listAll().await() }

    assertEquals(listOf("$eventId.jpg"), listed.items.map { it.name })
  }

  @Test
  fun list_ofSomeoneElsesCovers_isDenied() = emulatorTest {
    val ownerId = users.signUp()
    users.signUp()

    assertDenied { storage.reference.child("eventCovers/$ownerId").listAll() }
  }

  /**
   * Asserts that the Storage call [call] starts is refused by the rules: not authorized, or not
   * authenticated when nobody is signed in.
   */
  private suspend fun assertDenied(call: () -> Task<*>) {
    val failure = step("denied call") { runCatching { call().await() }.exceptionOrNull() }
    assertTrue(
        "expected a refusal, got $failure",
        (failure as? StorageException)?.errorCode in REFUSALS,
    )
  }

  private fun cover(userId: String, fileName: String): StorageReference =
      storage.reference.child("eventCovers/$userId/$fileName")

  private fun newEventId() = "event-${UUID.randomUUID()}"

  private companion object {
    val JPEG: StorageMetadata = StorageMetadata.Builder().setContentType("image/jpeg").build()
    const val FIVE_MB = 5 * 1024 * 1024
    val REFUSALS =
        setOf(StorageException.ERROR_NOT_AUTHORIZED, StorageException.ERROR_NOT_AUTHENTICATED)
  }
}
