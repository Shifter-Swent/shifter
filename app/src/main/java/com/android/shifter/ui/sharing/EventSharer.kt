// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.sharing

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.swent.shifter.R
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Hands an event's join code to another app, so the organizer can send it to volunteers. Behind an
 * interface so tests check what is shared without opening the phone's share sheet.
 */
interface EventSharer {
  /** Offers to send the [joinCode] of the event [eventTitle], as a text message. */
  fun share(eventTitle: String, joinCode: String)

  /**
   * Offers to send the QR code of [joinCode] as an image, with [eventTitle] and the code written
   * under it (#506).
   *
   * @throws IOException if the image cannot be written.
   */
  suspend fun shareImage(eventTitle: String, joinCode: String)
}

/**
 * Opens the phone's share sheet with the event's code, as a message or as its QR code.
 *
 * @param ioDispatcher writes the image off the main thread; tests may pass their own.
 */
class AndroidEventSharer(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : EventSharer {
  override fun share(eventTitle: String, joinCode: String) {
    val send =
        Intent(Intent.ACTION_SEND).apply {
          type = "text/plain"
          putExtra(
              Intent.EXTRA_TEXT,
              context.getString(R.string.sharing_message, eventTitle, joinCode),
          )
        }
    startChooser(send)
  }

  /**
   * Sends the image alone: the message is what [share] sends, and the code is written under the QR
   * code for whoever cannot scan it.
   */
  override suspend fun shareImage(eventTitle: String, joinCode: String) {
    val png =
        withContext(ioDispatcher) {
          writeQrCodePng(File(context.cacheDir, SHARED_DIRECTORY), eventTitle, joinCode)
        }
    // The receiving app reads the file through this content URI, granted for this send only.
    val uri = FileProvider.getUriForFile(context, "${context.packageName}$AUTHORITY_SUFFIX", png)
    val send =
        Intent(Intent.ACTION_SEND).apply {
          type = "image/png"
          putExtra(Intent.EXTRA_STREAM, uri)
          // The chooser passes the grant on only for a URI in the clip data.
          clipData = ClipData.newRawUri(null, uri)
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    startChooser(send)
  }

  private fun startChooser(send: Intent) {
    val chooser = Intent.createChooser(send, null)
    // An activity opens it on top of itself, so Back returns to the app; any other context, such
    // as the application's, can only start it in a new task.
    if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(chooser)
  }

  companion object {
    /** Folder of the app's cache the shared files are written to, as `xml/file_paths.xml` lists. */
    private const val SHARED_DIRECTORY = "shared"

    /** Appended to the package name, it gives the authority of the manifest's `FileProvider`. */
    private const val AUTHORITY_SUFFIX = ".fileprovider"
  }
}
