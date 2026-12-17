// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.swent.shifter.R
import com.swent.shifter.model.chat.ChannelKind
import com.swent.shifter.ui.components.ErrorMessage
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.ShifterLoadingIndicatorDefaults
import com.swent.shifter.ui.team.TeamIcon
import com.swent.shifter.ui.theme.shifterColors
import java.time.LocalDate
import java.time.ZoneId

object ChatChannelsTestTags {
  const val LOADING = "chatChannelsLoading"
  const val ERROR = "chatChannelsError"
  const val RETRY_BUTTON = "chatChannelsRetryButton"
  const val EMPTY = "chatChannelsEmpty"
  const val LIST = "chatChannelsList"
  const val TITLE = "chatChannelsTitle"
  const val EVENT_HEADER = "chatChannelsEventHeader"
  const val GENERAL = "chatChannelGeneral"
  const val ADMIN = "chatChannelAdmin"
  const val TEAMS_HEADER = "chatChannelsTeamsHeader"

  fun channel(teamId: String) = "chatChannel_$teamId"

  /** The last message under the row tagged [row]. */
  fun preview(row: String) = "${row}_preview"

  /** The time of the last message of the row tagged [row]. */
  fun time(row: String) = "${row}_time"

  /** The unread badge of the row tagged [row]. */
  fun unread(row: String) = "${row}_unread"
}

/**
 * Opens the channel of [kind], of the team [teamId] for [ChannelKind.TEAM] (null otherwise), under
 * the title [name].
 */
typealias OpenChannel = (kind: ChannelKind, teamId: String?, name: String) -> Unit

/**
 * The channels of an event listed by [viewModel], which [onOpenChannel] opens. Its state is
 * collected only while the screen is started, so the messages of the channels are not listened to
 * under an open chat, in another tab or in the background.
 */
@Composable
fun ChatChannelsScreen(
    viewModel: ChatChannelsViewModel,
    onOpenChannel: OpenChannel,
    modifier: Modifier = Modifier,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  ChatChannelsContent(uiState, onOpenChannel, viewModel::load, modifier)
}

/**
 * The "Chat" title, then the event's channels under "Event": the general one, and the admin one for
 * those who may open it. Then the team channels the user can open, under their own header. With no
 * team channel, a card says why there: a volunteer is in no team yet, or the organizer has not
 * created any. The list is always shown, even with a single team channel, as the general channel is
 * always there too: only what is under the Teams header shows the progress or the failure of the
 * team channels.
 *
 * @param zone the time zone the times of the last messages are shown in, replaceable in tests.
 * @param today the day whose messages show their time rather than their day, replaceable in tests.
 */
@Composable
fun ChatChannelsContent(
    state: ChatChannelsUiState,
    onOpenChannel: OpenChannel,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
) {
  val general = stringResource(R.string.chat_channel_general)
  val admin = stringResource(R.string.chat_channel_admin)
  val colors = MaterialTheme.colorScheme
  LazyColumn(
      modifier = modifier.fillMaxSize().testTag(ChatChannelsTestTags.LIST),
      contentPadding = PaddingValues(bottom = 16.dp),
  ) {
    item(key = ChatChannelsTestTags.TITLE) {
      Text(
          stringResource(R.string.chat_channels_title),
          color = colors.onSurface,
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
          modifier =
              Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp)
                  .semantics { heading() }
                  .testTag(ChatChannelsTestTags.TITLE),
      )
    }
    item(key = ChatChannelsTestTags.EVENT_HEADER) {
      GroupHeader(
          stringResource(R.string.chat_channels_event),
          ChatChannelsTestTags.EVENT_HEADER,
      )
    }
    item(key = ChatChannelsTestTags.GENERAL) {
      ChannelRow(
          general,
          rememberVectorPainter(Icons.Outlined.Groups),
          ChannelTint(colors.primaryContainer, colors.primary),
          ChatChannelsTestTags.GENERAL,
          state.general,
          zone,
          today,
      ) {
        onOpenChannel(ChannelKind.GENERAL, null, general)
      }
    }
    if (state.showsAdmin) {
      item(key = ChatChannelsTestTags.ADMIN) {
        ChannelRow(
            admin,
            rememberVectorPainter(Icons.Outlined.Lock),
            ChannelTint(MaterialTheme.shifterColors.avatarBackground, colors.onSurfaceVariant),
            ChatChannelsTestTags.ADMIN,
            state.admin,
            zone,
            today,
        ) {
          onOpenChannel(ChannelKind.ADMIN, null, admin)
        }
      }
    }
    item(key = ChatChannelsTestTags.TEAMS_HEADER) {
      // The organizer sees every team of the event, in none of which they are, where a volunteer
      // or a manager sees the teams they are in or manage, one or several. With none, or while they
      // are not known, it stays singular.
      GroupHeader(
          if (state.asOrganizer) stringResource(R.string.chat_channels_teams)
          else {
            val count = state.channels.size.coerceAtLeast(1)
            pluralStringResource(R.plurals.chat_channels_your_teams, count)
          },
          ChatChannelsTestTags.TEAMS_HEADER,
      )
    }
    when {
      state.isLoading -> item(key = ChatChannelsTestTags.LOADING) { TeamsLoading() }
      state.error != null ->
          item(key = ChatChannelsTestTags.ERROR) { TeamsError(state.error, onRetry) }
      state.channels.isEmpty() ->
          item(key = ChatChannelsTestTags.EMPTY) { NoTeam(state.asOrganizer) }
    }
    items(state.channels, key = { it.teamId }) { channel ->
      // Keyed on the team's id, so a renamed team keeps its colour.
      val tint = MaterialTheme.shifterColors.chatTint(channel.teamId)
      ChannelRow(
          channel.name,
          TeamIcon.fromId(channel.icon)?.let { painterResource(it.drawable) }
              ?: rememberVectorPainter(Icons.Outlined.Groups),
          ChannelTint(tileBackground(MaterialTheme.colorScheme.surface, tint.soft), tint.strong),
          ChatChannelsTestTags.channel(channel.teamId),
          channel.activity,
          zone,
          today,
      ) {
        onOpenChannel(ChannelKind.TEAM, channel.teamId, channel.name)
      }
    }
  }
}

/** The team channels are on their way: the event's channels above them can already be opened. */
@Composable
private fun TeamsLoading() {
  Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
    ShifterLoadingIndicator(
        modifier = Modifier.testTag(ChatChannelsTestTags.LOADING),
        size = ShifterLoadingIndicatorDefaults.SmallSize,
    )
  }
}

/** Says why the team channels could not be read, with a button to try again. */
@Composable
private fun TeamsError(error: ChatError, onRetry: () -> Unit) =
    ErrorMessage(
        message =
            stringResource(
                if (error == ChatError.OFFLINE) R.string.chat_channels_error_offline
                else R.string.chat_channels_error_unexpected
            ),
        testTag = ChatChannelsTestTags.ERROR,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        onRetry = onRetry,
        retryTestTag = ChatChannelsTestTags.RETRY_BUTTON,
    )

/** Says why there is no team channel. */
@Composable
private fun NoTeam(asOrganizer: Boolean) {
  if (asOrganizer) {
    NoTeamCard(
        R.string.chat_channels_no_team_organizer,
        R.string.chat_channels_empty_organizer,
        ChatChannelsTestTags.EMPTY,
    )
  } else {
    NoTeamCard(
        R.string.chat_channels_no_team_volunteer,
        R.string.chat_channels_empty_volunteer,
        ChatChannelsTestTags.EMPTY,
    )
  }
}
