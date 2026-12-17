// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.team

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.shifter.R
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Deleting a team from its card (#399), over the real [TeamSetupViewModel] and a fake repository:
 * the bin, the confirmation, the deletion running, and a deletion that fails.
 */
@RunWith(AndroidJUnit4::class)
class TeamSetupDeletionTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private val eventId = "event-1"

  private val context
    get() = InstrumentationRegistry.getInstrumentation().targetContext

  private fun team(id: String, name: String) =
      Team(
          id = id,
          eventId = eventId,
          name = name,
          description = "What $name does",
          icon = TeamIcon.TRUCK.id,
          createdAt = Instant.parse("2027-06-20T08:00:00Z"),
      )

  private val teams = FakeTeams(listOf(team("team-1", "Logistics"), team("team-2", "Bar")))

  /** Opens Manage teams over [teams], and waits for its load. */
  private fun open() {
    composeTestRule.setContent {
      ShifterTheme {
        TeamSetupScreen(
            viewModel = remember { TeamSetupViewModel(eventId, teams) },
            onBack = {},
            onProceed = {},
        )
      }
    }
    composeTestRule.waitForIdle()
  }

  private fun node(tag: String) = composeTestRule.onNodeWithTag(tag)

  private fun text(text: String) = composeTestRule.onNodeWithText(text)

  /** Picks Delete in the menu of the team [teamId], then confirms its deletion. */
  private fun deleteAndConfirm(teamId: String) {
    node(TeamCardTestTags.menuButton(teamId)).performScrollTo().performClick()
    node(TeamCardTestTags.deleteButton(teamId)).performClick()
    node(DeleteTeamDialogTestTags.CONFIRM_BUTTON).performClick()
  }

  private fun heading() = node(TeamSetupScreenTestTags.SECTION_TITLE)

  private fun teamCount(count: Int) =
      context.resources.getQuantityString(R.plurals.team_setup_team_count, count, count)

  private fun waitForText(text: String) =
      composeTestRule.waitUntil(TIMEOUT_MILLIS) {
        composeTestRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
      }

  @Test
  fun menu_saysWhichTeamItIsFor() {
    open()

    node(TeamCardTestTags.menuButton("team-1"))
        .performScrollTo()
        .assertContentDescriptionEquals(context.getString(R.string.team_setup_actions, "Logistics"))
  }

  @Test
  fun delete_asksForConfirmationAndCancelKeepsTheTeam() {
    open()

    node(TeamCardTestTags.menuButton("team-1")).performScrollTo().performClick()
    node(TeamCardTestTags.deleteButton("team-1")).performClick()

    text(context.getString(R.string.team_setup_delete_title, "Logistics")).assertIsDisplayed()
    text(context.getString(R.string.team_setup_delete_message)).assertIsDisplayed()
    node(DeleteTeamDialogTestTags.CANCEL_BUTTON).performClick()

    node(DeleteTeamDialogTestTags.DIALOG).assertDoesNotExist()
    node(TeamSetupScreenTestTags.savedTeam("team-1")).assertExists()
    assertEquals(listOf("Logistics", "Bar"), teams.teams.map { it.name })
  }

  @Test
  fun dialogOfATeamGoneFromTheList_doesNotComeBackWithIt() {
    var state by mutableStateOf(TeamSetupUiState(isLoading = false, teams = teams.teams.toList()))
    composeTestRule.setContent {
      ShifterTheme {
        TeamSetupContent(
            state = state,
            onBack = {},
            onProceed = {},
            onRetry = {},
            onAddAnotherTeam = {},
            form = null,
            editingTeamId = null,
            onEditTeam = {},
            editCard = { _, _ -> },
            onKeptApplicationsSeen = {},
        )
      }
    }
    node(TeamCardTestTags.menuButton("team-1")).performScrollTo().performClick()
    node(TeamCardTestTags.deleteButton("team-1")).performClick()
    node(DeleteTeamDialogTestTags.DIALOG).assertIsDisplayed()

    val listed = state.teams
    state = state.copy(teams = listed.filterNot { it.id == "team-1" })
    composeTestRule.waitForIdle()
    state = state.copy(teams = listed)
    composeTestRule.waitForIdle()

    node(DeleteTeamDialogTestTags.DIALOG).assertDoesNotExist()
  }

  @Test
  fun confirmingTheDeletion_removesOnlyThatTeam() {
    open()

    deleteAndConfirm("team-1")
    composeTestRule.waitForIdle()

    node(DeleteTeamDialogTestTags.DIALOG).assertDoesNotExist()
    node(TeamSetupScreenTestTags.savedTeam("team-1")).assertDoesNotExist()
    node(TeamSetupScreenTestTags.savedTeam("team-2")).assertExists()
    assertEquals(listOf("Bar"), teams.teams.map { it.name })
  }

  @Test
  fun management_deletingTeams_countsThemDownInTheHeading() {
    open()
    heading().assertTextEquals(teamCount(2))

    deleteAndConfirm("team-1")
    composeTestRule.waitForIdle()
    heading().assertTextEquals(teamCount(1))

    deleteAndConfirm("team-2")
    composeTestRule.waitForIdle()
    heading().assertTextEquals(context.getString(R.string.team_setup_manage_no_team))
  }

  @Test
  fun teamBeingEdited_offersNoWayToDeleteIt() {
    open()
    node(TeamCardTestTags.menuButton("team-1")).performScrollTo().performClick()
    node(TeamCardTestTags.editButton("team-1")).performClick()

    // Its card is the form now: deleting goes through the menu of a card only.
    node(TeamCardTestTags.menuButton("team-1")).assertDoesNotExist()
    node(TeamCardTestTags.deleteButton("team-1")).assertDoesNotExist()
  }

  @Test
  fun deletionRunning_showsTheSpinnerAndLocksTheCard() {
    val answer = CompletableDeferred<Unit>()
    teams.deletionAnswer = answer
    open()

    deleteAndConfirm("team-1")

    node(TeamCardTestTags.deletingIndicator("team-1")).assertIsDisplayed()
    node(TeamCardTestTags.menuButton("team-1")).assertDoesNotExist()

    answer.complete(Unit)
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(TeamSetupScreenTestTags.savedTeam("team-1"))
          .fetchSemanticsNodes()
          .isEmpty()
    }
  }

  @Test
  fun failedDeletion_keepsTheTeamAndRetryDeletesIt() {
    teams.deletionFailure = IllegalStateException("denied")
    open()

    deleteAndConfirm("team-1")
    waitForText(context.getString(R.string.team_setup_delete_failed))

    node(TeamCardTestTags.menuButton("team-1")).assertIsEnabled()
    assertEquals(listOf("Logistics", "Bar"), teams.teams.map { it.name })

    teams.deletionFailure = null
    text(context.getString(R.string.retry)).performClick()
    composeTestRule.waitForIdle()

    node(TeamSetupScreenTestTags.savedTeam("team-1")).assertDoesNotExist()
    assertEquals(listOf("Bar"), teams.teams.map { it.name })
  }

  @Test
  fun deletion_offline_saysItNeedsAConnectionAndKeepsTheTeam() {
    teams.deletionFailure = TeamRepositoryException.Unavailable()
    open()

    deleteAndConfirm("team-1")
    waitForText(context.getString(R.string.team_setup_delete_needs_connection))

    node(TeamCardTestTags.menuButton("team-1")).assertIsEnabled()
    text(context.getString(R.string.team_setup_delete_failed)).assertDoesNotExist()
    assertEquals(listOf("Logistics", "Bar"), teams.teams.map { it.name })
  }

  @Test
  fun deletion_thatKeptApplications_saysSoUntilOk() {
    teams.keptApplications = 2
    open()

    deleteAndConfirm("team-1")

    val message =
        context.resources.getQuantityString(
            R.plurals.team_setup_kept_applications_message,
            2,
            2,
            "Logistics",
        )
    waitForText(message)
    text(context.getString(R.string.team_setup_kept_applications_title)).assertIsDisplayed()
    node(KeptApplicationsDialogTestTags.OK_BUTTON).performClick()

    node(KeptApplicationsDialogTestTags.DIALOG).assertDoesNotExist()
  }

  @Test
  fun deletion_thatKeptNoApplication_saysNothingMore() {
    open()

    deleteAndConfirm("team-1")
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(TeamSetupScreenTestTags.savedTeam("team-1"))
          .fetchSemanticsNodes()
          .isEmpty()
    }

    node(KeptApplicationsDialogTestTags.DIALOG).assertDoesNotExist()
  }

  @Test
  fun keptApplications_waitForTheConfirmationOfAnotherDeletionToClose() {
    teams.keptApplications = 1
    val answer = CompletableDeferred<Unit>()
    teams.deletionAnswer = answer
    open()
    deleteAndConfirm("team-1")
    node(TeamCardTestTags.menuButton("team-2")).performScrollTo().performClick()
    node(TeamCardTestTags.deleteButton("team-2")).performClick()

    answer.complete(Unit)
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(TeamSetupScreenTestTags.savedTeam("team-1"))
          .fetchSemanticsNodes()
          .isEmpty()
    }

    node(KeptApplicationsDialogTestTags.DIALOG).assertDoesNotExist()
    node(DeleteTeamDialogTestTags.CANCEL_BUTTON).performClick()
    node(KeptApplicationsDialogTestTags.DIALOG).assertIsDisplayed()
  }

  /**
   * Opens the step on a team being edited with a new name, then starts the deletion of that team,
   * which waits for the test: what a second phone's deletion does to the card left open.
   */
  private fun editThenStartItsDeletion(): TeamSetupViewModel {
    teams.deletionAnswer = CompletableDeferred()
    val viewModel = TeamSetupViewModel(eventId, teams)
    composeTestRule.setContent {
      ShifterTheme {
        TeamSetupScreen(
            viewModel = viewModel,
            onBack = {},
            onProceed = {},
        )
      }
    }
    node(TeamCardTestTags.menuButton("team-1")).performScrollTo().performClick()
    node(TeamCardTestTags.editButton("team-1")).performClick()
    composeTestRule
        .onAllNodesWithTag(CreateTeamFormTestTags.NAME_FIELD)
        .onFirst()
        .performTextReplacement("Supply")
    closeSoftKeyboard()
    return viewModel
  }

  @Test
  fun editedTeam_whoseDeletionRuns_cannotBeSaved() {
    val viewModel = editThenStartItsDeletion()

    composeTestRule.runOnIdle { viewModel.deleteTeam(teams.teams.first { it.id == "team-1" }) }
    composeTestRule.waitForIdle()

    node(EditTeamTestTags.SAVE_BUTTON).assertIsNotEnabled()
    assertEquals(emptyList<String>(), teams.updatedNames)
  }

  @Test
  fun editedTeam_whoseDeletionRuns_ignoresBack() {
    val viewModel = editThenStartItsDeletion()
    composeTestRule.runOnIdle { viewModel.deleteTeam(teams.teams.first { it.id == "team-1" }) }
    composeTestRule.waitForIdle()

    pressBack()

    node(UnsavedChangesDialogTestTags.DIALOG).assertDoesNotExist()
  }

  @Test
  fun backDialog_save_whileTheDeletionRuns_writesNothing() {
    val viewModel = editThenStartItsDeletion()
    pressBack()
    node(UnsavedChangesDialogTestTags.DIALOG).assertIsDisplayed()

    composeTestRule.runOnIdle { viewModel.deleteTeam(teams.teams.first { it.id == "team-1" }) }
    composeTestRule.waitForIdle()
    node(UnsavedChangesDialogTestTags.SAVE_BUTTON).performClick()
    composeTestRule.waitForIdle()

    assertEquals(emptyList<String>(), teams.updatedNames)
  }

  private companion object {
    const val TIMEOUT_MILLIS = 5_000L
  }
}
