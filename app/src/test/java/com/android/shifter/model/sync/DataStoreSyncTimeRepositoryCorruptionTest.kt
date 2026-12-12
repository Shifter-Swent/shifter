// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Covers the store of the app, [DataStoreSyncTimeRepository.of], on its own file: a corrupt file
 * must lose the times, not break the screens that show them.
 */
@RunWith(RobolectricTestRunner::class)
class DataStoreSyncTimeRepositoryCorruptionTest {

  @Test
  fun lastSynced_withACorruptFile_isNull() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    File(context.filesDir, "datastore/sync_times.preferences_pb").apply {
      parentFile?.mkdirs()
      writeBytes(byteArrayOf(0x7F, 0x00, 0x13, 0x37))
    }

    val repository = DataStoreSyncTimeRepository.of(context)

    assertNull(repository.lastSynced("alice", SyncScope.Event("event-1")).first())
  }
}
