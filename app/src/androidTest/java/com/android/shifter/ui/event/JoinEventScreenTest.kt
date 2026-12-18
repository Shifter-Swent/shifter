// Co-authored-by: OpenAI Codex (GPT-6) <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.shifter.R
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.JoinCode
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.shift.ShiftSlot
import com.swent.shifter.model.shift.slotOf
import com.swent.shifter.model.team.TeamChoice
import com.swent.shifter.ui.components.FormErrorTestTags
import com.swent.shifter.ui.components.StepFlowSheetTestTags
import com.swent.shifter.ui.components.shifts.ShiftGridTestTags
import com.swent.shifter.ui.navigation.NavigationTestTags
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JoinEventScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun typingTheCode_findsTheEvent() {
    var typed = ""
    var findClicks = 0
    composeTestRule.setContent {
      Content(
          uiState = JoinEventUiState(joinCode = "ABC234"),
          onJoinCodeChange = { typed = it },
          onFindEvent = { findClicks++ },
      )
    }

    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD)
        .performTextReplacement("XYZ")
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.FIND_BUTTON)
        .performScrollTo()
        .performClick()

    assertEquals("XYZ", typed)
    assertEquals(1, findClicks)
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).assertDoesNotExist()
  }

  @Test
  fun codeStep_showsOneBoxPerCharacter() {
    composeTestRule.setContent { Content(uiState = JoinEventUiState()) }

    repeat(JoinCode.LENGTH) { codeBox(it).assertTextEquals("") }
    codeBox(JoinCode.LENGTH).assertDoesNotExist()
  }

  @Test
  fun typing_fillsTheNextBox() {
    showCodeStep()

    codeField().performTextInput("a")
    codeField().performTextInput("b")

    codeBox(0).assertTextEquals("A")
    codeBox(1).assertTextEquals("B")
    codeBox(2).assertTextEquals("")
  }

  @OptIn(ExperimentalTestApi::class)
  @Test
  fun deleting_emptiesTheLastBox() {
    showCodeStep()

    codeField().performTextInput("AB")
    codeField().performKeyInput { pressKey(Key.Backspace) }

    codeBox(0).assertTextEquals("A")
    codeBox(1).assertTextEquals("")
  }

  @Test
  fun pasting_fillsEveryBoxAndEnablesFind() {
    showCodeStep()

    codeField().performTextReplacement("abc-234")

    "ABC234".forEachIndexed { index, char -> codeBox(index).assertTextEquals(char.toString()) }
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.FIND_BUTTON).assertIsEnabled()
  }

  @Test
  fun typing_aSeventhCharacter_leavesTheBoxesUnchanged() {
    showCodeStep()

    codeField().performTextInput("ABC234")
    codeField().performTextInput("X")

    "ABC234".forEachIndexed { index, char -> codeBox(index).assertTextEquals(char.toString()) }
  }

  @Test
  fun typing_aCharacterNoCodeUses_showsItWithTheHintAndDisablesFind() {
    showCodeStep()

    codeField().performTextInput("abcde0")

    codeBox(5).assertTextEquals("0")
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.CODE_HINT).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.FIND_BUTTON).assertIsNotEnabled()
  }

  @Test
  fun codeStep_onANarrowScreenWithALargeFont_fitsEveryBox() {
    composeTestRule.setContent {
      CompositionLocalProvider(
          LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)
      ) {
        Box(Modifier.width(NARROW_SCREEN)) { Content(uiState = JoinEventUiState("ABC234")) }
      }
    }

    repeat(JoinCode.LENGTH) {
      codeBox(it).assertIsDisplayed()
      assertTrue(codeBox(it).getUnclippedBoundsInRoot().right <= NARROW_SCREEN)
    }
  }

  @Test
  fun find_untilTheCodeIsComplete_staysDisabled() {
    var findClicks = 0
    composeTestRule.setContent {
      Content(uiState = JoinEventUiState(joinCode = "ABC23"), onFindEvent = { findClicks++ })
    }

    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.FIND_BUTTON).assertIsNotEnabled()
    codeField().performImeAction()

    assertEquals(0, findClicks)
  }

  @Test
  fun loading_disablesTheScanButton() {
    composeTestRule.setContent {
      Content(uiState = JoinEventUiState(joinCode = "ABC234", isLoading = true))
    }

    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.SCAN_BUTTON).assertIsNotEnabled()
  }

  @Test
  fun keyboardDone_withACompleteCode_findsTheEvent() {
    var findClicks = 0
    composeTestRule.setContent {
      Content(uiState = JoinEventUiState(joinCode = "ABC234"), onFindEvent = { findClicks++ })
    }

    codeField().performImeAction()

    assertEquals(1, findClicks)
  }

  // ── Applying in the step sheet (#1154) ──

  @Test
  fun foundEvent_opensTheSheetOnEventDetails() {
    composeTestRule.setContent { Content(uiState = shiftsState()) }

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.SHEET).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.EVENT_TITLE).assertTextEquals("Lakeside")
    header(R.string.event_details_title, step = 1, of = 3).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.STEP_BACK_BUTTON).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).assertIsEnabled()
    // The code under the sheet is out of reach.
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD).assertDoesNotExist()
  }

  @Test
  fun tabbingWithTheSheetUp_neverReachesTheCodeUnderIt() {
    var codeChanges = 0
    composeTestRule.setContent {
      Content(uiState = shiftsState(), onJoinCodeChange = { codeChanges++ })
    }

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.SHEET).performKeyInput {
      repeat(TAB_PRESSES) {
        pressKey(Key.Tab)
        pressKey(Key.A)
      }
    }

    assertEquals(0, codeChanges)
  }

  @Test
  fun nextAndBack_moveBetweenTheSteps() {
    composeTestRule.setContent { Content(uiState = shiftsState()) }

    next()
    header(R.string.join_event_step_team, step = 2, of = 3).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.teamOption("bar")).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.EVENT_TITLE).assertDoesNotExist()
    next()
    header(R.string.join_event_step_shifts, step = 3, of = 3).assertIsDisplayed()
    composeTestRule.onNodeWithTag(ShiftGridTestTags.GRID).assertExists()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).assertDoesNotExist()

    stepBack()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.teamOption("bar")).assertIsDisplayed()
    stepBack()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.EVENT_TITLE).assertIsDisplayed()
  }

  @Test
  fun nextOnTeamSelection_untilATeamIsPicked_staysDisabled() {
    val picked = mutableListOf<String>()
    composeTestRule.setContent {
      Content(
          uiState = shiftsState().copy(selectedTeamId = null),
          onTeamSelected = { picked += it },
      )
    }

    next()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.teamOption("welcome")).performClick()

    assertEquals(listOf("welcome"), picked)
  }

  @Test
  fun eventWithoutShifts_hasTwoStepsWithApplyOnTheTeam() {
    var applyClicks = 0
    composeTestRule.setContent {
      Content(
          uiState = JoinEventUiState(event = EVENT, teams = TEAMS, selectedTeamId = "bar"),
          onApply = { applyClicks++ },
      )
    }

    next()
    header(R.string.join_event_step_team, step = 2, of = 2).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).assertDoesNotExist()
    composeTestRule.onNodeWithTag(ShiftGridTestTags.GRID).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.PICK_A_SHIFT).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).performClick()

    assertEquals(1, applyClicks)
  }

  // ── Leaving the application (#1223) ──

  @Test
  fun close_onEventDetails_asksThenLeaveLeavesTheScreen() {
    var leaves = 0
    composeTestRule.setContent { Content(uiState = shiftsState(), onLeave = { leaves++ }) }

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).performClick()

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertIsDisplayed()
    composeTestRule.onNodeWithText(string(R.string.join_event_leave_title)).assertIsDisplayed()
    assertEquals(0, leaves)
    composeTestRule
        .onNodeWithTag(StepFlowSheetTestTags.CONFIRM_CLOSE)
        .assertTextEquals(string(R.string.join_event_leave_confirm))
        .performClick()
    composeTestRule.waitForIdle()
    assertEquals(1, leaves)
  }

  @Test
  fun keepApplying_keepsTheStepAndTheTeamPicked() {
    var leaves = 0
    composeTestRule.setContent { Content(uiState = shiftsState(), onLeave = { leaves++ }) }
    next()

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).performClick()
    composeTestRule
        .onNodeWithTag(StepFlowSheetTestTags.KEEP_EDITING)
        .assertTextEquals(string(R.string.join_event_leave_dismiss))
        .performClick()

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertDoesNotExist()
    header(R.string.join_event_step_team, step = 2, of = 3).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.teamOption("bar")).assertIsSelected()
    assertEquals(0, leaves)
  }

  @Test
  fun keepApplying_onShiftSelection_keepsTheShiftsPicked() {
    composeTestRule.setContent {
      Content(uiState = shiftsState(picked = setOf(shiftAt(FRIDAY, 18).shiftId)))
    }
    goToShifts()

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).performClick()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.KEEP_EDITING).performClick()

    header(R.string.join_event_step_shifts, step = 3, of = 3).assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.SHIFTS_PICKED)
        .assertTextEquals("1 shift picked: Fri 18–20")
  }

  @Test
  fun pullingTheSheetDown_asksBeforeLeaving() {
    var leaves = 0
    composeTestRule.setContent { Content(uiState = shiftsState(), onLeave = { leaves++ }) }

    pullTheSheetDown()

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertIsDisplayed()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.SHEET).assertExists()
    assertEquals(0, leaves)
  }

  @Test
  fun leave_onTheLastStep_disablesApplyWhileNavigationCompletes() {
    var leaves = 0
    composeTestRule.setContent {
      Content(
          uiState = shiftsState(picked = setOf(shiftAt(FRIDAY, 18).shiftId)),
          onLeave = { leaves++ },
      )
    }
    goToShifts()
    val apply = composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON)
    apply.assertIsEnabled()

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).performClick()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CONFIRM_CLOSE).performClick()

    apply.assertIsNotEnabled()
    assertEquals(1, leaves)
  }

  @Test
  fun close_afterTheRequestIsSent_leavesWithoutAsking() {
    var leaves = 0
    composeTestRule.setContent {
      Content(uiState = sentState(MembershipRequestStatus.PENDING), onLeave = { leaves++ })
    }

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertDoesNotExist()
    assertEquals(1, leaves)
  }

  @Test
  fun close_onAnEndedEvent_leavesWithoutAsking() {
    var leaves = 0
    composeTestRule.setContent {
      Content(uiState = JoinEventUiState(event = EVENT, hasEnded = true), onLeave = { leaves++ })
    }

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertDoesNotExist()
    assertEquals(1, leaves)
  }

  @Test
  fun sending_blocksClosingTheSheetUntilTheRequestFails() {
    var uiState by mutableStateOf(shiftsState().copy(isLoading = true))
    var leaves = 0
    composeTestRule.setContent { Content(uiState = uiState, onLeave = { leaves++ }) }

    val header = composeTestRule.onNodeWithTag(StepFlowSheetTestTags.HEADER)
    val originalTop = header.getUnclippedBoundsInRoot().top
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).assertIsNotEnabled()
    pullTheSheetDown()
    pressBack()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.EVENT_TITLE).assertIsDisplayed()
    assertEquals(originalTop, header.getUnclippedBoundsInRoot().top)
    assertEquals(0, leaves)

    composeTestRule.runOnIdle {
      uiState = uiState.copy(isLoading = false, error = JoinEventError.OFFLINE)
    }
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).assertIsEnabled().performClick()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertIsDisplayed()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CONFIRM_CLOSE).performClick()
    composeTestRule.waitForIdle()

    assertEquals(1, leaves)
  }

  @Test
  fun apply_untilATeamIsPicked_staysDisabled() {
    composeTestRule.setContent { Content(uiState = JoinEventUiState(event = EVENT, teams = TEAMS)) }

    // Without shifts, Team selection is the last step, which holds Apply.
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).performClick()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).assertIsNotEnabled()
  }

  @Test
  fun pickingATeam_showsItAsSelected() {
    composeTestRule.setContent {
      Content(uiState = JoinEventUiState(event = EVENT, teams = TEAMS, selectedTeamId = "bar"))
    }

    next()

    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.teamOption("bar")).assertIsSelected()
  }

  @Test
  fun endedEvent_hasOnlyItsDetailsAndSaysItHasEnded() {
    composeTestRule.setContent {
      Content(uiState = JoinEventUiState(event = EVENT, teams = TEAMS, hasEnded = true))
    }

    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.EVENT_TITLE).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.ENDED).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.STEP_BACK_BUTTON).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).assertDoesNotExist()
    // Nothing below the ended text asks to send a request.
    composeTestRule.onNodeWithText(string(R.string.event_details_apply_hint)).assertDoesNotExist()
  }

  private fun string(id: Int) =
      InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

  @Test
  fun eventWithoutTeam_saysSoAndTakesARequest() {
    var applyClicks = 0
    composeTestRule.setContent {
      Content(uiState = JoinEventUiState(event = EVENT), onApply = { applyClicks++ })
    }

    next()

    noTeams().assertTextEquals(string(R.string.join_event_no_teams))
    composeTestRule.onNodeWithText(string(R.string.join_event_choose_team)).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).performClick()
    assertEquals(1, applyClicks)
  }

  @Test
  fun eventWithShiftsButNoTeam_goesOnToItsShifts() {
    composeTestRule.setContent {
      Content(uiState = shiftsState().copy(teams = emptyList(), selectedTeamId = null))
    }

    goToShifts()

    composeTestRule.onNodeWithTag(ShiftGridTestTags.GRID).assertExists()
  }

  @Test
  fun requestSentWithoutATeam_saysSoAndStillLeadsToItsShifts() {
    // The organizer added teams since: the request still names none of them.
    composeTestRule.setContent {
      Content(
          uiState =
              shiftsState(picked = setOf(shiftAt(FRIDAY, 18).shiftId))
                  .copy(selectedTeamId = null, requestStatus = MembershipRequestStatus.PENDING)
      )
    }

    next()
    noTeams().assertTextEquals(string(R.string.join_event_request_without_team))
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.teamOption("bar")).assertDoesNotExist()

    next()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.SHIFTS_PICKED).assertIsDisplayed()
  }

  @Test
  fun teamsAddedMeanwhile_asksToChooseOne() {
    composeTestRule.setContent {
      Content(
          uiState =
              JoinEventUiState(event = EVENT, teams = TEAMS, error = JoinEventError.TEAMS_ADDED)
      )
    }

    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.ERROR_MESSAGE)
        .assertTextEquals(string(R.string.join_event_error_teams_added))
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.teamOption("bar")).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).assertIsNotEnabled()
  }

  @Test
  fun teamsAddedWhileOnTheShifts_goesBackToTheTeams() {
    var uiState by
        mutableStateOf(
            shiftsState(picked = setOf(shiftAt(FRIDAY, 18).shiftId))
                .copy(teams = emptyList(), selectedTeamId = null)
        )
    composeTestRule.setContent { Content(uiState = uiState) }
    goToShifts()

    uiState = uiState.copy(teams = TEAMS, error = JoinEventError.TEAMS_ADDED)

    header(R.string.join_event_step_team, step = 2, of = 3).assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.ERROR_MESSAGE)
        .assertTextEquals(string(R.string.join_event_error_teams_added))
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.teamOption("bar")).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).assertIsNotEnabled()
  }

  @Test
  fun rotation_afterTheTeamsWereAdded_keepsTheStepTheVolunteerWentTo() {
    val restoration = StateRestorationTester(composeTestRule)
    restoration.setContent {
      Content(
          uiState = shiftsState().copy(selectedTeamId = null, error = JoinEventError.TEAMS_ADDED)
      )
    }
    stepBack()

    restoration.emulateSavedInstanceStateRestore()

    header(R.string.event_details_title, step = 1, of = 3).assertIsDisplayed()
  }

  @Test
  fun requestToATeamDeletedSince_saysItHasNoTeam() {
    composeTestRule.setContent {
      Content(
          uiState = sentState(MembershipRequestStatus.ACCEPTED).copy(selectedTeamId = "deleted")
      )
    }

    next()

    noTeams().assertTextEquals(string(R.string.join_event_request_without_team))
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.teamOption("bar")).assertDoesNotExist()
  }

  private fun noTeams() = composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NO_TEAMS)

  @Test
  fun codeStep_keepsItsTitleAndLeavesWithTheBackButton() {
    var leaves = 0
    composeTestRule.setContent { Content(uiState = JoinEventUiState(), onLeave = { leaves++ }) }

    // Only the back button is added: the title stays in the step, with no top bar.
    composeTestRule.onNodeWithText("Join an event").assertIsDisplayed()
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertDoesNotExist()
    composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()

    assertEquals(1, leaves)
  }

  @Test
  fun foundEvent_showsItsDetails() {
    composeTestRule.setContent { Content(uiState = JoinEventUiState(event = EVENT)) }

    composeTestRule.onNodeWithTag(EventDetailsTestTags.CATEGORY).assertTextEquals("Music")
    composeTestRule.onNodeWithTag(EventDetailsTestTags.VENUE).assertTextEquals("Lausanne")
    composeTestRule
        .onNodeWithTag(EventDetailsTestTags.DESCRIPTION)
        .assertTextEquals("A festival by the lake.")
    composeTestRule.onNodeWithTag(EventDetailsTestTags.DATE).assertIsDisplayed()
  }

  @Test
  fun applying_replacesTheButton() {
    composeTestRule.setContent { Content(uiState = sentState(MembershipRequestStatus.PENDING)) }

    next()

    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLIED_MESSAGE).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).assertDoesNotExist()
  }

  @Test
  fun endedEvent_withARequestSent_stillShowsTheRequest() {
    composeTestRule.setContent {
      Content(uiState = sentState(MembershipRequestStatus.PENDING).copy(hasEnded = true))
    }

    next()

    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLIED_MESSAGE).assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.ENDED).assertDoesNotExist()
  }

  @Test
  fun decidedRequest_isShownAsSuch() {
    composeTestRule.setContent { Content(uiState = sentState(MembershipRequestStatus.REJECTED)) }

    next()

    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.APPLIED_MESSAGE)
        .assertTextEquals("● Your request was declined")
  }

  @Test
  fun unknownCode_marksTheCodeFieldInError() {
    composeTestRule.setContent {
      Content(uiState = JoinEventUiState(error = JoinEventError.UNKNOWN_CODE))
    }

    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.ERROR_MESSAGE)
        .assertTextEquals("No event uses this code")
    val field = JoinEventScreenTestTags.JOIN_CODE_FIELD
    composeTestRule
        .onNodeWithTag(field)
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "No event uses this code"))
    composeTestRule
        .onNodeWithTag(FormErrorTestTags.icon(field), useUnmergedTree = true)
        .assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).assertDoesNotExist()
  }

  // ── The shifts the volunteer picks (#600), on the last step ──

  @Test
  fun shifts_withNonePicked_showTheGridAndKeepApplyDisabled() {
    composeTestRule.setContent { Content(uiState = shiftsState()) }

    goToShifts()

    composeTestRule.onNodeWithTag(ShiftGridTestTags.GRID).performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.SHIFTS_HELP).assertExists()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.SHIFTS_PICKED).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).assertIsNotEnabled()
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.PICK_A_SHIFT)
        .assertTextEquals(string(R.string.join_event_pick_a_shift))
  }

  @Test
  fun tappingAnOpenSlot_picksItsShift() {
    val picked = mutableListOf<String>()
    composeTestRule.setContent {
      Content(uiState = shiftsState(), onShiftPicked = { picked += it })
    }

    goToShifts()
    tapSlot(FRIDAY, 18)

    assertEquals(listOf(shiftAt(FRIDAY, 18).shiftId), picked)
  }

  @Test
  fun tappingAClosedSlot_picksNothing() {
    val picked = mutableListOf<String>()
    composeTestRule.setContent {
      Content(uiState = shiftsState(), onShiftPicked = { picked += it })
    }

    goToShifts()
    tapSlot(FRIDAY, 10)

    assertEquals(emptyList<String>(), picked)
  }

  @Test
  fun pickedShifts_areSummedUpAndEnableApply() {
    composeTestRule.setContent {
      Content(uiState = shiftsState(picked = SHIFTS.map(ShiftSlot::shiftId).toSet()))
    }

    goToShifts()

    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.SHIFTS_PICKED)
        .assertTextEquals("3 shifts picked: Fri 18–20, Sat 10–14")
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).assertIsEnabled()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.PICK_A_SHIFT).assertDoesNotExist()
  }

  @Test
  fun requestSent_withShifts_showsOnlyTheirSummary() {
    composeTestRule.setContent {
      Content(
          uiState =
              shiftsState(picked = setOf(shiftAt(FRIDAY, 18).shiftId))
                  .copy(requestStatus = MembershipRequestStatus.PENDING)
      )
    }

    goToShifts()

    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.SHIFTS_PICKED)
        .assertTextEquals("1 shift picked: Fri 18–20")
    composeTestRule.onNodeWithTag(ShiftGridTestTags.GRID).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.SHIFTS_HELP).assertDoesNotExist()
  }

  @Test
  fun pickingOpenedDuringTheEvent_startsTheGridThatDay() {
    composeTestRule.setContent {
      Content(
          uiState =
              shiftsState()
                  .copy(
                      shiftPicking =
                          ShiftPicking(SHIFTS.drop(1), pickableFrom = shiftAt(SATURDAY, 10).startAt)
                  )
      )
    }

    goToShifts()

    composeTestRule.onNodeWithTag(ShiftGridTestTags.day(SATURDAY)).assertExists()
    composeTestRule.onNodeWithTag(ShiftGridTestTags.day(FRIDAY)).assertDoesNotExist()
  }

  @Test
  fun noShiftLeft_saysSoWithoutAGrid() {
    composeTestRule.setContent {
      Content(uiState = shiftsState().copy(shiftPicking = ShiftPicking(eventHasShifts = true)))
    }

    goToShifts()

    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NO_SHIFT_LEFT).assertExists()
    composeTestRule.onNodeWithTag(ShiftGridTestTags.GRID).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.PICK_A_SHIFT).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).assertIsNotEnabled()
  }

  @Test
  fun requestSentBeforeTheShifts_hasNoShiftStep() {
    composeTestRule.setContent {
      Content(uiState = shiftsState().copy(requestStatus = MembershipRequestStatus.PENDING))
    }

    next()

    // Team selection is the last step, with the request in place of Apply.
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLIED_MESSAGE).assertIsDisplayed()
    composeTestRule.onNodeWithTag(ShiftGridTestTags.GRID).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.SHIFTS_PICKED).assertDoesNotExist()
  }

  /** The header of the sheet, read out as the [step]th step of [of], titled [title]. */
  private fun header(title: Int, step: Int, of: Int) =
      composeTestRule.onNodeWithContentDescription(
          InstrumentationRegistry.getInstrumentation()
              .targetContext
              .getString(R.string.step_flow_progress, string(title), step, of)
      )

  private fun next() =
      composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).performClick()

  private fun stepBack() =
      composeTestRule.onNodeWithTag(JoinEventScreenTestTags.STEP_BACK_BUTTON).performClick()

  /** From Event details, to Shift selection, past Team selection. */
  private fun goToShifts() {
    next()
    next()
  }

  /** The event without shifts, with a request already sent to the team "bar" with [status]. */
  private fun sentState(status: MembershipRequestStatus) =
      JoinEventUiState(event = EVENT, teams = TEAMS, selectedTeamId = "bar", requestStatus = status)

  /**
   * Taps the slot of [day] at [hour]. The screen is scrolled to the whole grid first: scrolling to
   * a cell only scrolls the grid's row of days sideways, which leaves it out of view.
   */
  private fun tapSlot(day: LocalDate, hour: Int) {
    composeTestRule.onNodeWithTag(ShiftGridTestTags.GRID).performScrollTo()
    composeTestRule.onNodeWithTag(ShiftGridTestTags.slot(day, hour)).performClick()
  }

  /** Pulls the header of the sheet down far enough to close it, when it can be closed. */
  private fun pullTheSheetDown() {
    val distance = with(composeTestRule.density) { PULL_DISTANCE.toPx() }
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.HEADER).performTouchInput {
      swipe(center, center + Offset(0f, distance), durationMillis = 1_000)
    }
    composeTestRule.waitForIdle()
  }

  /** The event of [SHIFTS], with a team picked and the shifts of [picked]. */
  private fun shiftsState(picked: Set<String> = emptySet()) =
      JoinEventUiState(
          event = SHIFTS_EVENT,
          teams = TEAMS,
          selectedTeamId = "bar",
          shiftPicking = ShiftPicking(SHIFTS, picked),
      )

  @Composable
  private fun Content(
      uiState: JoinEventUiState,
      onJoinCodeChange: (String) -> Unit = {},
      onFindEvent: () -> Unit = {},
      onLeave: () -> Unit = {},
      onTeamSelected: (String) -> Unit = {},
      onApply: () -> Unit = {},
      onShiftPicked: (String) -> Unit = {},
  ) =
      JoinEventContent(
          uiState,
          onJoinCodeChange,
          onFindEvent,
          onLeave,
          onTeamSelected,
          onApply,
          onShiftPicked = onShiftPicked,
      )

  /** The code step keeping the code typed, normalized like the ViewModel does. */
  private fun showCodeStep() {
    composeTestRule.setContent {
      var joinCode by remember { mutableStateOf("") }
      Content(
          uiState = JoinEventUiState(joinCode = joinCode),
          onJoinCodeChange = { joinCode = JoinCode.normalize(it) },
      )
    }
  }

  private fun codeField() = composeTestRule.onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD)

  private fun codeBox(index: Int) =
      composeTestRule.onNodeWithTag(JoinEventScreenTestTags.codeBox(index), useUnmergedTree = true)

  private companion object {
    val NARROW_SCREEN = 320.dp

    /** A slow pull of the header past the sheet's dismiss distance. */
    val PULL_DISTANCE = 210.dp

    /** More Tabs than the sheet has focusable elements, so focus would wrap past them. */
    const val TAB_PRESSES = 20

    /** The phone's zone, which the screen reads the shifts in. */
    val ZONE: ZoneId = ZoneId.systemDefault()
    val FRIDAY: LocalDate = LocalDate.parse("2026-06-19")
    val SATURDAY: LocalDate = FRIDAY.plusDays(1)

    /** The public slot of the shift of [day] at [hour], as a candidate reads it (#474). */
    fun shiftAt(day: LocalDate, hour: Int): ShiftSlot = slotOf(day, hour, ZONE)

    /** Friday 18–20, then Saturday 10–12 and 12–14, back to back. */
    val SHIFTS = listOf(shiftAt(FRIDAY, 18), shiftAt(SATURDAY, 10), shiftAt(SATURDAY, 12))
    val EVENT =
        Event(
            id = "event-1",
            organizerId = "organizer-1",
            title = "Lakeside",
            description = "A festival by the lake.",
            type = EventType.MUSIC,
            startAt = Instant.ofEpochSecond(1_000),
            endAt = Instant.ofEpochSecond(2_000),
            location = EventLocation("Lausanne"),
            createdAt = Instant.ofEpochSecond(500),
        )
    val SHIFTS_EVENT = EVENT.copy(startAt = SHIFTS.first().startAt, endAt = SHIFTS.last().endAt)
    val TEAMS =
        listOf("welcome" to "Welcome", "bar" to "Bar").map { (id, name) ->
          TeamChoice(id = id, name = name, description = "", icon = "star")
        }
  }
}
