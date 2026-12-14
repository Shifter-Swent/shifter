// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.shift

import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.Saved
import com.swent.shifter.model.WriteKind
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.firestore.WRITE_CONFIRMATION_TIMEOUT
import com.swent.shifter.model.firestore.confirmedOrReported
import com.swent.shifter.model.firestore.listen
import com.swent.shifter.model.network.Connectivity
import kotlin.time.Duration
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.tasks.await

/**
 * [ShiftRepository] backed by Cloud Firestore, storing each shift in the subcollection of its
 * event, under the id of its start: `/events/{eventId}/shifts/{shiftId}`.
 *
 * All Firebase types stay inside this class and the shift mappers: callers only ever see domain
 * models. [firestore] is injected so tests can point it at the emulator. Firestore errors are
 * rethrown as [ShiftRepositoryException]. [writeTimeout] bounds [closeSlot], and [refusedWrites]
 * hears of it when the backend refuses it after that wait (#1058): the app's own instance, shared
 * with the screen that tells the user.
 *
 * [connectivity] says when the phone is known to be offline, so a write is reported kept on the
 * phone at once instead of after the wait (#992).
 */
class FirestoreShiftRepository(
    private val firestore: FirebaseFirestore,
    private val writeTimeout: Duration = WRITE_CONFIRMATION_TIMEOUT,
    private val refusedWrites: RefusedWrites = RefusedWrites(),
    private val connectivity: Connectivity = Connectivity.UNKNOWN,
) : ShiftRepository {

  private fun eventDocument(eventId: String) =
      firestore.collection(EventSchema.COLLECTION).document(eventId)

  private fun shiftsOf(eventId: String) = eventDocument(eventId).collection(ShiftSchema.COLLECTION)

  private fun publicSlotOf(eventId: String, shiftId: String) =
      eventDocument(eventId).collection(PublicShiftSchema.COLLECTION).document(shiftId)

  private fun shiftsByStart(eventId: String): Query =
      shiftsOf(eventId).orderBy(ShiftSchema.START_AT)

  override suspend fun getShifts(eventId: String): List<Shift> = translatingErrors {
    val snapshot = shiftsByStart(eventId).get().await()
    // Offline, the cache holds only the shifts this phone read, as they were then: some may be
    // missing, or have other volunteers by now.
    if (snapshot.metadata.isFromCache) throw ShiftRepositoryException.Unavailable()
    snapshot.documents.map { it.toShiftOrThrow() }
  }

  /** Reads the public slots, `/events/{eventId}/publicShifts`, which any signed-in user may. */
  override suspend fun getShiftSlots(eventId: String): List<ShiftSlot> = translatingErrors {
    eventDocument(eventId)
        .collection(PublicShiftSchema.COLLECTION)
        .orderBy(ShiftSchema.START_AT)
        .get()
        .await()
        .documents
        .map { it.toShiftSlotOrThrow() }
  }

  /** A listener error or a malformed shift ends the flow with a [ShiftRepositoryException]. */
  override fun observeShifts(eventId: String): Flow<List<Shift>> =
      shiftsByStart(eventId)
          .listen(::toRepositoryException, ShiftRepositoryException::Unknown) { snapshot ->
            snapshot.documents.map { it.toShift() }
          }
          // Each emission holds every shift, so a slow collector only needs the latest one.
          .conflate()
          .distinctUntilChanged()

  /**
   * Creates the shift of [slot] in a transaction, unless it exists: the security rules refuse any
   * update, so a plain write of a slot already open would fail rather than leave it as it is. A
   * transaction needs the backend, so a slot cannot be opened offline. The shift's public slot
   * (#474) is written in the same transaction, as the rules require. A shift already open keeps
   * what it has: one opened before the public slots existed gets none.
   *
   * The shift is then read back from the server, the only one to know its [Shift.createdAt]. Being
   * a transaction, the write never reaches the local cache before the server has set that time, so
   * a listener never sees a shift without it.
   *
   * Another device may close the slot between the transaction and that read. Its closing stands:
   * this fails with [ShiftRepositoryException.Unknown], whose cause says so, rather than opening
   * the slot again or passing for a malformed shift.
   */
  override suspend fun openSlot(eventId: String, slot: ShiftSlot): Shift = translatingErrors {
    val document = shiftsOf(eventId).document(slot.shiftId)
    createIfAbsent(document, publicSlotOf(eventId, slot.shiftId), slot)
    val stored = document.get(Source.SERVER).await()
    if (!stored.exists()) {
      throw ShiftRepositoryException.Unknown(
          IllegalStateException(
              "The slot ${slot.shiftId} of event $eventId was closed as it opened"
          )
      )
    }
    stored.toShiftOrThrow()
  }

  /**
   * Creates the shift of [slot] at [document] with its public slot at [publicSlot] unless the shift
   * exists, in one transaction.
   */
  private suspend fun createIfAbsent(
      document: DocumentReference,
      publicSlot: DocumentReference,
      slot: ShiftSlot,
  ) {
    firestore
        .runTransaction { transaction ->
          if (!transaction.get(document).exists()) {
            transaction.set(document, slot.toNewShiftFields())
            transaction.set(publicSlot, slot.toPublicSlotFields())
          }
          null
        }
        .await()
  }

  /**
   * Deletes the shift with its public slot, in one batch. The security rules refuse it while
   * volunteers chose the slot, which keeps both, and accept it when the shift is already gone, so
   * closing again after a lost answer succeeds.
   *
   * It waits at most [writeTimeout] for the backend, after which the batch stays queued on the
   * phone and the close is [Saved.pending].
   */
  override suspend fun closeSlot(eventId: String, shiftId: String): Saved<Unit> =
      translatingErrors {
        val confirmed =
            firestore
                .batch()
                .delete(shiftsOf(eventId).document(shiftId))
                .delete(publicSlotOf(eventId, shiftId))
                .commit()
                .confirmedOrReported(
                    RefusedWrite(WriteKind.SLOT_CLOSED),
                    refusedWrites,
                    writeTimeout,
                    connectivity,
                )
        Saved(Unit, pending = !confirmed)
      }

  /** Maps this document, reporting a malformed one as [ShiftRepositoryException.Unknown]. */
  private fun DocumentSnapshot.toShiftOrThrow(): Shift =
      try {
        toShift()
      } catch (e: IllegalStateException) {
        throw ShiftRepositoryException.Unknown(e)
      }

  /** Maps this public slot, reporting a malformed one as [ShiftRepositoryException.Unknown]. */
  private fun DocumentSnapshot.toShiftSlotOrThrow(): ShiftSlot =
      try {
        toShiftSlot()
      } catch (e: IllegalStateException) {
        throw ShiftRepositoryException.Unknown(e)
      }

  companion object {
    /** Translates a Firestore error into the [ShiftRepositoryException] callers handle. */
    internal fun toRepositoryException(e: FirebaseFirestoreException): ShiftRepositoryException =
        when (e.code) {
          Code.PERMISSION_DENIED,
          Code.UNAUTHENTICATED -> ShiftRepositoryException.PermissionDenied(e)
          Code.UNAVAILABLE,
          Code.DEADLINE_EXCEEDED -> ShiftRepositoryException.Unavailable(e)
          else -> ShiftRepositoryException.Unknown(e)
        }

    /** Runs [block], rethrowing its Firestore errors as [ShiftRepositoryException]. */
    private inline fun <T> translatingErrors(block: () -> T): T =
        try {
          block()
        } catch (e: FirebaseFirestoreException) {
          throw toRepositoryException(e)
        }
  }
}
