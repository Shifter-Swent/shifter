// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner

/**
 * The swipe out of an event (#916): the drag to the right that the pager of its tabs leaves, as it
 * has no page on the left of the first, is given to the NavHost as Back's gesture would be, so the
 * event follows the finger with the screen under it showing. Let go past half the width, or flung,
 * it leaves the event; otherwise the event springs back. A drag back to the left while it is moved
 * brings it back before the pager turns a page. A swipe whose pager leaves the screen midway is
 * cancelled, so the event does not stay half moved.
 *
 * @param canStart whether the swipe may start: the pager has settled on its first page, and keeps
 *   all the tabs. Read at each drag, so it may change meanwhile.
 */
@Composable
fun rememberSwipeOutOfEvent(canStart: () -> Boolean): SwipeOutOfEvent {
  val input = remember { DirectNavigationEventInput() }
  val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
  val flingVelocity = with(LocalDensity.current) { FLING_VELOCITY.toPx() }
  val latestCanStart by rememberUpdatedState(canStart)
  val swipe =
      remember(input, flingVelocity) { SwipeOutOfEvent(input, flingVelocity) { latestCanStart() } }
  DisposableEffect(dispatcher, swipe) {
    dispatcher?.addInput(input)
    onDispose {
      swipe.cancel()
      dispatcher?.removeInput(input)
    }
  }
  return swipe
}

/**
 * Turns the horizontal drags left by the pager of an event into Back's events, sent through
 * [input]; [width] is set to the pager's, in pixels, as the share of it dragged is the progress.
 * See [rememberSwipeOutOfEvent].
 */
class SwipeOutOfEvent(
    private val input: DirectNavigationEventInput,
    private val flingVelocity: Float,
    private val canStart: () -> Boolean,
) : NestedScrollConnection {

  /** The width of the pager, in pixels. */
  var width = 0f

  /** How far the event is dragged to the right, in pixels; 0 while it is not. */
  private var dragged = 0f

  override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
    if (dragged == 0f || available.x >= 0f || source != NestedScrollSource.UserInput) {
      return Offset.Zero
    }
    val consumed = maxOf(available.x, -dragged)
    moveBy(consumed)
    return Offset(consumed, 0f)
  }

  override fun onPostScroll(
      consumed: Offset,
      available: Offset,
      source: NestedScrollSource,
  ): Offset {
    // Not before the pager is measured, as nothing would then move nor end the gesture started.
    val starts = dragged == 0f && width > 0f && canStart()
    if (available.x <= 0f || source != NestedScrollSource.UserInput || !(starts || dragged > 0f)) {
      return Offset.Zero
    }
    moveBy(available.x)
    return Offset(available.x, 0f)
  }

  override suspend fun onPreFling(available: Velocity): Velocity {
    if (dragged == 0f) return Velocity.Zero
    if (dragged > width / 2 || available.x > flingVelocity) input.backCompleted()
    else input.backCancelled()
    dragged = 0f
    // Taken whole, so the pager does not turn a page with what is left of it.
    return available
  }

  /**
   * Cancels the swipe under way, if any, so the event springs back and the next one starts anew.
   */
  fun cancel() {
    if (dragged == 0f) return
    dragged = 0f
    input.backCancelled()
  }

  /** Moves the event by [delta] pixels, starting Back's gesture, or cancelling it at the start. */
  private fun moveBy(delta: Float) {
    val wasDragged = dragged > 0f
    dragged = (dragged + delta).coerceIn(0f, width)
    when {
      !wasDragged -> input.backStarted(event())
      dragged == 0f -> input.backCancelled()
      else -> input.backProgressed(event())
    }
  }

  private fun event() =
      NavigationEvent(
          swipeEdge = NavigationEvent.EDGE_LEFT,
          progress = if (width > 0f) dragged / width else 0f,
      )
}

/** The speed past which a drag let go leaves the event, however far it went. */
private val FLING_VELOCITY = 1000.dp
