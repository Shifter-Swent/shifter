package com.swent.shifter.ui.event

import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.shift.overlaps
import com.swent.shifter.model.shift.slotsOf
import com.swent.shifter.model.team.Team
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * BOTA demo only, never merged: the event creation is simulated. Its form opens filled with the
 * event made the day before, and Create writes nothing: it reads that event, so the sheet shows its
 * join code, C4NDE4, then opens it.
 */
internal object BotaDemo {
  /** The event made for the demo, with its teams, missions and people. */
  const val EVENT_ID = "ESSt75hK0MUdIlyN2z5A"

  /** The team Thibaud joins live, alone in it. */
  const val STAGE_TEAM_ID = "e3a95c07-6b1f-4d84-b2e6-0c9d4f7a8b33"

  /** The shifts Thibaud applies for: Friday from 12:00 to 24:00, Swiss time. */
  val JOIN_SHIFT_IDS =
      setOf(
          "1797591600000",
          "1797598800000",
          "1797606000000",
          "1797613200000",
          "1797620400000",
          "1797627600000",
      )

  /** [picking] with the demo shifts picked, on the demo event only; [picking] itself otherwise. */
  fun joinPicking(eventId: String?, picking: ShiftPicking): ShiftPicking =
      if (eventId != EVENT_ID) picking
      else
          picking.copy(
              pickedShiftIds =
                  picking.shifts.map { it.shiftId }.filter { it in JOIN_SHIFT_IDS }.toSet()
          )

  /**
   * The form as the organizer filled it: the demo event's own fields, from 17.12 12:16 to 18.12
   * 23:00.
   */
  fun form(clock: Clock): CreateEventUiState =
      CreateEventUiState(
          title = "Battle of the Apps",
          description = "Let's win this ;)",
          type = EventType.PARTY,
          address = "Swisstech Convention Center",
          position = GeoPosition(46.52320059429134, 6.564675383269787),
          startDate = LocalDate.of(2026, 12, 17),
          startTime = LocalTime.of(12, 16),
          endDate = LocalDate.of(2026, 12, 18),
          endTime = LocalTime.of(23, 0),
          today = LocalDate.now(clock),
      )

  /** The three teams of the event, as they were set up. */
  fun teams(createdAt: Instant): List<Team> =
      listOf(
              Triple("Security", "shield", "Keep Cloud C safe and the badges checked"),
              Triple("Technical", "wrench", "Sound, lights and screens"),
              Triple("Stage", "megaphone", "Keep the show on time"),
          )
          .mapIndexed { i, (name, icon, description) ->
            Team(
                id = "botaDemoTeam$i",
                eventId = "",
                name = name,
                description = description,
                icon = icon,
                createdAt = createdAt.plusMillis(i.toLong()),
            )
          }

  /** Every slot of [days] the event runs through, all opened. */
  fun slots(days: List<LocalDate>, period: ClosedRange<Instant>, zone: ZoneId) =
      days
          .flatMap { slotsOf(it, zone) }
          .filter { it.overlaps(period.start, period.endInclusive) }
          .toSet()
}
