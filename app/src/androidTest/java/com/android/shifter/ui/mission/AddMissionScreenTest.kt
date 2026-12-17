// Co-authored-by: OpenAI Codex (GPT-6) <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.mission

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasImeAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.Saved
import com.swent.shifter.model.Synced
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.mission.AssignedMissions
import com.swent.shifter.model.mission.AssigneeOption
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamChoice
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.ui.components.ActionFailure
import com.swent.shifter.ui.components.FormErrorTestTags
import com.swent.shifter.ui.map.CenterPinPickerTestTags
import com.swent.shifter.ui.navigation.NavigationTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AddMissionScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val eventDay = LocalDate.of(2027, 6, 20)
  private val period =
      EventPeriod(
          title = "Local Food Drive",
          start = LocalDateTime.of(eventDay, LocalTime.of(10, 0)),
          end = LocalDateTime.of(eventDay, LocalTime.of(18, 0)),
      )
  private val teams = listOf(TeamOption("logistics", "Logistics"), TeamOption("bar", "Bar"))
  private val loaded =
      AddMissionUiState(event = period, isLoadingEvent = false, teams = teams, day = eventDay)

  private fun setContent(
      state: AddMissionUiState,
      actions: AddMissionActions = AddMissionActions(),
  ) {
    composeTestRule.setContent {
      ShifterTheme { AddMissionContent(state, actions, remember { SnackbarHostState() }) }
    }
  }

  private fun node(tag: String) = composeTestRule.onNodeWithTag(tag)

  private fun errorNode(field: MissionFormField) =
      composeTestRule.onNodeWithTag(AddMissionScreenTestTags.error(field), useUnmergedTree = true)

  private fun assertScheduleFocus(error: MissionFormError, tag: String) {
    composeTestRule.setContent {
      var state by remember { mutableStateOf(loaded) }
      ShifterTheme {
        AddMissionContent(
            state,
            AddMissionActions(
                onSubmit = { state = state.copy(errors = setOf(error), rejectedSubmissions = 1) }
            ),
            remember { SnackbarHostState() },
        )
      }
    }
    node(AddMissionScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()
    node(tag).assertIsDisplayed().assertIsFocused()
  }

  @Test
  fun submit_withoutDay_focusesDay() {
    assertScheduleFocus(MissionFormError.DAY_MISSING, AddMissionScreenTestTags.DAY_FIELD)
  }

  @Test
  fun submit_withoutStart_focusesStart() {
    assertScheduleFocus(MissionFormError.START_MISSING, AddMissionScreenTestTags.START_FIELD)
  }

  @Test
  fun submit_withoutEnd_focusesEnd() {
    assertScheduleFocus(MissionFormError.END_MISSING, AddMissionScreenTestTags.END_FIELD)
  }

  @Test
  fun submit_withInvalidEnd_focusesEnd() {
    assertScheduleFocus(MissionFormError.END_NOT_AFTER_START, AddMissionScreenTestTags.END_FIELD)
  }

  @Test
  fun submit_withErrorOffScreen_scrollsToTheField() {
    val title = "Sort the donations"
    val descriptionField = AddMissionScreenTestTags.DESCRIPTION_FIELD
    composeTestRule.setContent {
      var state by remember { mutableStateOf(loaded.copy(title = title)) }
      ShifterTheme {
        Box(Modifier.height(380.dp)) {
          AddMissionContent(
              state,
              AddMissionActions(
                  onSubmit = {
                    state =
                        state.copy(
                            errors =
                                setOf(
                                    MissionFormError.DESCRIPTION_EMPTY,
                                    MissionFormError.START_MISSING,
                                ),
                            rejectedSubmissions = state.rejectedSubmissions + 1,
                        )
                  }
              ),
              snackbarHostState = remember { SnackbarHostState() },
          )
        }
      }
    }

    val submit = node(AddMissionScreenTestTags.SUBMIT_BUTTON).performScrollTo()
    node(descriptionField).assertIsNotDisplayed()
    submit.performClick()

    node(descriptionField)
        .assertIsDisplayed()
        .assertIsFocused()
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "Enter a description"))
    composeTestRule
        .onNodeWithTag(FormErrorTestTags.icon(descriptionField), useUnmergedTree = true)
        .assertIsDisplayed()
    node(AddMissionScreenTestTags.TITLE_FIELD).assertTextContains(title)
  }

  @Test
  fun opening_showsTheEventAndItsPeriod() {
    setContent(loaded)

    node(AddMissionScreenTestTags.EVENT_TITLE).assertTextEquals("Local Food Drive")
    node(AddMissionScreenTestTags.EVENT_PERIOD).assertTextContains("10:00–18:00", substring = true)
    node(AddMissionScreenTestTags.DAY_FIELD).assertTextContains("20 Jun 2027", substring = true)
    node(AddMissionScreenTestTags.SUBMIT_BUTTON).assertIsEnabled()
  }

  @Test
  fun whileTheEventLoads_showsAProgressHidesTheTeamsAndCannotSubmit() {
    setContent(AddMissionUiState())

    node(AddMissionScreenTestTags.LOADING_INDICATOR).assertIsDisplayed()
    // A manager must not see "General" selected before their team replaces it.
    node(AddMissionScreenTestTags.GENERAL_CHIP).assertDoesNotExist()
    node(AddMissionScreenTestTags.SUBMIT_BUTTON).performScrollTo().assertIsNotEnabled()
  }

  @Test
  fun whenTheEventFailsToLoad_retryIsReported() {
    var retried = false
    setContent(
        AddMissionUiState(isLoadingEvent = false, loadFailed = true),
        AddMissionActions(onRetryLoad = { retried = true }),
    )

    node(AddMissionScreenTestTags.LOAD_ERROR).assertIsDisplayed()
    node(AddMissionScreenTestTags.RETRY_BUTTON).performClick()

    assertEquals(true, retried)
  }

  @Test
  fun whenTheUserMayNotAddMissions_saysSoInsteadOfTheForm() {
    setContent(loaded.copy(notAllowed = true, teams = emptyList()))

    node(AddMissionScreenTestTags.NOT_ALLOWED).assertIsDisplayed()
    node(AddMissionScreenTestTags.TITLE_FIELD).assertDoesNotExist()
    node(AddMissionScreenTestTags.SUBMIT_BUTTON).assertDoesNotExist()
  }

  @Test
  fun whenGeneralCannotBeChosen_onlyTheTeamsAreOffered() {
    setContent(loaded.copy(teams = teams.take(1), canChooseGeneral = false, teamId = "logistics"))

    node(AddMissionScreenTestTags.GENERAL_CHIP).assertDoesNotExist()
    node(AddMissionScreenTestTags.teamChip("logistics")).assertIsSelected()
  }

  @Test
  fun nextOnTheTitle_focusesTheDescription() {
    setContent(loaded)

    node(AddMissionScreenTestTags.TITLE_FIELD).performScrollTo().performClick().performImeAction()

    node(AddMissionScreenTestTags.DESCRIPTION_FIELD).assertIsFocused()
  }

  @Test
  fun theDescription_keepsTheNewLineKey() {
    setContent(loaded)

    node(AddMissionScreenTestTags.DESCRIPTION_FIELD)
        .performScrollTo()
        .assert(hasImeAction(ImeAction.Default))
  }

  @Test
  fun theAddress_showsDoneOnTheKeyboard() {
    setContent(loaded)

    node(AddMissionScreenTestTags.ADDRESS_FIELD)
        .performScrollTo()
        .assert(hasImeAction(ImeAction.Done))
  }

  @Test
  fun typingInTheFields_isReported() {
    // The fields show what the state holds, so the state follows the edits as the ViewModel would.
    var title by mutableStateOf("")
    var description by mutableStateOf("")
    composeTestRule.setContent {
      ShifterTheme {
        AddMissionContent(
            loaded.copy(title = title, description = description),
            AddMissionActions(
                onTitleChange = { title = it },
                onDescriptionChange = { description = it },
            ),
            remember { SnackbarHostState() },
        )
      }
    }

    node(AddMissionScreenTestTags.TITLE_FIELD).performTextInput("Sort")
    node(AddMissionScreenTestTags.DESCRIPTION_FIELD).performTextInput("Check dates")

    assertEquals("Sort", title)
    assertEquals("Check dates", description)
  }

  @Test
  fun teamChips_showGeneralAndTheTeams_andReportTheChoice() {
    val choices = mutableListOf<String?>()
    setContent(
        loaded.copy(teamId = "logistics"),
        AddMissionActions(onTeamChange = { choices += it }),
    )

    node(AddMissionScreenTestTags.teamChip("logistics")).assertIsSelected()
    node(AddMissionScreenTestTags.teamChip("bar")).performClick()
    node(AddMissionScreenTestTags.GENERAL_CHIP).performClick()

    assertEquals(listOf("bar", null), choices)
  }

  @Test
  fun stepper_showsTheCount_andCannotGoBelowOne() {
    var increased = 0
    setContent(loaded, AddMissionActions(onIncreaseVolunteers = { increased++ }))

    node(AddMissionScreenTestTags.VOLUNTEERS_COUNT).performScrollTo().assertTextEquals("1")
    node(AddMissionScreenTestTags.DECREASE_VOLUNTEERS).assertIsNotEnabled()
    node(AddMissionScreenTestTags.INCREASE_VOLUNTEERS).performClick()

    assertEquals(1, increased)
  }

  @Test
  fun stepper_canDecreaseAboveOne() {
    var decreased = 0
    setContent(
        loaded.copy(volunteersNeeded = 3),
        AddMissionActions(onDecreaseVolunteers = { decreased++ }),
    )

    node(AddMissionScreenTestTags.VOLUNTEERS_COUNT).performScrollTo().assertTextEquals("3")
    node(AddMissionScreenTestTags.DECREASE_VOLUNTEERS).performClick()

    assertEquals(1, decreased)
  }

  @Test
  fun stepper_cannotGoBelowThePeopleAssigned_andThePickerReportsTaps() {
    val toggled = mutableListOf<String>()
    val people =
        listOf(
            AssigneeOption("ana", "Ana", shifts = null),
            AssigneeOption("ben", "Ben", shifts = null),
        )
    setContent(
        loaded.copy(
            volunteersNeeded = 2,
            assignees =
                AssigneeSelection(
                    slot = null,
                    candidates = people,
                    selectedIds = listOf("ana", "ben"),
                ),
        ),
        AddMissionActions(onToggleAssignee = { toggled += it }),
    )

    node(AddMissionScreenTestTags.DECREASE_VOLUNTEERS).performScrollTo().assertIsNotEnabled()
    node(AssigneePickerTestTags.COUNT).assertTextEquals("Assigned: 2/2")
    node(AssigneePickerTestTags.option("ben")).performScrollTo().performClick()

    assertEquals(listOf("ben"), toggled)
  }

  @Test
  fun someonePickedOutsideTheirShifts_showsTheError() {
    setContent(loaded.copy(errors = setOf(MissionFormError.ASSIGNEE_OUTSIDE_SHIFTS)))

    val message =
        "The shifts of someone you picked don't cover this mission. " +
            "Unpick them or change the time slot."
    errorNode(MissionFormField.ASSIGNEES).performScrollTo().assertTextEquals(message)
    composeTestRule
        .onNodeWithText("Assigned people (optional)")
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, message))
    node(AssigneePickerTestTags.COUNT).assertExists()
  }

  @Test
  fun pickingTimes_reportsThem() {
    val starts = mutableListOf<LocalTime>()
    val ends = mutableListOf<LocalTime>()
    setContent(
        loaded.copy(startTime = LocalTime.of(14, 0)),
        AddMissionActions(onStartTimeChange = { starts += it }, onEndTimeChange = { ends += it }),
    )

    node(AddMissionScreenTestTags.START_FIELD).performScrollTo().assertTextEquals("14:00")
    node(AddMissionScreenTestTags.START_FIELD).performClick()
    node(AddMissionScreenTestTags.PICKER_CONFIRM).performClick()
    // The end picker opens on the start time.
    node(AddMissionScreenTestTags.END_FIELD).performClick()
    node(AddMissionScreenTestTags.PICKER_CONFIRM).performClick()

    assertEquals(listOf(LocalTime.of(14, 0)), starts)
    assertEquals(listOf(LocalTime.of(14, 0)), ends)
  }

  @Test
  fun pickingADay_reportsIt() {
    val days = mutableListOf<LocalDate>()
    setContent(loaded, AddMissionActions(onDayChange = { days += it }))

    node(AddMissionScreenTestTags.DAY_FIELD).performScrollTo().performClick()
    node(AddMissionScreenTestTags.PICKER_CONFIRM).performClick()

    assertEquals(listOf(eventDay), days)
  }

  @Test
  fun errors_areShownUnderTheirFields() {
    setContent(
        loaded.copy(
            errors =
                setOf(
                    MissionFormError.TITLE_EMPTY,
                    MissionFormError.DESCRIPTION_EMPTY,
                    MissionFormError.OUTSIDE_EVENT,
                )
        )
    )

    errorNode(MissionFormField.TITLE).assertIsDisplayed()
    errorNode(MissionFormField.DESCRIPTION).assertIsDisplayed()
    errorNode(MissionFormField.SCHEDULE)
        .performScrollTo()
        .assertTextEquals("The mission must take place during the event")
  }

  @Test
  fun aSlotTheClocksSkip_isExplainedOnTheTimes() {
    setContent(loaded.copy(errors = setOf(MissionFormError.SKIPPED_BY_CLOCK_CHANGE)))

    errorNode(MissionFormField.SCHEDULE)
        .performScrollTo()
        .assertTextEquals(
            "The clocks go forward then, so this start time does not exist. Change the times."
        )
  }

  @Test
  fun tooLongTexts_areReportedWithTheLimit() {
    setContent(
        loaded.copy(
            errors = setOf(MissionFormError.TITLE_TOO_LONG, MissionFormError.DESCRIPTION_TOO_LONG)
        )
    )

    errorNode(MissionFormField.TITLE).assertTextEquals("Use at most 80 characters")
    errorNode(MissionFormField.DESCRIPTION).assertTextEquals("Use at most 2000 characters")
  }

  @Test
  fun anEndBeforeTheStart_isShownAsTheNextDay() {
    setContent(loaded.copy(startTime = LocalTime.of(22, 0), endTime = LocalTime.of(2, 0)))

    composeTestRule.onNodeWithText("Ends the next day.").performScrollTo().assertIsDisplayed()
  }

  @Test
  fun whileSaving_showsAProgressAndDisablesTheButtons() {
    setContent(loaded.copy(isSaving = true))

    node(AddMissionScreenTestTags.SAVING_INDICATOR).assertExists()
    node(AddMissionScreenTestTags.SUBMIT_BUTTON).performScrollTo().assertIsNotEnabled()
    node(AddMissionScreenTestTags.CANCEL_BUTTON).assertIsNotEnabled()
  }

  @Test
  fun aFailedSave_isShownInASnackbar() {
    setContent(loaded.copy(saveFailure = ActionFailure(Unit)))

    composeTestRule.onNodeWithText("Could not add the mission").assertIsDisplayed()
  }

  @Test
  fun typingTheAddress_isReportedAndNoCoordinateIsAsked() {
    var address by mutableStateOf("")
    composeTestRule.setContent {
      ShifterTheme {
        AddMissionContent(
            loaded.copy(address = address),
            AddMissionActions(onAddressChange = { address = it }),
            remember { SnackbarHostState() },
        )
      }
    }

    node(AddMissionScreenTestTags.ADDRESS_FIELD).performScrollTo().performTextInput("Grand Place")

    assertEquals("Grand Place", address)
    // The place is chosen on the map, never typed as numbers (#747).
    composeTestRule.onAllNodesWithText("Latitude").assertCountEquals(0)
    composeTestRule.onAllNodesWithText("Longitude").assertCountEquals(0)
  }

  @Test
  fun aPlace_isShownUnderTheMissionsPin() {
    setContent(loaded.copy(address = "Grand Place, Lille", position = LILLE))

    node(AddMissionScreenTestTags.LOCATION_MAP).performScrollTo().assertIsDisplayed()
    node(CenterPinPickerTestTags.PIN).assertTextEquals("Mission location")
  }

  @Test
  fun theAddressError_isShownUnderItsField() {
    setContent(loaded.copy(errors = setOf(MissionFormError.ADDRESS_MISSING)))

    errorNode(MissionFormField.ADDRESS).performScrollTo().assertTextEquals("Enter the address")
  }

  @Test
  fun opening_explainsWhenTheAddressIsRequired() {
    setContent(loaded)

    node(AddMissionScreenTestTags.ADDRESS_RULE)
        .performScrollTo()
        .assertTextEquals(
            "Required once the place is chosen on the map. Leave it empty for a mission with no " +
                "place."
        )
  }

  @Test
  fun addressMissing_keepsTheRuleUnderTheError() {
    // The error says what is missing and the rule says why: both must stay visible.
    setContent(loaded.copy(position = LILLE, errors = setOf(MissionFormError.ADDRESS_MISSING)))

    errorNode(MissionFormField.ADDRESS).performScrollTo().assertIsDisplayed()
    node(AddMissionScreenTestTags.ADDRESS_RULE).performScrollTo().assertIsDisplayed()
  }

  @Test
  fun theMap_withoutAPoint_saysWhatToDo() {
    setContent(loaded)

    node(AddMissionScreenTestTags.LOCATION_MAP).performScrollTo()
    // Its words depend on whether the real map loaded, which it may not do on the test device.
    node(CenterPinPickerTestTags.HINT).assertIsDisplayed()
  }

  @Test
  fun theMap_beforeTheEventIsKnown_isNotShown() {
    // The map would open far from the event, whose place is not known: neither while it loads nor
    // after it failed to.
    var state by mutableStateOf(AddMissionUiState())
    composeTestRule.setContent {
      ShifterTheme {
        AddMissionContent(state, AddMissionActions(), remember { SnackbarHostState() })
      }
    }

    node(AddMissionScreenTestTags.LOCATION_MAP).assertDoesNotExist()

    state = AddMissionUiState(isLoadingEvent = false, loadFailed = true)
    node(AddMissionScreenTestTags.LOCATION_MAP).assertDoesNotExist()
  }

  @Test
  fun dragOnTheMap_doesNotScrollThePage() {
    setContent(loaded)
    node(AddMissionScreenTestTags.LOCATION_MAP).performScrollTo()
    val before = node(AddMissionScreenTestTags.ADDRESS_FIELD).getUnclippedBoundsInRoot().top

    // Down first, so the form holds its scroll before the finger moves, as on a phone.
    node(AddMissionScreenTestTags.LOCATION_MAP).performTouchInput { down(center) }
    node(AddMissionScreenTestTags.LOCATION_MAP).performTouchInput {
      moveBy(Offset(0f, -height / 3f))
      up()
    }

    // The drag was the map's: the page around it stayed put.
    assertEquals(
        before,
        node(AddMissionScreenTestTags.ADDRESS_FIELD).getUnclippedBoundsInRoot().top,
    )
  }

  @Test
  fun clearLocation_isOfferedOnlyWithAPoint() {
    var hasPoint by mutableStateOf(true)
    var cleared = false
    composeTestRule.setContent {
      ShifterTheme {
        AddMissionContent(
            loaded.copy(address = "Grand Place", position = LILLE.takeIf { hasPoint }),
            AddMissionActions(onClearLocation = { cleared = true }),
            remember { SnackbarHostState() },
        )
      }
    }

    node(AddMissionScreenTestTags.CLEAR_LOCATION_BUTTON).performScrollTo().performClick()
    assertEquals(true, cleared)

    // The address alone has no point to remove, and is emptied in its field instead.
    hasPoint = false
    node(AddMissionScreenTestTags.CLEAR_LOCATION_BUTTON).assertDoesNotExist()
  }

  @Test
  fun aConflict_namesTheMissionInTheWay() {
    setContent(
        loaded.copy(
            conflict =
                MissionConflict(
                    title = "Unload the trucks",
                    start = LocalDateTime.of(eventDay, LocalTime.of(15, 0)),
                    end = LocalDateTime.of(eventDay, LocalTime.of(16, 0)),
                )
        )
    )

    node(AddMissionScreenTestTags.CONFLICT_ERROR)
        .performScrollTo()
        .assertTextContains("\"Unload the trucks\"", substring = true)
        .assertTextContains("15:00 – 16:00", substring = true)
  }

  @Test
  fun submitBackAndCancel_areReported() {
    var submitted = 0
    var left = 0
    setContent(loaded, AddMissionActions(onSubmit = { submitted++ }, onBack = { left++ }))

    node(NavigationTestTags.GO_BACK_BUTTON).performClick()
    node(AddMissionScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()
    node(AddMissionScreenTestTags.CANCEL_BUTTON).performScrollTo().performClick()

    assertEquals(1, submitted)
    assertEquals(2, left)
  }

  @Test
  fun fillingTheFormWithTheViewModel_addsTheMissionAndReportsIt() {
    val zone = ZoneId.of("Europe/Zurich")
    val now = Instant.parse("2027-06-01T10:00:00Z")
    val event =
        Event(
            id = "event-1",
            organizerId = "organizer-1",
            title = "Local Food Drive",
            description = "Collect food",
            type = EventType.FOOD,
            startAt = eventDay.atTime(10, 0).atZone(zone).toInstant(),
            endAt = eventDay.atTime(18, 0).atZone(zone).toInstant(),
            location = EventLocation(address = "Grand Place, Lille"),
            createdAt = now,
        )
    val missions = RecordingMissionRepository()
    val viewModel =
        AddMissionViewModel(
            eventId = "event-1",
            missionRepository = missions,
            eventRepository = SingleEventRepository(event),
            teamRepository = EventTeams(teams.map { team(it, event.id) }),
            assigneeCandidates = { _, teamId ->
              if (teamId == "logistics") listOf(AssigneeOption("ana", "Ana", shifts = null))
              else emptyList()
            },
            currentUserId = { event.organizerId },
            clock = Clock.fixed(now, zone),
        )
    var saved by mutableStateOf<Mission?>(null)
    composeTestRule.setContent {
      ShifterTheme {
        AddMissionScreen(viewModel, onMissionSaved = { saved = it.value }, onBack = {})
      }
    }

    node(AddMissionScreenTestTags.TITLE_FIELD).performTextInput("Sort the donations")
    node(AddMissionScreenTestTags.DESCRIPTION_FIELD).performTextInput("Check the dates")
    node(AddMissionScreenTestTags.teamChip("logistics")).performScrollTo().performClick()
    node(AssigneePickerTestTags.option("ana")).performScrollTo().performClick()
    // The start picker opens on the event start, 10:00, and the end one on the chosen start.
    node(AddMissionScreenTestTags.START_FIELD).performScrollTo().performClick()
    node(AddMissionScreenTestTags.PICKER_CONFIRM).performClick()
    node(AddMissionScreenTestTags.END_FIELD).performClick()
    node(AddMissionScreenTestTags.PICKER_CONFIRM).performClick()
    node(AddMissionScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

    // 10:00–10:00 does not end after it starts, so nothing is saved yet.
    errorNode(MissionFormField.SCHEDULE).performScrollTo()
    composeTestRule.onNodeWithText("The mission must not end when it starts").assertIsDisplayed()
    assertNull(saved)

    viewModel.onEndTimeChange(LocalTime.of(11, 30))
    node(AddMissionScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) { saved != null }

    val mission = saved!!
    assertEquals("Sort the donations", mission.title)
    assertEquals("logistics", mission.teamId)
    assertEquals(listOf("ana"), mission.assigneeIds)
    assertEquals(eventDay.atTime(11, 30).atZone(zone).toInstant(), mission.endAt)
    assertEquals(listOf(mission), missions.created)
  }

  /**
   * A ViewModel of the form for the Local Food Drive, from 10:00 to 18:00 on [eventDay], without
   * teams, as its organizer opens it on 1 June 2027.
   */
  private fun foodDriveViewModel(): AddMissionViewModel {
    val zone = ZoneId.of("Europe/Zurich")
    val now = Instant.parse("2027-06-01T10:00:00Z")
    val event =
        Event(
            id = "event-1",
            organizerId = "organizer-1",
            title = "Local Food Drive",
            description = "Collect food",
            type = EventType.FOOD,
            startAt = eventDay.atTime(10, 0).atZone(zone).toInstant(),
            endAt = eventDay.atTime(18, 0).atZone(zone).toInstant(),
            location = EventLocation(address = "Grand Place, Lille"),
            createdAt = now,
        )
    return AddMissionViewModel(
        eventId = "event-1",
        missionRepository = RecordingMissionRepository(),
        eventRepository = SingleEventRepository(event),
        teamRepository = EventTeams(emptyList()),
        assigneeCandidates = { _, _ -> emptyList() },
        currentUserId = { event.organizerId },
        clock = Clock.fixed(now, zone),
    )
  }

  @Test
  fun pickingAnEndEqualToTheStart_showsTheErrorBeforeSubmit() {
    val viewModel = foodDriveViewModel()
    composeTestRule.setContent {
      ShifterTheme { AddMissionScreen(viewModel, onMissionSaved = {}, onBack = {}) }
    }

    // The start picker opens on the event start, 10:00, and the end one on the chosen start.
    node(AddMissionScreenTestTags.START_FIELD).performScrollTo().performClick()
    node(AddMissionScreenTestTags.PICKER_CONFIRM).performClick()
    node(AddMissionScreenTestTags.END_FIELD).performClick()
    node(AddMissionScreenTestTags.PICKER_CONFIRM).performClick()

    node(AddMissionScreenTestTags.error(MissionFormField.SCHEDULE)).performScrollTo()
    composeTestRule.onNodeWithText("The mission must not end when it starts").assertIsDisplayed()
    // The empty title waits for the submit.
    node(AddMissionScreenTestTags.error(MissionFormField.TITLE)).assertDoesNotExist()

    viewModel.onEndTimeChange(LocalTime.of(11, 30))

    node(AddMissionScreenTestTags.error(MissionFormField.SCHEDULE)).assertDoesNotExist()
  }

  @Test
  fun addedMission_isNotReportedAgainAfterRecreation() {
    val viewModel = foodDriveViewModel()
    var reports = 0
    val restorationTester = StateRestorationTester(composeTestRule)
    restorationTester.setContent {
      ShifterTheme { AddMissionScreen(viewModel, onMissionSaved = { reports++ }, onBack = {}) }
    }

    viewModel.onTitleChange("Sort the donations")
    viewModel.onDescriptionChange("Check the dates")
    viewModel.onStartTimeChange(LocalTime.of(11, 0))
    viewModel.onEndTimeChange(LocalTime.of(12, 0))
    node(AddMissionScreenTestTags.SUBMIT_BUTTON).performScrollTo().performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) { reports > 0 }
    // Leaves and re-enters the composition with the same ViewModel, like a rotation does.
    restorationTester.emulateSavedInstanceStateRestore()
    composeTestRule.waitForIdle()

    assertEquals(1, reports)
  }

  private companion object {
    val LILLE = GeoPosition(50.6366, 3.0635)
  }
}

private class RecordingMissionRepository : MissionRepository {
  val created = mutableListOf<Mission>()

  override suspend fun createMission(mission: Mission): Saved<Mission> =
      Saved(
          mission.copy(id = mission.id.ifBlank { "mission-${created.size + 1}" }).also {
            created += it
          }
      )

  override suspend fun assignedMissionEvents(userId: String): Set<String> = emptySet()

  override suspend fun leaveAssignedMissions(userId: String) = Unit

  override suspend fun getMission(eventId: String, missionId: String): Mission? =
      created.firstOrNull {
        it.id == missionId
      }

  override suspend fun getMissionsByEvent(eventId: String): List<Mission> = created.toList()

  override suspend fun getMissionsByTeams(eventId: String, teamIds: Set<String>): List<Mission> =
      created.filter {
        it.teamId != null && it.teamId in teamIds
      }

  override suspend fun getMissionsAssignedTo(userId: String): List<Mission> = created.filter {
    userId in it.assigneeIds
  }

  override fun observeMissionsAssignedTo(userId: String): Flow<AssignedMissions> =
      throw UnsupportedOperationException()

  override fun observeMissionsByEvent(eventId: String): Flow<Synced<List<Mission>>> =
      throw UnsupportedOperationException()

  override suspend fun updateAssignees(
      eventId: String,
      missionId: String,
      assigneeIds: List<String>,
  ) = throw UnsupportedOperationException()

  override suspend fun addAssignees(eventId: String, additions: Map<String, List<String>>) =
      throw UnsupportedOperationException()

  override suspend fun updateMission(mission: Mission) = throw UnsupportedOperationException()

  override suspend fun markCompleted(eventId: String, missionId: String) =
      throw UnsupportedOperationException()
}

private class SingleEventRepository(private val event: Event) : EventRepository {
  override suspend fun createEvent(event: Event, teams: List<Team>): Event =
      throw UnsupportedOperationException()

  override suspend fun getEvent(eventId: String): Event? = event.takeIf { it.id == eventId }

  override suspend fun getEventByJoinCode(joinCode: String): Event? = null

  override suspend fun getEventsByOrganizer(organizerId: String): List<Event> = emptyList()

  override suspend fun deleteEvent(eventId: String) = throw UnsupportedOperationException()

  override suspend fun getDeletedEvents(userId: String) = throw UnsupportedOperationException()

  override suspend fun removeDeletedEvent(userId: String, eventId: String) =
      throw UnsupportedOperationException()

  override suspend fun removeAllDeletedEvents(userId: String) =
      throw UnsupportedOperationException()
}

/** A [TeamOption] as the [Team] of [eventId] it stands for. */
private fun team(option: TeamOption, eventId: String) =
    Team(
        id = option.id,
        eventId = eventId,
        name = option.name,
        description = "",
        icon = "",
        createdAt = Instant.EPOCH,
    )

/** The teams of one event; the screen only reads them, and writes are not expected. */
private class EventTeams(private val teams: List<Team>) : TeamRepository {
  override suspend fun createTeam(team: Team): Saved<Team> = throw UnsupportedOperationException()

  override suspend fun getTeam(eventId: String, teamId: String): Team? = teams.firstOrNull {
    it.eventId == eventId && it.id == teamId
  }

  override suspend fun getTeamsByEvent(eventId: String): List<Team> = teams.filter {
    it.eventId == eventId
  }

  override fun observeTeamsByEvent(eventId: String): Flow<Synced<List<Team>>> =
      flowOf(Synced(teams.filter { it.eventId == eventId }))

  override suspend fun getTeamsOfMember(eventId: String, userId: String): List<Team> =
      teams.filter {
        it.eventId == eventId && userId in it.memberIds
      }

  override suspend fun getTeamsManagedBy(eventId: String, userId: String): List<Team> =
      teams.filter {
        it.eventId == eventId && it.managerId == userId
      }

  override suspend fun setManager(eventId: String, teamId: String, managerId: String?) =
      throw UnsupportedOperationException()

  override suspend fun updateTeam(
      eventId: String,
      teamId: String,
      name: String?,
      description: String?,
      icon: String?,
      updated: Team?,
  ) = throw UnsupportedOperationException()

  override suspend fun addMember(eventId: String, teamId: String, userId: String) =
      throw UnsupportedOperationException()

  override suspend fun removeMember(eventId: String, teamId: String, userId: String) =
      throw UnsupportedOperationException()

  override suspend fun deleteTeam(eventId: String, teamId: String) =
      throw UnsupportedOperationException()

  override suspend fun ensurePublicCards(eventId: String) = throw UnsupportedOperationException()

  override suspend fun getTeamChoices(eventId: String): List<TeamChoice> =
      throw UnsupportedOperationException()
}
