// Co-authored-by: Codex <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Codex (GPT-6) <noreply@openai.com>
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

/** The location step describes how to place the event on the map (#1079). */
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
            shifts = ShiftSelectionUiState(),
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
