// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyChild
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatContentTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val drafts = mutableListOf<String>()
  private var sends = 0
  private var retries = 0
  private val announcementChanges = mutableListOf<Boolean>()
  private val opened = mutableListOf<String>()
  private var dismissals = 0
  private var askedToReport = 0
  private var askedToBlock = 0
  private var blocks = 0
  private val unblocked = mutableListOf<String>()
  private val noticesShown = mutableListOf<ChatNotice>()
  private val bottomChanges = mutableListOf<Boolean>()

  private val state = mutableStateOf(ChatUiState())

  /** Shows [initial], which the test can then change through [state]. */
  private fun setContent(initial: ChatUiState) {
    state.value = initial
    composeTestRule.setContent {
      ShifterTheme {
        ChatContent(
            state = state.value,
            onDraftChange = { drafts += it },
            onSend = { sends++ },
            onRetry = { retries++ },
            onAnnouncementChange = { announcementChanges += it },
            eventName = "Summer Festival",
            onBottomVisibleChange = { bottomChanges += it },
            actions =
                MessageActionCallbacks(
                    onOpen = { opened += it },
                    onDismiss = { dismissals++ },
                    onAskToReport = { askedToReport++ },
                    onAskToBlock = { askedToBlock++ },
                    onBlock = { blocks++ },
                    onUnblock = { unblocked += it },
                    onNoticeShown = { noticesShown += it },
                ),
            channelName = "Bar",
            zone = ZoneOffset.UTC,
            today = TODAY,
        )
      }
    }
  }

  private fun tag(tag: String) = composeTestRule.onNodeWithTag(tag)

  /** Shows Alice's message, with [action] open on it or [notice] to show. */
  private fun showWith(action: MessageAction? = null, notice: ChatNotice? = null) =
      setContent(ChatUiState(messages = SHOWN, isLoading = false, action = action, notice = notice))

  @Test
  fun loading_showsTheSpinner() {
    setContent(ChatUiState(isLoading = true))

    tag(ChatTestTags.LOADING).assertIsDisplayed()
  }

  @Test
  fun emptyChannel_showsNoMessagesYet() {
    setContent(ChatUiState(isLoading = false))

    tag(ChatTestTags.EMPTY).assertIsDisplayed()
  }

  @Test
  fun error_retry_callsOnRetry() {
    setContent(ChatUiState(isLoading = false, error = ChatError.OFFLINE))

    tag(ChatTestTags.ERROR).assertIsDisplayed()
    tag(ChatTestTags.RETRY_BUTTON).performClick()

    assertEquals(1, retries)
  }

  @Test
  fun notAllowed_showsTheErrorWithoutRetry() {
    setContent(ChatUiState(isLoading = false, error = ChatError.NOT_ALLOWED))

    tag(ChatTestTags.ERROR).assert(hasText("no longer have access", substring = true))
    tag(ChatTestTags.RETRY_BUTTON).assertDoesNotExist()
  }

  @Test
  fun messages_showTheSenderTheTextAndTheTime() {
    setContent(ChatUiState(isLoading = false, messages = listOf(FROM_ALICE, UNNAMED, MINE)))

    tag(ChatTestTags.message("1")).assert(hasText("Alice", substring = true))
    tag(ChatTestTags.message("1")).assert(hasText("Hello", substring = true))
    tag(ChatTestTags.message("1")).assert(hasText("09:30", substring = true))
    tag(ChatTestTags.message("2")).assert(hasText("Unnamed member", substring = true))
    tag(ChatTestTags.message("3")).assert(hasText("Hi", substring = true))
    tag(ChatTestTags.message("3")).assert(hasText("Liam", substring = true).not())
  }

  @Test
  fun messagesOfSeveralDays_areSplitByTheirDayChips() {
    val older = FROM_ALICE.copy(id = "0", sentAt = AT.minusSeconds(3 * 86_400))
    val yesterday = FROM_ALICE.copy(id = "5", sentAt = AT.minusSeconds(86_400))
    val lastYear = FROM_ALICE.copy(id = "6", sentAt = AT.minusSeconds(400 * 86_400))
    setContent(
        ChatUiState(
            isLoading = false,
            messages = listOf(lastYear, older, yesterday, FROM_ALICE),
        )
    )

    // Scrolled to first, since the list composes only the rows on screen.
    fun chip(day: LocalDate): SemanticsNodeInteraction {
      tag(ChatTestTags.MESSAGES).performScrollToNode(hasTestTag(ChatTestTags.day(day)))
      return tag(ChatTestTags.day(day))
    }

    chip(TODAY).assert(hasText("Today"))
    chip(TODAY.minusDays(1)).assert(hasText("Yesterday"))
    chip(TODAY.minusDays(3)).assert(hasText("17 Jun"))
    chip(TODAY.minusDays(400)).assert(hasText("16 May 2026"))
  }

  @Test
  fun longRunOfAnEarlierDay_keepsItsChipOnScreenAtTheBottom() {
    val earlier = numbered(0..39).map { it.copy(sentAt = AT.minusSeconds(3 * 86_400)) }
    setContent(ChatUiState(isLoading = false, messages = earlier))

    // The list opens on the last message, far below the first one of that day.
    tag(ChatTestTags.message("39")).assertIsDisplayed()
    tag(ChatTestTags.message("0")).assertDoesNotExist()
    tag(ChatTestTags.day(TODAY.minusDays(3))).assertIsDisplayed()
  }

  @Test
  fun messageOfAnotherDay_showsOnlyItsTime() {
    val yesterday = FROM_ALICE.copy(sentAt = AT.minusSeconds(86_400))
    setContent(ChatUiState(isLoading = false, messages = listOf(yesterday)))

    tag(ChatTestTags.message("1")).assert(hasText("09:30"))
    tag(ChatTestTags.message("1")).assert(hasText("Jun", substring = true).not())
  }

  @Test
  fun group_showsTheNameOnlyOnItsFirstBubble() {
    setContent(ChatUiState(isLoading = false, messages = numbered(0..2)))

    tag(ChatTestTags.message("0")).assert(hasText("Alice", substring = true))
    tag(ChatTestTags.message("1")).assert(hasText("Alice", substring = true).not())
    tag(ChatTestTags.message("2")).assert(hasText("Alice", substring = true).not())
  }

  @Test
  fun group_namesTheSenderToTalkBackOnEachBubble() {
    setContent(ChatUiState(isLoading = false, messages = numbered(0..2)))

    // The first bubble reads its visible name, so it is not described a second time.
    tag(ChatTestTags.message("0")).assert(hasContentDescription("Alice").not())
    tag(ChatTestTags.message("1")).assert(hasContentDescription("Alice"))
    tag(ChatTestTags.message("2")).assert(hasContentDescription("Alice"))
  }

  @Test
  fun ownMessage_isDescribedAsYoursToTalkBack() {
    setContent(ChatUiState(isLoading = false, messages = listOf(MINE)))

    tag(ChatTestTags.message("3")).assert(hasContentDescription("You"))
  }

  @Test
  fun group_showsTheTimeOnlyOnItsLastBubble() {
    setContent(ChatUiState(isLoading = false, messages = numbered(0..2)))

    tag(ChatTestTags.message("0")).assert(hasText("09:30", substring = true).not())
    tag(ChatTestTags.message("1")).assert(hasText("09:30", substring = true).not())
    tag(ChatTestTags.message("2")).assert(hasText("09:30", substring = true))
  }

  @Test
  fun nextMinute_startsAGroupWithItsOwnTime() {
    val later = FROM_ALICE.copy(id = "5", sentAt = AT.plusSeconds(60))
    setContent(ChatUiState(isLoading = false, messages = listOf(FROM_ALICE, later)))

    tag(ChatTestTags.message(FROM_ALICE.id)).assert(hasText("09:30", substring = true))
    tag(ChatTestTags.message(later.id))
        .assert(hasText("Alice", substring = true))
        .assert(hasText("09:31", substring = true))
  }

  @Test
  fun sameName_fromAnotherMember_startsAGroup() {
    val other = FROM_ALICE.copy(id = "5", senderId = "alice2")
    setContent(ChatUiState(isLoading = false, messages = listOf(FROM_ALICE, other)))

    tag(ChatTestTags.message("5")).assert(hasText("Alice", substring = true))
  }

  @Test
  fun pendingMessage_showsSending() {
    setContent(
        ChatUiState(
            isLoading = false,
            messages = listOf(MINE.copy(id = "4", sentAt = null, isPending = true)),
        )
    )

    // Inside the message, which is read as one node.
    composeTestRule
        .onNodeWithTag(ChatTestTags.pending("4"), useUnmergedTree = true)
        .assertIsDisplayed()
  }

  @Test
  fun send_withBlankDraft_isDisabled() {
    setContent(ChatUiState(isLoading = false, draft = "  "))

    tag(ChatTestTags.SEND_BUTTON).assertIsNotEnabled()
  }

  @Test
  fun send_whenAccessIsLost_isDisabled() {
    setContent(ChatUiState(isLoading = false, error = ChatError.NOT_ALLOWED, draft = "On my way"))

    tag(ChatTestTags.SEND_BUTTON).assertIsNotEnabled()
  }

  @Test
  fun send_withADraft_callsOnSend() {
    setContent(ChatUiState(isLoading = false, draft = "On my way"))

    tag(ChatTestTags.SEND_BUTTON).assertIsEnabled().performClick()

    assertEquals(1, sends)
  }

  @Test
  fun typing_callsOnDraftChange() {
    setContent(ChatUiState(isLoading = false))

    tag(ChatTestTags.INPUT).performTextInput("Hi")

    assertEquals(listOf("Hi"), drafts)
  }

  @Test
  fun sendFailed_showsTheErrorAndKeepsTheDraft() {
    setContent(ChatUiState(isLoading = false, draft = "Hi", sendFailed = true))

    tag(ChatTestTags.SEND_FAILED).assertIsDisplayed()
    tag(ChatTestTags.ANNOUNCEMENT_REFUSED).assertDoesNotExist()
    tag(ChatTestTags.INPUT).assert(hasText("Hi"))
  }

  @Test
  fun error_withMessagesShown_keepsThemAndOffersRetry() {
    setContent(ChatUiState(isLoading = false, error = ChatError.OFFLINE, messages = SHOWN))

    tag(ChatTestTags.message("1")).assertIsDisplayed()
    tag(ChatTestTags.ERROR).assertIsDisplayed()
    tag(ChatTestTags.RETRY_BUTTON).performClick()

    assertEquals(1, retries)
  }

  @Test
  fun reload_withMessagesShown_keepsThemInsteadOfTheSpinner() {
    setContent(ChatUiState(isLoading = true, messages = SHOWN))

    tag(ChatTestTags.message("1")).assertIsDisplayed()
    tag(ChatTestTags.LOADING).assertDoesNotExist()
  }

  @Test
  fun notAllowed_withMessages_hidesThem() {
    setContent(ChatUiState(isLoading = false, error = ChatError.NOT_ALLOWED, messages = SHOWN))

    tag(ChatTestTags.ERROR).assertIsDisplayed()
    tag(ChatTestTags.message("1")).assertDoesNotExist()
  }

  @Test
  fun newMessage_inAFullChannel_isFollowed() {
    val full = numbered(0 until 100)
    setContent(ChatUiState(isLoading = false, messages = full))

    // The oldest leaves as the newest arrives: the count stays the same.
    state.value = state.value.copy(messages = full.drop(1) + numbered(100..100))

    tag(ChatTestTags.message("100")).assertIsDisplayed()
  }

  @Test
  fun newMessage_whileReadingOlderOnes_doesNotScroll() {
    val messages = numbered(0 until 50)
    setContent(ChatUiState(isLoading = false, messages = messages))
    tag(ChatTestTags.MESSAGES).performScrollToIndex(0)

    state.value = state.value.copy(messages = messages + numbered(50..50))

    tag(ChatTestTags.message("0")).assertIsDisplayed()
    tag(ChatTestTags.message("50")).assertIsNotDisplayed()
  }

  @Test
  fun ownMessage_whileReadingOlderOnes_isFollowed() {
    val messages = numbered(0 until 50)
    setContent(ChatUiState(isLoading = false, messages = messages))
    tag(ChatTestTags.MESSAGES).performScrollToIndex(0)

    state.value =
        state.value.copy(
            messages = messages + MINE.copy(id = "mine", sentAt = null, isPending = true)
        )

    tag(ChatTestTags.message("mine")).assertIsDisplayed()
  }

  /** 50 messages from Alice, the first [read] of them sent before [READ_UP_TO]. */
  private fun withUnread(read: Int) =
      numbered(0 until read).map { it.copy(sentAt = READ_UP_TO.minusSeconds(60)) } +
          numbered(read until 50)

  @Test
  fun unreadDivider_showsTheCountOfUnreadMessages() {
    setContent(
        ChatUiState(
            isLoading = false,
            messages = withUnread(47),
            readUpTo = READ_UP_TO,
            unreadOnOpen = 3,
        )
    )

    tag(ChatTestTags.UNREAD_DIVIDER).assertIsDisplayed().assert(hasText("3 unread messages"))
  }

  @Test
  fun open_onALongListWithUnreadMessages_showsTheDividerRatherThanTheBottom() {
    setContent(
        ChatUiState(
            isLoading = false,
            messages = withUnread(10),
            readUpTo = READ_UP_TO,
            unreadOnOpen = 40,
        )
    )

    tag(ChatTestTags.UNREAD_DIVIDER).assertIsDisplayed().assert(hasText("40 unread messages"))
    tag(ChatTestTags.message("10")).assertIsDisplayed()
    tag(ChatTestTags.message("49")).assertIsNotDisplayed()
    assertEquals(false, bottomChanges.last())
  }

  @Test
  fun scrollToTheBottom_afterOpeningOnTheDivider_saysTheBottomIsVisible() {
    setContent(
        ChatUiState(
            isLoading = false,
            messages = withUnread(10),
            readUpTo = READ_UP_TO,
            unreadOnOpen = 40,
        )
    )

    tag(ChatTestTags.MESSAGES).performScrollToNode(hasTestTag(ChatTestTags.message("49")))

    composeTestRule.waitForIdle()
    assertEquals(true, bottomChanges.last())
  }

  @Test
  fun open_withTheMarkerReadAfterTheMessages_movesUpToTheDivider() {
    setContent(ChatUiState(isLoading = false, messages = withUnread(10)))
    tag(ChatTestTags.message("49")).assertIsDisplayed()

    assertEquals(true, bottomChanges.last())

    state.value = state.value.copy(readUpTo = READ_UP_TO, unreadOnOpen = 40)

    tag(ChatTestTags.UNREAD_DIVIDER).assertIsDisplayed()
    tag(ChatTestTags.message("49")).assertIsNotDisplayed()
    assertEquals(false, bottomChanges.last())
  }

  @Test
  fun newMessage_belowTheDivider_leavesItInPlace() {
    val messages = withUnread(10)
    setContent(
        ChatUiState(
            isLoading = false,
            messages = messages,
            readUpTo = READ_UP_TO,
            unreadOnOpen = 40,
        )
    )

    state.value = state.value.copy(messages = messages + numbered(50..50))

    tag(ChatTestTags.UNREAD_DIVIDER).assertIsDisplayed().assert(hasText("40 unread messages"))
    tag(ChatTestTags.message("50")).assertIsNotDisplayed()
  }

  @Test
  fun open_withNothingUnread_showsNoDividerAndTheBottom() {
    setContent(
        ChatUiState(
            isLoading = false,
            messages = withUnread(50),
            readUpTo = READ_UP_TO,
            unreadOnOpen = 0,
        )
    )

    tag(ChatTestTags.UNREAD_DIVIDER).assertDoesNotExist()
    tag(ChatTestTags.message("49")).assertIsDisplayed()
    assertEquals(true, bottomChanges.last())
  }

  @Test
  fun scrollToBottom_atTheBottom_isHidden() {
    setContent(ChatUiState(isLoading = false, messages = numbered(0 until 50)))

    tag(ChatTestTags.message("49")).assertIsDisplayed()
    tag(ChatTestTags.SCROLL_TO_BOTTOM).assertDoesNotExist()
    assertEquals(true, bottomChanges.last())
  }

  @Test
  fun scrollToBottom_whenScrolledUp_showsWithoutACount() {
    setContent(ChatUiState(isLoading = false, messages = numbered(0 until 50)))

    tag(ChatTestTags.MESSAGES).performScrollToIndex(0)

    tag(ChatTestTags.SCROLL_TO_BOTTOM)
        .assertIsDisplayed()
        .assert(hasContentDescription("Scroll to the latest messages"))
    tag(ChatTestTags.SCROLL_TO_BOTTOM_COUNT).assertDoesNotExist()
    assertEquals(false, bottomChanges.last())
  }

  @Test
  fun scrollToBottom_countsOnlyTheNewMessagesFromOthers() {
    val messages = numbered(0 until 50)
    setContent(ChatUiState(isLoading = false, messages = messages))
    tag(ChatTestTags.MESSAGES).performScrollToIndex(0)

    // The user's own message, sent from another phone, is listed before the others' new ones, so
    // it is not the latest and the list does not follow it.
    val mine = MINE.copy(id = "mine")
    val removed = numbered(52..52).single().copy(isRemoved = true)
    state.value = state.value.copy(messages = messages + mine + numbered(50..51) + removed)

    tag(ChatTestTags.SCROLL_TO_BOTTOM_COUNT).assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(ChatTestTags.SCROLL_TO_BOTTOM_COUNT, useUnmergedTree = true)
        .onChild()
        .assertTextEquals("2")
    tag(ChatTestTags.SCROLL_TO_BOTTOM)
        .assert(hasContentDescription("2 new messages. Scroll to the latest messages"))
  }

  @Test
  fun scrollToBottom_tap_scrollsToTheLatestMessageAndHides() {
    val messages = numbered(0 until 50)
    setContent(ChatUiState(isLoading = false, messages = messages))
    tag(ChatTestTags.MESSAGES).performScrollToIndex(0)
    state.value = state.value.copy(messages = messages + numbered(50..50))

    tag(ChatTestTags.SCROLL_TO_BOTTOM).performClick()

    tag(ChatTestTags.message("50")).assertIsDisplayed()
    tag(ChatTestTags.SCROLL_TO_BOTTOM).assertDoesNotExist()
    assertTrue(false in bottomChanges)
    assertEquals(true, bottomChanges.last())
  }

  @Test
  fun scrollToBottom_whenScrolledBackDown_hidesAndForgetsTheCount() {
    val messages = numbered(0 until 50)
    setContent(ChatUiState(isLoading = false, messages = messages))
    tag(ChatTestTags.MESSAGES).performScrollToIndex(0)
    state.value = state.value.copy(messages = messages + numbered(50..50))
    tag(ChatTestTags.SCROLL_TO_BOTTOM_COUNT).assertIsDisplayed()

    tag(ChatTestTags.MESSAGES).performScrollToIndex(51)
    tag(ChatTestTags.SCROLL_TO_BOTTOM).assertDoesNotExist()
    tag(ChatTestTags.MESSAGES).performScrollToIndex(0)

    tag(ChatTestTags.SCROLL_TO_BOTTOM).assertIsDisplayed()
    tag(ChatTestTags.SCROLL_TO_BOTTOM_COUNT).assertDoesNotExist()
  }

  // Guards a transient: the pending id leaves the list before the confirmed one is followed.
  @Test
  fun scrollToBottom_whenTheUsersMessageIsConfirmedUnderItsId_staysHidden() {
    val messages = numbered(0 until 50)
    val pending = MINE.copy(id = "sending_1", sentAt = null, isPending = true)
    setContent(ChatUiState(isLoading = false, messages = messages + pending))
    composeTestRule.waitForIdle()
    bottomChanges.clear()

    state.value = state.value.copy(messages = messages + MINE.copy(id = "mine"))

    tag(ChatTestTags.message("mine")).assertIsDisplayed()
    tag(ChatTestTags.SCROLL_TO_BOTTOM).assertDoesNotExist()
    assertTrue(false !in bottomChanges)
  }

  @Test
  fun announcement_showsTheCardWithItsAuthor() {
    setContent(ChatUiState(isLoading = false, messages = listOf(ANNOUNCEMENT, FROM_ALICE)))

    composeTestRule
        .onNodeWithTag(ChatTestTags.announcementTag(ANNOUNCEMENT.id), useUnmergedTree = true)
        .assertIsDisplayed()
        .assert(hasAnyChild(hasText("Alice")))
    tag(ChatTestTags.message(ANNOUNCEMENT.id))
        .assert(hasContentDescription("Announcement"))
        .assert(hasText("Gates open at 9:00"))
        .assert(hasText("09:30"))
  }

  @Test
  fun announcement_isWiderThanABubble() {
    // A text long enough for the bubble to reach its widest.
    val long = MINE.copy(id = "long", text = "Gates open at 9:00. ".repeat(10))
    setContent(ChatUiState(isLoading = false, messages = listOf(ANNOUNCEMENT, long)))

    val card = tag(ChatTestTags.message(ANNOUNCEMENT.id)).getBoundsInRoot()
    val bubble = tag(ChatTestTags.message(long.id)).getBoundsInRoot()
    assertTrue(card.width > bubble.width)
  }

  @Test
  fun ownAnnouncement_sitsOnTheRight() {
    val mine = ANNOUNCEMENT.copy(id = "5", isMine = true)
    setContent(ChatUiState(isLoading = false, messages = listOf(ANNOUNCEMENT, mine)))

    val theirs = tag(ChatTestTags.message(ANNOUNCEMENT.id)).getBoundsInRoot()
    val own = tag(ChatTestTags.message(mine.id)).getBoundsInRoot()
    // Both end at the same edge; the user's own leaves room free at the start.
    assertEquals(theirs.right, own.right)
    assertTrue(own.left > theirs.left)
  }

  @Test
  fun ownAnnouncement_showsYouOnTheCard() {
    val mine = ANNOUNCEMENT.copy(isMine = true, sentAt = null, isPending = true)
    setContent(ChatUiState(isLoading = false, messages = listOf(mine)))

    composeTestRule
        .onNodeWithTag(ChatTestTags.announcementTag(mine.id), useUnmergedTree = true)
        .assert(hasAnyChild(hasText("You")))
    composeTestRule
        .onNodeWithTag(ChatTestTags.pending(mine.id), useUnmergedTree = true)
        .assertIsDisplayed()
  }

  @Test
  fun stickyAnnouncement_onceScrolledOutOfView_showsItOnOneLine() {
    setContent(
        ChatUiState(isLoading = false, messages = listOf(ANNOUNCEMENT) + numbered(10 until 50))
    )

    tag(ChatTestTags.STICKY_ANNOUNCEMENT)
        .assertIsDisplayed()
        .assert(hasText("Alice · 09:30"))
        .assert(hasText("Gates open at 9:00"))
        .assert(
            SemanticsMatcher("goes to the announcement") {
              it.config[SemanticsActions.OnClick].label == "Go to the announcement"
            }
        )
  }

  @Test
  fun stickyAnnouncement_fromAnEarlierDay_showsItsDay() {
    val yesterday = ANNOUNCEMENT.copy(sentAt = AT.minusSeconds(86_400))
    setContent(ChatUiState(isLoading = false, messages = listOf(yesterday) + numbered(10 until 50)))

    tag(ChatTestTags.STICKY_ANNOUNCEMENT).assert(hasText("Alice · Yesterday, 09:30"))
  }

  @Test
  fun stickyAnnouncement_whilePending_showsSending() {
    val pending = ANNOUNCEMENT.copy(isMine = true, sentAt = null, isPending = true)
    setContent(ChatUiState(isLoading = false, messages = listOf(pending) + numbered(10 until 50)))

    tag(ChatTestTags.STICKY_ANNOUNCEMENT).assert(hasText("You · Sending…"))
  }

  @Test
  fun stickyAnnouncement_tap_scrollsBackToItAndHides() {
    setContent(
        ChatUiState(isLoading = false, messages = listOf(ANNOUNCEMENT) + numbered(10 until 50))
    )

    tag(ChatTestTags.STICKY_ANNOUNCEMENT).performClick()

    tag(ChatTestTags.message(ANNOUNCEMENT.id)).assertIsDisplayed()
    tag(ChatTestTags.STICKY_ANNOUNCEMENT).assertDoesNotExist()
  }

  @Test
  fun stickyAnnouncement_pinsTheLatestOne() {
    val older = ANNOUNCEMENT.copy(id = "older", text = "Bring a hat")
    setContent(
        ChatUiState(
            isLoading = false,
            messages = listOf(older) + numbered(10 until 30) + ANNOUNCEMENT + numbered(30 until 80),
        )
    )

    tag(ChatTestTags.STICKY_ANNOUNCEMENT).assert(hasText("Gates open at 9:00"))
  }

  @Test
  fun stickyAnnouncement_whenTheAnnouncementIsInView_isHidden() {
    setContent(ChatUiState(isLoading = false, messages = listOf(ANNOUNCEMENT, FROM_ALICE)))

    tag(ChatTestTags.message(ANNOUNCEMENT.id)).assertIsDisplayed()
    tag(ChatTestTags.STICKY_ANNOUNCEMENT).assertDoesNotExist()
  }

  @Test
  fun stickyAnnouncement_withoutAnnouncement_isNotShown() {
    setContent(ChatUiState(isLoading = false, messages = numbered(10 until 50)))

    tag(ChatTestTags.MESSAGES).assertIsDisplayed()
    tag(ChatTestTags.STICKY_ANNOUNCEMENT).assertDoesNotExist()
  }

  @Test
  fun normalMessage_hasNoAnnouncementTag() {
    setContent(ChatUiState(isLoading = false, messages = listOf(FROM_ALICE)))

    composeTestRule
        .onNodeWithTag(ChatTestTags.announcementTag(FROM_ALICE.id), useUnmergedTree = true)
        .assertDoesNotExist()
  }

  @Test
  fun removedMessages_showMessageDeletedWithTheirTime() {
    val theirs = FROM_ALICE.copy(text = "", isRemoved = true)
    val mine = MINE.copy(text = "", isRemoved = true)
    setContent(ChatUiState(isLoading = false, messages = listOf(theirs, mine)))

    for (removed in listOf(theirs, mine)) {
      composeTestRule
          .onNodeWithTag(ChatTestTags.removedMessage(removed.id), useUnmergedTree = true)
          .assertIsDisplayed()
      tag(ChatTestTags.message(removed.id))
          .assert(hasText("Message deleted", substring = true))
          .assert(hasText("09:30", substring = true))
    }
    tag(ChatTestTags.message(theirs.id)).assert(hasText("Alice", substring = true))
  }

  @Test
  fun removedMessage_withinARun_leavesTheTimeToItsLastMessage() {
    val removed = FROM_ALICE.copy(text = "", isRemoved = true)
    val next = FROM_ALICE.copy(id = "5", text = "Still there?")
    setContent(ChatUiState(isLoading = false, messages = listOf(removed, next)))

    tag(ChatTestTags.message(removed.id))
        .assert(hasText("Message deleted", substring = true))
        .assert(hasText("09:30", substring = true).not())
    tag(ChatTestTags.message(next.id)).assert(hasText("09:30", substring = true))
  }

  @Test
  fun removedAnnouncement_showsAsADeletedMessage() {
    val removed = ANNOUNCEMENT.copy(text = "", isAnnouncement = false, isRemoved = true)
    setContent(ChatUiState(isLoading = false, messages = listOf(removed)))

    tag(ChatTestTags.message(removed.id)).assert(hasText("Message deleted", substring = true))
    composeTestRule
        .onNodeWithTag(ChatTestTags.announcementTag(removed.id), useUnmergedTree = true)
        .assertDoesNotExist()
  }

  @Test
  fun announcementOption_whenNotAllowed_isHidden() {
    setContent(ChatUiState(isLoading = false))

    tag(ChatTestTags.ANNOUNCEMENT_TOGGLE).assertDoesNotExist()
  }

  @Test
  fun announcementOption_whenNotAllowed_keepsTheMessagePlaceholder() {
    setContent(ChatUiState(isLoading = false, asAnnouncement = true))

    tag(ChatTestTags.INPUT).assert(hasText("Write a message"))
  }

  @Test
  fun announcementOption_click_callsOnAnnouncementChange() {
    setContent(ChatUiState(isLoading = false, canAnnounce = true))

    tag(ChatTestTags.ANNOUNCEMENT_TOGGLE).assertIsOff().performClick()

    assertEquals(listOf(true), announcementChanges)
  }

  @Test
  fun announcementOption_whenOn_isCheckedAndChangesThePlaceholder() {
    setContent(ChatUiState(isLoading = false, canAnnounce = true, asAnnouncement = true))

    tag(ChatTestTags.ANNOUNCEMENT_TOGGLE).assertIsOn()
    tag(ChatTestTags.INPUT).assert(hasText("Write an announcement"))
  }

  @Test
  fun announcementRefused_showsTheErrorAndKeepsTheDraft() {
    setContent(
        ChatUiState(
            isLoading = false,
            draft = "Gates open at 9:00",
            canAnnounce = true,
            asAnnouncement = true,
            announcementRefused = true,
        )
    )

    tag(ChatTestTags.ANNOUNCEMENT_REFUSED).assertIsDisplayed()
    tag(ChatTestTags.SEND_FAILED).assertDoesNotExist()
    tag(ChatTestTags.INPUT).assert(hasText("Gates open at 9:00"))
  }

  @Test
  fun announcementNeedingAConnection_saysItAndKeepsTheDraft() {
    setContent(
        ChatUiState(
            isLoading = false,
            draft = "Gates open at 9:00",
            canAnnounce = true,
            asAnnouncement = true,
            announcementNeedsConnection = true,
        )
    )

    tag(ChatTestTags.ANNOUNCEMENT_NEEDS_CONNECTION)
        .assertIsDisplayed()
        .assert(hasText("Sending an announcement needs a connection. Your message was kept."))
    tag(ChatTestTags.SEND_FAILED).assertDoesNotExist()
    tag(ChatTestTags.ANNOUNCEMENT_REFUSED).assertDoesNotExist()
    tag(ChatTestTags.INPUT).assert(hasText("Gates open at 9:00"))
    tag(ChatTestTags.ANNOUNCEMENT_TOGGLE).assertIsOn()
  }

  @Test
  fun whileAnAnnouncementIsBeingSent_disablesSend() {
    setContent(ChatUiState(isLoading = false, draft = "On my way", isAnnouncing = true))

    tag(ChatTestTags.SEND_BUTTON).assertIsNotEnabled()
  }

  @Test
  fun longPress_onSomeoneElsesMessage_opensItsActions() {
    setContent(ChatUiState(messages = listOf(FROM_ALICE, MINE), isLoading = false))

    tag(ChatTestTags.message(FROM_ALICE.id)).performTouchInput { longClick() }

    assertEquals(listOf(FROM_ALICE.id), opened)
  }

  @Test
  fun longPress_onSomeoneElsesAnnouncement_opensItsActions() {
    setContent(ChatUiState(messages = listOf(ANNOUNCEMENT), isLoading = false))

    tag(ChatTestTags.message(ANNOUNCEMENT.id)).performTouchInput { longClick() }

    assertEquals(listOf(ANNOUNCEMENT.id), opened)
  }

  @Test
  fun longPress_onARemovedMessage_opensNothing() {
    val removed = FROM_ALICE.copy(text = "", isRemoved = true)
    setContent(ChatUiState(messages = listOf(removed), isLoading = false))

    tag(ChatTestTags.message(removed.id)).performTouchInput { longClick() }

    assertTrue(opened.isEmpty())
  }

  @Test
  fun longPress_onTheUsersOwnMessage_opensNothing() {
    setContent(ChatUiState(messages = listOf(FROM_ALICE, MINE), isLoading = false))

    tag(ChatTestTags.message(MINE.id)).performTouchInput { longClick() }

    assertTrue(opened.isEmpty())
  }

  @Test
  fun actions_quoteTheMessageAndOfferToBlockItsSender() {
    showWith(MessageAction.Menu(FROM_ALICE))

    tag(MessageActionsTestTags.SHEET).assertIsDisplayed()
    composeTestRule.onNodeWithText("Alice · Bar · 09:30").assertIsDisplayed()
    tag(MessageActionsTestTags.BLOCK).performClick()

    assertEquals(1, askedToBlock)
  }

  @Test
  fun blockConfirmation_block_confirmsIt() {
    showWith(MessageAction.ConfirmBlock(FROM_ALICE))

    composeTestRule.onNodeWithText("Block Alice?").assertIsDisplayed()
    tag(BlockDialogTestTags.ERROR).assertDoesNotExist()
    tag(BlockDialogTestTags.CONFIRM).performClick()

    assertEquals(1, blocks)
  }

  @Test
  fun blockConfirmation_cancel_dismissesIt() {
    showWith(MessageAction.ConfirmBlock(FROM_ALICE))

    tag(BlockDialogTestTags.CANCEL).performClick()

    assertEquals(1, dismissals)
    assertEquals(0, blocks)
  }

  @Test
  fun blockConfirmation_afterAFailure_showsTheError() {
    showWith(MessageAction.ConfirmBlock(FROM_ALICE, failed = true))

    tag(BlockDialogTestTags.ERROR).assertIsDisplayed()
  }

  @Test
  fun blockedNotice_undo_unblocksTheSender() {
    val notice = ChatNotice.Blocked("alice", "Alice")
    showWith(notice = notice)

    composeTestRule.onNodeWithText("Alice blocked").assertIsDisplayed()
    composeTestRule.onNodeWithText("Undo").performClick()
    composeTestRule.waitForIdle()

    assertEquals(listOf("alice"), unblocked)
    assertEquals(listOf<ChatNotice>(notice), noticesShown)
  }

  @Test
  fun unblockFailedNotice_namesTheUnnamedMember() {
    showWith(notice = ChatNotice.UnblockFailed(null))

    composeTestRule
        .onNodeWithText(
            "Unnamed member could not be unblocked. Try again from Settings, in Blocked people."
        )
        .assertIsDisplayed()
    composeTestRule.onNodeWithText("Undo").assertDoesNotExist()
  }

  @Test
  fun initialOf_takesTheFirstCodePoint() {
    assertEquals("A", initialOf("  alice "))
    assertEquals("\uD83D\uDE00", initialOf("\uD83D\uDE00 Smiley"))
    assertEquals(null, initialOf(" "))
    assertEquals(null, initialOf(null))
  }

  private fun numbered(ids: IntRange) = ids.map {
    ChatMessageItem(
        "$it",
        "Message $it",
        senderId = "alice",
        senderName = "Alice",
        AT,
        isMine = false,
    )
  }

  @Test
  fun actions_report_asksWhy() {
    showWith(MessageAction.Menu(FROM_ALICE))

    composeTestRule.onNodeWithText("Only the organizer sees it.").assertExists()
    tag(MessageActionsTestTags.REPORT).performClick()

    assertEquals(1, askedToReport)
  }

  @Test
  fun reportSentNotice_thanksTheUser() {
    showWith(notice = ChatNotice.ReportSent(FROM_ALICE.id))

    composeTestRule
        .onNodeWithText("Thanks for your report. The organizer will review it.")
        .assertIsDisplayed()
    composeTestRule.onNodeWithText("Undo").assertDoesNotExist()
  }

  private companion object {
    val AT: Instant = Instant.parse("2027-06-20T09:30:00Z")
    val TODAY: LocalDate = LocalDate.of(2027, 6, 20)
    val READ_UP_TO: Instant = AT.minusSeconds(3600)
    val FROM_ALICE =
        ChatMessageItem("1", "Hello", senderId = "alice", senderName = "Alice", AT, isMine = false)
    val UNNAMED =
        ChatMessageItem("2", "Hey", senderId = "unnamed", senderName = null, AT, isMine = false)
    val MINE = ChatMessageItem("3", "Hi", senderId = "liam", senderName = "Liam", AT, isMine = true)
    val ANNOUNCEMENT =
        ChatMessageItem(
            "4",
            "Gates open at 9:00",
            senderId = "alice",
            senderName = "Alice",
            AT,
            isMine = false,
            isAnnouncement = true,
        )
    val SHOWN = listOf(FROM_ALICE)
  }
}
