// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.Blob
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Source
import com.swent.shifter.model.firestore.confirmedWithin
import com.swent.shifter.model.network.Connectivity
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.tasks.await

/**
 * Names of the cover document of an event and of its fields (#1011).
 *
 * `/events/{eventId}/cover/image` holds the JPEG itself, as Firestore `bytes`: the project has no
 * Firebase Cloud Storage, which needs the Blaze plan. It is a document of its own, so reading an
 * event or a list of events never downloads its photo.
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
 *
 * [connectivity] says when the phone is known to be offline, so a write is reported kept on the
 * phone at once instead of after the wait (#992).
 */
class FirestoreEventCoverRepository(
    private val firestore: FirebaseFirestore,
    private val auth: FirebaseAuth,
    private val uploadTimeout: Duration = UPLOAD_TIMEOUT,
    private val connectivity: Connectivity = Connectivity.UNKNOWN,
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
      if (!coverOf(eventId).set(fields).confirmedWithin(uploadTimeout, connectivity)) {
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

  /**
   * Finds the covers by a collection-group query on `cover`, filtered by `organizerId`, which the
   * rules allow only for the signed-in user's own. Like `deleteAllOnServer`, the writes this device
   * has queued are settled first and everything is read from the server, so a queued upload is
   * either swept or refused, and the cache cannot report an event that is gone.
   *
   * The query downloads each cover's JPEG, since the Android SDK cannot read only some fields, so
   * it reads [SWEEP_PAGE_SIZE] covers at a time: a user who uploaded many under event ids never
   * created cannot make the sweep hold them all in memory, which would leave their account
   * impossible to delete. Each page deletes its orphans before the next is read, so a sweep cut
   * short by a slow connection still makes progress, and the next one goes on from there. Each page
   * starts after the last cover of the one before, deleted or not; a short page is the last.
   */
  override suspend fun deleteOrphans(organizerId: String) {
    require(organizerId.isNotBlank()) { "The covers to sweep need the id of their organizer" }
    translatingErrors {
      firestore.waitForPendingWrites().await()
      val covers =
          firestore
              .collectionGroup(EventCoverSchema.COLLECTION)
              .whereEqualTo(EventCoverSchema.ORGANIZER_ID, organizerId)
              .limit(SWEEP_PAGE_SIZE)
      var page = covers.get(Source.SERVER).await().documents
      while (page.isNotEmpty()) {
        val orphans = page.filter { isWithoutItsEvent(it.reference) }
        if (orphans.isNotEmpty()) {
          val batch = firestore.batch()
          orphans.forEach { batch.delete(it.reference) }
          batch.commit().await()
        }
        if (page.size < SWEEP_PAGE_SIZE) break
        page = covers.startAfter(page.last()).get(Source.SERVER).await().documents
      }
    }
  }

  /**
   * Whether [cover] is the cover of an event that does not exist on the server. A `cover` document
   * found anywhere but under an event is not one of [EventCoverRepository]'s, so it is left alone.
   */
  private suspend fun isWithoutItsEvent(cover: DocumentReference): Boolean {
    val event = cover.parent.parent ?: return false
    if (event.parent.id != EventSchema.COLLECTION) return false
    return !event.get(Source.SERVER).await().exists()
  }

  private fun coverOf(eventId: String): DocumentReference =
      firestore
          .collection(EventSchema.COLLECTION)
          .document(eventId)
          .collection(EventCoverSchema.COLLECTION)
          .document(EventCoverSchema.DOCUMENT)

  companion object {
    /** Long enough to upload a cover on a slow connection. */
    val UPLOAD_TIMEOUT: Duration = 30.seconds

    /**
     * How many covers the orphan sweep reads at once: at most 700 KB each, so at most 7 MB a page,
     * read within the minute the account deletion gets, even on a slow connection.
     */
    private const val SWEEP_PAGE_SIZE = 10L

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
