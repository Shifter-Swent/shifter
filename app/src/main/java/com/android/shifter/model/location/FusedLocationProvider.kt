// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.model.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.retryWhen

/**
 * [LocationProvider] backed by the fused location provider of Google Play services.
 *
 * Only the fine permission counts as granted: an approximate position is too coarse to tell whether
 * a volunteer is in a mission's zone, so the coarse permission alone is [LocationStatus.DENIED].
 *
 * @param intervalMillis how often a position is requested while [positions] is collected, and how
 *   long a failed request waits before it is made again.
 */
class FusedLocationProvider(
    context: Context,
    private val intervalMillis: Long = UPDATE_INTERVAL_MILLIS,
) : LocationProvider {

  private val appContext = context.applicationContext
  private val client = LocationServices.getFusedLocationProviderClient(appContext)
  private val locationManager = appContext.getSystemService(LocationManager::class.java)

  private val mutableStatus = MutableStateFlow(readStatus())
  override val status: StateFlow<LocationStatus> = mutableStatus.asStateFlow()

  override fun refreshStatus() {
    mutableStatus.value = readStatus()
  }

  /**
   * Also refreshes the status whenever location services are turned on or off while collected, for
   * instance from the quick settings, which does not pause the activity and so never triggers the
   * UI's refresh. Conflated: a slow collector only needs the latest position, not a backlog.
   */
  @OptIn(ExperimentalCoroutinesApi::class)
  override fun positions(): Flow<MeasuredPosition> = channelFlow {
    val modeReceiver =
        object : BroadcastReceiver() {
          override fun onReceive(context: Context, intent: Intent) = refreshStatus()
        }
    ContextCompat.registerReceiver(
        appContext,
        modeReceiver,
        IntentFilter(LocationManager.MODE_CHANGED_ACTION),
        ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    try {
      refreshStatus()
      status
          .flatMapLatest { if (it == LocationStatus.GRANTED) retriedUpdates() else emptyFlow() }
          .collect { send(it) }
    } finally {
      appContext.unregisterReceiver(modeReceiver)
    }
  }
      .conflate()

  /**
   * [updates], requested again [intervalMillis] after a failure, as one failed request must not end
   * [positions]. A change of the status cancels the wait like the updates.
   */
  private fun retriedUpdates(): Flow<MeasuredPosition> =
      updates().retryWhen { cause, _ -> // NOSONAR: only SharedFlow.retryWhen is deprecated (S1874)
        if (cause !is Exception) return@retryWhen false
        Log.w(TAG, "A location request failed, requested again in $intervalMillis ms", cause)
        delay(intervalMillis)
        true
      }

  // Only collected while the status is GRANTED, which readStatus checked just before.
  @SuppressLint("MissingPermission")
  private fun updates(): Flow<MeasuredPosition> = callbackFlow {
    val callback =
        object : LocationCallback() {
          override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let { trySend(it.toMeasuredPosition()) }
          }
        }
    val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMillis).build()
    client.requestLocationUpdates(request, callback, Looper.getMainLooper()).addOnFailureListener {
      close(it)
    }
    awaitClose { client.removeLocationUpdates(callback) }
  }

  /**
   * A location without an accuracy can be anywhere, so it is given an infinite one. Its time is the
   * device's time now less the age of the fix, which [Location.elapsedRealtimeNanos] against
   * [SystemClock.elapsedRealtimeNanos] gives: a fix answered from the cache keeps the age it really
   * has, which is what a reader of a shared position needs.
   *
   * **[Location.time] is deliberately not read.** Android sets it from the clock of the satellites
   * for a GNSS fix and from any clock, usually the device's, for the others, and documents that it
   * must not be used to order or compare fixes, the device's clock being free to jump either way.
   * Two fixes whose clocks disagree would look out of order, which the gates of
   * [LiveLocationPublisher] read as a measure to skip. Elapsed realtime is the clock Android
   * guarantees to be monotonic, and the platform sets it on every location it generates, so there
   * is nothing to fall back on.
   *
   * **The age is monotonic, the time this gives is not.** It maps the age onto the device's clock
   * as it reads at this moment, so a clock corrected between two fixes still moves the second one's
   * time with it; `docs/firestore-schema.md` says what the rules and the publisher make of that.
   */
  private fun Location.toMeasuredPosition() =
      MeasuredPosition(
          GeoPosition(latitude, longitude),
          if (hasAccuracy()) accuracy.toDouble() else Double.POSITIVE_INFINITY,
          Instant.now().minusNanos(SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos),
      )

  private fun readStatus(): LocationStatus {
    val granted =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    return when {
      !granted -> LocationStatus.DENIED
      !LocationManagerCompat.isLocationEnabled(locationManager) -> LocationStatus.LOCATION_OFF
      else -> LocationStatus.GRANTED
    }
  }

  private companion object {
    /** Often enough to notice a volunteer entering a mission's zone on foot. */
    const val UPDATE_INTERVAL_MILLIS = 10_000L

    const val TAG = "FusedLocationProvider"
  }
}
