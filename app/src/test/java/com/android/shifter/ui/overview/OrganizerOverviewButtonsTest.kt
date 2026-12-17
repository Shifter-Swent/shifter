// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
// Co-authored-by: Codex (GPT-6) <noreply@openai.com>
package com.swent.shifter.ui.overview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The action row and floating Add mission button of the organizer's Overview. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w320dp-h480dp")
class OrganizerOverviewButtonsTest {

  @get:Rule val compose = createComposeRule()

  /** The Overview at [fontScale], padded by the 16 dp `PlaceholderPage` gives the tab. */
  private fun show(fontScale: Float, missions: List<OverviewMission> = emptyList()) {
    compose.setContent {
      val density = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
        ShifterTheme {
          Box(Modifier.padding(16.dp)) {
            OrganizerOverviewContent(
                OrganizerOverviewUiState(isLoading = false, missions = missions),
                OrganizerOverviewActions(),
                now = Instant.EPOCH,
                zone = ZoneOffset.UTC,
            )
          }
        }
      }
    }
  }

  private fun boundsOf(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()

  @Test
  fun actions_onANarrowScreen_shareOneRow() {
    show(fontScale = 1f)

    val teams = boundsOf(TEAMS)
    val shifts = boundsOf(SHIFTS)
    val schedule = boundsOf(SCHEDULE)
    assertEquals(teams.top, shifts.top)
    assertEquals(teams.top, schedule.top)
    assertTrue(teams.right < shifts.left && shifts.right < schedule.left)
    assertTrue(teams.height >= 48.dp)
  }

  // Robolectric's default graphics mode lays no text out, so it would never report a cut label.
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  @Test
  fun buttons_withLargerFonts_growTogetherRatherThanCuttingTheirLabels() {
    show(fontScale = 1.3f)

    listOf("Manage teams", "Shifts", "Generate schedule").forEach { label ->
      val layouts = mutableListOf<TextLayoutResult>()
      compose.onNodeWithText(label, useUnmergedTree = true).performSemanticsAction(
          SemanticsActions.GetTextLayoutResult
      ) {
        it(layouts)
      }
      assertFalse("the label is cut off: $label", layouts.single().hasVisualOverflow)
    }
    assertEquals(boundsOf(TEAMS).height, boundsOf(SHIFTS).height)
    assertEquals(boundsOf(TEAMS).height, boundsOf(SCHEDULE).height)
  }

  @Test
  fun addMission_whenScrolling_staysInTheCornerWithRoomForTheLastMission() {
    val missions =
        List(8) { index ->
          OverviewMission(
              id = "mission-$index",
              title = "Mission $index",
              teamId = null,
              isCompleted = false,
              startAt = Instant.EPOCH,
              endAt = Instant.EPOCH + Duration.ofHours(1),
          )
        }
    show(fontScale = 1f, missions = missions)
    val screen = boundsOf(OrganizerOverviewScreenTestTags.SCREEN)
    val beforeScroll = boundsOf(ADD_MISSION)
    assertEquals(screen.right, beforeScroll.right)
    assertEquals(12.dp, screen.bottom - beforeScroll.bottom)

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.SCREEN).performSemanticsAction(
        SemanticsActions.ScrollBy
    ) {
      it(0f, 10_000f)
    }

    val lastMission = OrganizerOverviewScreenTestTags.mission(missions.last().id)
    compose.onNodeWithTag(lastMission).assertIsDisplayed()
    assertEquals(beforeScroll, boundsOf(ADD_MISSION))
    assertTrue(boundsOf(lastMission).bottom < beforeScroll.top)
  }

  private companion object {
    const val TEAMS = OrganizerOverviewScreenTestTags.MANAGE_TEAMS_BUTTON
    const val SHIFTS = OrganizerOverviewScreenTestTags.SHIFTS_BUTTON
    const val SCHEDULE = OrganizerOverviewScreenTestTags.GENERATE_SCHEDULE_BUTTON
    const val ADD_MISSION = OrganizerOverviewScreenTestTags.ADD_MISSION_BUTTON
  }
}
