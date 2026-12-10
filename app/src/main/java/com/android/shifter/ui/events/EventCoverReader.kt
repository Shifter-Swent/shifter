// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.swent.shifter.model.event.EventCoverRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads the cover photo of an event, ready to be drawn on its card. ViewModels depend on this,
 * never on a backend or on Android's decoder, so their tests can give fakes.
 */
fun interface EventCoverReader {
  /**
   * The cover photo of the event [eventId], or null when it has none or its photo does not decode.
   * Throws when the backend fails.
   */
  suspend fun read(eventId: String): ImageBitmap?
}

/**
 * [EventCoverReader] reading the JPEG from [repository], then decoding it on [decodeDispatcher],
 * off the main thread.
 *
 * Offline, [EventCoverRepository.getCover] falls back to Firestore's cache, so a cover already seen
 * still shows. The photo is decoded at most twice as large as [CARD_COVER_WIDTH_PX]: a cover is up
 * to 1600 px wide, which would take several MB of memory per card for a 130 dp tall cover.
 */
class RepositoryEventCoverReader(
    private val repository: EventCoverRepository,
    private val decodeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : EventCoverReader {

  override suspend fun read(eventId: String): ImageBitmap? {
    val jpeg = repository.getCover(eventId) ?: return null
    val bitmap = withContext(decodeDispatcher) { decode(jpeg) }
    if (bitmap == null) Log.w(TAG, "The cover of $eventId does not decode")
    return bitmap
  }

  private fun decode(jpeg: ByteArray): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
    if (bounds.outWidth <= 0) return null
    val options =
        BitmapFactory.Options().apply {
          inSampleSize = coverSampleSize(bounds.outWidth)
          // A JPEG has no transparency: two bytes a pixel instead of four.
          inPreferredConfig = Bitmap.Config.RGB_565
        }
    return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)?.asImageBitmap()
  }

  companion object {
    private const val TAG = "EventCoverReader"

    /** How wide a card's cover is drawn at most, in pixels: a phone's width in portrait. */
    const val CARD_COVER_WIDTH_PX = 800
  }
}

/**
 * The [BitmapFactory.Options.inSampleSize] that decodes a photo [width] pixels wide to the smallest
 * size still at least [CARD_COVER_WIDTH_PX][RepositoryEventCoverReader.CARD_COVER_WIDTH_PX] wide:
 * the largest power of two that keeps it so, as the decoder rounds down to one.
 */
private fun coverSampleSize(width: Int): Int {
  var sampleSize = 1
  while (width / (sampleSize * 2) >= RepositoryEventCoverReader.CARD_COVER_WIDTH_PX) sampleSize *= 2
  return sampleSize
}
