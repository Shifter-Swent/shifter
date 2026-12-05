// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.time.formatTime
import com.swent.shifter.ui.theme.shifterColors
import java.time.ZoneId

private val AVATAR = 28.dp

/**
 * A message in its run: the user's own on the right in blue, others' on the left with their name
 * and avatar in their own tint, and an announcement apart, in amber.
 *
 * @param onLongPress called with the id of someone else's message long-pressed, to open its
 *   actions.
 */
@Composable
internal fun MessageRow(
    row: ChatRow.Message,
    zone: ZoneId,
    onLongPress: (messageId: String) -> Unit = {},
) {
  val message = row.message
  val haptics = LocalHapticFeedback.current
  val actionsLabel = stringResource(R.string.chat_message_actions)
  val pressable =
      if (message.hasActions) {
        Modifier.longPressable(actionsLabel, haptics) { onLongPress(message.id) }
      } else {
        Modifier
      }
  // Read where no name is shown, so TalkBack still says who wrote it: "You", or the sender on the
  // later bubbles of a group. The first bubble of a group already reads its visible name.
  val author =
      when {
        message.isMine -> stringResource(R.string.chat_you)
        row.startsGroup -> null
        else -> message.senderName ?: stringResource(R.string.chat_unknown_sender)
      }
  // Read as one message by TalkBack: the sender, text and time together.
  val merged =
      Modifier.semantics(mergeDescendants = true) { author?.let { contentDescription = it } }
          .testTag(TeamChatTestTags.message(message.id))
  val top = if (row.startsGroup) 10.dp else 3.dp
  when {
    message.isAnnouncement ->
        AnnouncementCard(message, zone, Modifier.padding(top = top).then(pressable))
    message.isMine ->
        Box(modifier = Modifier.padding(top = top).fillMaxWidth()) {
          val shape = bubbleShape(tail = row.endsGroup, mine = true)
          val placed = Modifier.align(Alignment.CenterEnd).widthIn(max = 280.dp).then(merged)
          if (message.isRemoved) {
            RemovedBubble(message, shape, placed)
          } else {
            ChatMessageBubble(
                message,
                zone,
                showsTime = row.endsGroup,
                background = MaterialTheme.colorScheme.primary,
                textColor = MaterialTheme.colorScheme.onPrimary,
                statusColor = MaterialTheme.shifterColors.onPrimaryMuted,
                shape = shape,
                modifier = placed,
            )
          }
        }
    else -> {
      // Keyed on the id, not the name: two members with the same name keep their own tint, and a
      // renamed member keeps theirs (review of #668).
      val tint = MaterialTheme.shifterColors.chatTint(message.senderId)
      Row(
          modifier = Modifier.padding(top = top).fillMaxWidth().then(merged).then(pressable),
          verticalAlignment = Alignment.Bottom,
      ) {
        if (row.endsGroup) Avatar(message.senderName, tint.soft) else Spacer(Modifier.width(AVATAR))
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.widthIn(max = 264.dp)) {
          if (row.startsGroup) {
            Text(
                message.senderName ?: stringResource(R.string.chat_unknown_sender),
                color = tint.strong,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 3.dp),
            )
          }
          val shape = bubbleShape(tail = row.endsGroup, mine = false)
          if (message.isRemoved) {
            RemovedBubble(message, shape)
          } else {
            ChatMessageBubble(
                message,
                zone,
                showsTime = row.endsGroup,
                background = MaterialTheme.colorScheme.surfaceVariant,
                textColor = MaterialTheme.colorScheme.onSurface,
                statusColor = MaterialTheme.shifterColors.mutedText,
                shape = shape,
            )
          }
        }
      }
    }
  }
}

/**
 * Calls [onLongPress] on a long press, with a haptic tick, and on TalkBack's "double-tap and hold",
 * read as [label]. A tap does nothing, so the message is not announced as a button.
 */
private fun Modifier.longPressable(
    label: String,
    haptics: HapticFeedback,
    onLongPress: () -> Unit,
): Modifier =
    this.semantics {
          onLongClick(label) {
            onLongPress()
            true
          }
        }
        .pointerInput(onLongPress) {
          detectTapGestures(
              onLongPress = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongPress()
              }
          )
        }

/**
 * What stands at the place of a message the organizer removed: a flag and a muted line in a dashed
 * outline, without its time, so it reads as a trace rather than as something said.
 */
@Composable
private fun RemovedBubble(message: ChatMessageItem, shape: Shape, modifier: Modifier = Modifier) {
  val color = MaterialTheme.shifterColors.mutedText
  Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier =
          modifier
              .dashedBorder(MaterialTheme.colorScheme.outline, shape)
              .padding(horizontal = 12.dp, vertical = 8.dp),
  ) {
    Icon(
        Icons.Outlined.Flag,
        contentDescription = null,
        tint = color,
        modifier = Modifier.size(14.dp),
    )
    Text(
        stringResource(R.string.chat_message_removed),
        color = color,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.testTag(TeamChatTestTags.removedMessage(message.id)),
    )
  }
}

/** A dashed outline of [shape] in [color], drawn behind the content. */
private fun Modifier.dashedBorder(color: Color, shape: Shape): Modifier = drawBehind {
  val dashes = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
  drawOutline(
      shape.createOutline(size, layoutDirection, this),
      color,
      style = Stroke(width = 1.dp.toPx(), pathEffect = dashes),
  )
}

/** A bubble, with its small corner toward the sender when it has the [tail] of its run. */
private fun bubbleShape(tail: Boolean, mine: Boolean): Shape {
  val corner = if (tail) 4.dp else 16.dp
  return if (mine) RoundedCornerShape(16.dp, 16.dp, corner, 16.dp)
  else RoundedCornerShape(16.dp, 16.dp, 16.dp, corner)
}

/** The initial of [name] on a disc of [tint], beside the last message of their run. */
@Composable
private fun Avatar(name: String?, tint: Color) {
  Box(
      // Hidden from TalkBack: the name beside it already says who wrote the message.
      modifier = Modifier.size(AVATAR).background(tint, CircleShape).clearAndSetSemantics {},
      contentAlignment = Alignment.Center,
  ) {
    Text(
        initialOf(name) ?: stringResource(R.string.chat_unknown_initial),
        color = MaterialTheme.shifterColors.onChatTint,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
    )
  }
}

/**
 * The first character of [name], upper-cased, or null when it is blank. It takes a whole code
 * point, so a name starting with an emoji keeps it whole.
 */
internal fun initialOf(name: String?): String? {
  val trimmed = name?.trim()
  if (trimmed.isNullOrEmpty()) return null
  return String(Character.toChars(trimmed.codePointAt(0))).uppercase()
}

/** The text of [message], with its time when it [showsTime] or while it is being sent. */
@Composable
private fun ChatMessageBubble(
    message: ChatMessageItem,
    zone: ZoneId,
    showsTime: Boolean,
    background: Color,
    textColor: Color,
    statusColor: Color,
    shape: Shape,
    modifier: Modifier = Modifier,
) {
  // Set here, as a background alone, unlike a Surface, gives the text no color on the bubble.
  Column(
      horizontalAlignment = Alignment.End,
      modifier =
          modifier.background(background, shape).padding(horizontal = 12.dp, vertical = 8.dp),
  ) {
    Text(
        message.text,
        color = textColor,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.align(Alignment.Start),
    )
    if (message.isPending || showsTime) MessageStatus(message, zone, statusColor)
  }
}

/**
 * The time of [message], or a clock and "Sending…" while it is being sent. Its day is the chip
 * above it.
 */
@Composable
internal fun MessageStatus(
    message: ChatMessageItem,
    zone: ZoneId,
    color: Color,
    modifier: Modifier = Modifier,
) {
  when {
    message.isPending ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = modifier.padding(top = 2.dp).testTag(TeamChatTestTags.pending(message.id)),
        ) {
          Icon(
              Icons.Outlined.Schedule,
              contentDescription = null,
              tint = color,
              modifier = Modifier.size(12.dp),
          )
          Text(
              stringResource(R.string.chat_sending),
              color = color,
              style = statusStyle(),
          )
        }
    message.sentAt != null ->
        Text(
            message.sentAt.atZone(zone).toLocalTime().formatTime(),
            color = color,
            style = statusStyle(),
            modifier = modifier.padding(top = 2.dp),
        )
  }
}

/** The small text of a message's time, tighter than labelSmall so it stays discreet. */
@Composable
private fun statusStyle(): TextStyle =
    MaterialTheme.typography.labelSmall.copy(
        fontSize = 11.sp,
        lineHeight = 13.sp,
        letterSpacing = 0.sp,
    )
