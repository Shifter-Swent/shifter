// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.people

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.chat.ChatRepository
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.network.Connectivity
import com.swent.shifter.model.report.Report
import com.swent.shifter.model.report.ReportReason
import com.swent.shifter.model.report.ReportRepository
import com.swent.shifter.model.report.ReportRepositoryException
import com.swent.shifter.model.report.ReportSubject
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.displayNames
import com.swent.shifter.ui.components.ActionFailure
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
 * @property canRemoveSender whether its sender can be removed from the event: not when the
 *   organizer sent it themself.
 * @property isHandling whether one of its actions is running, which disables them all.
 */
data class ReportedMessage(
    val message: ReportSubject.Message,
    val senderName: String?,
    val teamName: String?,
    val reports: List<ReportEntry>,
    val canRemoveSender: Boolean = true,
    val isHandling: Boolean = false,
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

/** What the organizer is told after acting on a report, once, in a Snackbar. */
sealed interface ReportNotice {
  /** The reports of a message could not be dismissed or closed, its message deleted or not. */
  data object DismissFailed : ReportNotice

  /** The message was deleted and its reports closed. */
  data object MessageDeleted : ReportNotice

  /** The message could not be deleted, nor its reports closed. */
  data object DeleteFailed : ReportNotice

  /** [name], or an unnamed member, was removed from the event, their message deleted and closed. */
  data class SenderRemoved(val name: String?) : ReportNotice

  /** [name], or an unnamed member, could not be removed from the event; nothing changed. */
  data class RemoveFailed(val name: String?) : ReportNotice

  /**
   * [name], or an unnamed member, is not in the event, having withdrawn, been removed already or
   * never been accepted: there is nobody to remove, but their message can still be deleted.
   */
  data class SenderGone(val name: String?) : ReportNotice
}

/**
 * A removal of [name], or of an unnamed member, that was not tried, as the phone is known to be
 * offline and the removal needs the backend (#1107); nothing changed.
 */
data class OfflineRemoval(val name: String?)

/** A [notice] waiting to be shown, with an [id] of its own, so two alike are told twice. */
data class QueuedNotice(val id: Long, val notice: ReportNotice)

/**
 * What the organizer's Reports tab shows.
 *
 * @property messages the messages reported, the one reported last first.
 * @property isLoading whether the reports are being read for the first time, or again after a
 *   failure.
 * @property loadFailed whether the reports could not be read; Retry reads them again. Those shown
 *   before stay, unless the user was refused them.
 * @property notices what to tell the organizer about their actions, the oldest first, each until it
 *   was shown, so a failure repeated is told again.
 * @property removalNeedsConnection the last removal of a sender not tried for lack of connection,
 *   until the screen has said it. Apart from [notices], so it is said at once rather than after
 *   them.
 */
data class ReportsUiState(
    val messages: List<ReportedMessage> = emptyList(),
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val notices: List<QueuedNotice> = emptyList(),
    val removalNeedsConnection: ActionFailure<OfflineRemoval>? = null,
)

/**
 * Lists, in real time, the open reports of the event [eventId] for its organizer, one card per
 * message reported, with the names of who sent it and who reported it, and handles them: dismisses
 * them, deletes the message, or removes its sender from the event.
 *
 * Each name and team is read once, the first time it is needed, so the list shows with them; one
 * that could not be read is tried again the next time the reports change, and all of them are read
 * again on [load], so a retry shows a name changed or an account deleted since. Dismissing is
 * recorded on the phone at once, so the card leaves the list right away, also offline, and so is
 * deleting a message; removing its sender waits for the backend, so it is not tried when
 * [connectivity] knows the phone is offline, and the organizer is told at once that it needs a
 * connection (#1107).
 *
 * @param currentUserId the signed-in organizer, who cannot remove themself from their event.
 */
class ReportsViewModel(
    private val eventId: String,
    private val reportRepository: ReportRepository,
    private val userRepository: UserRepository,
    private val teamRepository: TeamRepository,
    private val chatRepository: ChatRepository,
    private val membershipRequestRepository: MembershipRequestRepository,
    private val currentUserId: () -> String?,
    private val connectivity: Connectivity = Connectivity.UNKNOWN,
) : ViewModel() {

  private val _uiState = MutableStateFlow(ReportsUiState())
  val uiState: StateFlow<ReportsUiState> = _uiState.asStateFlow()

  /** The names read so far, by uid; null for a profile that has no name. */
  private val names = mutableMapOf<String, String?>()

  /** The names of the teams read so far, by id; null for a team that is gone. */
  private val teamNames = mutableMapOf<String, String?>()

  private var loading: Job? = null

  /** The messages whose action is running, which the cards show disabled. */
  private var handling = emptySet<ReportSubject.Message>()

  /** The id of the next notice. */
  private var nextNoticeId = 0L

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
    if (reported.isHandling) return
    viewModelScope.launch {
      try {
        reportRepository.handle(eventId, reported.reports.map { it.id })
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        tell(ReportNotice.DismissFailed)
      }
    }
  }

  /**
   * Deletes [message] for everyone, who then see it removed in its channel, and closes its reports.
   * Both are recorded on the phone at once; when they cannot be, the report stays open.
   */
  fun deleteMessage(message: ReportSubject.Message) {
    val reported = _uiState.value.messages.firstOrNull { it.message == message } ?: return
    if (reported.isHandling) return
    handle(message) { tell(deleteAndClose(reported) ?: ReportNotice.MessageDeleted) }
  }

  /**
   * Removes the sender of [message] from the event, as rejecting their request does, then deletes
   * the message and closes its reports. When the removal fails, nothing changes; when only the
   * deletion does, the card stays, so the message can still be deleted. Only a participant is
   * removed: a sender with no request, or one not accepted, is not in the event, so the organizer
   * is told, and the card stays for its other actions.
   */
  fun removeSender(message: ReportSubject.Message) {
    val reported = _uiState.value.messages.firstOrNull { it.message == message } ?: return
    if (reported.isHandling || !reported.canRemoveSender) return
    if (connectivity.isKnownOffline()) {
      // Trying again cannot help before the connection is back.
      val failure = ActionFailure(OfflineRemoval(reported.senderName), retryable = false)
      _uiState.update { it.copy(removalNeedsConnection = failure) }
      return
    }
    handle(message) {
      try {
        val request = membershipRequestRepository.getMembershipRequest(eventId, message.senderId)
        if (request == null || request.status != MembershipRequestStatus.ACCEPTED) {
          tell(ReportNotice.SenderGone(reported.senderName))
          return@handle
        }
        membershipRequestRepository.reject(eventId, message.senderId)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        tell(ReportNotice.RemoveFailed(reported.senderName))
        return@handle
      }
      // They are removed all the same: told so, then of the step left undone, if any.
      tell(ReportNotice.SenderRemoved(reported.senderName))
      deleteAndClose(reported)?.let(::tell)
    }
  }

  /** Forgets the removal not tried offline once the organizer was told of it. */
  fun onRemovalNeedsConnectionShown() {
    _uiState.update { it.copy(removalNeedsConnection = null) }
  }

  /** Forgets the oldest notice once the organizer was told of it. */
  fun onNoticeShown() {
    _uiState.update { it.copy(notices = it.notices.drop(1)) }
  }

  /**
   * Deletes the message of [reported] in its channel, then closes all its reports. Returns the
   * notice of the step that failed, or null once both are done: a message deleted whose reports
   * could not be closed only needs them dismissed, as deleting it again changes nothing.
   */
  private suspend fun deleteAndClose(reported: ReportedMessage): ReportNotice? {
    try {
      chatRepository.remove(reported.message.channel, reported.messageId)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      return ReportNotice.DeleteFailed
    }
    try {
      reportRepository.handle(eventId, reported.reports.map { it.id })
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      return ReportNotice.DismissFailed
    }
    return null
  }

  /** Runs [action] on [message], its card disabled meanwhile. */
  private fun handle(message: ReportSubject.Message, action: suspend () -> Unit) {
    setHandling(handling + message)
    viewModelScope.launch {
      try {
        action()
      } finally {
        setHandling(handling - message)
      }
    }
  }

  /** Changes only the flag of the cards shown, which keeps them as they are otherwise. */
  private fun setHandling(messages: Set<ReportSubject.Message>) {
    handling = messages
    _uiState.update { state ->
      state.copy(messages = state.messages.map { it.copy(isHandling = it.message in handling) })
    }
  }

  private fun tell(notice: ReportNotice) {
    val queued = QueuedNotice(nextNoticeId++, notice)
    _uiState.update { it.copy(notices = it.notices + queued) }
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
                canRemoveSender = message.senderId != currentUserId(),
                isHandling = message in handling,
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
     * arguments. It takes the event's repositories and the connectivity out of [repositories].
     */
    fun factory(
        eventId: String,
        repositories: RepositoryProvider,
        currentUserId: () -> String?,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        ReportsViewModel(
            eventId,
            repositories.reportRepository,
            repositories.userRepository,
            repositories.teamRepository,
            repositories.chatRepository,
            repositories.membershipRequestRepository,
            currentUserId,
            repositories.connectivity,
        )
      }
    }
  }
}
