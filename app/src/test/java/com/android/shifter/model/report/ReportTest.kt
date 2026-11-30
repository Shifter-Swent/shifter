// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.report

import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.chat.ChatMessage
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ReportTest {

  @Test
  fun reportDetails_trimsThem() {
    assertEquals("Sells tickets", reportDetails("  Sells tickets \n"))
  }

  @Test
  fun reportDetails_withNothingToSay_isNull() {
    for (details in listOf(null, "", "   \n")) {
      assertNull("'$details'", reportDetails(details))
    }
  }

  @Test
  fun reportDetails_upToTheMaximumLength_areKept() {
    val longest = "a".repeat(ReportRules.MAX_DETAILS_LENGTH)

    assertEquals(longest, reportDetails(" $longest "))
  }

  @Test
  fun reportDetails_longerThanTheMaximum_throw() {
    assertThrows(IllegalArgumentException::class.java) {
      reportDetails("a".repeat(ReportRules.MAX_DETAILS_LENGTH + 1))
    }
  }

  @Test
  fun message_ofAChatMessage_copiesItAsTheChatShowsIt() {
    val channel = ChatChannelId.Team("event-1", "team-1")
    val sentAt = Instant.parse("2026-11-29T09:00:00Z")
    val message = ChatMessage("message-1", "sender-1", "Hello", sentAt, announcement = true)

    val subject = ReportSubject.Message(channel, message)

    assertEquals(ReportSubject.Message(channel, "message-1", "sender-1", "Hello", sentAt), subject)
    assertEquals("event-1", subject.eventId)
    assertEquals("sender-1", subject.reportedUserId)
  }

  @Test
  fun mostRecentFirst_putsTheLatestFirst_thenOrdersByIdAtTheSameTime() {
    val subject =
        ReportSubject.Message(
            ChatChannelId.General("event-1"),
            "message-1",
            "sender-1",
            "Hello",
            Instant.parse("2026-11-29T09:00:00Z"),
        )
    fun report(id: String, createdAt: String) =
        Report(id, subject, "reporter-$id", ReportReason.SPAM, null, Instant.parse(createdAt))
    val older = report("a", "2026-11-29T10:00:00Z")
    val laterB = report("b", "2026-11-29T11:00:00Z")
    val laterC = report("c", "2026-11-29T11:00:00Z")

    assertEquals(
        listOf(laterB, laterC, older),
        listOf(laterC, older, laterB).sortedWith(Report.MOST_RECENT_FIRST),
    )
  }
}
