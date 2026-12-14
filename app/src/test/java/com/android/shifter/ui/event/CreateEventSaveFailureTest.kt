// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.event.CoverPhotoCompressor
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.FakeEventCoverRepository
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.ui.components.FailureSnackbarChecks
import com.swent.shifter.ui.components.PhotoPicker
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A failed creation of [CreateEventScreen], said in its Snackbar with Retry (#355). */
@RunWith(AndroidJUnit4::class)
class CreateEventSaveFailureTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val snackbar by lazy {
    FailureSnackbarChecks(composeTestRule, SAVE_FAILED) { viewModel.uiState.value.saveFailure }
  }

  /** No photo is picked in these tests, so none is ever read. */
  private val noPhoto =
      object : CoverPhotoCompressor {
        override suspend fun compress(photoUri: String): ByteArray = error("no photo is picked")

        override fun keep(photoUri: String) = Unit

        override fun release(photoUri: String) = Unit
      }

  private val repository = FakeEventRepository(failure = IllegalStateException("server down"))
  private val viewModel =
      CreateEventViewModel(
          repository = repository,
          covers = FakeEventCoverRepository(),
          coverPhotos = noPhoto,
          currentUserId = { "organizer-1" },
          clock = Clock.fixed(Instant.parse("2027-06-01T10:00:00Z"), ZoneId.of("Europe/Zurich")),
          savedState = SavedStateHandle(),
      )
  private val created = mutableListOf<Event>()

  private fun showScreen() {
    composeTestRule.setContent {
      ShifterTheme {
        CreateEventScreen(
            viewModel,
            onEventCreated = { created += it },
            onBack = {},
            photoPicker = { PhotoPicker {} },
        )
      }
    }
  }

  /** Fills a valid event and taps Create, which fails while [repository] does. */
  private fun submitAValidEvent() {
    composeTestRule.runOnIdle {
      viewModel.onTitleChange(TITLE)
      viewModel.onDescriptionChange("Open-air music festival")
      viewModel.onTypeChange(EventType.MUSIC)
      viewModel.onAddressChange("Route de Saint-Cergue 312, Nyon")
      viewModel.onStartAtChange("21/07/2027 14:00")
      viewModel.onEndAtChange("26/07/2027 23:30")
    }
    composeTestRule
        .onNodeWithTag(CreateEventScreenTestTags.SUBMIT_BUTTON)
        .performScrollTo()
        .performClick()
  }

  @Test
  fun save_whenItFails_showsTheSnackbar() {
    showScreen()

    submitAValidEvent()

    snackbar.assertShown()
    // What was typed stays, to try again.
    composeTestRule
        .onNodeWithTag(CreateEventScreenTestTags.TITLE_FIELD)
        .performScrollTo()
        .assertTextContains(TITLE)
    composeTestRule.runOnIdle { assertTrue(created.isEmpty()) }
  }

  @Test
  fun retry_runsTheSaveAgain() {
    showScreen()
    submitAValidEvent()
    snackbar.assertShown()

    repository.failure = null
    snackbar.retry()

    composeTestRule.runOnIdle {
      assertEquals(listOf(TITLE), created.map { it.title })
      assertEquals(created, repository.events)
    }
    snackbar.assertGone()
  }

  @Test
  fun retry_whenItFailsAgain_showsTheSnackbarAgain() {
    showScreen()
    submitAValidEvent()
    snackbar.assertShown()

    snackbar.retryAndAssertShownAgain()
  }

  private companion object {
    const val TITLE = "Paléo Festival"
    const val SAVE_FAILED = "Could not create the event"
  }
}
