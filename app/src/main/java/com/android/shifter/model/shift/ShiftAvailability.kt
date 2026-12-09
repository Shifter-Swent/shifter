// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.shift

import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.schedule.TimeSlot
import com.swent.shifter.model.schedule.merged
import com.swent.shifter.model.time.formatDayOfWeek
import com.swent.shifter.model.time.formatHour
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * The stretches of time [slots] cover, sorted by start, the slots that follow each other back to
 * back joined into one: "Sat 10–12" and "Sat 12–14" give "Sat 10–14", also across midnight. It is
 * the availability of a volunteer who chose the shifts of these slots, which candidates read from
 * the shifts' public slots (#474).
 *
 * Joined by [merged], as the schedule proposal joins a volunteer's free time.
 */
fun availabilityOf(slots: Collection<ShiftSlot>): List<AvailabilitySlot> =
    merged(slots.map { TimeSlot(it.startAt, it.endAt) }).map { AvailabilitySlot(it.start, it.end) }

/**
 * This stretch as the shifts are summed up, in whole hours in [zone]: "Fri 18–20" within a day,
 * "Fri 22–24" up to midnight, and "Fri 22–Sat 02" when it runs into another day.
 */
fun AvailabilitySlot.formatShiftHours(zone: ZoneId): String {
  val start = startAt.atZone(zone)
  val end = endAt.atZone(zone)
  val startDay = start.toLocalDate()
  val endsAtMidnight = end.toLocalTime() == LocalTime.MIDNIGHT
  val from = "${startDay.formatDayOfWeek()} ${formatHour(start.hour)}"
  return when {
    end.toLocalDate() == startDay -> "$from–${formatHour(end.hour)}"
    endsAtMidnight && end.toLocalDate() == startDay.plusDays(1) -> "$from–24"
    else -> "$from–${end.toLocalDate().formatDayOfWeek()} ${formatHour(end.hour)}"
  }
}

/** A day as the organizer's requests write it: "Fri 19". */
private fun LocalDate.formatShortDay(): String = "${formatDayOfWeek()} $dayOfMonth"

/** The days these stretches start on in [zone], in order and once each: "Fri 19, Sat 20". */
fun List<AvailabilitySlot>.formatStartDays(zone: ZoneId): String {
  val days = map { it.startAt.atZone(zone).toLocalDate() }.distinct()
  return days.joinToString(", ") { it.formatShortDay() }
}

/**
 * The days these stretches start on in [zone], from the first to the last: "Sat 20" for one day,
 * "Fri 19 - Sun 21" for several, and an empty text without stretches.
 */
fun List<AvailabilitySlot>.formatDaySpan(zone: ZoneId): String {
  val days = map { it.startAt.atZone(zone).toLocalDate() }
  val first = days.minOrNull() ?: return ""
  val last = days.max()
  return if (first == last) first.formatShortDay()
  else "${first.formatShortDay()} - ${last.formatShortDay()}"
}

/**
 * This stretch with its day and hours in [zone], as a request lists it: "Fri 19: 18h – 20h", "Fri
 * 19: 22h – 24h" up to midnight, and "Fri 19: 22h – Sat 20: 02h" when it runs into another day.
 */
fun AvailabilitySlot.formatStretch(zone: ZoneId): String {
  val start = startAt.atZone(zone)
  val end = endAt.atZone(zone)
  val startDay = start.toLocalDate()
  val from = "${startDay.formatShortDay()}: ${formatHour(start.hour)}h"
  return when {
    end.toLocalDate() == startDay -> "$from – ${formatHour(end.hour)}h"
    end.toLocalTime() == LocalTime.MIDNIGHT && end.toLocalDate() == startDay.plusDays(1) ->
        "$from – 24h"
    else -> "$from – ${end.toLocalDate().formatShortDay()}: ${formatHour(end.hour)}h"
  }
}
