// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.event.JoinCode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What TalkBack reads of the join code field (#346): the code as one value with its progress, and
 * none of the boxes that show its characters one by one.
 */
@RunWith(AndroidJUnit4::class)
class JoinCodeFieldAccessibilityTest {
  @get:Rule val compose = createComposeRule()

  private fun setCode(joinCode: String) {
    compose.setContent {
      JoinEventContent(
          uiState = JoinEventUiState(joinCode = joinCode),
          onJoinCodeChange = {},
          onFindEvent = {},
          onBack = {},
          onLeave = {},
          onTeamSelected = {},
          onApply = {},
      )
    }
  }

  private fun field() = compose.onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD)

  private fun progress(typed: Int) =
      SemanticsMatcher.expectValue(
          SemanticsProperties.StateDescription,
          "$typed of ${JoinCode.LENGTH} characters",
      )

  @Test
  fun codeField_partlyTyped_announcesItsProgress() {
    setCode("ABC")

    field().assertContentDescriptionEquals("Join code").assert(progress(3))
  }

  @Test
  fun codeField_empty_announcesNoCharacterTyped() {
    setCode("")

    field().assert(progress(0))
  }

  @Test
  fun codeBoxes_areHiddenFromAccessibility() {
    setCode("AB")

    val hidden = SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility)
    repeat(JoinCode.LENGTH) { index ->
      compose
          .onNodeWithTag(JoinEventScreenTestTags.codeBox(index), useUnmergedTree = true)
          .assert(hasAnyAncestor(hidden))
    }
  }
}
