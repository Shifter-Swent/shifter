// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.tutorial

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.user.UserMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TutorialProgressTest {

  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val progress = TutorialProgress(context)

  @Test
  fun isSeen_atFirst_isFalse() {
    assertFalse(progress.isSeen(UID, UserMode.VOLUNTEER))
    assertFalse(progress.isSeen(UID, UserMode.ORGANIZER))
  }

  @Test
  fun markSeen_marksThatModeOnly() {
    progress.markSeen(UID, UserMode.ORGANIZER)

    assertTrue(progress.isSeen(UID, UserMode.ORGANIZER))
    assertFalse(progress.isSeen(UID, UserMode.VOLUNTEER))
  }

  @Test
  fun markSeen_marksForThatAccountOnly() {
    progress.markSeen(UID, UserMode.VOLUNTEER)

    assertFalse(progress.isSeen(OTHER, UserMode.VOLUNTEER))
  }

  @Test
  fun markSeen_isKeptForTheNextLaunch() {
    progress.markSeen(UID, UserMode.VOLUNTEER)

    // A new instance reads the same file, as the app does at its next launch.
    assertTrue(TutorialProgress(context).isSeen(UID, UserMode.VOLUNTEER))
  }

  private companion object {
    const val UID = "uid-1"
    const val OTHER = "uid-2"
  }
}
