// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.team

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.Saved
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.ui.components.FailureSnackbarChecks
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A failed creation of [CreateTeamForm], said with Retry in the Snackbar of the screen around it,
 * as the team setup step gives it its own (#355).
 */
@RunWith(AndroidJUnit4::class)
class CreateTeamSaveFailureTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val snackbar by lazy {
    FailureSnackbarChecks(composeTestRule, SAVE_FAILED) { viewModel.uiState.value.saveFailure }
  }

  private val teams = FakeTeamRepository().apply { failure = IllegalStateException("server down") }
  private val viewModel =
      CreateTeamViewModel(
          eventId = "event-1",
          teamRepository = teams,
          clock = Clock.fixed(Instant.parse("2027-06-01T10:00:00Z"), ZoneId.of("Europe/Zurich")),
          onSaveFailed = {},
      )
  private val hostState = SnackbarHostState()
  private val created = mutableListOf<Saved<Team>>()

  private fun showForm() {
    composeTestRule.setContent {
      ShifterTheme {
        Column {
          CreateTeamForm(
              viewModel,
              onTeamCreated = { created += it },
              onCancel = {},
              snackbarHostState = hostState,
          )
          SnackbarHost(hostState)
        }
      }
    }
  }

  /** Fills a valid team and taps Create, which fails while [teams] does. */
  private fun submitAValidTeam() {
    composeTestRule.runOnIdle {
      viewModel.onNameChange(NAME)
      viewModel.onIconChange(TeamIcon.TRUCK.id)
      viewModel.onDescriptionChange("Set up the site and bring in the equipment.")
    }
    composeTestRule.onNodeWithTag(CreateTeamFormTestTags.SUBMIT_BUTTON).performClick()
  }

  @Test
  fun save_whenItFails_showsTheSnackbar() {
    showForm()

    submitAValidTeam()

    snackbar.assertShown()
    // What was typed stays, to try again.
    composeTestRule.onNodeWithTag(CreateTeamFormTestTags.NAME_FIELD).assertTextContains(NAME)
    composeTestRule.onNodeWithTag(CreateTeamFormTestTags.SUBMIT_BUTTON).assertIsEnabled()
    composeTestRule.runOnIdle { assertTrue(created.isEmpty()) }
  }

  @Test
  fun retry_runsTheSaveAgain() {
    showForm()
    submitAValidTeam()
    snackbar.assertShown()

    teams.failure = null
    snackbar.retry()

    composeTestRule.runOnIdle {
      assertEquals(listOf(NAME), created.map { it.value.name })
      assertEquals(listOf(NAME), teams.teams.map { it.name })
    }
  }

  @Test
  fun retry_whenItFailsAgain_showsTheSnackbarAgain() {
    showForm()
    submitAValidTeam()
    snackbar.assertShown()

    snackbar.retryAndAssertShownAgain()
  }

  private companion object {
    const val NAME = "Logistics"
    const val SAVE_FAILED = "Could not create the team"
  }
}
