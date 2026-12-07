// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.model.time.formatTime
import com.swent.shifter.ui.theme.shifterColors
import java.time.LocalDate
import java.time.ZoneId

private val CardShape = RoundedCornerShape(18.dp)

// The user's own announcement has its bottom end corner squared, like their own bubbles.
private val OwnCardShape = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp)

// The margin at the start of the user's own announcement, which pushes it to the right.
private val OWN_CARD_INSET = 48.dp

private val StickyShape = RoundedCornerShape(14.dp)

/**
 * An announcement: an amber card with the megaphone and its author, its text, and the time it was
 * sent. Someone else's spans the width; the user's own leaves a margin at the start and has its
 * bottom end corner squared, so it sits on the right like their own bubbles.
 */
@Composable
internal fun AnnouncementCard(
    message: ChatMessageItem,
    zone: ZoneId,
    modifier: Modifier = Modifier,
) {
  val shape = if (message.isMine) OwnCardShape else CardShape
  Column(
      verticalArrangement = Arrangement.spacedBy(4.dp),
      modifier =
          modifier
              .padding(start = if (message.isMine) OWN_CARD_INSET else 0.dp)
              .fillMaxWidth()
              // Read as one message by TalkBack: the megaphone, author, text and time together.
              .semantics(mergeDescendants = true) {}
              .testTag(TeamChatTestTags.message(message.id))
              .background(MaterialTheme.shifterColors.announcementContainer, shape)
              .border(Dp.Hairline, MaterialTheme.shifterColors.announcementBorder, shape)
              .padding(start = 14.dp, top = 10.dp, end = 14.dp, bottom = 8.dp),
  ) {
    AnnouncementAuthor(
        message,
        modifier = Modifier.testTag(TeamChatTestTags.announcementTag(message.id)),
    )
    Text(
        message.text,
        color = MaterialTheme.shifterColors.onAnnouncementContainer,
        style = MaterialTheme.typography.bodyMedium,
    )
    MessageStatus(
        message,
        zone,
        color = MaterialTheme.shifterColors.announcementMuted,
        modifier = Modifier.align(Alignment.End),
    )
  }
}

/**
 * The megaphone and the author of an announcement, in amber; the megaphone reads as "Announcement"
 * to TalkBack.
 */
@Composable
internal fun AnnouncementAuthor(message: ChatMessageItem, modifier: Modifier = Modifier) {
  Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      modifier = modifier,
  ) {
    Icon(
        Icons.Filled.Campaign,
        contentDescription = stringResource(R.string.chat_announcement_tag),
        tint = MaterialTheme.shifterColors.announcement,
        modifier = Modifier.size(16.dp),
    )
    Text(
        authorOf(message),
        color = MaterialTheme.shifterColors.announcement,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
    )
  }
}

/** Who sent [message]: "You" for the user's own. */
@Composable
private fun authorOf(message: ChatMessageItem): String =
    if (message.isMine) stringResource(R.string.chat_you)
    else message.senderName ?: stringResource(R.string.chat_unknown_sender)

/**
 * The latest announcement as a card across the top of the messages, while it is scrolled out of
 * view: the megaphone, its author and status above its text cut to one line, and an arrow up. A tap
 * on the card runs [onClick], which scrolls back to it. Read as one button by TalkBack:
 * "Announcement", the author, status and text, then where it leads.
 *
 * @param day the day of its chip in the list, named before the time when it is not [today], since
 *   the chip under the card is the one of the messages on screen.
 */
@Composable
internal fun StickyAnnouncement(
    message: ChatMessageItem,
    zone: ZoneId,
    day: LocalDate,
    today: LocalDate,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
  val colors = MaterialTheme.shifterColors
  val status = stickyStatus(message, zone, day, today)
  Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      modifier =
          modifier
              .padding(horizontal = 12.dp, vertical = 8.dp)
              .fillMaxWidth()
              .clip(StickyShape)
              .background(colors.announcementContainer)
              .border(Dp.Hairline, colors.announcementBorder, StickyShape)
              .clickable(
                  onClickLabel = stringResource(R.string.chat_go_to_announcement),
                  role = Role.Button,
                  onClick = onClick,
              )
              .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)
              .testTag(TeamChatTestTags.STICKY_ANNOUNCEMENT),
  ) {
    Icon(
        Icons.Filled.Campaign,
        contentDescription = stringResource(R.string.chat_announcement_tag),
        tint = colors.announcement,
        modifier = Modifier.size(20.dp),
    )
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.weight(1f),
    ) {
      Text(
          authorOf(message) + status?.let { " · $it" }.orEmpty(),
          color = colors.announcement,
          style = MaterialTheme.typography.labelMedium,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
      )
      Text(
          message.text,
          color = colors.onAnnouncementContainer,
          style = MaterialTheme.typography.bodyMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
      )
    }
    Icon(
        Icons.Filled.ArrowUpward,
        // The card already says where it leads, through its click label.
        contentDescription = null,
        tint = colors.announcement,
        modifier =
            Modifier.size(36.dp)
                .background(colors.announcement.copy(alpha = 0.15f), CircleShape)
                .padding(8.dp),
    )
  }
}

/**
 * The status of [message] on the pinned card: "Sending…" while it is being sent, as on its card in
 * the list, else its time, after its [day] when that is not [today].
 */
@Composable
private fun stickyStatus(
    message: ChatMessageItem,
    zone: ZoneId,
    day: LocalDate,
    today: LocalDate,
): String? {
  val time = message.sentAt?.formatTime(zone)
  return when {
    message.isPending -> stringResource(R.string.chat_sending)
    time == null || day == today -> time
    else -> stringResource(R.string.chat_day_at_time, dayLabel(day, today), time)
  }
}
