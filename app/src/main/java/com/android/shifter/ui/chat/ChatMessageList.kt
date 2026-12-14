// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.model.time.formatDay
import com.swent.shifter.ui.theme.shifterColors
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.launch

/** A row of the list of messages. */
internal sealed interface ChatRow {
  /** The key of the row in the list, a message's id for a message. */
  val key: String

  /**
   * The chip of [day], above its first message. It is keyed on the day, which has one chip only, so
   * the chip stays in place when its first message drops out of the channel or is confirmed.
   */
  data class Day(val day: LocalDate) : ChatRow {
    // Not a message id: a Firestore id has no colon.
    override val key = "day:$day"
  }

  /**
   * The [message], the [first][startsGroup] and the [last][endsGroup] of a run of messages from the
   * same sender in the same minute: the first shows the name, the last the avatar, the time and the
   * bubble's tail.
   */
  data class Message(
      val message: ChatMessageItem,
      val startsGroup: Boolean,
      val endsGroup: Boolean,
  ) : ChatRow {
    override val key = message.id
  }
}

/**
 * The rows of [messages]: a chip before the first message of each day in [zone], and each message
 * placed in its run of messages from the same sender in the same minute, so the time shown under a
 * run is the time of each of its messages. A message without a time yet belongs to [today] and
 * joins the run above it. An announcement stands alone, so it is never read as part of a
 * conversation.
 *
 * A message is never placed on a day before the one of the message above it: one dated by the
 * device clock, behind the server's after midnight, would otherwise bring an earlier day back below
 * a later one, and that day would get a second chip.
 */
internal fun chatRows(
    messages: List<ChatMessageItem>,
    zone: ZoneId,
    today: LocalDate,
): List<ChatRow> {
  val days =
      messages
          .runningFold(LocalDate.MIN) { previous, message ->
            maxOf(previous, message.sentAt?.atZone(zone)?.toLocalDate() ?: today)
          }
          .drop(1)

  fun sameGroup(a: Int, b: Int): Boolean {
    val first = messages.getOrNull(a) ?: return false
    val second = messages.getOrNull(b) ?: return false
    return !first.isAnnouncement &&
        !second.isAnnouncement &&
        first.isMine == second.isMine &&
        first.senderId == second.senderId &&
        days[a] == days[b] &&
        sameMinute(first, second, zone)
  }

  val rows = mutableListOf<ChatRow>()
  messages.forEachIndexed { index, message ->
    if (index == 0 || days[index - 1] != days[index]) rows += ChatRow.Day(days[index])
    rows +=
        ChatRow.Message(
            message,
            startsGroup = !sameGroup(index - 1, index),
            endsGroup = !sameGroup(index, index + 1),
        )
  }
  return rows
}

/**
 * Whether [a] and [b] were sent in the same minute in [zone], the precision of the time shown. A
 * message still being sent, without a time yet, is in the minute of any other.
 */
private fun sameMinute(a: ChatMessageItem, b: ChatMessageItem, zone: ZoneId): Boolean {
  val first = a.sentAt ?: return true
  val second = b.sentAt ?: return true
  return first.atZone(zone).truncatedTo(ChronoUnit.MINUTES) ==
      second.atZone(zone).truncatedTo(ChronoUnit.MINUTES)
}

/**
 * The [messages] by day and by run, following the latest one.
 *
 * While the bottom of the list is hidden, a round button above the field brings the user back down
 * to it, with the number of messages from others that arrived since it was hidden.
 *
 * @param onLongPress called with the id of someone else's message long-pressed.
 * @param onBottomVisibleChange called with whether the bottom of the list is visible, once shown
 *   and then each time it changes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatMessageList(
    messages: List<ChatMessageItem>,
    zone: ZoneId,
    today: LocalDate,
    onLongPress: (messageId: String) -> Unit = {},
    onBottomVisibleChange: (visible: Boolean) -> Unit = {},
) {
  val rows = remember(messages, zone, today) { chatRows(messages, zone, today) }
  val listState = rememberLazyListState()
  val latest = messages.last()
  // Keyed on the latest message rather than the count, which stays at the cap of the channel. It is
  // followed only from the bottom, or when it is the user's own, so reading older ones is not
  // interrupted; the latest one already followed tells whether the list was at the bottom.
  var followedId by remember { mutableStateOf<String?>(null) }
  // Read from the message followed rather than from the end of the list, which a new message moves
  // down for a moment before it is followed. The latest one counts too, for the moment the followed
  // one leaves the list without a new message: confirmed under another id, or its sender blocked.
  val latestId by rememberUpdatedState(latest.id)
  val bottomVisible by remember {
    derivedStateOf {
      followedId == null ||
          listState.layoutInfo.visibleItemsInfo.any { it.key == followedId || it.key == latestId }
    }
  }
  LaunchedEffect(latest.id) {
    if (bottomVisible || latest.isMine) listState.scrollToItem(rows.lastIndex)
    followedId = latest.id
  }
  // Whether it is open, not its height, so the animation of the keyboard does not restart this.
  val keyboardOpen = WindowInsets.isImeVisible
  LaunchedEffect(keyboardOpen) { if (keyboardOpen) listState.scrollToItem(rows.lastIndex) }
  val currentOnChange by rememberUpdatedState(onBottomVisibleChange)
  val currentMessages by rememberUpdatedState(messages)
  // The ids listed when the bottom was hidden, null while it is visible.
  var listedWhenHidden by remember { mutableStateOf<Set<String>?>(null) }
  LaunchedEffect(Unit) {
    snapshotFlow { bottomVisible }
        .collect { visible ->
          listedWhenHidden = if (visible) null else currentMessages.mapTo(HashSet()) { it.id }
          currentOnChange(visible)
        }
  }
  val currentRows by rememberUpdatedState(rows)
  val scope = rememberCoroutineScope()
  Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().testTag(TeamChatTestTags.MESSAGES),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    ) {
      rows.forEach { row ->
        when (row) {
          // Sticky, so the day of the messages on screen is always shown: the list opens at the
          // bottom, where an old message would otherwise show only its time and read as a current
          // one.
          is ChatRow.Day -> stickyHeader(key = row.key) { DayChip(row.day, today) }
          is ChatRow.Message -> item(key = row.key) { MessageRow(row, zone, onLongPress) }
        }
      }
    }
    LatestAnnouncement(rows, listState, zone, today)
    ScrollToBottomButton(
        visible = !bottomVisible,
        newCount = listedWhenHidden?.let { newMessagesSince(messages, it) } ?: 0,
        modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
    ) {
      scope.launch {
        listState.animateScrollToItem(currentRows.lastIndex)
        // Again without animation, in case a message arrived meanwhile.
        listState.scrollToItem(currentRows.lastIndex)
      }
    }
  }
}

/**
 * The number of [messages] from others after the last one in [listed], the ids listed when the
 * bottom of the list was hidden: those that arrived since. Older messages that come back into the
 * list, as after undoing a block, sit above that one and are not counted. A message removed
 * meanwhile is not counted either, since there is nothing left to read.
 */
internal fun newMessagesSince(messages: List<ChatMessageItem>, listed: Set<String>): Int {
  val lastListed = messages.indexOfLast { it.id in listed }
  return messages.drop(lastListed + 1).count { !it.isMine && !it.isRemoved }
}

/**
 * The round button that scrolls to the bottom of the list with [onClick], shown while [visible],
 * with the badge of [newCount] new messages when there are some. TalkBack reads the count in its
 * description, not in the badge.
 */
@Composable
private fun ScrollToBottomButton(
    visible: Boolean,
    newCount: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
  AnimatedVisibility(
      visible = visible,
      modifier = modifier,
      enter = fadeIn(settle()) + scaleIn(settle(), initialScale = 0.8f),
      exit = fadeOut(settle()) + scaleOut(settle(), targetScale = 0.8f),
  ) {
    val description =
        if (newCount > 0) {
          pluralStringResource(R.plurals.chat_scroll_to_bottom_new, newCount, newCount)
        } else {
          stringResource(R.string.chat_scroll_to_bottom)
        }
    Box {
      SmallFloatingActionButton(
          onClick = onClick,
          shape = CircleShape,
          containerColor = MaterialTheme.colorScheme.surface,
          contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
          // Above the badge's top corner, so it is not cut off.
          modifier =
              Modifier.padding(top = 8.dp)
                  .semantics { contentDescription = description }
                  .testTag(TeamChatTestTags.SCROLL_TO_BOTTOM),
      ) {
        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null)
      }
      if (newCount > 0) {
        UnreadBadge(
            newCount,
            TeamChatTestTags.SCROLL_TO_BOTTOM_COUNT,
            Modifier.align(Alignment.TopCenter),
        )
      }
    }
  }
}

/**
 * The latest announcement of [rows], pinned across the top while it is scrolled above the screen,
 * with the chip of the day on screen below it, since the bar covers the one pinned in the list. A
 * tap scrolls back to the announcement, and the bar hides again once it is on screen.
 */
@Composable
private fun LatestAnnouncement(
    rows: List<ChatRow>,
    listState: LazyListState,
    zone: ZoneId,
    today: LocalDate,
) {
  val index =
      remember(rows) { rows.indexOfLast { it is ChatRow.Message && it.message.isAnnouncement } }
  // The day of its chip, which the card shows when it is not today.
  val day =
      remember(rows, index) {
        rows.take(index.coerceAtLeast(0)).filterIsInstance<ChatRow.Day>().lastOrNull()?.day
      }
  val scrolledAbove by
      remember(rows, index) { derivedStateOf { isScrolledAbove(rows, index, listState) } }
  // The day of the chip pinned in the list: the last one at or above the first row on screen.
  val pinnedDay by
      remember(rows) {
        derivedStateOf {
          rows
              .take(listState.firstVisibleItemIndex + 1)
              .filterIsInstance<ChatRow.Day>()
              .lastOrNull()
        }
      }
  val scope = rememberCoroutineScope()
  AnimatedVisibility(
      visible = scrolledAbove,
      // Springs without a bounce, grown from its top edge so it seems to come out from under the
      // bar; with animations turned off in the system settings, it shows at once.
      enter =
          fadeIn(settle()) +
              scaleIn(settle(), initialScale = 0.92f, transformOrigin = FROM_TOP) +
              slideInVertically(settle()) { -it / 3 },
      exit =
          fadeOut(settle()) +
              scaleOut(settle(), targetScale = 0.92f, transformOrigin = FROM_TOP) +
              slideOutVertically(settle()) { -it / 3 },
  ) {
    val announcement =
        (rows.getOrNull(index) as? ChatRow.Message)?.message ?: return@AnimatedVisibility
    Column {
      StickyAnnouncement(announcement, zone, day ?: today, today) {
        // To the row above it, a chip or a message (the first row is always a chip), so the
        // announcement shows under the chip of its day, not behind it.
        scope.launch { listState.animateScrollToItem(index - 1) }
      }
      // A copy for the eye only: TalkBack already reads the chip in the list.
      pinnedDay?.let {
        DayChip(it.day, today, Modifier.clearAndSetSemantics {}, labelModifier = Modifier)
      }
    }
  }
}

/**
 * Whether the row at [index] of [rows] is out of sight above: scrolled above the screen, or with
 * all of it still on screen behind the chip pinned at the top of the list. Never when it is below,
 * where it would be newer than what is read.
 */
private fun isScrolledAbove(rows: List<ChatRow>, index: Int, listState: LazyListState): Boolean {
  if (index < 0) return false
  val visible = listState.layoutInfo.visibleItemsInfo
  val item = visible.firstOrNull { it.index == index }
  if (item == null) return index < listState.firstVisibleItemIndex
  // The chip pinned in the list is the only one above the row while the row is at the top.
  val chipBottom =
      visible
          .firstOrNull { it.index < index && rows[it.index] is ChatRow.Day }
          ?.let { it.offset + it.size } ?: listState.layoutInfo.viewportStartOffset
  return item.offset + item.size <= chipBottom
}

/** The middle of the top edge, where the pinned announcement grows from. */
private val FROM_TOP = TransformOrigin(0.5f, 0f)

/** A spring that settles without overshooting, at the pace of the system's transitions. */
private fun <T> settle() = spring<T>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 400f)

/**
 * The centred chip of [day] above its first message: "Today", "Yesterday", or the date.
 *
 * @param labelModifier the semantics and tag of its label: by default a heading, so TalkBack can
 *   jump from one day to the next.
 */
@Composable
private fun DayChip(
    day: LocalDate,
    today: LocalDate,
    modifier: Modifier = Modifier,
    labelModifier: Modifier = Modifier.semantics { heading() }.testTag(TeamChatTestTags.day(day)),
) {
  Box(
      modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
      contentAlignment = Alignment.Center,
  ) {
    Text(
        dayLabel(day, today),
        color = MaterialTheme.shifterColors.mutedText,
        style = MaterialTheme.typography.labelSmall,
        modifier =
            Modifier.background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                .padding(horizontal = 10.dp, vertical = 3.dp)
                .then(labelModifier),
    )
  }
}

/**
 * The name of [day] seen on [today]: "Today", "Yesterday", or the date, with its year if not this
 * one.
 */
@Composable
internal fun dayLabel(day: LocalDate, today: LocalDate): String =
    when (day) {
      today -> stringResource(R.string.chat_today)
      today.minusDays(1) -> stringResource(R.string.chat_yesterday)
      else -> day.formatDay(withYear = day.year != today.year)
    }
