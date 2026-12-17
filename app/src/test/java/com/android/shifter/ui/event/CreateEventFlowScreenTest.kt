// Co-authored-by: Codex <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Codex (GPT-6) <noreply@openai.com>
package com.swent.shifter.ui.event

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.event.CoverPhotoCompressor
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.FakeEventCoverRepository
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.shift.FakeShiftRepository
import com.swent.shifter.model.shift.Shift
import com.swent.shifter.model.shift.ShiftRepository
import com.swent.shifter.model.shift.ShiftSlot
import com.swent.shifter.model.shift.slotOf
import com.swent.shifter.model.team.Team
import com.swent.shifter.ui.components.FailureSnackbarChecks
import com.swent.shifter.ui.components.JoinCodeCardTestTags
import com.swent.shifter.ui.components.PhotoPicker
import com.swent.shifter.ui.components.StepFlowSheetTestTags
import com.swent.shifter.ui.components.shifts.ShiftGridTestTags
import com.swent.shifter.ui.team.CreateTeamFormTestTags
import com.swent.shifter.ui.team.TeamCardTestTags
import com.swent.shifter.ui.team.TeamIcon
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The event creation in steps, over its real ViewModels and a stand-in for the map. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w393dp-h852dp-xxhdpi")
class CreateEventFlowScreenTest {

  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  /** 1 June 2027, 12:00 in Zurich. */
  private val clock = Clock.fixed(Instant.parse("2027-06-01T10:00:00Z"), ZoneId.of("Europe/Zurich"))

  private val repository = FakeEventRepository()
  private val shiftRepository = FakeShiftRepository()
  private val savedState = SavedStateHandle()
  private val coverPhotos =
      object : CoverPhotoCompressor {
        override suspend fun compress(photoUri: String) = byteArrayOf(1)

        override fun keep(photoUri: String) = Unit

        override fun release(photoUri: String) = Unit
      }
  private val form =
      CreateEventViewModel(
          repository,
          FakeEventCoverRepository(),
          coverPhotos,
          { "organizer-1" },
          clock,
          savedState,
      )
  /** When set, every slot waits for it before it opens, for a test to act while they open. */
  private var opening: CompletableDeferred<Unit>? = null
  private val heldShifts =
      object : ShiftRepository by shiftRepository {
        override suspend fun openSlot(eventId: String, slot: ShiftSlot): Shift {
          opening?.await()
          return shiftRepository.openSlot(eventId, slot)
        }
      }
  private val flow = CreateEventFlowViewModel(form, heldShifts, savedState, clock = clock)
  private val snackbar by lazy {
    FailureSnackbarChecks(compose, SAVE_FAILED) { form.uiState.value.saveFailure }
  }
  private var copiedEntry: ClipEntry? = null
  private val clipboard =
      object : Clipboard {
        override suspend fun getClipEntry() = copiedEntry

        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
          copiedEntry = clipEntry
        }

        override val nativeClipboard: NativeClipboard
          get() = error("Only Compose clipboard operations are used")
      }
  private var closes = 0

  private fun show() {
    compose.setContent {
      ShifterTheme {
        CompositionLocalProvider(LocalClipboard provides clipboard) {
          CreateEventFlowScreen(
              flow = flow,
              form = form,
              onClose = { closes++ },
              photoPicker = { onPicked -> PhotoPicker { onPicked("content://photo/1") } },
              placePicker = { _, onPick, modifier ->
                Box(modifier) {
                  Button(onClick = { onPick(OUCHY) }, Modifier.testTag(MAP)) { Text("Map") }
                }
              },
          )
        }
      }
    }
  }

  private fun node(tag: String) = compose.onNodeWithTag(tag)

  private fun next() {
    node(CreateEventFlowTestTags.NEXT_BUTTON).performClick()
    compose.waitForIdle()
  }

  private fun fillDetails() {
    node(CreateEventScreenTestTags.TITLE_FIELD).performTextInput("Paléo Festival")
    node(CreateEventScreenTestTags.typeChip(EventType.MUSIC)).performScrollTo().performClick()
    node(CreateEventScreenTestTags.DESCRIPTION_FIELD).performScrollTo().performTextInput("Music")
  }

  /** Fills the steps up to the dates, through the form as the pickers would, and opens Teams. */
  private fun reachTeams() {
    fillDetails()
    next()
    node(CreateEventScreenTestTags.ADDRESS_FIELD).performTextInput("Nyon")
    next()
    compose.runOnIdle {
      form.onStartDateChange(LocalDate.of(2027, 7, 21))
      form.onStartTimeChange(LocalTime.of(14, 0))
      form.onEndDateChange(LocalDate.of(2027, 7, 26))
      form.onEndTimeChange(LocalTime.of(23, 30))
    }
    next()
  }

  /** Fills the team form open with a team called [name]. */
  private fun fillTeam(name: String) {
    node(CreateTeamFormTestTags.NAME_FIELD).performScrollTo().performTextInput(name)
    node(CreateTeamFormTestTags.ICON_SELECTOR).performScrollTo().performClick()
    node(CreateTeamFormTestTags.iconOption(TeamIcon.TRUCK)).performClick()
    node(CreateTeamFormTestTags.DESCRIPTION_FIELD).performScrollTo().performTextInput("Set up")
  }

  /** The draft's only team. */
  private fun team(): Team = flow.teams.value.teams.single()

  /** Fills the steps up to Teams, with a team called Logistics, and opens Shifts. */
  private fun reachShifts() {
    reachTeams()
    fillTeam("Logistics")
    next()
  }

  /** Taps the cell of the slot of [day] at [hour] in the grid of Shift selection. */
  private fun tapSlot(day: LocalDate, hour: Int) {
    node(ShiftGridTestTags.slot(day, hour)).performScrollTo().performClick()
    compose.waitForIdle()
  }

  /** Fills every step, opening the slots of 16:00 and 18:00 on the first day, and opens Review. */
  private fun reachReview() {
    reachShifts()
    tapSlot(FIRST_DAY, 16)
    tapSlot(FIRST_DAY, 18)
    next()
  }

  @Test
  fun opening_showsTheDetailsWithoutBack() {
    show()

    compose.onNodeWithContentDescription("Event details, step 1 of 7").assertExists()
    node(CreateEventScreenTestTags.TITLE_FIELD).assertIsDisplayed()
    node(CreateEventScreenTestTags.COVER).assertExists()
    node(CreateEventFlowTestTags.BACK_BUTTON).assertDoesNotExist()
  }

  @Test
  fun next_withEmptyTitle_staysAndShowsTheErrorUnderTheField() {
    show()

    next()

    compose.onNodeWithContentDescription("Event details, step 1 of 7").assertExists()
    // The error is merged into its field, so it is only found in the unmerged tree.
    compose
        .onNodeWithTag(
            CreateEventScreenTestTags.error(EventFormField.TITLE),
            useUnmergedTree = true,
        )
        .assertTextContains("Enter a title")
    node(CreateEventScreenTestTags.ADDRESS_FIELD).assertDoesNotExist()
  }

  @Test
  fun next_withValidDetails_opensTheLocation() {
    show()
    fillDetails()

    next()

    compose.onNodeWithContentDescription("Location selection, step 2 of 7").assertExists()
    node(CreateEventScreenTestTags.ADDRESS_FIELD).assertIsDisplayed()
    node(CreateEventScreenTestTags.LOCATION_MAP).assertExists()
  }

  @Test
  fun back_keepsWhatWasEntered() {
    show()
    fillDetails()
    next()

    node(CreateEventFlowTestTags.BACK_BUTTON).performClick()

    node(CreateEventScreenTestTags.TITLE_FIELD).assertTextContains("Paléo Festival")
    node(CreateEventFlowTestTags.BACK_BUTTON).assertDoesNotExist()
  }

  @Test
  fun systemBack_goesToPreviousStepThenAsksBeforeLeaving() {
    show()
    fillDetails()
    next()

    pressBack()
    compose.onNodeWithContentDescription("Event details, step 1 of 7").assertExists()
    node(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertDoesNotExist()
    assertEquals(0, closes)

    pressBack()
    node(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertIsDisplayed()
    assertEquals(0, closes)
    node(StepFlowSheetTestTags.CONFIRM_CLOSE).performClick()
    compose.waitForIdle()
    assertEquals(1, closes)
    assertTrue(repository.events.isEmpty())
  }

  @Test
  fun closeButton_onALaterStep_asksAndKeepEditingPreservesBothSteps() {
    show()
    fillDetails()
    next()
    node(CreateEventScreenTestTags.ADDRESS_FIELD).performTextInput("Nyon")

    node(StepFlowSheetTestTags.CLOSE).performClick()
    node(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertIsDisplayed()
    compose.onNodeWithText("Leave the event creation?").assertIsDisplayed()
    node(StepFlowSheetTestTags.KEEP_EDITING).performClick()

    node(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertDoesNotExist()
    node(CreateEventScreenTestTags.ADDRESS_FIELD).assertTextContains("Nyon")
    pressBack()
    node(CreateEventScreenTestTags.TITLE_FIELD).assertTextContains("Paléo Festival")
    assertEquals(0, closes)
  }

  private fun pressBack() {
    compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
    compose.waitForIdle()
  }

  @Test
  fun systemBack_onTheFirstStepOnceTheEventExists_staysInTheFlow() {
    val held = CompletableDeferred<Unit>()
    opening = held
    show()
    reachReview()
    repeat(CreateEventStep.REVIEW.ordinal) {
      compose.activity.onBackPressedDispatcher.onBackPressed()
      compose.waitForIdle()
    }
    // The Retry of a failed save, tapped on the first step.
    compose.runOnIdle { flow.retry() }
    compose.waitUntil { flow.shifts.value.isOpening }

    compose.activity.onBackPressedDispatcher.onBackPressed()
    compose.waitForIdle()

    assertEquals(0, closes)
    compose.onNodeWithContentDescription("Event details, step 1 of 7").assertExists()
    held.complete(Unit)
    compose.waitUntil { flow.shifts.value.readyEvent != null }
    node(CreateEventFlowTestTags.DONE_BUTTON).assertIsDisplayed()
    assertEquals(0, closes)
  }

  @Test
  fun pickingThePlace_offersToRemoveItAndIsShownOnTheReview() {
    show()
    fillDetails()
    next()
    node(MAP).performClick()

    node(CreateEventScreenTestTags.CLEAR_LOCATION_BUTTON).assertExists()
    assertEquals(OUCHY, form.uiState.value.position)
    node(CreateEventScreenTestTags.ADDRESS_FIELD).performTextInput("Ouchy")
    next()
    compose.runOnIdle {
      form.onStartDateChange(LocalDate.of(2027, 7, 21))
      form.onStartTimeChange(LocalTime.of(14, 0))
      form.onEndDateChange(LocalDate.of(2027, 7, 26))
      form.onEndTimeChange(LocalTime.of(23, 30))
    }
    next()
    fillTeam("Logistics")
    next()
    tapSlot(FIRST_DAY, 16)
    next()
    node(CreateEventFlowTestTags.reviewPart(CreateEventStep.LOCATION))
        .assertTextContains("Placed on the map")
  }

  @Test
  fun review_listsEveryPartAndNothingIsWrittenBeforeCreate() {
    show()

    reachReview()

    compose.onNodeWithContentDescription("Review, step 6 of 7").assertExists()
    node(CreateEventFlowTestTags.reviewPart(CreateEventStep.DETAILS))
        .assertTextContains("Paléo Festival", substring = true)
    node(CreateEventFlowTestTags.reviewPart(CreateEventStep.LOCATION))
        .assertTextContains("Nyon", substring = true)
    node(CreateEventFlowTestTags.reviewPart(CreateEventStep.DATES))
        .assertTextContains("Wed 21 Jul 2027 14:00 → Mon 26 Jul 2027 23:30", substring = true)
    node(CreateEventFlowTestTags.reviewPart(CreateEventStep.TEAMS))
        .assertTextContains("Logistics", substring = true)
    node(CreateEventFlowTestTags.reviewPart(CreateEventStep.SHIFTS))
        .performScrollTo()
        .assertTextContains("2 slots open · 4 h", substring = true)
        .assertTextContains("Over 1 day", substring = true)
    node(CreateEventFlowTestTags.REVIEW_COVER).assertExists()
    assertEquals(0, repository.createCalls)
    assertTrue(shiftRepository.shifts.isEmpty())
  }

  @Test
  fun teams_openOnTheFormAndNextWithoutATeamReviewsNone() {
    show()
    reachTeams()
    compose.onNodeWithContentDescription("Team creation, step 4 of 7").assertExists()
    node(CreateEventFlowTestTags.TEAM_FORM).assertExists()

    next()
    compose.onNodeWithContentDescription("Shift selection, step 5 of 7").assertExists()
    tapSlot(FIRST_DAY, 16)
    next()

    compose.onNodeWithContentDescription("Review, step 6 of 7").assertExists()
    node(CreateEventFlowTestTags.reviewPart(CreateEventStep.TEAMS))
        .assertTextContains("No team yet", substring = true)
  }

  @Test
  fun teamSaved_showsItsCardAndTheAddButton() {
    show()
    reachTeams()
    fillTeam("Logistics")

    node(CreateEventFlowTestTags.SAVE_TEAM_BUTTON).performScrollTo().performClick()

    node(CreateEventFlowTestTags.team(team().id)).assertExists()
    compose.onNodeWithText("Logistics").assertIsDisplayed()
    node(CreateEventFlowTestTags.TEAM_FORM).assertDoesNotExist()
    node(CreateEventFlowTestTags.ADD_TEAM_BUTTON).performScrollTo().performClick()
    node(CreateEventFlowTestTags.TEAM_FORM).assertExists()
    assertEquals(0, repository.createCalls)
  }

  @Test
  fun teamMenu_editsTheTeamInItsPlace() {
    show()
    reachTeams()
    fillTeam("Logistics")
    node(CreateEventFlowTestTags.SAVE_TEAM_BUTTON).performScrollTo().performClick()
    val id = team().id

    node(TeamCardTestTags.menuButton(id)).performClick()
    node(TeamCardTestTags.editButton(id)).performClick()
    node(CreateTeamFormTestTags.NAME_FIELD).performTextReplacement("Bar")
    node(CreateEventFlowTestTags.SAVE_TEAM_BUTTON).performScrollTo().performClick()

    assertEquals("Bar", team().name)
    node(CreateEventFlowTestTags.team(id)).assertExists()
  }

  @Test
  fun teamMenu_deletesTheTeamAndCancelDropsTheForm() {
    show()
    reachTeams()
    fillTeam("Logistics")
    node(CreateEventFlowTestTags.SAVE_TEAM_BUTTON).performScrollTo().performClick()
    val id = team().id
    node(CreateEventFlowTestTags.ADD_TEAM_BUTTON).performScrollTo().performClick()
    node(CreateEventFlowTestTags.CANCEL_TEAM_BUTTON).performScrollTo().performClick()
    node(CreateEventFlowTestTags.TEAM_FORM).assertDoesNotExist()

    node(TeamCardTestTags.menuButton(id)).performClick()
    node(TeamCardTestTags.deleteButton(id)).performClick()

    node(CreateEventFlowTestTags.team(id)).assertDoesNotExist()
    assertTrue(flow.teams.value.teams.isEmpty())
  }

  @Test
  fun reviewEdit_opensTheTeams() {
    show()
    reachReview()

    node(CreateEventFlowTestTags.reviewEdit(CreateEventStep.TEAMS)).performScrollTo().performClick()

    compose.onNodeWithContentDescription("Team creation, step 4 of 7").assertExists()
    node(CreateEventFlowTestTags.team(team().id)).assertExists()
  }

  @Test
  fun reviewEdit_namesThePartItOpens() {
    showContent(CreateEventStep.REVIEW, CreateEventUiState())

    node(CreateEventFlowTestTags.reviewEdit(CreateEventStep.DATES))
        .assertContentDescriptionEquals("Edit Dates")
  }

  @Test
  fun reviewEdit_opensTheStepItNames() {
    show()
    reachReview()

    node(CreateEventFlowTestTags.reviewEdit(CreateEventStep.LOCATION))
        .performScrollTo()
        .performClick()

    compose.onNodeWithContentDescription("Location selection, step 2 of 7").assertExists()
    node(CreateEventScreenTestTags.ADDRESS_FIELD).assertTextContains("Nyon")
  }

  /** Fills every step and taps Create, then waits for the event and its team to be written. */
  private fun createSuccessfully() {
    show()
    reachReview()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performClick()
    compose.waitUntil { flow.shifts.value.readyEvent != null }
  }

  @Test
  fun create_showsTheSavedEventAndCopyConfirmsIt() {
    createSuccessfully()

    val event = repository.events.single()
    assertEquals("Paléo Festival", event.title)
    compose.onNodeWithContentDescription("Event created, step 7 of 7").assertExists()
    node(CreateEventFlowTestTags.CREATED_COVER).assertTextContains(event.title)
    node(CreateEventFlowTestTags.BACK_BUTTON).assertDoesNotExist()
    node(JoinCodeCardTestTags.CODE).assertTextEquals(event.joinCode)
    compose
        .onNodeWithText("Share this code with volunteers so they can join your event.")
        .performScrollTo()
        .assertIsDisplayed()
    node(JoinCodeCardTestTags.COPY_BUTTON).performScrollTo().performClick()
    compose.onNodeWithText("Code copied").assertIsDisplayed()
    assertEquals(event.joinCode, copiedEntry?.clipData?.getItemAt(0)?.text?.toString())
    assertEquals(0, closes)
  }

  @Test
  fun done_afterSaving_closesTheSheetOnce() {
    createSuccessfully()

    node(CreateEventFlowTestTags.DONE_BUTTON).performClick()
    compose.waitForIdle()

    assertEquals(1, closes)
    assertEquals(1, repository.events.size)
  }

  @Test
  fun systemBack_afterSaving_closesTheSheet() {
    createSuccessfully()

    compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
    compose.waitForIdle()

    assertEquals(1, closes)
  }

  @Test
  fun pullDown_afterSaving_closesTheSheet() {
    createSuccessfully()

    val distance = with(compose.density) { 210.dp.toPx() }
    node(StepFlowSheetTestTags.HEADER).performTouchInput {
      swipe(center, center + Offset(0f, distance), durationMillis = 1_000)
    }
    compose.waitForIdle()

    assertEquals(1, closes)
  }

  @Test
  fun create_writesTheEventWithItsTeam() {
    createSuccessfully()

    val event = repository.events.single()
    val written = checkNotNull(repository.teams[event.id]).single()
    assertEquals("Logistics" to event.id, written.name to written.eventId)
    assertEquals(1, repository.createCalls)
  }

  @Test
  fun teams_onceTheDraftIsFull_sayWhereToAddMore() {
    val full =
        List(CreateEventTeamsUiState.MAX_NEW_TEAMS) {
          Team(
              id = "team-$it",
              eventId = "",
              name = "Team $it",
              description = "Helps",
              icon = TeamIcon.TRUCK.id,
              createdAt = Instant.EPOCH,
          )
        }
    compose.setContent {
      ShifterTheme {
        CreateEventFlowContent(
            CreateEventStep.TEAMS,
            CreateEventUiState(),
            CreateEventActions(),
            CreateEventFlowActions(),
            teams = CreateEventTeamsUiState(teams = full, form = null),
        )
      }
    }

    node(CreateEventFlowTestTags.TEAMS_FULL)
        .performScrollTo()
        .assertTextEquals(
            "You can add up to 8 teams here. Add more from Manage teams once your event is created."
        )
    node(CreateEventFlowTestTags.ADD_TEAM_BUTTON).assertDoesNotExist()
  }

  @Test
  fun teams_afterAnUnconfirmedSave_allowEditingButHideDelete() {
    val bar =
        Team(
            id = "team-bar",
            eventId = "",
            name = "Bar",
            description = "Helps",
            icon = TeamIcon.TRUCK.id,
            createdAt = Instant.EPOCH,
        )
    compose.setContent {
      ShifterTheme {
        CreateEventFlowContent(
            CreateEventStep.TEAMS,
            CreateEventUiState(mayBeWritten = true),
            CreateEventActions(),
            CreateEventFlowActions(),
            teams = CreateEventTeamsUiState(teams = listOf(bar), form = null),
        )
      }
    }

    node(TeamCardTestTags.menuButton(bar.id)).performClick()
    node(TeamCardTestTags.editButton(bar.id)).assertIsDisplayed().assertIsEnabled()
    node(TeamCardTestTags.deleteButton(bar.id)).assertDoesNotExist()
  }

  @Test
  fun details_openedOffline_sayCreatingNeedsAConnection() {
    compose.setContent {
      ShifterTheme {
        CreateEventFlowContent(
            CreateEventStep.DETAILS,
            CreateEventUiState(),
            CreateEventActions(),
            CreateEventFlowActions(),
            offline = true,
        )
      }
    }

    node(CreateEventFlowTestTags.OFFLINE_NOTICE)
        .assertIsDisplayed()
        .assertTextContains("Creating an event needs a connection", substring = true)
  }

  @Test
  fun details_openedOnline_sayNothingOfTheConnection() {
    show()

    node(CreateEventFlowTestTags.OFFLINE_NOTICE).assertDoesNotExist()
  }

  @Test
  fun teamMenu_withAFormOpen_isDisabled() {
    show()
    reachTeams()
    fillTeam("Logistics")
    node(CreateEventFlowTestTags.SAVE_TEAM_BUTTON).performScrollTo().performClick()
    val id = team().id
    node(CreateEventFlowTestTags.ADD_TEAM_BUTTON).performScrollTo().performClick()

    node(TeamCardTestTags.menuButton(id)).assertIsNotEnabled()
    node(CreateEventFlowTestTags.TEAM_FORM).assertExists()
  }

  @Test
  fun create_opensTheSlotsOfTheEvent() {
    createSuccessfully()

    val event = repository.events.single()
    assertEquals(
        listOf(slotOf(FIRST_DAY, 16, ZURICH), slotOf(FIRST_DAY, 18, ZURICH)),
        shiftRepository.shifts.map { it.slot },
    )
    assertTrue(shiftRepository.shifts.all { it.eventId == event.id })
  }

  @Test
  fun shifts_showTheGridOverTheEventsDays() {
    show()

    reachShifts()

    compose.onNodeWithContentDescription("Shift selection, step 5 of 7").assertExists()
    node(ShiftGridTestTags.GRID).assertExists()
    node(ShiftGridTestTags.day(FIRST_DAY)).assertExists()
    // The event starts at 14:00: the slot of 10:00 is outside it.
    compose
        .onNodeWithTag(ShiftGridTestTags.slot(FIRST_DAY, 10))
        .assertContentDescriptionContains("outside the event", substring = true)
  }

  @Test
  fun tappingASlot_opensItAndAgainClosesItWithoutWriting() {
    show()
    reachShifts()

    tapSlot(FIRST_DAY, 16)
    compose
        .onNodeWithTag(ShiftGridTestTags.slot(FIRST_DAY, 16))
        .assertContentDescriptionContains(", open", substring = true)
    assertEquals(setOf(slotOf(FIRST_DAY, 16, ZURICH)), flow.shifts.value.slots)

    tapSlot(FIRST_DAY, 16)
    assertTrue(flow.shifts.value.slots.isEmpty())
    assertTrue(shiftRepository.shifts.isEmpty())
  }

  @Test
  fun next_withNoSlotOpen_saysWhy() {
    show()
    reachShifts()

    next()

    compose.onNodeWithContentDescription("Shift selection, step 5 of 7").assertExists()
    node(CreateEventFlowTestTags.SLOTS_MISSING_ERROR)
        .performScrollTo()
        .assertTextContains("Open at least one slot", substring = true)
  }

  @Test
  fun openingTheSlotsFailing_offersToRetryOrSkip() {
    shiftRepository.offline = true
    show()
    reachReview()

    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performClick()
    compose.waitUntil { flow.shifts.value.openError != null }

    node(CreateEventFlowTestTags.SLOTS_OPEN_ERROR).assertTextContains("offline", substring = true)
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).assertTextContains("Try again").assertIsEnabled()
    // The event exists with its teams: closing keeps it, its slots opened later from its Shifts
    // tab.
    node(StepFlowSheetTestTags.CLOSE).assertIsEnabled()
    node(CreateEventFlowTestTags.DONE_BUTTON).assertDoesNotExist()

    node(CreateEventFlowTestTags.SKIP_SLOTS_BUTTON).performClick()
    compose.waitUntil { flow.shifts.value.readyEvent != null }
    node(CreateEventFlowTestTags.DONE_BUTTON).assertIsDisplayed()
    assertEquals(1, repository.events.size)
  }

  @Test
  fun openingTheSlotsFailing_retryOpensThemAndGoesOn() {
    shiftRepository.offline = true
    show()
    reachReview()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performClick()
    compose.waitUntil { flow.shifts.value.openError != null }

    shiftRepository.offline = false
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performClick()
    compose.waitUntil { flow.shifts.value.readyEvent != null }

    assertEquals(2, shiftRepository.shifts.size)
    assertEquals(1, repository.events.size)
  }

  @Test
  fun review_whileTheSlotsOpen_holdsEveryButton() {
    showContent(
        CreateEventStep.REVIEW,
        CreateEventUiState(title = "Paléo"),
        ShiftSelectionUiState(isOpening = true),
    )

    node(CreateEventFlowTestTags.BACK_BUTTON).assertIsNotEnabled()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).assertIsNotEnabled()
    node(CreateEventScreenTestTags.SAVING_INDICATOR).assertExists()
  }

  @Test
  fun review_withTheSlotsFailedToOpen_saysWhy() {
    showContent(
        CreateEventStep.REVIEW,
        CreateEventUiState(title = "Paléo"),
        ShiftSelectionUiState(openError = SlotsOpenError.FAILED),
    )

    node(CreateEventFlowTestTags.SLOTS_OPEN_ERROR)
        .assertTextContains("could not all be opened", substring = true)
    node(CreateEventFlowTestTags.SKIP_SLOTS_BUTTON).assertIsEnabled()
    node(CreateEventFlowTestTags.BACK_BUTTON).assertDoesNotExist()
  }

  /** Fills every step and taps Create, which fails while [repository] does. */
  private fun createFailing() {
    repository.failure = IllegalStateException("server down")
    show()
    reachReview()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).performClick()
    compose.waitUntil { form.uiState.value.saveFailure != null }
  }

  @Test
  fun createFailing_showsTheSnackbarOnTheReview() {
    createFailing()

    snackbar.assertShown()
    node(CreateEventFlowTestTags.step(CreateEventStep.REVIEW)).assertIsDisplayed()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).assertIsEnabled()
    assertTrue(repository.events.isEmpty())
  }

  @Test
  fun createFailing_writesNoTeamAndRetryWritesThemWithTheEvent() {
    createFailing()
    assertTrue(repository.teams.isEmpty())

    repository.failure = null
    snackbar.retry()
    compose.waitUntil { flow.shifts.value.readyEvent != null }

    val event = repository.events.single()
    assertEquals("Paléo Festival", event.title)
    assertEquals(listOf("Logistics"), repository.teams[event.id]?.map { it.name })
    node(CreateEventFlowTestTags.DONE_BUTTON).assertIsDisplayed()
    snackbar.assertGone()
  }

  @Test
  fun createFailing_retryFailingAgain_showsTheSnackbarAgain() {
    createFailing()

    snackbar.retryAndAssertShownAgain()
  }

  @Test
  fun choosingAPhoto_showsItOnTheDetails() {
    show()

    node(CreateEventScreenTestTags.CHOOSE_PHOTO_BUTTON).performScrollTo().performClick()

    compose.waitUntil { form.uiState.value.cover != null }
    node(CreateEventScreenTestTags.REMOVE_PHOTO_BUTTON).assertExists()
  }

  /** Shows [step] of [state] and of [shifts] in the stateless sheet, with no ViewModel. */
  private fun showContent(
      step: CreateEventStep,
      state: CreateEventUiState,
      shifts: ShiftSelectionUiState = ShiftSelectionUiState(),
      offline: Boolean = false,
  ) {
    compose.setContent {
      ShifterTheme {
        CreateEventFlowContent(
            step,
            state,
            CreateEventActions(),
            CreateEventFlowActions(),
            shifts = shifts,
            offline = offline,
        )
      }
    }
  }

  @Test
  fun review_whileSaving_disablesBackEditCreateAndClose() {
    showContent(CreateEventStep.REVIEW, CreateEventUiState(title = "Paléo", isSaving = true))

    node(CreateEventFlowTestTags.BACK_BUTTON).assertIsNotEnabled()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).assertIsNotEnabled()
    node(CreateEventScreenTestTags.SAVING_INDICATOR).assertExists()
    node(CreateEventFlowTestTags.reviewEdit(CreateEventStep.DETAILS)).assertIsNotEnabled()
    node(StepFlowSheetTestTags.CLOSE).assertIsNotEnabled()
  }

  @Test
  fun review_whileAPhotoIsPrepared_holdsCreate() {
    showContent(CreateEventStep.REVIEW, CreateEventUiState(isPreparingCover = true))

    node(CreateEventScreenTestTags.SUBMIT_BUTTON).assertIsNotEnabled()
  }

  @Test
  fun review_whileOffline_warnsBeforeCreate() {
    showContent(CreateEventStep.REVIEW, CreateEventUiState(), offline = true)

    node(CreateEventFlowTestTags.OFFLINE_NOTICE).assertIsDisplayed()
    node(CreateEventScreenTestTags.OFFLINE_ERROR).assertDoesNotExist()
    node(CreateEventScreenTestTags.SUBMIT_BUTTON).assertIsEnabled()
  }

  @Test
  fun review_afterOfflineFailure_showsOnlyTheError() {
    showContent(CreateEventStep.REVIEW, CreateEventUiState(offline = true), offline = true)

    node(CreateEventFlowTestTags.OFFLINE_NOTICE).assertDoesNotExist()
    node(CreateEventScreenTestTags.OFFLINE_ERROR).assertIsDisplayed()
  }

  @Test
  fun review_showsWhyTheLastCreateFailed() {
    showContent(
        CreateEventStep.REVIEW,
        CreateEventUiState(
            offline = true,
            notSignedIn = true,
            coverUploadFailed = true,
            saveUnconfirmed = true,
        ),
    )

    node(CreateEventScreenTestTags.OFFLINE_ERROR).assertExists()
    node(CreateEventScreenTestTags.NOT_SIGNED_IN_ERROR).assertExists()
    node(CreateEventScreenTestTags.COVER_UPLOAD_ERROR).assertExists()
    node(CreateEventScreenTestTags.SAVE_UNCONFIRMED).assertExists()
    node(CreateEventScreenTestTags.SAVE_UNCONFIRMED_ICON).assertExists()
  }

  @Test
  fun review_withAPoint_saysItIsOnTheMap() {
    showContent(
        CreateEventStep.REVIEW,
        CreateEventUiState(type = EventType.SPORT, address = "Ouchy", position = OUCHY),
    )

    node(CreateEventFlowTestTags.reviewPart(CreateEventStep.LOCATION))
        .assertTextContains("Placed on the map")
    node(CreateEventFlowTestTags.reviewPart(CreateEventStep.DETAILS)).assertTextContains("Sport")
  }

  @Test
  fun dates_showADayAndATimeForEachEnd() {
    showContent(
        CreateEventStep.DATES,
        CreateEventUiState(startDate = LocalDate.of(2027, 7, 21), startTime = LocalTime.of(14, 0)),
    )

    node(CreateEventScreenTestTags.START_DATE_FIELD).assertTextEquals("Wed 21 Jul 2027")
    node(CreateEventScreenTestTags.START_TIME_FIELD).assertTextEquals("14:00")
    node(CreateEventScreenTestTags.END_DATE_FIELD).assertTextEquals("Choose")
    node(CreateEventScreenTestTags.END_TIME_FIELD).assertTextEquals("Choose")
    compose.onNodeWithContentDescription("Dates, step 3 of 7").assertExists()
  }

  private companion object {
    const val MAP = "StandInMap"
    const val SAVE_FAILED = "Could not create the event"
    val OUCHY = GeoPosition(46.5069, 6.6266)
    val ZURICH: ZoneId = ZoneId.of("Europe/Zurich")
    val FIRST_DAY: LocalDate = LocalDate.of(2027, 7, 21)
  }
}
