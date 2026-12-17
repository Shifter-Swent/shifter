// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Codex (GPT-6) <codex@openai.com>
package com.swent.shifter.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.block.BlockRepository
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.chat.ChatRepository
import com.swent.shifter.model.chat.ReadMarkerRepository
import com.swent.shifter.model.chat.countUnread
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.displayNames
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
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
 * it, so it is not listed here: the screen always shows it, above [channels], also while these load
 * or when they cannot.
 *
 * @property asOrganizer whether the user organizes the event, which tells why there is no team
 *   channel.
 * @property channels the team channels the user can open.
 * @property showsAdmin whether the user may open the event's admin channel: its organizer, and the
 *   managers of its teams.
 * @property general the activity of the event's general channel.
 * @property admin the activity of the event's admin channel, shown only with [showsAdmin].
 * @property isLoading whether [channels] and [showsAdmin] are being read, until the team channels
 *   are listed once: a retry after a failed first load shows it again.
 * @property error why [channels] and [showsAdmin] could not be read; only [ChatError.OFFLINE] and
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
 * replaced while the list is open finds the channel closed when they open it, until [load] runs
 * again.
 *
 * Each channel shown gets its [ChannelActivity], with its latest message and unread count from
 * [readMarkerRepository]. Its listener runs while [uiState] is collected and for
 * [STOP_TIMEOUT_MILLIS] after the last collector leaves. The list and its latest previews stay in
 * memory so they can be shown while the listeners start again.
 *
 * The messages of the people the user blocked are left out of the preview and the count, as the
 * chat hides them; when the blocks cannot be read, the last ones known stay. The sender's public
 * name is read apart and added once read, so a slow profile does not hold the row back.
 *
 * A channel whose messages cannot be read shows no preview and no count, and is listened to again
 * [RETRY_DELAY_MILLIS] later: a count already loaded is dropped with it, since the row hides the
 * count without a preview. The other channels are not affected, nor is the list.
 *
 * Activity is followed for the signed-in user, whose read marker supplies the unread count.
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
  private val activityUserId = MutableStateFlow<String?>(null)

  /** The channel list and its latest activity, refreshed while the screen collects it. */
  val uiState: StateFlow<ChatChannelsUiState> = channelFlow {
    launch { activityUserId.collectLatest { userId -> userId?.let { observeChannels(it) } } }
    // Launched rather than collected here, so the block returns and the flow lives on its children.
    _uiState.onEach { send(it) }.launchIn(this)
  }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), _uiState.value)

  private var loading: Job? = null

  /** Whether the team channels were listed once, which a failed load then keeps. */
  private var listed = false

  /**
   * The public names read so far, by user id; null for a profile that has no name. An id missing
   * was never read, or failed.
   */
  private val names = MutableStateFlow<Map<String, String?>>(emptyMap())

  /**
   * The senders whose name is read or being read. One that failed is left out, so the next change
   * of its channel tries again.
   */
  private val requested = mutableSetOf<String>()

  /** The ids of the people the user blocked, as last read. */
  private var blocked: Set<String> = emptySet()

  init {
    load()
  }

  /**
   * Lists the channels, then again after an error or when the list comes back on top. The channels
   * already listed stay meanwhile, and when they cannot be read again: only a first load shows its
   * progress or its error.
   */
  fun load() {
    loading?.cancel()
    if (!listed) _uiState.update { it.copy(isLoading = true, error = null) }
    loading = viewModelScope.launch {
      try {
        val userId = currentUserId()
        // The general channel is the event's: its messages do not wait for the teams.
        activityUserId.value = userId
        val (teams, showsAdmin) = teamsAndAdmin(userId)
        show(teams, showsAdmin)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        val error =
            if (e is TeamRepositoryException.Unavailable) ChatError.OFFLINE
            else ChatError.UNEXPECTED
        if (!listed) _uiState.update { it.copy(isLoading = false, error = error) }
      }
    }
  }

  /** The teams whose channel [userId] can open, and whether they may open the admin one. */
  private suspend fun teamsAndAdmin(userId: String?): Pair<List<Team>, Boolean> =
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
              (member.await() + managedTeams).distinctBy { it.id } to managedTeams.isNotEmpty()
            }
      }

  /** Lists the channels of [teams] by name, each with the activity it already had. */
  private fun show(teams: List<Team>, showsAdmin: Boolean) {
    listed = true
    _uiState.update { state ->
      val activities = state.channels.associate { it.teamId to it.activity }
      state.copy(
          channels =
              teams
                  .map {
                    ChatChannel(it.id, it.name, it.icon, activities[it.id] ?: ChannelActivity())
                  }
                  .sortedBy { it.name.lowercase() },
          showsAdmin = showsAdmin,
          admin = if (showsAdmin) state.admin else ChannelActivity(),
          isLoading = false,
          error = null,
      )
    }
  }

  /**
   * Keeps one listener per visible channel. The listeners are children of the shared collection, so
   * they stop together when it ends. Reloads only add or remove listeners as the list changes.
   */
  private suspend fun observeChannels(userId: String): Unit = coroutineScope {
    val observed = mutableMapOf<ChatChannelId, Job>()
    _uiState
        .map { it.visibleChannels() }
        .distinctUntilChanged()
        .onEach { visible ->
          (observed.keys - visible).forEach { observed.remove(it)?.cancel() }
          (visible - observed.keys).forEach { channel ->
            observed[channel] = launch {
              activity(userId, channel).collect { activity ->
                _uiState.update { it.withActivity(channel, activity) }
              }
            }
          }
        }
        // Launched so the block returns: coroutineScope then waits for the listeners.
        .launchIn(this)
  }

  private fun ChatChannelsUiState.visibleChannels(): Set<ChatChannelId> = buildSet {
    add(ChatChannelId.General(eventId))
    if (showsAdmin) add(ChatChannelId.Admin(eventId))
    channels.mapTo(this) { ChatChannelId.Team(eventId, it.teamId) }
  }

  /**
   * The activity of [channel] for [userId], again each time its messages, the marker, the people
   * blocked or a sender's name change. A failure of the messages or of the marker shows an empty
   * one, which has neither preview nor count, until they are listened to again [RETRY_DELAY_MILLIS]
   * later.
   */
  private fun activity(userId: String, channel: ChatChannelId): Flow<ChannelActivity> =
      combine(
              chatRepository.messages(channel),
              readMarkerRepository.lastRead(userId, channel),
              blockedIds(userId),
              names,
          ) { messages, lastRead, blockedIds, names ->
            val latest =
                messages.lastOrNull { it.senderId !in blockedIds }
                    ?: return@combine ChannelActivity()
            loadName(latest.senderId)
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
   * Reads apart, unless it is read or being read, the name of [senderId], the sender a row shows:
   * [names] then shows it, so a slow profile read does not hold the preview and the count back. A
   * name that cannot be read is tried again with the next change of a channel it shows in.
   */
  private fun loadName(senderId: String) {
    if (!requested.add(senderId)) return
    viewModelScope.launch {
      val read = userRepository.displayNames(listOf(senderId))
      if (senderId in read) names.update { it + read } else requested -= senderId
    }
  }

  companion object {
    /** How long a rotation or a brief trip off the list can reuse the current listeners. */
    private const val STOP_TIMEOUT_MILLIS = 5_000L

    /** How long a channel whose messages could not be read waits before it is listened to again. */
    private const val RETRY_DELAY_MILLIS = 5_000L

    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments. It takes the [RepositoryProvider] rather than each repository, like
     * `ChatViewModel.factory`.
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

/** This state with the [activity] of [channel]. */
private fun ChatChannelsUiState.withActivity(
    channel: ChatChannelId,
    activity: ChannelActivity,
): ChatChannelsUiState =
    when (channel) {
      is ChatChannelId.General -> copy(general = activity)
      is ChatChannelId.Admin -> if (showsAdmin) copy(admin = activity) else this
      is ChatChannelId.Team ->
          copy(
              channels =
                  channels.map {
                    if (it.teamId == channel.teamId) it.copy(activity = activity) else it
                  }
          )
    }
