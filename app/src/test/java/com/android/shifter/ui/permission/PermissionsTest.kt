// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.permission

import android.Manifest
import android.app.Activity
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** Unit tests for the shared permission helpers of `Permissions.kt`. */
@RunWith(AndroidJUnit4::class)
class PermissionsTest {

  @Test
  fun shouldShowRationale_withoutActivity_isFalse() {
    val activity: Activity? = null

    assertFalse(activity.shouldShowRationale(Manifest.permission.CAMERA))
  }
}
