// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events

import android.graphics.Bitmap
import com.swent.shifter.model.event.EventCoverRepositoryException
import com.swent.shifter.model.event.FakeEventCoverRepository
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RepositoryEventCoverReaderTest {

  private val repository = FakeEventCoverRepository()

  private fun TestScope.reader() =
      RepositoryEventCoverReader(repository, StandardTestDispatcher(testScheduler))

  /** A JPEG [width] × [height], as the creation of an event stores them. */
  private fun jpeg(width: Int, height: Int): ByteArray {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    return ByteArrayOutputStream()
        .also { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        .toByteArray()
  }

  @Test
  fun read_decodesTheCoverOfTheEvent() = runTest {
    repository.covers["marathon"] = jpeg(400, 300)

    val cover = reader().read("marathon")

    assertEquals(400, cover?.width)
    assertEquals(300, cover?.height)
  }

  @Test
  fun read_aWideCover_isDecodedSmallerButStillAsWideAsACard() = runTest {
    repository.covers["wide"] = jpeg(1600, 900)
    repository.covers["wider"] = jpeg(3400, 1700)

    assertEquals(800, reader().read("wide")?.width)
    // 3400 / 4 = 850 is still wide enough, 3400 / 8 would not be.
    assertEquals(850, reader().read("wider")?.width)
  }

  @Test
  fun read_aTallCover_keepsItsSizeWithinThePixelBudget() = runTest {
    // As tall as the app stores them: 1.92 million pixels, under the budget.
    repository.covers["portrait"] = jpeg(1200, 1600)

    val cover = reader().read("portrait")

    assertEquals(1200, cover?.width)
    assertEquals(1600, cover?.height)
  }

  @Test
  fun read_aNarrowButVeryTallCover_isDecodedWithinThePixelBudget() = runTest {
    // Not wide enough to be sampled for its width, but 3.2 million pixels, over the budget.
    repository.covers["strip"] = jpeg(400, 8000)

    val cover = reader().read("strip")

    assertEquals(200, cover?.width)
    assertEquals(4000, cover?.height)
  }

  @Test fun read_withoutACover_isNull() = runTest { assertNull(reader().read("marathon")) }

  @Test
  fun read_aCoverThatDoesNotDecode_isNull() = runTest {
    repository.covers["marathon"] = "not a JPEG".toByteArray()

    assertNull(reader().read("marathon"))
  }

  @Test
  fun read_backendFailure_isThrown() = runTest {
    repository.failure = EventCoverRepositoryException.Unavailable()

    val failure = runCatching { reader().read("marathon") }.exceptionOrNull()

    assertTrue(failure is EventCoverRepositoryException.Unavailable)
  }
}
