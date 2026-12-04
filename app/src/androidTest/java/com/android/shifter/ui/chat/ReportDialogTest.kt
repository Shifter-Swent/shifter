// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.report.ReportReason
import com.swent.shifter.model.report.ReportRules
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The report dialog of the chat, on a device: under Robolectric, a text field in an AlertDialog
 * never lets Compose become idle, so these tests cannot be unit tests like the rest of
 * TeamChatContentTest.
 */
@RunWith(AndroidJUnit4::class)
class ReportDialogTest {

  @get:Rule val composeTestRule = createComposeRule()

  private var dismissals = 0
  private val reasonsChosen = mutableListOf<ReportReason>()
  private val detailsTyped = mutableListOf<String>()
  private var reportsSent = 0

  /** Shows Alice's message with [report] open on it. */
  private fun show(report: MessageAction.Report) {
    composeTestRule.setContent {
      ShifterTheme {
        TeamChatContent(
            state =
                TeamChatUiState(messages = listOf(FROM_ALICE), isLoading = false, action = report),
            onDraftChange = {},
            onSend = {},
            onRetry = {},
            onAnnouncementChange = {},
            eventName = "Summer Festival",
            actions =
                MessageActionCallbacks(
                    onDismiss = { dismissals++ },
                    onReportReasonChange = { reasonsChosen += it },
                    onReportDetailsChange = { detailsTyped += it },
                    onSendReport = { reportsSent++ },
                ),
            channelName = "Bar",
            zone = ZoneOffset.UTC,
            today = TODAY,
        )
      }
    }
  }

  private fun tag(tag: String) = composeTestRule.onNodeWithTag(tag)

  @Test
  fun withoutAReason_cannotBeSent_untilOneIsChosen() {
    show(MessageAction.Report(FROM_ALICE))

    composeTestRule.onNodeWithText("Report this message").assertIsDisplayed()
    composeTestRule
        .onNodeWithText(
            "The organizer of Summer Festival reviews it. Alice isn't told who reported it."
        )
        .assertExists()
    tag(ReportDialogTestTags.SEND).assertIsNotEnabled()
    tag(ReportDialogTestTags.reason(ReportReason.SPAM)).performClick()

    assertEquals(listOf(ReportReason.SPAM), reasonsChosen)
  }

  @Test
  fun withAReason_sendsTheDetailsTyped() {
    show(MessageAction.Report(FROM_ALICE, ReportReason.SPAM))

    tag(ReportDialogTestTags.reason(ReportReason.SPAM)).assertIsSelected()
    tag(ReportDialogTestTags.ERROR).assertDoesNotExist()
    tag(ReportDialogTestTags.DETAILS).performTextInput("Ads")
    tag(ReportDialogTestTags.SEND).assertIsEnabled().performClick()

    assertEquals(listOf("Ads"), detailsTyped)
    assertEquals(1, reportsSent)
  }

  @Test
  fun withDetailsTooLong_countsThemAndCannotBeSent() {
    val tooLong = "a ".repeat(ReportRules.MAX_DETAILS_LENGTH / 2 + 1).trim()
    show(MessageAction.Report(FROM_ALICE, ReportReason.OTHER, tooLong))

    composeTestRule.onNodeWithText("501/500").assertExists()
    tag(ReportDialogTestTags.SEND).assertIsNotEnabled()
  }

  @Test
  fun afterAFailure_showsTheError() {
    show(MessageAction.Report(FROM_ALICE, ReportReason.SPAM, failed = true))

    tag(ReportDialogTestTags.ERROR).assertExists()
  }

  @Test
  fun cancel_dismissesIt() {
    show(MessageAction.Report(FROM_ALICE, ReportReason.SPAM))

    tag(ReportDialogTestTags.CANCEL).performClick()

    assertEquals(1, dismissals)
    assertEquals(0, reportsSent)
  }

  private companion object {
    val AT: Instant = Instant.parse("2027-06-20T09:30:00Z")
    val TODAY: LocalDate = LocalDate.of(2027, 6, 20)
    val FROM_ALICE =
        ChatMessageItem("1", "Hello", senderId = "alice", senderName = "Alice", AT, isMine = false)
  }
}
