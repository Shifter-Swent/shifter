// Co-authored-by: Codex (GPT-6.2 Sol) <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Exercises the container with a fake caller that supplies its own steps and actions. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StepFlowSheetTest {
  @get:Rule val compose = createComposeRule()

  private val flow = FakeFlow()
  private lateinit var view: View
  private lateinit var sheetState: StepFlowSheetState

  @Test
  fun openingAndClosing_slideTheSheetAndCallCloseOnce() {
    compose.mainClock.autoAdvance = false
    show()
    compose.mainClock.advanceTimeBy(100)
    val header = tag(StepFlowSheetTestTags.HEADER)
    val openingTop = header.getUnclippedBoundsInRoot().top
    compose.mainClock.advanceTimeBy(400)
    val openTop = header.getUnclippedBoundsInRoot().top
    assertTrue(openingTop > openTop)

    tag(StepFlowSheetTestTags.CLOSE).performClick()
    compose.waitForIdle()
    compose.mainClock.advanceTimeBy(120)
    assertEquals(0, flow.closeCount)
    assertTrue(header.getUnclippedBoundsInRoot().top > openTop)
    compose.mainClock.advanceTimeBy(350)
    assertEquals(1, flow.closeCount)
    tag(StepFlowSheetTestTags.SHEET).assertDoesNotExist()
  }

  @Test
  fun nextStep_updatesTheLiveRegionAndDrawsTheNewContent() {
    show()
    val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    compose.onNodeWithContentDescription("Event details, step 1 of 2").assert(polite)
    compose.mainClock.autoAdvance = false
    tag(NEXT).performClick()
    compose.mainClock.advanceTimeBy(120)
    val enteringStep = tag(REVIEW).getUnclippedBoundsInRoot()
    val leavingStep = tag(FORM_START).getUnclippedBoundsInRoot()
    compose.mainClock.advanceTimeBy(300)
    assertTrue(enteringStep.left > tag(REVIEW).getUnclippedBoundsInRoot().left)
    assertTrue(leavingStep.left < tag(REVIEW).getUnclippedBoundsInRoot().left)
    compose.onNodeWithContentDescription("Event details, step 1 of 2").assertDoesNotExist()
    compose.onNodeWithContentDescription("Review, step 2 of 2").assert(polite)
    tag(REVIEW).assertIsDisplayed()
    tag(FIELD).assertDoesNotExist()
  }

  @Test
  fun headerPull_belowThresholdReturnsAndFarEnoughCloses() {
    show()
    val header = tag(StepFlowSheetTestTags.HEADER)
    val originalTop = header.getUnclippedBoundsInRoot().top
    pull(StepFlowSheetTestTags.HEADER, 60)
    assertEquals(originalTop, header.getUnclippedBoundsInRoot().top)
    assertEquals(0, flow.closeCount)

    pull(StepFlowSheetTestTags.HEADER, 210)
    tag(StepFlowSheetTestTags.SHEET).assertDoesNotExist()
    assertEquals(1, flow.closeCount)
  }

  @Test
  fun headerPull_withConfirmation_returnsToTopAndKeepsInputUntilConfirmed() {
    show(confirmClose = CONFIRMATION)
    val header = tag(StepFlowSheetTestTags.HEADER)
    val originalTop = header.getUnclippedBoundsInRoot().top
    tag(FIELD).performTextInput(" Saturday")

    pull(StepFlowSheetTestTags.HEADER, 210)

    tag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertIsDisplayed()
    assertEquals(originalTop, header.getUnclippedBoundsInRoot().top)
    assertEquals(0, flow.closeCount)
    tag(StepFlowSheetTestTags.KEEP_EDITING).performClick()
    tag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertDoesNotExist()
    tag(FIELD).assertTextContains(" Saturday", substring = true)

    pull(StepFlowSheetTestTags.HEADER, 210)
    tag(StepFlowSheetTestTags.CONFIRM_CLOSE).performClick()
    tag(StepFlowSheetTestTags.SHEET).assertDoesNotExist()
    assertEquals(1, flow.closeCount)
  }

  @Test
  fun confirmation_survivesAConfigurationChangeUntilAnswered() {
    val restorer = StateRestorationTester(compose)
    show(confirmClose = CONFIRMATION, setContent = restorer::setContent)
    tag(StepFlowSheetTestTags.CLOSE).performClick()
    tag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertIsDisplayed()

    restorer.emulateSavedInstanceStateRestore()

    // Rotating the phone keeps the question open instead of dropping it unanswered.
    tag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertIsDisplayed()
    assertEquals(0, flow.closeCount)
    tag(StepFlowSheetTestTags.CONFIRM_CLOSE).performClick()
    tag(StepFlowSheetTestTags.SHEET).assertDoesNotExist()
    assertEquals(1, flow.closeCount)
  }

  @Test
  fun bodyPull_withConfirmation_asksWhenPulledFromTheTop() {
    show(confirmClose = CONFIRMATION)

    pull(FORM, 250)

    tag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertIsDisplayed()
    assertEquals(0, flow.closeCount)
  }

  @Test
  fun headerFlick_belowThresholdClosesTheSheet() {
    show()
    flick(StepFlowSheetTestTags.HEADER, 60)
    tag(StepFlowSheetTestTags.SHEET).assertDoesNotExist()
    assertEquals(1, flow.closeCount)
  }

  @Test
  fun headerPull_pastThresholdThenFlickUp_keepsTheSheetOpen() {
    show()
    val header = tag(StepFlowSheetTestTags.HEADER)
    val originalTop = header.getUnclippedBoundsInRoot().top
    val step = with(compose.density) { 20.dp.toPx() }
    header.performTouchInput {
      down(center)
      repeat(11) { moveBy(Offset(0f, step), delayMillis = 100) }
      repeat(3) { moveBy(Offset(0f, -step), delayMillis = 10) }
      up()
    }
    compose.waitForIdle()
    assertEquals(originalTop, header.getUnclippedBoundsInRoot().top)
    assertEquals(0, flow.closeCount)
  }

  @Test
  fun notDismissible_disablesCloseAndAPullReturnsTheSheet() {
    flow.dismissible = false
    show(confirmClose = CONFIRMATION)
    val header = tag(StepFlowSheetTestTags.HEADER)
    val originalTop = header.getUnclippedBoundsInRoot().top
    tag(StepFlowSheetTestTags.CLOSE).assertIsNotEnabled()

    pull(StepFlowSheetTestTags.HEADER, 210)
    flick(StepFlowSheetTestTags.HEADER, 100)
    compose.runOnIdle { sheetState.requestClose() }

    tag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertDoesNotExist()
    tag(StepFlowSheetTestTags.SHEET).assertExists()
    assertEquals(originalTop, header.getUnclippedBoundsInRoot().top)
    assertEquals(0, flow.closeCount)
  }

  @Test
  fun dismissibleAgain_enablesCloseAndAPullClosesTheSheet() {
    flow.dismissible = false
    show()
    tag(StepFlowSheetTestTags.CLOSE).assertIsNotEnabled()

    // As when the request the sheet waited for fails.
    compose.runOnIdle { flow.dismissible = true }

    tag(StepFlowSheetTestTags.CLOSE).assertIsEnabled()
    pull(StepFlowSheetTestTags.HEADER, 210)
    tag(StepFlowSheetTestTags.SHEET).assertDoesNotExist()
    assertEquals(1, flow.closeCount)
  }

  @Test
  fun flickWhileOpening_isIgnored() {
    compose.mainClock.autoAdvance = false
    show()
    compose.mainClock.advanceTimeBy(50)
    flick(StepFlowSheetTestTags.HEADER, 100)
    compose.mainClock.advanceTimeBy(1_000)
    tag(StepFlowSheetTestTags.SHEET).assertExists()
    assertEquals(0, flow.closeCount)
  }

  @Test
  fun closeAndPullWhileClosing_callCloseOnce() {
    compose.mainClock.autoAdvance = false
    show()
    compose.mainClock.advanceTimeBy(500)
    tag(StepFlowSheetTestTags.CLOSE).performClick()
    compose.mainClock.advanceTimeBy(100)
    flick(StepFlowSheetTestTags.HEADER, 100)
    tag(StepFlowSheetTestTags.CLOSE).performClick()
    compose.mainClock.advanceTimeBy(1_000)
    assertEquals(1, flow.closeCount)
    tag(StepFlowSheetTestTags.SHEET).assertDoesNotExist()
  }

  @Test
  fun close_whenExitAnimationIsDisabled_callsCloseWithoutSliding() {
    show(animateClose = false)
    val closeButton = tag(StepFlowSheetTestTags.CLOSE).assertIsEnabled()
    val startedAt = compose.mainClock.currentTime

    closeButton.performClick()
    tag(StepFlowSheetTestTags.SHEET).assertDoesNotExist()

    assertEquals(1, flow.closeCount)
    assertTrue(compose.mainClock.currentTime - startedAt < 260)
  }

  @Test
  fun stateClose_slidesTheSheetDownBeforeCallingClose() {
    compose.mainClock.autoAdvance = false
    show()
    compose.mainClock.advanceTimeBy(500)
    val header = tag(StepFlowSheetTestTags.HEADER)
    val openTop = header.getUnclippedBoundsInRoot().top
    compose.runOnIdle { sheetState.close() }
    compose.waitForIdle()
    compose.mainClock.advanceTimeBy(120)
    assertTrue(sheetState.isClosing)
    assertEquals(0, flow.closeCount)
    assertTrue(header.getUnclippedBoundsInRoot().top > openTop)
    compose.mainClock.advanceTimeBy(350)
    assertEquals(1, flow.closeCount)
    tag(StepFlowSheetTestTags.SHEET).assertDoesNotExist()
  }

  @Test
  fun bodyPull_scrollsTheStepBeforeDismissingFromItsTop() {
    show()
    pull(FORM, -360)
    val scrolledPosition = tag(FORM_START).getUnclippedBoundsInRoot().top
    pull(FORM, 200)
    assertTrue(tag(FORM_START).getUnclippedBoundsInRoot().top > scrolledPosition)
    assertEquals(0, flow.closeCount)

    pull(FORM, 560)
    tag(StepFlowSheetTestTags.SHEET).assertDoesNotExist()
    assertEquals(1, flow.closeCount)
  }

  @Test
  fun typingWithKeyboard_keepsTheFieldAndActionVisible() {
    show(fieldNearBottom = true)
    val field = tag(FIELD)
    val action = tag(NEXT)
    val actionBeforeIme = action.getUnclippedBoundsInRoot().bottom
    val headerBeforeIme = tag(StepFlowSheetTestTags.HEADER).getUnclippedBoundsInRoot()
    field.performClick()
    val keyboard = with(compose.density) { 370.dp.roundToPx() }
    compose.runOnIdle {
      ViewCompat.dispatchApplyWindowInsets(
          view,
          WindowInsetsCompat.Builder()
              .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard))
              .setVisible(WindowInsetsCompat.Type.ime(), true)
              .build(),
      )
    }
    field.performTextClearance()
    field.performTextInput("Cleanup demo")
    field.assertTextContains("Cleanup demo")
    val actionAfterIme = action.getUnclippedBoundsInRoot()
    assertEquals(370f, (actionBeforeIme - actionAfterIme.bottom).value, 1f)
    assertTrue(field.getUnclippedBoundsInRoot().bottom <= actionAfterIme.top)
    assertEquals(headerBeforeIme, tag(StepFlowSheetTestTags.HEADER).getUnclippedBoundsInRoot())
    assertEquals(0, flow.closeCount)
  }

  private fun show(
      fieldNearBottom: Boolean = false,
      confirmClose: StepFlowCloseConfirmation? = null,
      animateClose: Boolean = true,
      setContent: (@Composable () -> Unit) -> Unit = compose::setContent,
  ) {
    setContent {
      view = LocalView.current
      sheetState = rememberStepFlowSheetState()
      ShifterTheme {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant)) {
          if (flow.closeCount == 0) {
            StepFlowSheet(
                stepCount = 2,
                currentStep = flow.step,
                title = if (flow.step == 0) "Event details" else "Review",
                onClose = { flow.closeCount++ },
                state = sheetState,
                dismissible = flow.dismissible,
                confirmClose = confirmClose,
                animateClose = animateClose,
                bottomBar = {
                  Column(Modifier.padding(24.dp)) {
                    FormPrimaryButton(
                        text = if (flow.step == 0) "Continue" else "Done",
                        onClick = { if (flow.step == 0) flow.step++ else flow.closeCount++ },
                        testTag = NEXT,
                    )
                  }
                },
            ) { step ->
              if (step == 0) FakeForm(fieldNearBottom) else FakeReview()
            }
          }
        }
      }
    }
  }

  private fun tag(name: String) = compose.onNodeWithTag(name)

  /** A slow pull exercises the distance threshold without triggering the velocity threshold. */
  private fun pull(target: String, distanceDp: Int) {
    val distance = with(compose.density) { distanceDp.dp.toPx() }
    val header = target == StepFlowSheetTestTags.HEADER
    tag(target).performTouchInput {
      val start =
          Offset(center.x, if (header) center.y else if (distance > 0) top + 10f else bottom - 10f)
      swipe(start, start + Offset(0f, distance), durationMillis = 1_000)
    }
  }

  /** A fast flick exercises the velocity threshold on a distance below the distance threshold. */
  private fun flick(target: String, distanceDp: Int) {
    val distance = with(compose.density) { distanceDp.dp.toPx() }
    tag(target).performTouchInput {
      swipe(center, center + Offset(0f, distance), durationMillis = 50)
    }
  }
}

private const val FORM = "FakeStepForm"
private const val FORM_START = "FakeStepFormStart"
private const val FIELD = "FakeStepField"
private const val NEXT = "FakeStepNext"
private const val REVIEW = "FakeStepReview"
private val CONFIRMATION =
    StepFlowCloseConfirmation("Leave?", "Changes will be lost.", "Leave", "Keep editing")

private class FakeFlow {
  var step by mutableIntStateOf(0)
  var closeCount by mutableIntStateOf(0)
  var dismissible by mutableStateOf(true)
}

@Composable
private fun FakeForm(fieldNearBottom: Boolean) {
  var name by remember { mutableStateOf("Neighborhood cleanup") }
  Column(
      Modifier.fillMaxSize().testTag(FORM).verticalScroll(rememberScrollState()).padding(24.dp)
  ) {
    Text(
        "Plan your event",
        Modifier.testTag(FORM_START),
        style = MaterialTheme.typography.headlineSmall,
    )
    Spacer(Modifier.height(12.dp))
    Text("Give volunteers a name and a place to meet.", style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(if (fieldNearBottom) 270.dp else 24.dp))
    OutlinedTextField(
        name,
        onValueChange = { name = it },
        label = { Text("Event name") },
        modifier = Modifier.fillMaxWidth().testTag(FIELD),
        singleLine = true,
    )
    Spacer(Modifier.height(20.dp))
    Text("Meet at the park entrance.", style = MaterialTheme.typography.bodyMedium)
    Spacer(Modifier.height(830.dp))
  }
}

@Composable
private fun FakeReview() {
  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
    Text(
        "Neighborhood cleanup",
        Modifier.testTag(REVIEW),
        style = MaterialTheme.typography.headlineSmall,
    )
    Spacer(Modifier.height(12.dp))
    Text("Saturday, 10:00 AM · Park entrance")
  }
}
