// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.sharing

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QrCodePngTest {

  @get:Rule val folder = TemporaryFolder()

  private val directory
    get() = File(folder.root, "shared")

  private fun write(title: String = "City Marathon 2025"): Bitmap {
    val png = writeQrCodePng(directory, title, CODE)
    return checkNotNull(BitmapFactory.decodeFile(png.path))
  }

  @Test
  fun writeQrCodePng_writesASquarePngNamedAfterTheCode() {
    val png = writeQrCodePng(directory, "City Marathon 2025", CODE)

    assertEquals(File(directory, "qr-$CODE.png"), png)
    val bitmap = checkNotNull(BitmapFactory.decodeFile(png.path))
    assertEquals(QR_CODE_PNG_SIZE, bitmap.width)
    assertEquals(QR_CODE_PNG_SIZE, bitmap.height)
  }

  @Test
  fun writeQrCodePng_decodesBackToTheJoinCode() {
    val bitmap = write()

    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)

    assertEquals(CODE, QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text)
  }

  @Test
  fun writeQrCodePng_writesTheTitleAndTheCodeUnderTheQrCode() {
    val bitmap = write()

    // The two lines of text are the only dark pixels below the QR code.
    assertTrue(hasDarkPixel(bitmap, rows = 850 until 910))
    assertTrue(hasDarkPixel(bitmap, rows = 930 until 1000))
  }

  @Test
  fun writeQrCodePng_withALongTitle_keepsItInsideTheImage() {
    val bitmap = write(title = "The longest event title anyone could give ".repeat(5))

    // The title is cut rather than drawn up to the edges.
    assertFalse(hasDarkPixel(bitmap, rows = 850 until 910, columns = 0 until 32))
    assertFalse(
        hasDarkPixel(
            bitmap,
            rows = 850 until 910,
            columns = QR_CODE_PNG_SIZE - 32 until QR_CODE_PNG_SIZE,
        )
    )
  }

  @Test
  fun writeQrCodePng_again_replacesTheEarlierExport() {
    writeQrCodePng(directory, "Old title", CODE)
    writeQrCodePng(directory, "City Marathon 2025", CODE)

    assertEquals(listOf("qr-$CODE.png"), directory.list()?.toList())
  }

  @Test
  fun writeQrCodePng_whereNoFolderCanBeMade_throwsAnIOException() {
    // A file in the way of the folder.
    val blocked = folder.newFile("shared")

    assertThrows(IOException::class.java) { writeQrCodePng(blocked, "City Marathon 2025", CODE) }
  }

  private fun hasDarkPixel(
      bitmap: Bitmap,
      rows: IntRange,
      columns: IntRange = 0 until bitmap.width,
  ): Boolean = rows.any { y -> columns.any { x -> Color.red(bitmap.getPixel(x, y)) < 128 } }

  private companion object {
    const val CODE = "ABC234"
  }
}
