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
  fun groupBySubject_ofTheSameMessage_gathersItsReports() {
    val channel = ChatChannelId.Team("event-1", "team-1")
    val sentAt = Instant.parse("2026-11-29T09:00:00Z")
    val message = ChatMessage("message-1", "sender-1", "Hello", sentAt, announcement = false)
    val other = ChatMessage("message-2", "sender-1", "Hello", sentAt, announcement = false)
    fun report(id: String, of: ChatMessage, reason: ReportReason) =
        Report(id, ReportSubject.Message(channel, of), "reporter-$id", reason, null, sentAt)
    val spam = report("a", message, ReportReason.SPAM)
    val harassment = report("b", message, ReportReason.HARASSMENT)
    val ofOther = report("c", other, ReportReason.SPAM)

    val groups = listOf(spam, ofOther, harassment).groupBy { it.subject }

    assertEquals(listOf(listOf(spam, harassment), listOf(ofOther)), groups.values.toList())
  }
}
