// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.navigation

import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.R
import com.swent.shifter.ui.events.components.EventSwitcher
import com.swent.shifter.ui.sync.LocalPendingWrites
import com.swent.shifter.ui.sync.PendingWritesStatus
import com.swent.shifter.ui.sync.PendingWritesTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import kotlin.coroutines.cancellation.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The tabs of an event as the pages of a pager, swiped between or picked in the bar (#914), and
 * swiped away from the first (#916).
 */
@RunWith(AndroidJUnit4::class)
class EventTabsTest {

  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private var requested by mutableStateOf<Tab?>(null)
  private var only by mutableStateOf<Tab?>(null)
  private var leaves = 0
  private var switcher: (@Composable (Tab) -> EventSwitcher)? = null
  private var pending by mutableStateOf(PendingWritesStatus.NONE)
  // Whether each page scrolls sideways, as a horizontal list would.
  private var wide = false
  private var tabsShown by mutableStateOf(true)
  // What Back's handler under the tabs, the NavHost's in the app, was given.
  private var backsStarted = 0
  private var backsCompleted = 0
  private var backsCancelled = 0

  /** Shows the tabs of [set], each page its label, the Overview with an action in the top bar. */
  private fun show(set: TabSet = OrganizerTabs, requestedTab: Tab? = null) {
    requested = requestedTab
    compose.setContent {
      ShifterTheme {
        CompositionLocalProvider(LocalPendingWrites provides pending) {
          PredictiveBackHandler { events ->
            backsStarted++
            try {
              events.collect {}
              backsCompleted++
            } catch (e: CancellationException) {
              backsCancelled++
              throw e
            }
          }
          if (tabsShown) Tabs(set)
        }
      }
    }
  }

  @Composable
  private fun Tabs(set: TabSet) {
    EventTabs(
        set,
        eventTitle = "City Marathon",
        switcher = switcher,
        requestedTab = requested,
        onRequestShown = { requested = null },
        onLeave = { leaves++ },
        onlyTab = only,
        actions = { tab ->
          if (tab.label == R.string.navigation_tab_overview)
              ({ Text("Menu", Modifier.testTag(ACTION)) })
          else null
        },
    ) { tab, padding ->
      val sideways = if (wide) Modifier.horizontalScroll(rememberScrollState()) else Modifier
      Box(Modifier.fillMaxSize().padding(padding).testTag(page(tab)).then(sideways)) {
        Text(stringResource(tab.label))
        if (wide) Spacer(Modifier.width(2_000.dp))
      }
    }
  }

  private fun page(tab: Tab) = "page-${tab.testTag}"

  /** [tab] is the page on screen, and the one the bar shows. */
  private fun assertShown(tab: Tab) {
    compose.onNodeWithTag(page(tab)).assertIsDisplayed()
    compose.onNodeWithTag(tab.testTag).assertIsSelected()
  }

  /** Drags the tabs to the right from their middle, by [toFraction] of their width, in [millis]. */
  private fun drag(toFraction: Float, millis: Long) {
    compose.onNodeWithTag(NavigationTestTags.EVENT_TABS).performTouchInput {
      swipe(
          start = Offset(width * 0.1f, centerY),
          end = Offset(width * (0.1f + toFraction), centerY),
          durationMillis = millis,
      )
    }
    compose.waitForIdle()
  }

  private fun swipe(left: Boolean) {
    compose.onNodeWithTag(NavigationTestTags.EVENT_TABS).performTouchInput {
      if (left) swipeLeft() else swipeRight()
    }
    compose.waitForIdle()
  }

  @Test
  fun opening_showsTheFirstTabUnderTheEventsName() {
    show()

    assertShown(OrganizerTabs.Overview)
    compose.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals("City Marathon")
  }

  @Test
  fun swipeLeft_movesToTheNextTabAndTheBarFollows() {
    show()

    swipe(left = true)

    assertShown(OrganizerTabs.People)
  }

  @Test
  fun swipeRight_movesToThePreviousTab() {
    show(requestedTab = OrganizerTabs.People)

    swipe(left = false)

    assertShown(OrganizerTabs.Overview)
  }

  @Test
  fun tappingATab_scrollsToIt() {
    show()

    compose.onNodeWithTag(OrganizerTabs.Sharing.testTag).performClick()
    compose.waitForIdle()

    assertShown(OrganizerTabs.Sharing)
  }

  @Test
  fun onTheMap_aSwipeDoesNotChangeTheTab() {
    show(VolunteerTabs, requestedTab = VolunteerTabs.Map)

    swipe(left = true)
    assertShown(VolunteerTabs.Map)
    swipe(left = false)
    assertShown(VolunteerTabs.Map)
  }

  @Test
  fun onTheMap_theBarStillLeavesIt() {
    show(VolunteerTabs, requestedTab = VolunteerTabs.Map)

    compose.onNodeWithTag(VolunteerTabs.Chat.testTag).performClick()
    compose.waitForIdle()

    assertShown(VolunteerTabs.Chat)
  }

  @Test
  fun switcher_isGivenTheTabOnScreen() {
    val tabs = mutableListOf<Tab>()
    switcher = { tab ->
      SideEffect { tabs += tab }
      EventSwitcher(events = emptyList(), currentId = "e", onSelect = {})
    }
    show()

    compose.onNodeWithTag(OrganizerTabs.Map.testTag).performClick()
    compose.waitForIdle()

    assertEquals(OrganizerTabs.Overview, tabs.first())
    assertEquals(OrganizerTabs.Map, tabs.last())
  }

  @Test
  fun requestedTab_opensOnItThenIsCleared() {
    show(requestedTab = OrganizerTabs.Chat)

    assertShown(OrganizerTabs.Chat)
    assertNull(requested)
  }

  @Test
  fun requestedTab_whileShown_movesToIt() {
    show()

    requested = OrganizerTabs.Map
    compose.waitForIdle()

    assertShown(OrganizerTabs.Map)
    assertNull(requested)
  }

  @Test
  fun requestedTab_ofTheOtherMode_isLeftForItsPager() {
    show(OrganizerTabs)

    requested = VolunteerTabs.Chat
    compose.waitForIdle()

    assertShown(OrganizerTabs.Overview)
    assertEquals(VolunteerTabs.Chat, requested)
  }

  @Test
  fun onlyTab_keepsThePagerOnItWithoutTheBar() {
    show(requestedTab = OrganizerTabs.People)
    assertShown(OrganizerTabs.People)

    only = OrganizerTabs.Overview
    compose.waitForIdle()

    compose.onNodeWithTag(page(OrganizerTabs.Overview)).assertIsDisplayed()
    compose.onNodeWithTag(OrganizerTabs.People.testTag).assertDoesNotExist()
  }

  @Test
  fun onlyTab_aSwipeDoesNotChangeTheTab() {
    only = OrganizerTabs.Overview
    show()

    swipe(left = true)

    compose.onNodeWithTag(page(OrganizerTabs.Overview)).assertIsDisplayed()
    compose.onNodeWithTag(page(OrganizerTabs.People)).assertDoesNotExist()
  }

  @Test
  fun onlyTab_aRequestedTabIsClearedWithoutBeingShown() {
    only = OrganizerTabs.Overview
    show()

    requested = OrganizerTabs.Map
    compose.waitForIdle()

    compose.onNodeWithTag(page(OrganizerTabs.Overview)).assertIsDisplayed()
    assertNull(requested)
  }

  @Test
  fun topBarActions_areTheCurrentTabsOnly() {
    show()
    compose.onNodeWithTag(ACTION).assertIsDisplayed()

    compose.onNodeWithTag(OrganizerTabs.People.testTag).performClick()
    compose.waitForIdle()

    compose.onNodeWithTag(ACTION).assertDoesNotExist()
  }

  @Test
  fun back_isLeftToTheScreenUnder() {
    show(requestedTab = OrganizerTabs.Chat)
    compose.waitForIdle()

    compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
    compose.waitForIdle()

    assertEquals(1, backsCompleted)
    assertEquals(0, leaves)
  }

  @Test
  fun swipeRight_onTheFirstTab_pastHalfTheWidth_leavesTheEvent() {
    show()

    drag(toFraction = 0.8f, millis = SLOW)

    assertEquals(1, backsStarted)
    assertEquals(1, backsCompleted)
  }

  @Test
  fun swipeRight_onTheFirstTab_shortAndSlow_springsBack() {
    show()

    drag(toFraction = 0.3f, millis = SLOW)

    assertEquals(1, backsStarted)
    assertEquals(1, backsCancelled)
    assertEquals(0, backsCompleted)
    assertShown(OrganizerTabs.Overview)
  }

  @Test
  fun swipeRight_onTheFirstTab_flung_leavesTheEvent() {
    show()

    drag(toFraction = 0.3f, millis = FAST)

    assertEquals(1, backsCompleted)
  }

  @Test
  fun swipeRightThenBack_onTheFirstTab_staysOnIt() {
    show()

    compose.onNodeWithTag(NavigationTestTags.EVENT_TABS).performTouchInput {
      down(center)
      moveBy(Offset(width * 0.4f, 0f), delayMillis = SLOW)
      moveBy(Offset(-width * 0.6f, 0f), delayMillis = SLOW)
      up()
    }
    compose.waitForIdle()

    assertEquals(0, backsCompleted)
    assertShown(OrganizerTabs.Overview)
  }

  @Test
  fun swipeRight_onAnotherTab_movesToThePreviousTabWithoutLeaving() {
    show(requestedTab = OrganizerTabs.People)

    drag(toFraction = 0.8f, millis = SLOW)

    assertShown(OrganizerTabs.Overview)
    assertEquals(0, backsStarted)
  }

  @Test
  fun swipeRight_withOnlyATab_doesNotLeave() {
    only = OrganizerTabs.Overview
    show()

    drag(toFraction = 0.8f, millis = SLOW)

    assertEquals(0, backsStarted)
  }

  @Test
  fun swipeRight_withOnlyATabThatScrollsSideways_doesNotLeave() {
    only = OrganizerTabs.Overview
    wide = true
    show()

    drag(toFraction = 0.8f, millis = SLOW)

    assertEquals(0, backsStarted)
  }

  @Test
  fun swipeRight_cancelledMidway_springsBackAndTheNextSwipeLeaves() {
    show()
    compose.onNodeWithTag(NavigationTestTags.EVENT_TABS).performTouchInput {
      down(center)
      moveBy(Offset(width * 0.3f, 0f), delayMillis = SLOW)
      cancel()
    }
    compose.waitForIdle()

    assertEquals(1, backsCancelled)
    drag(toFraction = 0.8f, millis = SLOW)
    assertEquals(1, backsCompleted)
  }

  @Test
  fun swipeRight_whenTheTabsAreRemovedMidway_isCancelledAndTheNextSwipeLeaves() {
    show()
    compose.onNodeWithTag(NavigationTestTags.EVENT_TABS).performTouchInput {
      down(center)
      moveBy(Offset(width * 0.3f, 0f), delayMillis = SLOW)
    }
    compose.waitForIdle()

    tabsShown = false
    compose.waitForIdle()
    compose.onRoot().performTouchInput { up() }

    assertEquals(1, backsCancelled)
    tabsShown = true
    drag(toFraction = 0.8f, millis = SLOW)
    assertEquals(1, backsCompleted)
  }

  @Test
  fun backButton_leavesTheEvent() {
    show()

    compose.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()

    assertEquals(1, leaves)
  }

  @Test
  fun pendingWrites_waiting_saysItAboveTheBar() {
    pending = PendingWritesStatus.WAITING
    show()

    compose
        .onNodeWithTag(PendingWritesTestTags.PILL)
        .assertIsDisplayed()
        .assertTextEquals(text(R.string.pending_writes))
    val pill = compose.onNodeWithTag(PendingWritesTestTags.PILL).getBoundsInRoot()
    val bar = compose.onNodeWithTag(NavigationTestTags.BOTTOM_NAVIGATION_MENU).getBoundsInRoot()
    assertTrue("the pill sits above the bar", pill.bottom <= bar.top)
  }

  @Test
  fun pendingWrites_comingAndGoing_leavesThePageInPlace() {
    show()
    val before = compose.onNodeWithTag(page(OrganizerTabs.Overview)).getBoundsInRoot()

    pending = PendingWritesStatus.WAITING
    compose.waitForIdle()

    compose.onNodeWithTag(PendingWritesTestTags.PILL).assertIsDisplayed()
    assertEquals(before, compose.onNodeWithTag(page(OrganizerTabs.Overview)).getBoundsInRoot())
  }

  @Test
  fun pendingWrites_none_showsNoPill() {
    show()

    compose.onNodeWithTag(PendingWritesTestTags.PILL).assertDoesNotExist()
  }

  @Test
  fun pendingWrites_onceSent_saysSoThenLeaves() {
    pending = PendingWritesStatus.WAITING
    show()

    pending = PendingWritesStatus.SENT
    compose.waitForIdle()
    compose.onNodeWithText(text(R.string.pending_writes_sent)).assertIsDisplayed()

    pending = PendingWritesStatus.NONE
    compose.waitForIdle()
    compose.onNodeWithTag(PendingWritesTestTags.PILL).assertDoesNotExist()
  }

  @Test
  fun pendingWrites_withOnlyATab_showsNoPill() {
    pending = PendingWritesStatus.WAITING
    only = OrganizerTabs.Overview
    show()

    compose.onNodeWithTag(PendingWritesTestTags.PILL).assertDoesNotExist()
  }

  private fun text(id: Int) = compose.activity.getString(id)

  private companion object {
    const val ACTION = "action"
    /** A drag this long is let go without a fling; one this short is flung. */
    const val SLOW = 1_000L
    const val FAST = 40L
  }
}
