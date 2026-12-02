// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.block

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Source
import com.swent.shifter.model.user.USERS_COLLECTION
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.tasks.await

/**
 * [BlockRepository] backed by Cloud Firestore, storing each block under the user who made it,
 * `users/{uid}/blockedUsers/{blockedUid}`.
 *
 * The rules of [BlockRepository] are enforced by `firestore.rules`: this class translates what
 * Firestore refuses into [BlockRepositoryException], and only checks the collector of [blocked]
 * itself, as Firestore would answer it from its cache before the server refuses. The document id is
 * the uid blocked, so blocking twice writes the same document and unblocking deletes it, which
 * keeps both safe to repeat, offline too. [firestore] and [auth] are injected so tests can point
 * them at the emulators; [auth] tells who collects [blocked].
 */
class FirestoreBlockRepository(
    private val firestore: FirebaseFirestore,
    private val auth: FirebaseAuth,
) : BlockRepository {

  /**
   * The people [userId] blocked. Throws [BlockRepositoryException.Unknown] for an id no document
   * can have, such as an empty one or one holding a `/`.
   */
  private fun blockedOf(userId: String): CollectionReference =
      try {
        firestore
            .collection(USERS_COLLECTION)
            .document(requireNoSlash(userId))
            .collection(BlockSchema.COLLECTION)
      } catch (e: IllegalArgumentException) {
        throw BlockRepositoryException.Unknown(e)
      }

  /** The block of [blockedId] by [userId], failing like [blockedOf] for an id no user can have. */
  private fun blockOf(userId: String, blockedId: String): DocumentReference {
    val blocked = blockedOf(userId)
    return try {
      blocked.document(requireNoSlash(blockedId))
    } catch (e: IllegalArgumentException) {
      throw BlockRepositoryException.Unknown(e)
    }
  }

  /**
   * [id], once checked to hold no `/`. Firestore refuses an empty id and `a/b` itself, but takes
   * `a/b/c` as a deeper path and `/a` or `a/` as `a`, so such an id would name another document
   * instead of failing.
   */
  private fun requireNoSlash(id: String): String {
    require('/' !in id) { "A user id holds no '/': '$id'" }
    return id
  }

  /**
   * Listens to the list, once [auth] shows the collector is [userId]. The rules refuse someone
   * else's list too, but only once the server answers: until then, offline or not, Firestore emits
   * what this device cached of it, which an account signed in before may have left.
   *
   * A listener error or a malformed block ends the flow with a [BlockRepositoryException]. It is
   * sorted here rather than by the query, as a block still pending has no server time to sort on.
   * Each snapshot is the whole list, so only the latest one is kept for a slow collector, and the
   * same list is not emitted twice.
   */
  override fun blocked(userId: String): Flow<List<BlockedUser>> = callbackFlow {
    val blocks = blockedOf(userId)
    if (auth.currentUser?.uid != userId) throw BlockRepositoryException.NotAllowed()
    val registration = blocks.addSnapshotListener { snapshot, error ->
      when {
        error != null -> close(toRepositoryException(error))
        snapshot != null ->
            try {
              trySend(
                  snapshot.documents
                      .map { it.toBlockedUser() }
                      .sortedWith(BlockedUser.MOST_RECENT_FIRST)
              )
            } catch (e: IllegalStateException) {
              close(BlockRepositoryException.Unknown(e))
            }
      }
    }
    // Keeps the flow open while collected, then removes the listener so Firestore stops it.
    awaitClose { registration.remove() }
  }
      .conflate()
      .distinctUntilChanged()

  /**
   * Writes the block without waiting for the server: Firestore applies it to the phone's cache at
   * once and sends it when it can, so this never blocks offline. A write the server refuses later
   * cannot be reported to the caller, who has moved on: it is logged, and Firestore takes the block
   * out again.
   */
  override suspend fun block(userId: String, blockedId: String) {
    require(blockedId != userId) { "A user cannot block themself" }
    blockOf(userId, blockedId).set(newBlockFields()).addOnFailureListener { e ->
      Log.w(TAG, "The server refused a block", e)
    }
  }

  /** Deletes the block without waiting for the server, as [block] writes it. */
  override suspend fun unblock(userId: String, blockedId: String) {
    blockOf(userId, blockedId).delete().addOnFailureListener { e ->
      Log.w(TAG, "The server refused an unblock", e)
    }
  }

  /**
   * Reads the list from the server and deletes it in batches of at most [MAX_BATCH_WRITES], waiting
   * for each, so a refusal fails the call rather than being logged. It needs no local check that
   * [userId] is signed in, unlike [blocked]: the read goes to the server, which answers with the
   * rules before the cache can.
   */
  override suspend fun deleteAll(userId: String) {
    val blocks = blockedOf(userId)
    try {
      for (chunk in blocks.get(Source.SERVER).await().documents.chunked(MAX_BATCH_WRITES)) {
        val batch = firestore.batch()
        chunk.forEach { batch.delete(it.reference) }
        batch.commit().await()
      }
    } catch (e: FirebaseFirestoreException) {
      throw toRepositoryException(e)
    }
  }

  /** Translates a Firestore error into the [BlockRepositoryException] callers handle. */
  private fun toRepositoryException(e: FirebaseFirestoreException): BlockRepositoryException =
      when (e.code) {
        Code.PERMISSION_DENIED,
        Code.UNAUTHENTICATED -> BlockRepositoryException.NotAllowed(e)
        Code.UNAVAILABLE,
        Code.DEADLINE_EXCEEDED -> BlockRepositoryException.Unavailable(e)
        else -> BlockRepositoryException.Unknown(e)
      }

  private companion object {
    const val TAG = "FirestoreBlockRepository"

    /** What one Firestore batch may write. */
    const val MAX_BATCH_WRITES = 500
  }
}
