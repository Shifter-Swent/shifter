// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components.time

import android.content.Context
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FormatLastSyncedTest {

  private val resources: Resources = ApplicationProvider.getApplicationContext<Context>().resources

  private fun format(at: String, now: String, zone: ZoneId = ZoneOffset.UTC) =
      formatLastSynced(resources, Instant.parse(at), Instant.parse(now), zone)

  @Test
  fun formatLastSynced_today_writesTheTime() {
    assertEquals(
        "Last synced at 09:12",
        format(at = "2026-12-10T09:12:00Z", now = "2026-12-10T15:40:00Z"),
    )
  }

  @Test
  fun formatLastSynced_anEarlierDay_writesTheDayAndTime() {
    assertEquals(
        "Last synced on 10 Dec at 09:12",
        format(at = "2026-12-10T09:12:00Z", now = "2026-12-11T08:00:00Z"),
    )
  }

  @Test
  fun formatLastSynced_anEarlierYear_writesTheYear() {
    assertEquals(
        "Last synced on 31 Dec 2026 at 23:50",
        format(at = "2026-12-31T23:50:00Z", now = "2027-01-01T00:10:00Z"),
    )
  }

  @Test
  fun formatLastSynced_decidesTheDayInTheZone() {
    // 23:30 UTC is already the next day in Zurich, as now is.
    assertEquals(
        "Last synced at 00:30",
        format(
            at = "2026-12-10T23:30:00Z",
            now = "2026-12-11T08:00:00Z",
            zone = ZoneId.of("Europe/Zurich"),
        ),
    )
  }
}
