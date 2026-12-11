// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.shift

import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import com.google.firebase.firestore.WriteBatch
import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.WriteKind
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.firestore.toFirestoreTimestamp
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Error translation, and a slot closed as it opens, with Firestore mocked; the emulator tests cover
 * the real SDK and the rules.
 */
class FirestoreShiftRepositoryErrorTest {

  private val firestore = mockk<FirebaseFirestore>()
  private val shiftsByStart = mockk<Query>()
  private val shiftDocument = mockk<DocumentReference>()
  private val slotsByStart = mockk<Query>()

  init {
    val events = mockk<CollectionReference>()
    val event = mockk<DocumentReference>()
    val shifts = mockk<CollectionReference>()
    val publicSlots = mockk<CollectionReference>()
    every { firestore.collection(EventSchema.COLLECTION) } returns events
    every { events.document(EVENT_ID) } returns event
    every { event.collection(ShiftSchema.COLLECTION) } returns shifts
    every { event.collection(PublicShiftSchema.COLLECTION) } returns publicSlots
    every { shifts.orderBy(ShiftSchema.START_AT) } returns shiftsByStart
    every { shifts.document(SLOT.shiftId) } returns shiftDocument
    every { publicSlots.orderBy(ShiftSchema.START_AT) } returns slotsByStart
    every { publicSlots.document(SLOT.shiftId) } returns mockk<DocumentReference>()
    // The transaction itself is the emulator tests' concern: here it always succeeds.
    every { firestore.runTransaction(any<Transaction.Function<Any?>>()) } returns
        Tasks.forResult(null)
  }

  private val repository = FirestoreShiftRepository(firestore)

  @Test
  fun toRepositoryException_translatesFirestoreErrors() {
    fun map(code: Code) =
        FirestoreShiftRepository.toRepositoryException(FirebaseFirestoreException("", code))
    assertTrue(map(Code.PERMISSION_DENIED) is ShiftRepositoryException.PermissionDenied)
    assertTrue(map(Code.UNAUTHENTICATED) is ShiftRepositoryException.PermissionDenied)
    assertTrue(map(Code.UNAVAILABLE) is ShiftRepositoryException.Unavailable)
    assertTrue(map(Code.DEADLINE_EXCEEDED) is ShiftRepositoryException.Unavailable)
    assertTrue(map(Code.ABORTED) is ShiftRepositoryException.Unknown)
  }

  @Test
  fun getShifts_onFirestoreError_throwsTheDomainError() = runTest {
    val error = FirebaseFirestoreException("offline", Code.UNAVAILABLE)
    every { shiftsByStart.get() } returns Tasks.forException(error)

    val thrown = runCatching { repository.getShifts(EVENT_ID) }.exceptionOrNull()

    assertTrue(thrown is ShiftRepositoryException.Unavailable)
    assertEquals(error, thrown!!.cause)
  }

  @Test
  fun getShifts_withAMalformedShift_throwsUnknown() = runTest {
    every { shiftsByStart.get() } returns Tasks.forResult(snapshotOf(malformedShift()))

    val thrown = runCatching { repository.getShifts(EVENT_ID) }.exceptionOrNull()

    assertTrue("expected Unknown, but was: $thrown", thrown is ShiftRepositoryException.Unknown)
  }

  @Test
  fun getShiftSlots_onFirestoreError_throwsTheDomainError() = runTest {
    val error = FirebaseFirestoreException("denied", Code.PERMISSION_DENIED)
    every { slotsByStart.get() } returns Tasks.forException(error)

    val thrown = runCatching { repository.getShiftSlots(EVENT_ID) }.exceptionOrNull()

    assertTrue(thrown is ShiftRepositoryException.PermissionDenied)
    assertEquals(error, thrown!!.cause)
  }

  @Test
  fun getShiftSlots_withAMalformedSlot_throwsUnknown() = runTest {
    every { slotsByStart.get() } returns Tasks.forResult(snapshotOf(malformedShift()))

    val thrown = runCatching { repository.getShiftSlots(EVENT_ID) }.exceptionOrNull()

    assertTrue("expected Unknown, but was: $thrown", thrown is ShiftRepositoryException.Unknown)
  }

  @Test
  fun getShiftSlots_withASlotNotKeyedByItsStart_throwsUnknown() = runTest {
    val slot =
        mockk<DocumentSnapshot>().also {
          every { it.id } returns "shift-1"
          every { it.get(ShiftSchema.START_AT) } returns SLOT.startAt.toFirestoreTimestamp()
          every { it.get(ShiftSchema.END_AT) } returns SLOT.endAt.toFirestoreTimestamp()
        }
    every { slotsByStart.get() } returns Tasks.forResult(snapshotOf(slot))

    val thrown = runCatching { repository.getShiftSlots(EVENT_ID) }.exceptionOrNull()

    assertTrue("expected Unknown, but was: $thrown", thrown is ShiftRepositoryException.Unknown)
  }

  @Test
  fun getShiftSlots_withASlotOfAnotherLength_throwsUnknown() = runTest {
    val slot =
        mockk<DocumentSnapshot>().also {
          every { it.id } returns SLOT.shiftId
          every { it.get(ShiftSchema.START_AT) } returns SLOT.startAt.toFirestoreTimestamp()
          every { it.get(ShiftSchema.END_AT) } returns
              SLOT.startAt.plusSeconds(1_800).toFirestoreTimestamp()
        }
    every { slotsByStart.get() } returns Tasks.forResult(snapshotOf(slot))

    val thrown = runCatching { repository.getShiftSlots(EVENT_ID) }.exceptionOrNull()

    assertTrue("expected Unknown, but was: $thrown", thrown is ShiftRepositoryException.Unknown)
  }

  @Test
  fun getShiftSlots_mapsEachSlot() = runTest {
    val slot =
        mockk<DocumentSnapshot>().also {
          every { it.id } returns SLOT.shiftId
          every { it.get(ShiftSchema.START_AT) } returns SLOT.startAt.toFirestoreTimestamp()
          every { it.get(ShiftSchema.END_AT) } returns SLOT.endAt.toFirestoreTimestamp()
        }
    every { slotsByStart.get() } returns Tasks.forResult(snapshotOf(slot))

    assertEquals(listOf(SLOT), repository.getShiftSlots(EVENT_ID))
  }

  @Test
  fun openSlot_whenClosedBeforeTheReadBack_throwsUnknownSayingSo() = runTest {
    // Another device closes the slot between the transaction and the read: its closing stands.
    every { shiftDocument.get(Source.SERVER) } returns Tasks.forResult(absent())

    val thrown = runCatching { repository.openSlot(EVENT_ID, SLOT) }.exceptionOrNull()

    assertTrue("expected Unknown, but was: $thrown", thrown is ShiftRepositoryException.Unknown)
    assertTrue(thrown!!.cause?.message.orEmpty().contains("closed"))
    verify(exactly = 1) { firestore.runTransaction(any<Transaction.Function<Any?>>()) }
  }

  /** A close saved pending and refused on reconnect, e.g. a volunteer chose the slot (#1058). */
  @Test
  fun closeSlot_whenRefusedAfterTheWait_reportsIt() = runTest {
    val write = TaskCompletionSource<Void>()
    val batch = mockk<WriteBatch>()
    every { firestore.batch() } returns batch
    every { batch.delete(any()) } returns batch
    every { batch.commit() } returns write.task
    val refusedWrites = RefusedWrites()
    val repository =
        FirestoreShiftRepository(firestore, writeTimeout = 1.seconds, refusedWrites = refusedWrites)

    assertTrue(repository.closeSlot(EVENT_ID, SLOT.shiftId).pending)
    write.setException(FirebaseFirestoreException("refused", Code.PERMISSION_DENIED))

    assertEquals(listOf(RefusedWrite(WriteKind.SLOT_CLOSED)), refusedWrites.refused.value)
  }

  @Test
  fun observeShifts_onAListenerError_endsWithTheDomainError() = runTest {
    val error = FirebaseFirestoreException("denied", Code.PERMISSION_DENIED)
    listenWith(null, error)

    val thrown = runCatching { repository.observeShifts(EVENT_ID).first() }.exceptionOrNull()

    assertTrue(thrown is ShiftRepositoryException.PermissionDenied)
    // Through a flow, coroutines may wrap the exception in a copy, keeping it as the cause.
    assertTrue(generateSequence(thrown) { it.cause }.any { it === error })
  }

  @Test
  fun observeShifts_withAMalformedShift_endsWithUnknown() = runTest {
    listenWith(snapshotOf(malformedShift()), null)

    val thrown = runCatching { repository.observeShifts(EVENT_ID).first() }.exceptionOrNull()

    assertTrue("expected Unknown, but was: $thrown", thrown is ShiftRepositoryException.Unknown)
  }

  /** Answers the listener at once with [snapshot] or [error]. */
  private fun listenWith(snapshot: QuerySnapshot?, error: FirebaseFirestoreException?) {
    every { shiftsByStart.addSnapshotListener(any<EventListener<QuerySnapshot>>()) } answers
        {
          firstArg<EventListener<QuerySnapshot>>().onEvent(snapshot, error)
          mockk<ListenerRegistration>(relaxed = true)
        }
  }

  /** A snapshot of [documents] as the server answered it, not the cache. */
  private fun snapshotOf(vararg documents: DocumentSnapshot): QuerySnapshot =
      mockk<QuerySnapshot>().also {
        every { it.documents } returns documents.toList()
        every { it.metadata.isFromCache } returns false
      }

  private fun absent(): DocumentSnapshot =
      mockk<DocumentSnapshot>().also { every { it.exists() } returns false }

  /** A shift document whose every field is missing. */
  private fun malformedShift(): DocumentSnapshot =
      mockk<DocumentSnapshot>().also {
        every { it.id } returns "shift-1"
        every { it.get(any<String>()) } returns null
      }

  private companion object {
    const val EVENT_ID = "event-1"

    val SLOT =
        ShiftSlot(Instant.parse("2036-07-18T10:00:00Z"), Instant.parse("2036-07-18T12:00:00Z"))
  }
}
