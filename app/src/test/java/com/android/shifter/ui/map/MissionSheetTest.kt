// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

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
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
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

  private fun show(pin: MissionPin, now: Instant = NOON) {
    compose.setContent {
      ShifterTheme { MissionSheet(pin, now, onDismiss = { dismissals++ }, zone = ZoneOffset.UTC) }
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
  fun dragWhileSpringingBack_goesOnFromWhereTheSheetIs() {
    show(pin(MissionPhase.LIVE, startHour = 11, endHour = 14))
    val sheet = compose.onNodeWithTag(MissionSheetTestTags.SHEET)
    val rest = sheet.getUnclippedBoundsInRoot().top
    compose.mainClock.autoAdvance = false
    sheet.performTouchInput {
      swipeDown(startY = top + 10f, endY = top + 110f, durationMillis = 1_000)
    }
    // Let go: it has only started to spring back.
    compose.mainClock.advanceTimeByFrame()
    val released = sheet.getUnclippedBoundsInRoot().top - rest

    sheet.performTouchInput {
      down(center)
      moveBy(Offset(0f, viewConfiguration.touchSlop + 10f))
    }
    compose.mainClock.advanceTimeByFrame()

    // Grabbed where it was rather than jumping back to its place first.
    assertTrue(sheet.getUnclippedBoundsInRoot().top - rest > released / 2)
    sheet.performTouchInput { up() }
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

  private fun pin(phase: MissionPhase, startHour: Long, endHour: Long) =
      MissionPin(
          marker = MapMarker("mission-1", GeoPosition(46.519, 6.569), "Water"),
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
}
