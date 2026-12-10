// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.maps.MapView
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowViewGroup

/**
 * The map stays usable across a quick return to its tab, the steps of #740: the user leaves the Map
 * tab and comes back while it still fades out. The map on screen must then be running, as the Maps
 * SDK only draws and takes gestures while its view is resumed; a stopped one stays frozen on its
 * last frame.
 */
@RunWith(AndroidJUnit4::class)
@Config(shadows = [ShadowMapView::class], instrumentedPackages = ["com.google.android.gms.maps"])
class ShifterMapLifecycleTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private lateinit var navController: NavHostController

  @Test
  fun quickReturnToTheMapTab_keepsTheMapRunning() {
    showTabs()
    switchTab(MAP_TAB)
    compose.waitForIdle()
    assertEquals(Lifecycle.State.RESUMED, shownMapState())

    // The user leaves the Map tab, then comes back while it is still fading out.
    compose.mainClock.autoAdvance = false
    compose.runOnIdle { switchTab(OTHER_TAB) }
    compose.mainClock.advanceTimeBy(MID_FADE_MILLIS)
    compose.runOnIdle { switchTab(MAP_TAB) }
    compose.mainClock.autoAdvance = true
    compose.waitForIdle()

    assertEquals(Lifecycle.State.RESUMED, shownMapState())
  }

  /** An event's tabs as the app's navigation makes them: each one a graph of its own. */
  private fun showTabs() {
    compose.setContent {
      navController = rememberNavController()
      ShifterTheme {
        NavHost(navController, startDestination = HOME_TAB) {
          navigation(startDestination = HOME, route = HOME_TAB) { composable(HOME) { Text(HOME) } }
          navigation(startDestination = MAP, route = MAP_TAB) {
            composable(MAP) {
              ShifterMap(
                  markers = emptyList(),
                  onMarkerClick = {},
                  modifier = Modifier.fillMaxSize(),
              )
            }
          }
          navigation(startDestination = OTHER, route = OTHER_TAB) {
            composable(OTHER) { Text(OTHER) }
          }
        }
      }
    }
  }

  /** Goes to [tab] as a tap on the bottom bar does, each tab keeping its own state. */
  private fun switchTab(tab: String) =
      navController.navigate(tab) {
        popUpTo(HOME) { saveState = true }
        launchSingleTop = true
        restoreState = true
      }

  /** Where the map on screen stands in its lifecycle; there is exactly one. */
  private fun shownMapState(): Lifecycle.State {
    val shown = mapViews(compose.activity.window.decorView).filter { it.isAttachedToWindow }
    assertEquals(1, shown.size)
    return Shadow.extract<ShadowMapView>(shown.single()).state
  }

  private fun mapViews(view: View): List<MapView> =
      when (view) {
        is MapView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { mapViews(view.getChildAt(it)) }
        else -> emptyList()
      }

  private companion object {
    const val HOME_TAB = "homeTab"
    const val HOME = "home"
    const val MAP_TAB = "mapTab"
    const val MAP = "map"
    const val OTHER_TAB = "otherTab"
    const val OTHER = "other"

    /** Well within the fade between two tabs, which lasts 700 ms. */
    const val MID_FADE_MILLIS = 200L
  }
}

/**
 * Stands in for the Maps SDK's [MapView], which cannot run without Google Play services, and
 * records the lifecycle its host forwards to it, as the SDK asks every host to.
 */
@Implements(MapView::class)
class ShadowMapView : ShadowViewGroup() {
  var state: Lifecycle.State = Lifecycle.State.INITIALIZED
    private set

  @Implementation
  fun onStart() {
    state = Lifecycle.State.STARTED
  }

  @Implementation
  fun onResume() {
    state = Lifecycle.State.RESUMED
  }

  @Implementation
  fun onPause() {
    state = Lifecycle.State.STARTED
  }

  @Implementation
  fun onStop() {
    state = Lifecycle.State.CREATED
  }

  @Implementation
  fun onDestroy() {
    state = Lifecycle.State.DESTROYED
  }
}
