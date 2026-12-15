// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.ui.team

import androidx.activity.ComponentActivity
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.shifter.R
import com.swent.shifter.model.team.Team
import com.swent.shifter.ui.navigation.NavigationTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The teams step over the real [TeamSetupViewModel] and [CreateTeamViewModel], on a fake
 * repository: what the organizer sees of the event's teams, and what adding one more does.
 *
 * The validation of a team belongs to [CreateTeamFormTest] and to the ViewModels' own tests; what
 * is checked here is the step around the form — its states, the teams it lists, and that each new
 * team starts from an empty form. The states that no interaction reaches are rendered through
 * [TeamSetupContent], which takes them as they are.
 */
@RunWith(AndroidJUnit4::class)
class TeamSetupScreenTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private val eventId = "event-1"
  private val createdAt = Instant.parse("2027-06-20T08:00:00Z")

  private val context
    get() = InstrumentationRegistry.getInstrumentation().targetContext

  private fun team(id: String, name: String, icon: TeamIcon = TeamIcon.TRUCK) =
      Team(
          id = id,
          eventId = eventId,
          name = name,
          description = "What $name does",
          icon = icon.id,
          createdAt = createdAt,
      )

  /** What the card of a team says its icon is, as its selector describes it out loud. */
  private fun iconDescription(icon: TeamIcon) =
      context.getString(R.string.create_team_icon_selected, context.getString(icon.label))

  /** Opens the step over [teams], which the screen loads on its own. Returns what it reported. */
  private fun open(teams: FakeTeams): MutableList<String> {
    val events = mutableListOf<String>()
    composeTestRule.setContent {
      ShifterTheme {
        TeamSetupScreen(
            viewModel = remember { TeamSetupViewModel(eventId, teams) },
            onBack = { events += "back" },
            onProceed = { events += "proceed" },
        )
      }
    }
    return events
  }

  /** Renders [state] as it is, for a state no interaction can reach reliably. */
  private fun show(state: TeamSetupUiState, mode: TeamSetupMode = TeamSetupMode.CREATION) {
    composeTestRule.setContent {
      ShifterTheme {
        TeamSetupContent(
            state = state,
            mode = mode,
            onBack = {},
            onProceed = {},
            onRetry = {},
            onAddAnotherTeam = {},
            form = null,
            editingTeamId = null,
            onEditTeam = {},
            onLeaveEdit = {},
            editCard = { _, _ -> },
        )
      }
    }
  }

  /** A node of the form that is open, told apart from the read-only cards of the saved teams. */
  private fun inActiveForm(tag: String) =
      composeTestRule.onNode(
          hasTestTag(tag) and hasAnyAncestor(hasTestTag(TeamSetupScreenTestTags.ACTIVE_FORM))
      )

  /** A node of the card of the team [teamId]. */
  private fun inSavedTeam(teamId: String, tag: String) =
      composeTestRule
          .onAllNodesWithTag(tag)
          .filterToOne(hasAnyAncestor(hasTestTag(TeamSetupScreenTestTags.savedTeam(teamId))))

  /** A node of the card of the team [teamId] that [matcher] picks. */
  private fun inSavedTeam(teamId: String, matcher: SemanticsMatcher) =
      composeTestRule.onNode(
          matcher and hasAnyAncestor(hasTestTag(TeamSetupScreenTestTags.savedTeam(teamId)))
      )

  /** Picks Edit in the menu of the team [teamId], whose card is read-only until then. */
  private fun startEditing(teamId: String) {
    composeTestRule
        .onNodeWithTag(TeamCardTestTags.menuButton(teamId))
        .performScrollTo()
        .performClick()
    composeTestRule.onNodeWithTag(TeamCardTestTags.editButton(teamId)).performClick()
  }

  /** Leaves the edit of the team being edited, with a tap around its card: on the heading. */
  private fun tapOutsideTheEdit() {
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.SECTION_TITLE).performClick()
  }

  /** Fills the open form with a team called [name] and submits it. */
  private fun createTeam(name: String) {
    inActiveForm(CreateTeamFormTestTags.NAME_FIELD).performTextInput(name)
    inActiveForm(CreateTeamFormTestTags.ICON_SELECTOR).performClick()
    composeTestRule.onNodeWithTag(CreateTeamFormTestTags.iconOption(TeamIcon.TRUCK)).performClick()
    inActiveForm(CreateTeamFormTestTags.DESCRIPTION_FIELD).performTextInput("What $name does")
    inActiveForm(CreateTeamFormTestTags.SUBMIT_BUTTON).performScrollTo().performClick()
  }

  @Test
  fun whileTheTeamsLoad_onlyTheIndicatorIsShown() {
    show(TeamSetupUiState())

    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.LOADING_INDICATOR).assertIsDisplayed()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.SECTION_TITLE).assertDoesNotExist()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.LOAD_ERROR).assertDoesNotExist()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.PROCEED_BUTTON).assertIsNotEnabled()
  }

  @Test
  fun failedRefresh_keepsTheTeamsListed() {
    show(TeamSetupUiState(isLoading = false, loadFailed = true, teams = listOf(team("t1", "Logi"))))

    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.savedTeam("t1")).assertIsDisplayed()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.LOAD_ERROR).assertExists()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.PROCEED_BUTTON).assertIsEnabled()
  }

  @Test
  fun failedFirstLoad_offersNoTeamToBeAdded() {
    // Nothing is known about the event's teams, so adding one could repeat what it already has.
    show(TeamSetupUiState(isLoading = false, loadFailed = true))

    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.LOAD_ERROR).assertIsDisplayed()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ADD_ANOTHER_BUTTON).assertIsNotEnabled()
  }

  @Test
  fun failedRefresh_stillLetsAnotherTeamBeAdded() {
    // The teams of an earlier load are still listed, so there is something to add to.
    show(TeamSetupUiState(isLoading = false, loadFailed = true, teams = listOf(team("t1", "Logi"))))

    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ADD_ANOTHER_BUTTON).assertIsEnabled()
  }

  @Test
  fun recreatingTheScreen_afterAFinishedForm_doesNotBringItBack() {
    val teams = FakeTeams()
    val restoration = StateRestorationTester(composeTestRule)
    restoration.setContent {
      ShifterTheme {
        TeamSetupScreen(
            viewModel = remember { TeamSetupViewModel(eventId, teams) },
            onBack = {},
            onProceed = {},
        )
      }
    }
    createTeam("Logistics")
    val created = teams.teams.single().id
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.savedTeam(created)).assertIsDisplayed()

    restoration.emulateSavedInstanceStateRestore()

    // The team is still there, and the form that created it does not open itself again.
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.savedTeam(created)).assertIsDisplayed()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ACTIVE_FORM).assertDoesNotExist()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.PROCEED_BUTTON).assertIsEnabled()
  }

  @Test
  fun cancel_afterAFailedCreation_reopensAnEmptyFormWithoutTheFailure() {
    val teams = FakeTeams()
    open(teams)
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ACTIVE_FORM).assertIsDisplayed()
    teams.failure = IllegalStateException("server down")
    createTeam("Logistics")
    val saveFailed = context.getString(R.string.create_team_error_save_failed)
    composeTestRule.onNodeWithText(saveFailed).assertIsDisplayed()

    inActiveForm(CreateTeamFormTestTags.CANCEL_BUTTON).performScrollTo().performClick()
    composeTestRule
        .onNodeWithTag(TeamSetupScreenTestTags.ADD_ANOTHER_BUTTON)
        .performScrollTo()
        .performClick()

    // The form given up on, and its failure with a Retry that would submit it, stay gone.
    composeTestRule.onNodeWithText(saveFailed).assertDoesNotExist()
    inActiveForm(CreateTeamFormTestTags.NAME_FIELD).assertTextEquals("")
  }

  @Test
  fun withoutATeam_theStepOpensOnAnEmptyForm() {
    open(FakeTeams())

    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ACTIVE_FORM).assertIsDisplayed()
    inActiveForm(CreateTeamFormTestTags.NAME_FIELD).assertTextEquals("")
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.LOADING_INDICATOR).assertDoesNotExist()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.LOAD_ERROR).assertDoesNotExist()
  }

  @Test
  fun loaded_listsTheTeamsWithoutAFormOverThem() {
    // Icons that are not the teams' own names, so a card cannot pass by guessing one from them.
    open(
        FakeTeams(
            listOf(
                team("team-1", "Logistics", TeamIcon.CHEF_HAT),
                team("team-2", "Bar", TeamIcon.WINE),
            )
        )
    )

    inSavedTeam("team-1", hasText("Logistics")).assertIsDisplayed()
    inSavedTeam("team-1", hasText("What Logistics does")).assertIsDisplayed()
    inSavedTeam("team-1", hasContentDescription(iconDescription(TeamIcon.CHEF_HAT)))
        .assertIsDisplayed()

    inSavedTeam("team-2", hasText("Bar")).assertIsDisplayed()
    inSavedTeam("team-2", hasText("What Bar does")).assertIsDisplayed()
    inSavedTeam("team-2", hasContentDescription(iconDescription(TeamIcon.WINE))).assertIsDisplayed()

    // Coming back to the step lists what the event has instead of asking for one more team.
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ACTIVE_FORM).assertDoesNotExist()
  }

  @Test
  fun teamNotSyncedYet_saysSoUnderItsCardOnly() {
    open(FakeTeams(listOf(team("team-1", "Logistics").copy(pending = true), team("team-2", "Bar"))))

    composeTestRule
        .onNodeWithTag(TeamSetupScreenTestTags.pendingSync("team-1"))
        .performScrollTo()
        .assertIsDisplayed()
        .assertTextEquals(context.getString(R.string.pending_sync))
    composeTestRule
        .onNodeWithTag(TeamSetupScreenTestTags.pendingSync("team-2"))
        .assertDoesNotExist()
  }

  @Test
  fun teamNotSyncedYet_onceConfirmed_losesItsLabel() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics").copy(pending = true)))
    open(teams)
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.pendingSync("team-1")).assertExists()

    teams.teams[0] = teams.teams[0].copy(pending = false)
    teams.teamsChanged()

    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(TeamSetupScreenTestTags.pendingSync("team-1"))
          .fetchSemanticsNodes()
          .isEmpty()
    }
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.savedTeam("team-1")).assertExists()
  }

  @Test
  fun emptyCache_thenTheBackendsTeams_listsThemWithoutAForm() {
    val teams = FakeTeams()
    teams.fromCache = true
    open(teams)
    // Offline over a cache that never held the teams, the form still lets the organizer add one.
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ACTIVE_FORM).assertExists()

    teams.teams += team("team-1", "Logistics")
    teams.fromCache = false

    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(TeamSetupScreenTestTags.savedTeam("team-1"))
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ACTIVE_FORM).assertDoesNotExist()
  }

  @Test
  fun creatingATeamOffline_closesTheFormAndLeavesOneCardNotSyncedYet() {
    val teams = FakeTeams()
    teams.offline = true
    open(teams)

    createTeam("Logistics")

    // Kept on the phone, the team is done: its form goes, and its card says it waits to sync.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(TeamSetupScreenTestTags.ACTIVE_FORM)
          .fetchSemanticsNodes()
          .isEmpty()
    }
    val created = teams.teams.single().id
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.savedTeam(created)).assertExists()
    composeTestRule
        .onNodeWithTag(TeamSetupScreenTestTags.pendingSync(created))
        .performScrollTo()
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithText(context.getString(R.string.team_setup_created_offline, "Logistics"))
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithText(context.getString(R.string.team_setup_created, "Logistics"))
        .assertDoesNotExist()
    assertEquals(1, teams.teams.size)
  }

  @Test
  fun editableCard_followsANewerNameFromTheBackend() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    open(teams)
    startEditing("team-1")

    teams.teams[0] = teams.teams[0].copy(name = "Stock")
    teams.teamsChanged()

    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(CreateTeamFormTestTags.NAME_FIELD)
          .filter(hasAnyAncestor(hasTestTag(TeamSetupScreenTestTags.savedTeam("team-1"))))
          .fetchSemanticsNodes()
          .any { it.config.getOrNull(SemanticsProperties.EditableText)?.text == "Stock" }
    }
  }

  @Test
  fun savedTeamNotSyncedYet_withoutAWayToEdit_saysSo() {
    show(
        TeamSetupUiState(
            isLoading = false,
            teams = listOf(team("team-1", "Logistics").copy(pending = true)),
        )
    )

    composeTestRule
        .onNodeWithTag(TeamSetupScreenTestTags.pendingSync("team-1"))
        .performScrollTo()
        .assertIsDisplayed()
  }

  @Test
  fun savedTeams_areReadOnlyCardsWithAMenuToEditOrDelete() {
    open(FakeTeams(listOf(team("team-1", "Logistics"))))

    inSavedTeam("team-1", hasText("Logistics")).assertIsDisplayed()
    composeTestRule.onNodeWithTag(CreateTeamFormTestTags.FORM).assertDoesNotExist()
    composeTestRule.onNodeWithTag(TeamCardTestTags.editButton("team-1")).assertDoesNotExist()

    composeTestRule.onNodeWithTag(TeamCardTestTags.menuButton("team-1")).performClick()

    composeTestRule
        .onNodeWithTag(TeamCardTestTags.editButton("team-1"))
        .assertTextEquals(context.getString(R.string.team_setup_edit))
    composeTestRule
        .onNodeWithTag(TeamCardTestTags.deleteButton("team-1"))
        .assertTextEquals(context.getString(R.string.team_setup_delete))
  }

  @Test
  fun savedTeam_withAnIconNoLongerOffered_stillShowsOne() {
    open(FakeTeams(listOf(team("team-1", "Logistics").copy(icon = "retired"))))

    composeTestRule.onNodeWithTag(TeamCardTestTags.icon("team-1")).assertIsDisplayed()
    inSavedTeam("team-1", hasText("Logistics")).assertIsDisplayed()
  }

  @Test
  fun editingATeam_opensItsFormInPlace() {
    open(FakeTeams(listOf(team("team-1", "Logistics"), team("team-2", "Bar"))))

    startEditing("team-1")

    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).assertTextEquals("Logistics")
    composeTestRule.onAllNodesWithTag(CreateTeamFormTestTags.FORM).assertCountEquals(1)
  }

  @Test
  fun anotherTeamsMenu_whileEditing_leavesTheEditAndOpensInOneTap() {
    open(FakeTeams(listOf(team("team-1", "Logistics"), team("team-2", "Bar"))))
    startEditing("team-1")

    composeTestRule.onNodeWithTag(TeamCardTestTags.menuButton("team-2")).performClick()

    composeTestRule.onAllNodesWithTag(CreateTeamFormTestTags.FORM).assertCountEquals(0)
    composeTestRule.onNodeWithTag(TeamCardTestTags.editButton("team-2")).assertIsDisplayed()
  }

  @Test
  fun anotherTeamsMenu_withAnInvalidField_staysInTheEditAndOpensNothing() {
    open(FakeTeams(listOf(team("team-1", "Logistics"), team("team-2", "Bar"))))
    startEditing("team-1")
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("")

    composeTestRule.onNodeWithTag(TeamCardTestTags.menuButton("team-2")).performClick()

    // One edit at a time: opening another would drop the invalid field.
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).assertExists()
    composeTestRule.onNodeWithTag(TeamCardTestTags.editButton("team-2")).assertDoesNotExist()
  }

  @Test
  fun anotherTeamsMenu_clickedWithoutATouch_leavesTheEditAndOpens() {
    open(FakeTeams(listOf(team("team-1", "Logistics"), team("team-2", "Bar"))))
    startEditing("team-1")

    // As TalkBack does: the click action, with no tap around the edit.
    composeTestRule
        .onNodeWithTag(TeamCardTestTags.menuButton("team-2"))
        .performSemanticsAction(SemanticsActions.OnClick)

    composeTestRule.onAllNodesWithTag(CreateTeamFormTestTags.FORM).assertCountEquals(0)
    composeTestRule.onNodeWithTag(TeamCardTestTags.editButton("team-2")).assertIsDisplayed()
  }

  @Test
  fun anotherTeamsMenu_clickedWithoutATouchOnAnInvalidField_staysInTheEdit() {
    open(FakeTeams(listOf(team("team-1", "Logistics"), team("team-2", "Bar"))))
    startEditing("team-1")
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("")

    composeTestRule
        .onNodeWithTag(TeamCardTestTags.menuButton("team-2"))
        .performSemanticsAction(SemanticsActions.OnClick)

    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).assertExists()
    composeTestRule.onNodeWithTag(TeamCardTestTags.editButton("team-2")).assertDoesNotExist()
  }

  @Test
  fun finishingTheEdit_showsTheTeamAsSaved() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    open(teams)
    startEditing("team-1")

    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("Supply")
    tapOutsideTheEdit()

    composeTestRule.onNodeWithTag(CreateTeamFormTestTags.FORM).assertDoesNotExist()
    inSavedTeam("team-1", hasText("Supply")).assertIsDisplayed()
    composeTestRule.waitUntil(TIMEOUT_MILLIS) { teams.teams.single().name == "Supply" }
  }

  @Test
  fun finishingTheEdit_beforeTheBackendAnswers_showsTheEdit() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    val release = CompletableDeferred<Unit>()
    // Offline, the backend only answers once the connection is back.
    teams.beforeUpdate = { release.await() }
    open(teams)
    startEditing("team-1")

    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("Supply")
    tapOutsideTheEdit()

    // Shown while the write still waits for the backend.
    inSavedTeam("team-1", hasText("Supply")).assertIsDisplayed()
    release.complete(Unit)
  }

  @Test
  fun tapOutside_withAnInvalidField_staysInTheEditOnItsError() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    open(teams)
    startEditing("team-1")
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("")
    inSavedTeam("team-1", CreateTeamFormTestTags.DESCRIPTION_FIELD).performTextReplacement("Load")

    tapOutsideTheEdit()

    // The empty name stays on screen with its error; the valid description is saved.
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).assertTextEquals("")
    composeTestRule
        .onNodeWithText(context.getString(R.string.create_team_error_name_empty))
        .assertIsDisplayed()
    composeTestRule.waitUntil(TIMEOUT_MILLIS) { teams.teams.single().description == "Load" }
    assertEquals("Logistics", teams.teams.single().name)
  }

  @Test
  fun tapInsideTheEditedCard_staysInTheEdit() {
    open(FakeTeams(listOf(team("team-1", "Logistics"))))
    startEditing("team-1")

    inSavedTeam("team-1", CreateTeamFormTestTags.DESCRIPTION_FIELD).performClick()

    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).assertExists()
  }

  @Test
  fun scrollingAroundTheEditedCard_staysInTheEdit() {
    open(FakeTeams(listOf(team("team-1", "Logistics"))))
    startEditing("team-1")

    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.SECTION_TITLE).performTouchInput {
      swipeUp()
    }

    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).assertExists()
  }

  @Test
  fun longPressAroundTheEditedCard_isNotATapAndKeepsTheFieldPressed() {
    open(FakeTeams(listOf(team("team-1", "Logistics"))))
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ADD_ANOTHER_BUTTON).performClick()
    startEditing("team-1")

    // A long press selects text: it gives the field of the next team the focus, and leaves the
    // edit open.
    inActiveForm(CreateTeamFormTestTags.NAME_FIELD).performScrollTo().performTouchInput {
      longClick()
    }

    inActiveForm(CreateTeamFormTestTags.NAME_FIELD).assertIsFocused()
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).assertExists()
  }

  @Test
  fun tapOnAnotherButton_leavesTheEditAndDoesWhatTheButtonDoes() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    open(teams)
    startEditing("team-1")
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("Supply")

    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ADD_ANOTHER_BUTTON).performClick()

    inSavedTeam("team-1", hasText("Supply")).assertIsDisplayed()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ACTIVE_FORM).assertExists()
    composeTestRule.onAllNodesWithTag(CreateTeamFormTestTags.FORM).assertCountEquals(1)
  }

  @Test
  fun editingAgain_opensOnTheTeamAsLastSaved() {
    open(FakeTeams(listOf(team("team-1", "Logistics"))))
    startEditing("team-1")
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("Supply")
    tapOutsideTheEdit()

    startEditing("team-1")

    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).assertTextEquals("Supply")
  }

  @Test
  fun back_whileEditing_leavesTheEditBeforeTheStep() {
    val events = open(FakeTeams(listOf(team("team-1", "Logistics"))))
    startEditing("team-1")

    pressBack()

    composeTestRule.onNodeWithTag(CreateTeamFormTestTags.FORM).assertDoesNotExist()
    inSavedTeam("team-1", hasText("Logistics")).assertIsDisplayed()
    assertEquals(emptyList<String>(), events)
    pressBack()
    assertEquals(listOf("back"), events)
  }

  @Test
  fun editingTwice_whileAWriteWaits_writesTheLatestEditLast() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    val release = CompletableDeferred<Unit>()
    // Offline: every write waits for the connection.
    teams.beforeUpdate = { release.await() }
    open(teams)
    startEditing("team-1")
    inSavedTeam("team-1", CreateTeamFormTestTags.ICON_SELECTOR).performClick()
    composeTestRule.onNodeWithTag(CreateTeamFormTestTags.iconOption(TeamIcon.WINE)).performClick()
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("Supply")
    tapOutsideTheEdit()
    startEditing("team-1")
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("Kitchen")
    tapOutsideTheEdit()

    release.complete(Unit)

    // Both edits go through one queue, so the second one is written last, as the backend applies
    // writes in the order they were asked for; a save waiting in it writes the form as it is then.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) { teams.updatedNames.lastOrNull() == "Kitchen" }
    assertEquals("Logistics", teams.updatedNames.first())
    assertEquals("Kitchen", teams.teams.single().name)
  }

  @Test
  fun back_withAnInvalidField_staysInTheEdit() {
    val events = open(FakeTeams(listOf(team("team-1", "Logistics"))))
    startEditing("team-1")
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("")
    composeTestRule.runOnIdle {
      composeTestRule.activity
          .getSystemService(android.view.inputmethod.InputMethodManager::class.java)
          .hideSoftInputFromWindow(composeTestRule.activity.window.decorView.windowToken, 0)
    }

    pressBack()

    // The empty name stays on screen with its error rather than being dropped.
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).assertTextEquals("")
    composeTestRule
        .onNodeWithText(context.getString(R.string.create_team_error_name_empty))
        .assertIsDisplayed()
    assertEquals(emptyList<String>(), events)
  }

  @Test
  fun teamBeingEdited_deletedFromAnotherPhone_endsTheEdit() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics"), team("team-2", "Bar")))
    val events = open(teams)
    startEditing("team-1")

    teams.teams.removeAll { it.id == "team-1" }
    teams.teamsChanged()
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(TeamSetupScreenTestTags.savedTeam("team-1"))
          .fetchSemanticsNodes()
          .isEmpty()
    }

    // Nothing is left being edited, and Back leaves the step at once.
    composeTestRule.onAllNodesWithTag(CreateTeamFormTestTags.FORM).assertCountEquals(0)
    pressBack()
    assertEquals(listOf("back"), events)
  }

  @Test
  fun recreatingTheScreen_whileEditing_keepsTheEditAndWhatWasTyped() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    val restoration = StateRestorationTester(composeTestRule)
    restoration.setContent {
      ShifterTheme {
        TeamSetupScreen(
            viewModel = remember { TeamSetupViewModel(eventId, teams) },
            onBack = {},
            onProceed = {},
        )
      }
    }
    startEditing("team-1")
    // An invalid name, which no save ever takes: only the form holds it.
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("")

    restoration.emulateSavedInstanceStateRestore()

    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).assertTextEquals("")
    composeTestRule
        .onNodeWithText(context.getString(R.string.create_team_error_name_empty))
        .assertIsDisplayed()
  }

  @Test
  fun editingASavedTeam_savesAFieldOnceItLosesTheFocus() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    open(teams)
    startEditing("team-1")

    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("Supply")
    composeTestRule.waitForIdle()
    assertEquals("Logistics", teams.teams.single().name)
    // Moving on to the description is leaving the name.
    inSavedTeam("team-1", CreateTeamFormTestTags.DESCRIPTION_FIELD).performClick()

    composeTestRule.waitUntil(TIMEOUT_MILLIS) { teams.teams.single().name == "Supply" }
  }

  @Test
  fun editingASavedTeam_savesTheDescriptionOnceItLosesTheFocus() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    open(teams)
    startEditing("team-1")

    inSavedTeam("team-1", CreateTeamFormTestTags.DESCRIPTION_FIELD)
        .performTextReplacement("Bring the water")
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performClick()

    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      teams.teams.single().description == "Bring the water"
    }
  }

  @Test
  fun editingASavedTeam_savesTheIconAsSoonAsItIsPicked() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    open(teams)
    startEditing("team-1")

    inSavedTeam("team-1", CreateTeamFormTestTags.ICON_SELECTOR).performClick()
    composeTestRule.onNodeWithTag(CreateTeamFormTestTags.iconOption(TeamIcon.WINE)).performClick()

    composeTestRule.waitUntil(TIMEOUT_MILLIS) { teams.teams.single().icon == TeamIcon.WINE.id }
  }

  @Test
  fun editingASavedTeam_withAnEmptyName_showsTheErrorAndKeepsTheTeam() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    open(teams)
    startEditing("team-1")

    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("")
    inSavedTeam("team-1", CreateTeamFormTestTags.DESCRIPTION_FIELD).performClick()

    composeTestRule
        .onNodeWithText(context.getString(R.string.create_team_error_name_empty))
        .assertIsDisplayed()
    composeTestRule.waitForIdle()
    assertEquals("Logistics", teams.teams.single().name)
  }

  @Test
  fun editingASavedTeam_thatFailsToSave_showsASnackbar() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    open(teams)
    startEditing("team-1")
    composeTestRule.waitForIdle()
    teams.failure = IllegalStateException("denied")

    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("Supply")
    inSavedTeam("team-1", CreateTeamFormTestTags.DESCRIPTION_FIELD).performClick()

    val failure = context.getString(R.string.team_setup_save_failed, "Logistics")
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodesWithText(failure).fetchSemanticsNodes().isNotEmpty()
    }
    // Typing on leaves the report on screen.
    inSavedTeam("team-1", CreateTeamFormTestTags.DESCRIPTION_FIELD).performTextInput(" more")
    composeTestRule.onNodeWithText(failure).assertIsDisplayed()
  }

  @Test
  fun saveRefusedOnceTheEditIsClosed_isReportedAndTakenBack() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    open(teams)
    startEditing("team-1")
    composeTestRule.waitForIdle()
    val release = CompletableDeferred<Unit>()
    teams.beforeUpdate = { release.await() }
    teams.failure = IllegalStateException("denied")

    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("Supply")
    tapOutsideTheEdit()
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).assertDoesNotExist()
    release.complete(Unit)

    val failure = context.getString(R.string.team_setup_save_failed, "Logistics")
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodesWithText(failure).fetchSemanticsNodes().isNotEmpty()
    }
    // The card takes the refused name back, and so does the edit opened again.
    inSavedTeam("team-1", hasText("Logistics")).assertIsDisplayed()
    startEditing("team-1")
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).assertTextEquals("Logistics")
  }

  @Test
  fun leavingTheScreen_savesWhatTheFocusedFieldHolds() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    var shown by mutableStateOf(true)
    composeTestRule.setContent {
      ShifterTheme {
        if (shown) {
          TeamSetupScreen(
              viewModel = remember { TeamSetupViewModel(eventId, teams) },
              onBack = {},
              onProceed = {},
          )
        }
      }
    }
    startEditing("team-1")

    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("Supply")
    // The field still has the focus, which it loses as the screen goes.
    shown = false

    composeTestRule.waitUntil(TIMEOUT_MILLIS) { teams.teams.single().name == "Supply" }
  }

  @Test
  fun pressBack_withFocusedEdit_popsTheEntryAndSavesTheTeam() {
    // The first Back leaves the edit, which starts the save; the second leaves the step.
    checkNavigationWithDelayedSave {
      pressBack()
      pressBack()
    }
  }

  @Test
  fun headerBack_withFocusedEdit_popsTheEntryAndSavesTheTeam() {
    checkNavigationWithDelayedSave {
      composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()
    }
  }

  @Test
  fun proceed_withFocusedEdit_popsTheEntryAndSavesTheTeam() {
    checkNavigationWithDelayedSave {
      composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.PROCEED_BUTTON).performClick()
    }
  }

  private fun checkNavigationWithDelayedSave(leave: () -> Unit) {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    lateinit var navController: NavHostController
    lateinit var setup: TeamSetupViewModel
    val release = CompletableDeferred<Unit>()
    var updateStarted = false
    teams.beforeUpdate = {
      updateStarted = true
      release.await()
    }
    composeTestRule.setContent {
      ShifterTheme {
        navController = rememberNavController()
        NavHost(navController, startDestination = "overview") {
          composable("overview") {
            Button(onClick = { navController.navigate("teams") }) { Text("Manage teams") }
          }
          composable("teams") {
            setup = viewModel(factory = TeamSetupViewModel.factory(eventId, teams))
            TeamSetupScreen(
                viewModel = setup,
                onBack = { navController.popBackStack() },
                onProceed = { navController.popBackStack() },
                mode = TeamSetupMode.MANAGEMENT,
            )
          }
        }
      }
    }
    try {
      composeTestRule.onNodeWithText("Manage teams").performClick()
      startEditing("team-1")
      inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("Supply")
      // Hide the keyboard without moving focus, so Back leaves the destination.
      composeTestRule.runOnIdle {
        composeTestRule.activity
            .getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(composeTestRule.activity.window.decorView.windowToken, 0)
      }
      composeTestRule.waitForIdle()
      leave()
      composeTestRule.onNodeWithText("Manage teams").assertIsDisplayed()
      composeTestRule.waitUntil(TIMEOUT_MILLIS) {
        updateStarted && setup.viewModelScope.coroutineContext[Job]?.isCancelled == true
      }
      composeTestRule.runOnIdle {
        assertEquals("overview", navController.currentDestination?.route)
        assertNull(navController.previousBackStackEntry)
      }
    } finally {
      release.complete(Unit)
    }
    // The save left with the step still went through, once and with what was typed.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) { teams.teams.single().name == "Supply" }
    assertEquals(listOf("Supply"), teams.updatedNames)
  }

  @Test
  fun editingASavedTeam_withInvalidName_savesTheDescriptionAndIcon() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    open(teams)
    startEditing("team-1")
    inSavedTeam("team-1", CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("")
    inSavedTeam("team-1", CreateTeamFormTestTags.DESCRIPTION_FIELD)
        .performTextReplacement("Bring the water")
    inSavedTeam("team-1", CreateTeamFormTestTags.ICON_SELECTOR).performClick()
    composeTestRule.onNodeWithTag(CreateTeamFormTestTags.iconOption(TeamIcon.WINE)).performClick()

    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      teams.teams.single().description == "Bring the water" &&
          teams.teams.single().icon == TeamIcon.WINE.id
    }
    assertEquals("Logistics", teams.teams.single().name)
    composeTestRule
        .onNodeWithText(context.getString(R.string.create_team_error_name_empty))
        .assertIsDisplayed()
  }

  @Test
  fun failedLoad_isReportedAndRetryListsTheTeams() {
    val teams = FakeTeams(listOf(team("team-1", "Logistics")))
    teams.failure = IllegalStateException("offline")

    open(teams)

    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.LOAD_ERROR).assertIsDisplayed()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ACTIVE_FORM).assertDoesNotExist()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.PROCEED_BUTTON).assertIsNotEnabled()

    teams.failure = null
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.RETRY_BUTTON).performClick()

    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.LOAD_ERROR).assertDoesNotExist()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.savedTeam("team-1")).assertIsDisplayed()
  }

  @Test
  fun creatingATeam_listsItAndDismissesItsForm() {
    val teams = FakeTeams()
    open(teams)

    createTeam("Logistics")

    val created = teams.teams.single()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.savedTeam(created.id)).assertIsDisplayed()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ACTIVE_FORM).assertDoesNotExist()
    assertEquals("Logistics", created.name)
    // Told it worked, and shown the team read-only rather than still in a form.
    composeTestRule
        .onNodeWithText(context.getString(R.string.team_setup_created, "Logistics"))
        .assertIsDisplayed()
    composeTestRule.onNodeWithTag(CreateTeamFormTestTags.FORM).assertDoesNotExist()
  }

  @Test
  fun creatingTeams_startsEachFromAFreshForm() {
    val teams = FakeTeams()
    open(teams)

    createTeam("Logistics")
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ADD_ANOTHER_BUTTON).performClick()

    // The form of the second team starts empty: the ViewModel of the first is never reopened.
    inActiveForm(CreateTeamFormTestTags.NAME_FIELD).assertTextEquals("")
    inActiveForm(CreateTeamFormTestTags.DESCRIPTION_FIELD).assertTextEquals("")

    createTeam("Bar")

    assertEquals(listOf("Logistics", "Bar"), teams.teams.map { it.name })
    // Two teams, each under its own id.
    for (team in teams.teams) {
      composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.savedTeam(team.id)).assertExists()
    }
  }

  @Test
  fun cancellingTheForm_dropsItWithoutTouchingTheSavedTeams() {
    val teams = FakeTeams()
    open(teams)
    createTeam("Logistics")
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ADD_ANOTHER_BUTTON).performClick()
    inActiveForm(CreateTeamFormTestTags.NAME_FIELD).performTextInput("Bar")

    inActiveForm(CreateTeamFormTestTags.CANCEL_BUTTON).performScrollTo().performClick()

    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ACTIVE_FORM).assertDoesNotExist()
    assertEquals(listOf("Logistics"), teams.teams.map { it.name })
    composeTestRule
        .onNodeWithTag(TeamSetupScreenTestTags.savedTeam(teams.teams.single().id))
        .assertIsDisplayed()
  }

  @Test
  fun addAnotherTeam_onAnEventWithTeams_opensAForm() {
    open(FakeTeams(listOf(team("team-1", "Logistics"))))
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ACTIVE_FORM).assertDoesNotExist()

    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ADD_ANOTHER_BUTTON).performClick()

    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ACTIVE_FORM).assertIsDisplayed()
    inActiveForm(CreateTeamFormTestTags.NAME_FIELD).assertTextEquals("")
  }

  @Test
  fun proceeding_waitsForATeamToExist() {
    val events = open(FakeTeams())

    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.PROCEED_BUTTON).assertIsNotEnabled()
    createTeam("Logistics")

    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.PROCEED_BUTTON).assertIsEnabled()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.PROCEED_BUTTON).performClick()

    assertEquals(listOf("proceed"), events)
  }

  @Test
  fun proceeding_withATeamAlready_isPossibleAtOnce() {
    val events = open(FakeTeams(listOf(team("team-1", "Logistics"))))

    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.PROCEED_BUTTON).performClick()

    assertEquals(listOf("proceed"), events)
  }

  @Test
  fun header_leavesTheStep() {
    val events = open(FakeTeams())

    composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()

    assertEquals(listOf("back"), events)
  }

  @Test
  fun creationMode_asksToCreateTheEventAndWaitsForATeam() {
    show(TeamSetupUiState(isLoading = false))

    composeTestRule
        .onNodeWithTag(TeamSetupScreenTestTags.PROCEED_BUTTON)
        .assertTextEquals(context.getString(R.string.team_setup_proceed))
        .assertIsNotEnabled()
    composeTestRule.onNodeWithText(context.getString(R.string.create_event_title)).assertExists()
  }

  @Test
  fun managementMode_isDoneAndNeedsNoTeamToLeave() {
    show(TeamSetupUiState(isLoading = false), TeamSetupMode.MANAGEMENT)

    // The event exists already, so leaving its teams is never blocked.
    composeTestRule
        .onNodeWithTag(TeamSetupScreenTestTags.PROCEED_BUTTON)
        .assertTextEquals(context.getString(R.string.team_setup_done))
        .assertIsEnabled()
    composeTestRule
        .onNodeWithText(context.getString(R.string.team_setup_manage_title))
        .assertExists()
    composeTestRule
        .onNodeWithText(context.getString(R.string.create_event_title))
        .assertDoesNotExist()
  }

  @Test
  fun opening_saysWhatTheStepIsAbout() {
    open(FakeTeams())

    assertHeading(context.getString(R.string.team_setup_section_title))
    composeTestRule
        .onNodeWithTag(TeamSetupScreenTestTags.SUBTITLE)
        .assertTextEquals(context.getString(R.string.team_setup_subtitle))
  }

  @Test
  fun creatingATeam_countsItInTheHeading() {
    open(FakeTeams())

    createTeam("Logistics")

    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(TeamSetupScreenTestTags.SECTION_TITLE)
          .fetchSemanticsNodes()
          .any {
            it.config.getOrNull(SemanticsProperties.Text)?.joinToString() == creationHeading(1)
          }
    }
  }

  @Test
  fun creation_withSeveralTeams_countsThemInTheHeading() {
    show(
        TeamSetupUiState(
            isLoading = false,
            teams = listOf(team("t1", "Logistics"), team("t2", "Bar"), team("t3", "Kitchen")),
        )
    )

    assertHeading(creationHeading(3))
  }

  @Test
  fun management_withNoTeam_saysThereIsNone() {
    show(TeamSetupUiState(isLoading = false), TeamSetupMode.MANAGEMENT)

    assertHeading(context.getString(R.string.team_setup_manage_no_team))
  }

  @Test
  fun management_headsTheTeamsWithTheirCountAlone() {
    show(
        TeamSetupUiState(isLoading = false, teams = listOf(team("t1", "Logistics"))),
        TeamSetupMode.MANAGEMENT,
    )

    assertHeading(teamCount(1))
    // The top bar says "Manage teams": the heading no longer reads "Team creation".
    composeTestRule
        .onNodeWithText(context.getString(R.string.team_setup_section_title), substring = true)
        .assertDoesNotExist()
  }

  private fun teamCount(count: Int) =
      context.resources.getQuantityString(R.plurals.team_setup_team_count, count, count)

  private fun creationHeading(count: Int) =
      context.getString(R.string.team_setup_section_title_count, teamCount(count))

  private fun assertHeading(text: String) {
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.SECTION_TITLE).assertTextEquals(text)
  }

  private companion object {
    /** Long enough for a slow CI emulator, where the default second is tight. */
    const val TIMEOUT_MILLIS = 5_000L
  }
}
