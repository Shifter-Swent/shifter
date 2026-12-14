// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StepDotsTest {

  @get:Rule val compose = createComposeRule()

  private val isPoliteLiveRegion =
      SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

  @Test
  fun stepDots_readAsTheirDescriptionAlone() {
    compose.setContent {
      ShifterTheme { StepDots(count = 5, current = 1, description = "Page 2 of 5") }
    }

    // The row is the only node with something to say: the dots themselves say nothing to TalkBack.
    compose
        .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription))
        .assertCountEquals(1)
    compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).assertCountEquals(0)
    compose.onNodeWithContentDescription("Page 2 of 5").assertExists()
  }

  @Test
  fun stepDots_whenTheStepChanges_holdTheNewDescriptionInTheLiveRegion() {
    var current by mutableIntStateOf(0)
    compose.setContent {
      ShifterTheme {
        StepDots(count = 3, current = current, description = "Step ${current + 1} of 3")
      }
    }
    compose.onNodeWithContentDescription("Step 1 of 3").assert(isPoliteLiveRegion)

    current = 2
    compose.waitForIdle()

    // TalkBack says a polite live region again when its description changes: the row keeps being
    // that region, and now holds the new step alone, which is what a test can observe of it.
    compose.onAllNodesWithContentDescription("Step 1 of 3").assertCountEquals(0)
    compose.onAllNodesWithContentDescription("Step 3 of 3").assertCountEquals(1)
    compose.onNodeWithContentDescription("Step 3 of 3").assert(isPoliteLiveRegion)
  }
}
