// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.compose.DefaultNavTransitions

/** A transition of the NavHost, given the screen left and the one shown. */
private typealias NavScope = AnimatedContentTransitionScope<NavBackStackEntry>

/**
 * The transitions of the NavHost (#916). An event's tabs slide in from the right, over the screen
 * the event is opened from, such as My events, which moves a little to the left; leaving the event
 * slides them back out to the right. Back's gesture, or a swipe out of the Overview, moves them
 * with the finger, so they follow it evenly. Every other move, including from one event to another,
 * keeps the NavHost's defaults.
 */
object EventTransitions {

  /** The screen shown, sliding in from the right when it opens an event. */
  val enter: NavScope.() -> EnterTransition = {
    if (opensAnEvent()) slideInHorizontally(eased()) { it }
    else DefaultNavTransitions.enterTransition(this)
  }

  /** The screen left, moving a little to the left when an event opens over it. */
  val exit: NavScope.() -> ExitTransition = {
    if (opensAnEvent()) slideOutHorizontally(eased()) { -it / UNDER_SHIFT }
    else DefaultNavTransitions.exitTransition(this)
  }

  /** The screen back on top, coming from a little to the left when an event is left. */
  val popEnter: NavScope.() -> EnterTransition = {
    if (leavesAnEvent()) slideInHorizontally(eased()) { -it / UNDER_SHIFT }
    else DefaultNavTransitions.popEnterTransition(DefaultNavTransitions.enterTransition)(this)
  }

  /** The screen popped, sliding out to the right when it is an event's tabs. */
  val popExit: NavScope.() -> ExitTransition = {
    if (leavesAnEvent()) slideOutHorizontally(eased()) { it }
    else DefaultNavTransitions.popExitTransition(DefaultNavTransitions.exitTransition)(this)
  }

  /** As [popEnter], at the pace of Back's gesture from the [Int] edge. */
  val predictivePopEnter: NavScope.(Int) -> EnterTransition = { edge ->
    if (leavesAnEvent()) slideInHorizontally(linear()) { -it / UNDER_SHIFT }
    else DefaultNavTransitions.predictivePopEnterTransition(this, edge)
  }

  /** As [popExit], at the pace of Back's gesture from the [Int] edge. */
  val predictivePopExit: NavScope.(Int) -> ExitTransition = { edge ->
    if (leavesAnEvent()) slideOutHorizontally(linear()) { it }
    else DefaultNavTransitions.predictivePopExitTransition(this, edge)
  }
}

/**
 * Darkens what lies on the left of this screen, the one an event slides over, by [fraction] of
 * [MAX_SHADE]: 1 while the event covers it, 0 once it is gone. Drawn by the event, as the screen
 * under it does not know which screen comes over it.
 */
fun Modifier.shadeBehind(color: Color, fraction: () -> Float): Modifier = drawBehind {
  drawRect(color, topLeft = Offset(-size.width, 0f), size = size, alpha = MAX_SHADE * fraction())
}

/** How much darker the screen under an event is while the event covers it. */
private const val MAX_SHADE = 0.3f

/** The screen under an event moves a quarter of its width as the event slides over it. */
private const val UNDER_SHIFT = 4

/** How long the event takes to slide in or out, in milliseconds, when not following a finger. */
private const val SLIDE_MILLIS = 300

/** Whether this move opens an event's tabs from outside any event. */
private fun NavScope.opensAnEvent() =
    targetState.destination.isEventTabs() && !initialState.destination.isInEvent()

/** Whether this move leaves an event's tabs for a screen outside any event. */
private fun NavScope.leavesAnEvent() =
    initialState.destination.isEventTabs() && !targetState.destination.isInEvent()

private fun NavDestination.isEventTabs() =
    hasRoute<VolunteerEventScreen.Tabs>() || hasRoute<OrganizerEventScreen.Tabs>()

private fun NavDestination.isInEvent() = hierarchy.any {
  it.hasRoute<VolunteerEvent>() || it.hasRoute<OrganizerEvent>()
}

private fun <T> eased() = tween<T>(SLIDE_MILLIS, easing = FastOutSlowInEasing)

/** Linear, so the screen stays under the finger that drags it. */
private fun <T> linear() = tween<T>(SLIDE_MILLIS, easing = LinearEasing)
