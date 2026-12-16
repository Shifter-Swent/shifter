// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** The handle's touch target around its drawn bar, one node for a screen reader. */
private val HANDLE_TARGET = 48.dp

/** How far the sheet is pulled down before letting go closes it. */
private val DISMISS_DISTANCE = 96.dp

/** How much of the sheet's opacity a pull fades at most, so it never vanishes under the finger. */
private const val MAX_FADE = 0.6f

/** How far a rubber band ever draws the sheet past a bound: up from expanded, or down. */
private val RUBBER_DIMENSION = 120.dp

/** About how long, in seconds, the details take to settle open or folded after a release. */
private const val SETTLE_RESPONSE = 0.35f

/** About how long, in seconds, the sheet takes to spring back to its place. */
private const val SPRING_BACK_RESPONSE = 0.3f

/** What letting the sheet go does, from where its drag was going. */
private enum class Release {
  DISMISS,
  FOLD,
  EXPAND,
}

/**
 * The drag of a [SwipeDownSheet] (#1130): the finger's [position], down positive from the folded
 * card, drawn at each delta through [poseFor] on the sheet's [pull] and [expansion], so the card
 * follows the finger one to one, its details growing or shrinking with it. On release, it settles
 * where the gesture was going ([projection]), carrying the finger's speed into its springs.
 *
 * @param pull how far the card is drawn below its place, above it when negative.
 * @param scope the sheet's own scope, which outlives the gesture's, for the springs.
 * @param fallbackRange how far a swipe expands a sheet whose details report no height.
 * @param rubberDimension how far a rubber band ever draws the sheet.
 */
private class SheetDrag(
    private val pull: Animatable<Float, AnimationVector1D>,
    private val expansion: SheetExpansion,
    private val scope: CoroutineScope,
    private val fallbackRange: Float,
    private val rubberDimension: Float,
) {
  private var position = 0f
  private var foldable = false
  private var canPull = true

  /** How far the finger goes up to expand the card fully: its details' height. */
  private fun range(): Float =
      when {
        !foldable -> 0f
        expansion.detailsHeight > 0f -> expansion.detailsHeight
        else -> fallbackRange
      }

  /**
   * Begins a drag on a sheet that is [foldable] and [expanded] or not. Caught mid-motion, the sheet
   * stops where it is drawn and the drag goes on from there. Begun expanded, the drag cannot pull
   * the card down to close it: only a second swipe does.
   */
  suspend fun start(foldable: Boolean, expanded: Boolean) {
    this.foldable = foldable
    canPull = !(foldable && expanded)
    pull.stop()
    expansion.animatable.stop()
    position =
        positionOf(SheetPose(pull.value, expansion.fraction), range(), canPull, rubberDimension)
  }

  /** Moves the sheet by [delta] pixels, in the frame of the finger's event rather than the next. */
  fun drag(delta: Float) {
    position += delta
    val pose = poseFor(position, range(), canPull, rubberDimension)
    scope.launch(start = CoroutineStart.UNDISPATCHED) { pull.snapTo(pose.pull) }
    scope.launch(start = CoroutineStart.UNDISPATCHED) { expansion.animatable.snapTo(pose.fraction) }
  }

  /**
   * Lets the sheet go at [velocity] pixels per second (down positive), and says what it does: it
   * closes when it was pulled and the gesture was going past [dismissDistance]; otherwise it folds
   * or expands, whichever is nearer where the gesture was going, and its springs start there.
   */
  fun release(velocity: Float, dismissDistance: Float): Release {
    val projected = position + projection(velocity)
    val range = range()
    if (canPull && pull.value > 0f && projected > dismissDistance) return Release.DISMISS
    val expand = foldable && projected < -range / 2
    settle(target = if (expand) 1f else 0f, velocity = velocity, range = range)
    return if (expand) Release.EXPAND else Release.FOLD
  }

  /**
   * Springs the details to [target] and the card back to its place, each starting at the speed the
   * finger's [velocity] gave it, so the hand-off shows no seam.
   */
  private fun settle(target: Float, velocity: Float, range: Float) {
    val fraction = expansion.fraction
    val growing = range > 0f && fraction > 0f && fraction < 1f
    val fractionVelocity = if (growing) -velocity / range else 0f
    // Undispatched, so its target is set before the screen hears of the new state.
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
      expansion.animatable.animateTo(target, settleSpring(SETTLE_RESPONSE), fractionVelocity)
    }
    val pullVelocity = pullVelocity(velocity)
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
      pull.animateTo(0f, settleSpring(SPRING_BACK_RESPONSE), pullVelocity)
    }
  }

  /**
   * How fast the card moves at the finger's [velocity]: as fast when the finger pulls it, slower
   * when a rubber band holds it back, by the band's slope where it is, so the spring does not throw
   * it past where the band held it; still when it is in its place.
   */
  private fun pullVelocity(velocity: Float): Float {
    val shown = pull.value
    return when {
      shown == 0f -> 0f
      canPull && shown > 0f -> velocity
      else ->
          velocity * rubberBandSlope(rubberBandOvershoot(shown, rubberDimension), rubberDimension)
    }
  }
}

/**
 * A card rising over the map, under a handle: pulled down past [DISMISS_DISTANCE], or flung down,
 * it closes ([onDismiss]); let go before, it springs back. It fades a little as it is pulled. A
 * screen reader closes it from the handle, which carries the dismiss action, as Material's bottom
 * sheets do. Shared by the cards of the map.
 *
 * With [onExpandedChange], the card also folds (#880): folded, a tap on it or on its handle, or a
 * swipe up, expands it; expanded, a tap on the handle or a swipe down folds it, and only a second
 * swipe closes it. During a swipe, the details given the [SheetExpansion] ([revealedBy]) grow and
 * shrink with the finger, and settle where the gesture was going (#1130). The handle then says what
 * a tap on it does and whether the card is [expanded], and gives a screen reader the action to
 * expand or collapse it, besides dismiss; a click on it does the same. Without it, the card never
 * expands, and a click on the handle closes it.
 *
 * @param handleTag the test tag of the handle, the card's own.
 * @param expanded whether the card shows its details, kept by the caller; read only with
 *   [onExpandedChange].
 * @param onExpandedChange asked to expand (true) or fold (false) the card; null for a card that
 *   never expands.
 * @param content the card, given how far it is expanded, for the details it reveals.
 */
@Composable
internal fun SwipeDownSheet(
    onDismiss: () -> Unit,
    handleTag: String,
    modifier: Modifier = Modifier,
    expanded: Boolean = false,
    onExpandedChange: ((Boolean) -> Unit)? = null,
    content: @Composable ColumnScope.(SheetExpansion) -> Unit,
) {
  val density = LocalDensity.current
  val dismissPx = with(density) { DISMISS_DISTANCE.toPx() }
  val rubberPx = with(density) { RUBBER_DIMENSION.toPx() }
  val pull = remember { Animatable(0f) }
  val expansion = remember { SheetExpansion(expanded) }
  val scope = rememberCoroutineScope()
  val drag =
      remember(dismissPx, rubberPx) { SheetDrag(pull, expansion, scope, dismissPx, rubberPx) }
  // Read at the time of the gesture, not of the composition that made the drag state.
  val currentOnDismiss by rememberUpdatedState(onDismiss)
  val currentExpanded by rememberUpdatedState(expanded)
  val currentOnExpandedChange by rememberUpdatedState(onExpandedChange)
  // Expanded or folded by a tap or a screen reader, the details settle there too. After a swipe,
  // they are already on their way.
  LaunchedEffect(expanded) {
    val target = if (expanded) 1f else 0f
    if (expansion.animatable.targetValue != target) {
      expansion.animatable.animateTo(target, settleSpring(SETTLE_RESPONSE))
    }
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
                  state = rememberDraggableState { delta -> drag.drag(delta) },
                  orientation = Orientation.Vertical,
                  onDragStarted = { drag.start(currentOnExpandedChange != null, currentExpanded) },
                  onDragStopped = { velocity ->
                    val change = currentOnExpandedChange
                    when (val outcome = drag.release(velocity, dismissPx)) {
                      // Left where it is: it slides away from there.
                      Release.DISMISS -> currentOnDismiss()
                      else -> {
                        val expand = outcome == Release.EXPAND
                        if (change != null && expand != currentExpanded) change(expand)
                      }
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
    content(expansion)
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
