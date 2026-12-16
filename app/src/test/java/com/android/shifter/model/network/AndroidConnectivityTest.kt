// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities

/** When [AndroidConnectivity] knows the phone is offline, with Android's network state shadowed. */
@RunWith(RobolectricTestRunner::class)
class AndroidConnectivityTest {

  private val context: Context = ApplicationProvider.getApplicationContext()
  private val manager = context.getSystemService(ConnectivityManager::class.java)
  private val connectivity = AndroidConnectivity(context)

  @Test
  fun isKnownOffline_withANetworkReachingTheInternet_answersFalse() {
    withActiveCapabilities(NetworkCapabilities.NET_CAPABILITY_INTERNET)

    assertFalse(connectivity.isKnownOffline())
  }

  @Test
  fun isKnownOffline_withANetworkWithoutTheInternet_answersTrue() {
    withActiveCapabilities()

    assertTrue(connectivity.isKnownOffline())
  }

  @Test
  fun isKnownOffline_withNoActiveNetwork_answersTrue() {
    shadowOf(manager).setDefaultNetworkActive(false)
    shadowOf(manager).setActiveNetworkInfo(null)

    assertTrue(connectivity.isKnownOffline())
  }

  @Test
  fun isKnownOffline_whenTheLookupThrows_answersFalse() {
    // As on some Android 11 builds: "Package android does not belong to uid ...".
    val failing =
        mockk<ConnectivityManager> {
          every { activeNetwork } throws SecurityException("Package android does not belong")
        }
    val context =
        mockk<Context> {
          every { getSystemService(ConnectivityManager::class.java) } returns failing
        }

    assertFalse(AndroidConnectivity(context).isKnownOffline())
  }

  /** Gives the active network only [capabilities]. */
  private fun withActiveCapabilities(vararg capabilities: Int) {
    val shadowed = ShadowNetworkCapabilities.newInstance()
    capabilities.forEach { shadowOf(shadowed).addCapability(it) }
    shadowOf(manager).setNetworkCapabilities(manager.activeNetwork, shadowed)
  }
}
