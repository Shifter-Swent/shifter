// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components.time

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalResources
import com.swent.shifter.R
import com.swent.shifter.model.time.formatDay
import com.swent.shifter.model.time.formatTime
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * The [duration] as the now card writes it: "25 min", "1 h", "1 h 05". Rounded down to the minute
 * and never negative; for a countdown, give it [minutesLeft] so it does not read "0 min" while time
 * is left.
 */
fun formatDuration(resources: Resources, duration: Duration): String {
  val minutes = duration.toMinutes().coerceAtLeast(0)
  val hours = minutes / MINUTES_PER_HOUR
  val rest = minutes % MINUTES_PER_HOUR
  return when {
    hours == 0L -> resources.getString(R.string.now_card_minutes, rest)
    rest == 0L -> resources.getString(R.string.now_card_hours, hours)
    else -> resources.getString(R.string.now_card_hours_minutes, hours, rest)
  }
}

/** [formatDuration] with the composition's resources, updated when the configuration changes. */
@Composable
@ReadOnlyComposable
fun formatDuration(duration: Duration): String = formatDuration(LocalResources.current, duration)

/**
 * The time from [now] until [to], rounded up to the minute, and zero once [to] has passed: a
 * countdown reads "1 min" in its last seconds, then nothing.
 */
fun minutesLeft(now: Instant, to: Instant): Duration {
  val left = Duration.between(now, to)
  if (!left.isPositive) return Duration.ZERO
  val minutes = left.toMinutes()
  return Duration.ofMinutes(if (left == Duration.ofMinutes(minutes)) minutes else minutes + 1)
}

/**
 * When data was last synced, as the offline notice says it: "Last synced at 09:12" when [at] is on
 * the same day as [now] in [zone], "Last synced on 10 Dec at 09:12" on an earlier day, with the
 * year when it is not [now]'s.
 */
fun formatLastSynced(resources: Resources, at: Instant, now: Instant, zone: ZoneId): String {
  val time = at.formatTime(zone)
  val day = at.atZone(zone).toLocalDate()
  val today = now.atZone(zone).toLocalDate()
  if (day == today) return resources.getString(R.string.offline_last_synced_today, time)
  val date = day.formatDay(withYear = day.year != today.year)
  return resources.getString(R.string.offline_last_synced_day, date, time)
}

private const val MINUTES_PER_HOUR = 60L
