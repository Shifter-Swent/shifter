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

  @Test
  fun noTutorialIsSeen_atFirst() {
    val progress = TutorialProgress.of(context)

    assertFalse(progress.isSeen(UserMode.VOLUNTEER))
    assertFalse(progress.isSeen(UserMode.ORGANIZER))
  }

  @Test
  fun markSeen_marksThatModeOnly() {
    val progress = TutorialProgress.of(context)

    progress.markSeen(UserMode.ORGANIZER)

    assertTrue(progress.isSeen(UserMode.ORGANIZER))
    assertFalse(progress.isSeen(UserMode.VOLUNTEER))
  }

  @Test
  fun markSeen_isKeptForTheNextLaunch() {
    TutorialProgress.of(context).markSeen(UserMode.VOLUNTEER)

    // A new instance reads the same file, as the app does at its next launch.
    assertTrue(TutorialProgress.of(context).isSeen(UserMode.VOLUNTEER))
  }
}
