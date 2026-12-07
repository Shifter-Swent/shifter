// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.notification

import com.swent.shifter.R
import com.swent.shifter.model.notification.NotificationData.Key
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Covers, through [NewApplicationFormat.format], the texts of one and of several applications, one
 * notification per event, each volunteer counted once, the applicants without a name, and the
 * Requests tab a tap opens.
 */
class NewApplicationFormatTest {

  private val texts = FakeNotificationTexts(ZoneId.of("Europe/Zurich"))

  private val format = NewApplicationFormat()

  private val appliedAt = Instant.parse("2026-11-28T13:00:00Z")

  private var nextId = 0

  private fun item(
      senderId: String,
      userName: String? = NAMES[senderId],
      eventId: String = "e1",
      eventTitle: String = "Summer Festival",
      createdAt: Instant = appliedAt,
  ) =
      InboxNotification(
          id = "n${nextId++}",
          kind = NotificationKind.NEW_APPLICATION,
          eventId = eventId,
          eventTitle = eventTitle,
          senderId = senderId,
          data = userName?.let { mapOf(Key.USER_NAME to it) }.orEmpty(),
          createdAt = createdAt,
      )

  private fun textOf(vararg items: InboxNotification) =
      format.format(items.toList(), texts).single().text

  @Test
  fun format_oneApplication_namesTheApplicantAndOpensTheRequests() {
    val shown = format.format(listOf(item("alice")), texts).single()

    assertEquals(
        AppNotification(
            kind = NotificationKind.NEW_APPLICATION,
            key = "e1",
            title = texts.string(R.string.notification_new_application_title_one),
            text =
                texts.string(
                    R.string.notification_new_application_one,
                    "Alice Martin",
                    "Summer Festival",
                ),
            at = appliedAt,
            target = NotificationTarget.Requests("e1", "Summer Festival"),
        ),
        shown,
    )
  }

  @Test
  fun format_oneApplicationWithoutName_saysSomeoneApplied() {
    assertEquals(
        texts.string(R.string.notification_new_application_one_unnamed, "Summer Festival"),
        textOf(item("alice", userName = " ")),
    )
  }

  @Test
  fun format_threeApplicationsToTheSameEvent_groupsThemAndNamesEachApplicant() {
    val latest = appliedAt.plusSeconds(60)
    val shown =
        format
            .format(listOf(item("alice"), item("tom", createdAt = latest), item("nina")), texts)
            .single()

    assertEquals(
        texts.plural(R.plurals.notification_new_application_title, 3, 3, "Summer Festival"),
        shown.title,
    )
    assertEquals(
        texts.string(
            R.string.notification_new_application_three,
            "Alice Martin",
            "Tom Weber",
            "Nina Roth",
        ),
        shown.text,
    )
    assertEquals(latest, shown.at)
    assertEquals(NotificationTarget.Requests("e1", "Summer Festival"), shown.target)
  }

  @Test
  fun format_twoApplications_namesBoth() {
    assertEquals(
        texts.string(R.string.notification_new_application_two, "Alice Martin", "Tom Weber"),
        textOf(item("alice"), item("tom")),
    )
  }

  @Test
  fun format_twoEvents_showsOneNotificationPerEvent() {
    val shown =
        format.format(
            listOf(item("alice"), item("tom", eventId = "e2", eventTitle = "City Marathon")),
            texts,
        )

    assertEquals(listOf("e1", "e2"), shown.map { it.key })
    assertEquals(
        listOf(
            NotificationTarget.Requests("e1", "Summer Festival"),
            NotificationTarget.Requests("e2", "City Marathon"),
        ),
        shown.map { it.target },
    )
  }

  @Test
  fun format_theSameVolunteerTwice_countsThemOnceWithTheirLatestName() {
    val shown =
        format.format(listOf(item("alice", userName = "Alice"), item("alice")), texts).single()

    assertEquals(texts.string(R.string.notification_new_application_title_one), shown.title)
    assertEquals(
        texts.string(R.string.notification_new_application_one, "Alice Martin", "Summer Festival"),
        shown.text,
    )
  }

  @Test
  fun format_moreThanThreeApplicants_namesTwoAndCountsTheOthers() {
    assertEquals(
        texts.plural(
            R.plurals.notification_new_application_two_and_others,
            2,
            "Alice Martin",
            "Tom Weber",
            2,
        ),
        textOf(item("alice"), item("tom"), item("nina"), item("leo")),
    )
  }

  @Test
  fun format_someApplicantsWithoutName_countsThemAsOthers() {
    assertEquals(
        texts.plural(
            R.plurals.notification_new_application_one_and_others,
            2,
            "Alice Martin",
            2,
        ),
        textOf(item("alice"), item("tom", userName = null), item("nina", userName = null)),
    )
  }

  @Test
  fun format_noApplicantWithName_countsThem() {
    assertEquals(
        texts.plural(R.plurals.notification_new_application_unnamed, 2, 2),
        textOf(item("alice", userName = null), item("tom", userName = null)),
    )
  }

  private companion object {
    val NAMES =
        mapOf(
            "alice" to "Alice Martin",
            "tom" to "Tom Weber",
            "nina" to "Nina Roth",
            "leo" to "Leo Brun",
        )
  }
}
