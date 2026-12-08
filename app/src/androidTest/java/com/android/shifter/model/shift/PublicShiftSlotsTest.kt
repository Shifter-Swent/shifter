// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.shift

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.model.firestore.toFirestoreTimestamp
import java.time.Instant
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
 * The public slots of the shifts, `events/{eventId}/publicShifts/{shiftId}` (#474): their
 * `firestore.rules`, and those of `shifts` that tie a shift to its slot, written with the raw SDK
 * so they are checked on their own. [FirestoreShiftRepositoryTest] covers the repository writing
 * and reading them.
 *
 * Every denial has an allowed counterpart, so a test cannot pass because its setup is broken. The
 * event runs from 09:00 to 23:00 UTC.
 */
@RunWith(AndroidJUnit4::class)
class PublicShiftSlotsTest {
  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val paths = mutableSetOf<String>()
  private lateinit var organizer: Account
  private lateinit var stranger: Account
  private lateinit var eventId: String

  @Before
  fun setUp() = emulatorTest {
    organizer = account()
    stranger = account()
    eventId = "event-${UUID.randomUUID()}"
    paths += "events/$eventId"
    FirestoreEmulatorAdmin.createDocument(
        "events/$eventId",
        mapOf(
            "organizerId" to organizer.uid,
            "startAt" to Instant.parse("2036-07-18T09:00:00Z"),
            "endAt" to Instant.parse("2036-07-18T23:00:00Z"),
        ),
    )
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
  fun shift_isOpenedOnlyWithItsSlot() = emulatorTest {
    signIn(organizer)

    assertDenied { shiftOf(TEN).set(newShift(TEN)).await() }
    assertDenied { openWith(TEN, slotFields(TEN) + ("endAt" to TEN.startAt.plusSeconds(10_800))) }

    openWith(TEN, slotFields(TEN))
    assertEquals(slotFields(TEN), publicSlotOf(TEN).get(Source.SERVER).await().data)
  }

  @Test
  fun slot_equalToItsShift_isWrittenByTheOrganizerOnly() = emulatorTest {
    shiftAsAdmin(TEN)
    signIn(stranger)
    assertDenied { publicSlotOf(TEN).set(slotFields(TEN)).await() }

    signIn(organizer)
    publicSlotOf(TEN).set(slotFields(TEN)).await()
  }

  @Test
  fun slot_thatDiffersFromItsShift_isDenied() = emulatorTest {
    shiftAsAdmin(TEN)
    signIn(organizer)

    assertDenied { publicSlotOf(TEN).set(slotFields(TWELVE)).await() }
    assertDenied {
      publicSlotOf(TEN).set(slotFields(TEN) + ("volunteerIds" to emptyList<String>())).await()
    }
    assertDenied { publicSlotOf(TEN).set(slotFields(TEN) - "endAt").await() }
    publicSlotOf(TEN).set(slotFields(TEN)).await()
  }

  @Test
  fun slot_withoutItsShift_isDenied() = emulatorTest {
    signIn(organizer)

    assertDenied { publicSlotOf(TEN).set(slotFields(TEN)).await() }
  }

  @Test
  fun slot_isReadByAnySignedInUser() = emulatorTest {
    shiftAsAdmin(TEN)
    slotAsAdmin(TEN)
    signIn(stranger)

    assertEquals(slotFields(TEN), publicSlotOf(TEN).get(Source.SERVER).await().data)
    assertEquals(1, slots().get(Source.SERVER).await().size())
  }

  @Test
  fun shift_isClosedOnlyWithItsSlot() = emulatorTest {
    signIn(organizer)
    openWith(TEN, slotFields(TEN))

    assertDenied { shiftOf(TEN).delete().await() }
    assertDenied { publicSlotOf(TEN).delete().await() }
    db.batch().delete(shiftOf(TEN)).delete(publicSlotOf(TEN)).commit().await()

    assertFalse(FirestoreEmulatorAdmin.documentExists(shiftOf(TEN).path))
    assertFalse(FirestoreEmulatorAdmin.documentExists(publicSlotOf(TEN).path))
  }

  @Test
  fun shift_volunteersChose_staysOpenWithItsSlot() = emulatorTest {
    shiftAsAdmin(TEN, volunteerIds = listOf("volunteer-1"))
    slotAsAdmin(TEN)
    signIn(organizer)

    assertDenied { db.batch().delete(shiftOf(TEN)).delete(publicSlotOf(TEN)).commit().await() }

    assertTrue(FirestoreEmulatorAdmin.documentExists(publicSlotOf(TEN).path))
  }

  @Test
  fun slot_leftWithoutItsShift_isDeletedByTheOrganizerOnly() = emulatorTest {
    slotAsAdmin(TEN)
    signIn(stranger)
    assertDenied { publicSlotOf(TEN).delete().await() }

    signIn(organizer)
    publicSlotOf(TEN).delete().await()

    assertFalse(FirestoreEmulatorAdmin.documentExists(publicSlotOf(TEN).path))
  }

  @Test
  fun slot_whileTheEventIsBeingDeleted_isNotWritten() = emulatorTest {
    shiftAsAdmin(TEN)
    signIn(organizer)
    db.document("events/$eventId").update("deleting", true).await()

    assertDenied { publicSlotOf(TEN).set(slotFields(TEN)).await() }
  }

  /** Opens the shift of [slot] as the signed-in user, with [fields] as its slot, in a batch. */
  private suspend fun openWith(slot: ShiftSlot, fields: Map<String, Any>) {
    db.batch().set(shiftOf(slot), newShift(slot)).set(publicSlotOf(slot), fields).commit().await()
  }

  /** Stores the shift of [slot] through the admin API, without its public slot. */
  private suspend fun shiftAsAdmin(slot: ShiftSlot, volunteerIds: List<String> = emptyList()) {
    FirestoreEmulatorAdmin.createDocument(
        shiftOf(slot).path,
        mapOf(
            "volunteerIds" to volunteerIds,
            "startAt" to slot.startAt,
            "endAt" to slot.endAt,
            "createdAt" to Instant.EPOCH,
        ),
    )
  }

  /** Stores the public slot of [slot] through the admin API. */
  private suspend fun slotAsAdmin(slot: ShiftSlot) {
    FirestoreEmulatorAdmin.createDocument(
        publicSlotOf(slot).path,
        mapOf("startAt" to slot.startAt, "endAt" to slot.endAt),
    )
  }

  /** The fields of a new shift, as `FirestoreShiftRepository.openSlot` writes them. */
  private fun newShift(slot: ShiftSlot): Map<String, Any> =
      slotFields(slot) +
          mapOf(
              "volunteerIds" to emptyList<String>(),
              "createdAt" to FieldValue.serverTimestamp(),
          )

  /** The fields of the public slot of [slot], as the SDK reads them back. */
  private fun slotFields(slot: ShiftSlot): Map<String, Any> =
      mapOf(
          "startAt" to slot.startAt.toFirestoreTimestamp(),
          "endAt" to slot.endAt.toFirestoreTimestamp(),
      )

  private fun event() = db.collection("events").document(eventId)

  private fun shiftOf(slot: ShiftSlot): DocumentReference =
      event().collection("shifts").document(slot.shiftId).also { paths += it.path }

  private fun slots() = event().collection("publicShifts")

  private fun publicSlotOf(slot: ShiftSlot): DocumentReference =
      slots().document(slot.shiftId).also { paths += it.path }

  private suspend fun account(): Account {
    val email = "public-shift-${UUID.randomUUID()}@example.test"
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

  private suspend fun assertDenied(block: suspend () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()
    assertTrue(
        "Expected permission denial, got $failure",
        failure is FirebaseFirestoreException &&
            failure.code == FirebaseFirestoreException.Code.PERMISSION_DENIED,
    )
  }

  private data class Account(val uid: String, val credential: AuthCredential)

  private companion object {
    val TEN =
        ShiftSlot(Instant.parse("2036-07-18T10:00:00Z"), Instant.parse("2036-07-18T12:00:00Z"))
    val TWELVE =
        ShiftSlot(Instant.parse("2036-07-18T12:00:00Z"), Instant.parse("2036-07-18T14:00:00Z"))
  }
}
