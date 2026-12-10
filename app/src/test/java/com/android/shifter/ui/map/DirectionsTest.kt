// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DirectionsTest {
  @get:Rule val compose = createComposeRule()

  private val defaultLocale = Locale.getDefault()

  @After
  fun restoreLocale() {
    Locale.setDefault(defaultLocale)
  }

  @Test
  fun directions_openTheWalkingRouteToTheMission() {
    assertEquals(
        "https://www.google.com/maps/dir/?api=1&destination=46.519000,6.569000&travelmode=walking",
        openedFor(PIN),
    )
    compose.onNodeWithText("No app can show the route").assertDoesNotExist()
  }

  @Test
  fun directions_inAFrenchLocale_writeTheCoordinatesWithADot() {
    Locale.setDefault(Locale.FRANCE)

    assertEquals(
        "https://www.google.com/maps/dir/?api=1&destination=46.519000,6.569000&travelmode=walking",
        openedFor(PIN),
    )
  }

  @Test
  fun directions_withNegativeCoordinates_keepTheirSign() {
    val sydney = PIN.copy(marker = PIN.marker.copy(position = GeoPosition(-33.8568, -151.2153)))

    assertEquals(
        "https://www.google.com/maps/dir/?api=1&destination=-33.856800,-151.215300" +
            "&travelmode=walking",
        openedFor(sydney),
    )
  }

  /** The one link the Directions button opens for [pin]. */
  private fun openedFor(pin: MissionPin): String {
    val opened = mutableListOf<String>()
    val directions = show(handler { opened += it })

    compose.runOnIdle { directions(pin) }

    return compose.runOnIdle { opened.single() }
  }

  @Test
  fun directions_withNoAppToShowThem_saysSo() {
    val directions = show(handler { throw IllegalArgumentException("no app") })

    compose.runOnIdle { directions(PIN) }

    compose.onNodeWithText("No app can show the route").assertIsDisplayed()
  }

  @Test
  fun directions_forbiddenByADevicePolicy_saysSo() {
    val directions = show(handler { throw SecurityException("forbidden") })

    compose.runOnIdle { directions(PIN) }

    compose.onNodeWithText("No app can show the route").assertIsDisplayed()
  }

  private fun handler(open: (String) -> Unit) =
      object : UriHandler {
        override fun openUri(uri: String) = open(uri)
      }

  /** Shows a snackbar host, and returns what the Directions button does with [uriHandler]. */
  private fun show(uriHandler: UriHandler): (MissionPin) -> Unit {
    lateinit var directions: (MissionPin) -> Unit
    compose.setContent {
      ShifterTheme {
        CompositionLocalProvider(LocalUriHandler provides uriHandler) {
          val host = remember { SnackbarHostState() }
          directions = rememberDirections(host)
          SnackbarHost(host)
        }
      }
    }
    return directions
  }

  private companion object {
    val PLACE = GeoPosition(46.519, 6.569)
    val NOON: Instant = Instant.parse("2026-06-01T12:00:00Z")
    val PIN =
        MissionPin(
            marker = MapMarker("mission-1", PLACE, "Water"),
            phase = MissionPhase.LIVE,
            startTime = "11:00",
            endTime = "14:00",
            startAt = NOON.minusSeconds(3600),
            endAt = NOON.plusSeconds(2 * 3600L),
            isAssigned = true,
        )
  }
}
