// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.animation.core.SpringSpec
import kotlin.math.PI
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetMotionTest {

  @Test
  fun projection_carriesTheSheetTheWayItWasGoing() {
    assertEquals(0f, projection(0f), 0f)
    assertTrue(projection(1_000f) > 0f)
    assertEquals(-projection(1_000f), projection(-1_000f), 0.001f)
    // A faster flick goes further.
    assertTrue(projection(2_000f) > projection(1_000f))
  }

  @Test
  fun rubberBand_followsLessAndLessAndNeverPastItsDimension() {
    assertEquals(0f, rubberBand(0f, DIMENSION), 0f)
    val near = rubberBand(10f, DIMENSION)
    val far = rubberBand(1_000f, DIMENSION)
    assertTrue("follows at first", near > 0f && near < 10f)
    assertTrue("follows less the further it goes", far - rubberBand(990f, DIMENSION) < near)
    assertTrue("never past its dimension", rubberBand(100_000f, DIMENSION) < DIMENSION)
    assertEquals(-near, rubberBand(-10f, DIMENSION), 0.001f)
  }

  @Test
  fun rubberBandSlope_isTheRubberBandsRateOfChange() {
    assertEquals(0.55f, rubberBandSlope(0f, DIMENSION), 0.0001f)
    for (overshoot in listOf(-300f, -20f, 20f, 300f)) {
      val step = 0.5f
      val numeric =
          (rubberBand(overshoot + step, DIMENSION) - rubberBand(overshoot - step, DIMENSION)) /
              (2 * step)
      assertEquals(numeric, rubberBandSlope(overshoot, DIMENSION), 0.001f)
    }
    // The same on both sides, and smaller the further it is held.
    assertEquals(rubberBandSlope(300f, DIMENSION), rubberBandSlope(-300f, DIMENSION), 0f)
    assertTrue(rubberBandSlope(300f, DIMENSION) < rubberBandSlope(20f, DIMENSION))
  }

  @Test
  fun rubberBandOvershoot_undoesTheRubberBand() {
    for (overshoot in listOf(-300f, -20f, 0f, 20f, 300f)) {
      val shown = rubberBand(overshoot, DIMENSION)
      assertEquals(overshoot, rubberBandOvershoot(shown, DIMENSION), 0.01f)
    }
  }

  @Test
  fun settleSpring_hasNoBounceAndTheStiffnessOfItsResponse() {
    val spec = settleSpring(0.5f) as SpringSpec<Float>
    val angularFrequency = 2 * PI.toFloat() / 0.5f

    assertEquals(1f, spec.dampingRatio, 0f)
    assertEquals(angularFrequency * angularFrequency, spec.stiffness, 0.01f)
  }

  @Test
  fun poseFor_goingUp_growsTheDetailsWithTheFinger() {
    assertEquals(SheetPose(0f, 0.25f), poseFor(-50f, RANGE, canPull = true, DIMENSION))
    assertEquals(SheetPose(0f, 0f), poseFor(0f, RANGE, canPull = true, DIMENSION))
  }

  @Test
  fun poseFor_pastTheDetails_raisesTheCardHeldBack() {
    val pose = poseFor(-RANGE - 100f, RANGE, canPull = true, DIMENSION)

    assertEquals(1f, pose.fraction, 0f)
    assertEquals(rubberBand(-100f, DIMENSION), pose.pull, 0f)
  }

  @Test
  fun poseFor_onASheetThatDoesNotFold_raisesItHeldBack() {
    val pose = poseFor(-100f, range = 0f, canPull = true, DIMENSION)

    assertEquals(0f, pose.fraction, 0f)
    assertEquals(rubberBand(-100f, DIMENSION), pose.pull, 0f)
  }

  @Test
  fun poseFor_goingDown_pullsTheCardOrHoldsItBack() {
    assertEquals(SheetPose(80f, 0f), poseFor(80f, RANGE, canPull = true, DIMENSION))
    assertEquals(
        SheetPose(rubberBand(80f, DIMENSION), 0f),
        poseFor(80f, RANGE, canPull = false, DIMENSION),
    )
  }

  @Test
  fun positionOf_givesBackThePositionOfEachPose() {
    for (canPull in listOf(true, false)) {
      for (position in listOf(-RANGE - 100f, -50f, 0f, 80f)) {
        val pose = poseFor(position, RANGE, canPull, DIMENSION)
        assertEquals(
            "at $position, canPull $canPull",
            position,
            positionOf(pose, RANGE, canPull, DIMENSION),
            0.01f,
        )
      }
    }
  }

  @Test
  fun fraction_whenTheSettleOvershoots_staysWithinTheDetails() = runBlocking {
    val expansion = SheetExpansion(expanded = true)

    // A settle started fast towards folded goes once below 0, or past 1 towards expanded.
    expansion.animatable.snapTo(-0.25f)
    assertEquals(0f, expansion.fraction)
    expansion.animatable.snapTo(1.25f)
    assertEquals(1f, expansion.fraction)
    expansion.animatable.snapTo(0.4f)
    assertEquals(0.4f, expansion.fraction)
  }

  private companion object {
    const val DIMENSION = 240f
    const val RANGE = 200f
  }
}
