// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.navigation.NavigationTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
class ShifterTopBarTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val title
    get() = composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE)

  private val backButton
    get() = composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON)

  private fun setBar(text: String = "Title", onBack: () -> Unit = {}) {
    composeTestRule.setContent {
      ShifterTheme {
        ShifterTopBar(title = text, onBack = onBack, modifier = Modifier.testTag(BAR))
      }
    }
  }

  private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
    val results = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
    return results.single()
  }

  @Test
  fun shifterTopBar_showsTheTitle() {
    setBar(text = "Create an event")

    title.assertTextEquals("Create an event")
  }

  @Test
  fun shifterTopBar_marksTheTitleAsAHeading() {
    setBar()

    title.assert(isHeading())
  }

  @Test
  fun shifterTopBar_callsOnBack() {
    var backCalls = 0
    setBar(onBack = { backCalls++ })

    backButton.performClick()

    assertEquals(1, backCalls)
  }

  @Test
  fun shifterTopBar_hasTheHeightOfItsBubblesAndTheirMargins() {
    setBar()

    composeTestRule.onNodeWithTag(BAR).assertHeightIsEqualTo(BAR_HEIGHT)
  }

  @Test
  fun shifterTopBar_centersTheTitle() {
    setBar()

    val bar = composeTestRule.onNodeWithTag(BAR).getUnclippedBoundsInRoot()
    val text = title.getUnclippedBoundsInRoot()
    assertEquals((bar.left + bar.right).value, (text.left + text.right).value, 0.5f)
  }

  // Robolectric's default graphics mode lays no text out, so it would never report an ellipsis.
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  @Test
  fun shifterTopBar_withALongTitle_staysOnOneLineAndEllipsizes() {
    setBar(text = LONG_TITLE)

    val layout = title.textLayout()
    assertEquals(1, layout.lineCount)
    assertTrue(layout.isLineEllipsized(0))
    composeTestRule.onNodeWithTag(BAR).assertHeightIsEqualTo(BAR_HEIGHT)
  }

  @Test
  fun shifterTopBar_withALongTitle_doesNotCoverTheBackButton() {
    setBar(text = LONG_TITLE)

    assertTrue(title.getUnclippedBoundsInRoot().left >= backButton.getUnclippedBoundsInRoot().right)
    backButton.performClick()
  }

  @Test
  fun shifterTopBar_withALongTitle_staysClearOfTheBackBubble() {
    setBar(text = LONG_TITLE)

    val bar = composeTestRule.onNodeWithTag(BAR).getUnclippedBoundsInRoot()
    // The back bubble takes 48 dp at 16 dp from the left edge.
    assertTrue(title.getUnclippedBoundsInRoot().left >= bar.left + 64.dp)
  }

  @Test
  fun shifterTopBar_withALongTitle_doesNotCoverTheIndicatorRoom() {
    setBar(text = LONG_TITLE)

    val bar = composeTestRule.onNodeWithTag(BAR).getUnclippedBoundsInRoot()
    // The location indicator takes 48 dp at 16 dp from the right edge.
    assertTrue(title.getUnclippedBoundsInRoot().right <= bar.right - 64.dp)
  }

  @Test
  fun shifterTopBar_withABackIcon_showsItAndCallsOnBack() {
    var backCalls = 0
    composeTestRule.setContent {
      ShifterTheme {
        ShifterTopBar(
            title = "Lakeside",
            onBack = { backCalls++ },
            back = BackTarget(Icons.Filled.Menu, BACK_TO_EVENTS),
        )
      }
    }

    // The icon replaces the chevron and its circle, and says where back leads.
    composeTestRule
        .onNodeWithTag(BackButtonTestTags.CIRCLE, useUnmergedTree = true)
        .assertDoesNotExist()
    backButton.assertContentDescriptionEquals(BACK_TO_EVENTS)
    backButton.performClick()

    assertEquals(1, backCalls)
    title.assertTextEquals("Lakeside")
  }

  @Test
  fun shifterTopBar_withoutAMenu_hasNoTitleButton() {
    setBar()

    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE_BUTTON).assertDoesNotExist()
  }

  @Test
  fun shifterTopBar_withAMenu_togglesItFromTheTitle() {
    var expanded by mutableStateOf(false)
    composeTestRule.setContent {
      ShifterTheme {
        ShifterTopBar(
            title = "Lakeside",
            onBack = {},
            menu =
                TitleMenu(
                    expanded = expanded,
                    label = if (expanded) "Close" else "Open",
                    onToggle = { expanded = !expanded },
                ),
        )
      }
    }
    val pill = composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE_BUTTON)

    pill.assertHasClickAction().assertContentDescriptionEquals("Open")
    pill.performClick()

    assertTrue(expanded)
    pill.assertContentDescriptionEquals("Close")
    // The title stays a heading of its own, centered on the bar.
    title.assertTextEquals("Lakeside").assert(isHeading())
    pill.performClick()
    assertFalse(expanded)
  }

  // Without native graphics, Robolectric measures no text, so the title would never be long.
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  @Test
  fun shifterTopBar_withAMenuAndALongTitle_keepsTheChevronInThePill() {
    composeTestRule.setContent {
      ShifterTheme {
        ShifterTopBar(
            title = LONG_TITLE,
            onBack = {},
            modifier = Modifier.testTag(BAR),
            menu = TitleMenu(expanded = false, label = "Open", onToggle = {}),
        )
      }
    }

    val bar = composeTestRule.onNodeWithTag(BAR).getUnclippedBoundsInRoot()
    val pill =
        composeTestRule
            .onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE_BUTTON)
            .getUnclippedBoundsInRoot()
    // The title gives way to the chevron rather than pushing it out of the pill.
    assertTrue(title.getUnclippedBoundsInRoot().right < pill.right)
    assertTrue(pill.right <= bar.right - 64.dp)
    composeTestRule.onNodeWithTag(BAR).assertHeightIsEqualTo(BAR_HEIGHT)
  }

  @Test
  fun shifterTopBarSpace_takesTheHeightOfTheBar() {
    composeTestRule.setContent {
      ShifterTheme {
        Column {
          ShifterTopBarSpace(modifier = Modifier.testTag(SPACE))
          // Without a modifier, it keeps the same room.
          Box(Modifier.testTag(PLAIN_SPACE)) { ShifterTopBarSpace() }
        }
      }
    }

    composeTestRule.onNodeWithTag(SPACE).assertHeightIsEqualTo(BAR_HEIGHT)
    composeTestRule.onNodeWithTag(PLAIN_SPACE).assertHeightIsEqualTo(BAR_HEIGHT)
  }

  @Test
  fun backBubble_callsOnBackFromTheChevron() {
    var backCalls = 0
    composeTestRule.setContent { ShifterTheme { BackBubble(onBack = { backCalls++ }) } }

    composeTestRule.onNodeWithTag(BackButtonTestTags.CIRCLE, useUnmergedTree = true).assertExists()
    backButton.performClick()

    assertEquals(1, backCalls)
  }

  private companion object {
    const val BAR = "bar"
    const val SPACE = "space"
    const val PLAIN_SPACE = "plainSpace"
    const val BACK_TO_EVENTS = "Back to events"
    // 48 dp bubbles with 12 dp above and below; the test draws no status bar.
    val BAR_HEIGHT = 72.dp
    val LONG_TITLE = "A very long event title ".repeat(10)
  }
}
