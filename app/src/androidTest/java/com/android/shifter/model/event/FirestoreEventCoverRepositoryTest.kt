// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.firestore.Blob
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signInForFirestore
import java.util.UUID
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [FirestoreEventCoverRepository] and the rules of `events/{eventId}/cover/image` (#1011), with the
 * sweep of the covers left without their event and its collection-group rule (#923), against the
 * Firestore emulator. The rules are also checked with raw writes, for what the repository never
 * sends. Every denial has an allowed counterpart, so a test cannot pass because its setup is
 * broken.
 */
@RunWith(AndroidJUnit4::class)
class FirestoreEventCoverRepositoryTest {

  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val repository = FirestoreEventCoverRepository(db, auth)
  private val paths = mutableSetOf<String>()
  private lateinit var organizer: Account
  private lateinit var stranger: Account

  /** An event that does not exist yet, as when its cover is uploaded before it is created. */
  private lateinit var newEventId: String

  @Before
  fun setUp() = emulatorTest {
    organizer = account()
    stranger = account()
    newEventId = eventId()
  }

  @After
  fun cleanUp() = emulatorTest {
    try {
      FirestoreEmulatorAdmin.deleteDocuments(paths.toList())
    } finally {
      auth.signOut()
    }
  }

  @Test
  fun upload_beforeTheEventExists_isReadBackAsTheSameBytes() = emulatorTest {
    signIn(organizer)

    repository.upload(newEventId, JPEG)

    assertArrayEquals(JPEG, repository.getCover(newEventId))
  }

  @Test
  fun upload_again_replacesTheCover() = emulatorTest {
    signIn(organizer)
    repository.upload(newEventId, JPEG)

    repository.upload(newEventId, OTHER_JPEG)

    assertArrayEquals(OTHER_JPEG, repository.getCover(newEventId))
  }

  @Test
  fun upload_ofTheOrganizerOfAnExistingEvent_isAllowed() = emulatorTest {
    val eventId = existingEvent(organizer)
    signIn(organizer)

    repository.upload(eventId, JPEG)

    assertArrayEquals(JPEG, repository.getCover(eventId))
  }

  @Test
  fun upload_forSomeoneElsesEvent_isDenied() = emulatorTest {
    val eventId = existingEvent(organizer)
    signIn(stranger)

    assertDenied { repository.upload(eventId, JPEG) }
  }

  @Test
  fun upload_overSomeoneElsesCover_isDenied() = emulatorTest {
    signIn(organizer)
    repository.upload(newEventId, JPEG)
    signIn(stranger)

    assertDenied { repository.upload(newEventId, OTHER_JPEG) }
    signIn(organizer)
    assertArrayEquals(JPEG, repository.getCover(newEventId))
  }

  @Test
  fun upload_forAnEventBeingDeleted_isDenied() = emulatorTest {
    val eventId = existingEvent(organizer, deleting = true)
    signIn(organizer)

    assertDenied { repository.upload(eventId, JPEG) }
  }

  @Test
  fun upload_byAUserBeingDeleted_isDenied() = emulatorTest {
    paths += "publicProfiles/${organizer.uid}"
    FirestoreEmulatorAdmin.writeDocument(
        "publicProfiles/${organizer.uid}",
        mapOf("displayName" to "Deleted user", "deleted" to true),
    )
    signIn(organizer)

    assertDenied { repository.upload(newEventId, JPEG) }
  }

  @Test
  fun getCover_bySomeoneElseSignedIn_isAllowed() = emulatorTest {
    signIn(organizer)
    repository.upload(newEventId, JPEG)
    signIn(stranger)

    assertArrayEquals(JPEG, repository.getCover(newEventId))
  }

  @Test
  fun getCover_byNobodySignedIn_isDenied() = emulatorTest {
    signIn(organizer)
    repository.upload(newEventId, JPEG)
    auth.signOut()

    assertDenied { repository.getCover(newEventId) }
  }

  @Test
  fun getCover_ofAnEventWithoutOne_isNull() = emulatorTest {
    signIn(organizer)

    assertNull(repository.getCover(newEventId))
  }

  @Test
  fun getCover_offlineAfterARead_isReadFromTheCache() = emulatorTest {
    signIn(organizer)
    repository.upload(newEventId, JPEG)
    signIn(stranger)
    assertArrayEquals(JPEG, repository.getCover(newEventId))

    db.disableNetwork().await()
    val offline =
        try {
          repository.getCover(newEventId)
        } finally {
          db.enableNetwork().await()
        }

    assertArrayEquals(JPEG, offline)
  }

  @Test
  fun delete_removesTheCoverAndSucceedsAgain() = emulatorTest {
    signIn(organizer)
    repository.upload(newEventId, JPEG)

    repository.delete(newEventId)
    repository.delete(newEventId)

    assertNull(repository.getCover(newEventId))
  }

  @Test
  fun delete_bySomeoneElse_isDenied() = emulatorTest {
    signIn(organizer)
    repository.upload(newEventId, JPEG)
    signIn(stranger)

    assertDenied { repository.delete(newEventId) }
  }

  @Test
  fun delete_whileTheEventIsBeingDeleted_isAllowed() = emulatorTest {
    val eventId = existingEvent(organizer)
    signIn(organizer)
    repository.upload(eventId, JPEG)
    FirestoreEmulatorAdmin.writeDocument(
        "events/$eventId",
        mapOf("organizerId" to organizer.uid, "deleting" to true),
    )

    repository.delete(eventId)

    assertNull(repository.getCover(eventId))
  }

  @Test
  fun deleteOrphans_deletesOnlyTheUsersCoversWithoutAnEvent() = emulatorTest {
    val eventId = existingEvent(organizer)
    signIn(organizer)
    repository.upload(newEventId, JPEG)
    repository.upload(eventId, JPEG)
    signIn(stranger)
    val strangersEventId = eventId()
    repository.upload(strangersEventId, OTHER_JPEG)
    signIn(organizer)

    repository.deleteOrphans(organizer.uid)
    // Stopped halfway or done already, a second call finds nothing left and fails nothing.
    repository.deleteOrphans(organizer.uid)

    assertNull(repository.getCover(newEventId))
    assertArrayEquals(JPEG, repository.getCover(eventId))
    assertArrayEquals(OTHER_JPEG, repository.getCover(strangersEventId))
  }

  /**
   * More covers than a page of the sweep, which reads them by path: the first page ends on an
   * orphan it deletes, so the second starts after a cover that no longer exists.
   */
  @Test
  fun deleteOrphans_overTwoPages_deletesEveryOrphan() = emulatorTest {
    val prefix = "event-${UUID.randomUUID()}"
    val kept = existingEvent(organizer, id = "$prefix-00")
    val orphans = (1 until COVERS_OVER_A_PAGE).map { eventId(id = "$prefix-%02d".format(it)) }
    signIn(organizer)
    repository.upload(kept, JPEG)
    orphans.forEach { repository.upload(it, JPEG) }

    repository.deleteOrphans(organizer.uid)

    orphans.forEach { assertNull(repository.getCover(it)) }
    assertArrayEquals(JPEG, repository.getCover(kept))
  }

  /** What the account deletion runs into: the sweep comes after the tombstone commit. */
  @Test
  fun deleteOrphans_byAUserBeingDeleted_isAllowed() = emulatorTest {
    signIn(organizer)
    repository.upload(newEventId, JPEG)
    paths += "publicProfiles/${organizer.uid}"
    FirestoreEmulatorAdmin.writeDocument(
        "publicProfiles/${organizer.uid}",
        mapOf("displayName" to "Deleted user", "deleted" to true),
    )

    repository.deleteOrphans(organizer.uid)

    assertNull(repository.getCover(newEventId))
  }

  @Test
  fun deleteOrphans_ofSomeoneElse_isDenied() = emulatorTest {
    signIn(stranger)
    repository.upload(newEventId, JPEG)
    signIn(organizer)

    assertDenied { repository.deleteOrphans(stranger.uid) }
    assertArrayEquals(JPEG, repository.getCover(newEventId))
  }

  @Test
  fun list_ofTheUsersOwnCovers_isAllowed() = emulatorTest {
    signIn(organizer)
    repository.upload(newEventId, JPEG)

    val found = coversOf(organizer.uid).get(Source.SERVER).await()

    assertEquals(
        listOf("events/$newEventId/cover/image"),
        found.documents.map { it.reference.path },
    )
  }

  @Test
  fun list_ofSomeoneElsesCovers_isDenied() = emulatorTest {
    signIn(stranger)
    repository.upload(newEventId, JPEG)
    signIn(organizer)

    assertDenied { coversOf(stranger.uid).get(Source.SERVER).await() }
    assertDenied { db.collectionGroup("cover").get(Source.SERVER).await() }
  }

  @Test
  fun write_overTheLargestCover_isDenied() = emulatorTest {
    signIn(organizer)

    assertDenied { cover(newEventId).set(fields(ByteArray(700_001))).await() }
    assertDenied { cover(newEventId).set(fields(ByteArray(0))).await() }
    cover(newEventId).set(fields(ByteArray(700_000))).await()
  }

  @Test
  fun write_withAnotherField_isDenied() = emulatorTest {
    signIn(organizer)

    assertDenied { cover(newEventId).set(fields(JPEG) + ("caption" to "Lake")).await() }
    cover(newEventId).set(fields(JPEG)).await()
  }

  @Test
  fun write_ofAJpegThatIsNotBytes_isDenied() = emulatorTest {
    signIn(organizer)

    assertDenied { cover(newEventId).set(fields(JPEG) + ("jpeg" to "base64")).await() }
  }

  @Test
  fun write_inSomeoneElsesName_isDenied() = emulatorTest {
    signIn(organizer)

    assertDenied { cover(newEventId).set(fields(JPEG) + ("organizerId" to stranger.uid)).await() }
  }

  @Test
  fun write_ofAnotherDocumentThanImage_isDenied() = emulatorTest {
    signIn(organizer)

    assertDenied { coverCollection(newEventId).document("thumbnail").set(fields(JPEG)).await() }
  }

  /** The body the repository writes, by [organizer], for a raw write of [jpeg]. */
  private fun fields(jpeg: ByteArray): Map<String, Any> =
      mapOf(
          "jpeg" to Blob.fromBytes(jpeg),
          "organizerId" to organizer.uid,
          "updatedAt" to FieldValue.serverTimestamp(),
      )

  private fun coverCollection(eventId: String) =
      db.collection("events").document(eventId).collection("cover")

  private fun cover(eventId: String): DocumentReference = coverCollection(eventId).document("image")

  /** The collection-group query of the covers [uid] uploaded, as the sweep makes it. */
  private fun coversOf(uid: String) = db.collectionGroup("cover").whereEqualTo("organizerId", uid)

  /** A fresh event id, or [id], whose cover is deleted after the test. */
  private fun eventId(id: String = "event-${UUID.randomUUID()}"): String = id.also {
    paths += "events/$it/cover/image"
  }

  /** An event of [owner] written through the admin API, deleted after the test. */
  private suspend fun existingEvent(
      owner: Account,
      deleting: Boolean = false,
      id: String = "event-${UUID.randomUUID()}",
  ): String {
    eventId(id)
    paths += "events/$id"
    FirestoreEmulatorAdmin.createDocument(
        "events/$id",
        mapOf("organizerId" to owner.uid, "deleting" to deleting),
    )
    return id
  }

  private suspend fun account(): Account {
    val email = "event-cover-${UUID.randomUUID()}@example.test"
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

  /** Asserts that [block] is refused by the rules, through the repository or a raw write. */
  private suspend fun assertDenied(block: suspend () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()
    val denied =
        failure is EventCoverRepositoryException.PermissionDenied ||
            (failure as? FirebaseFirestoreException)?.code == Code.PERMISSION_DENIED
    assertTrue("Expected permission denial, got $failure", denied)
  }

  private data class Account(val uid: String, val credential: AuthCredential)

  private companion object {
    val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)
    val OTHER_JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 4, 5, 6)

    /** One cover more than a page of the sweep (`SWEEP_PAGE_SIZE`, 10), so it reads two. */
    const val COVERS_OVER_A_PAGE = 11
  }
}
