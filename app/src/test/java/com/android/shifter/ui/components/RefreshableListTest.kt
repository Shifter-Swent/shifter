// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The bubble, which is there only to hold one of its two rings. */
private val isBubble = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

/** Its ring part way through filling, as opposed to [isIndeterminateSpinner]. */
private val isFillingRing =
    SemanticsMatcher("a partly filled progress ring") {
      val filled = it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.current
      filled != null && filled > 0f && filled < 1f
    }

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h720dp")
class RefreshableListTest {

  @get:Rule val composeTestRule = createComposeRule()

  private var refreshes = 0
  /** Whether the screen loads, which a refresh starts as a ViewModel would. */
  private var loading by mutableStateOf(false)
  /** The touch feedback the list played, in order. */
  private val felt = mutableListOf<HapticFeedbackType>()
  private val haptics =
      object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
          felt += hapticFeedbackType
        }
      }

  private fun show(hasContent: Boolean = true) {
    composeTestRule.setContent {
      CompositionLocalProvider(LocalHapticFeedback provides haptics) {
        ShifterTheme {
          RefreshableList(
              isLoading = loading,
              hasContent = hasContent,
              onRefresh = {
                refreshes++
                loading = true
              },
              modifier = Modifier.fillMaxSize(),
          ) {
            LazyColumn(Modifier.fillMaxSize().testTag(LIST)) {
              items(3) { Text("Item $it", Modifier.refreshAction()) }
            }
          }
        }
      }
    }
  }

  private fun pull() = composeTestRule.onNodeWithTag(LIST).performTouchInput { swipeDown() }

  /** Pulls [distance] down the list and keeps the finger on it. */
  private fun hold(distance: Dp) =
      composeTestRule.onNodeWithTag(LIST).performTouchInput {
        down(Offset(centerX, 1f))
        moveBy(Offset(0f, distance.toPx()))
      }

  /** Moves the finger already on the list by [distance], down when positive. */
  private fun moveFinger(distance: Dp) =
      composeTestRule.onNodeWithTag(LIST).performTouchInput { moveBy(Offset(0f, distance.toPx())) }

  private fun release() = composeTestRule.onNodeWithTag(LIST).performTouchInput { up() }

  private fun listTop() = composeTestRule.onNodeWithTag(LIST).getUnclippedBoundsInRoot().top

  @Test
  fun pull_callsOnRefreshAndShowsTheSpinnerUntilTheLoadEnds() {
    show()
    composeTestRule.onNode(isIndeterminateSpinner).assertDoesNotExist()

    pull()

    composeTestRule.runOnIdle { assertEquals(1, refreshes) }
    composeTestRule.onNode(isIndeterminateSpinner).assertExists()
    loading = false
    composeTestRule.onNode(isIndeterminateSpinner).assertDoesNotExist()
  }

  @Test
  fun automaticLoad_staysSilent() {
    show()

    loading = true

    composeTestRule.onNode(isBubble).assertDoesNotExist()
  }

  @Test
  fun pull_whileALoadRuns_waitsForItWithTheSpinner() {
    show()
    loading = true

    pull()

    composeTestRule.runOnIdle { assertEquals(0, refreshes) }
    composeTestRule.onNode(isIndeterminateSpinner).assertExists()
  }

  @Test
  fun pull_withoutContentWhileALoadRuns_neitherRestartsItNorShowsTheSpinner() {
    show(hasContent = false)
    loading = true

    pull()

    composeTestRule.runOnIdle { assertEquals(0, refreshes) }
    composeTestRule.onNode(isIndeterminateSpinner).assertDoesNotExist()
  }

  @Test
  @OptIn(ExperimentalTestApi::class)
  fun refreshAction_onAnItem_callsOnRefresh() {
    show()

    composeTestRule.onNodeWithText("Item 1").performCustomAccessibilityActionWithLabel("Refresh")

    composeTestRule.runOnIdle { assertEquals(1, refreshes) }
    composeTestRule.onNode(isIndeterminateSpinner).assertExists()
  }

  @Test
  fun pull_showsTheBubbleWithItsRingFillingAndMovesTheList() {
    show()
    composeTestRule.onNode(isBubble).assertDoesNotExist()

    hold(PART_WAY)

    composeTestRule.onNode(isFillingRing).assertExists()
    composeTestRule.onNode(isIndeterminateSpinner).assertDoesNotExist()
    assertTrue("the list follows the pull", listTop() > 0.dp)
    // Let go: a finger still down at teardown crashes the nested scroll chain.
    release()
  }

  @Test
  fun pull_withoutContent_staysStillAndSilentUntilTheFirstLoadIsOver() {
    show(hasContent = false)
    loading = true

    hold(PAST)

    composeTestRule.onNode(isBubble).assertDoesNotExist()
    composeTestRule.onNodeWithTag(LIST).assertTopPositionInRootIsEqualTo(0.dp)
    composeTestRule.runOnIdle { assertEquals(emptyList<HapticFeedbackType>(), felt) }

    loading = false

    // The load ending is no crossing of its own.
    composeTestRule.onNode(isBubble).assertExists()
    composeTestRule.runOnIdle { assertEquals(emptyList<HapticFeedbackType>(), felt) }
    // Let go: a finger still down at teardown crashes the nested scroll chain.
    release()
  }

  @Test
  fun release_onAnEmptyListThatHasLoaded_easesTheListBack() {
    show(hasContent = false)

    hold(PAST)
    composeTestRule.mainClock.autoAdvance = false
    release()
    composeTestRule.mainClock.advanceTimeByFrame()

    // The reload has nothing to keep, but the user asked for it: the pull they made comes back
    // rather than being dropped under them.
    composeTestRule.runOnIdle { assertEquals(1, refreshes) }
    assertTrue("the list eases back", listTop() > 0.dp)
  }

  @Test
  fun release_belowThePointOfReloading_doesNotRefresh() {
    show()

    hold(PART_WAY)
    release()

    composeTestRule.runOnIdle { assertEquals(0, refreshes) }
    composeTestRule.onNode(isBubble).assertDoesNotExist()
  }

  @Test
  fun release_pastThePointOfReloading_refreshesWithOneTickAndHoldsTheList() {
    show()

    hold(PAST)
    release()

    composeTestRule.runOnIdle {
      assertEquals(1, refreshes)
      // The bubble settling at the threshold is the reload, not another crossing.
      assertEquals(listOf(HapticFeedbackType.GestureThresholdActivate), felt)
    }
    composeTestRule.onNode(isIndeterminateSpinner).assertExists()
    // The list holds where the bubble leaves it: 0.6 of the 80 dp pull that reloads.
    composeTestRule.onNodeWithTag(LIST).assertTopPositionInRootIsEqualTo(48.dp)
  }

  @Test
  fun loadEnds_putsTheBubbleAndTheListBackToRest() {
    show()
    pull()
    composeTestRule.onNode(isBubble).assertExists()

    loading = false

    composeTestRule.onNode(isBubble).assertDoesNotExist()
    composeTestRule.onNodeWithTag(LIST).assertTopPositionInRootIsEqualTo(0.dp)
  }

  @Test
  fun pull_acrossThePointOfReloading_ticksOnceEachWay() {
    show()

    hold(PAST)

    composeTestRule.runOnIdle {
      assertEquals(listOf(HapticFeedbackType.GestureThresholdActivate), felt)
    }

    moveFinger(-PAST + PART_WAY)

    composeTestRule.runOnIdle {
      assertEquals(List(2) { HapticFeedbackType.GestureThresholdActivate }, felt)
    }
    release()
  }

  private companion object {
    const val LIST = "list"
    /** A pull that reloads on release: well past the 80 dp threshold, halved as it is dragged. */
    val PAST = 240.dp
    /** A pull that shows the bubble but does not reach the point of reloading. */
    val PART_WAY = 100.dp
  }
}
