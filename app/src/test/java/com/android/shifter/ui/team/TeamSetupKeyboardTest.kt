// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.team

import android.content.Context
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.R
import com.swent.shifter.model.team.Team
import com.swent.shifter.ui.components.ActionFailure
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The team setup with the keyboard open over the form of a team (#1044): the form's actions stay
 * whole above it, and the step's own actions stay under it rather than rising over the form, while
 * a failure is said above it. The keyboard is the insets a real one would send, given to the
 * screen's view.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w393dp-h852dp-xxhdpi")
class TeamSetupKeyboardTest {
  @get:Rule val compose = createComposeRule()

  private lateinit var view: View

  // Enough teams over the form for it to start at the bottom of the page, where the keyboard opens.
  private val teams =
      (1..4).map {
        Team(
            id = "team-$it",
            eventId = "event-1",
            name = "Team $it",
            description = "What team $it does",
            icon = TeamIcon.TRUCK.id,
            createdAt = Instant.parse("2027-06-20T08:00:00Z"),
        )
      }

  @Test
  fun typingANewTeam_withTheKeyboard_keepsCancelAndCreateAboveIt() {
    show(
        editingTeamId = null,
        form = {
          CreateTeamFormContent(
              state = CreateTeamUiState(),
              actions = CreateTeamActions(),
              onSubmit = {},
              onCancel = {},
              snackbarHostState = remember { SnackbarHostState() },
          )
        },
    )

    typeWithTheKeyboard(CreateTeamFormTestTags.NAME_FIELD)

    assertAboveTheKeyboard(CreateTeamFormTestTags.CANCEL_BUTTON)
    assertAboveTheKeyboard(CreateTeamFormTestTags.SUBMIT_BUTTON)
    assertUnderTheKeyboard(TeamSetupScreenTestTags.ADD_ANOTHER_BUTTON)
    assertUnderTheKeyboard(TeamSetupScreenTestTags.PROCEED_BUTTON)
  }

  @Test
  fun creatingATeam_failingWithTheKeyboard_saysItAboveTheKeyboard() {
    // Tapping Create the team leaves the keyboard open, and the failure comes back while it is.
    val hostState = SnackbarHostState()
    var formState by mutableStateOf(CreateTeamUiState(name = "Bar"))
    show(
        editingTeamId = null,
        snackbarHostState = hostState,
        form = {
          CreateTeamFormContent(
              state = formState,
              actions = CreateTeamActions(),
              onSubmit = {},
              onCancel = {},
              snackbarHostState = hostState,
          )
        },
    )
    typeWithTheKeyboard(CreateTeamFormTestTags.NAME_FIELD)

    formState = formState.copy(saveFailure = ActionFailure(Unit))
    compose.waitForIdle()

    val message =
        ApplicationProvider.getApplicationContext<Context>()
            .getString(R.string.create_team_error_save_failed)
    val bottom =
        compose.onNodeWithText(message).assertIsDisplayed().getUnclippedBoundsInRoot().bottom
    assertTrue("The failure ends at $bottom, under the keyboard", bottom <= keyboardTop())
  }

  @Test
  fun editingATeam_withTheKeyboard_keepsCancelAndSaveAboveIt() {
    // The last team, so its card is at the bottom of the page too.
    show(editingTeamId = teams.last().id, form = null)

    typeWithTheKeyboard(CreateTeamFormTestTags.NAME_FIELD)

    assertAboveTheKeyboard(EditTeamTestTags.CANCEL_BUTTON)
    assertAboveTheKeyboard(EditTeamTestTags.SAVE_BUTTON)
    assertUnderTheKeyboard(TeamSetupScreenTestTags.ADD_ANOTHER_BUTTON)
    assertUnderTheKeyboard(TeamSetupScreenTestTags.PROCEED_BUTTON)
  }

  /**
   * The step over [teams], with [form] open under them or the team [editingTeamId] edited in place,
   * drawn with the form and the actions the screen gives it.
   */
  private fun show(
      editingTeamId: String?,
      form: (@Composable () -> Unit)?,
      snackbarHostState: SnackbarHostState = SnackbarHostState(),
  ) {
    compose.setContent {
      view = LocalView.current
      ShifterTheme {
        TeamSetupContent(
            state = TeamSetupUiState(isLoading = false, teams = teams),
            snackbarHostState = snackbarHostState,
            editingTeamId = editingTeamId,
            onEditTeam = {},
            editCard = { team, _ -> EditCard(team) },
            onBack = {},
            onProceed = {},
            onRetry = {},
            onAddAnotherTeam = {},
            onKeptApplicationsSeen = {},
            form = form,
        )
      }
    }
  }

  /** The card of a team being edited: its fields, then Cancel and Save, as the screen draws it. */
  @Composable
  private fun EditCard(team: Team) {
    Column {
      CreateTeamContent(
          state = CreateTeamUiState(name = team.name, icon = team.icon),
          actions = CreateTeamActions(),
      )
      TeamFormActions(
          submitLabel = stringResource(R.string.team_setup_save),
          canSubmit = true,
          isSaving = false,
          cancelEnabled = true,
          onSubmit = {},
          onCancel = {},
          cancelTestTag = EditTeamTestTags.CANCEL_BUTTON,
          submitTestTag = EditTeamTestTags.SAVE_BUTTON,
          savingTestTag = EditTeamTestTags.SAVING_INDICATOR,
      )
    }
  }

  /** Taps the field [tag] of the form, then opens the keyboard over the screen, as a phone does. */
  private fun typeWithTheKeyboard(tag: String) {
    compose.onNodeWithTag(tag).performScrollTo().performClick()
    val keyboard = with(compose.density) { KEYBOARD_HEIGHT.roundToPx() }
    compose.runOnIdle {
      ViewCompat.dispatchApplyWindowInsets(
          view,
          WindowInsetsCompat.Builder()
              .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard))
              .setVisible(WindowInsetsCompat.Type.ime(), true)
              .build(),
      )
    }
    compose.waitForIdle()
  }

  /**
   * Where the keyboard starts, from the top of the screen, whose root is the first: a field tapped
   * opens the popup of its cursor handle as another.
   */
  private fun keyboardTop() =
      compose.onAllNodes(isRoot()).onFirst().getUnclippedBoundsInRoot().bottom - KEYBOARD_HEIGHT

  private fun assertAboveTheKeyboard(tag: String) {
    val node = compose.onNodeWithTag(tag).assertIsDisplayed()
    val bottom = node.getUnclippedBoundsInRoot().bottom
    assertTrue("$tag ends at $bottom, under the keyboard", bottom <= keyboardTop())
  }

  private fun assertUnderTheKeyboard(tag: String) {
    val top = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().top
    assertTrue("$tag starts at $top, over the keyboard", top >= keyboardTop())
  }

  private companion object {
    val KEYBOARD_HEIGHT = 370.dp
  }
}
