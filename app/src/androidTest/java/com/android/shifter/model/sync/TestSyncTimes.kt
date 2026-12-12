// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.sync

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking

/**
 * The sync times of the instrumented tests, on a file of their own in the cache of the app, never
 * on the `sync_times` file of the app, which a kept emulator would carry from one run to the next.
 */
object TestSyncTimes {

  /** One store for the whole test process: two stores on the same file would throw. */
  private val dataStore by lazy {
    PreferenceDataStoreFactory.create {
      File(
          InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
          "sync_times_test.preferences_pb",
      )
    }
  }

  /** A repository on the test file, emptied first, so each test starts with no sync time. */
  fun freshRepository(): DataStoreSyncTimeRepository {
    runBlocking { dataStore.edit { it.clear() } }
    return DataStoreSyncTimeRepository(dataStore)
  }
}
