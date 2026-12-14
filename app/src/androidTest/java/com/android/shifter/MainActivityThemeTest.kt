// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter

import android.content.res.Configuration
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.WindowCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.shifter.firebase.AuthEmulator
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.model.RepositoryProviderFactory
import com.swent.shifter.model.theme.ThemeChoice
import com.swent.shifter.model.theme.ThemeRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith

/**
 * Verifies the one thing only the activity can show: that it opens on the theme chosen rather than
 * on the phone's own mode. The system bars are what is read, since they follow the theme the app
 * draws.
 *
 * It does not verify that another run of the app reads the choice back from the file: the activity
 * and this test share the one repository `RepositoryProviderFactory.production` holds, which reads
 * its file once, when it is built. Reading it back is `SharedPreferencesThemeRepositoryTest`'s, and
 * the two together cover a choice outliving the app.
 *
 * The only test to use the app's own store rather than `TestThemes`, for that same reason: a store
 * of the test's own would never reach the activity. It puts back the theme it found.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityThemeTest {

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  /** The theme the phone is not in, so following it can only come from the choice kept. */
  private val kept =
      if (
          context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
              Configuration.UI_MODE_NIGHT_YES
      ) {
        ThemeChoice.LIGHT
      } else {
        ThemeChoice.DARK
      }

  private lateinit var themes: ThemeRepository
  private lateinit var before: ThemeChoice

  // Runs before the activity launches, since MainActivity reads the theme in onCreate. It keeps
  // [kept] through the repository the activity itself will read: the file is read once, when the
  // repository is built, so a test writing the file would be ignored by a repository another test
  // in the same process has already built. Wiring the emulator first, as `MainActivityTest` does,
  // keeps `RepositoryProviderFactory.production` off the production backend.
  @get:Rule(order = 0)
  val themeKept =
      object : ExternalResource() {
        override fun before() {
          FirestoreEmulator.firestore
          AuthEmulator.auth.signOut()
          themes = RepositoryProviderFactory.production(context).themeRepository
          before = themes.choice.value
          runBlocking { themes.choose(kept) }
        }

        override fun after() {
          runBlocking { themes.choose(before) }
        }
      }

  @get:Rule(order = 1) val composeTestRule = createAndroidComposeRule<MainActivity>()

  @Test
  fun launch_drawsTheThemeKeptOnThePhone() {
    composeTestRule.waitForIdle()

    // The bars follow the theme the app draws, so they tell which one it opened on.
    val window = composeTestRule.activity.window
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    assertEquals(kept == ThemeChoice.LIGHT, controller.isAppearanceLightStatusBars)
  }
}
