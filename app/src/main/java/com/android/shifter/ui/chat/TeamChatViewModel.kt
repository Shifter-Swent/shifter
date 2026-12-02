// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.chat.ChatMessage
import com.swent.shifter.model.chat.ChatRepository
import com.swent.shifter.model.chat.ChatRepositoryException
import com.swent.shifter.model.chat.ChatRules
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.displayNames
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why the channel shows an error. The screen turns each into a translated message. */
enum class ChatError {
  OFFLINE,

  /** The user may not read the channel, for instance after being removed from the team. */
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
)

/**
 * What the team channel shows.
 *
 * @property draft the text being typed, not yet sent.
 * @property sendFailed whether the last message could not be sent; its text is back in [draft].
 * @property canAnnounce whether the user may send announcements in the channel: manages the team,
 *   or organizes the event in its general and admin channels. The backend still decides: this only
 *   shows the option.
 * @property asAnnouncement whether [draft] is to be sent as an announcement.
 * @property announcementRefused whether the last announcement was refused; its text is back in
 *   [draft], still as an announcement.
 * @property teamName the name of the team, in a team's channel once its team is read; null before,
 *   when it cannot be read, and in the event's channels.
 */
data class TeamChatUiState(
    val messages: List<ChatMessageItem> = emptyList(),
    val isLoading: Boolean = true,
    val error: ChatError? = null,
    val draft: String = "",
    val sendFailed: Boolean = false,
    val canAnnounce: Boolean = false,
    val asAnnouncement: Boolean = false,
    val announcementRefused: Boolean = false,
    val teamName: String? = null,
) {
  /**
   * Whether [draft] can be sent: not blank, not too long, once the channel is listed and while the
   * user may still post in it.
   */
  val canSend: Boolean
    get() =
        !isLoading &&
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
 * When [ChatRepository.send] gives up with [ChatRepositoryException.Unavailable], the message is
 * not confirmed but still queued, and the backend sends it once the connection is back: it stays
 * pending until the channel lists it confirmed, and its text is not given back, since sending it
 * again would post it twice. If the backend refuses it once online, such as from someone removed
 * from the team meanwhile, it is never listed and stays pending (#860). Any other failure means it
 * was not sent: its text goes back into the draft, as an announcement if it was one, so a refused
 * announcement is never posted as a normal message without the user seeing it.
 *
 * @param asOrganizer whether the user opened the channel as the event's organizer, the only one who
 *   may announce in its general and admin channels.
 * @param currentUserId returns the signed-in user's id, or null when nobody is signed in.
 */
class TeamChatViewModel(
    private val channel: ChatChannelId,
    private val asOrganizer: Boolean,
    private val chatRepository: ChatRepository,
    private val userRepository: UserRepository,
    private val teamRepository: TeamRepository,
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

  private val _uiState = MutableStateFlow(TeamChatUiState())
  val uiState: StateFlow<TeamChatUiState> = _uiState.asStateFlow()

  private var received: List<ChatMessage> = emptyList()
  private var sending: List<Sending> = emptyList()
  private var nextLocalId = 0

  /** The names loaded so far, by uid; null for a profile that has no name. */
  private val names = mutableMapOf<String, String?>()

  /** The senders whose name was asked for, loaded or not: each is read once per [load]. */
  private val requested = mutableSetOf<String>()

  private var loading: Job? = null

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
        chatRepository.messages(channel).collect { messages ->
          received = messages
          // A message the backend confirmed is sent, even after send gave up waiting. Kept, it
          // would show up again as being sent once the channel only lists newer messages.
          val listed = listed(currentUserId())
          sending = sending.filterNot { listed[it]?.pending == false }
          show(isLoading = false)
          loadNames(messages)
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

  fun onDraftChange(text: String) {
    _uiState.update { it.copy(draft = text, sendFailed = false, announcementRefused = false) }
  }

  /** Chooses whether to send the draft as an announcement; ignored without the right to. */
  fun onAnnouncementChange(asAnnouncement: Boolean) {
    if (!_uiState.value.canAnnounce) return
    _uiState.update { it.copy(asAnnouncement = asAnnouncement, announcementRefused = false) }
  }

  /** Sends the draft, if it [can be sent][TeamChatUiState.canSend]. */
  fun send() {
    val state = _uiState.value
    if (!state.canSend) return
    val text = state.draft.trim()
    val announcement = state.canAnnounce && state.asAnnouncement
    val message = Sending(nextLocalId++, text, announcement, received.map { it.id }.toSet())
    sending = sending + message
    // The option is chosen again for each message, so the next one is not announced by mistake.
    _uiState.update {
      it.copy(draft = "", sendFailed = false, asAnnouncement = false, announcementRefused = false)
    }
    show()
    viewModelScope.launch {
      try {
        chatRepository.send(channel, text, announcement)
      } catch (e: CancellationException) {
        throw e
      } catch (e: ChatRepositoryException.Unavailable) {
        // Not confirmed, but still queued: it stays pending until the channel lists it confirmed,
        // and is not offered to be sent again.
        return@launch
      } catch (e: Exception) {
        giveBack(message, refused = announcement && e is ChatRepositoryException.NotAllowed)
      }
      sending = sending - message
      show()
    }
  }

  /**
   * Gives back a [message] that was not sent, as it was, unless the user already typed another one.
   *
   * @param refused whether it was an announcement the user may not make.
   */
  private fun giveBack(message: Sending, refused: Boolean) {
    _uiState.update {
      val withDraft =
          if (it.draft.isBlank()) {
            it.copy(draft = message.text, asAnnouncement = message.announcement)
          } else {
            it
          }
      withDraft.copy(sendFailed = !refused, announcementRefused = refused)
    }
    // In a team's channel, the manager may have been replaced meanwhile: without the right any
    // more, the option goes, so the same announcement is not refused again and again.
    if (refused) loadTeam()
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
    val items = received.map { message ->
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
          isAnnouncement = message.announcement,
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
    _uiState.update { it.copy(messages = items + notListed, isLoading = isLoading) }
  }

  companion object {
    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments.
     */
    fun factory(
        channel: ChatChannelId,
        asOrganizer: Boolean,
        chatRepository: ChatRepository,
        userRepository: UserRepository,
        teamRepository: TeamRepository,
        currentUserId: () -> String?,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        TeamChatViewModel(
            channel,
            asOrganizer,
            chatRepository,
            userRepository,
            teamRepository,
            currentUserId,
        )
      }
    }
  }
}
