// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SwipeDownSheetTest {
  @get:Rule val compose = createComposeRule()

  private var dismissals = 0

  /** Whether the foldable sheet is expanded, as the screen keeps it. */
  private var expanded by mutableStateOf(false)

  /** Each change the foldable sheet asked for, in order. */
  private val changes = mutableListOf<Boolean>()

  /** The expansion the foldable sheet gave its content, as last composed. */
  private var shownExpansion: SheetExpansion? = null

  /**
   * Shows a sheet that folds, starting [expanded] or not, kept by the test as a screen would: a
   * header always shown, and details of [DETAILS_HEIGHT] revealed as far as the sheet is expanded.
   */
  private fun showFoldable(startExpanded: Boolean = false) {
    expanded = startExpanded
    compose.setContent {
      ShifterTheme {
        SwipeDownSheet(
            onDismiss = { dismissals++ },
            handleTag = HANDLE,
            modifier = Modifier.testTag(SHEET),
            expanded = expanded,
            onExpandedChange = {
              changes += it
              expanded = it
            },
        ) { expansion ->
          shownExpansion = expansion
          Box(Modifier.height(160.dp)) { Text("Card") }
          Box(
              // Tagged outside the reveal, so its bounds are the part revealed.
              Modifier.testTag(DETAILS)
                  .revealedBy(expansion, measures = true)
                  .height(DETAILS_HEIGHT)
          )
        }
      }
    }
  }

  private fun show() {
    compose.setContent {
      ShifterTheme {
        SwipeDownSheet(
            onDismiss = { dismissals++ },
            handleTag = HANDLE,
            modifier = Modifier.testTag(SHEET),
        ) {
          Box(Modifier.height(160.dp)) { Text("Card") }
        }
      }
    }
  }

  @Test
  fun content_isShownUnderTheHandle() {
    show()

    compose.onNodeWithText("Card").assertIsDisplayed()
    val handle = compose.onNodeWithTag(HANDLE).getUnclippedBoundsInRoot()
    val content = compose.onNodeWithText("Card").getUnclippedBoundsInRoot()
    assertTrue("the handle is above the content", handle.bottom <= content.top)
  }

  @Test
  fun swipeDown_closesTheSheet() {
    show()

    compose.onNodeWithTag(SHEET).performTouchInput { swipeDown() }

    compose.runOnIdle { assertEquals(1, dismissals) }
  }

  @Test
  fun shortPull_letsTheSheetSpringBack() {
    show()

    val sheet = compose.onNodeWithTag(SHEET)
    val rest = sheet.getUnclippedBoundsInRoot().top
    sheet.performTouchInput {
      // Past the touch slop, so the sheet follows, but well short of the distance that closes it.
      swipeDown(startY = top + 10f, endY = top + 110f, durationMillis = 1_000)
    }

    compose.runOnIdle { assertEquals(0, dismissals) }
    sheet.assertIsDisplayed()
    assertEquals(rest.value, sheet.getUnclippedBoundsInRoot().top.value, 0.5f)
  }

  @Test
  fun dismissAction_onTheHandle_closesTheSheetForAScreenReader() {
    show()

    compose
        .onNodeWithTag(HANDLE)
        .assertContentDescriptionEquals("Swipe down to close")
        .assertHasClickAction()
        .assertWidthIsAtLeast(48.dp)
        .assertHeightIsAtLeast(48.dp)
        .performSemanticsAction(SemanticsActions.Dismiss)

    compose.runOnIdle { assertEquals(1, dismissals) }
  }

  @Test
  fun clickOnTheHandle_closesTheSheetForAScreenReader() {
    show()

    compose.onNodeWithTag(HANDLE).performSemanticsAction(SemanticsActions.OnClick)

    compose.runOnIdle { assertEquals(1, dismissals) }
  }

  @Test
  fun swipeUp_onAFoldedSheet_expandsIt() {
    showFoldable()

    compose.onNodeWithTag(SHEET).performTouchInput { swipeUp() }

    compose.runOnIdle {
      assertEquals(listOf(true), changes)
      assertEquals(0, dismissals)
    }
  }

  @Test
  fun swipeUp_held_growsTheDetailsWithTheFinger() {
    showFoldable()
    val moved = with(compose.density) { SHORT_MOVE_PX.toDp() }

    compose.onNodeWithTag(SHEET).performTouchInput { moveFromCenter(-SHORT_MOVE_PX) }

    val shown = detailsHeight()
    assertTrue("the details grow under the finger, to $shown", shown > 0.dp)
    assertTrue("no more than the finger went, $shown of $moved", shown <= moved)
    compose.runOnIdle { assertTrue("nothing is decided before the release", changes.isEmpty()) }
  }

  @Test
  fun swipeUp_releasedPastHalfTheDetails_expandsAndSettlesOpen() {
    showFoldable()

    compose.onNodeWithTag(SHEET).performTouchInput {
      moveFromCenter(-LONG_MOVE_PX)
      up()
    }

    compose.runOnIdle { assertEquals(listOf(true), changes) }
    assertEquals(DETAILS_HEIGHT.value, detailsHeight().value, 0.5f)
  }

  @Test
  fun swipeUp_releasedEarlyAndSlowly_settlesFolded() {
    showFoldable()

    compose.onNodeWithTag(SHEET).performTouchInput {
      moveFromCenter(-SHORT_MOVE_PX, stepMillis = SLOW_STEP_MILLIS)
      up()
    }

    compose.runOnIdle { assertTrue(changes.isEmpty()) }
    assertEquals(0f, detailsHeight().value, 0.5f)
  }

  @Test
  fun swipeDown_held_onAnExpandedSheet_shrinksTheDetailsWithTheFinger() {
    showFoldable(startExpanded = true)

    compose.onNodeWithTag(SHEET).performTouchInput { moveFromCenter(SHORT_MOVE_PX) }

    val shown = detailsHeight()
    assertTrue("the details shrink under the finger, to $shown", shown < DETAILS_HEIGHT)
    assertTrue("only by what the finger went, to $shown", shown > 0.dp)
  }

  @Test
  fun swipeUp_pastTheDetails_raisesTheCardHeldBack() {
    showFoldable(startExpanded = true)
    // The handle, as the sheet's tag is outside the offset that moves the card.
    val handle = compose.onNodeWithTag(HANDLE)
    val rest = handle.getUnclippedBoundsInRoot().top
    val moved = with(compose.density) { LONG_MOVE_PX.toDp() }

    compose.onNodeWithTag(SHEET).performTouchInput { moveFromCenter(-LONG_MOVE_PX) }

    val rise = rest - handle.getUnclippedBoundsInRoot().top
    assertTrue("the card rises past its details, by $rise", rise > 0.dp)
    assertTrue("held back, by $rise of $moved", rise < moved / 2)

    compose.onNodeWithTag(SHEET).performTouchInput { up() }

    assertEquals(rest.value, handle.getUnclippedBoundsInRoot().top.value, 0.5f)
    assertEquals(DETAILS_HEIGHT.value, detailsHeight().value, 0.5f)
  }

  @Test
  fun swipeDown_onAnExpandedSheet_foldsItThenASecondOneClosesIt() {
    showFoldable(startExpanded = true)
    val sheet = compose.onNodeWithTag(SHEET)
    val rest = sheet.getUnclippedBoundsInRoot().top

    sheet.performTouchInput { swipeDown() }

    compose.runOnIdle {
      assertEquals(listOf(false), changes)
      assertEquals(0, dismissals)
    }
    // Folded, it springs back to its place rather than staying where the finger left it.
    assertEquals(rest.value, sheet.getUnclippedBoundsInRoot().top.value, 0.5f)

    sheet.performTouchInput { swipeDown() }

    compose.runOnIdle {
      assertEquals(listOf(false), changes)
      assertEquals(1, dismissals)
    }
  }

  @Test
  fun details_whenTheSettleOvershootsBelowFolded_areNotLaidOutAtANegativeHeight() {
    showFoldable(startExpanded = true)
    val expansion = checkNotNull(compose.runOnIdle { shownExpansion })

    // Where a fast swipe down on the expanded card threw it (#1219): it crashed the layout.
    compose.runOnIdle { runBlocking { expansion.animatable.snapTo(-0.3f) } }

    compose.onNodeWithTag(SHEET).assertIsDisplayed()
    assertEquals(0f, detailsHeight().value, 0.5f)
  }

  @Test
  fun fastSwipeDown_onAnExpandedSheet_foldsItWithoutCrashing() {
    showFoldable(startExpanded = true)

    compose.onNodeWithTag(SHEET).performTouchInput { swipeDown(durationMillis = 40) }

    compose.runOnIdle {
      assertEquals(listOf(false), changes)
      assertEquals(0, dismissals)
    }
    assertEquals(0f, detailsHeight().value, 0.5f)
  }

  @Test
  fun tap_onAFoldedSheet_expandsIt() {
    showFoldable()

    compose.onNodeWithText("Card").performClick()

    compose.runOnIdle { assertEquals(listOf(true), changes) }
  }

  @Test
  fun tap_onTheHandleOfAnExpandedSheet_foldsIt() {
    showFoldable(startExpanded = true)

    compose.onNodeWithTag(HANDLE).performTouchInput { click() }

    compose.runOnIdle {
      assertEquals(listOf(false), changes)
      assertEquals(0, dismissals)
    }
  }

  @Test
  fun tap_onTheHandleOfAFoldedSheet_expandsItOnce() {
    showFoldable()

    compose.onNodeWithTag(HANDLE).performTouchInput { click() }

    compose.runOnIdle { assertEquals(listOf(true), changes) }
  }

  @Test
  fun tap_onAnExpandedSheet_changesNothing() {
    showFoldable(startExpanded = true)

    compose.onNodeWithText("Card").performClick()

    compose.runOnIdle {
      assertTrue(changes.isEmpty())
      assertEquals(0, dismissals)
    }
  }

  @Test
  fun swipeUp_onASheetThatDoesNotFold_changesNothing() {
    show()
    val sheet = compose.onNodeWithTag(SHEET)
    val rest = sheet.getUnclippedBoundsInRoot().top

    sheet.performTouchInput { swipeUp() }
    compose.onNodeWithText("Card").performClick()

    compose.runOnIdle { assertEquals(0, dismissals) }
    assertEquals(rest.value, sheet.getUnclippedBoundsInRoot().top.value, 0.5f)
    compose
        .onNodeWithTag(HANDLE)
        .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.Expand))
        .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.Collapse))
        .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
  }

  @Test
  fun handle_ofAFoldedSheet_saysSoAndExpandsItForAScreenReader() {
    showFoldable()

    compose
        .onNodeWithTag(HANDLE)
        .assertContentDescriptionEquals("Show details")
        .assert(clickLabelIs("Show details"))
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Folded"))
        .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.Collapse))
        .performSemanticsAction(SemanticsActions.Expand)

    compose.runOnIdle { assertEquals(listOf(true), changes) }
    compose
        .onNodeWithTag(HANDLE)
        .assertContentDescriptionEquals("Hide details")
        .assert(clickLabelIs("Hide details"))
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
  }

  @Test
  fun handle_ofAnExpandedSheet_collapsesItOrClosesItForAScreenReader() {
    showFoldable(startExpanded = true)

    compose
        .onNodeWithTag(HANDLE)
        .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.Expand))
        .performSemanticsAction(SemanticsActions.Collapse)
    compose.runOnIdle { assertEquals(listOf(false), changes) }

    compose.onNodeWithTag(HANDLE).performSemanticsAction(SemanticsActions.Dismiss)
    compose.runOnIdle { assertEquals(1, dismissals) }
  }

  @Test
  fun clickOnTheHandle_ofAFoldableSheet_togglesIt() {
    showFoldable()

    compose.onNodeWithTag(HANDLE).performSemanticsAction(SemanticsActions.OnClick)
    compose.onNodeWithTag(HANDLE).performSemanticsAction(SemanticsActions.OnClick)

    compose.runOnIdle {
      assertEquals(listOf(true, false), changes)
      assertEquals(0, dismissals)
    }
  }

  /** Matches a node whose click action is labelled [label], as TalkBack announces it. */
  private fun clickLabelIs(label: String) =
      SemanticsMatcher("click label is $label") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
      }

  /** The height the details are laid out at, as far as the sheet is expanded. */
  private fun detailsHeight() = compose.onNodeWithTag(DETAILS).getUnclippedBoundsInRoot().height

  /**
   * Puts a finger down at the center and moves it by [distance] pixels (down positive), in small
   * steps of [stepMillis] so the drag passes its touch slop, without lifting it: the sheet is
   * checked where the finger holds it.
   */
  private fun TouchInjectionScope.moveFromCenter(distance: Float, stepMillis: Long = 16L) {
    down(center)
    repeat(MOVE_STEPS) { moveBy(Offset(0f, distance / MOVE_STEPS), stepMillis) }
  }

  private companion object {
    const val SHEET = "Sheet"
    const val HANDLE = "SheetHandle"

    const val DETAILS = "SheetDetails"
    val DETAILS_HEIGHT = 200.dp

    /** A swipe well short of the details' height. */
    const val SHORT_MOVE_PX = 60f

    /** A swipe past the details' height. */
    const val LONG_MOVE_PX = 900f

    /** A step slow enough for a release to carry the sheet hardly further. */
    const val SLOW_STEP_MILLIS = 200L

    const val MOVE_STEPS = 6
  }
}
