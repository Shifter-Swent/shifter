// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.R
import com.swent.shifter.ui.events.components.EventSwitcher
import com.swent.shifter.ui.sync.LocalPendingWrites
import com.swent.shifter.ui.sync.PendingWritesStatus
import com.swent.shifter.ui.sync.PendingWritesTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The tabs of an event as the pages of a pager, swiped between or picked in the bar (#914). */
@RunWith(AndroidJUnit4::class)
class EventTabsTest {

  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private var requested by mutableStateOf<Tab?>(null)
  private var only by mutableStateOf<Tab?>(null)
  private var leaves = 0
  private var switcher: (@Composable (Tab) -> EventSwitcher)? = null
  private var pending by mutableStateOf(PendingWritesStatus.NONE)

  /** Shows the tabs of [set], each page its label, the Overview with an action in the top bar. */
  private fun show(set: TabSet = OrganizerTabs, requestedTab: Tab? = null) {
    requested = requestedTab
    compose.setContent {
      ShifterTheme { CompositionLocalProvider(LocalPendingWrites provides pending) { Tabs(set) } }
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
      Box(Modifier.fillMaxSize().padding(padding).testTag(page(tab))) {
        Text(stringResource(tab.label))
      }
    }
  }

  private fun page(tab: Tab) = "page-${tab.testTag}"

  /** [tab] is the page on screen, and the one the bar shows. */
  private fun assertShown(tab: Tab) {
    compose.onNodeWithTag(page(tab)).assertIsDisplayed()
    compose.onNodeWithTag(tab.testTag).assertIsSelected()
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
  fun back_leavesTheEvent() {
    show(requestedTab = OrganizerTabs.Chat)
    compose.waitForIdle()

    compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    assertEquals(1, leaves)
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
  }
}
