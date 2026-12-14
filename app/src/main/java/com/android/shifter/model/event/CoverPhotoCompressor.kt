// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import java.io.IOException

/**
 * The app's access to a photo the organizer picked as an event cover (#921), independent of how the
 * phone reads it, so a ViewModel that uses it is tested without a device: reading the photo as the
 * JPEG the cover is stored as, and the right to read it again later.
 */
interface CoverPhotoCompressor {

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

  /**
   * Keeps the right to read the photo at [photoUri] once the app is stopped, which the picker
   * grants only for as long as the app runs. Called once the photo has been read, while the
   * picker's own grant still holds, so the form can read it again when Android restores it.
   *
   * Does nothing when the phone will not keep it: the form then falls back to the default cover,
   * which is why it reports no error for a photo it cannot read back.
   */
  fun keep(photoUri: String)

  /**
   * Lets go of the right [keep] took on [photoUri], once it is no longer needed: the photo was
   * replaced, removed, stored with the event, or can no longer be read.
   */
  fun release(photoUri: String)

  companion object {
    /** The longer side of a cover at most, enough for a phone's width at full resolution. */
    const val MAX_SIDE_PX = 1600
  }
}
