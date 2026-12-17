// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.sharing

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.shifter.R
import com.swent.shifter.ui.components.FakeClipboard
import com.swent.shifter.ui.event.EventCreatedError
import com.swent.shifter.ui.event.EventCreatedUiState
import com.swent.shifter.ui.theme.ShifterTheme
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharingContentTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val loaded =
      EventCreatedUiState(eventTitle = "City Marathon 2025", joinCode = "ABC234", isLoading = false)

  private val clipboard = FakeClipboard()

  /** What the share button was called with, as (event title, join code). */
  private val shared = mutableListOf<Pair<String, String>>()

  /** What the export button was called with, as (event title, join code). */
  private val exported = mutableListOf<Pair<String, String>>()

  private fun setContent(
      state: EventCreatedUiState,
      exportFailure: Exception? = null,
      exportDone: CompletableDeferred<Unit>? = null,
      onRetry: () -> Unit = {},
  ) {
    composeTestRule.setContent {
      ShifterTheme {
        CompositionLocalProvider(LocalClipboard provides clipboard) {
          SharingContent(
              state,
              onShare = { eventTitle, joinCode -> shared.add(eventTitle to joinCode) },
              onExport = { eventTitle, joinCode ->
                exported.add(eventTitle to joinCode)
                exportDone?.await()
                exportFailure?.let { throw it }
              },
              onRetry = onRetry,
          )
        }
      }
    }
  }

  private fun node(tag: String) = composeTestRule.onNodeWithTag(tag)

  private fun string(id: Int) =
      InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

  @Test
  fun loaded_showsTheQrCodeAndTheCode() {
    setContent(loaded)

    node(SharingScreenTestTags.QR_CODE).assertIsDisplayed()
    node(SharingScreenTestTags.JOIN_CODE).assertTextEquals("ABC234")
    composeTestRule.onNodeWithText(string(R.string.event_join_code_label_short)).assertIsDisplayed()
    composeTestRule.onNodeWithText(string(R.string.sharing_hint)).assertIsDisplayed()
  }

  @Test
  fun loaded_withAnEmptyCode_showsNoQrCode() {
    // QrCodeImage cannot draw an empty code: the square stays empty rather than crash.
    setContent(loaded.copy(joinCode = ""))

    node(SharingScreenTestTags.QR_CODE).assertDoesNotExist()
    node(SharingScreenTestTags.LOADING_INDICATOR).assertDoesNotExist()
  }

  @Test
  fun copy_putsTheCodeInTheClipboardAndConfirmsIt() {
    setContent(loaded)

    node(SharingScreenTestTags.COPY_BUTTON).performScrollTo().performClick()

    composeTestRule.waitUntil { clipboard.text != null }
    assertEquals("ABC234", clipboard.text)
    composeTestRule.onNodeWithText(string(R.string.event_join_code_copied)).assertIsDisplayed()
  }

  @Test
  fun copy_showsTheMessageAboveTheButtons() {
    setContent(loaded)

    node(SharingScreenTestTags.COPY_BUTTON).performScrollTo().performClick()

    composeTestRule.waitUntil { clipboard.text != null }
    val message = composeTestRule.onNodeWithText(string(R.string.event_join_code_copied))
    message.assertIsDisplayed()
    // Covering them would leave Share and Export untappable while it shows.
    val messageBottom = message.getUnclippedBoundsInRoot().bottom
    assertTrue(
        messageBottom <= node(SharingScreenTestTags.SHARE_BUTTON).getUnclippedBoundsInRoot().top
    )
  }

  @Test
  fun copy_whenTheClipboardRefuses_saysTheCopyFailed() {
    clipboard.failure = SecurityException("Clipboard access denied")
    setContent(loaded)

    node(SharingScreenTestTags.COPY_BUTTON).performScrollTo().performClick()

    composeTestRule.waitUntil {
      composeTestRule
          .onAllNodesWithText(string(R.string.event_join_code_copy_failed))
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    composeTestRule.onNodeWithText(string(R.string.event_join_code_copied)).assertDoesNotExist()
    assertEquals(null, clipboard.text)
  }

  @Test
  fun share_sendsTheEventAndItsCode() {
    setContent(loaded)

    node(SharingScreenTestTags.SHARE_BUTTON).performScrollTo().performClick()

    assertEquals(listOf("City Marathon 2025" to "ABC234"), shared)
  }

  @Test
  fun export_sendsTheEventAndItsCodeAsAnImage() {
    setContent(loaded)

    node(SharingScreenTestTags.EXPORT_BUTTON).performScrollTo().assertIsEnabled().performClick()

    composeTestRule.waitForIdle()
    assertEquals(listOf("City Marathon 2025" to "ABC234"), exported)
    // Only the image: the message is the other button's.
    assertEquals(emptyList<Pair<String, String>>(), shared)
    composeTestRule.onNodeWithText(string(R.string.sharing_export_failed)).assertDoesNotExist()
  }

  @Test
  fun export_whenTheImageCannotBeWritten_saysTheExportFailed() {
    setContent(loaded, exportFailure = IOException("No space left"))

    node(SharingScreenTestTags.EXPORT_BUTTON).performScrollTo().performClick()

    composeTestRule.waitUntil {
      composeTestRule
          .onAllNodesWithText(string(R.string.sharing_export_failed))
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    composeTestRule.onNodeWithText(string(R.string.sharing_export_failed)).assertIsDisplayed()
    // Enabled again while the message shows, so the organizer can retry at once.
    node(SharingScreenTestTags.EXPORT_BUTTON).assertIsEnabled()
  }

  @OptIn(ExperimentalTestApi::class)
  @Test
  fun export_disablesTheButtonUntilTheSheetHadTimeToShow() {
    val exportDone = CompletableDeferred<Unit>()
    setContent(loaded, exportDone = exportDone)

    node(SharingScreenTestTags.EXPORT_BUTTON).performScrollTo().performClick()

    // A second export would write the same file at once and could share a cut image.
    node(SharingScreenTestTags.EXPORT_BUTTON).assertIsNotEnabled()
    exportDone.complete(Unit)
    // No sheet shows in this test, so the button is freed once the sheet had time to show (#1148).
    composeTestRule.waitUntilExactlyOneExists(
        hasTestTag(SharingScreenTestTags.EXPORT_BUTTON) and isEnabled(),
        ShareSheetState.SHEET_OPEN_TIMEOUT_MILLIS * 3,
    )
    assertEquals(listOf("City Marathon 2025" to "ABC234"), exported)
  }

  @Test
  fun loading_showsTheSpinnerAndOffersNothingToShare() {
    setContent(EventCreatedUiState())

    node(SharingScreenTestTags.LOADING_INDICATOR).assertIsDisplayed()
    node(SharingScreenTestTags.QR_CODE).assertDoesNotExist()
    node(SharingScreenTestTags.COPY_BUTTON).assertIsNotEnabled()
    node(SharingScreenTestTags.SHARE_BUTTON).performScrollTo().assertIsNotEnabled()
    node(SharingScreenTestTags.EXPORT_BUTTON).performScrollTo().assertIsNotEnabled()
  }

  @Test
  fun loading_readsTheCodeAsLoadingRatherThanAsDots() {
    setContent(EventCreatedUiState())

    node(SharingScreenTestTags.JOIN_CODE)
        .assertContentDescriptionEquals(string(R.string.event_join_code_loading))
        .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Text))
  }

  @Test
  fun error_offersToRetry() {
    var retried = false
    setContent(
        EventCreatedUiState(isLoading = false, error = EventCreatedError.OFFLINE),
        onRetry = { retried = true },
    )

    node(SharingScreenTestTags.QR_CODE).assertDoesNotExist()
    node(SharingScreenTestTags.UNAVAILABLE)
        .assertIsDisplayed()
        .assertTextEquals(string(R.string.event_join_code_unavailable))
    node(SharingScreenTestTags.LOAD_ERROR)
        .assertTextEquals(string(R.string.event_created_error_offline))
    node(SharingScreenTestTags.SHARE_BUTTON).performScrollTo().assertIsNotEnabled()
    node(SharingScreenTestTags.RETRY_BUTTON).performScrollTo().performClick()

    assertTrue(retried)
  }

  /** The card's Retry is the only one: the shared message offers none of its own (#1195). */
  @Test
  fun offline_offersOneRetry() {
    setContent(EventCreatedUiState(isLoading = false, error = EventCreatedError.OFFLINE))
    val retry = string(R.string.retry)

    // The merged tree: the card's button and its icon are one node, as TalkBack reads them.
    composeTestRule.onAllNodes(hasText(retry) or hasContentDescription(retry)).assertCountEquals(1)
  }

  @Test
  fun notFound_saysWhyWithoutOfferingToRetry() {
    setContent(EventCreatedUiState(isLoading = false, error = EventCreatedError.NOT_FOUND))

    node(SharingScreenTestTags.LOAD_ERROR)
        .assertTextEquals(string(R.string.sharing_error_not_found))
    node(SharingScreenTestTags.RETRY_BUTTON).assertDoesNotExist()
    node(SharingScreenTestTags.SHARE_BUTTON).performScrollTo().assertIsNotEnabled()
  }

  @Test
  fun unexpectedError_saysWhyWithoutOfferingToRetry() {
    setContent(EventCreatedUiState(isLoading = false, error = EventCreatedError.UNEXPECTED))

    node(SharingScreenTestTags.LOAD_ERROR)
        .assertTextEquals(string(R.string.event_created_error_unexpected))
    node(SharingScreenTestTags.RETRY_BUTTON).assertDoesNotExist()
  }
}
