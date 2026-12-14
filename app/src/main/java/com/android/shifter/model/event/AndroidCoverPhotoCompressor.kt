// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import android.content.ContentResolver
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.core.graphics.scale
import androidx.core.net.toUri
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
 * lowered, and if even the lowest quality is too heavy, its size, until it fits.
 *
 * A JPEG has no transparency: the transparent parts of a PNG, such as around a logo, turn black. No
 * background would suit every image, and the form shows the cover as it will be stored.
 *
 * The right to read the photo again is taken from the picker's grant, which otherwise lasts only
 * until the app is stopped. How many such grants a phone keeps is bounded and differs between
 * versions of Android, which drops the oldest to make room, so a photo the form replaced, removed
 * or stored is let go of rather than piling up. A form left behind before its event is created
 * keeps its photo: nothing can name it once its saved state is gone with the screen.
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
        val source = ImageDecoder.createSource(contentResolver, photoUri.toUri())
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
          lightEnough(bitmap)
              ?: throw IOException("The photo $photoUri weighs more than $maxBytes bytes")
        } finally {
          bitmap.recycle()
        }
      }

  override fun keep(photoUri: String) {
    try {
      contentResolver.takePersistableUriPermission(photoUri.toUri(), READ_PHOTO)
    } catch (_: SecurityException) {
      // The photo was not offered for longer than this run of the app, so there is nothing to
      // keep: the form falls back to the default cover once it is restored.
    }
  }

  override fun release(photoUri: String) {
    try {
      contentResolver.releasePersistableUriPermission(photoUri.toUri(), READ_PHOTO)
    } catch (_: SecurityException) {
      // Nothing was kept for this photo, or it was already let go of.
    }
  }

  /**
   * [bitmap] as a JPEG of at most [maxBytes]: at the best of [JPEG_QUALITIES] that fits, else
   * shrunk by [SHRINK] and tried again, down to [MIN_SIDE] pixels. Null when even that is too
   * heavy. The bitmaps it shrinks are its own and recycled; [bitmap] is left to the caller.
   */
  private fun lightEnough(bitmap: Bitmap): ByteArray? {
    var current = bitmap
    try {
      while (true) {
        fittingJpegOf(current)?.let {
          return it
        }
        if (max(current.width, current.height) * SHRINK < MIN_SIDE) return null
        val smaller =
            current.scale(
                (current.width * SHRINK).roundToInt().coerceAtLeast(1),
                (current.height * SHRINK).roundToInt().coerceAtLeast(1),
            )
        if (current !== bitmap) current.recycle()
        current = smaller
      }
    } finally {
      if (current !== bitmap) current.recycle()
    }
  }

  /** [bitmap] as a JPEG of the best of [JPEG_QUALITIES] that weighs at most [maxBytes], or null. */
  private fun fittingJpegOf(bitmap: Bitmap): ByteArray? =
      JPEG_QUALITIES.firstNotNullOfOrNull { quality ->
        jpegOf(bitmap, quality).takeIf { it.size <= maxBytes }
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
    /** What [keep] and [release] take and give back: reading the photo, nothing more. */
    const val READ_PHOTO = Intent.FLAG_GRANT_READ_URI_PERMISSION

    const val MAX_SIDE = CoverPhotoCompressor.MAX_SIDE_PX

    /**
     * The qualities tried in turn: the first shows no artefacts and keeps almost every photo to a
     * few hundred kilobytes; the others are for photos still too heavy.
     */
    val JPEG_QUALITIES = listOf(85, 70, 55, 40)

    /** How much a photo still too heavy at the lowest quality is shrunk before trying again. */
    const val SHRINK = 0.75f

    /** The smallest longer side a cover is shrunk to: below it, the photo is refused. */
    const val MIN_SIDE = 320
  }
}
