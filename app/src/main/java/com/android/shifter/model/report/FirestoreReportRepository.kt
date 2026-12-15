// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.report

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.firestore.MAX_BATCH_WRITES
import com.swent.shifter.model.firestore.listen
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.tasks.await

/**
 * [ReportRepository] backed by Cloud Firestore, storing each report under its event,
 * `/events/{eventId}/reports/{reportId}`.
 *
 * The rules of [ReportRepository] are enforced by `firestore.rules`, not here: this class only
 * translates what Firestore refuses into [ReportRepositoryException]. A report's id is the same
 * each time its reporter reports its subject, so reporting twice writes the same document, which
 * the rules refuse. [firestore] and [auth] are injected so tests can point them at the emulators;
 * [auth] gives the reporter, never an argument.
 */
class FirestoreReportRepository(
    private val firestore: FirebaseFirestore,
    private val auth: FirebaseAuth,
) : ReportRepository {

  /**
   * The reports of [eventId]. Throws [ReportRepositoryException.Unknown] for an id no document can
   * have, such as an empty one or one holding a `/`.
   */
  private fun reportsOf(eventId: String): CollectionReference =
      try {
        firestore
            .collection(EventSchema.COLLECTION)
            .document(requireNoSlash(eventId))
            .collection(ReportSchema.COLLECTION)
      } catch (e: IllegalArgumentException) {
        throw ReportRepositoryException.Unknown(e)
      }

  /** The report [reportId] of [eventId], failing like [reportsOf] for an id no report can have. */
  private fun reportOf(eventId: String, reportId: String): DocumentReference {
    val reports = reportsOf(eventId)
    return try {
      reports.document(requireNoSlash(reportId))
    } catch (e: IllegalArgumentException) {
      throw ReportRepositoryException.Unknown(e)
    }
  }

  /**
   * [id], once checked to hold no `/`. Firestore refuses an empty id and `a/b` itself, but takes
   * `a/b/c` as a deeper path and `/a` or `a/` as `a`, so such an id would name another document
   * instead of failing.
   */
  private fun requireNoSlash(id: String): String {
    require('/' !in id) { "A document id holds no '/': '$id'" }
    return id
  }

  /**
   * Writes the report without waiting for the server: Firestore applies it to the phone's cache at
   * once and sends it when it can, so this never blocks offline. A write the server refuses later
   * cannot be reported to the caller, who has moved on: it is logged.
   */
  override suspend fun report(subject: ReportSubject, reason: ReportReason, details: String?) {
    val trimmed = reportDetails(details)
    val reporterId = auth.currentUser?.uid ?: throw ReportRepositoryException.NotAllowed()
    require(subject.reportedUserId != reporterId) { "A user cannot report themself" }
    // #401 says how a report names a direct conversation, which a reader could not rebuild yet.
    require((subject as? ReportSubject.Message)?.channel !is ChatChannelId.Direct) {
      "A direct message is reported once direct conversations are stored"
    }
    reportOf(subject.eventId, reportId(subject, reporterId))
        .set(newReportFields(subject, reporterId, reason, trimmed))
        .addOnFailureListener { e -> Log.w(TAG, "The server refused a report", e) }
  }

  /**
   * Listens to the open reports, once the signed-in user is shown to be the organizer of [eventId].
   * The rules refuse anyone else too, but only once the server answers: until then, offline or not,
   * Firestore emits what this device cached of the reports, which an organizer signed in before may
   * have left, as may a report still pending. The organizer is read from the event, from the server
   * or, offline, from what this device cached of it.
   *
   * A listener error ends the flow with a [ReportRepositoryException]; a report this app cannot
   * read is skipped and logged. Every stored report is open, as handling one deletes it, so the
   * whole collection is read. The reports are sorted here rather than by the query, as a report
   * still pending has no server time to sort on. Each snapshot is the whole list, so only the
   * latest one is kept for a slow collector, and the same list is not emitted twice.
   *
   * The flow is built when collected, so an id no event can have, or someone else collecting, fails
   * the flow rather than the call.
   */
  override fun openReports(eventId: String): Flow<List<Report>> = flow {
    val reports = reportsOf(eventId)
    if (!isOrganizerOf(eventId)) throw ReportRepositoryException.NotAllowed()
    emitAll(
        reports
            .listen(::toRepositoryException, ReportRepositoryException::Unknown) { snapshot ->
              readable(snapshot.documents).sortedWith(MOST_RECENT_FIRST)
            }
            // Inside, so it shares the listener's channel rather than adding a buffer.
            .conflate()
    )
  }
      .distinctUntilChanged()

  /**
   * Whether the signed-in user is the organizer of [eventId], an id [reportsOf] accepted. An event
   * that does not exist has no organizer.
   */
  private suspend fun isOrganizerOf(eventId: String): Boolean {
    val userId = auth.currentUser?.uid ?: return false
    val event =
        try {
          firestore.collection(EventSchema.COLLECTION).document(eventId).get().await()
        } catch (e: FirebaseFirestoreException) {
          throw toRepositoryException(e)
        }
    return event.getString(EventSchema.ORGANIZER_ID) == userId
  }

  /**
   * Deletes the reports in batches of at most [MAX_BATCH_WRITES], without waiting for the server,
   * as [report] writes. Every document is named before anything is sent, so an id no report can
   * have fails the call and handles nothing. Deleting a report already gone succeeds. A deletion
   * the server refuses later is logged, and Firestore brings the report back.
   */
  override suspend fun handle(eventId: String, reportIds: Collection<String>) {
    val documents = reportIds.distinct().map { reportOf(eventId, it) }
    documents.chunked(MAX_BATCH_WRITES).forEach { chunk ->
      val batch = firestore.batch()
      chunk.forEach { batch.delete(it) }
      batch.commit().addOnFailureListener { e ->
        Log.w(TAG, "The server refused to handle ${chunk.size} reports", e)
      }
    }
  }

  /** The reports among [documents] this app can read, in their order. */
  private fun readable(documents: List<DocumentSnapshot>): List<Report> =
      documents.mapNotNull { document ->
        try {
          document.toReport()
        } catch (e: IllegalStateException) {
          Log.w(TAG, "Skipped the malformed report ${document.id}", e)
          null
        }
      }

  /** Translates a Firestore error into the [ReportRepositoryException] callers handle. */
  private fun toRepositoryException(e: FirebaseFirestoreException): ReportRepositoryException =
      when (e.code) {
        Code.PERMISSION_DENIED,
        Code.UNAUTHENTICATED -> ReportRepositoryException.NotAllowed(e)
        Code.UNAVAILABLE,
        Code.DEADLINE_EXCEEDED -> ReportRepositoryException.Unavailable(e)
        else -> ReportRepositoryException.Unknown(e)
      }

  private companion object {
    const val TAG = "FirestoreReportRepository"

    /** The order of [openReports]: the most recent report first, then by id. */
    val MOST_RECENT_FIRST: Comparator<Report> =
        compareByDescending<Report> { it.createdAt }.thenBy { it.id }
  }
}
