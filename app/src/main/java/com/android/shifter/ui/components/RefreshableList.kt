// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.swent.shifter.R

/** How far the pull reloads on release, and so how far the bubble and the list travel. */
private val PULL_DISTANCE = PullToRefreshDefaults.PositionalThreshold
/** The share of it the list comes down by, so it stays a little behind the finger. */
private const val CONTENT_FOLLOW = 0.6f
private val BUBBLE_SIZE = 40.dp
private val RING_SIZE = 22.dp
private val RING_STROKE = 2.5.dp
/** The scale the bubble grows in from, and what it adds again once past [PULL_DISTANCE]. */
private const val BUBBLE_SCALE_IN = 0.6f
private const val BUBBLE_GROWTH = 0.1f
/** The turn the bubble makes over the pull, in degrees, and the share of it that fades it in. */
private const val BUBBLE_TURN = 45f
private const val BUBBLE_FADE_IN = 0.4f

/**
 * A list the user reloads by pulling it down, with a floating bubble over the top of [content],
 * which follows the pull. The pull needs a scrollable [content], such as a `LazyColumn`, even when
 * it holds only a message.
 *
 * The bubble's ring spins only for a reload the user asked for, and only over [content] worth
 * keeping: an automatic reload, e.g. on coming back to the screen, stays silent. A screen loading
 * with nothing yet shows no bubble at all, its own spinner saying so alone; a list that has loaded
 * and is simply empty still answers a pull. A pull while a load runs waits for it rather than
 * starting it again, so a slow first load is never restarted.
 *
 * Screen readers cannot pull: the items of [content] mark a focusable node of theirs with
 * [refreshAction], which offers them a "Refresh" action instead.
 *
 * @param isLoading whether the screen is loading, by a pull or otherwise.
 * @param hasContent whether [content] shows something to keep while it reloads.
 * @param onRefresh reloads, e.g. the ViewModel's `refresh`.
 */
@Composable
fun RefreshableList(
    isLoading: Boolean,
    hasContent: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
  var pulled by remember { mutableStateOf(false) }
  // Over once the load ends. Not keyed on the pull: the screen may see the load it starts a frame
  // later, and the spinner must not be dropped meanwhile.
  LaunchedEffect(isLoading) { if (!isLoading) pulled = false }
  val loading by rememberUpdatedState(isLoading)
  val keeping by rememberUpdatedState(hasContent)
  val latestOnRefresh by rememberUpdatedState(onRefresh)
  val refresh = remember {
    {
      // A pull that neither starts a load nor has anything to keep marks nothing, so it leaves a
      // first load as still and silent as it found it.
      if (!loading || keeping) pulled = true
      if (!loading) latestOnRefresh()
    }
  }
  // Not saved across a rebuild: `pulled` is not either, so a restored pull would leave the bubble
  // over a reload the screen no longer knows about.
  val state = remember { PullToRefreshState() }
  val haptics by rememberUpdatedState(LocalHapticFeedback.current)
  // A first load with nothing to keep leaves the saying of it to the screen's own spinner: no
  // bubble, no stretch of the list and no tick, since letting go would reload nothing. A reload
  // the user did ask for is not one of those: its pull eases back rather than snapping home.
  val quiet by rememberUpdatedState(isLoading && !hasContent && !pulled)
  // One tick each time the pull crosses the point of reloading, either way, and none while it stays
  // on one side. Past it strictly, as the reload itself is; and nothing at all while an animation
  // moves the bubble, so only two readings in a row that the finger made can count as a crossing.
  LaunchedEffect(state) {
    var wasPast: Boolean? = null
    snapshotFlow { if (quiet || state.isAnimating) null else state.distanceFraction > 1f }
        .collect { past ->
          if (past != null && wasPast != null && past != wasPast) {
            haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
          }
          wasPast = past
        }
  }
  val spinning = pulled && isLoading && hasContent
  PullToRefreshBox(
      isRefreshing = spinning,
      onRefresh = refresh,
      // Clips what the pull pushes past the edges: the bubble above, the end of the list below.
      modifier = modifier.clipToBounds(),
      state = state,
      indicator = { if (!quiet) PullBubble(state, spinning) },
  ) {
    Box(
        Modifier.fillMaxSize().graphicsLayer {
          translationY =
              if (quiet) 0f else state.distanceFraction * PULL_DISTANCE.toPx() * CONTENT_FOLLOW
        }
    ) {
      CompositionLocalProvider(LocalRefreshAction provides refresh) { content() }
    }
  }
}

/**
 * The floating bubble of a pulled list, in the surface, border and shadow of the navigation bar. It
 * comes down with the pull, fading, growing and turning in, its ring filling up to the point where
 * letting go reloads; past that it grows a little more. While [isRefreshing] the ring spins
 * instead.
 */
@Composable
private fun BoxScope.PullBubble(state: PullToRefreshState, isRefreshing: Boolean) {
  val pulling by remember(state) { derivedStateOf { state.distanceFraction > 0f } }
  if (!pulling && !isRefreshing) return
  val colors = MaterialTheme.colorScheme
  Surface(
      modifier =
          Modifier.align(Alignment.TopCenter).size(BUBBLE_SIZE).graphicsLayer {
            val pull = state.distanceFraction
            val shown = pull.coerceAtMost(1f)
            translationY = pull * PULL_DISTANCE.toPx() * CONTENT_FOLLOW - size.height
            scaleX =
                BUBBLE_SCALE_IN +
                    (1f - BUBBLE_SCALE_IN) * shown +
                    BUBBLE_GROWTH * (pull - 1f).coerceIn(0f, 1f)
            scaleY = scaleX
            alpha = (shown / BUBBLE_FADE_IN).coerceAtMost(1f)
            rotationZ = shown * BUBBLE_TURN
          },
      shape = CircleShape,
      color = colors.surfaceContainer,
      border = BorderStroke(0.5.dp, colors.outline),
      shadowElevation = 6.dp,
  ) {
    // Surface hands its own size down to its content, which the ring is not meant to fill.
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      if (isRefreshing) {
        CircularProgressIndicator(
            modifier = Modifier.size(RING_SIZE),
            color = colors.primary,
            strokeWidth = RING_STROKE,
        )
      } else {
        CircularProgressIndicator(
            progress = { state.distanceFraction },
            modifier = Modifier.size(RING_SIZE),
            color = colors.primary,
            strokeWidth = RING_STROKE,
            trackColor = colors.outlineVariant,
            // Material's default gap is meant for a larger ring; the round caps already space it.
            gapSize = 0.dp,
        )
      }
    }
  }
}

/** The reload of the [RefreshableList] around, for [refreshAction]; null outside of one. */
private val LocalRefreshAction = compositionLocalOf<(() -> Unit)?> { null }

/**
 * Offers screen readers the "Refresh" action of the [RefreshableList] around, which they cannot
 * pull. Put it on a node they focus, such as the title of each item: an action on a node they do
 * not focus is never offered. Does nothing outside of a [RefreshableList].
 */
fun Modifier.refreshAction(): Modifier = composed {
  val refresh = LocalRefreshAction.current ?: return@composed Modifier
  val label = stringResource(R.string.refresh)
  semantics {
    customActions =
        listOf(
            CustomAccessibilityAction(label) {
              refresh()
              true
            }
        )
  }
}
