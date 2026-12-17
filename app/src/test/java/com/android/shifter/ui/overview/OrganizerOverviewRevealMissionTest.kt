// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.overview

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.components.days.DayStripTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Showing the mission of a notification in [OrganizerOverviewContent]. */
@RunWith(AndroidJUnit4::class)
class OrganizerOverviewRevealMissionTest {

  @get:Rule val compose = createComposeRule()

  private val now = Instant.parse("2027-06-19T08:00:00Z")
  private val tomorrow = LocalDate.of(2027, 6, 20)

  // One mission today, and tomorrow enough of them for the last to be below the fold.
  private val today = mission("today", now.plus(Duration.ofHours(2)))
  private val tomorrowMissions =
      (0 until 12).map {
        mission("tomorrow-$it", now.plus(Duration.ofDays(1)).plus(Duration.ofMinutes(it * 30L)))
      }
  private val last = tomorrowMissions.last()
  private val state =
      OrganizerOverviewUiState(
          isLoading = false,
          missions = listOf(today) + tomorrowMissions,
          eventPeriod = now..now.plus(Duration.ofDays(2)),
      )

  private fun mission(id: String, startAt: Instant) =
      OverviewMission(
          id = id,
          title = id,
          teamId = null,
          isCompleted = false,
          startAt = startAt,
          endAt = startAt.plus(Duration.ofHours(1)),
      )

  private fun show(
      state: OrganizerOverviewUiState,
      onMissionRevealed: () -> Unit = {},
      onAssign: (String) -> Unit = {},
  ) {
    compose.setContent {
      ShifterTheme {
        OrganizerOverviewContent(
            state,
            OrganizerOverviewActions(onMissionRevealed = onMissionRevealed, onAssign = onAssign),
            now = now,
            zone = ZoneOffset.UTC,
        )
      }
    }
  }

  @Test
  fun revealMission_onAnotherDay_showsThatDayAndBringsItIntoView() {
    var revealed = 0
    show(state.copy(revealMissionId = last.id), onMissionRevealed = { revealed++ })

    compose.onNodeWithTag(DayStripTestTags.day(tomorrow)).assertIsSelected()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.mission(last.id)).assertIsDisplayed()
    assertEquals(1, revealed)
  }

  @Test
  fun revealMission_belowTheFold_leavesItsAssignClearOfAddMission() {
    val opened = mutableListOf<String>()
    show(state.copy(revealMissionId = last.id), onAssign = { opened += it })

    // Tapped where it was brought, without scrolling: the floating Add mission is not over it.
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.assignButton(last.id)).performClick()

    compose.runOnIdle { assertEquals(listOf(last.id), opened) }
  }

  @Test
  fun revealMission_onTheDayShown_leavesItsAssignClearOfAddMission() {
    // Revealed as the page first opens, before any card has been laid out.
    val todays = (0 until 12).map { mission("today-$it", now.plus(Duration.ofMinutes(it * 30L))) }
    val opened = mutableListOf<String>()
    show(
        state.copy(missions = todays, revealMissionId = todays.last().id),
        onAssign = { opened += it },
    )

    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.assignButton(todays.last().id))
        .performClick()

    compose.runOnIdle { assertEquals(listOf(todays.last().id), opened) }
  }

  @Test
  fun noMissionToReveal_opensOnToday() {
    var revealed = 0
    show(state, onMissionRevealed = { revealed++ })

    compose.onNodeWithTag(DayStripTestTags.day(LocalDate.of(2027, 6, 19))).assertIsSelected()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.mission(today.id)).assertIsDisplayed()
    assertEquals(0, revealed)
  }
}
