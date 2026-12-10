// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.events.organizer.OrgaEventsContent
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class OrgaEventsContentTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val opened = mutableListOf<EventCardUi>()
  private val selectedTabs = mutableListOf<EventTab>()
  private var createClicks = 0
  private var refreshes = 0

  private fun setContent(state: MyEventsUiState) {
    composeTestRule.setContent {
      ShifterTheme {
        OrgaEventsContent(
            state = state,
            avatarInitial = "J",
            onTabSelected = { selectedTabs += it },
            onOpenEvent = { opened += it },
            onCreateEventClick = { createClicks++ },
            onAvatarClick = {},
            onRefresh = { refreshes++ },
        )
      }
    }
  }

  @Test
  @Config(qualifiers = "w360dp-h720dp")
  fun pull_onTheEventList_refreshes() {
    setContent(MyEventsUiState(upcoming = SampleMyEvents.organizer))

    composeTestRule.onNodeWithTag(MyEventsTestTags.EVENT_LIST).performTouchInput { swipeDown() }

    composeTestRule.runOnIdle { assertEquals(1, refreshes) }
  }

  @Test
  fun noEventAtAll_tellsHowToCreateOne() {
    setContent(MyEventsUiState())

    composeTestRule
        .onNodeWithTag(MyEventsTestTags.EMPTY_STATE)
        .assertTextEquals(
            "Create your first event",
            "Tap Create my event: you’ll set its teams and missions, then share its join code " +
                "with your volunteers.",
        )
  }

  @Test
  fun opening_showsTheOrganizerViewSubtitleAndItsEvents() {
    val upcoming = SampleMyEvents.organizer.filter { it.badge != EventBadge.ENDED }
    setContent(MyEventsUiState(upcoming = upcoming))

    composeTestRule.onNodeWithTag(MyEventsTestTags.ORGANIZER_SCREEN).assertIsDisplayed()
    composeTestRule.onNodeWithTag(MyEventsTestTags.SUBTITLE).assertTextEquals("Organizer View")
    composeTestRule
        .onNodeWithTag(MyEventsTestTags.statusPill("arts-festival"))
        .assertTextEquals("In preparation")
    composeTestRule
        .onNodeWithTag(MyEventsTestTags.statusPill("food-drive"))
        .assertTextEquals("Ongoing")
  }

  @Test
  fun tappingACard_opensItsEventEvenWhenEnded() {
    val past = SampleMyEvents.organizer.filter { it.badge == EventBadge.ENDED }
    setContent(MyEventsUiState(selectedTab = EventTab.PAST, past = past))

    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard("volunteer-fair")).performClick()

    // The card passes its event, name included, for the top bar of its tabs.
    assertEquals(past.filter { it.id == "volunteer-fair" }, opened)
  }

  /** Scrolls the list to the card [id], which the taller cards with a cover may push off screen. */
  private fun scrollToCard(id: String) {
    composeTestRule
        .onNodeWithTag(MyEventsTestTags.EVENT_LIST)
        .performScrollToNode(hasTestTag(MyEventsTestTags.eventCard(id)))
  }

  @Test
  fun organizerCards_haveNoActionLink() {
    val upcoming = SampleMyEvents.organizer.filter { it.badge != EventBadge.ENDED }
    setContent(MyEventsUiState(upcoming = upcoming))

    upcoming.forEach {
      scrollToCard(it.id)
      composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard(it.id)).assertIsDisplayed()
      composeTestRule.onNodeWithTag(MyEventsTestTags.eventAction(it.id)).assertDoesNotExist()
    }
  }

  @Test
  fun tabsAndButtons_reportClicks() {
    setContent(MyEventsUiState())

    composeTestRule.onNodeWithTag(MyEventsTestTags.PAST_TAB).performClick()
    composeTestRule.onNodeWithTag(MyEventsTestTags.CREATE_EVENT_BUTTON).performClick()

    assertEquals(listOf(EventTab.PAST), selectedTabs)
    assertEquals(1, createClicks)
  }
}
