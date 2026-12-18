// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.width
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The transitions of the NavHost (#916): an event's tabs slide in from the right over My events and
 * back out, also with Back's gesture, while other moves keep the NavHost's fade, which leaves both
 * screens in place.
 */
@RunWith(AndroidJUnit4::class)
class EventTransitionsTest {

  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private lateinit var nav: NavHostController
  // Back's gesture, given to the NavHost as the system's would be.
  private val back = DirectNavigationEventInput()

  @Before
  fun setUp() {
    compose.setContent {
      nav = rememberNavController()
      val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current)
      DisposableEffect(dispatcher) {
        dispatcher.navigationEventDispatcher.addInput(back)
        onDispose { dispatcher.navigationEventDispatcher.removeInput(back) }
      }
      NavHost(
          nav,
          startDestination = Volunteer.Events,
          enterTransition = EventTransitions.enter,
          exitTransition = EventTransitions.exit,
          popEnterTransition = EventTransitions.popEnter,
          popExitTransition = EventTransitions.popExit,
          predictivePopEnterTransition = EventTransitions.predictivePopEnter,
          predictivePopExitTransition = EventTransitions.predictivePopExit,
      ) {
        composable<Volunteer.Events> { Screen(LIST) }
        composable<Volunteer.ProfileSettings> { Screen(SETTINGS) }
        navigation<VolunteerEvent>(startDestination = VolunteerEventScreen.Tabs) {
          composable<VolunteerEventScreen.Tabs> { Screen(EVENT) }
        }
      }
    }
  }

  @Composable private fun Screen(tag: String) = Box(Modifier.fillMaxSize().testTag(tag))

  /** Runs [move] on the main thread, then stops the clock [millis] into its transition. */
  private fun halfway(millis: Long = 100, move: () -> Unit) {
    compose.waitForIdle()
    compose.mainClock.autoAdvance = false
    compose.runOnUiThread(move)
    compose.mainClock.advanceTimeBy(millis)
  }

  /** Back's gesture, held halfway across the screen: the transition stays where it is. */
  private fun backHalfway() {
    // Once the screen is shown, as the NavHost starts no gesture while a transition runs.
    compose.waitForIdle()
    compose.runOnUiThread {
      back.backStarted(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT))
      back.backProgressed(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = 0.5f))
    }
    compose.waitForIdle()
  }

  private fun left(tag: String): Dp = compose.onNodeWithTag(tag).getBoundsInRoot().left

  private fun width(tag: String): Dp = compose.onNodeWithTag(tag).getBoundsInRoot().width

  private fun openEvent(id: String = "a") {
    nav.navigate(VolunteerEvent(id, "City Marathon")) { popUpTo(Volunteer.Events) }
  }

  @Test
  fun opening_slidesTheEventInFromTheRightAndTheListALittleLeft() {
    halfway { openEvent() }

    val event = left(EVENT)
    assertTrue("the event is on its way in: $event", event > Dp(0f) && event < width(EVENT))
    assertTrue("the list moves left", left(LIST) < Dp(0f))
  }

  @Test
  fun leaving_slidesTheEventOutToTheRight() {
    compose.runOnUiThread { openEvent() }

    halfway { nav.popBackStack() }

    val event = left(EVENT)
    assertTrue("the event is on its way out: $event", event > Dp(0f) && event < width(EVENT))
    assertTrue("the list comes back from the left", left(LIST) < Dp(0f))
  }

  @Test
  fun backGesture_movesTheEventWithTheFinger() {
    compose.runOnUiThread { openEvent() }

    backHalfway()

    assertEquals(width(EVENT).value / 2, left(EVENT).value, 1f)
    assertTrue("the list shows under it", left(LIST) < Dp(0f))
  }

  @Test
  fun fromOneEventToAnother_fadesInPlace() {
    compose.runOnUiThread { openEvent("a") }

    halfway { openEvent("b") }

    val events = compose.onAllNodesWithTag(EVENT).fetchSemanticsNodes()
    assertEquals("both events are shown, fading", 2, events.size)
    events.forEach { assertEquals(0f, it.boundsInRoot.left) }
  }

  @Test
  fun toAnotherScreen_fadesInPlace() {
    halfway { nav.navigate(Volunteer.ProfileSettings) }

    assertEquals(Dp(0f), left(SETTINGS))
    assertEquals(Dp(0f), left(LIST))
  }

  @Test
  fun backFromAnotherScreen_fadesInPlace() {
    compose.runOnUiThread { nav.navigate(Volunteer.ProfileSettings) }

    halfway { nav.popBackStack() }

    assertEquals(Dp(0f), left(LIST))
  }

  @Test
  fun backGestureFromAnotherScreen_keepsTheListInPlace() {
    compose.runOnUiThread { nav.navigate(Volunteer.ProfileSettings) }

    backHalfway()

    assertEquals(Dp(0f), left(LIST))
  }

  private companion object {
    const val LIST = "list"
    const val SETTINGS = "settings"
    const val EVENT = "event"
  }
}
