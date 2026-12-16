// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.mission

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.Saved
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.model.mission.FakeMissionRepository
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.ui.components.ActionFailure
import com.swent.shifter.ui.components.FailureSnackbarChecks
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A failed save of [AddMissionScreen], said in its Snackbar with Retry (#355). */
@RunWith(AndroidJUnit4::class)
class AddMissionSaveFailureTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val snackbar by lazy {
    FailureSnackbarChecks(composeTestRule, SAVE_FAILED) { viewModel.uiState.value.saveFailure }
  }

  private val zone = ZoneId.of("Europe/Zurich")
  private val eventDay = LocalDate.of(2027, 6, 20)
  private val event =
      Event(
          id = "event-1",
          organizerId = "organizer-1",
          title = "Local Food Drive",
          description = "Collect food",
          type = EventType.FOOD,
          startAt = eventDay.atTime(10, 0).atZone(zone).toInstant(),
          endAt = eventDay.atTime(18, 0).atZone(zone).toInstant(),
          location = EventLocation(address = "Grand Place, Lille"),
          createdAt = Instant.parse("2027-06-01T10:00:00Z"),
      )
  private val missions = FakeMissionRepository()
  private val viewModel =
      AddMissionViewModel(
          eventId = event.id,
          missionRepository = missions,
          eventRepository = FakeEventRepository().apply { events += event },
          teamRepository = FakeTeamRepository(),
          assigneeCandidates = { _, _ -> emptyList() },
          currentUserId = { event.organizerId },
          clock = Clock.fixed(Instant.parse("2027-06-01T10:00:00Z"), zone),
      )
  private val saved = mutableListOf<Saved<Mission>>()

  private fun showScreen() {
    composeTestRule.setContent {
      ShifterTheme { AddMissionScreen(viewModel, onMissionSaved = { saved += it }, onBack = {}) }
    }
    composeTestRule.waitForIdle()
  }

  /** Fills a valid mission within the event's hours and taps Add, which fails for the server. */
  private fun submitAFailingMission() {
    composeTestRule.runOnIdle {
      missions.failure = IllegalStateException("server down")
      viewModel.onTitleChange(TITLE)
      viewModel.onDescriptionChange("Check the dates")
      viewModel.onStartTimeChange(LocalTime.of(11, 0))
      viewModel.onEndTimeChange(LocalTime.of(12, 0))
    }
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.SUBMIT_BUTTON)
        .performScrollTo()
        .performClick()
  }

  @Test
  fun save_whenItFails_showsTheSnackbar() {
    showScreen()

    submitAFailingMission()

    snackbar.assertShown()
    // What was typed stays, to try again.
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.TITLE_FIELD)
        .performScrollTo()
        .assertTextContains(TITLE)
    composeTestRule.runOnIdle { assertTrue(saved.isEmpty()) }
  }

  @Test
  fun retry_runsTheSaveAgain() {
    showScreen()
    submitAFailingMission()
    snackbar.assertShown()

    missions.failure = null
    snackbar.retry()

    composeTestRule.runOnIdle {
      assertEquals(listOf(TITLE), saved.map { it.value.title })
      assertEquals(listOf(TITLE), missions.created.map { it.title })
    }
  }

  @Test
  fun retry_whenItFailsAgain_showsTheSnackbarAgain() {
    showScreen()
    submitAFailingMission()
    snackbar.assertShown()

    snackbar.retryAndAssertShownAgain()
  }

  @Test
  fun save_whenAnEditFails_saysTheChangesWereNotSaved() {
    composeTestRule.setContent {
      ShifterTheme {
        AddMissionContent(
            AddMissionUiState(
                isEditing = true,
                missionLoaded = true,
                saveFailure = ActionFailure(Unit),
            ),
            AddMissionActions(),
            remember { SnackbarHostState() },
        )
      }
    }

    composeTestRule.onNodeWithText("Could not save the changes").assertIsDisplayed()
  }

  private companion object {
    const val TITLE = "Sort the donations"
    const val SAVE_FAILED = "Could not add the mission"
  }
}
