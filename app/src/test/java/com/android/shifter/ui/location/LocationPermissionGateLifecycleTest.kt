// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.location

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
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
 * The gate reads the permissions and the rationale again after the dialog and when the screen
 * resumes: a change made there or in the settings may change nothing else the gate holds (#750).
 */
@RunWith(AndroidJUnit4::class)
class LocationPermissionGateLifecycleTest {
  @get:Rule val compose = createComposeRule()

  private val app = ApplicationProvider.getApplicationContext<Application>()
  private val owner = TestLifecycleOwner(Lifecycle.State.RESUMED)

  /** What the user does in the next permission dialog, before Android answers the gate. */
  private var inTheDialog: () -> Unit = {}

  /** Replaces the permission dialog: runs [inTheDialog], then answers with what is granted. */
  private val dialog =
      object : ActivityResultRegistryOwner {
        override val activityResultRegistry =
            object : ActivityResultRegistry() {
              override fun <I, O> onLaunch(
                  requestCode: Int,
                  contract: ActivityResultContract<I, O>,
                  input: I,
                  options: ActivityOptionsCompat?,
              ) {
                inTheDialog()
                val permissions = (input as Array<*>).map { it as String }
                dispatchResult(
                    requestCode,
                    permissions.associateWith {
                      app.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
                    },
                )
              }
            }
      }

  private fun setContent() {
    compose.setContent {
      CompositionLocalProvider(
          LocalLifecycleOwner provides owner,
          LocalActivityResultRegistryOwner provides dialog,
      ) {
        ShifterTheme {
          LocationPermissionGate(status = LocationStatus.DENIED, onRefreshStatus = {})
        }
      }
    }
  }

  private fun setRationale(show: Boolean) =
      shadowOf(app.packageManager)
          .setShouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION, show)

  @Test
  fun resume_afterTheApproximateLocationIsGranted_saysOnlyThePreciseLocationIsMissing() {
    setContent()
    compose.onNodeWithText("Allow location").assertIsDisplayed()

    // The user leaves for the settings and only allows the approximate location there.
    compose.runOnIdle { owner.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE) }
    shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
    compose.runOnIdle { owner.handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }

    compose
        .onNodeWithText("Only your approximate location is allowed", substring = true)
        .assertIsDisplayed()
  }

  @Test
  fun request_refusedForGood_opensTheSettingsNext() {
    setRationale(true)
    setContent()
    // A first refusal: Android can still ask.
    compose.onNodeWithText("Allow location").performClick()
    compose.onNodeWithText("Allow location").assertIsDisplayed()

    // The second refusal is for good: only the rationale changes.
    inTheDialog = { setRationale(false) }
    compose.onNodeWithText("Allow location").performClick()

    compose.onNodeWithText("Open settings").assertIsDisplayed()
  }

  @Test
  fun request_approximateChosen_offersThePreciseDialog() {
    setContent()

    // "Approximate" in the first dialog: no rationale, but Android still asks for the precise one.
    inTheDialog = { shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION) }
    compose.onNodeWithText("Allow location").performClick()

    compose.onNodeWithText("Allow precise location").assertIsDisplayed()
  }

  @Test
  fun request_keepingTheApproximateLocation_opensTheSettingsNext() {
    shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
    setContent()
    compose.onNodeWithText("Allow precise location").assertIsDisplayed()

    // "Keep approximate location" in the dialog for the precise one.
    compose.onNodeWithText("Allow precise location").performClick()

    compose.onNodeWithText("Open settings").assertIsDisplayed()
  }
}
