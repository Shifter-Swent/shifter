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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import kotlin.math.roundToInt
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
 * A card rising over the map, under a handle: pulled down past [DISMISS_DISTANCE], or flung down,
 * it closes ([onDismiss]); let go before, it springs back. It fades a little as it is pulled. A
 * screen reader closes it from the handle, which carries the dismiss action, as Material's bottom
 * sheets do. Shared by the cards of the map, the mission's and the person's (#886).
 *
 * @param handleTag the test tag of the handle, the card's own.
 */
@Composable
internal fun SwipeDownSheet(
    onDismiss: () -> Unit,
    handleTag: String,
    modifier: Modifier = Modifier,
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
