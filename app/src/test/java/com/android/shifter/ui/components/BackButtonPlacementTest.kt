// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.event.JoinEventContent
import com.swent.shifter.ui.event.JoinEventUiState
import com.swent.shifter.ui.settings.SettingsScreen
import com.swent.shifter.ui.settings.SettingsUiState
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The circle of the back button starts 20 dp from the edge, 4 dp inside its bubble at 16 dp,
 * whatever the screen drawing it.
 */
@RunWith(AndroidJUnit4::class)
class BackButtonPlacementTest {

  @get:Rule val composeTestRule = createComposeRule()

  private fun assertCircleStartsAt20Dp() {
    composeTestRule
        .onNodeWithTag(BackButtonTestTags.CIRCLE, useUnmergedTree = true)
        .assertLeftPositionInRootIsEqualTo(20.dp)
  }

  @Test
  fun shifterTopBar_placesTheCircleAt20Dp() {
    composeTestRule.setContent { ShifterTheme { ShifterTopBar(title = "Title", onBack = {}) } }

    assertCircleStartsAt20Dp()
  }

  @Test
  fun settingsScreen_placesTheCircleAt20Dp() {
    composeTestRule.setContent {
      ShifterTheme {
        SettingsScreen(
            state = SettingsUiState(),
            onBack = {},
            onChangeMode = {},
            onSignOut = {},
            onReplayTutorial = {},
        )
      }
    }

    assertCircleStartsAt20Dp()
  }

  @Test
  fun joinEventCodeStep_placesTheCircleWhereTheTopBarDoes() {
    composeTestRule.setContent {
      ShifterTheme {
        JoinEventContent(
            uiState = JoinEventUiState(),
            onJoinCodeChange = {},
            onFindEvent = {},
            onBack = {},
            onLeave = {},
            onTeamSelected = {},
            onApply = {},
        )
      }
    }

    assertCircleStartsAt20Dp()
    // 12 dp above the bubble of the bar, plus 4 dp around the circle.
    composeTestRule
        .onNodeWithTag(BackButtonTestTags.CIRCLE, useUnmergedTree = true)
        .assertTopPositionInRootIsEqualTo(16.dp)
  }
}
