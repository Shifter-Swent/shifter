// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.mission

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.LocalDateTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The hint under "Choose on the map" of [AddMissionContent] (#1079): it says what the place is for
 * (the map and the automatic check-in) and the team rule, which an address alone also brings, in
 * plain words, rather than refer to coordinates the user never sees.
 */
@RunWith(AndroidJUnit4::class)
class AddMissionPlaceHintTest {

  @get:Rule val compose = createComposeRule()

  private val start = LocalDateTime.of(2027, 6, 20, 10, 0)
  private val loaded =
      AddMissionUiState(
          event =
              EventPeriod(
                  title = "Local Food Drive",
                  start = start,
                  end = start.plusHours(8),
              ),
          isLoadingEvent = false,
      )

  @Test
  fun placeHint_saysWhatThePlaceIsForAndTheTeamRule() {
    compose.setContent {
      ShifterTheme {
        AddMissionContent(loaded, AddMissionActions(), remember { SnackbarHostState() })
      }
    }

    compose
        .onNodeWithText(
            "Optional. Pick the place on the map to show the mission there and let volunteers " +
                "check in on their own. A team can't be in two places at once: its missions " +
                "with a place or an address can't overlap in time."
        )
        .performScrollTo()
        .assertIsDisplayed()
  }
}
