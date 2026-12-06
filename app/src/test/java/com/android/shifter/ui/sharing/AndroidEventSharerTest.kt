// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.sharing

import android.app.Activity
import android.content.Intent
import android.net.Uri
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class AndroidEventSharerTest {

  private val application = RuntimeEnvironment.getApplication()

  @Test
  fun share_opensTheShareSheetWithTheEventAndItsCode() {
    AndroidEventSharer(application).share("City Marathon 2025", "ABC234")

    val chooser = shadowOf(application).nextStartedActivity
    assertEquals(Intent.ACTION_CHOOSER, chooser.action)
    // Started from the application, which is not an activity.
    assertTrue(chooser.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    @Suppress("DEPRECATION") val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
    assertEquals(Intent.ACTION_SEND, send.action)
    assertEquals("text/plain", send.type)
    assertEquals(
        "Join City Marathon 2025 on Shifter with the code ABC234",
        send.getStringExtra(Intent.EXTRA_TEXT),
    )
  }

  @Test
  fun share_fromAnActivity_opensTheShareSheetInTheSameTask() {
    val activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    AndroidEventSharer(activity).share("City Marathon 2025", "ABC234")

    // On top of the app, so Back from the app picked returns to it.
    val chooser = shadowOf(activity).nextStartedActivity
    assertEquals(Intent.ACTION_CHOOSER, chooser.action)
    assertFalse(chooser.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
  }

  @Test
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  fun shareImage_opensTheShareSheetWithTheQrCodeAlone() = runTest {
    // FileProvider matches its folders with '/' only, so it finds none in a Windows path: run on
    // the CI, as on a phone, but not on a Windows machine.
    assumeTrue(File.separatorChar == '/')
    AndroidEventSharer(application).shareImage("City Marathon 2025", "ABC234")

    val chooser = shadowOf(application).nextStartedActivity
    assertEquals(Intent.ACTION_CHOOSER, chooser.action)
    assertTrue(chooser.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    @Suppress("DEPRECATION") val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
    assertEquals(Intent.ACTION_SEND, send.action)
    assertEquals("image/png", send.type)
    // The image alone: the message is what Share the code sends.
    assertNull(send.getStringExtra(Intent.EXTRA_TEXT))
    @Suppress("DEPRECATION") val uri = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
    assertEquals("content", uri.scheme)
    assertEquals("${application.packageName}.fileprovider", uri.authority)
    // Readable by the app picked, through the clip data the chooser passes on.
    assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    assertEquals(uri, send.clipData!!.getItemAt(0).uri)
    assertTrue(File(application.cacheDir, "shared/qr-ABC234.png").isFile)
  }
}
