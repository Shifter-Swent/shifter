// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.Blob
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.swent.shifter.model.firestore.confirmedWithin
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.tasks.await

/**
 * Names of the cover document of an event and of its fields (#1011).
 *
 * `/events/{eventId}/cover/image` holds the JPEG itself, as Firestore `bytes`: the project has no
 * Cloud Storage, which needs the Blaze plan. It is a document of its own, so reading an event or a
 * list of events never downloads its photo.
 */
internal object EventCoverSchema {

  /** The `/events/{eventId}/cover` subcollection, which holds only [DOCUMENT]. */
  const val COLLECTION = "cover"

  /** The one document of [COLLECTION]. */
  const val DOCUMENT = "image"

  /** The JPEG, as `bytes`. */
  const val JPEG = "jpeg"

  /**
   * The uid of the user who uploaded the cover, the event's organizer. Kept on the cover because it
   * is uploaded before its event exists, so the rules cannot read the organizer from the event.
   */
  const val ORGANIZER_ID = "organizerId"

  /** When the cover was last uploaded, set by the server. */
  const val UPDATED_AT = "updatedAt"
}

/**
 * [EventCoverRepository] backed by Firestore, storing each cover at `events/{eventId}/cover/image`.
 *
 * [firestore] and [auth] are injected so tests can point them at the emulators. Firestore errors
 * are rethrown as [EventCoverRepositoryException].
 *
 * @param uploadTimeout how long an upload waits for the backend to confirm it before it fails with
 *   [EventCoverRepositoryException.Unavailable]. Offline, Firestore keeps the write on the phone
 *   and never answers; it then goes out once the connection is back, which only replaces the same
 *   cover, so nothing is left twice.
 */
class FirestoreEventCoverRepository(
    private val firestore: FirebaseFirestore,
    private val auth: FirebaseAuth,
    private val uploadTimeout: Duration = UPLOAD_TIMEOUT,
) : EventCoverRepository {

  override suspend fun upload(eventId: String, image: ByteArray) {
    require(eventId.isNotBlank()) { "A cover needs the id of its event" }
    require(image.isNotEmpty()) { "A cover needs the bytes of its JPEG" }
    require(image.size <= EventCoverRepository.MAX_COVER_BYTES) {
      "A cover weighs at most ${EventCoverRepository.MAX_COVER_BYTES} bytes, not ${image.size}"
    }
    translatingErrors {
      val organizerId =
          auth.currentUser?.uid ?: throw EventCoverRepositoryException.PermissionDenied()
      val fields =
          mapOf(
              EventCoverSchema.JPEG to Blob.fromBytes(image),
              EventCoverSchema.ORGANIZER_ID to organizerId,
              EventCoverSchema.UPDATED_AT to FieldValue.serverTimestamp(),
          )
      if (!coverOf(eventId).set(fields).confirmedWithin(uploadTimeout)) {
        throw EventCoverRepositoryException.Unavailable()
      }
    }
  }

  override suspend fun getCover(eventId: String): ByteArray? {
    require(eventId.isNotBlank()) { "A cover needs the id of its event" }
    return translatingErrors {
      val cover = coverOf(eventId).get().await()
      if (!cover.exists()) return@translatingErrors null
      val jpeg =
          cover.get(EventCoverSchema.JPEG) as? Blob
              ?: throw EventCoverRepositoryException.Unknown(
                  IllegalStateException("The cover of $eventId has no '${EventCoverSchema.JPEG}'")
              )
      jpeg.toBytes()
    }
  }

  override suspend fun delete(eventId: String) {
    require(eventId.isNotBlank()) { "A cover needs the id of its event" }
    translatingErrors { coverOf(eventId).delete().await() }
  }

  private fun coverOf(eventId: String): DocumentReference =
      firestore
          .collection(EventSchema.COLLECTION)
          .document(eventId)
          .collection(EventCoverSchema.COLLECTION)
          .document(EventCoverSchema.DOCUMENT)

  companion object {
    /** As long as the Storage upload of #920 retried, long enough for a slow connection. */
    val UPLOAD_TIMEOUT: Duration = 30.seconds

    /** Translates a Firestore error into the [EventCoverRepositoryException] callers handle. */
    internal fun toRepositoryException(
        e: FirebaseFirestoreException
    ): EventCoverRepositoryException =
        when (e.code) {
          Code.PERMISSION_DENIED,
          Code.UNAUTHENTICATED -> EventCoverRepositoryException.PermissionDenied(e)
          Code.UNAVAILABLE,
          Code.DEADLINE_EXCEEDED -> EventCoverRepositoryException.Unavailable(e)
          else -> EventCoverRepositoryException.Unknown(e)
        }

    private inline fun <T> translatingErrors(block: () -> T): T =
        try {
          block()
        } catch (e: FirebaseFirestoreException) {
          throw toRepositoryException(e)
        }
  }
}
