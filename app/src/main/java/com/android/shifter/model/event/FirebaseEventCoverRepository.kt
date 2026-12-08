// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.StorageMetadata
import com.google.firebase.storage.StorageReference
import com.google.firebase.storage.UploadTask
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/**
 * [EventCoverRepository] backed by Cloud Storage, storing each cover at
 * `eventCovers/{organizerId}/{eventId}.jpg`.
 *
 * The path is keyed by the organizer rather than read from the event, because the cover is uploaded
 * before the event document exists: `storage.rules` checks that the uid in the path is the
 * uploader's, with no read of Firestore. The organizer is on the event, so the path can always be
 * rebuilt from it.
 *
 * All Firebase types stay inside this class: callers only see the download URL, a plain string.
 * [storage] and [auth] are injected so tests can point them at the emulators. Storage errors are
 * rethrown as [EventCoverRepositoryException].
 *
 * @param retryMillis how long a call keeps retrying while the backend cannot be reached before it
 *   fails with [EventCoverRepositoryException.Unavailable]. It is set on [storage], whose own
 *   defaults, 10 minutes for an upload, would leave the organizer waiting that long offline.
 */
class FirebaseEventCoverRepository(
    private val storage: FirebaseStorage,
    private val auth: FirebaseAuth,
    retryMillis: Long = RETRY_MILLIS,
) : EventCoverRepository {

  init {
    storage.maxUploadRetryTimeMillis = retryMillis
    storage.maxOperationRetryTimeMillis = retryMillis
  }

  override suspend fun upload(eventId: String, image: ByteArray): String {
    require(eventId.isNotBlank()) { "A cover needs the id of its event" }
    return translatingErrors {
      val organizerId =
          auth.currentUser?.uid ?: throw EventCoverRepositoryException.PermissionDenied()
      val cover = coverOf(eventId, organizerId)
      cover.putBytes(image, JPEG).awaitOrCancel()
      cover.downloadUrl.await().toString()
    }
  }

  override suspend fun delete(eventId: String, organizerId: String) {
    require(eventId.isNotBlank()) { "A cover needs the id of its event" }
    translatingErrors {
      try {
        coverOf(eventId, organizerId).delete().await()
      } catch (e: StorageException) {
        if (e.errorCode != StorageException.ERROR_OBJECT_NOT_FOUND) throw e
      }
    }
  }

  private fun coverOf(eventId: String, organizerId: String): StorageReference =
      storage.reference.child("$COVERS/$organizerId/$eventId.jpg")

  private companion object {
    /** The folder of the covers, one subfolder per organizer. */
    const val COVERS = "eventCovers"

    /**
     * How long a failing call keeps retrying before it gives up. It does not limit an upload that
     * is progressing, however slowly.
     */
    const val RETRY_MILLIS = 30_000L

    /** Every cover is a JPEG: `storage.rules` only take images. */
    val JPEG: StorageMetadata = StorageMetadata.Builder().setContentType("image/jpeg").build()

    /**
     * Awaits the upload, and cancels it when the caller is cancelled, such as a ViewModel cleared
     * mid-upload: `await` alone would let it go on and store a cover nobody uses.
     */
    suspend fun UploadTask.awaitOrCancel(): UploadTask.TaskSnapshot =
        try {
          await()
        } catch (e: CancellationException) {
          cancel()
          throw e
        }

    private inline fun <T> translatingErrors(block: () -> T): T =
        try {
          block()
        } catch (e: StorageException) {
          throw when {
            e.errorCode == StorageException.ERROR_NOT_AUTHORIZED ||
                e.errorCode == StorageException.ERROR_NOT_AUTHENTICATED ->
                EventCoverRepositoryException.PermissionDenied(e)
            e.errorCode == StorageException.ERROR_RETRY_LIMIT_EXCEEDED || e.cause is IOException ->
                EventCoverRepositoryException.Unavailable(e)
            else -> EventCoverRepositoryException.Unknown(e)
          }
        }
  }
}
