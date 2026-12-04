// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events.components

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
import com.swent.shifter.ui.components.colors
import com.swent.shifter.ui.components.coverBackground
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
 * One event of a My Events list, as in the Figma (Mockup, Event cover): the default [EventCover] of
 * its type on top, dimmed once the application was rejected or the event is over, then the title,
 * the date and time, and a footer with the status and the role on the left and the buttons on the
 * right. The [action] button is hidden when it is null.
 *
 * @param onOpen what tapping the card does, or null for a card that cannot be opened. The buttons
 *   keep their own click, so withdrawing from an event does not open it. The tap is a gesture and a
 *   semantics action rather than a [clickable], which would merge the labels of the card into one
 *   node and take the status and the buttons off the accessibility tree; the ripple is added on its
 *   own, as an indication carries no semantics.
 * @param onChangeShifts what the Shifts button next to the action does, or null to hide it, as on
 *   every card but a pending application with shifts (#601).
 */
@Composable
fun EventCard(
    card: EventCardUi,
    action: EventCardAction?,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null,
    onChangeShifts: (() -> Unit)? = null,
) {
  // Read at the tap rather than captured, so the gesture is never restarted to follow it.
  val latestOnOpen by rememberUpdatedState(onOpen)
  val presses = remember { MutableInteractionSource() }
  Column(
      modifier =
          modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(20.dp))
              .background(MaterialTheme.colorScheme.surfaceVariant)
              .then(
                  // A card that opens is what screen readers focus, its texts read with it.
                  if (onOpen == null) Modifier
                  else Modifier.openedBy(presses) { latestOnOpen?.invoke() }.refreshAction()
              )
              .testTag(MyEventsTestTags.eventCard(card.id)),
  ) {
    CardCover(card)
    CardBody(card, action, onChangeShifts)
  }
}

/**
 * The 130 dp cover band, the 120 dp [EventCover] centred in it like in the Figma. A rejected
 * application or an event that is over dims it, so the cards that still matter stand out; its pill
 * stays readable.
 */
@Composable
private fun CardCover(card: EventCardUi) {
  val dimmed = card.badge == EventBadge.REJECTED || card.badge == EventBadge.ENDED
  Box(
      contentAlignment = Alignment.Center,
      modifier =
          Modifier.fillMaxWidth()
              .height(130.dp)
              .background(card.type.colors.coverBackground(dimmed))
              .testTag(MyEventsTestTags.eventCover(card.id)),
  ) {
    EventCover(
        type = card.type,
        pillModifier = Modifier.testTag(MyEventsTestTags.coverType(card.id)),
        modifier = Modifier.fillMaxWidth().height(120.dp),
        dimmed = dimmed,
    )
  }
}

/** The title, the date and time, and the footer of the card, under its cover. */
@Composable
private fun CardBody(card: EventCardUi, action: EventCardAction?, onChangeShifts: (() -> Unit)?) {
  val colors = MaterialTheme.colorScheme
  val hasButtons = action != null || onChangeShifts != null
  Column(
      verticalArrangement = Arrangement.spacedBy(2.dp),
      modifier =
          Modifier.padding(
              start = 16.dp,
              top = 14.dp,
              end = 12.dp,
              bottom = if (hasButtons) 12.dp else 16.dp,
          ),
  ) {
    Text(
        text = card.title,
        color = colors.onSurface,
        fontSize = 17.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        // Focused on its own when the card does not open.
        modifier = Modifier.refreshAction(),
    )
    Text(
        text = stringResource(R.string.my_events_date_and_time, card.dateLabel, card.timeLabel),
        color = colors.onSurfaceVariant,
        fontSize = 14.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 34.dp),
    ) {
      StatusAndRole(
          card.badge,
          card.footer,
          modifier = Modifier.weight(1f),
          statusModifier = Modifier.testTag(MyEventsTestTags.statusPill(card.id)),
      )
      if (onChangeShifts != null) {
        val changeShiftsLabel = stringResource(R.string.my_events_change_shifts)
        CardButton(
            label = stringResource(R.string.my_events_shifts),
            color = colors.primary,
            onClick = onChangeShifts,
            modifier =
                Modifier.semantics { contentDescription = changeShiftsLabel }
                    .testTag(MyEventsTestTags.changeShifts(card.id)),
        )
      }
      if (action != null) {
        CardButton(
            label = stringResource(action.type.labelRes),
            color =
                when (action.type) {
                  EventCardActionType.WITHDRAW -> colors.error
                },
            onClick = action.onClick,
            modifier = Modifier.testTag(MyEventsTestTags.eventAction(card.id)),
        )
      }
    }
  }
}

/**
 * The compact, grey, rounded button of a card footer, 34 dp tall as in the Figma. Compose widens
 * its touch area to the minimum touch target, without growing the footer.
 */
@Composable
private fun CardButton(
    label: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
  Box(
      contentAlignment = Alignment.Center,
      modifier =
          modifier
              .height(34.dp)
              .clip(RoundedCornerShape(17.dp))
              .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
              .clickable(role = Role.Button, onClick = onClick)
              .padding(horizontal = 14.dp),
  ) {
    Text(text = label, color = color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
  }
}

/**
 * Taps anywhere on the card, leaving the labels it contains their own accessibility nodes, and
 * ripples under the finger like any other surface. A tap on a button is consumed by its own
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

/**
 * "● Confirmed · Volunteer": a dot and the word of the [badge] in its color, never the color alone,
 * then the user's role.
 *
 * @param statusModifier for the dot and the word, read as one text such as "Confirmed".
 */
@Composable
fun StatusAndRole(
    badge: EventBadge,
    footer: EventCardFooter,
    modifier: Modifier = Modifier,
    statusModifier: Modifier = Modifier,
) {
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  val color = badge.color
  Row(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalAlignment = Alignment.CenterVertically,
      modifier = modifier,
  ) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = statusModifier.semantics(mergeDescendants = true) {},
    ) {
      Box(Modifier.size(8.dp).clip(CircleShape).background(color))
      Text(
          text = stringResource(badge.labelRes),
          color = color,
          fontSize = 14.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
      )
    }
    Text(text = "·", color = muted, fontSize = 14.sp, modifier = Modifier.clearAndSetSemantics {})
    Text(
        text = stringResource(footer.roleRes),
        color = muted,
        fontSize = 14.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
  }
}

/** The color of a [EventBadge]'s dot and word. */
private val EventBadge.color: Color
  @Composable
  get() =
      when (this) {
        EventBadge.CONFIRMED,
        EventBadge.ONGOING -> MaterialTheme.shifterColors.success
        EventBadge.PENDING_APPROVAL -> MaterialTheme.shifterColors.warning
        EventBadge.REJECTED -> MaterialTheme.colorScheme.error
        EventBadge.IN_PREPARATION -> MaterialTheme.colorScheme.primary
        EventBadge.ENDED -> MaterialTheme.colorScheme.onSurfaceVariant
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

/** The role a footer names. An application, pending or declined, was made as a volunteer. */
@get:StringRes
private val EventCardFooter.roleRes: Int
  get() =
      when (this) {
        EventCardFooter.VOLUNTEER,
        EventCardFooter.AWAITING_APPROVAL,
        EventCardFooter.DECLINED -> R.string.my_events_role_volunteer
        EventCardFooter.MANAGER -> R.string.my_events_role_manager
        EventCardFooter.ORGANIZER -> R.string.my_events_role_organizer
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
