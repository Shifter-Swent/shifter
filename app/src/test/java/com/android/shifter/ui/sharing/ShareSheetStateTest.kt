// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.sharing

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.testing.TestLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.R
import com.swent.shifter.ui.event.EventCreatedUiState
import com.swent.shifter.ui.theme.ShifterTheme
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Covers, through [SharingContent], that Share and Export open one share sheet per tap (#1148):
 * both stay disabled from a tap until the organizer is back from the sheet, or until
 * [ShareSheetState.SHEET_OPEN_TIMEOUT_MILLIS] when no sheet shows, and are freed at once when the
 * image cannot be written. The sheet opening and closing is the screen paused and resumed.
 */
@RunWith(AndroidJUnit4::class)
class ShareSheetStateTest {

  @get:Rule val compose = createComposeRule()

  private val owner = TestLifecycleOwner(Lifecycle.State.RESUMED)

  private val loaded =
      EventCreatedUiState(eventTitle = "City Marathon 2025", joinCode = "ABC234", isLoading = false)

  private var shares = 0

  private var exports = 0

  private val exportFailed =
      ApplicationProvider.getApplicationContext<Context>().getString(R.string.sharing_export_failed)

  private fun setContent(
      exportFailure: Exception? = null,
      exportDone: CompletableDeferred<Unit>? = null,
  ) {
    compose.setContent {
      CompositionLocalProvider(LocalLifecycleOwner provides owner) {
        ShifterTheme {
          SharingContent(
              loaded,
              onShare = { _, _ -> shares++ },
              onExport = { _, _ ->
                exports++
                exportDone?.await()
                exportFailure?.let { throw it }
              },
              onRetry = {},
          )
        }
      }
    }
  }

  private fun node(tag: String) = compose.onNodeWithTag(tag)

  private fun tap(tag: String) {
    node(tag).performScrollTo().performClick()
  }

  /** The share sheet shows over the screen, which is paused. */
  private fun sheetShows() = compose.runOnIdle {
    owner.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
  }

  /** The share sheet closes, and the screen is resumed. */
  private fun sheetCloses() = compose.runOnIdle {
    owner.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
  }

  private fun assertButtonsEnabled(enabled: Boolean) {
    listOf(SharingScreenTestTags.SHARE_BUTTON, SharingScreenTestTags.EXPORT_BUTTON).forEach {
      if (enabled) node(it).assertIsEnabled() else node(it).assertIsNotEnabled()
    }
  }

  @Test
  fun share_tappedTwice_sharesOnce() {
    setContent()

    tap(SharingScreenTestTags.SHARE_BUTTON)
    tap(SharingScreenTestTags.SHARE_BUTTON)

    assertEquals(1, shares)
  }

  @Test
  fun share_thenExport_opensOneSheet() {
    setContent()

    tap(SharingScreenTestTags.SHARE_BUTTON)
    tap(SharingScreenTestTags.EXPORT_BUTTON)

    assertEquals(1, shares)
    assertEquals(0, exports)
  }

  @Test
  fun export_tappedTwiceAfterTheImageIsWritten_exportsOnce() {
    setContent()

    tap(SharingScreenTestTags.EXPORT_BUTTON)
    tap(SharingScreenTestTags.EXPORT_BUTTON)

    assertEquals(1, exports)
  }

  @Test
  fun export_whileTheImageIsWritten_disablesBothButtons() {
    val exportDone = CompletableDeferred<Unit>()
    setContent(exportDone = exportDone)

    tap(SharingScreenTestTags.EXPORT_BUTTON)
    assertButtonsEnabled(false)
    exportDone.complete(Unit)

    // The image is written, and its sheet is on its way.
    assertButtonsEnabled(false)
  }

  @Test
  fun share_whenTheSheetCloses_enablesTheButtonsAgain() {
    setContent()

    tap(SharingScreenTestTags.SHARE_BUTTON)
    sheetShows()
    assertButtonsEnabled(false)
    sheetCloses()

    assertButtonsEnabled(true)
  }

  @Test
  fun export_whenTheSheetCloses_enablesTheButtonsAgain() {
    setContent()

    tap(SharingScreenTestTags.EXPORT_BUTTON)
    sheetShows()
    assertButtonsEnabled(false)
    sheetCloses()

    assertButtonsEnabled(true)
  }

  @Test
  fun share_whenTheSheetNeverShows_enablesTheButtonsAfterTheDelay() {
    setContent()
    compose.mainClock.autoAdvance = false

    tap(SharingScreenTestTags.SHARE_BUTTON)
    compose.mainClock.advanceTimeBy(ShareSheetState.SHEET_OPEN_TIMEOUT_MILLIS - 500)
    assertButtonsEnabled(false)
    compose.mainClock.advanceTimeBy(1_000)

    assertButtonsEnabled(true)
  }

  @Test
  fun share_whileTheSheetIsShown_staysDisabledPastTheDelay() {
    setContent()
    compose.mainClock.autoAdvance = false

    tap(SharingScreenTestTags.SHARE_BUTTON)
    sheetShows()
    compose.mainClock.advanceTimeBy(ShareSheetState.SHEET_OPEN_TIMEOUT_MILLIS * 2)

    // The organizer may take as long as they like to pick an app.
    assertButtonsEnabled(false)
  }

  @Test
  fun export_whenTheImageCannotBeWritten_enablesTheButtonsAndSaysSo() {
    setContent(exportFailure = IOException("No space left"))

    tap(SharingScreenTestTags.EXPORT_BUTTON)

    assertButtonsEnabled(true)
    compose.onNodeWithText(exportFailed).assertIsDisplayed()
    // The message times out, which ends the failure's handling.
    compose.mainClock.advanceTimeBy(SNACKBAR_TIMEOUT_MILLIS)
    compose.waitUntil { compose.onAllNodesWithText(exportFailed).fetchSemanticsNodes().isEmpty() }
  }

  private companion object {
    /** Longer than a short snackbar shows. */
    const val SNACKBAR_TIMEOUT_MILLIS = 10_000L
  }
}
