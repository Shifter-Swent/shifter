// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Covers the store of the app, [DataStoreSyncTimeRepository.of], on its own file: a corrupt file
 * must lose the times, not break the screens that show them nor the syncs that mark them.
 */
@RunWith(RobolectricTestRunner::class)
class DataStoreSyncTimeRepositoryCorruptionTest {

  /**
   * Reading alone would pass without the file being replaced, as a read error gives no time while
   * it lasts: the write is what fails on a corrupt file that was kept.
   */
  @Test
  fun markSynced_onACorruptFile_replacesItAndKeepsTheNewTime() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    File(context.filesDir, "datastore/sync_times.preferences_pb").apply {
      parentFile?.mkdirs()
      // Not a protocol buffer: its first field has a wire type that does not exist.
      writeBytes(byteArrayOf(0x7F, 0x00, 0x13, 0x37))
    }
    val repository = DataStoreSyncTimeRepository.of(context)
    val event = SyncScope.Event("event-1")
    val noon = Instant.parse("2026-12-11T12:00:00Z")

    repository.markSynced("alice", event, noon)

    assertEquals(noon, repository.lastSynced("alice", event).first())
  }
}
