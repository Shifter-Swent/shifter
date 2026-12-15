// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.authentication

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.EmailAuthProvider
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.firebase.step
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.user.TestAccountLocalData
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The marks of [FirestoreSessionWrites] against the real Firestore session, on the Auth and
 * Firestore emulators: a write left offline at a sign-out keeps its account marked, and only a
 * sign-out once Firestore has sent it forgets the account (#999).
 */
@RunWith(AndroidJUnit4::class)
class FirestoreSessionWritesEmulatorTest {

  private val auth = FirestoreEmulator.auth
  private val firestore = FirestoreEmulator.firestore
  private val localData = TestAccountLocalData()
  private val repository =
      AuthRepositoryFirebase(auth, FirestoreSessionWrites(firestore, localData))
  private val createdPaths = mutableListOf<String>()

  @After
  fun tearDown() = emulatorTest {
    firestore.enableNetwork().await()
    step("cleanup") { createdPaths.forEach { FirestoreEmulatorAdmin.deleteDocument(it) } }
    auth.signOut()
  }

  @Test
  fun signOut_withAnOfflineWrite_keepsTheMarkUntilASignOutAfterItsSync() =
      emulatorTest(timeoutMillis = 60_000) {
        val email = "session-writes-${UUID.randomUUID()}@example.test"
        val uid =
            checkNotNull(
                    auth
                        .signInForFirestore {
                          auth.createUserWithEmailAndPassword(email, PASSWORD).await()
                        }
                        .user
                )
                .uid

        // An event of the account, written offline: Firestore queues it for this user.
        firestore.disableNetwork().await()
        val event =
            firestore.collection(EventSchema.COLLECTION).document("event-${UUID.randomUUID()}")
        createdPaths += event.path
        event.set(mapOf(EventSchema.TITLE to TITLE, EventSchema.ORGANIZER_ID to uid))
        repository.signOut().getOrThrow()

        assertEquals("the write is still queued", setOf(uid), localData.unsyncedAccounts())

        // Back as the same account, online: Firestore sends the write it kept for them.
        auth.signInForFirestore {
          auth.signInWithCredential(EmailAuthProvider.getCredential(email, PASSWORD)).await()
        }
        firestore.enableNetwork().await()
        step("sync") {
          while (!FirestoreEmulatorAdmin.documentExists(event.path)) delay(POLL_MILLIS)
        }
        assertEquals("only a sign-out forgets it", setOf(uid), localData.unsyncedAccounts())

        repository.signOut().getOrThrow()
        step("forget the mark") {
          while (localData.unsyncedAccounts().isNotEmpty()) delay(POLL_MILLIS)
        }
      }

  private companion object {
    const val PASSWORD = "test-password-123"
    const val TITLE = "Session writes event"
    const val POLL_MILLIS = 100L
  }
}
