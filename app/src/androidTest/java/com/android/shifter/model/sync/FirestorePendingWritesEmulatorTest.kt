// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.createTestAccount
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.step
import com.swent.shifter.model.event.EventSchema
import java.util.UUID
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [FirestorePendingWrites] against Firestore's real queue of offline writes, on the Auth and
 * Firestore emulators (#1109).
 */
@RunWith(AndroidJUnit4::class)
class FirestorePendingWritesEmulatorTest {

  private val auth = FirestoreEmulator.auth
  private val firestore = FirestoreEmulator.firestore
  private val pendingWrites = FirestorePendingWrites(firestore)
  private val createdPaths = mutableListOf<String>()

  @After
  fun tearDown() = emulatorTest {
    firestore.enableNetwork().await()
    step("cleanup") { createdPaths.forEach { FirestoreEmulatorAdmin.deleteDocument(it) } }
    auth.signOut()
  }

  /** Writes an event organized by [organizerId] while offline, so Firestore queues it. */
  private suspend fun writeOffline(organizerId: String): String {
    firestore.disableNetwork().await()
    val event = firestore.collection(EventSchema.COLLECTION).document("event-${UUID.randomUUID()}")
    createdPaths += event.path
    event.set(mapOf(EventSchema.TITLE to TITLE, EventSchema.ORGANIZER_ID to organizerId))
    return event.path
  }

  @Test
  fun awaitSent_withNothingQueued_returnsAtOnce() = emulatorTest {
    createTestAccount("pending-writes-none")

    assertTrue(withTimeout(ANSWER_MILLIS) { pendingWrites.awaitSent() })
  }

  @Test
  fun awaitSent_offlineWithAWrite_waitsUntilBackOnline() =
      emulatorTest(timeoutMillis = 60_000) {
        val account = createTestAccount("pending-writes-offline")
        val path = writeOffline(account.uid)

        assertNull(
            "the write waits while offline",
            withTimeoutOrNull(WAIT_MILLIS) { pendingWrites.awaitSent() },
        )

        firestore.enableNetwork().await()
        assertTrue(withTimeout(ANSWER_MILLIS) { pendingWrites.awaitSent() })
        assertTrue("the write was sent", FirestoreEmulatorAdmin.documentExists(path))
      }

  @Test
  fun awaitSent_afterARefusedWrite_returns() =
      emulatorTest(timeoutMillis = 60_000) {
        createTestAccount("pending-writes-refused")
        // The rules refuse an event organized by someone else.
        val path = writeOffline("someone-else")

        firestore.enableNetwork().await()
        assertTrue(withTimeout(ANSWER_MILLIS) { pendingWrites.awaitSent() })
        assertFalse("the write was refused", FirestoreEmulatorAdmin.documentExists(path))
      }

  @Test
  fun awaitSent_whenTheUserChanges_givesUp() =
      emulatorTest(timeoutMillis = 60_000) {
        val account = createTestAccount("pending-writes-user-change")
        writeOffline(account.uid)

        coroutineScope {
          // Undispatched, so the wait is asked for while the user is still signed in.
          val wait = async(start = CoroutineStart.UNDISPATCHED) { pendingWrites.awaitSent() }
          auth.signOut()

          assertFalse(withTimeout(ANSWER_MILLIS) { wait.await() })
        }
      }

  private companion object {
    const val TITLE = "Pending writes event"
    const val WAIT_MILLIS = 1_500L
    const val ANSWER_MILLIS = 20_000L
  }
}
