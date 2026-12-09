// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [CoverPhotoCompressor] that reads the photo through [contentResolver], as the photo picker hands
 * it out, on [dispatcher], since decoding a photo of a few megabytes would freeze the screen.
 *
 * [ImageDecoder] downsamples while it decodes, so a photo of 4000 px never sits whole in memory,
 * and it turns the photo upright from its EXIF orientation, which a JPEG written back would lose. A
 * photo full of detail can still weigh more than [maxBytes] once shrunk, so its quality is then
 * lowered until it fits.
 *
 * @param maxBytes the heaviest JPEG returned, [EventCoverRepository.MAX_COVER_BYTES] by default.
 */
class AndroidCoverPhotoCompressor(
    private val contentResolver: ContentResolver,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxBytes: Int = EventCoverRepository.MAX_COVER_BYTES,
) : CoverPhotoCompressor {

  override suspend fun compress(photoUri: String): ByteArray =
      withContext(dispatcher) {
        val source = ImageDecoder.createSource(contentResolver, Uri.parse(photoUri))
        val bitmap =
            try {
              ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val (width, height) = info.size.let { it.width to it.height }
                val scale = MAX_SIDE.toFloat() / max(width, height)
                if (scale < 1f) {
                  decoder.setTargetSize(
                      (width * scale).roundToInt().coerceAtLeast(1),
                      (height * scale).roundToInt().coerceAtLeast(1),
                  )
                }
                // A hardware bitmap cannot be read back to compress it.
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
              }
            } catch (e: IOException) {
              throw e
            } catch (e: RuntimeException) {
              // A missing file, a revoked permission or an unknown format.
              throw IOException("The photo $photoUri could not be read", e)
            }
        try {
          JPEG_QUALITIES.firstNotNullOfOrNull { quality ->
            jpegOf(bitmap, quality).takeIf { it.size <= maxBytes }
          } ?: throw IOException("The photo $photoUri weighs more than $maxBytes bytes")
        } finally {
          bitmap.recycle()
        }
      }

  /** [bitmap] written as a JPEG of [quality]. */
  private fun jpegOf(bitmap: Bitmap, quality: Int): ByteArray =
      ByteArrayOutputStream().use { out ->
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
          throw IOException("The photo could not be compressed")
        }
        out.toByteArray()
      }

  private companion object {
    const val MAX_SIDE = CoverPhotoCompressor.MAX_SIDE_PX

    /**
     * The qualities tried in turn: the first shows no artefacts and keeps almost every photo to a
     * few hundred kilobytes; the others are for photos still too heavy.
     */
    val JPEG_QUALITIES = listOf(85, 70, 55, 40)
  }
}
