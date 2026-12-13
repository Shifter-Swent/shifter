// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.swent.shifter.ui.components.ShifterNavigationBar
import com.swent.shifter.ui.events.components.EventSwitcher
import com.swent.shifter.ui.events.components.EventTopBarLayout
import kotlinx.coroutines.launch

/**
 * The tabs of an event, [set], as the pages of a pager: the user swipes between them, or picks one
 * in the floating bar, which shows the page on screen and scrolls to the one tapped. They sit under
 * a top bar with the event's [eventTitle], a way out of the event, and the [switcher] to the user's
 * other events. A page that takes horizontal drags itself, such as the map, keeps them: it is left
 * through the bar.
 *
 * @param requestedTab a tab asked for elsewhere, such as the Map by "View on map", or null: the
 *   pager opens on it, or moves to it, then calls [onRequestShown].
 * @param onLeave leaves the event, from the back button of the top bar and the system Back.
 * @param actions the actions on the right of the top bar while a tab is shown, or null for none.
 * @param page the content of a tab, which fills the screen, given the padding that keeps it clear
 *   of the bars.
 */
@Composable
fun EventTabs(
    set: TabSet,
    eventTitle: String,
    switcher: EventSwitcher?,
    requestedTab: Tab?,
    onRequestShown: () -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable (Tab) -> (@Composable () -> Unit)? = { null },
    page: @Composable (Tab, PaddingValues) -> Unit,
) {
  val tabs = set.all
  // Opened on the tab asked for, so the Overview is not shown, nor loaded, on the way to it.
  val pagerState = rememberPagerState(tabs.indexOf(requestedTab).coerceAtLeast(0)) { tabs.size }
  val scope = rememberCoroutineScope()
  val requestShown by rememberUpdatedState(onRequestShown)
  LaunchedEffect(requestedTab) {
    val index = tabs.indexOf(requestedTab)
    if (index >= 0) {
      // At once rather than animated, as a screen on top of the pager may be closing for it.
      pagerState.scrollToPage(index)
      requestShown()
    }
  }
  BackHandler(onBack = onLeave)
  // The page the pager is going to, so the bar follows a tap at once rather than each page passed.
  val current = tabs[pagerState.targetPage]
  EventTopBarLayout(
      eventTitle,
      onLeave,
      switcher,
      modifier,
      // Keyed, as each tab gives actions of its own, from a ViewModel of its own.
      actions = key(current) { actions(current) },
  ) { topBar ->
    Scaffold(
        topBar = topBar,
        bottomBar = {
          ShifterNavigationBar(
              tabs,
              current,
              onSelect = { tab ->
                scope.launch { pagerState.animateScrollToPage(tabs.indexOf(tab)) }
              },
          )
        },
    ) { padding ->
      HorizontalPager(
          state = pagerState,
          modifier = Modifier.fillMaxSize().testTag(NavigationTestTags.EVENT_TABS),
          key = { tabs[it].testTag },
          // Read from the page settled on, so a swipe that ends on the map is not cut short.
          userScrollEnabled = !tabs[pagerState.settledPage].takesHorizontalDrags,
      ) { index ->
        page(tabs[index], padding)
      }
    }
  }
}
