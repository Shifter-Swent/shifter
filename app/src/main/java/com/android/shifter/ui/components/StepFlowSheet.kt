// Co-authored-by: Codex <noreply@openai.com>
package com.swent.shifter.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Tags for the sheet and the controls shared by every flow. */
object StepFlowSheetTestTags {
  const val SHEET = "StepFlowSheet"
  const val HEADER = "StepFlowSheetHeader"
  const val CLOSE = "StepFlowSheetClose"
  const val CLOSE_CONFIRMATION = "StepFlowSheetCloseConfirmation"
  const val CONFIRM_CLOSE = "StepFlowSheetConfirmClose"
  const val KEEP_EDITING = "StepFlowSheetKeepEditing"
}

private val DismissDistance = 140.dp
private val DismissSpeed = 900.dp
private const val SHEET_ANIMATION_MS = 260
private const val STEP_ANIMATION_MS = 280

/** The copy a [StepFlowSheet] shows before leaving a flow that would lose the user's work. */
data class StepFlowCloseConfirmation(
    val title: String,
    val message: String,
    val confirmLabel: String,
    val dismissLabel: String,
)

/** Lets callers request dismissal, for example from system Back on the first step. */
@Stable
class StepFlowSheetState {
  /** Whether the sheet has committed to closing. */
  var isClosing by mutableStateOf(false)
    private set

  internal var isCloseRequested by mutableStateOf(false)
    private set

  /** Uses the same dismissal rules as the sheet's close button. */
  fun requestClose() {
    if (!isClosing) isCloseRequested = true
  }

  internal fun cancelCloseRequest() {
    isCloseRequested = false
  }

  /** Commits to closing the sheet and calling its `onClose`. */
  fun close() {
    cancelCloseRequest()
    isClosing = true
  }
}

/** Remembers the [StepFlowSheetState] of a sheet across recompositions. */
@Composable fun rememberStepFlowSheetState(): StepFlowSheetState = remember { StepFlowSheetState() }

/**
 * Presents a full-height step of a flow. The caller owns the zero-based [currentStep], its [title],
 * the actions in [bottomBar], and removal of the sheet in [onClose]. With [animateClose] disabled,
 * the caller can use its destination transition for the exit.
 *
 * Host it in a full-height destination. The caller handles system Back: on a later step it returns
 * to the previous one, and on the first step it calls [StepFlowSheetState.requestClose] on its
 * [state]. The first-step Back, close button and pull all show [confirmClose] when provided. A pull
 * returns the sheet to the top while the dialog is visible. When hosting it over another screen,
 * the caller blocks touch and accessibility on that screen. Use vertically scrollable [content]
 * (such as a Column with verticalScroll or a LazyColumn) to hand off a pull at its top. Compose can
 * then keep focused fields visible when the keyboard reduces the viewport. The sheet applies the
 * keyboard inset for both the body and the actions. While [dismissible] is false, for example while
 * the flow saves, the close button is disabled and a pull returns the sheet to the top instead of
 * closing it.
 */
@Composable
fun StepFlowSheet(
    stepCount: Int,
    currentStep: Int,
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    state: StepFlowSheetState = rememberStepFlowSheetState(),
    dismissible: Boolean = true,
    confirmClose: StepFlowCloseConfirmation? = null,
    animateClose: Boolean = true,
    bottomBar: @Composable ColumnScope.() -> Unit = {},
    content: @Composable (step: Int) -> Unit,
) {
  val latestOnClose by rememberUpdatedState(onClose)
  val hasConfirmation = confirmClose != null
  val closeRequested = state.isCloseRequested
  // Saved, so rotating the phone keeps the dialog open until the user answers it.
  var showConfirmation by rememberSaveable(state) { mutableStateOf(false) }
  LaunchedEffect(state, closeRequested, dismissible, hasConfirmation) {
    if (closeRequested) {
      state.cancelCloseRequest()
      if (dismissible && !showConfirmation) {
        if (hasConfirmation) showConfirmation = true else state.close()
      }
    }
    if (!dismissible || !hasConfirmation) showConfirmation = false
  }
  val scope = rememberCoroutineScope()
  val density = LocalDensity.current
  BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
    val height = with(density) { maxHeight.toPx() }
    val drag =
        remember(scope, density, state) {
          StepSheetDrag(
              scope,
              dismissDistance = with(density) { DismissDistance.toPx() },
              dismissSpeed = with(density) { DismissSpeed.toPx() },
              onDismissRequest = state::requestClose,
          ) {
            latestOnClose()
          }
        }
    SideEffect { drag.dismissible = dismissible && !showConfirmation }
    LaunchedEffect(drag) { drag.open() }
    LaunchedEffect(drag, state.isClosing) {
      if (state.isClosing) {
        if (animateClose) drag.close() else latestOnClose()
      }
    }

    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
      Column(
          Modifier.fillMaxSize()
              .testTag(StepFlowSheetTestTags.SHEET)
              .graphicsLayer { translationY = drag.fraction * size.height }
              .statusBarsPadding()
              .padding(top = 8.dp)
              .background(
                  MaterialTheme.colorScheme.background,
                  RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
              )
              .navigationBarsPadding()
              .imePadding()
      ) {
        StepSheetHeader(
            stepCount,
            currentStep,
            title,
            state::requestClose,
            dismissible,
            Modifier.draggable(
                state = rememberDraggableState { delta -> drag.move(delta, height) },
                orientation = Orientation.Vertical,
                onDragStopped = { drag.release(it, height) },
            ),
        )
        StepSheetBody(
            currentStep,
            Modifier.weight(1f)
                .fillMaxWidth()
                .nestedScroll(remember(drag, height) { StepSheetNestedScroll(drag, height) }),
            content,
        )
        Column(Modifier.fillMaxWidth(), content = bottomBar)
      }
    }
  }
  if (showConfirmation && dismissible && confirmClose != null && !state.isClosing) {
    StepFlowCloseDialog(confirmClose, onConfirm = state::close) { showConfirmation = false }
  }
}

@Composable
private fun StepFlowCloseDialog(
    confirmation: StepFlowCloseConfirmation,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
  AlertDialog(
      onDismissRequest = onDismiss,
      title = { Text(confirmation.title) },
      text = { Text(confirmation.message) },
      confirmButton = {
        TextButton(
            onClick = onConfirm,
            modifier = Modifier.testTag(StepFlowSheetTestTags.CONFIRM_CLOSE),
        ) {
          Text(confirmation.confirmLabel, color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(
            onClick = onDismiss,
            modifier = Modifier.testTag(StepFlowSheetTestTags.KEEP_EDITING),
        ) {
          Text(confirmation.dismissLabel)
        }
      },
      modifier = Modifier.testTag(StepFlowSheetTestTags.CLOSE_CONFIRMATION),
  )
}

@Composable
private fun StepSheetHeader(
    stepCount: Int,
    currentStep: Int,
    title: String,
    onClose: () -> Unit,
    closeEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
  Column(
      modifier.fillMaxWidth().testTag(StepFlowSheetTestTags.HEADER),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Box(
        Modifier.padding(top = 10.dp)
            .width(36.dp)
            .height(5.dp)
            .background(MaterialTheme.colorScheme.outlineVariant, CircleShape)
    )
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      IconButton(
          onClick = onClose,
          enabled = closeEnabled,
          modifier = Modifier.testTag(StepFlowSheetTestTags.CLOSE),
      ) {
        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.step_flow_close))
      }
      Text(
          title,
          modifier = Modifier.weight(1f).padding(vertical = 8.dp).clearAndSetSemantics {},
          color = MaterialTheme.colorScheme.onBackground,
          fontSize = 20.sp,
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center,
      )
      Spacer(Modifier.size(48.dp))
    }
    StepDots(
        count = stepCount,
        current = currentStep,
        description =
            stringResource(R.string.step_flow_progress, title, currentStep + 1, stepCount),
        modifier = Modifier.padding(top = 2.dp, bottom = 12.dp),
    )
  }
}

@Composable
private fun StepSheetBody(
    currentStep: Int,
    modifier: Modifier = Modifier,
    content: @Composable (step: Int) -> Unit,
) {
  AnimatedContent(
      targetState = currentStep,
      modifier = modifier.clipToBounds(),
      transitionSpec = {
        val direction = if (targetState > initialState) 1 else -1
        slideInHorizontally(tween(STEP_ANIMATION_MS)) { direction * it } togetherWith
            slideOutHorizontally(tween(STEP_ANIMATION_MS)) { -direction * it }
      },
      label = "StepFlowStep",
      content = { step -> content(step) },
  )
}

/** Keeps the drag in sync with nested scroll and lets a new pull interrupt the return animation. */
private class StepSheetDrag(
    private val scope: CoroutineScope,
    private val dismissDistance: Float,
    private val dismissSpeed: Float,
    private val onDismissRequest: () -> Unit,
    private val onClose: () -> Unit,
) {
  var fraction by mutableFloatStateOf(1f)
    private set

  /**
   * Whether a pull may close the sheet; when false, it only moves it, and it returns on release.
   */
  var dismissible = true

  private var ready = false
  private var closing = false
  private var animation: Job? = null

  fun open() {
    if (closing) return
    animation = scope.launch {
      animateTo(0f)
      ready = true
    }
  }

  fun move(delta: Float, height: Float): Float {
    if (!ready || closing || height <= 0f) return 0f
    val previous = fraction
    val next = (previous + delta / height).coerceIn(0f, 1f)
    if (previous == next) return 0f
    animation?.cancel()
    fraction = next
    return (next - previous) * height
  }

  /**
   * Dismisses on a fast downward flick, or on a long pull unless it ends in a fast upward flick,
   * and otherwise returns the sheet to the top. Returns whether it acted, so a fling the sheet
   * ignores while it opens or closes still reaches the step.
   */
  fun release(velocity: Float, height: Float): Boolean {
    if (!ready || closing || fraction == 0f) return false
    val pulledFar = fraction * height >= dismissDistance && velocity > -dismissSpeed
    if (dismissible && (velocity >= dismissSpeed || pulledFar)) onDismissRequest()
    // If closing is approved, close() interrupts this return with the exit animation.
    animation?.cancel()
    animation = scope.launch { animateTo(0f) }
    return true
  }

  fun close() {
    if (closing) return
    closing = true
    animation?.cancel()
    animation = scope.launch {
      animateTo(1f)
      onClose()
    }
  }

  private suspend fun animateTo(target: Float) {
    animate(fraction, target, animationSpec = tween(SHEET_ANIMATION_MS)) { value, _ ->
      fraction = value
    }
  }
}

/**
 * Gives downward motion to the scrolling step first and ignores programmatic scrolling and flings.
 */
private class StepSheetNestedScroll(private val drag: StepSheetDrag, private val height: Float) :
    NestedScrollConnection {
  override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
      if (source == NestedScrollSource.UserInput && available.y < 0f) {
        Offset(0f, drag.move(available.y, height))
      } else {
        Offset.Zero
      }

  override fun onPostScroll(
      consumed: Offset,
      available: Offset,
      source: NestedScrollSource,
  ): Offset =
      if (source == NestedScrollSource.UserInput && available.y > 0f) {
        Offset(0f, drag.move(available.y, height))
      } else {
        Offset.Zero
      }

  override suspend fun onPreFling(available: Velocity): Velocity =
      if (drag.release(available.y, height)) Velocity(0f, available.y) else Velocity.Zero
}
