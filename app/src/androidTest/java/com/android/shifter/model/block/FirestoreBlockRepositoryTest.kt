// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.block

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signInForFirestore
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [FirestoreBlockRepository] against the Firestore emulator and the real rules: a user blocks and
 * unblocks people, online and offline, empties the list for an account deletion, and nobody else
 * reads their list. The blocks a test reads without making them are written with
 * [FirestoreEmulatorAdmin], each with its own time, so their order is known. What the rules let a
 * client store is checked by [BlockRulesTest].
 */
@RunWith(AndroidJUnit4::class)
class FirestoreBlockRepositoryTest {
  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val repository = FirestoreBlockRepository(db, auth)
  private val paths = mutableSetOf<String>()
  private lateinit var owner: Account
  private lateinit var other: Account

  @Before
  fun setUp() = emulatorTest {
    owner = account()
    other = account()
  }

  @After
  fun cleanUp() = emulatorTest {
    try {
      // A test may fail while offline, which would leave the next ones without a server.
      db.enableNetwork().await()
      paths.forEach { FirestoreEmulatorAdmin.deleteDocument(it) }
    } finally {
      auth.signOut()
    }
  }

  @Test
  fun blocked_emitsThePeopleIBlocked_mostRecentFirst() = emulatorTest {
    val first = store(at = T0)
    val second = store(at = T0.plusSeconds(60))
    signIn(owner)

    assertEquals(
        listOf(BlockedUser(second, T0.plusSeconds(60)), BlockedUser(first, T0)),
        repository.blocked(owner.uid).first(),
    )
  }

  @Test
  fun blockThenUnblock_updatesTheListAndTheServer() = emulatorTest {
    val target = newTarget()
    signIn(owner)
    coroutineScope {
      val seen = Channel<List<String>>(Channel.UNLIMITED)
      val job = launch {
        repository.blocked(owner.uid).collect { seen.send(it.map { blocked -> blocked.userId }) }
      }
      seen.awaitList(emptyList())

      repository.block(owner.uid, target)
      seen.awaitList(listOf(target))
      db.waitForPendingWrites().await()
      assertTrue(FirestoreEmulatorAdmin.documentExists(pathOf(target)))

      repository.unblock(owner.uid, target)
      seen.awaitList(emptyList())
      db.waitForPendingWrites().await()
      assertFalse(FirestoreEmulatorAdmin.documentExists(pathOf(target)))

      job.cancel()
    }
  }

  @Test
  fun block_twice_keepsOneBlock() = emulatorTest {
    val target = newTarget()
    signIn(owner)

    repository.block(owner.uid, target)
    repository.block(owner.uid, target)
    db.waitForPendingWrites().await()

    assertEquals(listOf(target), repository.blocked(owner.uid).first().map { it.userId })
  }

  @Test
  fun unblock_ofSomeoneNotBlocked_changesNothing() = emulatorTest {
    val blocked = store(at = T0)
    signIn(owner)

    repository.unblock(owner.uid, newTarget())
    db.waitForPendingWrites().await()

    assertEquals(listOf(BlockedUser(blocked, T0)), repository.blocked(owner.uid).first())
  }

  @Test
  fun block_ofMyself_throwsAndRecordsNothing() = emulatorTest {
    signIn(owner)

    val thrown = runCatching { repository.block(owner.uid, owner.uid) }.exceptionOrNull()

    assertTrue("Got $thrown", thrown is IllegalArgumentException)
    assertEquals(emptyList<BlockedUser>(), repository.blocked(owner.uid).first())
  }

  @Test
  fun block_offline_isShownAtOnceAndReachesTheServerOnceOnline() = emulatorTest {
    val target = newTarget()
    signIn(owner)
    repository.blocked(owner.uid).first()
    db.disableNetwork().await()
    try {
      withTimeout(OFFLINE_TIMEOUT_MILLIS) { repository.block(owner.uid, target) }

      assertEquals(listOf(target), repository.blocked(owner.uid).first().map { it.userId })
      assertFalse(FirestoreEmulatorAdmin.documentExists(pathOf(target)))
    } finally {
      db.enableNetwork().await()
    }
    db.waitForPendingWrites().await()
    assertTrue(FirestoreEmulatorAdmin.documentExists(pathOf(target)))
  }

  @Test
  fun blockThenUnblock_offline_leavesNothingOnTheServer() = emulatorTest {
    val target = newTarget()
    signIn(owner)
    repository.blocked(owner.uid).first()
    db.disableNetwork().await()
    try {
      withTimeout(OFFLINE_TIMEOUT_MILLIS) {
        repository.block(owner.uid, target)
        // The Undo right after a block, before the phone is back online.
        repository.unblock(owner.uid, target)
      }

      assertEquals(emptyList<BlockedUser>(), repository.blocked(owner.uid).first())
    } finally {
      db.enableNetwork().await()
    }
    db.waitForPendingWrites().await()
    assertFalse(FirestoreEmulatorAdmin.documentExists(pathOf(target)))
  }

  @Test
  fun blocked_ofSomeoneElse_endsNotAllowed() = emulatorTest {
    store(at = T0)
    signIn(other)

    val thrown = runCatching { repository.blocked(owner.uid).first() }.exceptionOrNull()

    assertTrue("Got $thrown", thrown is BlockRepositoryException.NotAllowed)
  }

  @Test
  fun blocked_ofSomeoneElse_offline_endsNotAllowed() = emulatorTest {
    store(at = T0)
    signIn(owner)
    // Caches the owner's list on this device, which Firestore would emit offline to whoever asks.
    repository.blocked(owner.uid).first()
    signIn(other)
    db.disableNetwork().await()
    try {
      val thrown = runCatching { repository.blocked(owner.uid).first() }.exceptionOrNull()

      assertTrue("Got $thrown", thrown is BlockRepositoryException.NotAllowed)
    } finally {
      db.enableNetwork().await()
    }
  }

  @Test
  fun block_inSomeoneElsesList_doesNotThrowAndIsNotStored() = emulatorTest {
    val target = newTarget()
    signIn(other)

    // Recorded on the phone without asking the server, so it does not throw.
    repository.block(owner.uid, target)
    // Returns once the server has settled the write, here by refusing it.
    db.waitForPendingWrites().await()

    // The refusal itself is checked by BlockRulesTest.
    assertFalse(FirestoreEmulatorAdmin.documentExists(pathOf(target)))
  }

  @Test
  fun blocked_withAMalformedBlock_endsUnknown() = emulatorTest {
    // Without its time: the rules refuse it, so only a write outside the app could leave it.
    val id = newTarget()
    FirestoreEmulatorAdmin.createDocument(pathOf(id), mapOf("other" to "x"))
    signIn(owner)

    val thrown = runCatching { repository.blocked(owner.uid).first() }.exceptionOrNull()

    assertTrue("Got $thrown", thrown is BlockRepositoryException.Unknown)
  }

  @Test
  fun everyCall_withAnIdNoUserCanHave_failsUnknown() = emulatorTest {
    signIn(owner)

    // Firestore takes "a/b/c" as a valid deeper path: only the repository's own check refuses it.
    for (id in listOf("", "a/b", "a/b/c")) {
      val calls =
          listOf<suspend () -> Unit>(
              { repository.block(owner.uid, id) },
              { repository.unblock(owner.uid, id) },
              { repository.blocked(id).first() },
              { repository.deleteAll(id) },
          )
      for (call in calls) {
        val thrown = runCatching { call() }.exceptionOrNull()
        assertTrue("Got $thrown for '$id'", thrown is BlockRepositoryException.Unknown)
      }
    }
  }

  @Test
  fun deleteAll_emptiesTheListOnTheServer() = emulatorTest {
    val first = store(at = T0)
    val second = store(at = T0.plusSeconds(1))
    signIn(owner)

    repository.deleteAll(owner.uid)

    assertFalse(FirestoreEmulatorAdmin.documentExists(pathOf(first)))
    assertFalse(FirestoreEmulatorAdmin.documentExists(pathOf(second)))
  }

  @Test
  fun deleteAll_withAWriteQueuedOnThisDevice_leavesNothingBehind() = emulatorTest {
    val target = newTarget()
    signIn(owner)
    db.disableNetwork().await()
    try {
      withTimeout(OFFLINE_TIMEOUT_MILLIS) { repository.block(owner.uid, target) }
    } finally {
      db.enableNetwork().await()
    }

    // The one sweep that runs with a write still in flight: it settles the queue, then reads. The
    // block alone would be swept anyway, as Source.SERVER merges it in; a queued delete is what the
    // settling is for, which no rule here lets the backend refuse.
    repository.deleteAll(owner.uid)

    assertFalse(FirestoreEmulatorAdmin.documentExists(pathOf(target)))
  }

  @Test
  fun deleteAll_ofSomeoneElsesList_isNotAllowed() = emulatorTest {
    val id = store(at = T0)
    signIn(other)

    val thrown = runCatching { repository.deleteAll(owner.uid) }.exceptionOrNull()

    assertTrue("Got $thrown", thrown is BlockRepositoryException.NotAllowed)
    assertTrue(FirestoreEmulatorAdmin.documentExists(pathOf(id)))
  }

  /** Stores a block of a new uid by the owner, made at [at], and returns that uid. */
  private suspend fun store(at: Instant): String {
    val id = newTarget()
    FirestoreEmulatorAdmin.createDocument(pathOf(id), mapOf(BlockSchema.BLOCKED_AT to at))
    return id
  }

  /** A new uid for the owner to block, whose block is cleaned up after the test. */
  private fun newTarget(): String = "blocked-${UUID.randomUUID()}".also { paths += pathOf(it) }

  private fun pathOf(blockedId: String) = "users/${owner.uid}/${BlockSchema.COLLECTION}/$blockedId"

  /** Receives lists until [expected] comes, as the first ones may predate the last change. */
  private suspend fun Channel<List<String>>.awaitList(expected: List<String>) {
    withTimeout(LISTENER_TIMEOUT_MILLIS) {
      var last = receive()
      while (last != expected) last = receive()
    }
  }

  private suspend fun account(): Account {
    val email = "blocks-${UUID.randomUUID()}@example.test"
    val password = "test-password-123"
    val user =
        checkNotNull(
            auth
                .signInForFirestore { auth.createUserWithEmailAndPassword(email, password).await() }
                .user
        )
    return Account(user.uid, EmailAuthProvider.getCredential(email, password))
  }

  private suspend fun signIn(user: Account) {
    auth.signInForFirestore { auth.signInWithCredential(user.credential).await() }
  }

  private data class Account(val uid: String, val credential: AuthCredential)

  private companion object {
    val T0: Instant = Instant.parse("2026-11-29T09:00:00Z")
    const val LISTENER_TIMEOUT_MILLIS = 10_000L
    const val OFFLINE_TIMEOUT_MILLIS = 2_000L
  }
}
