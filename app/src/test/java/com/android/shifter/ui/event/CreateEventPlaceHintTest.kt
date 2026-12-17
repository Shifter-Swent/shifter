// Co-authored-by: Codex <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.components.rememberStepFlowSheetState
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The hint under "Choose on the map" of the location step of [CreateEventFlowContent] (#1079): in
 * plain words, and short, rather than refer to coordinates the user never sees.
 */
@RunWith(AndroidJUnit4::class)
class CreateEventPlaceHintTest {

  @get:Rule val compose = createComposeRule()

  @Test
  fun placeHint_saysToPickThePlaceOnTheMap() {
    compose.setContent {
      ShifterTheme {
        CreateEventFlowContent(
            step = CreateEventStep.LOCATION,
            state = CreateEventUiState(),
            actions = CreateEventActions(),
            flowActions = CreateEventFlowActions(),
            sheetState = rememberStepFlowSheetState(),
            placePicker = { _, _, modifier -> Box(modifier) },
        )
      }
    }

    compose
        .onNodeWithTag(CreateEventScreenTestTags.LOCATION_RULE)
        .performScrollTo()
        .assertTextEquals("Optional. Pick the place on the map.")
  }
}
