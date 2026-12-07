// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.block

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signInForFirestore
import java.util.UUID
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The `firestore.rules` of `users/{uid}/blockedUsers/{blockedUid}`, written with the raw SDK so
 * they are checked on their own, whatever [FirestoreBlockRepository] writes.
 *
 * Every denial has an allowed counterpart with the same user, so a test cannot pass because its
 * setup is broken.
 */
@RunWith(AndroidJUnit4::class)
class BlockRulesTest {
  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val paths = mutableSetOf<String>()
  private lateinit var owner: Account
  private lateinit var blocked: Account
  private lateinit var outsider: Account

  @Before
  fun setUp() = emulatorTest {
    owner = account()
    blocked = account()
    outsider = account()
  }

  @After
  fun cleanUp() = emulatorTest {
    try {
      paths.forEach { FirestoreEmulatorAdmin.deleteDocument(it) }
    } finally {
      auth.signOut()
    }
  }

  @Test
  fun create_inMyOwnListWithTheServerTime_isStored() = emulatorTest {
    signIn(owner)

    blockOf(owner, blocked).set(newBlock()).await()

    val stored = blockOf(owner, blocked).get(Source.SERVER).await()
    assertTrue(stored.get(BlockSchema.BLOCKED_AT) is Timestamp)
  }

  @Test
  fun create_ofMyself_isDenied() = emulatorTest {
    signIn(owner)

    assertDenied { blockOf(owner, owner).set(newBlock()).await() }
    blockOf(owner, blocked).set(newBlock()).await()
  }

  @Test
  fun create_inSomeoneElsesList_isDenied() = emulatorTest {
    for (user in listOf(outsider, blocked)) {
      signIn(user)
      assertDenied { blockOf(owner, outsider).set(newBlock()).await() }
    }

    signIn(owner)
    blockOf(owner, outsider).set(newBlock()).await()
  }

  @Test
  fun create_withATimeOtherThanTheServers_isDenied() = emulatorTest {
    signIn(owner)

    assertDenied {
      blockOf(owner, blocked).set(mapOf(BlockSchema.BLOCKED_AT to Timestamp.now())).await()
    }
    blockOf(owner, blocked).set(newBlock()).await()
  }

  @Test
  fun create_withoutItsTime_isDenied() = emulatorTest {
    signIn(owner)

    assertDenied { blockOf(owner, blocked).set(emptyMap<String, Any>()).await() }
    blockOf(owner, blocked).set(newBlock()).await()
  }

  @Test
  fun create_withAFieldOutsideTheSchema_isDenied() = emulatorTest {
    signIn(owner)

    assertDenied { blockOf(owner, blocked).set(newBlock() + ("reason" to "spam")).await() }
    blockOf(owner, blocked).set(newBlock()).await()
  }

  @Test
  fun update_byTheOwner_renewsTheBlock() = emulatorTest {
    val ref = blockedByOwner()
    val before = blockedAtOf(ref)

    ref.set(newBlock()).await()

    val after = blockedAtOf(ref)
    assertTrue("$after is not after $before", after > before)
  }

  @Test
  fun read_byTheOwnerOnly() = emulatorTest {
    val ref = blockedByOwner()

    assertEquals(
        listOf(blocked.uid),
        blocksOf(owner).get(Source.SERVER).await().documents.map { it.id },
    )
    assertTrue(ref.get(Source.SERVER).await().exists())

    // Nobody but the owner reads the list: neither the person blocked nor anyone else.
    for (user in listOf(blocked, outsider)) {
      signIn(user)
      assertDenied { ref.get(Source.SERVER).await() }
      assertDenied { blocksOf(owner).get(Source.SERVER).await() }
    }
  }

  @Test
  fun delete_byTheOwnerOnly_evenWhenNotBlocked() = emulatorTest {
    val ref = blockedByOwner()

    for (user in listOf(blocked, outsider)) {
      signIn(user)
      assertDenied { ref.delete().await() }
    }

    signIn(owner)
    ref.delete().await()
    assertFalse(ref.get(Source.SERVER).await().exists())
    // Unblocking again is not an error, as a write queued offline may repeat it.
    ref.delete().await()
  }

  /** Signs in as the owner, who blocks [blocked], and returns that block. */
  private suspend fun blockedByOwner(): DocumentReference {
    signIn(owner)
    return blockOf(owner, blocked).also { it.set(newBlock()).await() }
  }

  /** When [ref] was blocked, as the server stored it. */
  private suspend fun blockedAtOf(ref: DocumentReference): Timestamp =
      checkNotNull(ref.get(Source.SERVER).await().getTimestamp(BlockSchema.BLOCKED_AT))

  private fun blocksOf(user: Account): CollectionReference =
      db.collection("users").document(user.uid).collection(BlockSchema.COLLECTION)

  private fun blockOf(user: Account, target: Account): DocumentReference =
      blocksOf(user).document(target.uid).also { paths += it.path }

  private fun newBlock(): Map<String, Any> =
      mapOf(BlockSchema.BLOCKED_AT to FieldValue.serverTimestamp())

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

  private suspend fun assertDenied(action: suspend () -> Unit) {
    val failure = runCatching { action() }.exceptionOrNull()
    assertTrue(
        "Expected permission denial, got $failure",
        failure is FirebaseFirestoreException &&
            failure.code == FirebaseFirestoreException.Code.PERMISSION_DENIED,
    )
  }

  private data class Account(val uid: String, val credential: AuthCredential)
}
