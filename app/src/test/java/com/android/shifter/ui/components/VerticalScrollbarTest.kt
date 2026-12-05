// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where the scrollbar's thumb sits for a viewport of 300 px. */
class VerticalScrollbarTest {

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
}
