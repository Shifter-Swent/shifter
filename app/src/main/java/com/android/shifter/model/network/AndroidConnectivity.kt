// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * [Connectivity] read from Android's [ConnectivityManager]: the phone is known to be offline when
 * it has no active network, or one that cannot reach the internet, as in airplane mode or with the
 * mobile data off. A network that claims the internet without reaching it, such as a captive
 * portal, does not count as offline: its writes wait for the backend, as before.
 */
class AndroidConnectivity(context: Context) : Connectivity {

  private val manager = context.getSystemService(ConnectivityManager::class.java)

  override fun isKnownOffline(): Boolean {
    // Without the service, nothing is known: the write waits for the backend.
    val manager = manager ?: return false
    val network = manager.activeNetwork ?: return true
    val capabilities = manager.getNetworkCapabilities(network) ?: return true
    return !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
  }
}
