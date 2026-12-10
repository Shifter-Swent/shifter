// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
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

  /** The missions and the selection shown, which a test may change afterwards. */
  private var shownMissions by mutableStateOf(emptyList<MissionPin>())
  private var shownSelected by mutableStateOf<MissionPin?>(null)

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
  fun shortPull_letsTheSheetSpringBack() {
    show(pin(MissionPhase.LIVE, startHour = 11, endHour = 14))

    val sheet = compose.onNodeWithTag(MissionSheetTestTags.SHEET)
    val rest = sheet.getUnclippedBoundsInRoot().top
    sheet.performTouchInput {
      // Past the touch slop, so the sheet follows, but well short of the distance that closes it.
      swipeDown(startY = top + 10f, endY = top + 110f, durationMillis = 1_000)
    }

    compose.runOnIdle { assertEquals(0, dismissals) }
    sheet.assertIsDisplayed()
    assertEquals(rest.value, sheet.getUnclippedBoundsInRoot().top.value, 0.5f)
  }

  @Test
  fun dismissAction_onTheHandle_closesTheSheetForAScreenReader() {
    show(pin(MissionPhase.LIVE, startHour = 11, endHour = 14))

    compose
        .onNodeWithTag(MissionSheetTestTags.HANDLE)
        .assertContentDescriptionEquals("Swipe down to close")
        .assertHasClickAction()
        .assertWidthIsAtLeast(48.dp)
        .assertHeightIsAtLeast(48.dp)
        .performSemanticsAction(SemanticsActions.Dismiss)

    compose.runOnIdle { assertEquals(1, dismissals) }
  }

  @Test
  fun clickOnTheHandle_closesTheSheetForAScreenReader() {
    show(pin(MissionPhase.LIVE, startHour = 11, endHour = 14))

    compose
        .onNodeWithTag(MissionSheetTestTags.HANDLE)
        .performSemanticsAction(SemanticsActions.OnClick)

    compose.runOnIdle { assertEquals(1, dismissals) }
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
          MissionSheet(THREE, THREE[0], NOON, onDismiss = {}, onSelect = {}, ZoneOffset.UTC)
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
  }

  private val THREE =
      listOf(
          named("mission-1", "Water", MissionPhase.LIVE, startHour = 11, endHour = 14),
          named("mission-2", "Gate", MissionPhase.NEXT, startHour = 14, endHour = 15),
          named("mission-3", "Finish", MissionPhase.UPCOMING, startHour = 16, endHour = 17),
      )
}
