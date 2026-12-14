// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.ui.components.BackTarget
import com.swent.shifter.ui.components.MenuScrim
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.ShifterLoadingIndicatorDefaults
import com.swent.shifter.ui.components.ShifterTopBar
import com.swent.shifter.ui.components.ShifterTopBarSpace
import com.swent.shifter.ui.components.TitleMenu
import com.swent.shifter.ui.events.EventCardUi

object EventSwitcherTestTags {
  const val MENU = "eventSwitcherMenu"
  const val SCRIM = "eventSwitcherScrim"
  const val LOADING = "eventSwitcherLoading"
  const val EMPTY = "eventSwitcherEmpty"
  const val ERROR = "eventSwitcherError"
  const val RETRY = "eventSwitcherRetry"

  fun event(id: String) = "eventSwitcherEvent_$id"

  fun currentMark(id: String) = "eventSwitcherCurrent_$id"
}

// The menu is as far from the sides as the bubbles of the bar.
private val MenuSide = 16.dp
private val MenuMaxHeight = 420.dp

/**
 * The events the title of an event's tabs lets the user switch to: [events], with the one open,
 * [currentId], ticked, [isLoading] while they are first read, [loadFailed] when they could not be,
 * [onSelect] called with another event picked, and [onRetry] to read them again after a failure.
 *
 * A plain class, not a data class: it holds callbacks, which are never equal from one composition
 * to the next.
 */
class EventSwitcher(
    val events: List<EventCardUi>,
    val currentId: String,
    val onSelect: (EventCardUi) -> Unit,
    val isLoading: Boolean = false,
    val loadFailed: Boolean = false,
    val onRetry: () -> Unit = {},
)

/**
 * A screen of an event's tabs under the [ShifterTopBar] of the event: its [title], and a back
 * button calling [onBack] that shows the list of events it leads to. With a [switcher], the title
 * pill opens the list of the user's events over a [MenuScrim]; tapping the veil, the pill again or
 * Back closes it. [actions], if any, are shown on the right of the bar.
 *
 * The bar is drawn above the [content], so the veil can dim the content and its bottom bar but not
 * the bar: the content is given the room of the bar, a [ShifterTopBarSpace], to put in its own
 * Scaffold's top bar.
 */
@Composable
fun EventTopBarLayout(
    title: String,
    onBack: () -> Unit,
    switcher: EventSwitcher?,
    modifier: Modifier = Modifier,
    actions: (@Composable () -> Unit)? = null,
    content: @Composable (topBar: @Composable () -> Unit) -> Unit,
) {
  var open by rememberSaveable { mutableStateOf(false) }
  BackHandler(enabled = open) { open = false }
  Box(modifier = modifier.fillMaxSize()) {
    // Behind the veil, the screen can no more be reached by TalkBack than by a tap.
    Box(Modifier.then(if (open) Modifier.semantics { hideFromAccessibility() } else Modifier)) {
      content { ShifterTopBarSpace() }
    }
    MenuScrim(
        visible = open,
        onClose = { open = false },
        closeLabel = stringResource(R.string.event_switcher_close),
        modifier = Modifier.testTag(EventSwitcherTestTags.SCRIM),
    )
    Column(modifier = Modifier.fillMaxWidth()) {
      ShifterTopBar(
          title = title,
          onBack = onBack,
          back =
              BackTarget(
                  Icons.AutoMirrored.Outlined.List,
                  stringResource(R.string.content_description_back_to_events),
              ),
          menu =
              switcher?.let {
                TitleMenu(
                    expanded = open,
                    label =
                        stringResource(
                            if (open) R.string.event_switcher_close
                            else R.string.event_switcher_open
                        ),
                    onToggle = { open = !open },
                )
              },
          actions = actions,
      )
      if (switcher != null) {
        EventMenu(
            switcher = switcher,
            visible = open,
            onPick = { event ->
              open = false
              if (event.id != switcher.currentId) switcher.onSelect(event)
            },
        )
      }
    }
  }
}

/** The list of the [switcher]'s events, under the bar, calling [onPick] with the one tapped. */
@Composable
private fun EventMenu(switcher: EventSwitcher, visible: Boolean, onPick: (EventCardUi) -> Unit) {
  val colors = MaterialTheme.colorScheme
  AnimatedVisibility(
      visible = visible,
      enter = fadeIn() + expandVertically(expandFrom = Alignment.Top),
      exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top),
  ) {
    Surface(
        modifier =
            Modifier.fillMaxWidth()
                .padding(horizontal = MenuSide)
                .testTag(EventSwitcherTestTags.MENU),
        shape = RoundedCornerShape(20.dp),
        color = colors.surfaceContainer,
        contentColor = colors.onSurface,
        border = BorderStroke(0.5.dp, colors.outline),
        shadowElevation = 12.dp,
    ) {
      Column(
          modifier =
              Modifier.heightIn(max = MenuMaxHeight)
                  .verticalScroll(rememberScrollState())
                  .selectableGroup()
                  .padding(8.dp),
          verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
            text = stringResource(R.string.event_switcher_title),
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurfaceVariant,
            modifier =
                Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp).semantics { heading() },
        )
        when {
          switcher.events.isEmpty() && switcher.isLoading ->
              Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                ShifterLoadingIndicator(
                    modifier = Modifier.testTag(EventSwitcherTestTags.LOADING),
                    size = ShifterLoadingIndicatorDefaults.SmallSize,
                )
              }
          switcher.events.isEmpty() && switcher.loadFailed -> LoadError(onRetry = switcher.onRetry)
          switcher.events.isEmpty() ->
              Text(
                  text = stringResource(R.string.event_switcher_empty),
                  style = MaterialTheme.typography.bodyMedium,
                  color = colors.onSurfaceVariant,
                  modifier =
                      Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                          .testTag(EventSwitcherTestTags.EMPTY),
              )
          else ->
              switcher.events.forEach { event ->
                EventItem(
                    event = event,
                    current = event.id == switcher.currentId,
                    onClick = { onPick(event) },
                )
              }
        }
      }
    }
  }
}

/** The events could not be read: says so, with a button calling [onRetry] to read them again. */
@Composable
private fun LoadError(onRetry: () -> Unit) {
  Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
  ) {
    Text(
        text = stringResource(R.string.my_events_load_error),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.weight(1f).testTag(EventSwitcherTestTags.ERROR),
    )
    TextButton(onClick = onRetry, modifier = Modifier.testTag(EventSwitcherTestTags.RETRY)) {
      Text(stringResource(R.string.event_switcher_retry))
    }
  }
}

/** A row of the menu: the [event]'s title, date and the user's role, ticked when [current]. */
@Composable
private fun EventItem(event: EventCardUi, current: Boolean, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(14.dp)
  val date = event.dateLabel
  val meta =
      event.footer.roleRes?.let {
        stringResource(R.string.event_switcher_meta, date, stringResource(it))
      } ?: date
  Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier =
          Modifier.fillMaxWidth()
              .clip(shape)
              .then(if (current) Modifier.background(colors.primaryContainer, shape) else Modifier)
              .testTag(EventSwitcherTestTags.event(event.id))
              .selectable(selected = current, role = Role.RadioButton, onClick = onClick)
              .padding(horizontal = 12.dp, vertical = 10.dp),
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
          text = event.title,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
          color = if (current) colors.onPrimaryContainer else colors.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
      )
      Text(
          text = meta,
          style = MaterialTheme.typography.bodySmall,
          color = if (current) colors.onPrimaryContainer else colors.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
      )
    }
    if (current) {
      Icon(
          Icons.Filled.Check,
          contentDescription = stringResource(R.string.event_switcher_current),
          tint = colors.primary,
          modifier =
              Modifier.padding(start = 8.dp).testTag(EventSwitcherTestTags.currentMark(event.id)),
      )
    }
  }
}
