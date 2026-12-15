// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.authentication

import android.os.Looper
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestore
import com.swent.shifter.model.user.FakeAccountLocalData
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** An account is forgotten only once Firestore has sent all of its writes, and never too early. */
@RunWith(RobolectricTestRunner::class)
class FirestoreSessionWritesTest {

  private val firestore = mockk<FirebaseFirestore>()
  private val localData = FakeAccountLocalData()
  private val sessionWrites = FirestoreSessionWrites(firestore, localData)

  @Test
  fun beforeSignOut_withNothingPending_forgetsTheAccount() {
    every { firestore.waitForPendingWrites() } returns Tasks.forResult(null)

    sessionWrites.beforeSignOut(UID)
    idleMainLooper()

    assertTrue(localData.unsyncedAccounts().isEmpty())
  }

  @Test
  fun beforeSignOut_whileWritesArePending_keepsTheAccount() {
    every { firestore.waitForPendingWrites() } returns TaskCompletionSource<Void>().task

    sessionWrites.beforeSignOut(UID)
    idleMainLooper()

    assertEquals(setOf(UID), localData.unsyncedAccounts())
  }

  @Test
  fun beforeSignOut_whenTheSessionChangesBeforeTheWritesAreSent_keepsTheAccount() {
    // What Firestore does to the wait once the user changes with writes still queued.
    every { firestore.waitForPendingWrites() } returns
        Tasks.forException(IllegalStateException("cancelled due to User change"))

    sessionWrites.beforeSignOut(UID)
    idleMainLooper()

    assertEquals(setOf(UID), localData.unsyncedAccounts())
  }

  @Test
  fun beforeSignOut_whenTheWaitCannotStart_keepsTheAccountAndLetsTheSignOutGoOn() {
    // What Firestore throws once its client is terminated.
    every { firestore.waitForPendingWrites() } throws
        IllegalStateException("The client has already been terminated")

    sessionWrites.beforeSignOut(UID)
    idleMainLooper()

    assertEquals(setOf(UID), localData.unsyncedAccounts())
  }

  @Test
  fun beforeSignOut_whenThePhoneRefusesTheMark_throwsAndWaitsForNothing() {
    localData.marksUnsynced = false

    assertThrows(IllegalStateException::class.java) { sessionWrites.beforeSignOut(UID) }

    verify(exactly = 0) { firestore.waitForPendingWrites() }
  }

  @Test
  fun beforeSignOut_confirmedLateForAnEarlierSignOut_keepsTheLaterOne() {
    val earlier = TaskCompletionSource<Void>()
    every { firestore.waitForPendingWrites() } returns
        earlier.task andThen
        TaskCompletionSource<Void>().task
    sessionWrites.beforeSignOut(UID)
    sessionWrites.beforeSignOut(UID)

    earlier.setResult(null)
    idleMainLooper()

    assertEquals("the later sign-out is still owed", setOf(UID), localData.unsyncedAccounts())
  }

  @Test
  fun beforeSignOut_whenThePhoneCannotForgetTheMark_keepsTheAccount() {
    localData.forgetsUnsynced = false
    every { firestore.waitForPendingWrites() } returns Tasks.forResult(null)

    sessionWrites.beforeSignOut(UID)
    idleMainLooper()

    assertEquals(setOf(UID), localData.unsyncedAccounts())
  }

  @Test
  fun beforeSignOut_ofOneAccount_neverForgetsAnother() {
    every { firestore.waitForPendingWrites() } returns
        TaskCompletionSource<Void>().task andThen
        Tasks.forResult(null)

    sessionWrites.beforeSignOut(OTHER)
    sessionWrites.beforeSignOut(UID)
    idleMainLooper()

    assertEquals(setOf(OTHER), localData.unsyncedAccounts())
  }

  /** Runs the task listeners, which Play services posts to the main thread. */
  private fun idleMainLooper() = shadowOf(Looper.getMainLooper()).idle()

  private companion object {
    const val UID = "uid-1"
    const val OTHER = "uid-2"
  }
}
