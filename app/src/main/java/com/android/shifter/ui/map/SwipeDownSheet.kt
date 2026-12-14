// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** The handle's touch target around its drawn bar, one node for a screen reader. */
private val HANDLE_TARGET = 48.dp

/** How far the sheet is pulled down before letting go closes it. */
private val DISMISS_DISTANCE = 96.dp

/** How fast a fling down closes the sheet, whatever its distance, in pixels per second. */
private const val DISMISS_VELOCITY = 1_200f

/** How much of the sheet's opacity a pull fades at most, so it never vanishes under the finger. */
private const val MAX_FADE = 0.6f

/**
 * The stiffness of the card's fold and expand (#1130): of the spring that brings the card back to
 * its place after a swipe that folds or expands it, and of the details that shrink or grow in it.
 * One stiffness for both, so the card's top edge goes to its new place in one motion, rather than
 * springing up fast and then sliding down while the details shrink.
 */
internal const val CARD_RESIZE_STIFFNESS = Spring.StiffnessMediumLow

/**
 * How much of a swipe up a folded card follows before it expands (#1130): it moves with the finger,
 * but held back, so the swipe feels connected to the card without lifting it off its place.
 */
private const val RISE_RESISTANCE = 0.4f

/** The most a folded card rises under the finger, whatever the length of the swipe up. */
private val MAX_RISE = 48.dp

/**
 * Where the card is drawn for a drag of [dragged] pixels (down positive): under the finger going
 * down; going up, held back by [RISE_RESISTANCE] up to [maxRise] pixels when it [canRise], else at
 * its place.
 */
private fun pullFor(dragged: Float, canRise: Boolean, maxRise: Float): Float =
    when {
      dragged >= 0f -> dragged
      canRise -> (dragged * RISE_RESISTANCE).coerceAtLeast(-maxRise)
      else -> 0f
    }

/** The drag that draws the card at [pull], so a drag caught mid-spring goes on from there. */
private fun draggedFor(pull: Float): Float = if (pull >= 0f) pull else pull / RISE_RESISTANCE

/** What letting the sheet go does, from where and how fast it was going. */
private enum class Release {
  DISMISS,
  FOLD,
  EXPAND,
  SPRING_BACK,
}

/**
 * What letting the sheet go does after a drag of [dragged] pixels (down positive) ending at
 * [velocity]: past [distance] or flung down, an [expanded] sheet folds and a folded one closes;
 * past it or flung up, a folded sheet that can [expand] expands. Otherwise it springs back.
 */
private fun release(
    dragged: Float,
    velocity: Float,
    distance: Float,
    expanded: Boolean,
    expand: Boolean,
): Release {
  val down = dragged > distance || velocity > DISMISS_VELOCITY
  val up = dragged < -distance || velocity < -DISMISS_VELOCITY
  return when {
    down -> if (expand && expanded) Release.FOLD else Release.DISMISS
    up && expand && !expanded -> Release.EXPAND
    else -> Release.SPRING_BACK
  }
}

/**
 * How the card goes back to its place after [outcome]: at the pace of its details when they fold or
 * expand ([CARD_RESIZE_STIFFNESS]), else with the default spring.
 */
private fun returnSpec(outcome: Release): AnimationSpec<Float> =
    if (outcome == Release.SPRING_BACK) spring() else spring(stiffness = CARD_RESIZE_STIFFNESS)

/**
 * A card rising over the map, under a handle: pulled down past [DISMISS_DISTANCE], or flung down,
 * it closes ([onDismiss]); let go before, it springs back. It fades a little as it is pulled. A
 * screen reader closes it from the handle, which carries the dismiss action, as Material's bottom
 * sheets do. Shared by the cards of the map.
 *
 * With [onExpandedChange], the card also folds (#880): folded, a tap on it or on its handle, or a
 * swipe up past the same distance, expands it, the card rising a little under the finger meanwhile
 * ([RISE_RESISTANCE]); expanded, a tap on the handle or a swipe down folds it, and only a second
 * swipe closes it. The handle then says what a tap on it does and whether the card is [expanded],
 * and gives a screen reader the action to expand or collapse it, besides dismiss; a click on it
 * does the same. Without it, the card never expands, and a click on the handle closes it.
 *
 * @param handleTag the test tag of the handle, the card's own.
 * @param expanded whether the card shows its details, kept by the caller; read only with
 *   [onExpandedChange].
 * @param onExpandedChange asked to expand (true) or fold (false) the card; null for a card that
 *   never expands.
 */
@Composable
internal fun SwipeDownSheet(
    onDismiss: () -> Unit,
    handleTag: String,
    modifier: Modifier = Modifier,
    expanded: Boolean = false,
    onExpandedChange: ((Boolean) -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
  val dismissPx = with(LocalDensity.current) { DISMISS_DISTANCE.toPx() }
  val maxRisePx = with(LocalDensity.current) { MAX_RISE.toPx() }
  // How far the card is drawn below its place (above it when negative), animated back on release.
  val pull = remember { Animatable(0f) }
  val scope = rememberCoroutineScope()
  // How far the finger went in this drag, down positive, even above the card's place.
  var dragged by remember { mutableFloatStateOf(0f) }
  // Read at the time of the gesture, not of the composition that made the drag state.
  val currentOnDismiss by rememberUpdatedState(onDismiss)
  val currentExpanded by rememberUpdatedState(expanded)
  val currentOnExpandedChange by rememberUpdatedState(onExpandedChange)
  val drag = rememberDraggableState { delta ->
    dragged += delta
    // Only a folded card rises: a swipe up expands it, and an expanded one has nowhere to go.
    val canRise = currentOnExpandedChange != null && !currentExpanded
    val target = pullFor(dragged, canRise, maxRisePx)
    // Undispatched, so the card moves in this frame rather than the next: nothing else animates the
    // pull during a drag, so the snap never waits.
    scope.launch(start = CoroutineStart.UNDISPATCHED) { pull.snapTo(target) }
  }
  Column(
      modifier =
          modifier
              .fillMaxWidth()
              .offset { IntOffset(0, pull.value.roundToInt()) }
              .graphicsLayer { alpha = 1f - (pull.value / (dismissPx * 3)).coerceIn(0f, MAX_FADE) }
              .onTap(enabled = onExpandedChange != null && !expanded) {
                currentOnExpandedChange?.invoke(true)
              }
              .draggable(
                  state = drag,
                  orientation = Orientation.Vertical,
                  onDragStarted = {
                    // Caught while it springs back: the spring stops, and the drag goes on from
                    // where the card is rather than from its place.
                    pull.stop()
                    dragged = draggedFor(pull.value)
                  },
                  onDragStopped = { velocity ->
                    val change = currentOnExpandedChange
                    val outcome =
                        release(dragged, velocity, dismissPx, currentExpanded, change != null)
                    if (outcome == Release.DISMISS) {
                      // Left where it is: it slides away from there.
                      currentOnDismiss()
                    } else {
                      if (outcome != Release.SPRING_BACK) change?.invoke(outcome == Release.EXPAND)
                      // In the sheet's own scope, which outlives the gesture's.
                      scope.launch { pull.animateTo(0f, returnSpec(outcome)) }
                    }
                  },
              ),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    val handleLabels =
        HandleLabels(
            description =
                stringResource(
                    when {
                      onExpandedChange == null -> R.string.map_card_handle_close
                      expanded -> R.string.map_card_hide_details
                      else -> R.string.map_card_show_details
                    }
                ),
            state =
                stringResource(
                    if (expanded) R.string.map_card_expanded else R.string.map_card_folded
                ),
        )
    // A touch target around the drawn handle, which a screen reader closes the card from. Expanded,
    // a tap on it folds the card; folded, the card's own tap expands it.
    Box(
        modifier =
            Modifier.size(HANDLE_TARGET)
                .onTap(enabled = onExpandedChange != null && expanded) {
                  currentOnExpandedChange?.invoke(false)
                }
                .handleSemantics(
                    labels = handleLabels,
                    onDismiss = { currentOnDismiss() },
                    expanded = expanded,
                    onExpandedChange = onExpandedChange,
                )
                .testTag(handleTag),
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

/**
 * When [enabled], calls [action] on a tap: on the card, its handle included, to expand it; on the
 * handle, to fold it. Not clickable: on the card, that would merge its texts into one node for a
 * screen reader, which expands and folds it from the handle's semantics instead.
 */
private fun Modifier.onTap(enabled: Boolean, action: () -> Unit): Modifier =
    if (enabled) pointerInput(Unit) { detectTapGestures(onTap = { action() }) } else this

/**
 * What a screen reader says of the handle: what a tap on it does (close the card, or show or hide
 * its details), and whether the card is expanded.
 */
private class HandleLabels(val description: String, val state: String)

/**
 * What a screen reader finds on the handle: what a click on it does, the action to close the card,
 * and, when it can fold ([onExpandedChange]), whether it is [expanded] and the action that changes
 * it, which a click also does. Without it, a click closes the card.
 */
private fun Modifier.handleSemantics(
    labels: HandleLabels,
    onDismiss: () -> Unit,
    expanded: Boolean,
    onExpandedChange: ((Boolean) -> Unit)?,
): Modifier =
    semantics(mergeDescendants = true) {
      contentDescription = labels.description
      dismiss {
        onDismiss()
        true
      }
      if (onExpandedChange == null) {
        onClick {
          onDismiss()
          true
        }
      } else {
        stateDescription = labels.state
        onClick(label = labels.description) {
          onExpandedChange(!expanded)
          true
        }
        if (expanded) {
          collapse {
            onExpandedChange(false)
            true
          }
        } else {
          expand {
            onExpandedChange(true)
            true
          }
        }
      }
    }
