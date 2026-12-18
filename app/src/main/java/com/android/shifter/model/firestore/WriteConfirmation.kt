// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.firestore

import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FirebaseFirestoreException
import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.network.Connectivity
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * How long a write waits for the backend before it is reported as kept on the phone (#181): the ten
 * seconds of the chat and the live location, long enough for a slow connection. It must stay well
 * under [com.swent.shifter.model.location.LiveLocationPublisher.MIN_INTERVAL], the 30 s between two
 * positions, so a sharing session cannot pile up waiting writes.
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
 * When [connectivity] knows the phone is offline, a write the backend has not answered yet is
 * reported kept on the phone at once rather than after [timeout] (#992): the backend cannot answer
 * it before the connection is back. One already answered, confirmed or refused, still gives its
 * answer.
 *
 * [withTimeoutOrNull] answers `null` only when its own bound expired, and rethrows a cancellation
 * of the caller's. The block answers `true` because `Task<Void>.await()` answers `null` when it
 * succeeds: without that marker a confirmed write would look like a timeout.
 */
suspend fun Task<*>.confirmedWithin(
    timeout: Duration = WRITE_CONFIRMATION_TIMEOUT,
    connectivity: Connectivity = Connectivity.UNKNOWN,
): Boolean {
  if (!isComplete && connectivity.isKnownOffline()) return false
  return withTimeoutOrNull(timeout) {
    await()
    true
  } ?: false
}

/**
 * [confirmedWithin], which also tells [refusedWrites] about [refusal] when the backend refuses this
 * write after the wait: the write was then reported kept on the phone, and the user must learn it
 * was not saved after all (#1058). A refusal within the wait still throws, for the caller to report
 * as it does now, and is not reported again.
 *
 * A caller cancelled during the wait, a screen left while its spinner turned say, leaves the write
 * queued all the same, so its later refusal is reported too, and the cancellation rethrown. The
 * listener is added once the wait is over: on a task that has already failed it runs at once, so a
 * refusal that comes just as the wait ends is not lost.
 *
 * The refusal is reported on the thread that completes the task, as [RefusedWrites.report] may be
 * called from any. Only the kind and the error code are logged, never [RefusedWrite.label].
 */
suspend fun Task<*>.confirmedOrReported(
    refusal: RefusedWrite,
    refusedWrites: RefusedWrites,
    timeout: Duration = WRITE_CONFIRMATION_TIMEOUT,
    connectivity: Connectivity = Connectivity.UNKNOWN,
): Boolean {
  val confirmed =
      try {
        confirmedWithin(timeout, connectivity)
      } catch (e: CancellationException) {
        reportRefusal(refusal, refusedWrites)
        throw e
      }
  if (!confirmed) reportRefusal(refusal, refusedWrites)
  return confirmed
}

/**
 * Tells [refusedWrites] about [refusal] if the backend refuses this write from now on, and logs it,
 * so the failure is never swallowed. Used by [confirmedOrReported] once its wait is over, and by
 * the writes that never wait, which show their change at once and would otherwise see it rolled
 * back with no word (#1106).
 *
 * Runs on the thread that completes the task, as [RefusedWrites.report] may be called from any.
 * Only the kind and the error code are logged, never [RefusedWrite.label] nor a document path.
 */
internal fun Task<*>.reportRefusal(refusal: RefusedWrite, refusedWrites: RefusedWrites) {
  addOnFailureListener(Runnable::run) { e ->
    val code = (e as? FirebaseFirestoreException)?.code
    Log.w(TAG, "The backend refused a ${refusal.kind} write ($code)")
    refusedWrites.report(refusal)
  }
}

private const val TAG = "WriteConfirmation"
