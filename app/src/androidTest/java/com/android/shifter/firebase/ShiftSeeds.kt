// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.firebase

import com.google.firebase.firestore.DocumentReference
import kotlinx.coroutines.tasks.await

/**
 * The public slot of the shift at [this] path, `events/{eventId}/publicShifts/{shiftId}`, which the
 * rules require with the shift (#474).
 */
fun DocumentReference.publicSlot(): DocumentReference =
    checkNotNull(parent.parent) { "$path is not a shift of an event" }
        .collection("publicShifts")
        .document(id)

/**
 * Opens the shift at [this] path with [fields], as the event's organizer signed in, with its public
 * slot in the same batch, as the rules require (#474): the slot shows the shift's `startAt` and
 * `endAt`.
 */
suspend fun DocumentReference.setShift(fields: Map<String, Any?>) {
  val slot = listOf("startAt", "endAt").associateWith { fields[it] }
  firestore.batch().set(this, fields).set(publicSlot(), slot).commit().await()
}

/** Closes the shift at [this] path with its public slot, in one batch, as the rules require. */
suspend fun DocumentReference.deleteShift() {
  firestore.batch().delete(this).delete(publicSlot()).commit().await()
}
