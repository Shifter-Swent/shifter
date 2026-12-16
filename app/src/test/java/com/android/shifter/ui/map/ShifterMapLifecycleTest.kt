// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.maps.MapView
import com.swent.shifter.ui.navigation.EventTabs
import com.swent.shifter.ui.navigation.VolunteerTabs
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
 * The map stays usable when the user comes back to its tab, quickly as in the steps of #740, or
 * once the pager has settled on another tab and dropped the map's page. The map on screen must then
 * be running, as the Maps SDK only draws and takes gestures while its view is resumed; a stopped
 * one stays frozen on its last frame.
 */
@RunWith(AndroidJUnit4::class)
@Config(shadows = [ShadowMapView::class], instrumentedPackages = ["com.google.android.gms.maps"])
class ShifterMapLifecycleTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun quickReturnToTheMapTab_keepsTheMapRunning() {
    showTabs()
    compose.waitForIdle()
    assertEquals(Lifecycle.State.RESUMED, shownMapState())

    // The user leaves the Map tab, then comes back while the pager still scrolls away from it.
    compose.mainClock.autoAdvance = false
    compose.onNodeWithTag(VolunteerTabs.Chat.testTag).performClick()
    compose.mainClock.advanceTimeBy(MID_SCROLL_MILLIS)
    compose.onNodeWithTag(VolunteerTabs.Map.testTag).performClick()
    compose.mainClock.autoAdvance = true
    compose.waitForIdle()

    assertEquals(Lifecycle.State.RESUMED, shownMapState())
  }

  @Test
  fun returnToTheMapTab_afterAnotherTabSettled_runsTheMapAgain() {
    showTabs()
    compose.waitForIdle()

    compose.onNodeWithTag(VolunteerTabs.Chat.testTag).performClick()
    compose.waitForIdle()
    compose.onNodeWithTag(VolunteerTabs.Map.testTag).performClick()
    compose.waitForIdle()

    assertEquals(Lifecycle.State.RESUMED, shownMapState())
  }

  /** The tabs of an event in their pager, as in the app, opened on the map. */
  private fun showTabs() {
    compose.setContent {
      ShifterTheme {
        EventTabs(
            VolunteerTabs,
            eventTitle = "City Marathon",
            switcher = null,
            requestedTab = VolunteerTabs.Map,
            onRequestShown = {},
            onLeave = {},
        ) { tab, _ ->
          if (tab == VolunteerTabs.Map) {
            ShifterMap(markers = emptyList(), onMarkerClick = {}, modifier = Modifier.fillMaxSize())
          }
        }
      }
    }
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
    /** Well within the scroll of the pager from one tab to the next. */
    const val MID_SCROLL_MILLIS = 100L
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
