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
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.event.EventType
import com.swent.shifter.ui.components.EventCover
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.ShifterLoadingIndicatorDefaults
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

/**
 * The action link of an event card. Its label and color follow from [type].
 *
 * @property inProgress the action was sent and waits for the backend: the button is disabled and
 *   shows a progress in place of its label, e.g. while a withdrawal is pending (#271).
 */
data class EventCardAction(
    val type: EventCardActionType,
    val inProgress: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * One event of a My Events list, as in the Figma (Mockup, Event cover): its [EventCover] on top,
 * its [cover] photo or the default cover of its type, dimmed once the application was rejected or
 * the event is over, then the title, the date and time, and a footer with the status and the role
 * on the left and the buttons on the right. The [action] button is hidden when it is null.
 *
 * @param cover the event's cover photo, or null for the default cover of its type: without a photo,
 *   while it loads, or when it cannot be read.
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
    cover: ImageBitmap? = null,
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
    CardCover(card, cover)
    CardBody(card, action, onChangeShifts)
  }
}

/**
 * The 130 dp [EventCover] of the card, its [photo] if it has one, dimmed when its badge
 * [EventBadge.dimsCover].
 */
@Composable
private fun CardCover(card: EventCardUi, photo: ImageBitmap?) {
  EventCover(
      type = card.type,
      photo = photo,
      photoModifier = Modifier.testTag(MyEventsTestTags.coverPhoto(card.id)),
      pillModifier = Modifier.testTag(MyEventsTestTags.coverType(card.id)),
      modifier =
          Modifier.fillMaxWidth().height(130.dp).testTag(MyEventsTestTags.eventCover(card.id)),
      dimmed = card.badge.dimsCover,
  )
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
              // The buttons' touch area reaches past them, as far below as above.
              bottom = if (hasButtons) 12.dp - BUTTON_TOUCH_MARGIN else 16.dp,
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
        modifier =
            Modifier.fillMaxWidth()
                .padding(top = if (hasButtons) 10.dp - BUTTON_TOUCH_MARGIN else 10.dp)
                .heightIn(min = BUTTON_HEIGHT),
    ) {
      StatusAndRole(
          card.badge,
          card.footer,
          modifier = Modifier.weight(1f),
          statusModifier = Modifier.testTag(MyEventsTestTags.statusPill(card.id)),
      )
      if (onChangeShifts != null) {
        CardButton(
            label = stringResource(R.string.my_events_shifts),
            color = colors.primary,
            onClick = onChangeShifts,
            description = stringResource(R.string.my_events_change_shifts),
            modifier = Modifier.testTag(MyEventsTestTags.changeShifts(card.id)),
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
            progressDescription =
                if (action.inProgress) stringResource(action.type.progressRes) else null,
        )
      }
    }
  }
}

/** The height of a card's buttons, as in the Figma. */
private val BUTTON_HEIGHT = 34.dp

/** How far the 48 dp touch area of a button reaches above and below it. */
private val BUTTON_TOUCH_MARGIN = (48.dp - BUTTON_HEIGHT) / 2

/**
 * The compact, grey, rounded button of a card footer, [BUTTON_HEIGHT] tall as in the Figma. Its
 * click, and so its node for screen readers, spans a touch area of the minimum interactive size
 * around it, while the ripple stays on the pill.
 *
 * @param description read instead of [label], when the label alone is too short to say what the
 *   button does.
 * @param progressDescription when not null, the action is in progress: the button is disabled,
 *   shows a progress in place of its label, keeping its width, and is read as this text.
 */
@Composable
private fun CardButton(
    label: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    progressDescription: String? = null,
) {
  val presses = remember { MutableInteractionSource() }
  val inProgress = progressDescription != null
  val readAs = progressDescription ?: description
  Box(
      contentAlignment = Alignment.Center,
      modifier =
          modifier
              .then(
                  if (readAs == null) Modifier
                  else
                      Modifier.clearAndSetSemantics {
                        contentDescription = readAs
                        role = Role.Button
                        // While it runs, no action is offered, as the clickable below.
                        if (inProgress) disabled()
                        else
                            onClick(
                                action = {
                                  onClick()
                                  true
                                }
                            )
                      }
              )
              .clickable(
                  presses,
                  indication = null,
                  enabled = !inProgress,
                  role = Role.Button,
                  onClick = onClick,
              )
              .minimumInteractiveComponentSize()
              .height(BUTTON_HEIGHT)
              .clip(RoundedCornerShape(BUTTON_HEIGHT / 2))
              .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
              .indication(presses, ripple())
              .padding(horizontal = 14.dp),
  ) {
    // Kept, but hidden, under the progress, so the button does not change width.
    Text(
        text = label,
        color = color,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.alpha(if (inProgress) 0f else 1f),
    )
    if (inProgress) {
      // The button already says what runs, through its description.
      ShifterLoadingIndicator(
          contentDescription = null,
          size = ShifterLoadingIndicatorDefaults.SmallSize,
          color = color,
      )
    }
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
 * then the user's role, if the [footer] names one.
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
    val role = footer.roleRes ?: return@Row
    Text(text = "·", color = muted, fontSize = 14.sp, modifier = Modifier.clearAndSetSemantics {})
    Text(
        text = stringResource(role),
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
        EventBadge.REJECTED,
        EventBadge.DELETED -> MaterialTheme.colorScheme.error
        EventBadge.IN_PREPARATION -> MaterialTheme.colorScheme.primary
        EventBadge.ENDED -> MaterialTheme.colorScheme.onSurfaceVariant
      }

@get:StringRes
private val EventBadge.labelRes: Int
  get() =
      when (this) {
        EventBadge.CONFIRMED -> R.string.my_events_badge_confirmed
        EventBadge.PENDING_APPROVAL -> R.string.my_events_badge_pending
        EventBadge.REJECTED -> R.string.my_events_badge_rejected
        EventBadge.DELETED -> R.string.my_events_badge_deleted
        EventBadge.IN_PREPARATION -> R.string.my_events_badge_in_preparation
        EventBadge.ONGOING -> R.string.my_events_badge_ongoing
        EventBadge.ENDED -> R.string.my_events_badge_ended
      }

/**
 * The role a footer names: a pending application was made as a volunteer, and a declined
 * application or a deleted event gives no role.
 */
@get:StringRes
internal val EventCardFooter.roleRes: Int?
  get() =
      when (this) {
        EventCardFooter.VOLUNTEER,
        EventCardFooter.AWAITING_APPROVAL -> R.string.my_events_role_volunteer
        EventCardFooter.DECLINED,
        EventCardFooter.DELETED -> null
        EventCardFooter.MANAGER -> R.string.my_events_role_manager
        EventCardFooter.ORGANIZER -> R.string.my_events_role_organizer
      }

@get:StringRes
private val EventCardActionType.labelRes: Int
  get() =
      when (this) {
        EventCardActionType.WITHDRAW -> R.string.my_events_action_withdraw
      }

/** What the action button is read as while it waits for the backend. */
@get:StringRes
private val EventCardActionType.progressRes: Int
  get() =
      when (this) {
        EventCardActionType.WITHDRAW -> R.string.my_events_action_withdrawing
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
                timeLabel = "08:00 – 14:00",
                badge = EventBadge.CONFIRMED,
                footer = EventCardFooter.VOLUNTEER,
                type = EventType.SPORT,
            ),
        action = EventCardAction(EventCardActionType.WITHDRAW) {},
    )
  }
}
