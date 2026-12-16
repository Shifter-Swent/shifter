// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * How fast a flick's momentum fades when the release projects where the sheet is going, per
 * millisecond: as a scroll decelerates, a little faster than Apple's normal rate (0.998), so a
 * gentle release does not carry the sheet too far.
 */
private const val DECELERATION_RATE = 0.995f

/** How strongly a drag past a bound is held back: Apple's rubber band constant. */
private const val RUBBER_BAND = 0.55f

/**
 * How far past the sheet's position a flick at [velocity] pixels per second would carry it, if its
 * momentum faded as a scroll's does. The release settles where the gesture was going, not only
 * where the finger let go, so a short flick still throws the sheet.
 */
internal fun projection(velocity: Float): Float =
    velocity / 1000f * DECELERATION_RATE / (1f - DECELERATION_RATE)

/**
 * How far the sheet follows a drag of [overshoot] pixels past a bound, out of a [dimension]: almost
 * one to one at first, less and less after, never more than [dimension]. A hard stop would read as
 * frozen; this reads as "nothing more there".
 */
internal fun rubberBand(overshoot: Float, dimension: Float): Float =
    overshoot * dimension * RUBBER_BAND / (dimension + RUBBER_BAND * abs(overshoot))

/**
 * How fast [rubberBand] moves the sheet for each pixel of the finger at [overshoot]: [RUBBER_BAND]
 * at the bound, less and less after. The finger's speed times this is the sheet's.
 */
internal fun rubberBandSlope(overshoot: Float, dimension: Float): Float {
  val denominator = dimension + RUBBER_BAND * abs(overshoot)
  return dimension * dimension * RUBBER_BAND / (denominator * denominator)
}

/** The overshoot [rubberBand] draws at [shown] pixels, so a sheet caught there resumes from it. */
internal fun rubberBandOvershoot(shown: Float, dimension: Float): Float {
  val held = shown.coerceIn(-dimension * 0.99f, dimension * 0.99f)
  return held * dimension / (RUBBER_BAND * (dimension - abs(held)))
}

/**
 * A spring with no bounce, described as Apple does by its [response]: about how many seconds it
 * takes to reach its target. A settle after a drag inherits the finger's speed through its initial
 * velocity, so the hand-off from the finger shows no seam.
 */
internal fun settleSpring(response: Float): AnimationSpec<Float> {
  val angularFrequency = 2 * PI.toFloat() / response
  return spring(dampingRatio = 1f, stiffness = angularFrequency * angularFrequency)
}

/**
 * Where the sheet is drawn for a drag at [position] pixels (down positive, 0 at the folded card):
 * [pull], how far below its place it is (above it when negative), and [fraction], how much of its
 * details show, from 0 to 1.
 */
internal data class SheetPose(val pull: Float, val fraction: Float)

/**
 * The [SheetPose] of a drag at [position]. A foldable sheet ([range] > 0) grows with the finger
 * going up, the height of its details over [range] pixels, then rubber-bands past them; one that
 * does not fold rubber-bands at once. Going down, a sheet that [canPull] follows the finger to be
 * closed; one that cannot, since the drag began on an expanded card, rubber-bands below its place.
 *
 * @param dimension how far a rubber band ever draws the sheet.
 */
internal fun poseFor(
    position: Float,
    range: Float,
    canPull: Boolean,
    dimension: Float,
): SheetPose {
  val top = -range
  return when {
    position < top -> SheetPose(rubberBand(position - top, dimension), if (range > 0f) 1f else 0f)
    position < 0f -> SheetPose(0f, -position / range)
    canPull -> SheetPose(position, 0f)
    else -> SheetPose(rubberBand(position, dimension), 0f)
  }
}

/** The drag position [poseFor] draws as [pose], so a sheet caught mid-motion resumes from there. */
internal fun positionOf(pose: SheetPose, range: Float, canPull: Boolean, dimension: Float): Float =
    when {
      pose.pull < 0f -> -range + rubberBandOvershoot(pose.pull, dimension)
      pose.fraction > 0f -> -pose.fraction * range
      canPull -> pose.pull
      else -> rubberBandOvershoot(pose.pull, dimension)
    }

/**
 * How far a foldable sheet is expanded, from 0 (folded) to 1 (expanded), following the finger
 * during a swipe (#1130): its details are revealed as far ([revealedBy]), and report their full
 * height, so a swipe of that height expands it fully.
 */
@Stable
internal class SheetExpansion(expanded: Boolean) {
  val animatable = Animatable(if (expanded) 1f else 0f)

  /**
   * The full height of the details, in pixels, as last laid out on the card shown; 0 until then.
   * Read by the gesture only, so not a state: writing it during the layout invalidates nothing.
   */
  var detailsHeight = 0f

  /**
   * How much of the details shows, from 0 to 1. A state, read in the layout and draw phases.
   *
   * Kept within 0 and 1 (#1219): a settle started at the finger's speed may overshoot its target
   * once, though its spring has no bounce, and below 0 the details would be laid out at a negative
   * height, which crashes the layout.
   */
  val fraction: Float
    get() = animatable.value.coerceIn(0f, 1f)
}

/**
 * Shows the content as far as [expansion] is expanded: laid out at its full height, then given and
 * clipped to that fraction of it, and faded in with it. Read in the layout and draw phases, so the
 * content follows the finger at each frame without being composed again. When [measures], its full
 * height is reported to [expansion]; only the card shown does, not a neighbour peeking at the edge.
 */
internal fun Modifier.revealedBy(expansion: SheetExpansion, measures: Boolean): Modifier =
    clipToBounds()
        .layout { measurable, constraints ->
          val placeable =
              measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
          if (measures) expansion.detailsHeight = placeable.height.toFloat()
          val height = (placeable.height * expansion.fraction).roundToInt()
          layout(placeable.width, height) { placeable.place(0, 0) }
        }
        .graphicsLayer { alpha = expansion.fraction }
