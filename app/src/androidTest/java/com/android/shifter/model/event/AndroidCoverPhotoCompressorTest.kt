// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Checks [AndroidCoverPhotoCompressor] on the device's own decoder, with photos written as files,
 * which the content resolver reads like the URIs of the photo picker, and on the phone's own
 * bookkeeping of the photos the app keeps the right to read.
 */
@RunWith(AndroidJUnit4::class)
class AndroidCoverPhotoCompressorTest {

  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val compressor = AndroidCoverPhotoCompressor(context.contentResolver)
  private val files = mutableListOf<File>()

  /** A photo of the phone's library the picker never handed out, so no grant was ever given. */
  private val notOffered = "content://media/external/images/media/999999999"

  @After fun tearDown() = files.forEach { it.delete() }

  /** Writes a [width] × [height] photo as a PNG, so the JPEG returned is the compressor's own. */
  private fun photo(width: Int, height: Int): String {
    val file = File.createTempFile("cover", ".png", context.cacheDir).also { files += it }
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return Uri.fromFile(file).toString()
  }

  /** Writes a [size] × [size] photo of random pixels, which JPEG compresses worst. */
  private fun noisyPhoto(size: Int): String {
    val file = File.createTempFile("noise", ".png", context.cacheDir).also { files += it }
    val random = Random(seed = 921)
    val pixels = IntArray(size * size) { random.nextInt() or (0xFF shl 24) }
    val bitmap = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return Uri.fromFile(file).toString()
  }

  /**
   * A photo offered as the picker offers one: through a provider of the app's own, the
   * [FileProvider] it already declares to share the QR code of an event, which may hand out the
   * right to read a file for longer than the app runs.
   */
  private fun offeredPhoto(): String {
    val shared = File(context.cacheDir, "shared").also { it.mkdirs() }
    val file = File.createTempFile("offered", ".png", shared).also { files += it }
    val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val photo = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    context.grantUriPermission(
        context.packageName,
        photo,
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
    )
    return photo.toString()
  }

  /** Whether the app holds the right to read [photo] after it is stopped. */
  private fun isKept(photo: String) =
      context.contentResolver.persistedUriPermissions.any { it.uri.toString() == photo }

  @Test
  fun keep_aPhotoOfferedForLonger_holdsItUntilItIsReleased() {
    val photo = offeredPhoto()
    assertFalse("nothing is kept before it is asked for", isKept(photo))

    compressor.keep(photo)
    assertTrue("expected the photo to be kept", isKept(photo))

    compressor.release(photo)
    assertFalse("expected the photo to be let go of", isKept(photo))
  }

  @Test
  fun keep_aPhotoTheAppWasNeverOffered_keepsNothingAndDoesNotFail() {
    val failure = runCatching { compressor.keep(notOffered) }

    assertTrue("expected keeping to be silent, got $failure", failure.isSuccess)
    assertTrue(
        "expected nothing to be kept for a photo never offered",
        context.contentResolver.persistedUriPermissions.none { it.uri.toString() == notOffered },
    )
  }

  @Test
  fun release_aPhotoNothingWasKeptFor_doesNotFail() {
    val failure = runCatching { compressor.release(notOffered) }

    assertTrue("expected letting go to be silent, got $failure", failure.isSuccess)
  }

  /** The width and height of [jpeg], read without decoding it. */
  private fun sizeOf(jpeg: ByteArray): Pair<Int, Int> {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
    assertEquals("image/jpeg", options.outMimeType)
    return options.outWidth to options.outHeight
  }

  @Test
  fun compress_aLargePhoto_shrinksItsLongerSideTo1600() = runTest {
    val jpeg = compressor.compress(photo(width = 4000, height = 3000))

    assertEquals(1600 to 1200, sizeOf(jpeg))
  }

  @Test
  fun compress_aPortraitPhoto_shrinksItsHeight() = runTest {
    val jpeg = compressor.compress(photo(width = 900, height = 3200))

    assertEquals(450 to 1600, sizeOf(jpeg))
  }

  @Test
  fun compress_aSmallPhoto_keepsItsSize() = runTest {
    val jpeg = compressor.compress(photo(width = 800, height = 450))

    assertEquals(800 to 450, sizeOf(jpeg))
  }

  @Test
  fun compress_aLargePhoto_staysUnderTheCoverLimit() = runTest {
    val jpeg = compressor.compress(noisyPhoto(size = 1600))

    assertTrue(jpeg.size <= EventCoverRepository.MAX_COVER_BYTES)
  }

  @Test
  fun compress_aPhotoTooHeavyAtFullQuality_lowersItsQuality() = runTest {
    val uri = noisyPhoto(size = 300)
    val fullQuality = AndroidCoverPhotoCompressor(context.contentResolver).compress(uri).size

    val jpeg =
        AndroidCoverPhotoCompressor(context.contentResolver, maxBytes = fullQuality - 1)
            .compress(uri)

    assertTrue(jpeg.size < fullQuality)
    assertEquals(300 to 300, sizeOf(jpeg))
  }

  @Test
  fun compress_aPhotoTooHeavyAtEveryQuality_shrinksItUntilItFits() = runTest {
    val small = AndroidCoverPhotoCompressor(context.contentResolver, maxBytes = 60_000)

    val jpeg = small.compress(noisyPhoto(size = 800))

    assertTrue(jpeg.size <= 60_000)
    val (width, height) = sizeOf(jpeg)
    assertTrue("expected a smaller photo, got $width × $height", width < 800 && width == height)
  }

  @Test
  fun compress_aPhotoThatNeverFits_throwsIOException() = runTest {
    val tiny = AndroidCoverPhotoCompressor(context.contentResolver, maxBytes = 1)

    val failure = runCatching { tiny.compress(photo(width = 100, height = 100)) }

    assertTrue("expected an IOException, got $failure", failure.exceptionOrNull() is IOException)
  }

  @Test
  fun compress_aFileThatIsNotAnImage_throwsIOException() = runTest {
    val file = File.createTempFile("cover", ".txt", context.cacheDir).also { files += it }
    file.writeText("not a photo")

    val failure = runCatching { compressor.compress(Uri.fromFile(file).toString()) }

    assertTrue("expected an IOException, got $failure", failure.exceptionOrNull() is IOException)
  }

  @Test
  fun compress_aPhotoTheAppMayNotRead_throwsIOException() = runTest {
    // The contacts' photos need READ_CONTACTS, which the app does not have: a SecurityException.
    val forbidden = "content://com.android.contacts/display_photo/1"

    val failure = runCatching { compressor.compress(forbidden) }.exceptionOrNull()

    assertTrue("expected an IOException, got $failure", failure is IOException)
    assertTrue("expected the refusal as its cause", failure?.cause is SecurityException)
  }

  @Test
  fun compress_aMissingPhoto_throwsIOException() = runTest {
    val missing = Uri.fromFile(File(context.cacheDir, "missing.jpg")).toString()

    val failure = runCatching { compressor.compress(missing) }

    assertTrue("expected an IOException, got $failure", failure.exceptionOrNull() is IOException)
  }
}
