// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.block.BlockRepository
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.chat.ChatMessage
import com.swent.shifter.model.chat.ChatRepository
import com.swent.shifter.model.chat.ChatRepositoryException
import com.swent.shifter.model.chat.ChatRules
import com.swent.shifter.model.chat.ReadMarkerRepository
import com.swent.shifter.model.chat.countUnread
import com.swent.shifter.model.network.Connectivity
import com.swent.shifter.model.report.ReportReason
import com.swent.shifter.model.report.ReportRepository
import com.swent.shifter.model.report.ReportRules
import com.swent.shifter.model.report.ReportSubject
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.displayNames
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why the channel shows an error. The screen turns each into a translated message. */
enum class ChatError {
  OFFLINE,

  /**
   * The user may not read the channel, for instance after being removed from its team or the event,
   * or no longer managing a team in the admin channel.
   */
  NOT_ALLOWED,
  UNEXPECTED,
}

/**
 * A message as the channel shows it.
 *
 * @property senderId the user id of the sender, which gives them their tint.
 * @property senderName the sender's public name, or null when it could not be loaded.
 * @property sentAt when it was sent, or null for a message not yet in the channel.
 * @property isPending whether it is sent by the user and not confirmed by the server yet.
 * @property isAnnouncement whether it was sent as an announcement, to stand out from the others.
 * @property isRemoved whether the organizer removed it: it has no [text], and shows that a message
 *   was removed instead.
 */
data class ChatMessageItem(
    val id: String,
    val text: String,
    val senderId: String,
    val senderName: String?,
    val sentAt: Instant?,
    val isMine: Boolean,
    val isPending: Boolean = false,
    val isAnnouncement: Boolean = false,
    val isRemoved: Boolean = false,
) {
  /**
   * Whether the user can act on it, by long-pressing it: only someone else's message, once in the
   * channel, and not once removed.
   */
  val hasActions: Boolean
    get() = !isMine && !isPending && !isRemoved
}

/**
 * What the user is doing with someone else's message they long-pressed: its actions, then the
 * confirmation of the one chosen.
 */
sealed interface MessageAction {
  /** The message long-pressed. */
  val message: ChatMessageItem

  /** The sheet of the actions on [message]. */
  data class Menu(override val message: ChatMessageItem) : MessageAction

  /**
   * The confirmation of blocking the sender of [message].
   *
   * @property failed whether the block could not be recorded; the dialog stays, with the error.
   */
  data class ConfirmBlock(override val message: ChatMessageItem, val failed: Boolean = false) :
      MessageAction

  /**
   * The report of [message] being written.
   *
   * @property reason why it is reported, or null until the user chooses.
   * @property details what the user adds, as typed.
   * @property failed whether the report could not be recorded; the dialog stays, with the error.
   */
  data class Report(
      override val message: ChatMessageItem,
      val reason: ReportReason? = null,
      val details: String = "",
      val failed: Boolean = false,
  ) : MessageAction {
    /** Whether the details are short enough to be sent, once trimmed. */
    val detailsFit: Boolean
      get() = details.trim().length <= ReportRules.MAX_DETAILS_LENGTH

    /** Whether the report can be sent: a reason is chosen and the details fit. */
    val canSend: Boolean
      get() = reason != null && detailsFit
  }
}

/** What the channel tells the user once, in a Snackbar, until it is shown. */
sealed interface ChatNotice {
  /** The public name of the person it is about, or null when it could not be loaded. */
  val name: String?

  /** [userId] is blocked and their messages are hidden; the Snackbar offers to undo it. */
  data class Blocked(val userId: String, override val name: String?) : ChatNotice

  /** The block of someone could not be undone, so their messages stay hidden. */
  data class UnblockFailed(override val name: String?) : ChatNotice

  /** The message [messageId] is reported, for the event's organizer to review. */
  data class ReportSent(val messageId: String) : ChatNotice {
    override val name: String?
      get() = null
  }
}

/**
 * What a channel shows: a team's, or one of the event's.
 *
 * @property draft the text being typed, not yet sent.
 * @property sendFailed whether a message could not be sent since the draft last changed; its text
 *   is back in [draft].
 * @property canAnnounce whether the user may send announcements in the channel: manages the team,
 *   or organizes the event in its general and admin channels. The backend still decides: this only
 *   shows the option.
 * @property asAnnouncement whether [draft] is to be sent as an announcement.
 * @property announcementRefused whether an announcement was refused since the draft last changed;
 *   its text is back in [draft], as an announcement when it came back to an empty draft.
 * @property announcementNeedsConnection whether an announcement could not be sent for lack of a
 *   connection since the draft last changed (#823): its text is in [draft], as for a refusal.
 * @property isAnnouncing whether an announcement is being sent, until the backend took it or it
 *   failed: nothing else can be sent meanwhile, so tapping Send again cannot post it twice.
 * @property teamName the name of the team, in a team's channel once its team is read; null before,
 *   when it cannot be read, and in the event's channels.
 * @property action what the user is doing with a message they long-pressed, or null.
 * @property notice what to tell the user once, or null.
 * @property readUpTo how far the user had read the channel when they opened it, the marker of
 *   [ReadMarkerRepository] read before anything is marked as read; null when they never read it on
 *   this phone, or when it could not be read. It stays the same while the channel is open, so the
 *   unread messages keep their place even once marked as read.
 * @property unreadOnOpen how many messages were unread when the channel opened, as [countUnread]
 *   counts them from [readUpTo] among those sent before it opened: 0 without a [readUpTo], and
 *   until it is read. It does not grow with the messages that arrive while the user reads, but a
 *   message sent before the channel opened still counts when it is listed late, after a list from
 *   the phone's cache.
 */
data class ChatUiState(
    val messages: List<ChatMessageItem> = emptyList(),
    val isLoading: Boolean = true,
    val error: ChatError? = null,
    val draft: String = "",
    val sendFailed: Boolean = false,
    val canAnnounce: Boolean = false,
    val asAnnouncement: Boolean = false,
    val announcementRefused: Boolean = false,
    val announcementNeedsConnection: Boolean = false,
    val isAnnouncing: Boolean = false,
    val teamName: String? = null,
    val action: MessageAction? = null,
    val notice: ChatNotice? = null,
    val readUpTo: Instant? = null,
    val unreadOnOpen: Int = 0,
) {
  /**
   * Whether [draft] can be sent: not blank, not too long, once the channel is listed and while the
   * user may still post in it, and no announcement is being sent.
   */
  val canSend: Boolean
    get() =
        !isLoading &&
            !isAnnouncing &&
            error != ChatError.NOT_ALLOWED &&
            draft.isNotBlank() &&
            draft.trim().length <= ChatRules.MAX_TEXT_LENGTH
}

/**
 * Shows the chat [channel] in real time, a team's or one of the event's, with the senders' names,
 * and sends the user's messages.
 *
 * A message is shown pending until the server has confirmed it, as [ChatMessage.pending] says once
 * the channel lists it, even for one queued before the channel was opened. Until the channel lists
 * it, a message sent is shown from what was sent.
 *
 * When [ChatRepository.send] gives up waiting, typically offline, the message is not confirmed but
 * still queued, and the backend gets it once the connection is back: it stays pending until the
 * backend answers, and its text is not given back meanwhile, since sending it again would post it
 * twice. A message the backend refuses, at once or once back online (#860), such as from someone
 * removed from the team meanwhile, was not sent: its text goes back into the draft, as an
 * announcement if it was one, so a refused announcement is never posted as a normal message without
 * the user seeing it. An announcement is never kept on the phone, as its members are read from the
 * backend to notify them (#823): when [connectivity] knows the phone is offline, it is not tried,
 * and when the backend cannot be reached for them, it is not sent; either way its text stays in the
 * draft, and the user is told it needs a connection. Under a draft the user already typed, or
 * another text given back, it is added on a new line, so none is lost, and it never makes the draft
 * an announcement. An answer that comes once the screen is closed is lost with it.
 *
 * The messages of the people the user blocked are hidden, announcements included. A long press on
 * someone else's message opens its actions, from which the user reports it or blocks its sender. A
 * report is recorded on the phone at once, offline too, and reaches the organizer once online.
 *
 * The channel is marked as read up to its latest confirmed message once it is shown, then on each
 * new message, but only while the chat is on screen and the bottom of the list is visible: a
 * message that arrives while the app is in the background, while another screen covers the chat or
 * while the user has scrolled up is not seen yet, and is marked as read once they see it. A pending
 * message only has an estimated `sentAt`, so it never moves the marker. Before marking anything,
 * the marker is read once into [ChatUiState.readUpTo], which says where the user had stopped, and
 * the messages unread then are counted into [ChatUiState.unreadOnOpen].
 *
 * @param asOrganizer whether the user opened the channel as the event's organizer, the only one who
 *   may announce in its general and admin channels.
 * @param connectivity says whether the phone is known to be offline, when an announcement is not
 *   tried.
 * @param clock gives the time the channel is opened at, which ends the messages counted as unread.
 * @param currentUserId returns the signed-in user's id, or null when nobody is signed in.
 */
class ChatViewModel(
    private val channel: ChatChannelId,
    private val asOrganizer: Boolean,
    private val chatRepository: ChatRepository,
    private val userRepository: UserRepository,
    private val teamRepository: TeamRepository,
    private val blockRepository: BlockRepository,
    private val reportRepository: ReportRepository,
    private val readMarkerRepository: ReadMarkerRepository,
    private val connectivity: Connectivity = Connectivity.UNKNOWN,
    clock: () -> Instant = Instant::now,
    private val currentUserId: () -> String?,
) : ViewModel() {

  /**
   * A message being sent, with the ids of the messages already listed when it was sent: the message
   * of the channel it stands for is a new one.
   */
  private class Sending(
      val localId: Int,
      val text: String,
      val announcement: Boolean,
      val knownIds: Set<String>,
  )

  private val _uiState = MutableStateFlow(ChatUiState())
  val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

  private var received: List<ChatMessage> = emptyList()
  private var sending: List<Sending> = emptyList()
  private var nextLocalId = 0

  /** The ids of the people the user blocked, whose messages are hidden. */
  private var blocked: Set<String> = emptySet()

  /** The names loaded so far, by uid; null for a profile that has no name. */
  private val names = mutableMapOf<String, String?>()

  /** The senders whose name was asked for, loaded or not: each is read once per [load]. */
  private val requested = mutableSetOf<String>()

  private var loading: Job? = null

  /**
   * Whether the bottom of the list is visible, as the screen says; null until it does, and again
   * once messages are found unread, since the list then moves up to the divider above them.
   */
  private var bottomVisible: Boolean? = null

  /** Whether the chat is on screen, as the screen says; until it does, it is. */
  private var shown = true

  /** The marker last moved by this screen, so the same one is not written again. */
  private var marked: Instant? = null

  /**
   * When the channel was opened: the messages sent after it are not counted as unread. It is the
   * phone's time, while a message is dated by the server's, so a phone ahead or behind moves the
   * cut by as much.
   */
  private val openedAt: Instant = clock()

  /** Whether the marker was read into [ChatUiState.readUpTo], or found unreadable. */
  private var readUpToKnown = false

  /**
   * Reads the marker once, before anything is marked as read: afterwards it no longer says where
   * the user had stopped. A marker that cannot be read is no reason for an error: it is null.
   */
  private val markerRead: Job = viewModelScope.launch {
    val upTo =
        currentUserId()?.let { me ->
          readMarkerRepository
              .lastRead(me, channel)
              .catch { emit(null) } // NOSONAR: only SharedFlow.catch is deprecated (S1874)
              .first()
        }
    _uiState.update { it.copy(readUpTo = upTo) }
    readUpToKnown = true
    countUnreadOnOpen()
  }

  init {
    load()
    loadTeam()
  }

  /** Starts listening to the channel, again after an error. */
  fun load() {
    loading?.cancel()
    // A name that failed to load is tried again.
    requested.retainAll(names.keys)
    _uiState.update { it.copy(isLoading = true, error = null) }
    loading = viewModelScope.launch {
      try {
        // Together, so the messages show only once the people blocked are known: a blocked
        // sender's message is never shown, even for a moment.
        combine(chatRepository.messages(channel), blockedIds()) { messages, ids -> messages to ids }
            .collect { (messages, ids) ->
              received = messages
              blocked = ids
              // A message the backend confirmed is sent, even after send gave up waiting. Kept, it
              // would show up again as being sent once the channel only lists newer messages.
              val listed = listed(currentUserId())
              sending = sending.filterNot { listed[it]?.pending == false }
              show(isLoading = false)
              countUnreadOnOpen()
              markRead()
              loadNames(messages.filter { it.senderId !in ids })
            }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        val error =
            when (e) {
              is ChatRepositoryException.Unavailable -> ChatError.OFFLINE
              is ChatRepositoryException.NotAllowed -> ChatError.NOT_ALLOWED
              else -> ChatError.UNEXPECTED
            }
        if (error == ChatError.NOT_ALLOWED) {
          // Access is lost: the messages already shown must not stay readable, nor those being
          // sent.
          received = emptyList()
          sending = emptyList()
          show()
        }
        _uiState.update { it.copy(isLoading = false, error = error) }
      }
    }
  }

  /**
   * Counts the messages that were unread when the channel opened, once the marker is read, and
   * again on each list: the first one may come from the phone's cache, without the messages the
   * server lists next. Only those sent before [openedAt] count, so the count does not grow while
   * the user reads.
   */
  private fun countUnreadOnOpen() {
    if (!readUpToKnown) return
    val upTo = _uiState.value.readUpTo ?: return
    val me = currentUserId() ?: return
    val beforeOpening = received.filterNot { it.sentAt.isAfter(openedAt) }
    val count = countUnread(beforeOpening, me, upTo, blocked)
    // What the screen said before is from before the move to the divider: it says it again after.
    if (count > 0 && _uiState.value.unreadOnOpen == 0) bottomVisible = null
    _uiState.update { it.copy(unreadOnOpen = count) }
  }

  /**
   * Tells whether the bottom of the list is [visible]. Going back to it marks the channel as read,
   * up to the messages that arrived meanwhile.
   */
  fun onBottomVisibleChange(visible: Boolean) {
    bottomVisible = visible
    markRead()
  }

  /**
   * Tells whether the chat is [shown], false while the app is in the background or another screen
   * covers it. Coming back to it marks the channel as read, up to the messages that arrived
   * meanwhile.
   */
  fun onShownChange(shown: Boolean) {
    this.shown = shown
    markRead()
  }

  /**
   * Marks the channel as read up to its latest confirmed message, while the chat is shown and the
   * bottom of the list is visible. Until the screen says whether it is, it is taken as visible,
   * unless messages were unread: the chat then opens on the divider above them, and the user has
   * not read them yet. A failure is ignored: the chat goes on, and the next call moves the marker.
   */
  private fun markRead() {
    val me = currentUserId() ?: return
    val upTo = received.filterNot { it.pending }.maxOfOrNull { it.sentAt } ?: return
    if (!shown || bottomVisible == false || upTo == marked) return
    viewModelScope.launch {
      // The unread messages are counted once the marker is read.
      markerRead.join()
      if (!(bottomVisible ?: (_uiState.value.unreadOnOpen == 0))) return@launch
      try {
        readMarkerRepository.markRead(me, channel, upTo)
        marked = upTo
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // Ignored: the marker only stays behind until the next call.
      }
    }
  }

  /**
   * The ids of the people the user blocked, again each time they change. When they cannot be read,
   * the last ones read stay: the channel still shows, and a sender blocked before is not shown
   * again.
   */
  private fun blockedIds(): Flow<Set<String>> {
    val me = currentUserId() ?: return flowOf(emptySet())
    return blockRepository
        .blocked(me)
        .map { people -> people.map { it.userId }.toSet() }
        .catch { emit(blocked) }
  }

  /**
   * Opens the actions on the message [messageId], if the user [can act on it]
   * [ChatMessageItem.hasActions].
   */
  fun openActions(messageId: String) {
    val message = _uiState.value.messages.firstOrNull { it.id == messageId } ?: return
    if (!message.hasActions) return
    _uiState.update { it.copy(action = MessageAction.Menu(message)) }
  }

  /** Closes the actions, or the confirmation of the one chosen, without doing anything. */
  fun dismissAction() {
    _uiState.update { it.copy(action = null) }
  }

  /** Asks the user to confirm blocking the sender of the message whose actions are open. */
  fun askToBlock() {
    val menu = _uiState.value.action as? MessageAction.Menu ?: return
    _uiState.update { it.copy(action = MessageAction.ConfirmBlock(menu.message)) }
  }

  /**
   * Blocks the sender of the message being confirmed: their messages leave every channel, and the
   * user is told, with the option to undo it. When the block cannot be recorded, the confirmation
   * stays, with the error.
   *
   * The messages are hidden here too, not only once the list of the people blocked changes: that
   * list stops following them after it failed to load, and the block must still hide them.
   */
  fun block() {
    val confirm = _uiState.value.action as? MessageAction.ConfirmBlock ?: return
    val sender = confirm.message
    launchAsMe(onFailure = { it.copy(action = confirm.copy(failed = true)) }) { me ->
      blockRepository.block(me, sender.senderId)
      blocked = blocked + sender.senderId
      show()
      _uiState.update {
        it.copy(action = null, notice = ChatNotice.Blocked(sender.senderId, sender.senderName))
      }
    }
  }

  /** Asks the user why they report the message whose actions are open. */
  fun askToReport() {
    val menu = _uiState.value.action as? MessageAction.Menu ?: return
    _uiState.update { it.copy(action = MessageAction.Report(menu.message)) }
  }

  /** Chooses why the message is reported. */
  fun onReportReasonChange(reason: ReportReason) {
    updateReport { it.copy(reason = reason) }
  }

  /** Changes the details the user adds to the report. */
  fun onReportDetailsChange(details: String) {
    updateReport { it.copy(details = details) }
  }

  /** Changes the report being written with [change], which clears its error. */
  private fun updateReport(change: (MessageAction.Report) -> MessageAction.Report) {
    _uiState.update { state ->
      val report = state.action as? MessageAction.Report ?: return@update state
      state.copy(action = change(report).copy(failed = false))
    }
  }

  /**
   * Sends the report being written, if it [can be sent][MessageAction.Report.canSend], with the
   * message as the channel stores it, which the backend checks. It is recorded on the phone without
   * waiting for the backend, so offline too the user is told at once, and the message stays. When
   * it cannot be recorded, the dialog stays, with the error.
   */
  fun sendReport() {
    val report = _uiState.value.action as? MessageAction.Report ?: return
    val reason = report.reason ?: return
    val message = received.firstOrNull { it.id == report.message.id }
    if (!report.detailsFit || message == null || message.removed) return
    launchAsMe(onFailure = { it.copy(action = report.copy(failed = true)) }) {
      reportRepository.report(ReportSubject.Message(channel, message), reason, report.details)
      _uiState.update { it.copy(action = null, notice = ChatNotice.ReportSent(message.id)) }
    }
  }

  /**
   * Unblocks [userId], blocked a moment ago, whose messages show again, here too for the same
   * reason as [block].
   */
  fun unblock(userId: String) {
    launchAsMe(onFailure = { it.copy(notice = ChatNotice.UnblockFailed(names[userId])) }) { me ->
      blockRepository.unblock(me, userId)
      blocked = blocked - userId
      show()
    }
  }

  /**
   * Runs [action] for the signed-in user; when nobody is signed in or it fails, changes the state
   * with [onFailure].
   */
  private fun launchAsMe(
      onFailure: (ChatUiState) -> ChatUiState,
      action: suspend (me: String) -> Unit,
  ) {
    viewModelScope.launch {
      try {
        action(currentUserId() ?: error("Nobody is signed in"))
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _uiState.update(onFailure)
      }
    }
  }

  /** Clears [notice] once shown, unless another one replaced it meanwhile. */
  fun onNoticeShown(notice: ChatNotice) {
    _uiState.update { if (it.notice == notice) it.copy(notice = null) else it }
  }

  fun onDraftChange(text: String) {
    _uiState.update { it.withoutSendErrors().copy(draft = text) }
  }

  /** Chooses whether to send the draft as an announcement; ignored without the right to. */
  fun onAnnouncementChange(asAnnouncement: Boolean) {
    if (!_uiState.value.canAnnounce) return
    _uiState.update {
      it.copy(
          asAnnouncement = asAnnouncement,
          announcementRefused = false,
          announcementNeedsConnection = false,
      )
    }
  }

  /** Sends the draft, if it [can be sent][ChatUiState.canSend]. */
  fun send() {
    val state = _uiState.value
    if (!state.canSend) return
    val text = state.draft.trim()
    val announcement = state.canAnnounce && state.asAnnouncement
    if (announcement && connectivity.isKnownOffline()) {
      // Not shown as being sent, since it cannot be: the draft stays as it is.
      _uiState.update { it.withoutSendErrors().copy(announcementNeedsConnection = true) }
      return
    }
    val message = Sending(nextLocalId++, text, announcement, received.map { it.id }.toSet())
    sending = sending + message
    // The option is chosen again for each message, so the next one is not announced by mistake.
    _uiState.update {
      it.withoutSendErrors().copy(draft = "", asAnnouncement = false, isAnnouncing = announcement)
    }
    show()
    viewModelScope.launch {
      try {
        val answer = chatRepository.send(channel, text, announcement)
        // The backend took it: what is left is waiting for its confirmation.
        if (announcement) _uiState.update { it.copy(isAnnouncing = false) }
        // Offline, send gives up waiting but its answer comes once back online: until then the
        // message stays pending, and is not offered to be sent again.
        answer.await()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (announcement) _uiState.update { it.copy(isAnnouncing = false) }
        // Not sent, at once or once back online (#860): Firestore took the message back either way.
        // Given back even once the channel is no longer readable, since it is the user's text.
        giveBack(message, SendFailure.of(e, announcement))
      }
      sending = sending - message
      show()
    }
  }

  /**
   * Gives back a [message] that was not sent: as the draft, as it was, or under the draft already
   * there, typed by the user or given back before, on a new line. Several messages refused once
   * back online come back together, so none is lost (#860). Added under a draft, it keeps the
   * draft's option only if it was an announcement too, and all the failures stay shown.
   *
   * @param failure why it was not sent, which the screen says.
   */
  private fun giveBack(message: Sending, failure: SendFailure) {
    _uiState.update {
      val shown =
          if (it.draft.isBlank()) {
            it.withoutSendErrors().copy(draft = message.text, asAnnouncement = message.announcement)
          } else {
            // Not trimmed, so the cursor of a user still typing stays where it was.
            it.copy(
                draft = it.draft + "\n" + message.text,
                asAnnouncement = it.asAnnouncement && message.announcement,
            )
          }
      when (failure) {
        SendFailure.FAILED -> shown.copy(sendFailed = true)
        SendFailure.REFUSED -> shown.copy(announcementRefused = true)
        SendFailure.NEEDS_CONNECTION -> shown.copy(announcementNeedsConnection = true)
      }
    }
    // In a team's channel, the manager may have been replaced meanwhile: without the right any
    // more, the option goes, so the same announcement is not refused again and again.
    if (failure == SendFailure.REFUSED) loadTeam()
  }

  /**
   * Shows the option to the event's organizer in its general and admin channels. In a team's
   * channel, reads the team: its name, and whether the user manages it, the only one who may
   * announce there. A team that cannot be read leaves the option hidden and the name unknown.
   */
  private fun loadTeam() {
    val team = channel as? ChatChannelId.Team
    if (team == null) {
      showAnnounceRight(asOrganizer)
      return
    }
    viewModelScope.launch {
      val read =
          try {
            teamRepository.getTeam(team.eventId, team.teamId)
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            null
          }
      val me = currentUserId()
      // A name already read stays when the team cannot be read again.
      if (read != null) _uiState.update { it.copy(teamName = read.name) }
      showAnnounceRight(me != null && read?.managerId == me)
    }
  }

  private fun showAnnounceRight(canAnnounce: Boolean) {
    // Without the right, nothing may stay chosen as an announcement.
    _uiState.update {
      it.copy(canAnnounce = canAnnounce, asAnnouncement = canAnnounce && it.asAnnouncement)
    }
  }

  /**
   * Loads, in parallel and apart from the messages, the names of the senders not asked for yet,
   * then shows them, so that a slow profile read does not hold the next messages back.
   */
  private fun loadNames(messages: List<ChatMessage>) {
    val unknown = messages.map { it.senderId }.distinct().filter { it !in requested }
    if (unknown.isEmpty()) return
    requested += unknown
    viewModelScope.launch {
      names += userRepository.displayNames(unknown)
      show()
    }
  }

  /**
   * The message of the channel that each message being sent stands for, once the channel lists it:
   * the first new one of [me] with the same text and kind, each listed message standing for one at
   * most.
   */
  private fun listed(me: String?): Map<Sending, ChatMessage> {
    val waiting = sending.toMutableList()
    return buildMap {
      for (message in received) {
        if (message.senderId != me) continue
        val match =
            waiting.firstOrNull {
              it.text == message.text &&
                  it.announcement == message.announcement &&
                  message.id !in it.knownIds
            } ?: continue
        waiting -= match
        put(match, message)
      }
    }
  }

  private fun show(isLoading: Boolean = _uiState.value.isLoading) {
    val me = currentUserId()
    val listed = listed(me)
    val unblocked = received.filter { it.senderId !in blocked }
    val items = unblocked.map { message ->
      val mine = message.senderId == me
      ChatMessageItem(
          id = message.id,
          text = message.text,
          senderId = message.senderId,
          senderName = names[message.senderId],
          sentAt = message.sentAt,
          isMine = mine,
          // As the backend says: still queued, also after send gave up or from a previous visit.
          isPending = mine && message.pending,
          // Its announcement went with its text: it shows as any removed message.
          isAnnouncement = message.announcement && !message.removed,
          isRemoved = message.removed,
      )
    }
    // The messages being sent that the channel does not list yet.
    val notListed =
        sending
            .filter { it !in listed }
            .map {
              ChatMessageItem(
                  id = "sending_${it.localId}",
                  text = it.text,
                  senderId = me.orEmpty(),
                  senderName = me?.let { uid -> names[uid] },
                  sentAt = null,
                  isMine = true,
                  isPending = true,
                  isAnnouncement = it.announcement,
              )
            }
    val shown = items + notListed
    _uiState.update { state ->
      // The actions close with their message, once it is hidden, removed or no longer in the
      // channel.
      val action =
          state.action?.takeIf { open -> shown.any { it.id == open.message.id && !it.isRemoved } }
      state.copy(messages = shown, isLoading = isLoading, action = action)
    }
  }

  companion object {
    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments.
     */
    fun factory(
        channel: ChatChannelId,
        asOrganizer: Boolean,
        repositories: RepositoryProvider,
        currentUserId: () -> String?,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        ChatViewModel(
            channel,
            asOrganizer,
            repositories.chatRepository,
            repositories.userRepository,
            repositories.teamRepository,
            repositories.blockRepository,
            repositories.reportRepository,
            repositories.readMarkerRepository,
            repositories.connectivity,
            currentUserId = currentUserId,
        )
      }
    }
  }
}

/** Why a message was not sent, which the chat says above the field. */
private enum class SendFailure {
  /** Any failure but those below: the message can be sent again. */
  FAILED,

  /** An announcement the user may not make here. */
  REFUSED,

  /** An announcement that could not reach the backend to read its members (#823). */
  NEEDS_CONNECTION;

  companion object {
    /** The failure of a message, an [announcement] or not, that failed with [e]. */
    fun of(e: Exception, announcement: Boolean): SendFailure =
        when {
          !announcement -> FAILED
          e is ChatRepositoryException.NotAllowed -> REFUSED
          e is ChatRepositoryException.NeedsConnection -> NEEDS_CONNECTION
          else -> FAILED
        }
  }
}

/** This state without any error of a message not sent, as once the draft or its option changes. */
private fun ChatUiState.withoutSendErrors(): ChatUiState =
    copy(sendFailed = false, announcementRefused = false, announcementNeedsConnection = false)
