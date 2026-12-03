// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.notification

import com.swent.shifter.R
import com.swent.shifter.model.notification.NotificationData.Key
import com.swent.shifter.model.notification.NotificationData.Value
import com.swent.shifter.model.user.UserMode
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers, through [ApplicationDecidedFormat.format], the texts and the screens a tap opens for an
 * acceptance and a rejection, one notification per event telling the latest decision, and the items
 * that cannot be read.
 */
class ApplicationDecidedFormatTest {

  private val texts = FakeNotificationTexts(ZoneId.of("Europe/Zurich"))

  private val format = ApplicationDecidedFormat()

  private val decidedAt = Instant.parse("2026-11-28T13:00:00Z")

  private var nextId = 0

  private fun item(
      decision: String?,
      eventId: String = "e1",
      eventTitle: String = "Summer Festival",
      createdAt: Instant = decidedAt,
  ) =
      InboxNotification(
          id = "n${nextId++}",
          kind = NotificationKind.APPLICATION_DECIDED,
          eventId = eventId,
          eventTitle = eventTitle,
          senderId = "organizer",
          data = decision?.let { mapOf(Key.DECISION to it) }.orEmpty(),
          createdAt = createdAt,
      )

  @Test
  fun format_anAcceptance_saysYoureInAndOpensTheOverview() {
    val shown = format.format(listOf(item(Value.ACCEPTED)), texts).single()

    assertEquals(
        AppNotification(
            kind = NotificationKind.APPLICATION_DECIDED,
            key = "e1",
            title = texts.string(R.string.notification_application_decided_accepted_title),
            text =
                texts.string(R.string.notification_application_decided_accepted, "Summer Festival"),
            at = decidedAt,
            target =
                NotificationTarget.EventOverview("e1", "Summer Festival", UserMode.VOLUNTEER, null),
        ),
        shown,
    )
  }

  @Test
  fun format_aRejection_saysTheEventDeclinedAndOpensMyEvents() {
    val shown = format.format(listOf(item(Value.REJECTED)), texts).single()

    assertEquals(
        AppNotification(
            kind = NotificationKind.APPLICATION_DECIDED,
            key = "e1",
            title = texts.string(R.string.notification_application_decided_rejected_title),
            text =
                texts.string(R.string.notification_application_decided_rejected, "Summer Festival"),
            at = decidedAt,
            target = NotificationTarget.MyEvents(UserMode.VOLUNTEER),
        ),
        shown,
    )
  }

  @Test
  fun format_twoDecisionsOnOneEvent_tellTheLatestAtItsTime() {
    val later = decidedAt + Duration.ofMinutes(5)
    val items = listOf(item(Value.ACCEPTED), item(Value.REJECTED, createdAt = later))

    val shown = format.format(items, texts).single()

    assertEquals(NotificationTarget.MyEvents(UserMode.VOLUNTEER), shown.target)
    assertEquals(later, shown.at)
  }

  @Test
  fun format_decisionsOnTwoEvents_giveOneNotificationEach() {
    val items =
        listOf(
            item(Value.ACCEPTED),
            item(Value.REJECTED, eventId = "e2", eventTitle = "Food drive"),
        )

    val shown = format.format(items, texts)

    assertEquals(listOf("e1", "e2"), shown.map { it.key })
    assertEquals(
        texts.string(R.string.notification_application_decided_rejected, "Food drive"),
        shown[1].text,
    )
  }

  @Test
  fun format_withoutAKnownDecision_showsNothing() {
    val shown = format.format(listOf(item(null), item("MAYBE")), texts)

    assertTrue(shown.isEmpty())
  }

  @Test
  fun format_anUnknownDecisionAfterAKnownOne_keepsTheKnownOne() {
    val items =
        listOf(item(Value.ACCEPTED), item("MAYBE", createdAt = decidedAt + Duration.ofMinutes(1)))

    val shown = format.format(items, texts).single()

    assertEquals(
        texts.string(R.string.notification_application_decided_accepted, "Summer Festival"),
        shown.text,
    )
  }
}
