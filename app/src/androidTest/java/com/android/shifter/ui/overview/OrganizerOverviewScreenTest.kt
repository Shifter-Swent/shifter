// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Codex (GPT-6) <noreply@openai.com>
package com.swent.shifter.ui.overview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.mission.AssigneeOption
import com.swent.shifter.ui.components.TeamFilterMenuTestTags
import com.swent.shifter.ui.components.days.DayHeaderTestTags
import com.swent.shifter.ui.components.days.DayStripTestTags
import com.swent.shifter.ui.mission.AssignDialogTestTags
import com.swent.shifter.ui.mission.AssignState
import com.swent.shifter.ui.mission.AssigneePickerTestTags
import com.swent.shifter.ui.mission.AssigneeSelection
import com.swent.shifter.ui.theme.DarkShifterColors
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OrganizerOverviewScreenTest {

  @get:Rule val compose = createComposeRule()

  private val teams = listOf(OverviewTeam("logistics", "Logistics"), OverviewTeam("bar", "Bar"))
  // Sunday 20 June 2027 at noon, counted in UTC.
  private val now = Instant.parse("2027-06-20T12:00:00Z")
  private val missions =
      listOf(
          OverviewMission("m1", "Set up the collection", "logistics", true, now, now.plus(HOUR)),
          OverviewMission("m2", "Serve drinks", "bar", false, now, now.plus(HOUR)),
          OverviewMission("m3", "Welcome the volunteers", null, false, now, now.plus(HOUR)),
          OverviewMission("m4", "Prepare the counter", "bar", true, now, now.plus(HOUR)),
      )
  private val loaded =
      OrganizerOverviewUiState(isLoading = false, teams = teams, missions = missions)

  private fun show(
      state: OrganizerOverviewUiState,
      actions: OrganizerOverviewActions = OrganizerOverviewActions(),
      zone: ZoneId = ZoneOffset.UTC,
  ) {
    compose.setContent {
      ShifterTheme(darkTheme = true) {
        OrganizerOverviewContent(state, actions, now = now, zone = zone)
      }
    }
  }

  @Test
  fun completedMission_isLabelled() {
    show(loaded)

    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.completed("m1"), useUnmergedTree = true)
        .assertIsDisplayed()
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.completed("m2"), useUnmergedTree = true)
        .assertDoesNotExist()
  }

  @Test
  fun missionNotSyncedYet_isLabelled() {
    show(loaded.copy(missions = missions.map { it.copy(pending = it.id == "m2") }))

    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.pendingSync("m2"), useUnmergedTree = true)
        .performScrollTo()
        .assertIsDisplayed()
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.pendingSync("m3"), useUnmergedTree = true)
        .assertDoesNotExist()
  }

  @Test
  fun loaded_showsTheProgressOfTheWholeEvent() {
    show(loaded.copy(selectedTeamId = "bar"))

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.PROGRESS_PERCENT).assertTextEquals("50%")
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.PROGRESS_COUNT)
        .assertTextEquals("2 / 4 missions completed")
  }

  @Test
  fun selectingAll_listsEveryMissionWithItsTeam() {
    show(loaded)

    compose.onNodeWithTag(DayHeaderTestTags.TITLE).assertTextEquals("Missions (4)")
    missions.forEach {
      compose
          .onNodeWithTag(OrganizerOverviewScreenTestTags.mission(it.id))
          .performScrollTo()
          .assertIsDisplayed()
    }
    // A mission of no team is shown as "General", after its slot.
    compose.onNodeWithText("12:00–13:00 · General").performScrollTo().assertIsDisplayed()
  }

  @Test
  fun missionOfAnUnknownTeam_isNotShownAsGeneral() {
    show(
        loaded.copy(
            missions =
                listOf(
                    OverviewMission(
                        "m5",
                        "Guard the entrance",
                        "deleted",
                        false,
                        now,
                        now.plus(HOUR),
                    )
                )
        )
    )

    compose.onNodeWithText("12:00–13:00 · Unknown team").assertIsDisplayed()
    compose.onNodeWithText("General", substring = true).assertDoesNotExist()
  }

  @Test
  fun selectingATeam_listsOnlyItsMissions() {
    show(loaded.copy(selectedTeamId = "bar"))

    compose.onNodeWithTag(DayHeaderTestTags.TITLE).assertTextEquals("Missions (2)")
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.mission("m2")).assertIsDisplayed()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.mission("m4")).assertIsDisplayed()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.mission("m1")).assertDoesNotExist()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.mission("m3")).assertDoesNotExist()
  }

  @Test
  fun teamMenu_marksTheTeamPicked() {
    show(loaded.copy(selectedTeamId = "bar"))

    compose.onNodeWithTag(TeamFilterMenuTestTags.MENU).assertTextEquals("Bar").performClick()

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.teamChip("bar")).assertIsSelected()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.ALL_TEAMS_CHIP).assertIsNotSelected()
  }

  @Test
  fun teamMenu_reportsTheTeamPicked() {
    val selected = mutableListOf<String?>()
    show(loaded, OrganizerOverviewActions(onSelectTeam = { selected += it }))

    compose.onNodeWithTag(TeamFilterMenuTestTags.MENU).assertTextEquals("All teams").performClick()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.teamChip("logistics")).performClick()
    compose.onNodeWithTag(TeamFilterMenuTestTags.MENU).performClick()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.ALL_TEAMS_CHIP).performClick()

    compose.runOnIdle { assertEquals(listOf("logistics", null), selected) }
  }

  @Test
  fun addMission_reportsItsClick() {
    var addClicks = 0
    show(loaded, OrganizerOverviewActions(onAddMission = { addClicks++ }))

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.ADD_MISSION_BUTTON).performClick()

    compose.runOnIdle { assertEquals(1, addClicks) }
  }

  @Test
  fun manageTeams_reportsItsClickWithoutTouchingTheFilters() {
    var manageClicks = 0
    var selected: String? = "untouched"
    show(
        loaded,
        OrganizerOverviewActions(
            onManageTeams = { manageClicks++ },
            onSelectTeam = { selected = it },
        ),
    )

    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.MANAGE_TEAMS_BUTTON)
        .performScrollTo()
        .performClick()

    compose.runOnIdle {
      assertEquals(1, manageClicks)
      // The teams are a filter here too, and opening their management selects none of them.
      assertEquals("untouched", selected)
    }
  }

  @Test
  fun shifts_reportsItsClick() {
    var shiftsClicks = 0
    show(loaded, OrganizerOverviewActions(onManageShifts = { shiftsClicks++ }))

    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.SHIFTS_BUTTON)
        .performScrollTo()
        .performClick()

    compose.runOnIdle { assertEquals(1, shiftsClicks) }
  }

  @Test
  fun eventWithoutMissions_invitesToAddOne() {
    show(OrganizerOverviewUiState(isLoading = false, teams = teams))

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.PROGRESS_PERCENT).assertTextEquals("0%")
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.EMPTY_MISSIONS)
        .assertTextEquals("No missions yet. Add a mission to get started.")
  }

  @Test
  fun teamWithoutMissions_saysSo() {
    show(loaded.copy(missions = missions.filter { it.teamId != "bar" }, selectedTeamId = "bar"))

    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.EMPTY_MISSIONS)
        .assertTextEquals("No missions in this team yet.")
  }

  @Test
  fun loading_showsALoadingIndicatorUntilTheFirstLoad() {
    show(OrganizerOverviewUiState())

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.LOADING_INDICATOR).assertIsDisplayed()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.EMPTY_MISSIONS).assertDoesNotExist()
    // A mission can be added before the list arrives.
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.ADD_MISSION_BUTTON).assertIsDisplayed()
  }

  @Test
  fun failedLoad_offersToRetry() {
    var retried = false
    show(
        OrganizerOverviewUiState(isLoading = false, loadFailed = true),
        OrganizerOverviewActions(onRetry = { retried = true }),
    )

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.LOAD_ERROR).assertIsDisplayed()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.EMPTY_MISSIONS).assertDoesNotExist()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.RETRY_BUTTON).performClick()

    compose.runOnIdle { assertTrue(retried) }
  }

  @Test
  fun offline_saysTheDataMayBeIncomplete_andKeepsTheMissions() {
    show(loaded.copy(offline = true))

    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.OFFLINE_NOTICE)
        .assertIsDisplayed()
        .assertTextEquals("Offline: showing saved data, it may be incomplete.")
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.LOAD_ERROR).assertDoesNotExist()
  }

  @Test
  fun online_hasNoOfflineNotice() {
    show(loaded)

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.OFFLINE_NOTICE).assertDoesNotExist()
  }

  /**
   * Shows the one mission m1, needing [needed] people, with [assignees] on it and their [names].
   */
  private fun showMission(
      needed: Int,
      assignees: List<String>,
      names: Map<String, String?> = emptyMap(),
  ) =
      show(
          loaded.copy(
              missions = listOf(mission("m1", false, needed, assignees)),
              assigneeNames = names,
          )
      )

  private fun part(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)

  @Test
  fun missionWithNobody_saysSo() {
    showMission(needed = 3, assignees = emptyList())

    part(OrganizerOverviewScreenTestTags.assignedCount("m1")).assertTextEquals("0/3")
    part(OrganizerOverviewScreenTestTags.status("m1")).assertTextEquals("Nobody assigned yet")
  }

  @Test
  fun missionWithSpotsOpen_countsThemAndNamesItsPeople() {
    showMission(needed = 3, assignees = listOf("ana"), names = mapOf("ana" to "Ana Lima"))

    part(OrganizerOverviewScreenTestTags.assignedCount("m1"))
        .assertTextEquals("1/3")
        .assertContentDescriptionEquals("1 of 3 people")
    part(OrganizerOverviewScreenTestTags.status("m1")).assertTextEquals("2 spots open")
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.person("m1", "ana"))
        .assertTextEquals("Ana Lima")
  }

  @Test
  fun missionWithOneSpotOpen_saysItInTheSingular() {
    showMission(needed = 2, assignees = listOf("ana"))

    part(OrganizerOverviewScreenTestTags.status("m1")).assertTextEquals("1 spot open")
  }

  @Test
  fun fullMission_saysSoAndShowsEveryone() {
    showMission(
        needed = 2,
        assignees = listOf("ana", "ben"),
        names = mapOf("ana" to "Ana Lima", "ben" to "Ben Keller"),
    )

    part(OrganizerOverviewScreenTestTags.assignedCount("m1")).assertTextEquals("2/2")
    part(OrganizerOverviewScreenTestTags.status("m1")).assertTextEquals("Full")
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.person("m1", "ana"))
        .assertTextEquals("Ana Lima")
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.person("m1", "ben"))
        .assertTextEquals("Ben Keller")
  }

  @Test
  fun personWithoutAName_isShownAsUnnamed() {
    // "gone" has no name, "lost" could not be read: the screen says the same for both.
    showMission(needed = 3, assignees = listOf("gone", "lost"), names = mapOf("gone" to null))

    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.person("m1", "gone"))
        .assertTextEquals("Unnamed volunteer")
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.person("m1", "lost"))
        .assertTextEquals("Unnamed volunteer")
  }

  /** Shows the one mission m1 of Logistics, from [startAt] to [endAt], counted in [zone]. */
  private fun showSlot(startAt: Instant, endAt: Instant, zone: ZoneId = ZoneOffset.UTC) =
      show(
          loaded.copy(
              missions = listOf(OverviewMission("m1", "Set up", "logistics", false, startAt, endAt))
          ),
          zone = zone,
      )

  @Test
  fun missionAfterMidnight_isDatedUnderTheEveningBefore() {
    // 01:00 to 03:00 on Monday in New York, before the event's day ends at 04:00: listed on
    // Sunday, the day shown, so its date is given. Counted in the device's zone instead (UTC on the
    // CI, Zurich locally), it would start on Monday morning and not be listed on Sunday at all.
    showSlot(
        Instant.parse("2027-06-21T05:00:00Z"),
        Instant.parse("2027-06-21T07:00:00Z"),
        zone = ZoneId.of("America/New_York"),
    )

    compose.onNodeWithText("Mon 21 Jun, 01:00–03:00 · Logistics").assertIsDisplayed()
  }

  @Test
  fun missionAcrossMidnight_givesBothDates() {
    showSlot(Instant.parse("2027-06-20T22:00:00Z"), Instant.parse("2027-06-21T02:00:00Z"))

    compose.onNodeWithText("Sun 20 Jun 22:00 – Mon 21 Jun 02:00 · Logistics").assertIsDisplayed()
  }

  private fun mission(id: String, completed: Boolean, needed: Int, assignees: List<String>) =
      OverviewMission(
          id,
          "Set up",
          "logistics",
          completed,
          now,
          now.plus(HOUR),
          needed,
          assignees,
      )

  /** Shows [missions] together on the day shown. */
  private fun showMissions(vararg missions: OverviewMission) =
      show(loaded.copy(missions = missions.toList()))

  /** The colour the count of [missionId] is drawn in, as Compose laid its text out. */
  private fun countColor(missionId: String): Color {
    val layouts = mutableListOf<TextLayoutResult>()
    part(OrganizerOverviewScreenTestTags.assignedCount(missionId))
        .fetchSemanticsNode()
        .config[SemanticsActions.GetTextLayoutResult]
        .action
        ?.invoke(layouts)
    return layouts.single().layoutInput.style.color
  }

  @Test
  fun missionCount_isColouredByWhatTheMissionStillNeeds() {
    showMissions(
        mission("nobody", false, 3, emptyList()),
        mission("open", false, 3, listOf("ana")),
        mission("full", false, 1, listOf("ana")),
    )

    assertEquals(DarkShifterColors.mutedText, countColor("nobody"))
    assertEquals(DarkShifterColors.warning, countColor("open"))
    assertEquals(DarkShifterColors.success, countColor("full"))
  }

  @Test
  fun missionCount_ofACompletedMission_isGreyWhateverItsPeople() {
    showMissions(
        mission("open", true, 3, listOf("ana")),
        mission("full", true, 1, listOf("ana")),
    )

    assertEquals(DarkShifterColors.mutedText, countColor("open"))
    assertEquals(DarkShifterColors.mutedText, countColor("full"))
  }

  @Test
  fun noMissionWithAnyone_pointsToGenerateSchedule() {
    showMission(needed = 3, assignees = emptyList())

    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.NO_SCHEDULE)
        .assertIsDisplayed()
        .assertTextEquals(
            "No schedule yet. Open Schedule to see suggested assignments based on the shifts " +
                "volunteers chose."
        )
  }

  @Test
  fun teamWithoutMissions_stillShowsTheEventsBanner() {
    // Nobody on any mission of the event, and the team picked has none of its own.
    show(
        loaded.copy(
            teams = teams + OverviewTeam("security", "Security"),
            selectedTeamId = "security",
        )
    )

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.EMPTY_MISSIONS).assertIsDisplayed()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.NO_SCHEDULE).assertIsDisplayed()
  }

  @Test
  fun missionWithSomeone_hasNoScheduleBanner() {
    showMission(needed = 3, assignees = listOf("ana"))

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.NO_SCHEDULE).assertDoesNotExist()
  }

  @Test
  fun tappingAssign_reportsTheMission() {
    val opened = mutableListOf<String>()
    show(loaded, OrganizerOverviewActions(onAssign = { opened += it }))

    val assign = compose.onNodeWithTag(OrganizerOverviewScreenTestTags.assignButton("m2"))
    assign.performScrollTo()
    // Scrolled into view, the button sits at the bottom edge, under the floating Add mission:
    // a little further brings it above, as a person scrolls before tapping.
    val clearFab = with(compose.density) { 120.dp.toPx() }
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.SCREEN).performSemanticsAction(
        SemanticsActions.ScrollBy
    ) {
      it(0f, clearFab)
    }
    assign.performClick()

    compose.runOnIdle { assertEquals(listOf("m2"), opened) }
  }

  @Test
  fun assignDialog_showsThePickerAndReportsItsActions() {
    val toggled = mutableListOf<String>()
    var saves = 0
    var dismissals = 0
    show(
        loaded.copy(assigning = assigning()),
        OrganizerOverviewActions(
            onToggleAssignee = { toggled += it },
            onSaveAssignees = { saves++ },
            onDismissAssign = { dismissals++ },
        ),
    )

    compose.onNodeWithTag(AssignDialogTestTags.DIALOG).assertIsDisplayed()
    compose.onNodeWithTag(AssigneePickerTestTags.option("ana")).assertIsOn()
    compose.onNodeWithTag(AssigneePickerTestTags.option("ben")).performClick()
    compose.onNodeWithTag(AssignDialogTestTags.SAVE).performClick()
    compose.onNodeWithTag(AssignDialogTestTags.CANCEL).performClick()

    compose.runOnIdle {
      assertEquals(listOf("ben"), toggled)
      assertEquals(1, saves)
      assertEquals(1, dismissals)
    }
  }

  @Test
  fun assignDialog_reportsRetryToTheOverview() {
    var retries = 0
    var dismissals = 0
    val failed =
        assigning().let {
          it.copy(selection = it.selection.copy(candidates = emptyList(), loadFailed = true))
        }
    show(
        loaded.copy(assigning = failed),
        OrganizerOverviewActions(
            onRetryAssignees = { retries++ },
            onDismissAssign = { dismissals++ },
        ),
    )

    compose.onNodeWithTag(AssigneePickerTestTags.RETRY).performClick()

    compose.runOnIdle {
      assertEquals(1, retries)
      assertEquals(0, dismissals)
    }
  }

  @Test
  fun deletedMission_isToldOnceInASnackbar() {
    var shown = 0
    show(
        loaded.copy(assignedMissionDeleted = true),
        OrganizerOverviewActions(onDeletedMissionShown = { shown++ }),
    )

    compose.onNodeWithText("This mission no longer exists.").assertIsDisplayed()
    // Past a short snackbar's 4 s.
    compose.mainClock.advanceTimeBy(5_000)
    compose.runOnIdle { assertEquals(1, shown) }
  }

  @Test
  fun generateSchedule_isReported() {
    var opened = 0
    show(loaded, OrganizerOverviewActions(onGenerateSchedule = { opened++ }))

    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.GENERATE_SCHEDULE_BUTTON)
        .performScrollTo()
        .assertTextEquals("Schedule")
        .performClick()

    compose.runOnIdle { assertEquals(1, opened) }
  }

  @Test
  fun scheduleSaved_isToldOnceInASnackbar() {
    var shown = 0
    compose.setContent {
      ShifterTheme {
        OrganizerOverviewContent(
            loaded,
            OrganizerOverviewActions(onScheduleSavedShown = { shown++ }),
            now = now,
            zone = ZoneOffset.UTC,
            scheduleSaved = 9,
        )
      }
    }

    compose.onNodeWithText("Schedule saved: 9 new assignments").assertIsDisplayed()
    // Past a short snackbar's 4 s.
    compose.mainClock.advanceTimeBy(5_000)
    compose.runOnIdle { assertEquals(1, shown) }
  }

  @Test
  fun scheduleSaved_ofOnePerson_saysItInTheSingular() {
    compose.setContent {
      ShifterTheme {
        OrganizerOverviewContent(
            loaded,
            OrganizerOverviewActions(),
            now = now,
            zone = ZoneOffset.UTC,
            scheduleSaved = 1,
        )
      }
    }

    compose.onNodeWithText("Schedule saved: 1 new assignment").assertIsDisplayed()
  }

  @Test
  fun deletedMission_leavingWhileItShows_marksItShown() {
    var shown = 0
    var onScreen by mutableStateOf(true)
    compose.setContent {
      ShifterTheme {
        if (onScreen) {
          OrganizerOverviewContent(
              loaded.copy(assignedMissionDeleted = true),
              OrganizerOverviewActions(onDeletedMissionShown = { shown++ }),
              now = now,
              zone = ZoneOffset.UTC,
          )
        }
      }
    }
    compose.onNodeWithText("This mission no longer exists.").assertIsDisplayed()

    // Leaves within the snackbar's 4 s, e.g. to edit a mission: coming back must not show it again.
    compose.mainClock.advanceTimeBy(1_000)
    onScreen = false
    compose.runOnIdle { assertEquals(1, shown) }
  }

  /** Mission "m1" being assigned, its candidates loaded and Ana picked. */
  private fun assigning() =
      AssignState(
          missionId = "m1",
          title = "Set up the collection",
          limit = 2,
          selection =
              AssigneeSelection(
                  slot = null,
                  candidates =
                      listOf(
                          AssigneeOption("ana", "Ana", shifts = null),
                          AssigneeOption("ben", "Ben", shifts = null),
                      ),
                  selectedIds = listOf("ana"),
              ),
      )

  // An event from Saturday 19 to Monday 21 June, read on Sunday 20.
  private val today = LocalDate.of(2027, 6, 20)
  private val saturday = today.minusDays(1)
  private val monday = today.plusDays(1)
  private val threeDays =
      loaded.copy(
          missions =
              listOf(
                  OverviewMission(
                      "s1",
                      "Unload the trucks",
                      "logistics",
                      false,
                      now.minus(DAY),
                      now.minus(DAY).plus(HOUR),
                  ),
                  OverviewMission("m2", "Serve drinks", "bar", false, now, now.plus(HOUR)),
                  OverviewMission("m3", "Welcome the volunteers", null, false, now, now.plus(HOUR)),
                  OverviewMission(
                      "t1",
                      "Close the bar",
                      "bar",
                      false,
                      now.plus(DAY),
                      now.plus(DAY).plus(HOUR),
                  ),
              ),
          eventPeriod = now.minus(DAY)..now.plus(DAY),
      )

  private fun pick(day: LocalDate) =
      compose.onNodeWithTag(DayStripTestTags.day(day)).performScrollTo().performClick()

  @Test
  fun eventOfSeveralDays_opensOnTodayWithItsMissionsOnly() {
    show(threeDays)

    compose.onNodeWithTag(DayStripTestTags.day(today)).assertIsSelected()
    compose.onNodeWithText("Serve drinks").performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("Welcome the volunteers").assertExists()
    compose.onNodeWithText("Unload the trucks").assertDoesNotExist()
    compose.onNodeWithText("Close the bar").assertDoesNotExist()
    // The missions of the day shown are counted, not those of the event.
    compose.onNodeWithTag(DayHeaderTestTags.TITLE).assertTextEquals("Missions (2)")
    compose.onNodeWithTag(DayHeaderTestTags.BACK_TO_TODAY).assertDoesNotExist()
  }

  @Test
  fun pickingADay_withATeamSelected_showsOnlyThatTeamsMissionsOfThatDay() {
    show(threeDays.copy(selectedTeamId = "bar"))

    pick(monday)

    compose.onNodeWithText("Close the bar").performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("Serve drinks").assertDoesNotExist()
    compose.onNodeWithTag(DayHeaderTestTags.TITLE).assertTextEquals("Missions (1)")
  }

  @Test
  fun dayTheTeamHasNothingOn_saysSo_andKeepsEveryDay() {
    show(threeDays.copy(selectedTeamId = "bar"))

    // The strip is the event's, whatever the team: Saturday has only logistics.
    pick(saturday)

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.EMPTY_DAY).performScrollTo()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.EMPTY_DAY).assertIsDisplayed()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.EMPTY_MISSIONS).assertDoesNotExist()
    compose.onNodeWithText("Unload the trucks").assertDoesNotExist()
  }

  @Test
  fun anotherDay_hasTheTeamMenuInPlaceOfBackToToday_andTodaysChipBringsItBack() {
    show(threeDays)
    pick(monday)

    compose.onNodeWithTag(DayHeaderTestTags.BACK_TO_TODAY).assertDoesNotExist()
    compose.onNodeWithTag(TeamFilterMenuTestTags.MENU).assertIsDisplayed()
    pick(today)

    compose.onNodeWithText("Serve drinks").performScrollTo().assertIsDisplayed()
  }

  @Test
  fun eventOfOneDay_showsItsMissionsWithoutTheStrip() {
    show(loaded.copy(eventPeriod = now..now.plus(Duration.ofHours(6))))

    compose.onNodeWithTag(DayStripTestTags.STRIP).assertDoesNotExist()
    compose.onNodeWithText("Serve drinks").performScrollTo().assertIsDisplayed()
  }

  private companion object {
    val DAY: Duration = Duration.ofDays(1)
    val HOUR: Duration = Duration.ofHours(1)
  }
}
