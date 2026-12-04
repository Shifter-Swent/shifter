// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.event.EventType
import com.swent.shifter.ui.components.EventCover
import com.swent.shifter.ui.components.Pill
import com.swent.shifter.ui.components.PillColors
import com.swent.shifter.ui.components.refreshAction
import com.swent.shifter.ui.events.EventBadge
import com.swent.shifter.ui.events.EventCardFooter
import com.swent.shifter.ui.events.EventCardUi
import com.swent.shifter.ui.events.MyEventsTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import com.swent.shifter.ui.theme.shifterColors

/** The kinds of action link an event card can show at the bottom right. */
enum class EventCardActionType {
  WITHDRAW,
}

/** The action link of an event card. Its label and color follow from [type]. */
data class EventCardAction(val type: EventCardActionType, val onClick: () -> Unit)

/**
 * One event of a My Events list: the default [EventCover] of its type on top, then its labels. The
 * [action] link is hidden when it is null.
 *
 * @param onOpen what tapping the card does, or null for a card that cannot be opened. The [action]
 *   link keeps its own click, so withdrawing from an event does not open it. The tap is a gesture
 *   and a semantics action rather than a [clickable], which would merge the labels of the card into
 *   one node and take the pill and the action link off the accessibility tree; the ripple is added
 *   on its own, as an indication carries no semantics.
 * @param onChangeShifts what the full-width Change my shifts button under the footer does, or null
 *   to hide it, as on every card but a pending application with shifts (#601).
 */
@Composable
fun EventCard(
    card: EventCardUi,
    action: EventCardAction?,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null,
    onChangeShifts: (() -> Unit)? = null,
) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(16.dp)
  // Read at the tap rather than captured, so the gesture is never restarted to follow it.
  val latestOnOpen by rememberUpdatedState(onOpen)
  val presses = remember { MutableInteractionSource() }
  Column(
      modifier =
          modifier
              .fillMaxWidth()
              .clip(shape)
              .background(colors.surfaceVariant)
              .border(1.dp, colors.outlineVariant, shape)
              .then(
                  // A card that opens is what screen readers focus, its texts read with it.
                  if (onOpen == null) Modifier
                  else Modifier.openedBy(presses) { latestOnOpen?.invoke() }.refreshAction()
              )
              .testTag(MyEventsTestTags.eventCard(card.id)),
  ) {
    EventCover(
        type = card.type,
        pillModifier = Modifier.testTag(MyEventsTestTags.coverType(card.id)),
        modifier =
            Modifier.fillMaxWidth().height(120.dp).testTag(MyEventsTestTags.eventCover(card.id)),
    )
    EventCardBody(card, action, onChangeShifts)
  }
}

/** The labels of the card under its cover, and its action link and button. */
@Composable
private fun EventCardBody(
    card: EventCardUi,
    action: EventCardAction?,
    onChangeShifts: (() -> Unit)?,
) {
  val colors = MaterialTheme.colorScheme
  Column(
      verticalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier.padding(16.dp),
  ) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
      StatusPill(card.badge, Modifier.testTag(MyEventsTestTags.statusPill(card.id)))
      Text(text = card.dateLabel, color = colors.onSurfaceVariant, fontSize = 12.sp)
    }

    Text(
        text = card.title,
        color = colors.onSurface,
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        // Focused on its own when the card does not open.
        modifier = Modifier.refreshAction(),
    )

    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      EventMeta(R.drawable.ic_map_pin, card.locationLabel, Modifier.weight(1f, fill = false))
      EventMeta(R.drawable.ic_clock, card.timeLabel)
    }

    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
      Text(
          text = stringResource(card.footer.labelRes),
          color = MaterialTheme.shifterColors.mutedText,
          fontSize = 12.sp,
      )
      if (action != null) {
        Text(
            text = stringResource(action.type.labelRes),
            color =
                when (action.type) {
                  EventCardActionType.WITHDRAW -> colors.error
                },
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier =
                Modifier.clickable(onClick = action.onClick)
                    .testTag(MyEventsTestTags.eventAction(card.id)),
        )
      }
    }

    if (onChangeShifts != null) {
      ChangeShiftsButton(onChangeShifts, Modifier.testTag(MyEventsTestTags.changeShifts(card.id)))
    }
  }
}

/** The outlined, full-width "Change my shifts" button of a pending card, with its clock. */
@Composable
private fun ChangeShiftsButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  OutlinedButton(
      onClick = onClick,
      shape = RoundedCornerShape(10.dp),
      border = BorderStroke(1.dp, colors.outlineVariant),
      contentPadding = PaddingValues(horizontal = 12.dp),
      modifier = modifier.fillMaxWidth().height(36.dp),
  ) {
    Icon(
        painter = painterResource(R.drawable.ic_clock),
        contentDescription = null,
        tint = colors.primary,
        modifier = Modifier.size(16.dp),
    )
    Text(
        text = stringResource(R.string.my_events_change_shifts),
        color = colors.primary,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 6.dp),
    )
  }
}

/**
 * Taps anywhere on the card, leaving the labels it contains their own accessibility nodes, and
 * ripples under the finger like any other surface. A tap on the action link is consumed by its own
 * [clickable] and never reaches here.
 */
private fun Modifier.openedBy(presses: MutableInteractionSource, onOpen: () -> Unit): Modifier =
    pointerInput(Unit) {
          detectTapGestures(
              onPress = {
                val press = PressInteraction.Press(it)
                presses.emit(press)
                if (tryAwaitRelease()) presses.emit(PressInteraction.Release(press))
                else presses.emit(PressInteraction.Cancel(press))
              },
              onTap = { onOpen() },
          )
        }
        .indication(presses, ripple())
        .semantics {
          onClick {
            onOpen()
            true
          }
        }

/** Colored "● Label" pill, colored after the [badge]. */
@Composable
fun StatusPill(badge: EventBadge, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val pillColors =
      when (badge) {
        EventBadge.CONFIRMED,
        EventBadge.ONGOING ->
            PillColors(
                MaterialTheme.shifterColors.success,
                MaterialTheme.shifterColors.successContainer,
            )
        EventBadge.PENDING_APPROVAL ->
            PillColors(
                MaterialTheme.shifterColors.warning,
                MaterialTheme.shifterColors.warningContainer,
            )
        EventBadge.REJECTED -> PillColors(colors.error, colors.errorContainer)
        EventBadge.IN_PREPARATION -> PillColors(colors.primary, colors.primaryContainer)
        EventBadge.ENDED -> PillColors(colors.onSurfaceVariant, MaterialTheme.shifterColors.divider)
      }
  Pill(
      text = stringResource(R.string.my_events_status_pill, stringResource(badge.labelRes)),
      colors = pillColors,
      modifier = modifier,
  )
}

/** An icon and its text. The icon is tinted like the text, so both follow the theme. */
@Composable
private fun EventMeta(@DrawableRes icon: Int, text: String, modifier: Modifier = Modifier) {
  val color = MaterialTheme.colorScheme.onSurfaceVariant
  Row(
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      verticalAlignment = Alignment.CenterVertically,
      modifier = modifier,
  ) {
    Icon(
        painter = painterResource(icon),
        contentDescription = null,
        tint = color,
        modifier = Modifier.size(14.dp),
    )
    Text(
        text = text,
        color = color,
        fontSize = 12.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
  }
}

@get:StringRes
private val EventBadge.labelRes: Int
  get() =
      when (this) {
        EventBadge.CONFIRMED -> R.string.my_events_badge_confirmed
        EventBadge.PENDING_APPROVAL -> R.string.my_events_badge_pending_approval
        EventBadge.REJECTED -> R.string.my_events_badge_rejected
        EventBadge.IN_PREPARATION -> R.string.my_events_badge_in_preparation
        EventBadge.ONGOING -> R.string.my_events_badge_ongoing
        EventBadge.ENDED -> R.string.my_events_badge_ended
      }

@get:StringRes
private val EventCardFooter.labelRes: Int
  get() =
      when (this) {
        EventCardFooter.VOLUNTEER -> R.string.my_events_footer_volunteer
        EventCardFooter.MANAGER -> R.string.my_events_footer_manager
        EventCardFooter.ORGANIZER -> R.string.my_events_footer_organizer
        EventCardFooter.AWAITING_APPROVAL -> R.string.my_events_footer_awaiting_approval
        EventCardFooter.DECLINED -> R.string.my_events_footer_declined
      }

@get:StringRes
private val EventCardActionType.labelRes: Int
  get() =
      when (this) {
        EventCardActionType.WITHDRAW -> R.string.my_events_action_withdraw
      }

@Preview
@Composable
private fun EventCardPreview() {
  ShifterTheme {
    EventCard(
        card =
            EventCardUi(
                id = "city-marathon",
                title = "City Marathon 2025",
                dateLabel = "Sat 14 Jun 2025",
                locationLabel = "Lyon, Place Bellecour",
                timeLabel = "08:00 – 14:00",
                badge = EventBadge.CONFIRMED,
                footer = EventCardFooter.VOLUNTEER,
                type = EventType.SPORT,
            ),
        action = EventCardAction(EventCardActionType.WITHDRAW) {},
    )
  }
}
