// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import java.io.IOException

/**
 * Turns a photo the organizer picked into the JPEG stored as an event cover (#921), independent of
 * how the phone reads it, so a ViewModel that uses it is tested without a device.
 */
fun interface CoverPhotoCompressor {

  /**
   * Reads the photo at [photoUri], as the photo picker gives it, and returns it as a JPEG at most
   * [MAX_SIDE_PX] pixels on its longer side, upright, and of at most
   * [EventCoverRepository.MAX_COVER_BYTES]: a smaller photo keeps its size, unless it is too heavy
   * even at a low quality, in which case it is shrunk until it fits.
   *
   * @throws IOException when the photo cannot be read, is not an image or cannot be made light
   *   enough.
   */
  suspend fun compress(photoUri: String): ByteArray

  companion object {
    /** The longer side of a cover at most, enough for a phone's width at full resolution. */
    const val MAX_SIDE_PX = 1600
  }
}
