// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.firestore

import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await

/** The most writes one Firestore batch holds. */
internal const val MAX_BATCH_WRITES = 500

/**
 * Empties this collection on the server, for an account deletion: every write this device has not
 * had confirmed is settled first, not only this collection's, then the collection is read from the
 * server and deleted in batches of at most [MAX_BATCH_WRITES], awaiting each, so a refusal fails
 * the call rather than being logged.
 *
 * Settling first is not about seeing a queued write: [Source.SERVER] still compensates latency and
 * merges this device's unconfirmed writes into the server's answer, so one of those is already
 * swept. It is about a queued *delete*, which hides from that answer a document the server still
 * holds — and Firestore puts the document back when it refuses the delete, as the repositories that
 * delete without waiting let it. Waiting leaves every queued write either acknowledged or rolled
 * back, so what is read is the backend's own state. It says nothing about writes that follow, which
 * stay for the administrative cleanup.
 *
 * Offline it does not return: with an empty queue the read fails as it did before, and with any
 * write waiting it waits for the connection instead of failing, which cancelling the caller stops.
 * A caller that times out or is cancelled cannot tell whether the queue settled: the wait stops,
 * the writes do not, and Firestore sends them on reconnect. It also fails, rather than reporting an
 * empty collection, when the signed-in user changes while it waits.
 */
internal suspend fun CollectionReference.deleteAllOnServer() {
  firestore.waitForPendingWrites().await()
  for (chunk in get(Source.SERVER).await().documents.chunked(MAX_BATCH_WRITES)) {
    val batch = firestore.batch()
    chunk.forEach { batch.delete(it.reference) }
    batch.commit().await()
  }
}
