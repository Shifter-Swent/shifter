// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events

import com.swent.shifter.model.event.DeletedEvent
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventStatus
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.time.formatDay
import com.swent.shifter.model.time.formatTime
import com.swent.shifter.model.time.formatWeekday
import java.time.Instant
import java.time.ZoneId

/**
 * Whether [event] is over: the organizer closed it, or its end has passed. An over event goes to
 * the Past tab of both views.
 */
internal fun isOver(event: Event, now: Instant): Boolean =
    event.status == EventStatus.COMPLETED ||
        event.status == EventStatus.ARCHIVED ||
        !event.endAt.isAfter(now)

/** The card of an event the user organizes: its badge follows the event lifecycle. */
internal fun Event.toOrganizerCard(now: Instant, zone: ZoneId): EventCardUi {
  val badge =
      when {
        isOver(this, now) -> EventBadge.ENDED
        status == EventStatus.ONGOING -> EventBadge.ONGOING
        else -> EventBadge.IN_PREPARATION
      }
  return toCard(badge, EventCardFooter.ORGANIZER, zone)
}

/**
 * The card of an event the user takes part in, or applied to when [status] is not accepted. Its
 * badge follows the user's participation, until the event is over.
 *
 * @param manages whether they manage one of the teams of the event, which names their role; an
 *   event that is over keeps it, since they did manage it.
 * @param pickedShifts whether the application names shifts: while it is pending, they can be
 *   changed. An application to an event with shifts always names one, so one without names none.
 */
internal fun Event.toStaffCard(
    status: MembershipRequestStatus,
    manages: Boolean,
    now: Instant,
    zone: ZoneId,
    pickedShifts: Boolean = false,
): EventCardUi {
  val role = if (manages) EventCardFooter.MANAGER else EventCardFooter.VOLUNTEER
  return when {
    status == MembershipRequestStatus.PENDING ->
        toCard(EventBadge.PENDING_APPROVAL, EventCardFooter.AWAITING_APPROVAL, zone)
            .copy(canChangeShifts = pickedShifts)
    status == MembershipRequestStatus.REJECTED ->
        toCard(EventBadge.REJECTED, EventCardFooter.DECLINED, zone)
    isOver(this, now) -> toCard(EventBadge.ENDED, role, zone)
    else -> toCard(EventBadge.CONFIRMED, role, zone)
  }
}

/**
 * The card of the event [DeletedEvent] stands for, which its organizer deleted (#802): it names the
 * event and its dates, and shows no role. The default cover is the one of an event without a type,
 * since the notice keeps neither its type nor its photo.
 */
internal fun DeletedEvent.toDeletedCard(zone: ZoneId): EventCardUi {
  val (dateLabel, timeLabel) = dateAndTimeLabels(startAt, endAt, zone)
  return EventCardUi(
      id = eventId,
      title = title,
      dateLabel = dateLabel,
      timeLabel = timeLabel,
      badge = EventBadge.DELETED,
      footer = EventCardFooter.DELETED,
  )
}

/**
 * Orders the cards as the screen lists them: the next event first among the upcoming ones, the most
 * recent first among the past ones.
 */
internal fun List<Pair<Event, EventCardUi>>.inDisplayOrder(): List<EventCardUi> =
    map { (event, card) ->
      event.startAt to card
    }
    .inStartOrder()

/**
 * [inDisplayOrder] for cards paired with the instant their event starts, which is all it needs: the
 * cards of a deleted event, whose event is gone, are ordered with the others.
 */
internal fun List<Pair<Instant, EventCardUi>>.inStartOrder(): List<EventCardUi> {
  val (past, upcoming) = partition { (_, card) -> card.badge == EventBadge.ENDED }
  return upcoming.sortedBy { (startAt, _) -> startAt }.map { it.second } +
      past.sortedByDescending { (startAt, _) -> startAt }.map { it.second }
}

private fun Event.toCard(badge: EventBadge, footer: EventCardFooter, zone: ZoneId): EventCardUi {
  val (dateLabel, timeLabel) = dateAndTimeLabels(startAt, endAt, zone)
  return EventCardUi(
      id = id,
      title = title,
      dateLabel = dateLabel,
      timeLabel = timeLabel,
      badge = badge,
      footer = footer,
      type = type,
      hasCover = hasCover,
  )
}

/**
 * "Sat 14 Jun 2025" and "08:00 – 14:00" within a day; "21 Jul – 26 Jul 2026" and "12:00 – 21:30"
 * across days, with the year on the start too when it differs: "30 Dec 2026 – 2 Jan 2027". Times
 * are shown in [zone], the device's time zone in the app.
 */
private fun dateAndTimeLabels(
    startAt: Instant,
    endAt: Instant,
    zone: ZoneId,
): Pair<String, String> {
  val startDay = startAt.atZone(zone).toLocalDate()
  val endDay = endAt.atZone(zone).toLocalDate()
  val dateLabel =
      if (startDay == endDay) startDay.formatWeekday(withYear = true)
      else {
        val startDate = startDay.formatDay(withYear = startDay.year != endDay.year)
        "$startDate – ${endDay.formatDay(withYear = true)}"
      }
  return dateLabel to "${startAt.formatTime(zone)} – ${endAt.formatTime(zone)}"
}
