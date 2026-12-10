// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.events.components.EventSwitcher
import com.swent.shifter.ui.events.components.EventSwitcherTestTags
import com.swent.shifter.ui.events.components.EventTopBarLayout
import com.swent.shifter.ui.navigation.NavigationTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EventSwitcherTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private fun card(id: String, title: String, footer: EventCardFooter = EventCardFooter.VOLUNTEER) =
      EventCardUi(
          id = id,
          title = title,
          dateLabel = "Sat 14 Jun 2025",
          timeLabel = "08:00 – 14:00",
          badge = EventBadge.CONFIRMED,
          footer = footer,
      )

  private val lakeside = card("lakeside", "Lakeside festival")
  private val marathon = card("marathon", "City marathon", EventCardFooter.MANAGER)

  private val pill
    get() = composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE_BUTTON)

  private val menu
    get() = composeTestRule.onNodeWithTag(EventSwitcherTestTags.MENU)

  private val picked = mutableListOf<EventCardUi>()
  private var backs = 0

  /** Shows an event's tab, [lakeside], with the [switcher] given, or the user's two events. */
  private fun setLayout(
      switcher: EventSwitcher? =
          EventSwitcher(listOf(lakeside, marathon), lakeside.id, onSelect = { picked += it })
  ) {
    composeTestRule.setContent {
      ShifterTheme {
        EventTopBarLayout(lakeside.title, onBack = { backs++ }, switcher = switcher) { topBar ->
          Scaffold(topBar = topBar) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).testTag(CONTENT)) { Text("Overview") }
          }
        }
      }
    }
  }

  @Test
  fun layout_showsTheTitleAndTheBackToTheEvents() {
    setLayout()

    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals(lakeside.title)
    composeTestRule
        .onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON)
        .assertContentDescriptionEquals("Back to events")
        .performClick()
    assertEquals(1, backs)
    menu.assertDoesNotExist()
  }

  @Test
  fun layout_keepsTheContentBelowTheBar() {
    setLayout()

    val bar = pill.getUnclippedBoundsInRoot()
    assertTrue(composeTestRule.onNodeWithTag(CONTENT).getUnclippedBoundsInRoot().top >= bar.bottom)
  }

  @Test
  fun tappingThePill_listsTheEventsWithTheCurrentOneTicked() {
    setLayout()

    pill.assertContentDescriptionEquals("Switch event").performClick()

    menu.assertIsDisplayed()
    composeTestRule.onNodeWithText("Your events").assertIsDisplayed()
    // One event is picked among the others, so TalkBack reads its row as a radio button.
    composeTestRule
        .onNodeWithTag(EventSwitcherTestTags.event(lakeside.id))
        .assertIsSelected()
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
    composeTestRule
        .onNodeWithTag(EventSwitcherTestTags.currentMark(lakeside.id), useUnmergedTree = true)
        .assertContentDescriptionEquals("Current event")
    composeTestRule.onNodeWithTag(EventSwitcherTestTags.event(marathon.id)).assertIsNotSelected()
    composeTestRule
        .onNodeWithTag(EventSwitcherTestTags.currentMark(marathon.id), useUnmergedTree = true)
        .assertDoesNotExist()
  }

  @Test
  fun menu_showsTheDateAndTheRoleOfEachEvent() {
    setLayout()

    pill.performClick()

    composeTestRule.onNodeWithText("Sat 14 Jun 2025 · Manager").assertIsDisplayed()
    composeTestRule.onNodeWithText("Sat 14 Jun 2025 · Volunteer").assertIsDisplayed()
  }

  @Test
  fun pickingAnotherEvent_entersItAndClosesTheMenu() {
    setLayout()

    pill.performClick()
    composeTestRule.onNodeWithTag(EventSwitcherTestTags.event(marathon.id)).performClick()

    assertEquals(listOf(marathon), picked)
    menu.assertDoesNotExist()
  }

  @Test
  fun pickingTheCurrentEvent_onlyClosesTheMenu() {
    setLayout()

    pill.performClick()
    composeTestRule.onNodeWithTag(EventSwitcherTestTags.event(lakeside.id)).performClick()

    assertTrue(picked.isEmpty())
    menu.assertDoesNotExist()
  }

  @Test
  fun tappingTheVeil_closesTheMenu() {
    setLayout()
    pill.performClick()

    composeTestRule
        .onNodeWithTag(EventSwitcherTestTags.SCRIM)
        .assertContentDescriptionEquals("Close the events")
        .performClick()

    menu.assertDoesNotExist()
    composeTestRule.onNodeWithTag(EventSwitcherTestTags.SCRIM).assertDoesNotExist()
    assertTrue(picked.isEmpty())
  }

  @Test
  fun tappingThePillAgain_closesTheMenu() {
    setLayout()
    pill.performClick()

    pill.assertContentDescriptionEquals("Close the events").performClick()

    menu.assertDoesNotExist()
    pill.assertContentDescriptionEquals("Switch event")
  }

  @Test
  fun back_closesTheMenuBeforeLeaving() {
    setLayout()
    pill.performClick()
    // Lets the menu's BackHandler, enabled by the recomposition of the tap, register first.
    composeTestRule.waitForIdle()

    composeTestRule.runOnUiThread {
      composeTestRule.activity.onBackPressedDispatcher.onBackPressed()
    }

    menu.assertDoesNotExist()
    assertEquals(0, backs)
  }

  @Test
  fun menu_whileTheEventsAreFirstRead_showsASpinner() {
    setLayout(EventSwitcher(emptyList(), lakeside.id, onSelect = {}, isLoading = true))

    pill.performClick()

    composeTestRule.onNodeWithTag(EventSwitcherTestTags.LOADING).assertIsDisplayed()
    composeTestRule.onNodeWithTag(EventSwitcherTestTags.EMPTY).assertDoesNotExist()
  }

  @Test
  fun menu_withoutEvents_saysSo() {
    setLayout(EventSwitcher(emptyList(), lakeside.id, onSelect = {}))

    pill.performClick()

    composeTestRule
        .onNodeWithTag(EventSwitcherTestTags.EMPTY)
        .assertTextEquals("No upcoming events")
    composeTestRule.onNodeWithTag(EventSwitcherTestTags.LOADING).assertDoesNotExist()
  }

  @Test
  fun menu_whenTheEventsCouldNotBeRead_saysSoAndRetries() {
    var retries = 0
    setLayout(
        EventSwitcher(
            emptyList(),
            lakeside.id,
            onSelect = {},
            loadFailed = true,
            onRetry = { retries++ },
        )
    )

    pill.performClick()

    composeTestRule
        .onNodeWithTag(EventSwitcherTestTags.ERROR)
        .assertTextEquals("Could not load your events")
    composeTestRule.onNodeWithTag(EventSwitcherTestTags.EMPTY).assertDoesNotExist()
    composeTestRule
        .onNodeWithTag(EventSwitcherTestTags.RETRY)
        .assertTextEquals("Retry")
        .performClick()
    assertEquals(1, retries)
    // Retrying keeps the menu open, to show the events once they are read.
    menu.assertIsDisplayed()
  }

  @Test
  fun menu_withAnEventWithoutARole_showsItsDateAlone() {
    val declined = card("declined", "Old fair", EventCardFooter.DECLINED)
    setLayout(EventSwitcher(listOf(lakeside, declined), lakeside.id, onSelect = {}))

    pill.performClick()

    composeTestRule.onNodeWithText("Old fair").assertIsDisplayed()
    composeTestRule.onNodeWithText("Sat 14 Jun 2025").assertIsDisplayed()
  }

  @Test
  fun openMenu_hidesTheScreenBehindTheVeilFromAccessibility() {
    setLayout()
    composeTestRule.onNodeWithText("Overview").assertExists()

    pill.performClick()

    composeTestRule.onNodeWithText("Overview").assert(isHiddenFromAccessibility())
    composeTestRule.onNodeWithTag(EventSwitcherTestTags.SCRIM).performClick()
    composeTestRule.onNodeWithText("Overview").assert(!isHiddenFromAccessibility())
  }

  @Test
  fun layout_withoutASwitcher_hasNoMenuToOpen() {
    setLayout(switcher = null)

    pill.assertDoesNotExist()
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals(lakeside.title)
  }

  /** Whether the node, or one of its ancestors, is hidden from accessibility services. */
  private fun isHiddenFromAccessibility() =
      SemanticsMatcher("is hidden from accessibility") { node ->
        generateSequence(node) { it.parent }
            .any { SemanticsProperties.HideFromAccessibility in it.config }
      }

  private companion object {
    const val CONTENT = "content"
  }
}
