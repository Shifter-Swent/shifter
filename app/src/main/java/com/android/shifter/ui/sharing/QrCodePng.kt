// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.sharing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import com.swent.shifter.model.qr.QrCodeGenerator
import com.swent.shifter.model.qr.ZxingQrCodeGenerator
import com.swent.shifter.ui.theme.shifter_qrDark
import com.swent.shifter.ui.theme.shifter_qrLight
import java.io.File
import java.io.IOException

/** Side of the exported image, in pixels: sharp enough to print or to show on a projector. */
const val QR_CODE_PNG_SIZE = 1024

/** Most of the image the QR code may take, quiet zone included; the text goes under it. */
private const val QR_MAX_SIDE = 800

private const val QR_TOP = 24f
private const val TEXT_MARGIN = 64f
private const val TITLE_BASELINE = 900f
private const val TITLE_SIZE = 48f
private const val CODE_BASELINE = 990f
private const val CODE_SIZE = 72f
private const val CODE_LETTER_SPACING = 0.15f

/**
 * Writes the QR code of [joinCode] as a [QR_CODE_PNG_SIZE]-pixel square PNG in [directory], with
 * [eventTitle] and the code written under it, so a volunteer who cannot scan it can still type the
 * code. Dark on light whatever the theme, like `QrCodeImage`, so every scanner reads it. The file
 * is named after the code and replaces any earlier export of it.
 *
 * @param generator makes the modules of the code; tests may pass a fake.
 * @return the PNG written.
 * @throws IOException if [directory] cannot be created or the file cannot be written.
 */
fun writeQrCodePng(
    directory: File,
    eventTitle: String,
    joinCode: String,
    generator: QrCodeGenerator = ZxingQrCodeGenerator,
): File {
  if (!directory.isDirectory && !directory.mkdirs()) {
    throw IOException("Cannot create $directory")
  }
  val bitmap = drawQrCode(eventTitle, joinCode, generator)
  val file = File(directory, "qr-$joinCode.png")
  try {
    file.outputStream().use { output ->
      if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
        throw IOException("Cannot encode the QR code of $joinCode")
      }
    }
  } finally {
    bitmap.recycle()
  }
  return file
}

private fun drawQrCode(eventTitle: String, joinCode: String, generator: QrCodeGenerator): Bitmap {
  val bitmap = createBitmap(QR_CODE_PNG_SIZE, QR_CODE_PNG_SIZE)
  val canvas = Canvas(bitmap)
  canvas.drawColor(shifter_qrLight.toArgb())
  val dark = Paint().apply { color = shifter_qrDark.toArgb() }

  val matrix = generator.matrix(joinCode)
  // Modules of whole pixels, starting on a whole pixel: a module on half pixels leaves light seams
  // between dark modules, which scanners misread.
  val module = QR_MAX_SIDE / matrix.size
  val left = ((QR_CODE_PNG_SIZE - module * matrix.size) / 2).toFloat()
  for (y in 0 until matrix.size) {
    for (x in 0 until matrix.size) {
      if (matrix.isDark(x, y)) {
        val top = QR_TOP + y * module
        val start = left + x * module
        canvas.drawRect(start, top, start + module, top + module, dark)
      }
    }
  }

  val center = QR_CODE_PNG_SIZE / 2f
  val title =
      TextPaint(dark).apply {
        isAntiAlias = true
        textAlign = Paint.Align.CENTER
        textSize = TITLE_SIZE
        typeface = Typeface.DEFAULT_BOLD
      }
  // A long title is cut with an ellipsis rather than drawn past the edges.
  val shownTitle =
      TextUtils.ellipsize(
          eventTitle,
          title,
          QR_CODE_PNG_SIZE - 2 * TEXT_MARGIN,
          TextUtils.TruncateAt.END,
      )
  canvas.drawText(shownTitle, 0, shownTitle.length, center, TITLE_BASELINE, title)
  val code =
      Paint(dark).apply {
        isAntiAlias = true
        textAlign = Paint.Align.CENTER
        textSize = CODE_SIZE
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        letterSpacing = CODE_LETTER_SPACING
      }
  canvas.drawText(joinCode, center, CODE_BASELINE, code)
  return bitmap
}
