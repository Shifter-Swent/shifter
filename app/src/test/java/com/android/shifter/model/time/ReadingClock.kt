// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.time

import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * A [Clock] that reads [now] each time it is asked, so a fake built on it, such as
 * `FakeMissionRepository`, follows the time a test reads and moves, instead of the real date
 * (#680).
 */
fun clockReading(zone: ZoneId = ZoneOffset.UTC, now: () -> Instant): Clock = ReadingClock(zone, now)

private class ReadingClock(private val zone: ZoneId, private val now: () -> Instant) : Clock() {
  override fun getZone(): ZoneId = zone

  override fun withZone(zone: ZoneId): Clock = ReadingClock(zone, now)

  override fun instant(): Instant = now()
}
