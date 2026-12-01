// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.location

import android.Manifest
import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.testing.TestLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.location.LocationStatus
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/**
 * The gate reads the permissions again when the screen resumes: granting only the approximate
 * location in the settings leaves the status denied, and the card must still follow (#750).
 */
@RunWith(AndroidJUnit4::class)
class LocationPermissionGateLifecycleTest {
  @get:Rule val compose = createComposeRule()

  private val owner = TestLifecycleOwner(Lifecycle.State.RESUMED)

  @Test
  fun resume_afterTheApproximateLocationIsGranted_saysOnlyThePreciseLocationIsMissing() {
    compose.setContent {
      CompositionLocalProvider(LocalLifecycleOwner provides owner) {
        ShifterTheme {
          LocationPermissionGate(status = LocationStatus.DENIED, onRefreshStatus = {})
        }
      }
    }
    compose.onNodeWithText("Allow location").assertIsDisplayed()

    // The user leaves for the settings and only allows the approximate location there.
    compose.runOnIdle { owner.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE) }
    shadowOf(ApplicationProvider.getApplicationContext<Application>())
        .grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
    compose.runOnIdle { owner.handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }

    compose
        .onNodeWithText("Only your approximate location is allowed", substring = true)
        .assertIsDisplayed()
  }
}
