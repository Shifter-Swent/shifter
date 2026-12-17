// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.event.JoinCode
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.ui.components.BackBubble
import com.swent.shifter.ui.components.ErrorMessage
import com.swent.shifter.ui.components.Pill
import com.swent.shifter.ui.components.PrimaryButton
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.membershipStatusColors
import com.swent.shifter.ui.theme.shifterColors

object JoinEventScreenTestTags {
  const val JOIN_CODE_FIELD = "JoinEventCodeField"
  const val FIND_BUTTON = "JoinEventFindButton"
  const val SCAN_BUTTON = "JoinEventScanButton"
  const val EVENT_TITLE = "JoinEventTitle"
  const val APPLY_BUTTON = "JoinEventApplyButton"
  const val ENDED = "JoinEventEnded"
  const val APPLIED_MESSAGE = "JoinEventAppliedMessage"
  const val ERROR_MESSAGE = "JoinEventErrorMessage"
  const val CODE_HINT = "JoinEventCodeHint"
  const val NO_TEAMS = "JoinEventNoTeams"
  const val SHIFTS_HELP = "JoinEventShiftsHelp"
  const val NO_SHIFT_LEFT = "JoinEventNoShiftLeft"
  const val SHIFTS_PICKED = "JoinEventShiftsPicked"
  const val PICK_A_SHIFT = "JoinEventPickAShift"
  const val NEXT_BUTTON = "JoinEventNextButton"
  const val STEP_BACK_BUTTON = "JoinEventStepBackButton"

  fun teamOption(teamId: String) = "JoinEventTeam_$teamId"

  fun codeBox(index: Int) = "JoinEventCodeBox_$index"
}

/**
 * The join screen wired to [viewModel].
 *
 * @param onLeave leaves the screen, from the back button of the code step.
 * @param onScanQrCode opens the scan of the event's QR code, instead of typing its code.
 * @param onRequestSent called with the event's title once a request is sent, to leave the screen.
 */
@Composable
fun JoinEventScreen(
    viewModel: JoinEventViewModel,
    onLeave: () -> Unit,
    onScanQrCode: () -> Unit = {},
    onRequestSent: (eventTitle: String) -> Unit,
) {
  val uiState by viewModel.uiState.collectAsState()
  val currentOnRequestSent by rememberUpdatedState(onRequestSent)
  val requestSentTo = uiState.requestSentTo
  LaunchedEffect(requestSentTo) {
    if (requestSentTo != null) {
      currentOnRequestSent(requestSentTo)
      viewModel.onRequestSentHandled()
    }
  }
  JoinEventContent(
      uiState = uiState,
      onJoinCodeChange = viewModel::onJoinCodeChange,
      onFindEvent = viewModel::findEvent,
      onBack = viewModel::changeCode,
      onLeave = onLeave,
      onTeamSelected = viewModel::onTeamSelected,
      onApply = viewModel::applyToEvent,
      onScanQrCode = onScanQrCode,
      onShiftPicked = viewModel::onShiftPicked,
  )
}

/**
 * Joining: the volunteer types the event's join code, then applies to the event it found in the
 * step sheet of [JoinEventSteps], over the code: its details, the team to pick, if it has any, and,
 * when it has shifts, the ones they can work. [onBack] is what closes the sheet: closing it, or
 * Back on its first step, calls it, which returns to the code with the code kept, except while a
 * request is being sent, when the sheet cannot be closed (#1206). On the code, the back button
 * calls [onLeave], and the device's Back is left to the navigation, which leaves the screen the
 * same way.
 */
@Composable
fun JoinEventContent(
    uiState: JoinEventUiState,
    onJoinCodeChange: (String) -> Unit,
    onFindEvent: () -> Unit,
    onBack: () -> Unit,
    onLeave: () -> Unit,
    onTeamSelected: (String) -> Unit,
    onApply: () -> Unit,
    onScanQrCode: () -> Unit = {},
    onShiftPicked: (String) -> Unit = {},
) {
  val event = uiState.event
  val focusManager = LocalFocusManager.current
  // The sheet covers the code field: the keyboard it opened goes with its focus.
  LaunchedEffect(event != null) { if (event != null) focusManager.clearFocus() }
  Box(
      modifier =
          Modifier.fillMaxSize()
              .background(MaterialTheme.colorScheme.background)
              // The top is left to each step: the sheet runs from under the status bar.
              .windowInsetsPadding(
                  WindowInsets.safeDrawing.only(
                      WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
                  )
              )
  ) {
    // The code stays under the sheet, which slides down onto it when closed, out of reach of
    // touch, TalkBack and a hardware keyboard or D-pad meanwhile.
    Box(Modifier.statusBarsPadding().then(if (event != null) Modifier.inert() else Modifier)) {
      JoinCodeStep(uiState, onJoinCodeChange, onFindEvent, onScanQrCode)
      // The back bubble alone, where the shared top bar puts it: the step keeps its own title.
      BackBubble(onBack = onLeave, modifier = Modifier.padding(start = 16.dp, top = 12.dp))
    }
    if (event != null) {
      JoinEventSteps(uiState, event, onBack, onTeamSelected, onShiftPicked, onApply)
    }
  }
}

/**
 * Hides this part from TalkBack, refuses focus entry from a hardware keyboard or D-pad, and takes
 * every touch before its children can.
 */
private fun Modifier.inert(): Modifier =
    clearAndSetSemantics {}
    .focusProperties { onEnter = { cancelFocusChange() } }
    .focusGroup()
    .pointerInput(Unit) {
      awaitPointerEventScope {
        while (true) {
          awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
      }
    }

/**
 * The code step scrolls, so the keyboard cannot hide the Find button on a small screen. Typing the
 * code comes first; scanning the event's QR code is offered under it.
 */
@Composable
private fun JoinCodeStep(
    uiState: JoinEventUiState,
    onJoinCodeChange: (String) -> Unit,
    onFindEvent: () -> Unit,
    onScanQrCode: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  BoxWithConstraints(Modifier.fillMaxSize()) {
    Column(
        modifier =
            Modifier.verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
    ) {
      Text(
          text = stringResource(R.string.join_event_title),
          color = colors.onBackground,
          fontSize = 22.sp,
          fontWeight = FontWeight.Bold,
      )
      Text(
          text = stringResource(R.string.join_event_intro),
          color = MaterialTheme.shifterColors.mutedText,
          fontSize = 14.sp,
      )
      JoinCodeField(
          uiState.joinCode,
          onJoinCodeChange,
          onDone = { if (uiState.canFind) onFindEvent() },
      )
      if (uiState.hasUnusedCharacter) {
        Text(
            text = stringResource(R.string.join_event_code_unused_characters),
            color = colors.error,
            fontSize = 14.sp,
            modifier = Modifier.testTag(JoinEventScreenTestTags.CODE_HINT),
        )
      }
      if (uiState.isLoading) {
        ShifterLoadingIndicator()
      } else {
        PrimaryButton(
            stringResource(R.string.join_event_find),
            onFindEvent,
            JoinEventScreenTestTags.FIND_BUTTON,
            uiState.canFind,
        )
      }
      uiState.error?.let { ErrorText(it) }
      PrimaryButton(
          text = stringResource(R.string.join_event_scan_qr_code),
          onClick = onScanQrCode,
          testTag = JoinEventScreenTestTags.SCAN_BUTTON,
          enabled = !uiState.isLoading,
          icon = Icons.Outlined.QrCode2,
          colors =
              ButtonDefaults.buttonColors(
                  containerColor = colors.secondaryContainer,
                  contentColor = colors.onSecondaryContainer,
              ),
      )
    }
  }
}

/**
 * One box per character of the code. A single hidden text field takes the input, so typing fills
 * the next box, deleting empties the last one and pasting a full code fills them all. The box the
 * next character goes into is outlined, and so is, in the error color, a character no code uses.
 * The boxes share the width available, up to [CODE_BOX_MAX_WIDTH] each, and their text is sized
 * from the box, so the row fits on a narrow screen and with a large font.
 *
 * TalkBack reads the field alone, as its label, the code and how many characters it has (#346): the
 * boxes, which show the same characters one by one, are hidden from it.
 */
@Composable
private fun JoinCodeField(
    joinCode: String,
    onJoinCodeChange: (String) -> Unit,
    onDone: () -> Unit,
) {
  val label = stringResource(R.string.join_event_code_label)
  val progress =
      pluralStringResource(
          R.plurals.join_event_code_progress,
          JoinCode.LENGTH,
          joinCode.length,
          JoinCode.LENGTH,
      )
  BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    val gaps = CODE_BOX_SPACING * (JoinCode.LENGTH - 1)
    val boxWidth = ((maxWidth - gaps) / JoinCode.LENGTH).coerceAtMost(CODE_BOX_MAX_WIDTH)
    BasicTextField(
        value = joinCode,
        onValueChange = onJoinCodeChange,
        singleLine = true,
        keyboardOptions =
            KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done,
            ),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier =
            Modifier.testTag(JoinEventScreenTestTags.JOIN_CODE_FIELD).semantics {
              contentDescription = label
              stateDescription = progress
            },
        decorationBox = {
          Row(
              horizontalArrangement = Arrangement.spacedBy(CODE_BOX_SPACING),
              modifier = Modifier.semantics { hideFromAccessibility() },
          ) {
            repeat(JoinCode.LENGTH) { index -> CodeBox(joinCode, index, boxWidth) }
          }
        },
    )
  }
}

/** The box of the [index]th character of [joinCode], [width] wide. */
@Composable
private fun CodeBox(joinCode: String, index: Int, width: Dp) {
  val colors = MaterialTheme.colorScheme
  val char = joinCode.getOrNull(index)
  val border =
      when {
        char != null && !JoinCode.isUsed(char) -> colors.error
        index == joinCode.length -> colors.primary
        else -> null
      }
  Box(
      contentAlignment = Alignment.Center,
      modifier =
          Modifier.width(width)
              .aspectRatio(CODE_BOX_ASPECT_RATIO)
              .background(MaterialTheme.shifterColors.inputBackground, CODE_BOX_SHAPE)
              .border(if (border != null) 2.dp else 1.dp, border ?: colors.outline, CODE_BOX_SHAPE),
  ) {
    Text(
        text = char?.toString().orEmpty(),
        color = colors.onBackground,
        // In dp rather than sp: the box does not grow with the font scale, so neither does its
        // text.
        fontSize = with(LocalDensity.current) { (width / 2).toSp() },
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier.testTag(JoinEventScreenTestTags.codeBox(index)),
    )
  }
}

private val CODE_BOX_MAX_WIDTH = 44.dp
private val CODE_BOX_SPACING = 8.dp
private const val CODE_BOX_ASPECT_RATIO = 0.8f
private val CODE_BOX_SHAPE = RoundedCornerShape(12.dp)

@Composable
internal fun ErrorText(error: JoinEventError) =
    // No Retry: the button next to it (Find or Apply) tries again.
    ErrorMessage(
        message = stringResource(error.messageRes()),
        testTag = JoinEventScreenTestTags.ERROR_MESSAGE,
        modifier = Modifier.fillMaxWidth(),
    )

/** Where the request stands, in the colors of the matching status of My Events. */
@Composable
internal fun StatusBadge(status: MembershipRequestStatus) {
  val text =
      when (status) {
        MembershipRequestStatus.PENDING -> R.string.join_event_status_pending
        MembershipRequestStatus.ACCEPTED -> R.string.join_event_status_accepted
        MembershipRequestStatus.REJECTED -> R.string.join_event_status_rejected
      }
  Pill(
      text = stringResource(text),
      colors = membershipStatusColors(status),
      modifier = Modifier.testTag(JoinEventScreenTestTags.APPLIED_MESSAGE),
      large = true,
  )
}

@StringRes
internal fun JoinEventError.messageRes(): Int =
    when (this) {
      JoinEventError.UNKNOWN_CODE -> R.string.join_event_error_unknown_code
      JoinEventError.NOT_SIGNED_IN -> R.string.join_event_error_not_signed_in
      JoinEventError.OFFLINE -> R.string.join_event_error_offline
      JoinEventError.PERMISSION_DENIED -> R.string.join_event_error_permission_denied
      JoinEventError.TEAMS_ADDED -> R.string.join_event_error_teams_added
      JoinEventError.UNEXPECTED -> R.string.join_event_error_unexpected
    }
