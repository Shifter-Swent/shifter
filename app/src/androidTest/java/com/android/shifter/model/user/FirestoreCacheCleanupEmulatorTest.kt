// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.firestore
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.firebase.step
import com.swent.shifter.model.user.UserRepositoryFirestore.Companion.LOCATION_SHARING_ENABLED
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs [FirestoreCacheCleanup] on a real Firestore cache, against the emulators: it terminates its
 * instance and clears that instance's files, so each test runs on a Firebase app of its own and
 * never on the instance the other tests share.
 */
@RunWith(AndroidJUnit4::class)
class FirestoreCacheCleanupEmulatorTest {

  /** Every instance the app gave, each pointed at the emulator once, as the app's own would be. */
  private val instances = mutableListOf<FirebaseFirestore>()
  private val localData = TestAccountLocalData()
  private val cleanup = mutableListOf<String>()
  private lateinit var uid: String

  @Before
  fun signIn() = emulatorTest {
    val db = firestore()
    uid = auth.signInForFirestore { auth.signInAnonymously().await() }.user!!.uid
    cleanup +=
        listOf(
            "$USERS_COLLECTION/$uid",
            "$PUBLIC_PROFILES_COLLECTION/$uid",
            "$DELETION_REQUESTS_COLLECTION/$uid",
        )
    step("create profile") {
      UserRepositoryFirestore(db).getOrCreateUser(uid, "Ada", "ada@example.com", TERMS)
    }
  }

  @After
  fun tearDown() = emulatorTest {
    try {
      step("cleanup") { cleanup.forEach { FirestoreEmulatorAdmin.deleteDocument(it) } }
    } finally {
      auth.signOut()
      // The next test gets a new instance, which it points at the emulator again.
      instances.forEach { it.terminate().await() }
    }
  }

  @Test
  fun run_afterADeletion_clearsTheCacheAndKeepsItsTombstones() = emulatorTest {
    val first = firestore()
    step("delete the account") { UserRepositoryFirestore(first).deleteAccountData(uid) }
    localData.startDeletion(uid)
    localData.finishDeletion(uid)

    val used = step("clean the cache") { FirestoreCacheCleanup(localData).run { firestore() } }

    assertNotSame("a terminated instance is never handed out", first, used)
    assertTrue("the tombstone is kept on the phone", uid in localData.knownDeleted())
    assertTrue("nothing is owed any more", localData.cachesToClear().isEmpty())
    val repository = UserRepositoryFirestore(used)
    assertTrue(step("read the cache") { repository.cachedDeletionTombstones() }.isEmpty())
    // The new instance works: the server still has the tombstone, which a read brings back.
    assertEquals(
        PublicProfile(uid, DELETED_NAME, deleted = true),
        step("read from the server") { repository.getPublicProfile(uid) },
    )
  }

  @Test
  fun run_whileAWriteIsPending_keepsItAndTheCleanupOwed() = emulatorTest {
    val first = firestore()
    localData.startDeletion(OTHER)
    localData.finishDeletion(OTHER)
    val profile = first.collection(USERS_COLLECTION).document(uid)
    first.disableNetwork().await()
    try {
      // Queued only: offline, the backend never confirms it.
      profile.update(LOCATION_SHARING_ENABLED, true)

      val used =
          step("clean the cache") {
            FirestoreCacheCleanup(localData, timeoutMillis = OFFLINE_WAIT_MILLIS).run {
              firestore()
            }
          }

      assertSame("the instance is still the one in use", first, used)
      assertEquals(setOf(OTHER), localData.cachesToClear())
    } finally {
      first.enableNetwork().await()
    }
    // Sent once back online: the cleanup lost nothing of it.
    step("send the write") { first.waitForPendingWrites().await() }
    val sent = step("read from the server") { profile.get(Source.SERVER).await() }
    assertEquals(true, sent.getBoolean(LOCATION_SHARING_ENABLED))
  }

  @Test
  fun run_atALaunch_clearsTheCacheThePreviousSessionLeft() = emulatorTest {
    val previous = firestore()
    step("delete the account") { UserRepositoryFirestore(previous).deleteAccountData(uid) }
    localData.startDeletion(uid)
    localData.finishDeletion(uid)
    auth.signOut()
    // The process ends: the cache stays on the phone, and the next launch starts a new instance
    // over it, nobody signed in.
    step("end the session") { previous.terminate().await() }

    val launch = firestore()
    val used = step("clean the cache") { FirestoreCacheCleanup(localData).run { firestore() } }

    assertNotSame("the instance of the launch was cleared, so it is not used", launch, used)
    assertTrue("the tombstone is kept on the phone", uid in localData.knownDeleted())
    assertTrue("nothing is owed any more", localData.cachesToClear().isEmpty())
    assertTrue(
        step("read the cache") { UserRepositoryFirestore(used).cachedDeletionTombstones() }
            .isEmpty()
    )
  }

  @Test
  fun run_withAWriteOfAnAccountSignedOutUnmarked_keepsIt() = emulatorTest {
    val first = firestore()
    val writer = auth.currentUser!!
    localData.startDeletion(OTHER)
    localData.finishDeletion(OTHER)
    val profile = first.collection(USERS_COLLECTION).document(uid)
    step("go offline") { first.disableNetwork().await() }
    // Queued only, then left behind by a sign-out no unsynced mark recorded, as one the SDK makes
    // itself would be: the cleanup has nothing but the cache itself to tell it is there.
    profile.update(LOCATION_SHARING_ENABLED, true)
    auth.signOut()
    auth.signInForFirestore { auth.signInAnonymously().await() }

    val used = step("clean the cache") { FirestoreCacheCleanup(localData).run { firestore() } }

    assertTrue("no unsynced mark held it back", localData.unsyncedAccounts().isEmpty())
    assertEquals("still owed", setOf(OTHER), localData.cachesToClear())
    // The write is still queued in the new instance's cache: it is sent once its account is back.
    auth.signInForFirestore { auth.updateCurrentUser(writer).await() }
    step("send the write") { used.waitForPendingWrites().await() }
    val sent =
        step("read from the server") {
          used.collection(USERS_COLLECTION).document(uid).get(Source.SERVER).await()
        }
    assertEquals(true, sent.getBoolean(LOCATION_SHARING_ENABLED))
  }

  /** The app's current instance, pointed at the emulator the first time it is given. */
  private fun firestore(): FirebaseFirestore {
    val db = Firebase.firestore(app)
    if (instances.none { it === db }) {
      db.useEmulator(FirestoreEmulator.HOST, FirestoreEmulator.PORT)
      instances += db
    }
    return db
  }

  private companion object {
    /**
     * A Firebase app of their own, so terminating its instance and clearing its files never touch
     * the instance and the cache the other tests share. It lives as long as the process, as a
     * deleted app cannot be built again under the same options.
     */
    val app: FirebaseApp by lazy {
      FirebaseApp.initializeApp(
          ApplicationProvider.getApplicationContext<Context>(),
          FirebaseApp.getInstance().options,
          "cache-cleanup",
      )
    }

    /** That app's Auth, pointed at the emulator once, as `useEmulator` allows. */
    val auth: FirebaseAuth by lazy {
      Firebase.auth(app).apply { useEmulator(FirestoreEmulator.HOST, FirestoreEmulator.AUTH_PORT) }
    }

    const val TERMS = "2026-11"
    const val OTHER = "deleted-elsewhere"

    /** How long the cleanup waits for a write the emulator never confirms offline. */
    const val OFFLINE_WAIT_MILLIS = 1_000L
  }
}
