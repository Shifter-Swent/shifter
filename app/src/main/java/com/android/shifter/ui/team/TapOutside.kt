// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.team

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.withTimeoutOrNull

/**
 * An area, e.g. the team being edited, and what a tap around it does: [onTapOutside] runs it for a
 * tap in the container marked with [Modifier.onTapOutside] that misses the area marked with
 * [Modifier.tapOutsideArea], and only while that area is laid out.
 */
internal class TapOutsideArea {
  internal var container: LayoutCoordinates? = null
  internal var area: LayoutCoordinates? = null

  /** What a tap around the area does, set by whoever shows it. */
  var onTapOutside: () -> Unit = {}

  /** Runs [onTapOutside] when [position], in the container, misses the area laid out. */
  internal fun tapAt(position: Offset) {
    val container = container?.takeIf { it.isAttached } ?: return
    val area = area?.takeIf { it.isAttached } ?: return
    if (!container.localBoundingBoxOf(area).contains(position)) onTapOutside()
  }
}

/** Marks this node as the [area] whose surroundings [onTapOutside] watches. */
internal fun Modifier.tapOutsideArea(area: TapOutsideArea): Modifier = onGloballyPositioned {
  area.area = it
}

/**
 * Hands each tap in this node to [area], which acts on those around it. A tap is a press released
 * within the touch slop, before a long press: a scroll is not one, nor a long press, which selects
 * text.
 *
 * Taps are watched before the nodes under them handle them, and not consumed: the button or field
 * tapped still reacts, after the area's action. Taps in another window, such as a menu or the
 * keyboard, never reach this node.
 */
internal fun Modifier.onTapOutside(area: TapOutsideArea): Modifier = onGloballyPositioned {
  area.container = it
}
    .pointerInput(area) {
      awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val released =
            withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
              awaitRelease(down.id, down.position)
            }
        if (released == true) area.tapAt(down.position)
      }
    }

/**
 * Waits for the pointer [id] to be released: true, or false once it moves beyond the touch slop
 * from [start] or is gone.
 */
private suspend fun AwaitPointerEventScope.awaitRelease(
    id: PointerId,
    start: Offset,
): Boolean {
  while (true) {
    val change =
        awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == id }
            ?: return false
    if ((change.position - start).getDistance() > viewConfiguration.touchSlop) return false
    if (!change.pressed) return true
  }
}
