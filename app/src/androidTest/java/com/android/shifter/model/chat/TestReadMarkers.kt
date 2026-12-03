// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.chat

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking

/**
 * The read markers of the instrumented tests, on a file of their own in the cache of the app, never
 * on the `read_markers` file of the app, which a kept emulator would carry from one run to the
 * next.
 */
object TestReadMarkers {

  /** One store for the whole test process: two stores on the same file would throw. */
  private val dataStore by lazy {
    PreferenceDataStoreFactory.create {
      File(
          InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
          "read_markers_test.preferences_pb",
      )
    }
  }

  /** A repository on the test file, emptied first, so each test starts with no marker. */
  fun freshRepository(): DataStoreReadMarkerRepository {
    runBlocking { dataStore.edit { it.clear() } }
    return DataStoreReadMarkerRepository(dataStore)
  }
}
