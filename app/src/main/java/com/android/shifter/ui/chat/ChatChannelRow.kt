// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.model.time.formatTime
import com.swent.shifter.ui.theme.shifterColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The colours of a channel's tile: its [background] and its [icon]. */
internal data class ChannelTint(val background: Color, val icon: Color)

/** The title of a group of channels, so the event's and the teams' channels read apart. */
@Composable
internal fun GroupHeader(text: String, tag: String) {
  Text(
      text,
      color = MaterialTheme.shifterColors.mutedText,
      style = MaterialTheme.typography.labelLarge,
      modifier =
          Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 4.dp)
              .semantics { heading() }
              .testTag(tag),
  )
}

/** The rounded tile of a channel, with its [icon] in the colours of [tint]. */
@Composable
private fun ChannelTile(icon: Painter, tint: ChannelTint) {
  Box(
      modifier = Modifier.size(44.dp).background(tint.background, RoundedCornerShape(12.dp)),
      contentAlignment = Alignment.Center,
  ) {
    Icon(icon, contentDescription = null, tint = tint.icon, modifier = Modifier.size(22.dp))
  }
}

/**
 * The time of a channel's latest message: "HH:mm" [today], "Yesterday", or the date. A message
 * dated after [today], from a sender whose clock is ahead, shows its time too.
 */
@Composable
private fun channelTime(sentAt: Instant, zone: ZoneId, today: LocalDate): String {
  val day = sentAt.atZone(zone).toLocalDate()
  return if (!day.isBefore(today)) sentAt.formatTime(zone) else dayLabel(day, today)
}

/**
 * The round badge of [count] unread messages, "99+" past 99. TalkBack skips it: what it sits on
 * reads the real count, a channel's row as its state and the button down to the new messages in its
 * description.
 */
@Composable
internal fun UnreadBadge(count: Int, tag: String, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  Box(
      modifier =
          modifier
              .testTag(tag)
              .clearAndSetSemantics {}
              .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
              .background(colors.primary, CircleShape)
              .padding(horizontal = 6.dp),
      contentAlignment = Alignment.Center,
  ) {
    Text(
        if (count > MAX_UNREAD) stringResource(R.string.chat_channels_unread_max, MAX_UNREAD)
        else "$count",
        color = colors.onPrimary,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
    )
  }
}

/**
 * A channel named [name], with its tile showing [icon] in [tint], which [onClick] opens. With a
 * last message in its [activity], the row shows it under the name, as "Sender: text", with its time
 * on the right and the count of unread messages, which TalkBack reads as the row's state; otherwise
 * only the name.
 *
 * @param zone the time zone the time is shown in.
 * @param today the day whose messages show their time rather than their day.
 */
@Composable
internal fun ChannelRow(
    name: String,
    icon: Painter,
    tint: ChannelTint,
    tag: String,
    activity: ChannelActivity,
    zone: ZoneId,
    today: LocalDate,
    onClick: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val unread = activity.lastMessage != null && activity.unread > 0
  val unreadDescription =
      pluralStringResource(R.plurals.chat_channels_unread, activity.unread, activity.unread)
  Row(
      modifier =
          Modifier.fillMaxWidth()
              .semantics { if (unread) stateDescription = unreadDescription }
              .clickable(role = Role.Button, onClick = onClick)
              .padding(horizontal = 16.dp, vertical = 10.dp)
              .testTag(tag),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    ChannelTile(icon, tint)
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
      Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
            name,
            color = colors.onSurface,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        activity.lastSentAt
            ?.takeIf { activity.lastMessage != null }
            ?.let { sentAt ->
              Text(
                  channelTime(sentAt, zone, today),
                  color = if (unread) colors.primary else MaterialTheme.shifterColors.mutedText,
                  style = MaterialTheme.typography.labelMedium,
                  fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                  modifier = Modifier.testTag(ChatChannelsTestTags.time(tag)),
              )
            }
      }
      activity.lastMessage?.let { text ->
        val message = if (activity.removed) stringResource(R.string.chat_message_removed) else text
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
              activity.lastSender
                  ?.takeIf { it.isNotBlank() }
                  ?.let { stringResource(R.string.chat_channels_preview, it, message) } ?: message,
              color =
                  if (unread) colors.onSurfaceVariant else MaterialTheme.shifterColors.mutedText,
              style = MaterialTheme.typography.bodyMedium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f).testTag(ChatChannelsTestTags.preview(tag)),
          )
          if (unread) UnreadBadge(activity.unread, ChatChannelsTestTags.unread(tag))
        }
      }
    }
  }
}

/** The most unread messages a badge counts, past which it reads "99+". */
private const val MAX_UNREAD = 99

/**
 * The card in place of the team channels when there is none: its [title], and its [text] saying
 * what will bring one.
 */
@Composable
internal fun NoTeamCard(@StringRes title: Int, @StringRes text: Int, tag: String) {
  Row(
      modifier =
          Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
              .fillMaxWidth()
              .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
              .padding(16.dp)
              // Read as one card by TalkBack: its title and its explanation together.
              .semantics(mergeDescendants = true) {}
              .testTag(tag),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    ChannelTile(
        rememberVectorPainter(Icons.Outlined.Groups),
        ChannelTint(
            MaterialTheme.shifterColors.avatarBackground,
            MaterialTheme.shifterColors.mutedText,
        ),
    )
    Column {
      Text(
          stringResource(title),
          color = MaterialTheme.colorScheme.onSurface,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
      )
      Text(
          stringResource(text),
          color = MaterialTheme.shifterColors.mutedText,
          style = MaterialTheme.typography.bodySmall,
      )
    }
  }
}
