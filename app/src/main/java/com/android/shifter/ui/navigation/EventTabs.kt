// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.swent.shifter.ui.components.ShifterNavigationBar
import com.swent.shifter.ui.components.ShifterNavigationBarHeight
import com.swent.shifter.ui.events.components.EventSwitcher
import com.swent.shifter.ui.events.components.EventTopBarLayout
import com.swent.shifter.ui.sync.LocalPendingWrites
import com.swent.shifter.ui.sync.PendingWritesPill
import kotlinx.coroutines.launch

/**
 * The tabs of an event, [set], as the pages of a pager: the user swipes between them, or picks one
 * in the floating bar, which shows the page on screen and scrolls to the one tapped. They sit under
 * a top bar with the event's [eventTitle], a way out of the event, and the [switcher] to the user's
 * other events. A page that takes horizontal drags itself, such as the map, keeps them: it is left
 * through the bar. A drag to the right on the first tab, which has no page on its left, swipes the
 * event away instead (#916), as Back's gesture does: both are left to the NavHost's own Back, which
 * shows the screen under the event as it goes. Above the bar, a pill says when the changes made on
 * the phone wait to be sent, as [LocalPendingWrites] tells (#1109). It floats over the page, so its
 * coming and going does not move the page's content.
 *
 * @param requestedTab a tab asked for elsewhere, such as the Map by "View on map", or null: the
 *   pager opens on it, or moves to it, then calls [onRequestShown] with it, even if a drag stopped
 *   the move, so the request is not left to be shown again later.
 * @param switcher the switcher to the user's other events, given the tab on screen so the event
 *   picked opens on it too (#1133), or null for none.
 * @param onLeave leaves the event, from the back button of the top bar.
 * @param onlyTab the only tab left to the user, or null for all: the pager is kept on it, without
 *   the floating bar nor swipes, as when only finishing the deletion of the event is left. A tab
 *   requested meanwhile is not shown.
 * @param actions the actions on the right of the top bar while a tab is shown, or null for none.
 * @param page the content of a tab, which fills the screen, given the padding that keeps it clear
 *   of the bars.
 */
@Composable
fun EventTabs(
    set: TabSet,
    eventTitle: String,
    switcher: (@Composable (Tab) -> EventSwitcher)?,
    requestedTab: Tab?,
    onRequestShown: (Tab) -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
    onlyTab: Tab? = null,
    actions: @Composable (Tab) -> (@Composable () -> Unit)? = { null },
    page: @Composable (Tab, PaddingValues) -> Unit,
) {
  val tabs = set.all
  // Opened on the tab asked for, so the Overview is not shown, nor loaded, on the way to it.
  val pagerState =
      rememberPagerState(tabs.indexOf(onlyTab ?: requestedTab).coerceAtLeast(0)) { tabs.size }
  val scope = rememberCoroutineScope()
  val requestShown by rememberUpdatedState(onRequestShown)
  LaunchedEffect(onlyTab, requestedTab) {
    val index = tabs.indexOf(onlyTab ?: requestedTab)
    try {
      // At once rather than animated, as a screen on top of the pager may be closing for it.
      if (index >= 0) pagerState.scrollToPage(index)
    } finally {
      // A tab of the other mode is left for its own pager.
      requestedTab?.takeIf { it in tabs }?.let { requestShown(it) }
    }
  }
  // Not with one tab left, where a scrolling child of the page could still hand it a drag.
  val swipeOut =
      rememberSwipeOutOfEvent(canStart = { onlyTab == null && pagerState.settledPage == 0 })
  // The page the pager is going to, so the bar follows a tap at once rather than each page passed.
  val current = tabs[pagerState.targetPage]
  EventTopBarLayout(
      eventTitle,
      onLeave,
      switcher?.invoke(current),
      modifier,
      // Keyed, as each tab gives actions of its own, from a ViewModel of its own.
      actions = key(current) { actions(current) },
  ) { topBar ->
    Box {
      Scaffold(
          topBar = topBar,
          bottomBar = {
            if (onlyTab == null)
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
            modifier =
                Modifier.fillMaxSize()
                    .onSizeChanged { swipeOut.width = it.width.toFloat() }
                    .nestedScroll(swipeOut)
                    .testTag(NavigationTestTags.EVENT_TABS),
            key = { tabs[it].testTag },
            // Read from the page settled on, so a swipe that ends on the map is not cut short.
            userScrollEnabled =
                onlyTab == null && !tabs[pagerState.settledPage].takesHorizontalDrags,
        ) { index ->
          page(tabs[index], padding)
        }
      }
      if (onlyTab == null)
          // Rises out of the bar, where an offline save already says it is kept (#1109). Over the
          // page rather than in the bottom bar, as the refusals of #1058 are, so the page's
          // padding,
          // and the Map's controls, do not jump when it comes and goes.
          PendingWritesPill(
              LocalPendingWrites.current,
              Modifier.align(Alignment.BottomCenter)
                  .navigationBarsPadding()
                  .padding(start = 16.dp, end = 16.dp, bottom = ShifterNavigationBarHeight),
          )
    }
  }
}
