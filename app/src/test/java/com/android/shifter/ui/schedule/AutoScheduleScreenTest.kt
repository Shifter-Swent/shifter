// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.schedule

import android.view.View
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.mission.AssigneeOption
import com.swent.shifter.ui.components.days.DayHeaderTestTags
import com.swent.shifter.ui.components.days.DayStripTestTags
import com.swent.shifter.ui.mission.AssignDialogTestTags
import com.swent.shifter.ui.mission.AssignState
import com.swent.shifter.ui.mission.AssigneePickerTestTags
import com.swent.shifter.ui.mission.AssigneeSelection
import com.swent.shifter.ui.navigation.NavigationTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AutoScheduleScreenTest {

  @get:Rule val compose = createComposeRule()

  private val zone = ZoneId.of("Europe/Zurich")
  private val friday = LocalDate.parse("2026-11-20")
  private val festival = at(0, "08:00")..at(2, "23:00")
  private val calls = mutableListOf<String>()
  private lateinit var view: View
  private lateinit var backDispatcher: OnBackPressedDispatcher

  /** [time] on the [day]-th day of a festival from Friday 20 to Sunday 22. */
  private fun at(day: Long, time: String): Instant =
      friday.plusDays(day).atTime(LocalTime.parse(time)).atZone(zone).toInstant()

  private val stands =
      ProposedMission(
          id = "stands",
          title = "Set up the stands",
          startAt = at(1, "08:00"),
          endAt = at(1, "11:00"),
          isGeneral = false,
          teamName = "Logistics",
          volunteersNeeded = 4,
          proposed = listOf("Maya Bernard", "Sam Keller"),
          missing = 2,
      )
  private val bar =
      ProposedMission(
          id = "bar",
          title = "Serve at the bar",
          startAt = at(1, "12:00"),
          endAt = at(1, "16:00"),
          isGeneral = true,
          teamName = null,
          volunteersNeeded = 1,
          proposed = listOf("Alex Laurent"),
          missing = 0,
      )
  private val park =
      ProposedMission(
          id = "park",
          title = "Clean the park",
          startAt = at(2, "09:00"),
          endAt = at(2, "12:00"),
          isGeneral = false,
          teamName = "Logistics",
          volunteersNeeded = 2,
          assigned = listOf("Léa Petit"),
          proposed = listOf(null),
          missing = 0,
      )
  private val proposal =
      AutoScheduleUiState(
          isLoading = false,
          eventPeriod = festival,
          missions = listOf(stands, bar, park),
      )

  /**
   * Shows [state] on Saturday 07:00, the second day of the festival, before its first mission: the
   * proposal fills only missions to come.
   */
  private fun showSchedule(state: AutoScheduleUiState, now: Instant = at(1, "07:00")) {
    compose.setContent {
      view = LocalView.current
      backDispatcher =
          checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
      // What leaving the screen with system back does, unless the screen keeps it.
      BackHandler { calls += "system back" }
      ShifterTheme {
        AutoScheduleContent(
            state = state,
            actions =
                AutoScheduleActions(
                    onAccept = { calls += "accept" },
                    onCancel = { calls += "cancel" },
                    onRetry = { calls += "retry" },
                    onAssign = { calls += "assign $it" },
                    onToggleAssignee = { calls += "toggle $it" },
                    onRetryAssignees = { calls += "retry assignees" },
                    onSaveAssignees = { calls += "save assignees" },
                    onDismissAssign = { calls += "dismiss assign" },
                ),
            now = now,
            zone = zone,
        )
      }
    }
  }

  @Test
  fun summary_countsTheWholeEvent() {
    showSchedule(proposal)

    // Each total is read as one: the number, then what it counts.
    compose
        .onNodeWithTag(AutoScheduleTestTags.NEW_ASSIGNMENTS)
        .assert(hasText("4"))
        .assert(hasText("new assignments, all 3 days"))
    compose
        .onNodeWithTag(AutoScheduleTestTags.MISSIONS_TO_FINISH)
        .assert(hasText("1"))
        .assert(hasText("mission to finish by hand"))
  }

  @Test
  fun legend_isSkippedByScreenReaders() {
    showSchedule(proposal)

    // It only explains the colours: each chip of a mission already says its state.
    compose.onNodeWithText("Proposed").assertDoesNotExist()
    compose.onNodeWithText("Already assigned").assertDoesNotExist()
  }

  @Test
  fun opening_showsTheMissionsOfToday() {
    showSchedule(proposal)

    compose.onNodeWithTag(AutoScheduleTestTags.mission("stands")).assertExists()
    compose.onNodeWithTag(AutoScheduleTestTags.mission("bar")).assertExists()
    compose.onNodeWithTag(AutoScheduleTestTags.mission("park")).assertDoesNotExist()
  }

  @Test
  fun pickingADay_showsItsMissions() {
    showSchedule(proposal)

    compose.onNodeWithTag(DayStripTestTags.day(friday.plusDays(2))).performClick()

    compose.onNodeWithTag(AutoScheduleTestTags.mission("park")).assertExists()
    compose.onNodeWithTag(AutoScheduleTestTags.mission("stands")).assertDoesNotExist()
  }

  @Test
  fun opening_showsTheDaysUnderTheirTitleWithoutBackToToday() {
    showSchedule(proposal)

    compose.onNodeWithTag(DayHeaderTestTags.TITLE).assertTextEquals("Missions")
    compose.onNodeWithTag(DayStripTestTags.STRIP).assertExists()
    compose.onNodeWithTag(DayHeaderTestTags.BACK_TO_TODAY).assertDoesNotExist()
  }

  @Test
  fun pickingADay_offersBackToToday() {
    showSchedule(proposal)

    compose.onNodeWithTag(DayStripTestTags.day(friday.plusDays(2))).performClick()

    compose.onNodeWithTag(DayHeaderTestTags.BACK_TO_TODAY).assertExists()
  }

  @Test
  fun backToToday_showsTodayAgainAndGoes() {
    showSchedule(proposal)
    compose.onNodeWithTag(DayStripTestTags.day(friday.plusDays(2))).performClick()

    compose.onNodeWithTag(DayHeaderTestTags.BACK_TO_TODAY).performClick()

    compose.onNodeWithTag(AutoScheduleTestTags.mission("stands")).assertExists()
    compose.onNodeWithTag(AutoScheduleTestTags.mission("park")).assertDoesNotExist()
    compose.onNodeWithTag(DayHeaderTestTags.BACK_TO_TODAY).assertDoesNotExist()
  }

  @Test
  fun pickingADayWithoutMissions_saysSo() {
    showSchedule(proposal)

    compose.onNodeWithTag(DayStripTestTags.day(friday)).performClick()

    compose.onNodeWithTag(AutoScheduleTestTags.EMPTY_DAY).assertExists()
  }

  @Test
  fun missionCard_showsItsSlotTeamAndCount() {
    showSchedule(proposal)

    compose.onNodeWithText("08:00–11:00 · Logistics").assertExists()
    compose.onNodeWithText("12:00–16:00 · General").assertExists()
    compose.onNodeWithTag(AutoScheduleTestTags.count("stands")).assertTextEquals("2/4")
    compose.onNodeWithTag(AutoScheduleTestTags.count("bar")).assertTextEquals("1/1")
  }

  @Test
  fun missionCard_afterMidnight_isListedTheEveningBeforeWithItsDate() {
    // Sunday 01:00 belongs to the event's Saturday, as on the Overview.
    val night = stands.copy(id = "night", startAt = at(2, "01:00"), endAt = at(2, "03:00"))
    showSchedule(proposal.copy(missions = listOf(night)))

    compose.onNodeWithText("Sun 22 Nov, 01:00–03:00 · Logistics").assertExists()
  }

  @Test
  fun shortMission_saysWhatIsLeftToFillByHandAndWhy() {
    showSchedule(proposal)

    compose
        .onNodeWithTag(AutoScheduleTestTags.toFill("stands"), useUnmergedTree = true)
        .assert(hasAnyDescendant(hasText("2 spots to fill by hand")))
    compose
        .onNodeWithTag(AutoScheduleTestTags.toFillReason("stands"))
        .assertTextEquals("Nobody else in Logistics is free for 08:00–11:00.")
    // A full mission has nothing left to fill.
    compose.onNodeWithTag(AutoScheduleTestTags.toFill("bar")).assertDoesNotExist()
  }

  @Test
  fun shortMission_ofGeneral_saysItIsNeverFilledAutomatically() {
    val general = stands.copy(id = "general", isGeneral = true, teamName = null, missing = 1)
    showSchedule(proposal.copy(missions = listOf(general)))

    compose
        .onNodeWithTag(AutoScheduleTestTags.toFill("general"), useUnmergedTree = true)
        .assert(hasAnyDescendant(hasText("1 spot to fill by hand")))
    compose
        .onNodeWithTag(AutoScheduleTestTags.toFillReason("general"))
        .assertTextEquals("General missions are never filled automatically.")
  }

  @Test
  fun shortMission_alreadyStarted_saysSoRatherThanThatNobodyIsFree() {
    // The proposal skips a started mission, even with members free: its spots stay to fill.
    val started = stands.copy(proposed = emptyList(), missing = 4, started = true)
    showSchedule(proposal.copy(missions = listOf(started)), now = at(1, "09:00"))

    compose
        .onNodeWithTag(AutoScheduleTestTags.toFillReason("stands"))
        .assertTextEquals("This mission has already started.")
    compose.onNodeWithTag(AutoScheduleTestTags.assign("stands")).assertIsEnabled()
  }

  @Test
  fun shortMission_ofADeletedTeam_saysSoWithoutAssign() {
    showSchedule(proposal.copy(missions = listOf(stands.copy(teamName = null))))

    compose
        .onNodeWithTag(AutoScheduleTestTags.toFillReason("stands"))
        .assertTextEquals("Its team no longer exists.")
    // Nobody could be picked: the team's members can't be read.
    compose.onNodeWithTag(AutoScheduleTestTags.assign("stands")).assertDoesNotExist()
  }

  @Test
  fun assign_onAShortMission_isReportedWithItsId() {
    showSchedule(proposal)

    compose
        .onNodeWithTag(AutoScheduleTestTags.assign("stands"))
        .assertContentDescriptionEquals("Assign people to Set up the stands")
        .performClick()

    assertEquals(listOf("assign stands"), calls)
  }

  @Test
  fun assigning_showsTheDialogAndReportsItsActions() {
    val selection =
        AssigneeSelection(
            slot = null,
            candidates =
                listOf(
                    AssigneeOption("lea", "Léa Petit", shifts = null),
                    AssigneeOption("bob", "Bob", shifts = null),
                ),
            selectedIds = listOf("lea"),
            lockedIds = setOf("lea"),
        )
    showSchedule(
        proposal.copy(
            assigning = AssignState("stands", "Set up the stands", limit = 4, selection = selection)
        )
    )

    // The person already assigned stays picked; the dialog reports the rest.
    compose.onNodeWithTag(AssigneePickerTestTags.option("lea")).assertIsNotEnabled()
    compose.onNodeWithTag(AssigneePickerTestTags.option("bob")).performClick()
    compose.onNodeWithTag(AssignDialogTestTags.SAVE).performClick()
    compose.onNodeWithTag(AssignDialogTestTags.CANCEL).performClick()

    assertEquals(listOf("toggle bob", "save assignees", "dismiss assign"), calls)
  }

  @Test
  fun assigning_whenTheCandidatesFailed_reportsTheRetry() {
    val selection = AssigneeSelection(slot = null, loadFailed = true)
    showSchedule(
        proposal.copy(assigning = AssignState("stands", "Set up the stands", 4, selection))
    )

    compose.onNodeWithTag(AssigneePickerTestTags.RETRY).performClick()

    assertEquals(listOf("retry assignees"), calls)
  }

  @Test
  fun missionCard_ofATeamThatCouldNotBeRead_saysSoRatherThanGeneral() {
    showSchedule(proposal.copy(missions = listOf(stands.copy(teamName = null))))

    compose.onNodeWithText("08:00–11:00 · Unknown team").assertExists()
  }

  @Test
  fun count_isReadWithWhatIsLeftToFillByHand() {
    showSchedule(proposal)

    compose
        .onNodeWithTag(AutoScheduleTestTags.count("stands"))
        .assertContentDescriptionEquals("2 of 4 people, 2 to fill by hand")
    compose
        .onNodeWithTag(AutoScheduleTestTags.count("bar"))
        .assertContentDescriptionEquals("1 of 1 person")
  }

  @Test
  fun missionCard_showsWhoIsAssignedThenWhoIsProposed() {
    showSchedule(proposal, now = at(2, "10:00"))

    val assigned =
        compose
            .onNodeWithTag(AutoScheduleTestTags.assignedChip("park", 0))
            .assert(hasText("Léa Petit"))
            .getUnclippedBoundsInRoot()
    // A name that could not be read is still a person on the mission.
    val proposed =
        compose
            .onNodeWithTag(AutoScheduleTestTags.proposedChip("park", 0))
            .assert(hasText("Unnamed volunteer"))
            .getUnclippedBoundsInRoot()
    assertTrue(
        "Those already assigned come first",
        assigned.top < proposed.top ||
            (assigned.top == proposed.top && assigned.left < proposed.left),
    )
    compose.onNodeWithTag(AutoScheduleTestTags.count("park")).assertTextEquals("2/2")
  }

  @Test
  fun accept_acceptsEveryDayAtOnce() {
    showSchedule(proposal)

    compose
        .onNodeWithTag(AutoScheduleTestTags.ACCEPT)
        .assertIsEnabled()
        .assert(hasText("Accept all 3 days"))
        .performClick()

    assertEquals(listOf("accept"), calls)
  }

  @Test
  fun cancel_isReported() {
    showSchedule(proposal)

    compose.onNodeWithTag(AutoScheduleTestTags.CANCEL).performClick()

    assertEquals(listOf("cancel"), calls)
  }

  @Test
  fun nothingToPropose_everyMissionStaffed_saysSoAndHowToStaffMore() {
    val full = park.copy(volunteersNeeded = 1, proposed = emptyList())
    showSchedule(proposal.copy(missions = listOf(full)))

    compose.onNodeWithTag(AutoScheduleTestTags.NOTHING_TO_PROPOSE).assertExists()
    compose.onNodeWithText("Every mission has its people").assertExists()
    compose
        .onNodeWithTag(AutoScheduleTestTags.NOTHING_REASON)
        .assertTextEquals(
            "Nobody needs to be added. To staff more, add a mission or raise how many people " +
                "one needs, from the Overview."
        )
    compose.onNodeWithTag(AutoScheduleTestTags.SUMMARY).assertDoesNotExist()
    // Nothing to accept: the way back is the only action.
    compose.onNodeWithTag(AutoScheduleTestTags.ACCEPT).assertDoesNotExist()
    compose
        .onNodeWithTag(AutoScheduleTestTags.CANCEL)
        .assertIsEnabled()
        .assert(hasText("Back to Overview"))
        .performClick()
    assertEquals(listOf("cancel"), calls)
  }

  @Test
  fun nothingToPropose_withoutMissions_saysToAddSomeFromTheOverview() {
    showSchedule(proposal.copy(missions = emptyList()))

    compose.onNodeWithText("No mission to staff").assertExists()
    compose
        .onNodeWithTag(AutoScheduleTestTags.NOTHING_REASON)
        .assertTextEquals(
            "This event has no mission left to fill: none was added yet, or all of them are " +
                "over. Add missions from the Overview, then generate the schedule again."
        )
    compose.onNodeWithTag(AutoScheduleTestTags.ACCEPT).assertDoesNotExist()
    compose.onNodeWithTag(AutoScheduleTestTags.CANCEL).assert(hasText("Back to Overview"))
  }

  @Test
  fun topBar_showsTheTitle() {
    showSchedule(proposal)

    compose.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals("Proposed schedule")
  }

  @Test
  fun back_isReportedAsCancel() {
    showSchedule(proposal)

    compose.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()

    assertEquals(listOf("cancel"), calls)
  }

  @Test
  fun back_whileSaving_isIgnored() {
    showSchedule(proposal.copy(isSaving = true))

    compose.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()
    compose.runOnUiThread { backDispatcher.onBackPressed() }

    assertEquals(emptyList<String>(), calls)
  }

  @Test
  fun systemBack_whenNotSaving_leavesTheScreen() {
    showSchedule(proposal)

    compose.runOnUiThread { backDispatcher.onBackPressed() }

    assertEquals(listOf("system back"), calls)
  }

  @Test
  fun systemBars_keepTheTopBarAndTheActionsClear() {
    showSchedule(proposal)
    val bar = 120
    val statusBar = Insets.of(0, bar, 0, 0)
    val navigationBar = Insets.of(0, 0, 0, bar)
    compose.runOnIdle {
      // Ignoring visibility too, as the system reports them: the top bar takes the status bar's
      // height even while it is hidden (#1129).
      ViewCompat.dispatchApplyWindowInsets(
          view,
          WindowInsetsCompat.Builder()
              .setInsets(WindowInsetsCompat.Type.statusBars(), statusBar)
              .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars(), statusBar)
              .setInsets(WindowInsetsCompat.Type.navigationBars(), navigationBar)
              .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars(), navigationBar)
              .build(),
      )
    }
    val barDp = with(compose.density) { bar.toDp() }
    val screen = compose.onRoot().getUnclippedBoundsInRoot()

    val title = compose.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).getUnclippedBoundsInRoot()
    val cancel = compose.onNodeWithTag(AutoScheduleTestTags.CANCEL).getUnclippedBoundsInRoot()
    assertTrue("the title is under the status bar", title.top >= barDp)
    assertTrue("Cancel is under the navigation bar", cancel.bottom <= screen.bottom - barDp)
  }

  @Test
  fun nobodyProposed_withMissionsShort_showsThemToFinishByHand() {
    // Once a proposal is accepted, running it again proposes nobody, but the short missions stay.
    showSchedule(proposal.copy(missions = listOf(stands.copy(proposed = emptyList()))))

    compose.onNodeWithTag(AutoScheduleTestTags.NOTHING_TO_PROPOSE).assertDoesNotExist()
    compose.onNodeWithTag(AutoScheduleTestTags.mission("stands")).assertExists()
    compose.onNodeWithTag(AutoScheduleTestTags.MISSIONS_TO_FINISH).assert(hasText("1"))
    compose.onNodeWithTag(AutoScheduleTestTags.ACCEPT).assertIsNotEnabled()
  }

  @Test
  fun saving_showsItsProgressAndCannotBeAcceptedNorCancelledAgain() {
    showSchedule(proposal.copy(isSaving = true))

    compose.onNodeWithTag(AutoScheduleTestTags.SAVING, useUnmergedTree = true).assertExists()
    compose.onNodeWithTag(AutoScheduleTestTags.ACCEPT).assertIsNotEnabled()
    compose.onNodeWithTag(AutoScheduleTestTags.CANCEL).assertIsNotEnabled()
    // A hand pick saved meanwhile would make the proposal's save outdated.
    compose.onNodeWithTag(AutoScheduleTestTags.assign("stands")).assertIsNotEnabled()
  }

  @Test
  fun saveFailed_keepsTheProposalToTryAgain() {
    showSchedule(proposal.copy(saveError = ScheduleSaveError.RETRY))

    compose
        .onNodeWithTag(AutoScheduleTestTags.SAVE_ERROR)
        .assertTextEquals("Could not save the schedule. Try again.")
    compose.onNodeWithTag(AutoScheduleTestTags.SAVE_RELOAD).assertDoesNotExist()
    compose.onNodeWithTag(AutoScheduleTestTags.mission("stands")).assertExists()
    compose.onNodeWithTag(AutoScheduleTestTags.ACCEPT).assertIsEnabled()
  }

  @Test
  fun saveOffline_saysItNeedsAConnectionAndCanBeAcceptedAgain() {
    showSchedule(proposal.copy(saveError = ScheduleSaveError.NEEDS_CONNECTION))

    compose
        .onNodeWithTag(AutoScheduleTestTags.SAVE_ERROR)
        .assertTextEquals("Saving the schedule needs a connection.")
    compose.onNodeWithTag(AutoScheduleTestTags.SAVE_RELOAD).assertDoesNotExist()
    compose.onNodeWithTag(AutoScheduleTestTags.ACCEPT).assertIsEnabled()
  }

  @Test
  fun saveOutdated_offersToReloadRatherThanAcceptAgain() {
    showSchedule(proposal.copy(saveError = ScheduleSaveError.OUTDATED))

    compose
        .onNodeWithTag(AutoScheduleTestTags.SAVE_ERROR)
        .assertTextEquals(
            "The missions changed meanwhile. Reload the proposal to see what is left."
        )
    compose.onNodeWithTag(AutoScheduleTestTags.ACCEPT).assertIsNotEnabled()
    compose.onNodeWithTag(AutoScheduleTestTags.SAVE_RELOAD).performClick()

    assertEquals(listOf("retry"), calls)
  }

  @Test
  fun saveTooLarge_saysWhyAndCannotBeAccepted() {
    showSchedule(proposal.copy(saveError = ScheduleSaveError.TOO_LARGE))

    compose
        .onNodeWithTag(AutoScheduleTestTags.SAVE_ERROR)
        .assertTextEquals("This event has too many missions to save at once.")
    compose.onNodeWithTag(AutoScheduleTestTags.SAVE_RELOAD).assertDoesNotExist()
    compose.onNodeWithTag(AutoScheduleTestTags.ACCEPT).assertIsNotEnabled()
  }

  @Test
  fun loading_showsTheSpinnerAndCannotBeAccepted() {
    showSchedule(AutoScheduleUiState(eventPeriod = festival))

    compose.onNodeWithTag(AutoScheduleTestTags.LOADING).assertExists()
    compose.onNodeWithTag(AutoScheduleTestTags.NOTHING_TO_PROPOSE).assertDoesNotExist()
    compose.onNodeWithTag(AutoScheduleTestTags.ACCEPT).assertIsNotEnabled()
  }

  @Test
  fun reloading_keepsTheProposalShownUnderItsProgress() {
    showSchedule(proposal.copy(isLoading = true))

    compose.onNodeWithTag(AutoScheduleTestTags.RELOADING).assertExists()
    compose.onNodeWithTag(AutoScheduleTestTags.LOADING).assertDoesNotExist()
    compose.onNodeWithTag(AutoScheduleTestTags.mission("stands")).assertExists()
    compose.onNodeWithTag(AutoScheduleTestTags.ACCEPT).assertIsNotEnabled()
  }

  @Test
  fun loadFailed_offersToRetry() {
    showSchedule(AutoScheduleUiState(isLoading = false, loadFailed = true, eventPeriod = festival))

    compose.onNodeWithTag(AutoScheduleTestTags.LOAD_ERROR).assertExists()
    compose.onNodeWithTag(AutoScheduleTestTags.ACCEPT).assertIsNotEnabled()
    compose.onNodeWithTag(AutoScheduleTestTags.RETRY).performScrollTo().performClick()

    assertEquals(listOf("retry"), calls)
  }

  @Test
  fun reloadFailed_keepsTheProposalShownUnderTheError() {
    showSchedule(proposal.copy(loadFailed = true))

    compose.onNodeWithTag(AutoScheduleTestTags.LOAD_ERROR).assertExists()
    compose.onNodeWithTag(AutoScheduleTestTags.mission("stands")).assertExists()
    compose.onNodeWithTag(AutoScheduleTestTags.ACCEPT).assertIsNotEnabled()
  }

  @Test
  fun eventOfOneDay_hasItsTitleWithoutStripAndIsAcceptedAsAWhole() {
    val saturday = at(1, "08:00")..at(1, "23:00")
    showSchedule(proposal.copy(eventPeriod = saturday, missions = listOf(stands, bar)))

    compose.onNodeWithTag(DayStripTestTags.STRIP).assertDoesNotExist()
    compose.onNodeWithTag(DayHeaderTestTags.TITLE).assertTextEquals("Missions")
    compose.onNodeWithTag(DayHeaderTestTags.BACK_TO_TODAY).assertDoesNotExist()
    compose.onNodeWithText("new assignments, its only day").assertExists()
    compose.onNodeWithTag(AutoScheduleTestTags.ACCEPT).assert(hasText("Accept"))
  }

  @Test
  fun eventOfOneDay_reviewedTheDayBefore_datesItsMissions() {
    // Without a strip nothing says which day is shown: as on the Overview, the cards of another
    // day than today carry their date.
    val saturday = at(1, "08:00")..at(1, "23:00")
    showSchedule(
        proposal.copy(eventPeriod = saturday, missions = listOf(stands)),
        now = at(0, "18:00"),
    )

    compose.onNodeWithText("Sat 21 Nov, 08:00–11:00 · Logistics").assertExists()
  }
}
