// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.report

import kotlinx.coroutines.flow.Flow

/**
 * The reports of each event: what its members report from the chat (#693), and what its organizer
 * reads and handles (#694). ViewModels depend on this interface, never on an implementation.
 *
 * Rules every implementation enforces:
 * - A user reports, in their own name, only what they can see: a message of a channel they can use.
 *   They cannot report themself, and the report copies the message as it is stored.
 * - A user reports a subject once until it is handled: reporting it again keeps the first report.
 * - Only the event's organizer reads its reports and handles them; nobody else, the reporter
 *   included, reads them. Handling a report deletes it, as the privacy policy keeps a report about
 *   someone only until it is handled, and nobody changes a report.
 * - A report is dated with the backend's time, never the phone's.
 *
 * [report] and [handle] are recorded on the phone at once, without waiting for the backend, so they
 * never block offline: the backend gets them once the phone is back online, even after the app was
 * closed.
 *
 * [openReports] fails with, and [report] and [handle] throw, a [ReportRepositoryException] when the
 * operation fails, except for the arguments the methods refuse themselves.
 */
interface ReportRepository {

  /**
   * Reports [subject] for [reason] in the name of the signed-in user, with the [details] they
   * added, trimmed as [reportDetails] does.
   *
   * Returns once the report is recorded on the phone, without waiting for the backend. A report the
   * backend refuses afterwards, such as a second one of the same subject or one of a message the
   * user can no longer see, is not thrown: it is told to the user through
   * [RefusedWrites][com.swent.shifter.model.RefusedWrites].
   *
   * @throws IllegalArgumentException if [subject] is about the signed-in user, or if [details] are
   *   too long; nothing is recorded.
   * @throws ReportRepositoryException.NotAllowed when nobody is signed in.
   * @throws ReportRepositoryException.Unknown for an id no document can have, such as an empty one.
   */
  suspend fun report(subject: ReportSubject, reason: ReportReason, details: String? = null)

  /**
   * Emits the open reports of [eventId], that is all of them since a handled one is deleted, the
   * most recent first, then again each time they change. Emits an empty list when there are none.
   * Offline, they are read from what this device has cached, and a report handled on this phone
   * leaves the list at once.
   *
   * A report this version of the app cannot read is left out, so it never hides the others. Its
   * reason is read as [ReportReason.OTHER] when it is one a later version added.
   *
   * The flow fails with a [ReportRepositoryException.NotAllowed] when the collector is not the
   * organizer of [eventId].
   */
  fun openReports(eventId: String): Flow<List<Report>>

  /**
   * Handles the reports [reportIds] of [eventId] by deleting them, all together, such as every
   * report of a message once the organizer dealt with it. They leave [openReports] at once.
   * Handling a report already handled does nothing, and no id writes nothing.
   *
   * Returns once the change is recorded on the phone, without waiting for the backend. One the
   * backend refuses afterwards, such as from someone who is not the organizer, is not thrown: the
   * reports come back in [openReports], and the refusal is told to the user through
   * [RefusedWrites][com.swent.shifter.model.RefusedWrites], once for the whole call.
   *
   * @throws ReportRepositoryException.Unknown for an id no document can have, such as an empty one;
   *   nothing is handled.
   */
  suspend fun handle(eventId: String, reportIds: Collection<String>)
}
