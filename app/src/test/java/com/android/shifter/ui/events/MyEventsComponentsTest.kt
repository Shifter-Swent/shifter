// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.event.EventType
import com.swent.shifter.ui.events.components.EmptyEventsHint
import com.swent.shifter.ui.events.components.EventCard
import com.swent.shifter.ui.events.components.EventCardAction
import com.swent.shifter.ui.events.components.EventCardActionType
import com.swent.shifter.ui.events.components.EventTabs
import com.swent.shifter.ui.events.components.MyEventsLayout
import com.swent.shifter.ui.events.components.MyEventsTopBar
import com.swent.shifter.ui.events.components.StatusAndRole
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MyEventsComponentsTest {

  @get:Rule val composeTestRule = createComposeRule()

  /** A small photo, made by Android: Compose's `ImageBitmap(...)` gives none under Robolectric. */
  private fun photo(): ImageBitmap =
      Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888).asImageBitmap()

  private fun card(id: String, badge: EventBadge, type: EventType = EventType.OTHER) =
      EventCardUi(
          id = id,
          title = "Event $id",
          dateLabel = "Sat 14 Jun 2025",
          timeLabel = "08:00 – 14:00",
          badge = badge,
          footer = EventCardFooter.VOLUNTEER,
          type = type,
      )

  @Test
  fun eventCard_showsEveryLabelAndReportsItsAction() {
    var clicks = 0
    composeTestRule.setContent {
      ShifterTheme {
        EventCard(
            card("e1", EventBadge.CONFIRMED),
            EventCardAction(EventCardActionType.WITHDRAW) { clicks++ },
        )
      }
    }

    composeTestRule.onNodeWithTag(MyEventsTestTags.statusPill("e1")).assertTextEquals("Confirmed")
    listOf("Event e1", "Sat 14 Jun 2025, 08:00 – 14:00", "Volunteer").forEach {
      composeTestRule.onNodeWithText(it).assertIsDisplayed()
    }
    composeTestRule
        .onNodeWithTag(MyEventsTestTags.eventAction("e1"))
        .assertTextEquals("Withdraw")
        .performClick()

    assertEquals(1, clicks)
  }

  @Test
  fun eventCard_withActionInProgress_disablesItAndSaysSo() {
    var clicks = 0
    composeTestRule.setContent {
      ShifterTheme {
        EventCard(
            card("e1", EventBadge.CONFIRMED),
            EventCardAction(EventCardActionType.WITHDRAW, inProgress = true) { clicks++ },
        )
      }
    }

    composeTestRule
        .onNodeWithTag(MyEventsTestTags.eventAction("e1"))
        .assertIsNotEnabled()
        .assertContentDescriptionEquals("Withdrawing…")
        .performClick()

    assertEquals(0, clicks)
  }

  @Test
  fun eventCard_withoutAction_hidesTheLink() {
    composeTestRule.setContent { ShifterTheme { EventCard(card("e1", EventBadge.ENDED), null) } }

    composeTestRule.onNodeWithTag(MyEventsTestTags.eventAction("e1")).assertDoesNotExist()
  }

  @Test
  fun eventCard_showsTheCoverOfItsTypeAboveTheTitle() {
    composeTestRule.setContent {
      ShifterTheme { EventCard(card("e1", EventBadge.CONFIRMED, EventType.MARKET), null) }
    }

    val cover =
        composeTestRule
            .onNodeWithTag(MyEventsTestTags.eventCover("e1"))
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
    composeTestRule.onNodeWithTag(MyEventsTestTags.coverType("e1")).assertTextEquals("Market")
    val title = composeTestRule.onNodeWithText("Event e1").fetchSemanticsNode().boundsInRoot
    assertTrue(cover.bottom <= title.top)
  }

  @Test
  fun eventCard_withAPhoto_showsItAboveTheTitleWithTheTypeStillNamed() {
    composeTestRule.setContent {
      ShifterTheme {
        EventCard(
            card("e1", EventBadge.CONFIRMED, EventType.MARKET).copy(hasCover = true),
            null,
            cover = photo(),
        )
      }
    }

    val photo =
        composeTestRule
            .onNodeWithTag(MyEventsTestTags.coverPhoto("e1"))
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
    composeTestRule.onNodeWithTag(MyEventsTestTags.coverType("e1")).assertTextEquals("Market")
    val title = composeTestRule.onNodeWithText("Event e1").fetchSemanticsNode().boundsInRoot
    assertTrue(photo.bottom <= title.top)
  }

  @Test
  fun eventCard_withoutItsPhoto_showsTheDefaultCover() {
    // A card with a cover whose photo is loading, failed or offline and never seen.
    composeTestRule.setContent {
      ShifterTheme {
        EventCard(card("e1", EventBadge.CONFIRMED, EventType.MARKET).copy(hasCover = true), null)
      }
    }

    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCover("e1")).assertIsDisplayed()
    composeTestRule.onNodeWithTag(MyEventsTestTags.coverPhoto("e1")).assertDoesNotExist()
    composeTestRule.onNodeWithTag(MyEventsTestTags.coverType("e1")).assertTextEquals("Market")
  }

  @Test
  fun layout_showsThePhotoOfEachCardThatHasOneRead() {
    val withPhoto = card("withPhoto", EventBadge.CONFIRMED).copy(hasCover = true)
    val notRead = card("notRead", EventBadge.CONFIRMED).copy(hasCover = true)
    setLayout(
        MyEventsUiState(
            upcoming = listOf(withPhoto, notRead),
            covers = mapOf(withPhoto.id to photo()),
        )
    )

    composeTestRule.onNodeWithTag(MyEventsTestTags.coverPhoto(withPhoto.id)).assertIsDisplayed()
    composeTestRule.onNodeWithTag(MyEventsTestTags.coverPhoto(notRead.id)).assertDoesNotExist()
  }

  @Test
  fun eventCard_namesEveryTypeOnItsCover() {
    composeTestRule.setContent {
      ShifterTheme {
        Column {
          EventType.entries.forEach { EventCard(card(it.name, EventBadge.ENDED, it), null) }
        }
      }
    }

    EventType.entries.forEach {
      composeTestRule
          .onNodeWithTag(MyEventsTestTags.coverType(it.name))
          .assertTextEquals(TYPE_LABELS.getValue(it))
    }
  }

  @Test
  fun statusAndRole_namesEveryBadgeAndRole() {
    composeTestRule.setContent {
      ShifterTheme {
        Column {
          EventBadge.entries.forEach {
            StatusAndRole(
                it,
                EventCardFooter.MANAGER,
                statusModifier = Modifier.testTag("status_${it.name}"),
            )
          }
        }
      }
    }

    EventBadge.entries.forEach {
      composeTestRule.onNodeWithTag("status_${it.name}").assertTextEquals(BADGE_LABELS.getValue(it))
    }
    composeTestRule.onAllNodesWithText("Manager").assertCountEquals(EventBadge.entries.size)
  }

  @Test
  fun statusAndRole_onADeclinedApplication_namesNoRole() {
    composeTestRule.setContent {
      ShifterTheme {
        StatusAndRole(
            EventBadge.REJECTED,
            EventCardFooter.DECLINED,
            modifier = Modifier.testTag("footer"),
        )
      }
    }

    composeTestRule.onNodeWithText("Rejected").assertIsDisplayed()
    composeTestRule.onNodeWithText("Volunteer").assertDoesNotExist()
    composeTestRule.onNodeWithText("·").assertDoesNotExist()
  }

  @Test
  fun dimsCover_onlyForARejectedApplicationADeletedEventOrAnEventThatIsOver() {
    assertEquals(
        setOf(EventBadge.REJECTED, EventBadge.DELETED, EventBadge.ENDED),
        EventBadge.entries.filter { it.dimsCover }.toSet(),
    )
  }

  @Test
  fun withdrawConsequence_followsTheApplicationAndTheRole() {
    assertEquals(
        WithdrawConsequence.CANCEL_APPLICATION,
        card("e1", EventBadge.PENDING_APPROVAL).withdrawConsequence,
    )
    assertEquals(WithdrawConsequence.LEAVE, card("e1", EventBadge.CONFIRMED).withdrawConsequence)
    assertEquals(
        WithdrawConsequence.LEAVE_AS_MANAGER,
        card("e1", EventBadge.CONFIRMED).copy(footer = EventCardFooter.MANAGER).withdrawConsequence,
    )
  }

  @Test
  fun withdrawConsequence_ofARejectedOrEndedEvent_isNone() {
    // The rules refuse both: there is nothing to confirm.
    for (badge in EventBadge.entries - EventBadge.PENDING_APPROVAL - EventBadge.CONFIRMED) {
      assertEquals(null, card("e1", badge).withdrawConsequence)
    }
  }

  @Test
  fun eventCard_buttonsHaveTheMinimumTouchSize() {
    composeTestRule.setContent {
      ShifterTheme {
        EventCard(
            card("e1", EventBadge.PENDING_APPROVAL),
            EventCardAction(EventCardActionType.WITHDRAW) {},
            onChangeShifts = {},
        )
      }
    }

    listOf(MyEventsTestTags.eventAction("e1"), MyEventsTestTags.changeShifts("e1")).forEach {
      composeTestRule.onNodeWithTag(it).assertHeightIsAtLeast(48.dp)
    }
  }

  @Test
  fun topBar_showsTheOptionalSubtitleAndReportsAvatarClicks() {
    var avatarClicks = 0
    composeTestRule.setContent {
      ShifterTheme {
        MyEventsTopBar(
            avatarInitial = "J",
            onAvatarClick = { avatarClicks++ },
            subtitle = "Organizer View",
        )
      }
    }

    composeTestRule.onNodeWithTag(MyEventsTestTags.TITLE).assertTextEquals("My Events")
    composeTestRule.onNodeWithTag(MyEventsTestTags.SUBTITLE).assertTextEquals("Organizer View")
    composeTestRule.onNodeWithTag(MyEventsTestTags.AVATAR).performClick()

    assertEquals(1, avatarClicks)
  }

  @Test
  fun topBar_withoutSubtitle_showsOnlyTheTitle() {
    composeTestRule.setContent {
      ShifterTheme { MyEventsTopBar(avatarInitial = "J", onAvatarClick = {}) }
    }

    composeTestRule.onNodeWithTag(MyEventsTestTags.SUBTITLE).assertDoesNotExist()
  }

  @Test
  fun eventTabs_markTheSelectedTabAndReportClicks() {
    val selected = mutableListOf<EventTab>()
    composeTestRule.setContent {
      ShifterTheme { EventTabs(selected = EventTab.UPCOMING, onSelect = { selected += it }) }
    }

    composeTestRule.onNodeWithTag(MyEventsTestTags.UPCOMING_TAB).assertIsSelected()
    composeTestRule.onNodeWithTag(MyEventsTestTags.PAST_TAB).assertIsNotSelected().performClick()
    composeTestRule.onNodeWithTag(MyEventsTestTags.UPCOMING_TAB).performClick()

    assertEquals(listOf(EventTab.PAST, EventTab.UPCOMING), selected)
  }

  @Test
  fun eventTabs_shareTheRowAndAreCentered() {
    composeTestRule.setContent {
      ShifterTheme { EventTabs(selected = EventTab.UPCOMING, onSelect = {}) }
    }

    val row = composeTestRule.onRoot().getBoundsInRoot()
    val upcoming = composeTestRule.onNodeWithTag(MyEventsTestTags.UPCOMING_TAB).getBoundsInRoot()
    val past = composeTestRule.onNodeWithTag(MyEventsTestTags.PAST_TAB).getBoundsInRoot()
    // Within 1 dp, as the row splits its width in whole pixels.
    val tolerance = 1.dp.value
    assertEquals(upcoming.width.value, past.width.value, tolerance)
    // Filling the row: only its 24 dp padding is left on the side.
    assertEquals(24f, (upcoming.left - row.left).value, tolerance)
    assertEquals((upcoming.left - row.left).value, (row.right - past.right).value, tolerance)
    // Side by side, with no gap between them.
    assertEquals(upcoming.right.value, past.left.value, tolerance)
  }

  private fun setLayout(state: MyEventsUiState, onRefresh: () -> Unit = {}) {
    composeTestRule.setContent {
      ShifterTheme {
        MyEventsLayout(
            state = state,
            avatarInitial = "J",
            onTabSelected = {},
            onAvatarClick = {},
            emptyHint = EmptyEventsHint.VOLUNTEER,
            cardAction = { EventCardAction(EventCardActionType.WITHDRAW) {} },
            onRefresh = onRefresh,
        ) {
          Text("Floating", Modifier.testTag("floating"))
        }
      }
    }
  }

  @Test
  fun layout_showsTheCardsOfTheSelectedTabAndTheFloatingContent() {
    setLayout(
        MyEventsUiState(
            selectedTab = EventTab.PAST,
            upcoming = listOf(card("upcoming", EventBadge.CONFIRMED)),
            past = listOf(card("past", EventBadge.ENDED)),
        )
    )

    composeTestRule.onNodeWithTag(MyEventsTestTags.PAST_TAB).assertIsSelected()
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard("past")).assertExists()
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventAction("past")).assertTextEquals("Withdraw")
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard("upcoming")).assertDoesNotExist()
    composeTestRule.onNodeWithTag("floating").assertIsDisplayed()
  }

  @Test
  fun layout_showsLoadingWhileThereIsNothingToShowYet() {
    setLayout(MyEventsUiState(isLoading = true))

    composeTestRule.onNodeWithTag(MyEventsTestTags.LOADING).assertExists()
    composeTestRule.onNodeWithTag(MyEventsTestTags.EVENT_LIST).assertDoesNotExist()
  }

  @Test
  fun layout_keepsTheCardsWhileReloading() {
    setLayout(
        MyEventsUiState(upcoming = listOf(card("e1", EventBadge.CONFIRMED)), isLoading = true)
    )

    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard("e1")).assertExists()
    composeTestRule.onNodeWithTag(MyEventsTestTags.LOADING).assertDoesNotExist()
  }

  @Test
  fun layout_whenLoadingFailed_showsTheErrorAndRetryReloads() {
    var reloads = 0
    setLayout(MyEventsUiState(loadFailed = true), onRefresh = { reloads++ })

    composeTestRule
        .onNodeWithTag(MyEventsTestTags.ERROR)
        .assertTextEquals("Could not load your events")
    // Never the gray message of an empty list.
    composeTestRule.onNodeWithTag(MyEventsTestTags.EMPTY_STATE).assertDoesNotExist()
    composeTestRule.onNodeWithTag(MyEventsTestTags.RETRY).performClick()

    composeTestRule.runOnIdle { assertEquals(1, reloads) }
  }

  @Test
  fun layout_whenAReloadFailedAndAnotherRuns_disablesRetry() {
    setLayout(
        MyEventsUiState(
            upcoming = listOf(card("e1", EventBadge.CONFIRMED)),
            loadFailed = true,
            isLoading = true,
        )
    )

    composeTestRule.onNodeWithTag(MyEventsTestTags.ERROR).assertIsDisplayed()
    composeTestRule.onNodeWithTag(MyEventsTestTags.RETRY).assertIsNotEnabled()
  }

  @Test
  fun eventCard_showsTheLabelOfEveryFooterAndAction() {
    composeTestRule.setContent {
      ShifterTheme {
        Column {
          EventCard(
              card("organizer", EventBadge.ONGOING).copy(footer = EventCardFooter.ORGANIZER),
              EventCardAction(EventCardActionType.WITHDRAW) {},
          )
          EventCard(
              card("pending", EventBadge.PENDING_APPROVAL)
                  .copy(footer = EventCardFooter.AWAITING_APPROVAL),
              null,
          )
        }
      }
    }

    composeTestRule.onNodeWithText("Organizer").assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(MyEventsTestTags.eventAction("organizer"))
        .assertTextEquals("Withdraw")
    composeTestRule
        .onNodeWithTag(MyEventsTestTags.statusPill("pending"))
        .assertTextEquals("Pending")
    composeTestRule.onNodeWithText("Volunteer").assertIsDisplayed()
  }

  private companion object {
    val TYPE_LABELS =
        mapOf(
            EventType.MUSIC to "Music",
            EventType.MARKET to "Market",
            EventType.NATURE to "Nature",
            EventType.FOOD to "Food",
            EventType.SPORT to "Sport",
            EventType.PARTY to "Party",
            EventType.OTHER to "Other",
        )

    val BADGE_LABELS =
        mapOf(
            EventBadge.CONFIRMED to "Confirmed",
            EventBadge.PENDING_APPROVAL to "Pending",
            EventBadge.REJECTED to "Rejected",
            EventBadge.IN_PREPARATION to "In preparation",
            EventBadge.ONGOING to "Ongoing",
            EventBadge.ENDED to "Ended",
            EventBadge.DELETED to "Deleted by the organizer",
        )
  }
}
