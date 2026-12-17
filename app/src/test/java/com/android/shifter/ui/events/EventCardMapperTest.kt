// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events

import com.swent.shifter.model.event.DeletedEvent
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventStatus
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.membership.MembershipRequestStatus.ACCEPTED
import com.swent.shifter.model.membership.MembershipRequestStatus.PENDING
import com.swent.shifter.model.membership.MembershipRequestStatus.REJECTED
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EventCardMapperTest {

  private val zone = ZoneId.of("Europe/Paris")
  private val now = Instant.parse("2025-06-01T10:00:00Z")

  @Test
  fun organizerCard_showsTheEventWithItsLabelsInTheGivenZone() {
    val card = testEvent().toOrganizerCard(now, zone)

    assertEquals(
        EventCardUi(
            id = "marathon",
            title = "City Marathon",
            dateLabel = "Sat 14 Jun 2025",
            timeLabel = "08:00 – 14:00",
            badge = EventBadge.IN_PREPARATION,
            footer = EventCardFooter.ORGANIZER,
            type = EventType.SPORT,
        ),
        card,
    )
  }

  @Test
  fun card_showsBothDaysOfAMultiDayEvent() {
    val card =
        testEvent(startAt = "2025-07-21T10:00:00Z", endAt = "2025-07-26T19:30:00Z")
            .toOrganizerCard(now, zone)

    assertEquals("21 Jul – 26 Jul 2025", card.dateLabel)
    assertEquals("12:00 – 21:30", card.timeLabel)
  }

  @Test
  fun card_acrossTwoYears_showsBothYears() {
    val card =
        testEvent(startAt = "2026-12-30T10:00:00Z", endAt = "2027-01-02T10:00:00Z")
            .toOrganizerCard(now, zone)

    assertEquals("30 Dec 2026 – 2 Jan 2027", card.dateLabel)
  }

  @Test
  fun organizerBadge_followsTheEventLifecycle() {
    assertEquals(EventBadge.ONGOING, testEvent(status = EventStatus.ONGOING).organizerBadge())
    assertEquals(EventBadge.ENDED, testEvent(status = EventStatus.COMPLETED).organizerBadge())
    assertEquals(EventBadge.ENDED, testEvent(status = EventStatus.ARCHIVED).organizerBadge())
    assertEquals(EventBadge.ENDED, testEvent(endAt = "2025-06-01T10:00:00Z").organizerBadge())
  }

  @Test
  fun staffCard_followsTheParticipationUntilTheEventIsOver() {
    val accepted = testEvent().toStaffCard(ACCEPTED, manages = false, now, zone)
    assertEquals(EventBadge.CONFIRMED, accepted.badge)
    assertEquals(EventCardFooter.VOLUNTEER, accepted.footer)

    val pending = testEvent().toStaffCard(PENDING, manages = false, now, zone)
    assertEquals(EventBadge.PENDING_APPROVAL, pending.badge)
    assertEquals(EventCardFooter.AWAITING_APPROVAL, pending.footer)

    val rejected = testEvent().toStaffCard(REJECTED, manages = false, now, zone)
    assertEquals(EventBadge.REJECTED, rejected.badge)
    assertEquals(EventCardFooter.DECLINED, rejected.footer)

    val ended =
        testEvent(status = EventStatus.COMPLETED).toStaffCard(ACCEPTED, manages = false, now, zone)
    assertEquals(EventBadge.ENDED, ended.badge)
    assertEquals(EventCardFooter.VOLUNTEER, ended.footer)
  }

  @Test
  fun staffCard_withShifts_canChangeThemOnlyWhilePending() {
    val pending = testEvent().toStaffCard(PENDING, manages = false, now, zone, pickedShifts = true)
    assertTrue(pending.canChangeShifts)

    val accepted =
        testEvent().toStaffCard(ACCEPTED, manages = false, now, zone, pickedShifts = true)
    assertFalse(accepted.canChangeShifts)

    val rejected =
        testEvent().toStaffCard(REJECTED, manages = false, now, zone, pickedShifts = true)
    assertFalse(rejected.canChangeShifts)

    val withoutShifts = testEvent().toStaffCard(PENDING, manages = false, now, zone)
    assertFalse(withoutShifts.canChangeShifts)
  }

  @Test
  fun staffCard_ofSomeoneManagingATeam_namesThemTheManagerEvenOnceItIsOver() {
    val manager = testEvent().toStaffCard(ACCEPTED, manages = true, now, zone)
    assertEquals(EventBadge.CONFIRMED, manager.badge)
    assertEquals(EventCardFooter.MANAGER, manager.footer)

    val ended =
        testEvent(status = EventStatus.COMPLETED).toStaffCard(ACCEPTED, manages = true, now, zone)
    assertEquals(EventBadge.ENDED, ended.badge)
    assertEquals(EventCardFooter.MANAGER, ended.footer)
  }

  @Test
  fun cards_carryTheTypeOfTheEvent() {
    val market = testEvent(type = EventType.MARKET)

    assertEquals(EventType.MARKET, market.toOrganizerCard(now, zone).type)
    listOf(ACCEPTED, PENDING, REJECTED).forEach {
      assertEquals(EventType.MARKET, market.toStaffCard(it, manages = false, now, zone).type)
    }
  }

  @Test
  fun isOver_onlyOnceTheEndHasPassedOrTheEventIsClosed() {
    assertFalse(isOver(testEvent(), now))
    assertFalse(isOver(testEvent(endAt = "2025-06-01T10:00:01Z"), now))
    assertTrue(isOver(testEvent(endAt = "2025-06-01T10:00:00Z"), now))
    assertTrue(isOver(testEvent(status = EventStatus.ARCHIVED), now))
  }

  @Test
  fun inDisplayOrder_listsTheNextEventFirstThenTheMostRecentPastOne() {
    val later =
        testEvent(id = "later", startAt = "2025-08-01T08:00:00Z", endAt = "2025-08-01T10:00:00Z")
    val sooner = testEvent(id = "sooner", startAt = "2025-07-01T08:00:00Z")
    val older =
        testEvent(id = "older", startAt = "2025-01-01T08:00:00Z", endAt = "2025-01-01T10:00:00Z")
    val recent =
        testEvent(id = "recent", startAt = "2025-05-01T08:00:00Z", endAt = "2025-05-01T10:00:00Z")

    val ids =
        listOf(older, later, recent, sooner)
            .map { it to it.toOrganizerCard(now, zone) }
            .inDisplayOrder()
            .map { it.id }

    assertEquals(listOf("sooner", "later", "recent", "older"), ids)
  }

  private fun Event.organizerBadge() = toOrganizerCard(now, zone).badge

  private fun notice(id: String = "deleted", startAt: String = "2025-06-14T06:00:00Z") =
      DeletedEvent(
          id,
          "City Marathon",
          Instant.parse(startAt),
          Instant.parse("2025-06-14T12:00:00Z"),
      )

  @Test
  fun deletedCard_namesTheEventAndItsDatesInTheGivenZone() {
    val card = notice().toDeletedCard(zone)

    assertEquals(
        EventCardUi(
            id = "deleted",
            title = "City Marathon",
            dateLabel = "Sat 14 Jun 2025",
            timeLabel = "08:00 – 14:00",
            badge = EventBadge.DELETED,
            footer = EventCardFooter.DELETED,
        ),
        card,
    )
  }

  @Test
  fun deletedCard_cannotBeOpenedNorWithdrawnFrom_andDimsItsCover() {
    val card = notice().toDeletedCard(zone)

    assertTrue(card.isDeleted)
    assertFalse(card.opens)
    assertFalse(card.canWithdraw)
    assertTrue(card.badge.dimsCover)
  }

  @Test
  fun otherCards_areNotDeleted() {
    assertFalse(testEvent().toOrganizerCard(now, zone).isDeleted)
    assertFalse(testEvent().toStaffCard(ACCEPTED, manages = false, now, zone).isDeleted)
  }

  @Test
  fun inStartOrder_putsADeletedCardAmongTheUpcomingOnesByStart() {
    val sooner = testEvent(id = "sooner", startAt = "2025-07-01T08:00:00Z")
    val later = testEvent(id = "later", startAt = "2025-08-01T08:00:00Z")
    val deleted = notice(startAt = "2025-07-15T08:00:00Z")

    val ids =
        listOf(
                later.startAt to later.toOrganizerCard(now, zone),
                deleted.startAt to deleted.toDeletedCard(zone),
                sooner.startAt to sooner.toOrganizerCard(now, zone),
            )
            .inStartOrder()
            .map { it.id }

    assertEquals(listOf("sooner", "deleted", "later"), ids)
  }

  @Test
  fun cards_tellWhetherTheEventHasACoverPhoto() {
    val withCover = testEvent().copy(hasCover = true)

    assertTrue(withCover.toOrganizerCard(now, zone).hasCover)
    assertTrue(withCover.toStaffCard(PENDING, manages = false, now, zone).hasCover)
    assertTrue(withCover.toStaffCard(ACCEPTED, manages = true, now, zone).hasCover)
    assertFalse(testEvent().toOrganizerCard(now, zone).hasCover)
    assertFalse(testEvent().toStaffCard(REJECTED, manages = false, now, zone).hasCover)
  }
}
