// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.testing.TestLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * How Settings follows whether Android shows Shifter's notifications (#764): the banner while they
 * are off, its button to the app's settings, and the banner gone at the next resume once they are
 * turned on.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsRouteNotificationsTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val app = ApplicationProvider.getApplicationContext<Context>()
  private val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
  private val owner = TestLifecycleOwner(Lifecycle.State.RESUMED)
  private val started = mutableListOf<Intent>()

  private val settings = mockk<SettingsViewModel>(relaxed = true)
  private val deletion = mockk<AccountDeletionViewModel>(relaxed = true)

  init {
    every { settings.uiState } returns MutableStateFlow(SettingsUiState())
    every { deletion.state } returns MutableStateFlow(AccountDeletionState.Idle)
  }

  @Test
  fun route_withNotificationsOff_showsTheBanner() {
    notifications.setNotificationsEnabled(false)

    setRoute()

    banner().performScrollTo().assertIsDisplayed()
  }

  @Test
  fun route_withNotificationsOn_hidesTheBanner() {
    notifications.setNotificationsEnabled(true)

    setRoute()

    banner().assertDoesNotExist()
  }

  @Test
  fun openSettings_opensTheAppSettings() {
    notifications.setNotificationsEnabled(false)
    setRoute()

    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.OPEN_NOTIFICATION_SETTINGS_BUTTON)
        .performScrollTo()
        .performClick()

    val intent = started.single()
    assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
    assertEquals("package", intent.data?.scheme)
    assertEquals(app.packageName, intent.data?.schemeSpecificPart)
  }

  @Test
  fun notificationsTurnedOnInAndroid_hidesTheBannerOnResume() {
    notifications.setNotificationsEnabled(false)
    setRoute()
    banner().performScrollTo().assertIsDisplayed()

    // The user leaves for the system settings and turns notifications on there.
    composeTestRule.runOnIdle { owner.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE) }
    notifications.setNotificationsEnabled(true)
    composeTestRule.runOnIdle { owner.handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }

    banner().assertDoesNotExist()
  }

  private fun banner() =
      composeTestRule.onNodeWithTag(SettingsScreenTestTags.NOTIFICATIONS_OFF_BANNER)

  private fun setRoute() {
    composeTestRule.setContent {
      val context = LocalContext.current
      // Records the settings opened instead of starting them.
      val recording = remember {
        object : ContextWrapper(context) {
          override fun startActivity(intent: Intent) {
            started += intent
          }
        }
      }
      CompositionLocalProvider(
          LocalContext provides recording,
          LocalLifecycleOwner provides owner,
      ) {
        SettingsRoute(
            onBack = {},
            onSignedOut = {},
            onModeChanged = {},
            onOpenBlockedPeople = {},
            onReplayTutorial = {},
            viewModel = settings,
            deletion = deletion,
            onDeletionStarted = {},
            credentialManager = mockk<CredentialManager>(relaxed = true),
        )
      }
    }
  }
}
