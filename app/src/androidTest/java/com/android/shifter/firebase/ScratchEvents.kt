// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.firebase

import com.google.firebase.firestore.DocumentReference
import com.swent.shifter.model.event.EventSchema
import java.util.UUID
import kotlinx.coroutines.tasks.await

/**
 * Parent events for the tests of the event subcollections (teams, shifts, missions).
 *
 * `firestore.rules` only lets the organizer of an existing event write those subcollections, so a
 * test first creates an event it owns. The document holds only `organizerId`, a title, which the
 * mission writes put in their notifications (#606, #617), and the [fields] a test passes: most
 * subcollection rules read nothing else, and a minimal document shows these tests do not depend on
 * the event's other fields. The shift rules also read its period.
 *
 * Delete the event after its subcollection documents: once it is gone, nobody is its organizer and
 * the rules refuse to delete what is left under it. Delete it with [delete], which marks it first,
 * as the rules require (#799).
 */
object ScratchEvents {

  /**
   * Creates an event owned by the signed-in user under a fresh id, with [fields] besides its
   * organizer, and returns its document.
   */
  suspend fun create(fields: Map<String, Any> = emptyMap()): DocumentReference {
    val user =
        checkNotNull(FirestoreEmulator.auth.currentUser) { "Sign in before creating an event" }
    val event =
        FirestoreEmulator.firestore
            .collection(EventSchema.COLLECTION)
            .document("event-" + UUID.randomUUID())
    event
        .set(mapOf(EventSchema.TITLE to TITLE) + fields + (EventSchema.ORGANIZER_ID to user.uid))
        .await()
    return event
  }

  /**
   * Deletes [document], as the signed-in organizer. An event is marked as being deleted first: the
   * rules only let its organizer delete it once marked (#799). Any other document is just deleted.
   */
  suspend fun delete(document: DocumentReference) {
    if (document.parent.id == EventSchema.COLLECTION) {
      document.update(DELETING, true).await()
    }
    document.delete().await()
  }

  /** The field that marks an event as being deleted, which only the rules read so far. */
  private const val DELETING = "deleting"

  /** The title of every scratch event, unless [create] is given another. */
  private const val TITLE = "Scratch event"
}
