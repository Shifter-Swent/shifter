// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TeamFilterMenuTest {

  @get:Rule val compose = createComposeRule()

  @Test
  fun teamFilterMenu_withATeamPickedThatTheTeamsDoNotList_saysOneIsPicked() {
    compose.setContent {
      ShifterTheme {
        TeamFilterMenu(
            teams = listOf("logistics" to "Logistics"),
            selectedTeamId = "bar",
            onSelectTeam = {},
            allTestTag = "all",
            teamTestTag = { it },
        )
      }
    }

    compose.onNodeWithTag(TeamFilterMenuTestTags.MENU).assertTextEquals("Selected team")
  }
}
