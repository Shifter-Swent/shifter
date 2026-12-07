// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.time.formatTime
import com.swent.shifter.ui.components.nowcard.CountdownBar
import com.swent.shifter.ui.components.nowcard.NowCardContainer
import com.swent.shifter.ui.components.nowcard.NowCardRules
import com.swent.shifter.ui.components.nowcard.NowTone
import com.swent.shifter.ui.components.nowcard.TimeBar
import com.swent.shifter.ui.components.nowcard.accent
import com.swent.shifter.ui.components.time.formatDuration
import com.swent.shifter.ui.components.time.minutesLeft
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

object MissionSheetTestTags {
  const val SHEET = "MapMissionSheet"
  const val HANDLE = "MapMissionSheetHandle"
  const val TITLE = "MapMissionTitle"
}

/** The handle's touch target around its drawn bar, one node for a screen reader. */
private val HANDLE_TARGET = 48.dp

/** How far the sheet is pulled down before letting go closes it. */
private val DISMISS_DISTANCE = 96.dp

/** How fast a fling down closes the sheet, whatever its distance, in pixels per second. */
private const val DISMISS_VELOCITY = 1_200f

/** How much of the sheet's opacity a pull fades at most, so it never vanishes under the finger. */
private const val MAX_FADE = 0.6f

/** Within this of its start, a mission's headline counts down rather than giving its hour. */
private val COUNTDOWN_UNDER: Duration = Duration.ofHours(1)

/**
 * The card of the selected mission [pin], rising over the map in the now card's look: its phase,
 * when it starts or ends, its title and its hours. Pulling it down closes it ([onDismiss]).
 *
 * @param now the time the card counts from, such as [MapUiState.now].
 * @param zone the time zone the hours are shown in.
 */
@Composable
fun MissionSheet(
    pin: MissionPin,
    now: Instant,
    onDismiss: () -> Unit,
    zone: ZoneId,
    modifier: Modifier = Modifier,
) {
  SwipeDownSheet(onDismiss = onDismiss, modifier = modifier.testTag(MissionSheetTestTags.SHEET)) {
    MissionCard(pin, now, zone)
  }
}

/**
 * A card rising over the map, under a handle: pulled down past [DISMISS_DISTANCE], or flung down,
 * it closes ([onDismiss]); let go before, it springs back. It fades a little as it is pulled. A
 * screen reader closes it from the handle, which carries the dismiss action, as Material's bottom
 * sheets do.
 */
@Composable
private fun SwipeDownSheet(
    onDismiss: () -> Unit,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
  val dismissPx = with(LocalDensity.current) { DISMISS_DISTANCE.toPx() }
  // How far the card is drawn below its place, animated back on release.
  val pull = remember { Animatable(0f) }
  val scope = rememberCoroutineScope()
  // How far the finger went in this drag, down positive, even above the card's place.
  var dragged by remember { mutableFloatStateOf(0f) }
  // Read at the time of the gesture, not of the composition that made the drag state.
  val currentOnDismiss by rememberUpdatedState(onDismiss)
  val drag = rememberDraggableState { delta ->
    dragged += delta
    scope.launch { pull.snapTo(dragged.coerceAtLeast(0f)) }
  }
  Column(
      modifier =
          modifier
              .fillMaxWidth()
              .offset { IntOffset(0, pull.value.roundToInt()) }
              .graphicsLayer { alpha = 1f - (pull.value / (dismissPx * 3)).coerceIn(0f, MAX_FADE) }
              .draggable(
                  state = drag,
                  orientation = Orientation.Vertical,
                  onDragStarted = {
                    // Caught while it springs back: the spring stops, and the drag goes on from
                    // where the card is rather than from its place.
                    pull.stop()
                    dragged = pull.value
                  },
                  onDragStopped = { velocity ->
                    if (dragged > dismissPx || velocity > DISMISS_VELOCITY) {
                      // Left where it is: it slides away from there.
                      currentOnDismiss()
                    } else {
                      // In the sheet's own scope, which outlives the gesture's.
                      scope.launch { pull.animateTo(0f, spring()) }
                    }
                  },
              ),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    val handleDescription = stringResource(R.string.map_card_handle_close)
    // A touch target around the drawn handle, which a screen reader closes the card from.
    Box(
        modifier =
            Modifier.size(HANDLE_TARGET)
                .semantics(mergeDescendants = true) {
                  contentDescription = handleDescription
                  onClick {
                    currentOnDismiss()
                    true
                  }
                  dismiss {
                    currentOnDismiss()
                    true
                  }
                }
                .testTag(MissionSheetTestTags.HANDLE),
        contentAlignment = Alignment.Center,
    ) {
      Box(
          modifier =
              Modifier.size(width = 40.dp, height = 5.dp)
                  .background(MaterialTheme.colorScheme.onSurfaceVariant, CircleShape)
      )
    }
    content()
  }
}

/** What the card's body draws, compared by its fields as [NowCardContainer] asks. */
private data class CardState(val pin: MissionPin, val now: Instant)

private val MissionPhase.tone: NowTone
  get() =
      when (this) {
        MissionPhase.LIVE -> NowTone.LIVE
        MissionPhase.NEXT -> NowTone.SOON
        MissionPhase.UPCOMING,
        MissionPhase.PAST -> NowTone.CALM
      }

@Composable
private fun MissionCard(pin: MissionPin, now: Instant, zone: ZoneId) {
  val status =
      stringResource(
          when (pin.phase) {
            MissionPhase.LIVE -> R.string.map_phase_live
            MissionPhase.NEXT -> R.string.map_phase_next
            MissionPhase.UPCOMING -> R.string.map_phase_upcoming
            MissionPhase.PAST -> R.string.map_phase_past
          }
      )
  NowCardContainer(
      tone = pin.phase.tone,
      status = status,
      headline = headline(pin, now, zone),
      state = CardState(pin, now),
  ) { state ->
    Text(
        text = state.pin.marker.title,
        color = MaterialTheme.colorScheme.onSurface,
        fontSize = 17.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.testTag(MissionSheetTestTags.TITLE),
    )
    // The bar carries the hours, and the pin the place: the card does not repeat them.
    val soon =
        state.pin.phase == MissionPhase.NEXT &&
            minutesLeft(state.now, state.pin.startAt) <= NowCardRules.SOON_BEFORE_START
    if (soon) {
      CountdownBar(
          start = state.pin.startAt,
          now = state.now,
          window = NowCardRules.SOON_BEFORE_START,
          color = NowTone.SOON.accent,
          zone = zone,
      )
    } else {
      // A mission closed before its end shows its bar full, without the time it had left.
      val barNow =
          if (state.pin.phase == MissionPhase.PAST) maxOf(state.now, state.pin.endAt) else state.now
      TimeBar(state.pin.startAt, state.pin.endAt, barNow, state.pin.phase.tone.accent, zone)
    }
  }
}

/**
 * What the card says first: the time left of a live mission, when a past one ended, and when one to
 * come starts, counted down in its last hour. A mission closed before its end only says it is
 * completed: its end is still to come, and when it was closed is not known.
 */
@Composable
private fun headline(pin: MissionPin, now: Instant, zone: ZoneId): String =
    when (pin.phase) {
      MissionPhase.LIVE ->
          stringResource(R.string.now_card_left, formatDuration(minutesLeft(now, pin.endAt)))
      MissionPhase.PAST ->
          if (pin.endAt > now) stringResource(R.string.map_card_completed)
          else stringResource(R.string.map_card_ended_at, pin.endAt.formatTime(zone))
      MissionPhase.NEXT,
      MissionPhase.UPCOMING -> {
        val wait = minutesLeft(now, pin.startAt)
        if (wait < COUNTDOWN_UNDER) {
          stringResource(R.string.now_card_in, formatDuration(maxOf(wait, Duration.ofMinutes(1))))
        } else {
          stringResource(R.string.now_card_at, pin.startAt.formatTime(zone))
        }
      }
    }
