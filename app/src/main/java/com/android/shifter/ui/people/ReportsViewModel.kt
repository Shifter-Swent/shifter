// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.people

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.report.Report
import com.swent.shifter.model.report.ReportReason
import com.swent.shifter.model.report.ReportRepository
import com.swent.shifter.model.report.ReportRepositoryException
import com.swent.shifter.model.report.ReportSubject
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.displayNames
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * One report of a [ReportedMessage].
 *
 * @property reporterName the reporter's public name, or null when they have none or it cannot be
 *   read.
 */
data class ReportEntry(
    val id: String,
    val reporterName: String?,
    val reason: ReportReason,
    val details: String?,
    val createdAt: Instant,
)

/**
 * A message reported, with all its open reports, as one card of the Reports tab: several people
 * reporting the same message make one card to handle, not several.
 *
 * @property message the message, as it was when it was first reported.
 * @property senderName the public name of who sent it, or null when they have none or it cannot be
 *   read.
 * @property teamName the name of the team whose channel it was sent in, or null for the general and
 *   admin channels, or when the team is gone or cannot be read.
 * @property reports its reports, the most recent first; never empty.
 */
data class ReportedMessage(
    val message: ReportSubject.Message,
    val senderName: String?,
    val teamName: String?,
    val reports: List<ReportEntry>,
) {

  /** The message's id, unique within its channel only: [message] identifies the card. */
  val messageId: String
    get() = message.messageId

  /** When it was last reported, which orders the cards. */
  val lastReportedAt: Instant
    get() = reports.first().createdAt

  /** The reasons given, the most given first, then the most recent: each one once. */
  val reasons: List<ReportReason>
    get() {
      val counts = reports.groupingBy { it.reason }.eachCount()
      // sortedByDescending is stable, so reasons given as often stay in the order of the reports.
      return reports.map { it.reason }.distinct().sortedByDescending { counts.getValue(it) }
    }
}

/**
 * What the organizer's Reports tab shows.
 *
 * @property messages the messages reported, the one reported last first.
 * @property isLoading whether the reports are being read for the first time, or again after a
 *   failure.
 * @property loadFailed whether the reports could not be read; Retry reads them again. Those shown
 *   before stay, unless the user was refused them.
 * @property dismissFailures how many dismissals failed since the organizer was last told, so each
 *   new failure is told again.
 */
data class ReportsUiState(
    val messages: List<ReportedMessage> = emptyList(),
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val dismissFailures: Int = 0,
)

/**
 * Lists, in real time, the open reports of the event [eventId] for its organizer, one card per
 * message reported, with the names of who sent it and who reported it, and dismisses them.
 *
 * Each name and team is read once, the first time it is needed, so the list shows with them; one
 * that could not be read is tried again the next time the reports change, and all of them are read
 * again on [load], so a retry shows a name changed or an account deleted since. Dismissing is
 * recorded on the phone at once, so the card leaves the list right away, also offline.
 */
class ReportsViewModel(
    private val eventId: String,
    private val reportRepository: ReportRepository,
    private val userRepository: UserRepository,
    private val teamRepository: TeamRepository,
) : ViewModel() {

  private val _uiState = MutableStateFlow(ReportsUiState())
  val uiState: StateFlow<ReportsUiState> = _uiState.asStateFlow()

  /** The names read so far, by uid; null for a profile that has no name. */
  private val names = mutableMapOf<String, String?>()

  /** The names of the teams read so far, by id; null for a team that is gone. */
  private val teamNames = mutableMapOf<String, String?>()

  private var loading: Job? = null

  init {
    load()
  }

  /** Starts listening to the reports, again after an error, reading every name again. */
  fun load() {
    loading?.cancel()
    names.clear()
    teamNames.clear()
    _uiState.update { it.copy(isLoading = true, loadFailed = false) }
    loading =
        reportRepository
            .openReports(eventId)
            .onEach { reports ->
              readNames(reports)
              readTeamNames(reports)
              _uiState.update { it.copy(messages = group(reports), isLoading = false) }
            }
            // Lets the cancellation of the listening through, unlike a try/catch. A refusal also
            // takes the reports away, which the user may no longer read; any other failure keeps
            // the ones shown.
            .catch { e ->
              _uiState.update {
                it.copy(
                    messages =
                        if (e is ReportRepositoryException.NotAllowed) emptyList() else it.messages,
                    isLoading = false,
                    loadFailed = true,
                )
              }
            }
            .launchIn(viewModelScope)
  }

  /**
   * Dismisses every report of [message], which leaves the list: the message stays in its channel,
   * and nobody is told. The card is found by the whole message, as [group] makes it, since an id is
   * unique within its channel only.
   */
  fun dismiss(message: ReportSubject.Message) {
    val reported = _uiState.value.messages.firstOrNull { it.message == message } ?: return
    viewModelScope.launch {
      try {
        reportRepository.handle(eventId, reported.reports.map { it.id })
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _uiState.update { it.copy(dismissFailures = it.dismissFailures + 1) }
      }
    }
  }

  /** Clears the failed dismissals once the organizer was told. */
  fun onDismissErrorShown() {
    _uiState.update { it.copy(dismissFailures = 0) }
  }

  /** Reads the names of the senders and reporters not read yet, or that could not be read. */
  private suspend fun readNames(reports: List<Report>) {
    val ids = reports.flatMap { listOf(it.subject.reportedUserId, it.reporterId) }
    names += userRepository.displayNames(ids.filter { it !in names })
  }

  /**
   * Reads, all in parallel, the names of the teams whose channels the messages were sent in, not
   * read yet. They run on the main thread like the rest of this ViewModel, so they can all fill
   * [teamNames].
   */
  private suspend fun readTeamNames(reports: List<Report>) = coroutineScope {
    reports
        .mapNotNull { it.message.channel as? ChatChannelId.Team }
        .map { it.teamId }
        .distinct()
        .filter { it !in teamNames }
        .map { teamId ->
          async {
            try {
              teamNames[teamId] = teamRepository.getTeam(eventId, teamId)?.name
            } catch (e: CancellationException) {
              throw e
            } catch (e: Exception) {
              // Left out, so it is tried again the next time the reports change.
            }
          }
        }
        .awaitAll()
  }

  /** One card per message, in the order of [reports], the most recent first. */
  private fun group(reports: List<Report>): List<ReportedMessage> =
      reports
          .groupBy { it.message }
          .map { (message, ofMessage) ->
            ReportedMessage(
                message = message,
                senderName = names[message.senderId],
                teamName = (message.channel as? ChatChannelId.Team)?.let { teamNames[it.teamId] },
                reports =
                    ofMessage.map {
                      ReportEntry(it.id, names[it.reporterId], it.reason, it.details, it.createdAt)
                    },
            )
          }

  /** What [this] report is about: only a message can be reported for now. */
  private val Report.message: ReportSubject.Message
    get() =
        when (val subject = subject) {
          is ReportSubject.Message -> subject
        }

  companion object {
    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments.
     */
    fun factory(
        eventId: String,
        reportRepository: ReportRepository,
        userRepository: UserRepository,
        teamRepository: TeamRepository,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer { ReportsViewModel(eventId, reportRepository, userRepository, teamRepository) }
    }
  }
}
