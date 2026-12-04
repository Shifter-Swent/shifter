// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.report

import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * In-memory [ReportRepository] for unit tests. Its flows are live: a report made or handled while a
 * test collects [openReports] is emitted right away, as Firestore applies it to the phone's cache
 * at once.
 *
 * Like the backend, it reports in the name of [currentUserId], refuses a report of oneself, keeps
 * the first report of a subject by the same user, and deletes a report once handled. It does not
 * know who organizes which event, so anyone can read and handle any report, and it does not check
 * the subject against a chat: a report is kept as it is made.
 *
 * @param currentUserId the signed-in user, or null when nobody is.
 * @param clock gives [Report.createdAt], as the backend's clock would.
 */
class FakeReportRepository(
    var currentUserId: String? = "user-1",
    failure: ReportRepositoryException? = null,
    private val clock: () -> Instant = { Instant.EPOCH },
) : ReportRepository {

  /** The reports by id, and the failure, in one flow, so a failure ends the flow. */
  private val state = MutableStateFlow(State(emptyMap(), failure))

  /**
   * When set, every call and every new collection throws it, to simulate a backend error. Setting
   * it while [openReports] is collected ends that flow with it too, like a failing listener.
   */
  var failure: ReportRepositoryException?
    get() = state.value.failure
    set(value) {
      state.update { it.copy(failure = value) }
    }

  /** Stores [report] as an open report, to set up a test. Ids are unique across events here. */
  fun add(report: Report) {
    state.update { it.copy(reports = it.reports + (report.id to report)) }
  }

  override suspend fun report(subject: ReportSubject, reason: ReportReason, details: String?) {
    val trimmed = reportDetails(details)
    val reporterId = currentUserId ?: throw ReportRepositoryException.NotAllowed()
    require(subject.reportedUserId != reporterId) { "A user cannot report themself" }
    failure?.let { throw it }
    val id = reportId(subject, reporterId)
    state.update {
      if (id in it.reports) it
      else
          it.copy(
              reports =
                  it.reports + (id to Report(id, subject, reporterId, reason, trimmed, clock()))
          )
    }
  }

  override fun openReports(eventId: String): Flow<List<Report>> =
      state
          .map { (reports, failure) ->
            failure?.let { throw it }
            reports.values.filter { it.subject.eventId == eventId }.sortedWith(MOST_RECENT_FIRST)
          }
          // A change in another event leaves this list as is: not emitted, like a Firestore
          // listener that only sees its own query.
          .distinctUntilChanged()

  override suspend fun handle(eventId: String, reportIds: Collection<String>) {
    failure?.let { throw it }
    state.update { current ->
      val ofTheEvent = reportIds.filter { current.reports[it]?.subject?.eventId == eventId }
      current.copy(reports = current.reports - ofTheEvent.toSet())
    }
  }

  private data class State(
      val reports: Map<String, Report>,
      val failure: ReportRepositoryException?,
  )

  private companion object {
    /** The order of [openReports], as the backend's: the most recent report first, then by id. */
    val MOST_RECENT_FIRST: Comparator<Report> =
        compareByDescending<Report> { it.createdAt }.thenBy { it.id }
  }
}
