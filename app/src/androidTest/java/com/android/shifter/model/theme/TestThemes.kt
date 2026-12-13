// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.theme

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry

/**
 * The theme of the instrumented tests, in a file of their own, never the `theme` file of the app,
 * which a kept emulator would carry from one run to the next.
 */
object TestThemes {

  /** A repository on the test file, emptied first, so each test starts on the phone's theme. */
  fun freshRepository(): SharedPreferencesThemeRepository {
    val preferences =
        InstrumentationRegistry.getInstrumentation()
            .targetContext
            .getSharedPreferences("theme_test", Context.MODE_PRIVATE)
    preferences.edit().clear().commit()
    return SharedPreferencesThemeRepository(preferences)
  }
}
