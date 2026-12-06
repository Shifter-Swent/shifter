// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * Where the scrollbar's thumb sits for a viewport of 300 px, and what the modifier draws, read from
 * the pixels of a 100dp box on a white background.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VerticalScrollbarTest {
  @get:Rule val compose = createComposeRule()

  private val viewport = 300f
  private val minHeight = 24f

  private fun thumb(value: Int, max: Int) = scrollbarThumb(viewport, value, max, minHeight)

  @Test
  fun everythingFits_drawsNoThumb() {
    assertNull(thumb(value = 0, max = 0))
  }

  @Test
  fun emptyViewport_drawsNoThumb() {
    assertNull(scrollbarThumb(0f, scrollValue = 0, maxScroll = 100, minHeight = minHeight))
  }

  @Test
  fun thumb_isAsMuchOfTheTrackAsTheViewportIsOfTheContent() {
    // 300 px shown out of 600: half the track.
    assertEquals(ScrollbarThumb(top = 0f, height = 150f), thumb(value = 0, max = 300))
  }

  @Test
  fun thumb_followsTheScrollFromTopToBottom() {
    assertEquals(75f, thumb(value = 150, max = 300)!!.top)
    assertEquals(150f, thumb(value = 300, max = 300)!!.top)
  }

  @Test
  fun longContent_keepsTheThumbBigEnoughToSee() {
    // 300 px out of 30 300 would be a 3 px thumb.
    val atEnd = thumb(value = 30_000, max = 30_000)!!
    assertEquals(minHeight, atEnd.height)
    assertEquals(viewport - minHeight, atEnd.top)
  }

  @Test
  fun scrollPastTheEnd_keepsTheThumbInTheTrack() {
    assertEquals(150f, thumb(value = 400, max = 300)!!.top)
    assertEquals(0f, thumb(value = -10, max = 300)!!.top)
  }

  @Test
  fun viewportShorterThanTheMinimum_fillsItWithTheThumb() {
    assertEquals(
        ScrollbarThumb(top = 0f, height = 10f),
        scrollbarThumb(10f, scrollValue = 50, maxScroll = 100, minHeight = minHeight),
    )
  }

  /**
   * A 100dp box scrolling [content] high, with the bar drawn in [THUMB] and [inset] left out at the
   * top and at the bottom; [scroll] starts where it is asked to, at most at the end.
   */
  private fun draw(
      content: Dp,
      scroll: ScrollState = ScrollState(0),
      inset: Dp = 0.dp,
      direction: LayoutDirection = LayoutDirection.Ltr,
  ): PixelMap {
    compose.setContent {
      CompositionLocalProvider(LocalLayoutDirection provides direction) {
        Box(
            Modifier.size(BOX)
                .background(Color.White)
                .verticalScrollbar(scroll, THUMB, verticalInset = inset)
                .testTag(HOST)
        ) {
          Box(Modifier.verticalScroll(scroll)) { Spacer(Modifier.height(content)) }
        }
      }
    }
    return compose.onNodeWithTag(HOST).captureToImage().toPixelMap()
  }

  /** The pixel [x] from the left and [y] from the top of the box, in dp. */
  private fun PixelMap.at(x: Dp, y: Dp): Color {
    val density = compose.density.density
    return this[(x.value * density).toInt(), (y.value * density).toInt()]
  }

  @Test
  fun contentThatFits_drawsNoBar() {
    val pixels = draw(content = 50.dp)

    assertEquals(Color.White, pixels.at(END_COLUMN, 25.dp))
  }

  @Test
  fun atTheTop_drawsTheThumbAlongTheEndEdge() {
    // 100dp shown out of 200: a 50dp thumb from the top.
    val pixels = draw(content = 200.dp)

    assertEquals(THUMB, pixels.at(END_COLUMN, 25.dp))
    assertEquals(Color.White, pixels.at(END_COLUMN, 75.dp))
    assertEquals(Color.White, pixels.at(START_COLUMN, 25.dp))
  }

  @Test
  fun atTheEnd_drawsTheThumbAtTheBottom() {
    val pixels = draw(content = 200.dp, scroll = ScrollState(Int.MAX_VALUE))

    assertEquals(Color.White, pixels.at(END_COLUMN, 25.dp))
    assertEquals(THUMB, pixels.at(END_COLUMN, 75.dp))
  }

  @Test
  fun rightToLeft_drawsTheThumbOnTheLeft() {
    val pixels = draw(content = 200.dp, direction = LayoutDirection.Rtl)

    assertEquals(THUMB, pixels.at(START_COLUMN, 25.dp))
    assertEquals(Color.White, pixels.at(END_COLUMN, 25.dp))
  }

  @Test
  fun inset_leavesTheTopOfTheBoxOut() {
    val pixels = draw(content = 200.dp, inset = 10.dp)

    assertEquals(Color.White, pixels.at(END_COLUMN, 5.dp))
    assertEquals(THUMB, pixels.at(END_COLUMN, 20.dp))
  }

  private companion object {
    const val HOST = "scrollbarHost"
    val BOX = 100.dp
    val THUMB = Color.Red

    /** The middle of the 4dp bar drawn 2dp from the right edge, and its mirror on the left. */
    val END_COLUMN = 96.dp
    val START_COLUMN = 4.dp
  }
}
