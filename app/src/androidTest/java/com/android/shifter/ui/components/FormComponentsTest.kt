// Co-authored-by: OpenAI Codex (GPT-6) <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasImeAction
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.ImeAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FormComponentsTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun formTextField_showsLabelAndReportsInput() {
    composeTestRule.setContent {
      ShifterTheme {
        var value by remember { mutableStateOf("") }
        FormTextField(
            value = value,
            onValueChange = { value = it },
            label = "Title",
            enabled = true,
            testTag = FIELD,
        )
      }
    }

    composeTestRule.onNodeWithText("Title").assertIsDisplayed()
    composeTestRule.onNodeWithTag(FIELD).performTextInput("Food drive")

    composeTestRule.onNodeWithTag(FIELD).assertTextContains("Food drive")
  }

  @Test
  fun formTextField_showsSupportingTextAndCanBeDisabled() {
    composeTestRule.setContent {
      ShifterTheme {
        FormTextField(
            value = "",
            onValueChange = {},
            label = "Title",
            enabled = false,
            testTag = FIELD,
            supportingText = { Text("Required") },
        )
      }
    }

    composeTestRule.onNodeWithText("Required").assertIsDisplayed()
    composeTestRule.onNodeWithTag(FIELD).assertIsNotEnabled()
  }

  @Test
  fun formTextField_withAnError_replacesSupportAndAnnouncesTheMessage() {
    composeTestRule.setContent {
      ShifterTheme {
        FormTextField(
            value = "Food drive",
            onValueChange = {},
            label = "Title",
            enabled = true,
            testTag = FIELD,
            supportingText = { Text("Name of the event") },
            error = "Title is too long",
        )
      }
    }

    composeTestRule.onNodeWithText("Name of the event").assertDoesNotExist()
    composeTestRule.onNodeWithText("Title is too long", useUnmergedTree = true).assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(FormErrorTestTags.icon(FIELD), useUnmergedTree = true)
        .assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(FIELD)
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "Title is too long"))
        .assertTextEquals("Food drive")
  }

  @Test
  fun formTextField_byDefault_showsNextOnASingleLine() {
    composeTestRule.setContent {
      ShifterTheme {
        FormTextField(
            value = "",
            onValueChange = {},
            label = "Title",
            enabled = true,
            testTag = FIELD,
        )
      }
    }

    composeTestRule.onNodeWithTag(FIELD).assert(hasImeAction(ImeAction.Next))
  }

  @Test
  fun formTextField_withAnImeAction_showsItAndRunsIt() {
    var actions = 0
    composeTestRule.setContent {
      ShifterTheme {
        FormTextField(
            value = "",
            onValueChange = {},
            label = "Address",
            enabled = true,
            testTag = FIELD,
            imeAction = ImeAction.Done,
            onImeAction = { actions++ },
        )
      }
    }

    composeTestRule
        .onNodeWithTag(FIELD)
        .assert(hasImeAction(ImeAction.Done))
        .performClick()
        .performImeAction()

    assertEquals(1, actions)
  }

  @Test
  fun formPrimaryButton_showsTextAndCallsOnClick() {
    var clicks = 0
    composeTestRule.setContent {
      ShifterTheme { FormPrimaryButton(text = "Save", onClick = { clicks++ }, testTag = BUTTON) }
    }

    composeTestRule.onNodeWithTag(BUTTON).assertIsEnabled().performClick()

    composeTestRule.onNodeWithText("Save").assertIsDisplayed()
    assertEquals(1, clicks)
  }

  @Test
  fun formPrimaryButton_whileLoading_showsIndicatorInsteadOfText() {
    composeTestRule.setContent {
      ShifterTheme {
        FormPrimaryButton(
            text = "Save",
            onClick = {},
            testTag = BUTTON,
            enabled = false,
            isLoading = true,
            loadingIndicatorTestTag = LOADING,
        )
      }
    }

    composeTestRule.onNodeWithTag(LOADING, useUnmergedTree = true).assertIsDisplayed()
    composeTestRule.onNodeWithText("Save").assertDoesNotExist()
    composeTestRule.onNodeWithTag(BUTTON).assertIsNotEnabled()
  }

  @Test
  fun formPrimaryButton_whileLoadingWithoutTag_showsUntaggedIndicator() {
    composeTestRule.setContent {
      ShifterTheme {
        FormPrimaryButton(text = "Save", onClick = {}, testTag = BUTTON, isLoading = true)
      }
    }

    composeTestRule
        .onNode(
            hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate),
            useUnmergedTree = true,
        )
        .assertIsDisplayed()
    composeTestRule.onNodeWithTag("", useUnmergedTree = true).assertDoesNotExist()
  }

  private companion object {
    const val FIELD = "field"
    const val BUTTON = "button"
    const val LOADING = "loading"
  }
}
