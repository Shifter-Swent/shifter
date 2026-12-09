// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private val SCROLLBAR_WIDTH = 4.dp
private val SCROLLBAR_MIN_HEIGHT = 24.dp
private val SCROLLBAR_END_PADDING = 2.dp

/**
 * Where the thumb of a vertical scrollbar sits, in pixels from the top of the viewport.
 *
 * @property top the offset of the thumb's top edge.
 * @property height the thumb's height.
 */
private data class ScrollbarThumb(val top: Float, val height: Float)

/**
 * The thumb of a viewport [viewportHeight] high scrolled to [scrollValue] out of [maxScroll], or
 * null when everything fits and there is nothing to scroll. The thumb is as much of the track as
 * the viewport is of the content, never under [minHeight] unless the viewport itself is shorter,
 * and moves from the top to the bottom of the track as the content scrolls. [scrollValue] is taken
 * in `0..maxScroll`, which [ScrollState] guarantees.
 */
private fun scrollbarThumb(
    viewportHeight: Float,
    scrollValue: Int,
    maxScroll: Int,
    minHeight: Float,
): ScrollbarThumb? {
  if (maxScroll <= 0 || viewportHeight <= 0f) return null
  val contentHeight = viewportHeight + maxScroll
  val height =
      (viewportHeight * viewportHeight / contentHeight)
          .coerceAtLeast(minHeight)
          .coerceAtMost(viewportHeight)
  val progress = scrollValue.toFloat() / maxScroll
  return ScrollbarThumb(top = progress * (viewportHeight - height), height = height)
}

/**
 * Draws a thin scrollbar along the end edge while [state] has something to scroll, so that a list
 * cut by the screen says there is more below. To be placed on the node that scrolls with [state],
 * or on one around it: [verticalInset] is then the padding between the two, at the top and at the
 * bottom, which the track leaves out so that it spans the scrolling viewport only.
 */
fun Modifier.verticalScrollbar(state: ScrollState, color: Color, verticalInset: Dp): Modifier =
    drawWithContent {
      drawContent()
      val inset = verticalInset.toPx()
      val thumb =
          scrollbarThumb(
              size.height - 2 * inset,
              state.value,
              state.maxValue,
              SCROLLBAR_MIN_HEIGHT.toPx(),
          ) ?: return@drawWithContent
      val width = SCROLLBAR_WIDTH.toPx()
      val gap = SCROLLBAR_END_PADDING.toPx()
      val left = if (layoutDirection == LayoutDirection.Rtl) gap else size.width - width - gap
      drawRoundRect(
          color = color,
          topLeft = Offset(left, inset + thumb.top),
          size = Size(width, thumb.height),
          cornerRadius = CornerRadius(width / 2),
      )
    }
