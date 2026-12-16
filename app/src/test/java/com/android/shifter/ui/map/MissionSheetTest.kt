// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.ui.components.nowcard.NowCardTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MissionSheetTest {
  @get:Rule val compose = createComposeRule()

  private var dismissals = 0

  private val selections = mutableListOf<MissionPin>()

  private val directions = mutableListOf<MissionPin>()

  /** The missions and the selection shown, which a test may change afterwards. */
  private var shownMissions by mutableStateOf(emptyList<MissionPin>())
  private var shownSelected by mutableStateOf<MissionPin?>(null)

  /** Whether the cards are expanded, kept by the test as the screen keeps it. */
  private var expanded by mutableStateOf(false)

  private fun show(pin: MissionPin, now: Instant = NOON) = showAll(listOf(pin), pin, now)

  private fun showAll(missions: List<MissionPin>, selected: MissionPin, now: Instant = NOON) {
    shownMissions = missions
    shownSelected = selected
    compose.setContent {
      ShifterTheme {
        MissionSheet(
            missions = shownMissions,
            selected = checkNotNull(shownSelected),
            now = now,
            onDismiss = { dismissals++ },
            onSelect = {
              selections += it
              shownSelected = it
            },
            zone = ZoneOffset.UTC,
            expanded = expanded,
            onExpandedChange = { expanded = it },
            onDirections = { directions += it },
        )
      }
    }
  }

  @Test
  fun liveMission_showsItsTitleAndTheTimeLeft() {
    show(pin(MissionPhase.LIVE, startHour = 11, endHour = 14))

    compose.onNodeWithTag(MissionSheetTestTags.SHEET).assertIsDisplayed()
    compose.onNodeWithTag(MissionSheetTestTags.TITLE).assertTextEquals("Water")
    compose.onNodeWithTag(NowCardTestTags.STATUS).assertTextEquals("Live now")
    compose.onNodeWithTag(NowCardTestTags.HEADLINE).assertTextEquals("2 h left")
    compose.onNodeWithTag(NowCardTestTags.TIME_BAR).assertIsDisplayed()
  }

  @Test
  fun pastMission_saysWhenItEnded() {
    show(pin(MissionPhase.PAST, startHour = 9, endHour = 11))

    compose.onNodeWithTag(NowCardTestTags.STATUS).assertTextEquals("Done")
    compose.onNodeWithTag(NowCardTestTags.HEADLINE).assertTextEquals("Ended at 11:00")
  }

  @Test
  fun pastMission_completedBeforeItsEnd_saysItIsCompleted() {
    show(pin(MissionPhase.PAST, startHour = 11, endHour = 14), now = NOON.plusSeconds(90 * 60L))

    compose.onNodeWithTag(NowCardTestTags.STATUS).assertTextEquals("Done")
    compose.onNodeWithTag(NowCardTestTags.HEADLINE).assertTextEquals("Completed")
    // 30 minutes before its end, the bar would otherwise give the time it has left.
    compose.onNodeWithText("left", substring = true).assertDoesNotExist()
  }

  @Test
  fun upcomingMission_inMoreThanAnHour_givesItsStartTime() {
    show(pin(MissionPhase.UPCOMING, startHour = 14, endHour = 15))

    compose.onNodeWithTag(NowCardTestTags.STATUS).assertTextEquals("Upcoming")
    compose.onNodeWithTag(NowCardTestTags.HEADLINE).assertTextEquals("At 14:00")
  }

  @Test
  fun nextMission_withinTheHour_countsDown() {
    show(pin(MissionPhase.NEXT, startHour = 13, endHour = 14), now = NOON.plusSeconds(20 * 60L))

    compose.onNodeWithTag(NowCardTestTags.STATUS).assertTextEquals("Next")
    compose.onNodeWithTag(NowCardTestTags.HEADLINE).assertTextEquals("In 40 min")
    // Not soon yet: the bar still gives its hours.
    compose.onNodeWithText("Starts 13:00", substring = true).assertDoesNotExist()
  }

  @Test
  fun nextMission_startingSoon_showsTheCountdownBar() {
    show(pin(MissionPhase.NEXT, startHour = 13, endHour = 14), now = NOON.plusSeconds(50 * 60L))

    compose.onNodeWithTag(NowCardTestTags.HEADLINE).assertTextEquals("In 10 min")
    compose.onNodeWithText("Starts 13:00", substring = true).assertIsDisplayed()
  }

  @Test
  fun swipeDown_closesTheSheet() {
    show(pin(MissionPhase.LIVE, startHour = 11, endHour = 14))

    compose.onNodeWithTag(MissionSheetTestTags.SHEET).performTouchInput { swipeDown() }

    compose.runOnIdle { assertEquals(1, dismissals) }
  }

  @Test
  fun dismissAction_onItsHandle_closesTheSheet() {
    // The gestures are SwipeDownSheet's (SwipeDownSheetTest): this checks the card tags its handle.
    show(pin(MissionPhase.LIVE, startHour = 11, endHour = 14))

    compose
        .onNodeWithTag(MissionSheetTestTags.HANDLE)
        .performSemanticsAction(SemanticsActions.Dismiss)

    compose.runOnIdle { assertEquals(1, dismissals) }
  }

  @Test
  fun directions_askForTheRouteToThisMission() {
    val pin = pin(MissionPhase.UPCOMING, startHour = 14, endHour = 15)
    show(pin)

    compose
        .onNodeWithTag(MissionSheetTestTags.DIRECTIONS)
        .assertContentDescriptionEquals("Directions to Water")
        // A 40 dp disc, whose 48 dp touch target Material adds around it on touch.
        .assertTouchWidthIsEqualTo(48.dp)
        .assertTouchHeightIsEqualTo(48.dp)
        .performClick()

    compose.runOnIdle { assertEquals(listOf(pin), directions) }
    assertEquals(0, dismissals)
  }

  @Test
  fun directions_sitAtTheEndOfTheTitleRow() {
    show(pin(MissionPhase.LIVE, startHour = 11, endHour = 14))

    val title = compose.onNodeWithTag(MissionSheetTestTags.TITLE).getUnclippedBoundsInRoot()
    val button = compose.onNodeWithTag(MissionSheetTestTags.DIRECTIONS).getUnclippedBoundsInRoot()
    assertTrue("the button follows the title", button.left >= title.right)
    assertTrue("on the same row", button.top < title.bottom && title.top < button.bottom)
  }

  @Test
  fun directions_ofSeveralMissions_askForTheRouteToTheShownOne() {
    showAll(THREE, selected = THREE[1])

    // Only the card shown tags its button, not a neighbour peeking at the edge.
    compose.onNodeWithTag(MissionSheetTestTags.DIRECTIONS).performClick()

    compose.runOnIdle { assertEquals(listOf(THREE[1]), directions) }
  }

  @Test
  fun directions_ofTheExpandedCard_areAFullWidthButtonUnderTheDetails() {
    expanded = true
    val pin = pin(MissionPhase.LIVE, startHour = 11, endHour = 14)
    show(pin)

    // A single node with the tag: the disc of the title row gives way to this button.
    val button = compose.onNodeWithTag(MissionSheetTestTags.DIRECTIONS)
    button.assertContentDescriptionEquals("Directions to Water").assertHeightIsEqualTo(48.dp)
    val bounds = button.getUnclippedBoundsInRoot()
    val details = compose.onNodeWithTag(MissionSheetTestTags.DETAILS).getUnclippedBoundsInRoot()
    val title = compose.onNodeWithTag(MissionSheetTestTags.TITLE).getUnclippedBoundsInRoot()
    assertTrue("under the details", bounds.top >= details.bottom)
    assertTrue("as wide as the title row", bounds.right - bounds.left >= title.right - title.left)

    button.performClick()

    compose.runOnIdle { assertEquals(listOf(pin), directions) }
  }

  @Test
  fun directions_whenTheCardFolds_goBackToTheTitleRow() {
    expanded = true
    show(pin(MissionPhase.LIVE, startHour = 11, endHour = 14))

    expanded = false

    val title = compose.onNodeWithTag(MissionSheetTestTags.TITLE).getUnclippedBoundsInRoot()
    val button = compose.onNodeWithTag(MissionSheetTestTags.DIRECTIONS).getUnclippedBoundsInRoot()
    assertTrue("on the title row", button.top < title.bottom && title.top < button.bottom)
  }

  @Test
  fun keyboardFocus_onAFoldedCard_skipsTheHiddenDetails() {
    lateinit var focus: FocusManager
    lateinit var inputMode: InputModeManager
    val pin = pin(MissionPhase.LIVE, startHour = 11, endHour = 14)
    // The details are composed even folded, at no height: their full-width button must not take
    // the focus, where Enter would open the directions from a button nobody sees.
    compose.setContent {
      focus = LocalFocusManager.current
      inputMode = LocalInputModeManager.current
      ShifterTheme {
        MissionSheet(
            missions = listOf(pin),
            selected = pin,
            now = NOON,
            onDismiss = {},
            onSelect = {},
            zone = ZoneOffset.UTC,
            expanded = false,
            onExpandedChange = {},
            onDirections = {},
        )
      }
    }
    compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }

    repeat(FOCUS_STEPS) {
      compose.runOnIdle { focus.moveFocus(FocusDirection.Next) }
      compose.onAllNodes(isFocused()).assertCountEquals(1)
    }
  }

  @Test
  fun oneMission_showsNoPageDots() {
    show(pin(MissionPhase.LIVE, startHour = 11, endHour = 14))

    compose.onNodeWithTag(MissionSheetTestTags.PAGE_DOTS).assertDoesNotExist()
  }

  @Test
  fun severalMissions_sayWhichPageIsShown() {
    showAll(THREE, selected = THREE[1])

    compose.onNodeWithTag(MissionSheetTestTags.TITLE).assertTextEquals("Gate")
    compose
        .onNodeWithTag(MissionSheetTestTags.PAGE_DOTS)
        .assertContentDescriptionEquals("Mission 2 of 3")
  }

  @Test
  fun swipeLeft_showsAndSelectsTheNextMission() {
    showAll(THREE, selected = THREE[0])

    compose.onNodeWithTag(MissionSheetTestTags.PAGER).performTouchInput {
      // A third of the card, as a thumb would: past the middle of nothing, a fling to the next.
      swipeLeft(startX = centerX + width / 6, endX = centerX - width / 6)
    }

    compose.runOnIdle { assertEquals(listOf(THREE[1]), selections) }
    compose.onNodeWithTag(MissionSheetTestTags.TITLE).assertTextEquals("Gate")
    compose
        .onNodeWithTag(MissionSheetTestTags.PAGE_DOTS)
        .assertContentDescriptionEquals("Mission 2 of 3")
    assertEquals(0, dismissals)
  }

  @Test
  fun swipeRight_onTheFirstMission_selectsNothing() {
    showAll(THREE, selected = THREE[0])

    compose.onNodeWithTag(MissionSheetTestTags.PAGER).performTouchInput {
      swipeRight(startX = centerX - width / 6, endX = centerX + width / 6)
    }

    compose.runOnIdle { assertTrue(selections.isEmpty()) }
    compose
        .onNodeWithTag(MissionSheetTestTags.PAGE_DOTS)
        .assertContentDescriptionEquals("Mission 1 of 3")
  }

  @Test
  fun selectionMadeElsewhere_bringsItsPage() {
    showAll(THREE, selected = THREE[0])

    // A tap on another pin.
    shownSelected = THREE[2]

    compose
        .onNodeWithTag(MissionSheetTestTags.PAGE_DOTS)
        .assertContentDescriptionEquals("Mission 3 of 3")
    compose.onNodeWithTag(MissionSheetTestTags.TITLE).assertTextEquals("Finish")
    compose.runOnIdle { assertTrue("a pin tap is not selected again", selections.isEmpty()) }
  }

  @Test
  fun missionsReordered_keepTheSelectedOneShown() {
    showAll(THREE, selected = THREE[0])

    // The first mission went live and moved to the end, as the phases change each minute.
    shownMissions = listOf(THREE[1], THREE[2], THREE[0])

    compose
        .onNodeWithTag(MissionSheetTestTags.PAGE_DOTS)
        .assertContentDescriptionEquals("Mission 3 of 3")
    compose.onNodeWithTag(MissionSheetTestTags.TITLE).assertTextEquals("Water")
    compose.runOnIdle { assertTrue(selections.isEmpty()) }
  }

  @Test
  fun missionsReordered_duringASwipe_letTheSwipeEnd() {
    showAll(THREE, selected = THREE[0])
    compose.mainClock.autoAdvance = false
    val pager = compose.onNodeWithTag(MissionSheetTestTags.PAGER)
    pager.performTouchInput {
      down(center)
      // Past the middle of the card, toward the next mission.
      moveBy(Offset(-width / 3f, 0f))
      moveBy(Offset(-width / 3f, 0f))
    }
    compose.mainClock.advanceTimeByFrame()

    // The minute tick moves the selected mission while the finger is still down.
    shownMissions = listOf(THREE[1], THREE[0], THREE[2])
    compose.mainClock.advanceTimeByFrame()
    pager.performTouchInput { up() }
    compose.mainClock.autoAdvance = true

    compose.runOnIdle { assertEquals(listOf(THREE[1]), selections) }
    compose.onNodeWithTag(MissionSheetTestTags.TITLE).assertTextEquals("Gate")
  }

  @Test
  fun nextMissionAction_goesToTheNextMissionForAScreenReader() {
    showAll(THREE, selected = THREE[1])

    pagerAction("Next mission")

    compose.runOnIdle { assertEquals(listOf(THREE[2]), selections) }
  }

  @Test
  fun previousMissionAction_goesToThePreviousMissionForAScreenReader() {
    showAll(THREE, selected = THREE[1])

    pagerAction("Previous mission")

    compose.runOnIdle { assertEquals(listOf(THREE[0]), selections) }
  }

  @Test
  fun firstMission_offersNoPreviousMissionAction() {
    showAll(THREE, selected = THREE[0])

    val actions =
        compose
            .onNodeWithTag(MissionSheetTestTags.PAGER)
            .fetchSemanticsNode()
            .config
            .getOrElse(SemanticsActions.CustomActions) { emptyList() }
            .map { it.label }
    assertEquals(listOf("Next mission"), actions)
  }

  @Test
  fun neighbour_peeksFromTheEdgeOfTheScreen() {
    // In the map's overlay, which pads its cards by 16 dp each side.
    compose.setContent {
      ShifterTheme {
        Box(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
          MissionSheet(
              THREE,
              THREE[0],
              NOON,
              onDismiss = {},
              onSelect = {},
              ZoneOffset.UTC,
              expanded = false,
              onExpandedChange = {},
          )
        }
      }
    }

    val screen = compose.onRoot().getUnclippedBoundsInRoot()
    val card = compose.onNodeWithText("Water").getUnclippedBoundsInRoot()
    val next = compose.onNodeWithText("Gate").getUnclippedBoundsInRoot()
    // The card's title sits 20 dp inside a card 24 dp from the edge; the next one peeks by 16 dp.
    assertEquals((screen.left + 44.dp).value, card.left.value, 0.5f)
    assertEquals((screen.right - 16.dp + 20.dp).value, next.left.value, 0.5f)
  }

  @Test
  fun opening_showsTheCardCompact() {
    show(DETAILED)

    compose.onNodeWithTag(MissionSheetTestTags.DETAILS).assertDoesNotExist()
    val headline = compose.onNodeWithTag(NowCardTestTags.HEADLINE).getUnclippedBoundsInRoot()
    val pill = compose.onNodeWithTag(NowCardTestTags.STATUS).getUnclippedBoundsInRoot()
    assertTrue("the pill is on the row of the headline", pill.left >= headline.right)
    compose.onNodeWithTag(MissionSheetTestTags.TITLE).assertTextEquals("Water")
    compose.onNodeWithTag(NowCardTestTags.TIME_BAR).assertIsDisplayed()
  }

  @Test
  fun tap_onTheCard_expandsItWithTheMissionsDetails() {
    show(DETAILED)

    compose.onNodeWithTag(MissionSheetTestTags.TITLE).performClick()

    compose.onNodeWithTag(MissionSheetTestTags.DETAILS).assertIsDisplayed()
    compose.onNodeWithTag(MissionSheetTestTags.PLACE).assertTextEquals("Place Bellecour")
    compose
        .onNodeWithTag(MissionSheetTestTags.STAFFING)
        .assertTextEquals("3 of 4 volunteers · Water team")
    compose
        .onNodeWithTag(MissionSheetTestTags.DESCRIPTION)
        .assertTextEquals("Fill the cups at the stand.")
    // The header stays: the details grow under it.
    compose.onNodeWithTag(MissionSheetTestTags.TITLE).assertIsDisplayed()
  }

  @Test
  fun swipeUp_expandsTheCard() {
    show(DETAILED)

    compose.onNodeWithTag(MissionSheetTestTags.SHEET).performTouchInput { swipeUp() }

    compose.onNodeWithTag(MissionSheetTestTags.DETAILS).assertIsDisplayed()
    assertEquals(0, dismissals)
  }

  @Test
  fun swipeUp_held_onAFoldedCard_growsItEvenlyFromTheFirstMove() {
    show(DETAILED)
    val sheet = compose.onNodeWithTag(MissionSheetTestTags.SHEET)
    val height = { sheet.getUnclippedBoundsInRoot().height.value }

    // Past the touch slop: the details grow from this first move, over their real height.
    sheet.performTouchInput {
      down(center)
      moveBy(Offset(0f, -40f))
    }
    val first = height()
    sheet.performTouchInput { moveBy(Offset(0f, -10f)) }
    val second = height()
    sheet.performTouchInput { moveBy(Offset(0f, -10f)) }
    val third = height()

    // Measured over a fallback height at first, the details would jump back once laid out.
    assertTrue("the card grows with the finger, from $first to $second", second > first)
    assertEquals(third - second, second - first, 0.5f)
  }

  @Test
  fun swipeDown_held_onAnExpandedCard_onlyShortensIt() {
    expanded = true
    show(DETAILED)
    val sheet = compose.onNodeWithTag(MissionSheetTestTags.SHEET)
    val open = sheet.getUnclippedBoundsInRoot().height

    // The disc of the title row comes back as the card folds: it must not make the row, and the
    // card, taller at once.
    sheet.performTouchInput {
      down(center)
      repeat(6) { moveBy(Offset(0f, 8f)) }
    }

    val folding = sheet.getUnclippedBoundsInRoot().height
    assertTrue("the card shortens as it folds, from $open to $folding", folding < open)
  }

  @Test
  fun swipeDown_onAnExpandedCard_foldsItThenClosesTheSheet() {
    expanded = true
    show(DETAILED)
    compose.onNodeWithTag(MissionSheetTestTags.DETAILS).assertIsDisplayed()

    compose.onNodeWithTag(MissionSheetTestTags.SHEET).performTouchInput { swipeDown() }

    compose.onNodeWithTag(MissionSheetTestTags.DETAILS).assertDoesNotExist()
    compose.runOnIdle { assertEquals(0, dismissals) }

    compose.onNodeWithTag(MissionSheetTestTags.SHEET).performTouchInput { swipeDown() }

    compose.runOnIdle { assertEquals(1, dismissals) }
  }

  @Test
  fun swipeSideways_keepsTheCardExpanded() {
    showAll(THREE, selected = THREE[0])
    compose.onNodeWithTag(MissionSheetTestTags.TITLE).performClick()
    compose.onNodeWithTag(MissionSheetTestTags.DETAILS).assertIsDisplayed()

    compose.onNodeWithTag(MissionSheetTestTags.PAGER).performTouchInput {
      swipeLeft(startX = centerX + width / 6, endX = centerX - width / 6)
    }

    compose.onNodeWithTag(MissionSheetTestTags.TITLE).assertTextEquals("Gate")
    compose.onNodeWithTag(MissionSheetTestTags.DETAILS).assertIsDisplayed()
    assertTrue(expanded)
  }

  @Test
  fun expandedCard_ofAMissionWithoutPlaceDescriptionOrTeam_leavesThemOut() {
    expanded = true
    show(pin(MissionPhase.LIVE, startHour = 11, endHour = 14).copy(volunteersNeeded = 1))

    compose.onNodeWithTag(MissionSheetTestTags.DETAILS).assertIsDisplayed()
    compose.onNodeWithTag(MissionSheetTestTags.PLACE).assertDoesNotExist()
    compose.onNodeWithTag(MissionSheetTestTags.DESCRIPTION).assertDoesNotExist()
    compose.onNodeWithTag(MissionSheetTestTags.STAFFING).assertTextEquals("0 of 1 volunteer")
  }

  @Test
  fun expandedCard_withoutTheStaffing_namesTheTeamAlone() {
    expanded = true
    show(DETAILED.copy(volunteersNeeded = 0))

    compose.onNodeWithTag(MissionSheetTestTags.STAFFING).assertTextEquals("Water team")
  }

  @Test
  fun expandedCard_withNeitherStaffingNorTeam_leavesTheLineOut() {
    expanded = true
    show(pin(MissionPhase.LIVE, startHour = 11, endHour = 14))

    compose.onNodeWithTag(MissionSheetTestTags.STAFFING).assertDoesNotExist()
  }

  /** Runs the pager's accessibility action [label], as TalkBack would. */
  private fun pagerAction(label: String) {
    val action =
        compose
            .onNodeWithTag(MissionSheetTestTags.PAGER)
            .fetchSemanticsNode()
            .config[SemanticsActions.CustomActions]
            .first { it.label == label }
    compose.runOnIdle { action.action() }
  }

  private fun pin(phase: MissionPhase, startHour: Long, endHour: Long) =
      named("mission-1", "Water", phase, startHour, endHour)

  private fun named(
      id: String,
      title: String,
      phase: MissionPhase,
      startHour: Long,
      endHour: Long,
  ) =
      MissionPin(
          marker = MapMarker(id, GeoPosition(46.519, 6.569), title),
          phase = phase,
          startTime = "$startHour:00",
          endTime = "$endHour:00",
          startAt = DAY.plusSeconds(startHour * 3600),
          endAt = DAY.plusSeconds(endHour * 3600),
          isAssigned = true,
      )

  private companion object {
    val DAY: Instant = Instant.parse("2026-06-01T00:00:00Z")
    val NOON: Instant = DAY.plusSeconds(12 * 3600L)

    /** More moves than the folded card has places to focus, so the focus goes round it. */
    const val FOCUS_STEPS = 6
  }

  /** A live mission with every detail of the expanded card. */
  private val DETAILED =
      pin(MissionPhase.LIVE, startHour = 11, endHour = 14)
          .copy(
              address = "Place Bellecour",
              description = "Fill the cups at the stand.",
              assigned = 3,
              volunteersNeeded = 4,
              teamName = "Water team",
          )

  private val THREE =
      listOf(
          named("mission-1", "Water", MissionPhase.LIVE, startHour = 11, endHour = 14),
          named("mission-2", "Gate", MissionPhase.NEXT, startHour = 14, endHour = 15),
          named("mission-3", "Finish", MissionPhase.UPCOMING, startHour = 16, endHour = 17),
      )
}
