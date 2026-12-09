// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.tutorial

import android.content.Context
import androidx.core.content.edit
import androidx.test.platform.app.InstrumentationRegistry

/**
 * The tutorial progress of the instrumented tests, on a preferences file of their own, never on the
 * app's, which a kept emulator would carry from one run to the next.
 */
object TestTutorialProgress {

  /** A progress on the test file, emptied first, so each test starts with no tutorial seen. */
  fun fresh(): TutorialProgress {
    val preferences =
        InstrumentationRegistry.getInstrumentation()
            .targetContext
            .getSharedPreferences("tutorial_progress_test", Context.MODE_PRIVATE)
    preferences.edit(commit = true) { clear() }
    return TutorialProgress(preferences)
  }
}
