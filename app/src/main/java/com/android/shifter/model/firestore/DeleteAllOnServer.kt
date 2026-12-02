// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.firestore

import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await

/** The most writes one Firestore batch holds. */
internal const val MAX_BATCH_WRITES = 500

/**
 * Empties this collection on the server, for an account deletion: it is read from the server and
 * deleted in batches of at most [MAX_BATCH_WRITES], awaiting each, so a refusal fails the call
 * rather than being logged. It says nothing about writes that follow, which stay for the
 * administrative cleanup.
 */
internal suspend fun CollectionReference.deleteAllOnServer() {
  for (chunk in get(Source.SERVER).await().documents.chunked(MAX_BATCH_WRITES)) {
    val batch = firestore.batch()
    chunk.forEach { batch.delete(it.reference) }
    batch.commit().await()
  }
}
