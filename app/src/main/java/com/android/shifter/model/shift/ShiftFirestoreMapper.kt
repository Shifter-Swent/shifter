// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.shift

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.swent.shifter.model.firestore.invalidField
import com.swent.shifter.model.firestore.requireInstant
import com.swent.shifter.model.firestore.requireParentEventId
import com.swent.shifter.model.firestore.requireStringList
import com.swent.shifter.model.firestore.toFirestoreTimestamp

/** Names this entity in the failure a malformed document raises. */
private const val ENTITY = "Shift"

/**
 * Names of the shifts subcollection and of every field of a shift document.
 *
 * [Shift.id] and [Shift.eventId] are deliberately absent: they are carried by the document path
 * `/events/{eventId}/shifts/{shiftId}`, never by fields, so the path stays the single source of
 * truth for both.
 */
internal object ShiftSchema {

  /** The `/events/{eventId}/shifts/{shiftId}` subcollection. */
  const val COLLECTION = "shifts"

  const val VOLUNTEER_IDS = "volunteerIds"
  const val START_AT = "startAt"
  const val END_AT = "endAt"
  const val CREATED_AT = "createdAt"
}

/** The document body written to `/events/{eventId}/shifts/{shiftId}`. */
internal fun Shift.toFirestoreMap(): Map<String, Any?> =
    mapOf(
        ShiftSchema.VOLUNTEER_IDS to volunteerIds,
        ShiftSchema.START_AT to startAt.toFirestoreTimestamp(),
        ShiftSchema.END_AT to endAt.toFirestoreTimestamp(),
        ShiftSchema.CREATED_AT to createdAt.toFirestoreTimestamp(),
    )

/**
 * The document body that opens [this] slot: nobody chose it yet, and [Shift.createdAt] is the
 * server's time, which the security rules require so an opening cannot be backdated.
 */
internal fun ShiftSlot.toNewShiftFields(): Map<String, Any?> =
    mapOf(
        ShiftSchema.VOLUNTEER_IDS to emptyList<String>(),
        ShiftSchema.START_AT to startAt.toFirestoreTimestamp(),
        ShiftSchema.END_AT to endAt.toFirestoreTimestamp(),
        ShiftSchema.CREATED_AT to FieldValue.serverTimestamp(),
    )

/**
 * Rebuilds the [Shift] stored in this document, taking [Shift.eventId] from the id of the event
 * document it is nested under. The fields of the old model, such as `teamId`, are ignored.
 *
 * Throws [IllegalStateException] when a required field is missing or has an unexpected type, when
 * the slot does not last 1 to 3 whole hours, or when the document id is not the id of its start
 * ([shiftIdOf]): a document that cannot be mapped is a schema problem, which must not be mistaken
 * for "no shift". Hence [DocumentSnapshot.get] everywhere rather than `getString`/`getTimestamp`,
 * which raise a bare Firebase `RuntimeException` on a type mismatch.
 */
internal fun DocumentSnapshot.toShift(): Shift {
  val startAt = requireInstant(ENTITY, ShiftSchema.START_AT)
  val endAt = requireInstant(ENTITY, ShiftSchema.END_AT)
  // Another id would let the same slot be stored twice, or the shift be read under an id the app
  // can never find again.
  check(id == shiftIdOf(startAt)) { "$ENTITY document '$id' is not keyed by its start" }
  if (!isSlotDuration(startAt, endAt)) invalidField(ENTITY, ShiftSchema.END_AT)
  return Shift(
      eventId = requireParentEventId(ENTITY),
      // Absent means nobody chose it yet; a malformed entry fails rather than quietly taking a
      // volunteer off a shift they chose.
      volunteerIds = requireStringList(ENTITY, ShiftSchema.VOLUNTEER_IDS),
      startAt = startAt,
      endAt = endAt,
      createdAt = requireInstant(ENTITY, ShiftSchema.CREATED_AT),
  )
}

/** Names a shift's public slot in the failure a malformed slot raises. */
private const val PUBLIC_SLOT = "Public shift slot"

/**
 * Names of the public slots of the shifts, `/events/{eventId}/publicShifts/{shiftId}`: what any
 * signed-in user may see of a shift (#474), under the shift's id. A slot holds the
 * [ShiftSchema.START_AT] and [ShiftSchema.END_AT] of its shift and nothing else, never who chose
 * it, always equal to them, as `firestore.rules` checks.
 *
 * Only the shifts opened since the public slots exist have one: none is written for an older shift,
 * so only the events whose shifts were opened since offer them to candidates.
 */
internal object PublicShiftSchema {

  /** The `/events/{eventId}/publicShifts/{shiftId}` subcollection. */
  const val COLLECTION = "publicShifts"
}

/** The document body of the public slot of the shift [this] opens. */
internal fun ShiftSlot.toPublicSlotFields(): Map<String, Any> =
    mapOf(
        ShiftSchema.START_AT to startAt.toFirestoreTimestamp(),
        ShiftSchema.END_AT to endAt.toFirestoreTimestamp(),
    )

/**
 * Rebuilds the [ShiftSlot] this public slot shows. Like [toShift], throws [IllegalStateException]
 * when a field is missing or has an unexpected type, when the slot does not last 1 to 3 whole
 * hours, or when the document id is not the id of its start.
 */
internal fun DocumentSnapshot.toShiftSlot(): ShiftSlot {
  val startAt = requireInstant(PUBLIC_SLOT, ShiftSchema.START_AT)
  val endAt = requireInstant(PUBLIC_SLOT, ShiftSchema.END_AT)
  check(id == shiftIdOf(startAt)) { "$PUBLIC_SLOT document '$id' is not keyed by its start" }
  if (!isSlotDuration(startAt, endAt)) invalidField(PUBLIC_SLOT, ShiftSchema.END_AT)
  return ShiftSlot(startAt, endAt)
}
