// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.firestore

import com.google.android.gms.tasks.Task
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * How long a write waits for the backend before it is reported as kept on the phone (#181): the ten
 * seconds of the chat and the live location, long enough for a slow connection.
 */
val WRITE_CONFIRMATION_TIMEOUT: Duration = 10.seconds

/**
 * Waits at most [timeout] for the backend to confirm this write, already started, and answers
 * whether it did.
 *
 * Offline, Firestore keeps a `set`, `update`, `delete` or batch on the phone and only answers once
 * the server has it, so awaiting it would never return. Answering `false` means the write is
 * queued, not refused: it stays in the cache and goes out once the connection is back, so it must
 * not be sent again under another id. A write the backend refuses still throws its
 * `FirebaseFirestoreException`, for the caller to translate.
 *
 * [withTimeoutOrNull] answers `null` only when its own bound expired, and rethrows a cancellation
 * of the caller's. The block answers `true` because `Task<Void>.await()` answers `null` when it
 * succeeds: without that marker a confirmed write would look like a timeout.
 */
suspend fun Task<*>.confirmedWithin(timeout: Duration = WRITE_CONFIRMATION_TIMEOUT): Boolean =
    withTimeoutOrNull(timeout) {
      await()
      true
    } ?: false
