// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.block

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.WriteBatch
import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.WriteKind
import com.swent.shifter.model.user.USERS_COLLECTION
import io.mockk.MockKMatcherScope
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * What [FirestoreBlockRepository] does on mocks: the collector it turns away before reading
 * anything, and the failures Firestore reports, which the emulator cannot produce on demand: the
 * listener errors it translates and the refused writes it reports. The rest, with the real SDK and
 * rules, is checked on the emulator by `FirestoreBlockRepositoryTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FirestoreBlockRepositoryUnitTest {

  private val db = mockk<FirebaseFirestore>()
  private val auth = mockk<FirebaseAuth>()
  private val blocks = mockk<CollectionReference>()
  private val block = mockk<DocumentReference>()
  private val refusedWrites = RefusedWrites()
  private val repository = FirestoreBlockRepository(db, auth, refusedWrites)

  @Before
  fun setUp() {
    val users = mockk<CollectionReference>()
    val user = mockk<DocumentReference>()
    every { db.collection(USERS_COLLECTION) } returns users
    every { users.document(UID) } returns user
    every { user.collection(BlockSchema.COLLECTION) } returns blocks
    every { blocks.document(BLOCKED_ID) } returns block
    // What deleteAll sends before reading the server.
    every { blocks.firestore } returns db
    every { db.waitForPendingWrites() } returns Tasks.forResult(null)
    signIn(UID)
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
  fun block_refused_reportsIt() = runTest {
    val write = pending { block.set(any()) }

    repository.block(UID, BLOCKED_ID)
    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)
    write.setException(FirebaseFirestoreException("denied", Code.PERMISSION_DENIED))

    assertEquals(listOf(RefusedWrite(WriteKind.USER_BLOCKED)), refusedWrites.refused.value)
  }

  @Test
  fun block_confirmed_reportsNothing() = runTest {
    val write = pending { block.set(any()) }

    repository.block(UID, BLOCKED_ID)
    write.setResult(null)

    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)
  }

  @Test
  fun unblock_refused_reportsIt() = runTest {
    val write = pending { block.delete() }

    repository.unblock(UID, BLOCKED_ID)
    write.setException(FirebaseFirestoreException("denied", Code.PERMISSION_DENIED))

    assertEquals(listOf(RefusedWrite(WriteKind.USER_UNBLOCKED)), refusedWrites.refused.value)
  }

  @Test
  fun deleteAll_inBatchesOfAtMost500_throwsWhenTheServerRefusesOne() = runTest {
    val batches = mutableListOf<WriteBatch>()
    val document = mockk<DocumentSnapshot>().also { every { it.reference } returns block }
    val stored = List(BATCH_LIMIT + 1) { document }
    every { blocks.get(Source.SERVER) } returns
        Tasks.forResult(mockk<QuerySnapshot>().also { every { it.documents } returns stored })
    // The first batch commits, the second is refused, so both the chunking and the refusal show.
    every { db.batch() } answers
        {
          mockk<WriteBatch>(relaxed = true).also { batch ->
            every { batch.commit() } returns
                if (batches.isEmpty()) Tasks.forResult(null)
                else Tasks.forException(FirebaseFirestoreException("no", Code.PERMISSION_DENIED))
            batches += batch
          }
        }

    val thrown = runCatching { repository.deleteAll(UID) }.exceptionOrNull()

    assertEquals(2, batches.size)
    // The queue is settled before the read, or an unconfirmed delete would hide a block from it.
    verifyOrder {
      db.waitForPendingWrites()
      blocks.get(Source.SERVER)
    }
    verify(exactly = BATCH_LIMIT) { batches[0].delete(block) }
    // Unlike unblock, which reports a refusal later: a deletion leaving blocks behind must fail.
    assertTrue("Got $thrown", thrown is BlockRepositoryException.NotAllowed)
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

  /** Makes [write] return a task still waiting for the server, which the test completes. */
  private fun pending(write: MockKMatcherScope.() -> Task<Void>): TaskCompletionSource<Void> {
    val source = TaskCompletionSource<Void>()
    every(write) returns source.task
    return source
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
    /** What one Firestore batch may write, as the repository chunks by. */
    const val BATCH_LIMIT = 500
    const val UID = "user-1"
    const val BLOCKED_ID = "user-2"
  }
}
