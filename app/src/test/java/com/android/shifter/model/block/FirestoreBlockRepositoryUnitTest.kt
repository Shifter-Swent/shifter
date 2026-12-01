// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.block

import android.util.Log
import com.google.android.gms.tasks.OnFailureListener
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.QuerySnapshot
import com.swent.shifter.model.user.USERS_COLLECTION
import io.mockk.CapturingSlot
import io.mockk.MockKMatcherScope
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * What [FirestoreBlockRepository] does on mocks: the collector it turns away before reading
 * anything, and the failures Firestore reports, which the emulator cannot produce on demand: the
 * listener errors it translates and the refused writes it logs. The rest, with the real SDK and
 * rules, is checked on the emulator by `FirestoreBlockRepositoryTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FirestoreBlockRepositoryUnitTest {

  private val db = mockk<FirebaseFirestore>()
  private val auth = mockk<FirebaseAuth>()
  private val blocks = mockk<CollectionReference>()
  private val block = mockk<DocumentReference>()
  private val repository = FirestoreBlockRepository(db, auth)

  @Before
  fun setUp() {
    val users = mockk<CollectionReference>()
    val user = mockk<DocumentReference>()
    every { db.collection(USERS_COLLECTION) } returns users
    every { users.document(UID) } returns user
    every { user.collection(BlockSchema.COLLECTION) } returns blocks
    every { blocks.document(BLOCKED_ID) } returns block
    signIn(UID)
    mockkStatic(Log::class)
    every { Log.w(any(), any<String>(), any()) } returns 0
  }

  @After
  fun tearDown() {
    unmockkStatic(Log::class)
  }

  @Test
  fun blocked_whenTheCollectorIsNotTheUser_endsNotAllowedWithoutReading() = runTest {
    // Someone else, then nobody signed in.
    for (signedIn in listOf(BLOCKED_ID, null)) {
      signIn(signedIn)

      val thrown = runCatching { repository.blocked(UID).first() }.exceptionOrNull()

      assertTrue("$signedIn gave $thrown", thrown is BlockRepositoryException.NotAllowed)
    }
    verify(exactly = 0) { blocks.addSnapshotListener(any<EventListener<QuerySnapshot>>()) }
  }

  @Test
  fun blocked_whenTheListenerFails_endsWithTheTranslatedError() = runTest {
    val expected =
        mapOf(
            Code.PERMISSION_DENIED to BlockRepositoryException.NotAllowed::class,
            Code.UNAUTHENTICATED to BlockRepositoryException.NotAllowed::class,
            Code.UNAVAILABLE to BlockRepositoryException.Unavailable::class,
            Code.DEADLINE_EXCEEDED to BlockRepositoryException.Unavailable::class,
            Code.INTERNAL to BlockRepositoryException.Unknown::class,
        )
    for ((code, type) in expected) {
      val listener = captureListener()

      val thrown =
          failureOf(repository.blocked(UID)) {
            listener.captured.onEvent(null, FirebaseFirestoreException("error", code))
          }

      assertTrue("$code gave $thrown", type.isInstance(thrown))
    }
  }

  @Test
  fun block_whenTheServerRefusesIt_logsItWithoutThrowing() = runTest {
    val onFailure = refusable { block.set(any()) }

    repository.block(UID, BLOCKED_ID)
    onFailure.captured.onFailure(FirebaseFirestoreException("denied", Code.PERMISSION_DENIED))

    verify { Log.w(any(), match<String> { "refused a block" in it }, any()) }
  }

  @Test
  fun unblock_whenTheServerRefusesIt_logsItWithoutThrowing() = runTest {
    val onFailure = refusable { block.delete() }

    repository.unblock(UID, BLOCKED_ID)
    onFailure.captured.onFailure(FirebaseFirestoreException("denied", Code.PERMISSION_DENIED))

    verify { Log.w(any(), match<String> { "refused an unblock" in it }, any()) }
  }

  /** Makes [uid] the signed-in user, or signs out when it is null. */
  private fun signIn(uid: String?) {
    val user = uid?.let { id -> mockk<FirebaseUser>().also { every { it.uid } returns id } }
    every { auth.currentUser } returns user
  }

  private fun captureListener() =
      slot<EventListener<QuerySnapshot>>().also {
        every { blocks.addSnapshotListener(capture(it)) } returns
            mockk<ListenerRegistration>(relaxed = true)
      }

  /** Makes [write] return a task whose failure listener is kept, so the test can refuse it. */
  private fun refusable(
      write: MockKMatcherScope.() -> Task<Void>
  ): CapturingSlot<OnFailureListener> {
    val task = mockk<Task<Void>>()
    val onFailure = slot<OnFailureListener>()
    every(write) returns task
    every { task.addOnFailureListener(capture(onFailure)) } returns task
    return onFailure
  }

  /** What [flow] fails with once [event] is delivered. */
  private fun TestScope.failureOf(flow: Flow<*>, event: () -> Unit): Throwable? {
    var thrown: Throwable? = null
    backgroundScope.launch {
      try {
        flow.collect {}
      } catch (e: Throwable) {
        thrown = e
      }
    }
    runCurrent()
    event()
    runCurrent()
    return thrown
  }

  private companion object {
    const val UID = "user-1"
    const val BLOCKED_ID = "user-2"
  }
}
