// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import com.google.firebase.firestore.DocumentSnapshot
import com.swent.shifter.model.firestore.requireInstant
import com.swent.shifter.model.firestore.requireString
import com.swent.shifter.model.firestore.toFirestoreTimestamp

/** Names of the `/users/{uid}/deletedEvents/{eventId}` collection and its fields. */
internal object DeletedEventSchema {
  const val COLLECTION = "deletedEvents"

  // The fields keep the names they have in the event.
  const val TITLE = EventSchema.TITLE
  const val START_AT = EventSchema.START_AT
  const val END_AT = EventSchema.END_AT
}

/**
 * The notice this event leaves to its members, or null when it lacks a field the notice holds: such
 * an event is still deleted, with no notice, rather than kept by a malformed document.
 */
internal fun DocumentSnapshot.toNoticeOrNull(): DeletedEvent? =
    try {
      DeletedEvent(
          eventId = id,
          title = requireString("Event", EventSchema.TITLE),
          startAt = requireInstant("Event", EventSchema.START_AT),
          endAt = requireInstant("Event", EventSchema.END_AT),
      )
    } catch (e: IllegalStateException) {
      null
    }

/** The document body written to `/users/{uid}/deletedEvents/{eventId}`. */
internal fun DeletedEvent.toFirestoreMap(): Map<String, Any> =
    mapOf(
        DeletedEventSchema.TITLE to title,
        DeletedEventSchema.START_AT to startAt.toFirestoreTimestamp(),
        DeletedEventSchema.END_AT to endAt.toFirestoreTimestamp(),
    )

/** Reads a notice, failing with an [IllegalStateException] when a field is missing or invalid. */
internal fun DocumentSnapshot.toDeletedEvent(): DeletedEvent =
    DeletedEvent(
        eventId = id,
        title = requireString("DeletedEvent", DeletedEventSchema.TITLE),
        startAt = requireInstant("DeletedEvent", DeletedEventSchema.START_AT),
        endAt = requireInstant("DeletedEvent", DeletedEventSchema.END_AT),
    )
