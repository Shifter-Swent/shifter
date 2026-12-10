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
import com.swent.shifter.model.chat.ReadMarkerRepository
import com.swent.shifter.model.chat.countUnread
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.displayNames
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What a channel's row shows of its messages. With no [lastMessage], the row shows only the
 * channel's name, without its time or its [unread] count: fill them together.
 *
 * @property lastMessage the text of the channel's latest message. Empty when it was [removed].
 * @property lastSender the name of who sent it, shown before it.
 * @property lastSentAt when it was sent.
 * @property unread how many messages of the channel the user has not read yet, shown only with a
 *   [lastMessage].
 * @property removed whether the latest message was removed: the row then shows the text of
 *   [R.string.chat_message_removed][com.swent.shifter.R.string.chat_message_removed] instead of the
 *   empty [lastMessage], which a ViewModel, with no `Context`, cannot read.
 */
data class ChannelActivity(
    val lastMessage: String? = null,
    val lastSender: String? = null,
    val lastSentAt: Instant? = null,
    val unread: Int = 0,
    val removed: Boolean = false,
)

/** A team channel the user can open, named after its team, with its [activity]. */
data class ChatChannel(
    val teamId: String,
    val name: String,
    val icon: String,
    val activity: ChannelActivity = ChannelActivity(),
)

/**
 * The channels of an event the user can open. The event's general channel is open to everyone in
 * it, so it is not listed here: the screen always shows it, above [channels].
 *
 * @property asOrganizer whether the user organizes the event, which tells why there is no team
 *   channel.
 * @property channels the team channels the user can open.
 * @property showsAdmin whether the user may open the event's admin channel: its organizer, and the
 *   managers of its teams.
 * @property general the activity of the event's general channel.
 * @property admin the activity of the event's admin channel, shown only with [showsAdmin].
 * @property error why the channels could not be listed; only [ChatError.OFFLINE] and
 *   [ChatError.UNEXPECTED] are used here.
 */
data class ChatChannelsUiState(
    val asOrganizer: Boolean = false,
    val channels: List<ChatChannel> = emptyList(),
    val showsAdmin: Boolean = false,
    val general: ChannelActivity = ChannelActivity(),
    val admin: ChannelActivity = ChannelActivity(),
    val isLoading: Boolean = true,
    val error: ChatError? = null,
)

/**
 * Lists the team channels of the event [eventId] the user can open: every team of the event for its
 * organizer, [asOrganizer], and otherwise the teams the user belongs to or manages, by name.
 *
 * The admin channel is shown to the organizer and to whoever manages a team of the event. The rules
 * of `channels/admin` check the index of the event's managers instead, which a rule can read, but
 * it is written in the same commit as each team's manager, so both give the same answer. A manager
 * replaced while the list is open finds the channel closed when they open it.
 *
 * Each channel shown also gets its [ChannelActivity], kept up to date for as long as this ViewModel
 * lives, so also under an open chat, in the other tabs and in the background: the latest message of
 * the channel, and how many messages the user has not read, from the marker of
 * [readMarkerRepository]. The messages of the people the user blocked are left out of both, as the
 * chat hides them; when the blocks cannot be read, the last ones known stay. The sender's public
 * name is read apart and added once read, so a slow profile does not hold the row back.
 *
 * A channel whose messages cannot be read shows no preview and no count, and is listened to again
 * [RETRY_DELAY_MILLIS] later: a count already loaded is dropped with it, since the row hides the
 * count without a preview. The other channels are not affected, nor is the list.
 *
 * Nothing is loaded when nobody is signed in, since the marker is the user's own.
 *
 * @param currentUserId returns the signed-in user's id, or null when nobody is signed in.
 */
class ChatChannelsViewModel(
    private val eventId: String,
    private val asOrganizer: Boolean,
    private val teamRepository: TeamRepository,
    private val chatRepository: ChatRepository,
    private val userRepository: UserRepository,
    private val readMarkerRepository: ReadMarkerRepository,
    private val blockRepository: BlockRepository,
    private val currentUserId: () -> String?,
) : ViewModel() {

  private val _uiState = MutableStateFlow(ChatChannelsUiState(asOrganizer))
  val uiState: StateFlow<ChatChannelsUiState> = _uiState.asStateFlow()

  private var loading: Job? = null

  /**
   * The public names read so far, by user id; null for a profile that has no name. An id missing
   * was never read, or failed.
   */
  private val names = MutableStateFlow<Map<String, String?>>(emptyMap())

  /** The senders whose name was asked for, read or not: each is read once per [load]. */
  private val requested = mutableSetOf<String>()

  /** The ids of the people the user blocked, as last read. */
  private var blocked: Set<String> = emptySet()

  init {
    load()
  }

  /** Lists the channels, and again after an error. */
  fun load() {
    loading?.cancel()
    // A name that failed to be read is tried again.
    requested.retainAll(names.value.keys)
    _uiState.value = ChatChannelsUiState(asOrganizer)
    loading = viewModelScope.launch {
      try {
        val userId = currentUserId()
        val (teams, showsAdmin) =
            when {
              // Every team of the event, which needs no user id.
              asOrganizer -> teamRepository.getTeamsByEvent(eventId) to true
              // An empty list would say the user is in no team: the error lets them retry.
              userId == null -> error("No signed-in user to list the teams of")
              // Independent queries, run together so a volunteer waits for one round trip.
              else ->
                  coroutineScope {
                    val member = async { teamRepository.getTeamsOfMember(eventId, userId) }
                    val managed = async { teamRepository.getTeamsManagedBy(eventId, userId) }
                    val managedTeams = managed.await()
                    member.await() + managedTeams to managedTeams.isNotEmpty()
                  }
            }
        val channels =
            teams
                .distinctBy { it.id }
                .map { ChatChannel(it.id, it.name, it.icon) }
                .sortedBy { it.name.lowercase() }
        _uiState.value = ChatChannelsUiState(asOrganizer, channels, showsAdmin, isLoading = false)
        if (userId != null) observeActivities(userId, channels, showsAdmin)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        val error =
            if (e is TeamRepositoryException.Unavailable) ChatError.OFFLINE
            else ChatError.UNEXPECTED
        _uiState.value = ChatChannelsUiState(asOrganizer, isLoading = false, error = error)
      }
    }
  }

  /**
   * Starts observing the activity of the general channel, the admin one when [showsAdmin], and each
   * of [channels], as children of the current job: loading again cancels them.
   */
  private fun CoroutineScope.observeActivities(
      userId: String,
      channels: List<ChatChannel>,
      showsAdmin: Boolean,
  ) {
    observe(userId, ChatChannelId.General(eventId)) { activity ->
      _uiState.update { it.copy(general = activity) }
    }
    if (showsAdmin) {
      observe(userId, ChatChannelId.Admin(eventId)) { activity ->
        _uiState.update { it.copy(admin = activity) }
      }
    }
    for (channel in channels) {
      observe(userId, ChatChannelId.Team(eventId, channel.teamId)) { activity ->
        _uiState.update { state ->
          state.copy(
              channels =
                  state.channels.map {
                    if (it.teamId == channel.teamId) it.copy(activity = activity) else it
                  }
          )
        }
      }
    }
  }

  private fun CoroutineScope.observe(
      userId: String,
      channel: ChatChannelId,
      show: (ChannelActivity) -> Unit,
  ) {
    launch { activity(userId, channel).collect(show) }
  }

  /**
   * The activity of [channel] for [userId], again each time its messages, the marker, the people
   * blocked or a sender's name change. A failure of the messages or of the marker shows an empty
   * one, which has neither preview nor count, until they are listened to again [RETRY_DELAY_MILLIS]
   * later.
   */
  private fun activity(userId: String, channel: ChatChannelId): Flow<ChannelActivity> =
      combine(
              chatRepository.messages(channel).onEach(::loadNames),
              readMarkerRepository.lastRead(userId, channel),
              blockedIds(userId),
              names,
          ) { messages, lastRead, blockedIds, names ->
            val latest =
                messages.lastOrNull { it.senderId !in blockedIds }
                    ?: return@combine ChannelActivity()
            ChannelActivity(
                lastMessage = latest.text,
                lastSender = names[latest.senderId],
                lastSentAt = latest.sentAt,
                unread = countUnread(messages, userId, lastRead, blockedIds),
                removed = latest.removed,
            )
          }
          .retryWhen { _, _ ->
            emit(ChannelActivity())
            delay(RETRY_DELAY_MILLIS)
            true
          }

  /**
   * The ids of the people [userId] blocked, again each time they change. When they cannot be read,
   * the last ones read stay, so a sender blocked before is not shown again.
   */
  private fun blockedIds(userId: String): Flow<Set<String>> =
      blockRepository
          .blocked(userId)
          .map { people -> people.map { it.userId }.toSet() }
          .onEach { blocked = it }
          .catch { emit(blocked) }

  /**
   * Reads, apart from the messages, the names of their senders not asked for yet: [names] then
   * shows them, so a slow profile read does not hold the preview and the count back.
   */
  private fun loadNames(messages: List<ChatMessage>) {
    val unknown = messages.map { it.senderId }.distinct().filter { it !in requested }
    if (unknown.isEmpty()) return
    requested += unknown
    viewModelScope.launch {
      val read = userRepository.displayNames(unknown)
      names.update { it + read }
    }
  }

  companion object {
    /** How long a channel whose messages could not be read waits before it is listened to again. */
    private const val RETRY_DELAY_MILLIS = 5_000L

    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments. It takes the [RepositoryProvider] rather than each repository, like
     * `TeamChatViewModel.factory`.
     */
    fun factory(
        eventId: String,
        asOrganizer: Boolean,
        repositories: RepositoryProvider,
        currentUserId: () -> String?,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        ChatChannelsViewModel(
            eventId,
            asOrganizer,
            repositories.teamRepository,
            repositories.chatRepository,
            repositories.userRepository,
            repositories.readMarkerRepository,
            repositories.blockRepository,
            currentUserId,
        )
      }
    }
  }
}
