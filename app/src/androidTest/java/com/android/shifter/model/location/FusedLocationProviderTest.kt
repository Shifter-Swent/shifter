// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.model.location

import android.Manifest
import android.location.Location
import android.location.LocationManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.google.android.gms.location.LocationServices
import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Checks [FusedLocationProvider] on the emulator, with the permission granted, location services on
 * (the emulator default) and a mocked location instead of the GPS.
 *
 * An empty activity stays on screen during each test: without one the app is in the background,
 * where Android only delivers a few positions an hour.
 */
@RunWith(AndroidJUnit4::class)
class FusedLocationProviderTest {

  @get:Rule
  val permissions: GrantPermissionRule =
      GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION)

  @get:Rule val foreground = ActivityScenarioRule(ComponentActivity::class.java)

  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val client = LocationServices.getFusedLocationProviderClient(context)
  // Lazy so it is created once GrantPermissionRule has applied, and starts as GRANTED.
  private val provider by lazy { FusedLocationProvider(context, intervalMillis = 1_000L) }

  /** Lets the app under test set mock locations, then turns the mock mode on. */
  @Before
  fun enableMockMode() {
    // Reading the output to the end waits for the command, which otherwise races setMockMode.
    val output =
        InstrumentationRegistry.getInstrumentation()
            .uiAutomation
            .executeShellCommand("appops set ${context.packageName} android:mock_location allow")
    ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
    runBlocking { client.setMockMode(true).await() }
  }

  @After
  fun disableMockMode() {
    runBlocking { client.setMockMode(false).await() }
  }

  @Test
  fun status_withPermissionGranted_isGranted() {
    provider.refreshStatus()

    assertEquals(LocationStatus.GRANTED, provider.status.value)
  }

  @Test
  fun positions_withMockLocation_emitsIt() {
    // Read off the same clock as the mock's time, and truncated as it is, so a measure made in
    // this very millisecond is not read as older than this.
    val before = Instant.ofEpochMilli(System.currentTimeMillis())
    val position = runBlocking {
      withTimeout(TIMEOUT_MILLIS) {
        // The mock location is pushed again until the provider has started and delivers it.
        val pusher = launch {
          while (isActive) {
            client.setMockLocation(mockLocation(LAUSANNE)).await()
            delay(PUSH_INTERVAL_MILLIS)
          }
        }
        provider.positions().first().also { pusher.cancel() }
      }
    }

    assertEquals(LAUSANNE, position.position)
    assertEquals(1.0, position.accuracyMeters, 0.0)
    // The mock is pushed again until it is delivered, each time measured at the moment it is
    // pushed, so the measure's time is bounded rather than compared: what matters here is that the
    // position carries a real measure, the age of the fix taken off its elapsed realtime, rather
    // than a placeholder. How old exactly is checked by FusedLocationProviderUnitTest.
    assertTrue(
        "Expected a measure between $before and now, got ${position.measuredAt}",
        position.measuredAt >= before && position.measuredAt <= Instant.now(),
    )
  }

  private fun mockLocation(position: GeoPosition) =
      Location(LocationManager.GPS_PROVIDER).apply {
        latitude = position.latitude
        longitude = position.longitude
        accuracy = 1f
        time = System.currentTimeMillis()
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
      }

  private companion object {
    val LAUSANNE = GeoPosition(46.5197, 6.6323)
    const val TIMEOUT_MILLIS = 30_000L
    const val PUSH_INTERVAL_MILLIS = 1_500L
  }
}
