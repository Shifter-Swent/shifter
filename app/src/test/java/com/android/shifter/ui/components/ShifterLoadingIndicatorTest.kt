// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShifterLoadingIndicatorTest {

  @get:Rule val compose = createComposeRule()

  @Test
  fun shifterLoadingIndicator_byDefault_isA48DpSpinnerReadAsLoading() {
    compose.setContent {
      ShifterTheme { ShifterLoadingIndicator(modifier = Modifier.testTag(TAG)) }
    }

    compose
        .onNodeWithTag(TAG)
        .assert(isIndeterminateSpinner)
        .assertContentDescriptionEquals("Loading")
        .assertWidthIsEqualTo(48.dp)
        .assertHeightIsEqualTo(48.dp)
  }

  @Test
  fun shifterLoadingIndicator_small_is24Dp() {
    compose.setContent {
      ShifterTheme {
        ShifterLoadingIndicator(
            modifier = Modifier.testTag(TAG),
            size = ShifterLoadingIndicatorDefaults.SmallSize,
        )
      }
    }

    compose.onNodeWithTag(TAG).assertWidthIsEqualTo(24.dp).assertHeightIsEqualTo(24.dp)
  }

  @Test
  fun shifterLoadingIndicator_withADescription_isReadWithIt() {
    compose.setContent {
      ShifterTheme {
        ShifterLoadingIndicator(modifier = Modifier.testTag(TAG), contentDescription = "Saving")
      }
    }

    compose
        .onNodeWithTag(TAG)
        .assert(isIndeterminateSpinner)
        .assertContentDescriptionEquals("Saving")
  }

  @Test
  fun shifterLoadingIndicator_withoutADescription_isASpinnerWithNone() {
    compose.setContent {
      ShifterTheme {
        ShifterLoadingIndicator(modifier = Modifier.testTag(TAG), contentDescription = null)
      }
    }

    compose
        .onNodeWithTag(TAG)
        .assert(isIndeterminateSpinner)
        .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
  }

  @Test
  fun shifterLoadingIndicator_withNoArgument_isFoundByItsDescription() {
    compose.setContent { ShifterTheme { ShifterLoadingIndicator() } }

    compose
        .onNodeWithContentDescription("Loading")
        .assert(isIndeterminateSpinner)
        .assertWidthIsEqualTo(48.dp)
  }

  @Test
  fun shifterLoadingIndicator_withAColor_isStillTheSameSpinner() {
    compose.setContent {
      ShifterTheme {
        ShifterLoadingIndicator(
            modifier = Modifier.testTag(TAG),
            color = MaterialTheme.colorScheme.onPrimary,
        )
      }
    }

    compose
        .onNodeWithTag(TAG)
        .assert(isIndeterminateSpinner)
        .assertContentDescriptionEquals("Loading")
  }

  @Test
  fun formPrimaryButton_whileLoading_showsTheSmallIndicatorReadAsLoading() {
    compose.setContent {
      ShifterTheme {
        FormPrimaryButton(
            text = "Save",
            onClick = {},
            testTag = "button",
            isLoading = true,
            loadingIndicatorTestTag = TAG,
        )
      }
    }

    compose
        .onNodeWithTag(TAG, useUnmergedTree = true)
        .assert(isIndeterminateSpinner)
        .assertContentDescriptionEquals("Loading")
        .assertWidthIsEqualTo(24.dp)
  }

  private companion object {
    const val TAG = "indicator"
  }
}
