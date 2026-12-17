// Co-authored-by: OpenAI Codex (GPT-6) <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first

/** The label shown above a form field. */
@Composable
fun FieldLabel(text: String, modifier: Modifier = Modifier) {
  Text(
      text = text,
      modifier = modifier,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

/**
 * A labelled text field of a form. By default, a single-line field shows the keyboard's Next and
 * leaves the move to Compose's focus order, which goes to the next focusable element, not always a
 * field; a form that knows its next field passes [onImeAction] to go there (#1152).
 *
 * @param minLines lines shown when the field is empty, used only when [singleLine] is false.
 * @param error the validation message announced with the field and shown in its supporting area.
 * @param supportingText shown under the field when it has no [error].
 * @param imeAction the keyboard's action; by default Next on a single line, a new line on several.
 * @param onImeAction what the keyboard's action does, e.g. focus the next field; when null,
 *   Compose's default (Next moves the focus, Done hides the keyboard).
 * @param focusRequester lets the form move the focus to this field, e.g. from the previous one.
 */
@Composable
fun FormTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    enabled: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 3,
    supportingText: (@Composable () -> Unit)? = null,
    imeAction: ImeAction? = null,
    onImeAction: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    error: String? = null,
    errorTestTag: String = "${testTag}Error",
) {
  val colorScheme = MaterialTheme.colorScheme
  Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    FieldLabel(label, Modifier.semantics { hideFromAccessibility() })
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        isError = error != null,
        supportingText =
            if (error != null) {
              {
                // The editable field already announces the error. Keep its visible copy out of
                // speech.
                Box(Modifier.clearAndSetSemantics {}) { FormError(error, errorTestTag) }
              }
            } else supportingText,
        trailingIcon = error?.let { { FormErrorIcon(testTag) } },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else minLines,
        enabled = enabled,
        textStyle = MaterialTheme.typography.bodyMedium,
        shape = MaterialTheme.shapes.medium,
        colors =
            OutlinedTextFieldDefaults.colors(
                focusedContainerColor = colorScheme.surfaceVariant,
                unfocusedContainerColor = colorScheme.surfaceVariant,
                disabledContainerColor = colorScheme.surfaceVariant,
                errorContainerColor = colorScheme.surfaceVariant,
                unfocusedBorderColor = colorScheme.outline,
                disabledBorderColor = colorScheme.outline,
            ),
        keyboardOptions =
            KeyboardOptions(
                imeAction = imeAction ?: if (singleLine) ImeAction.Next else ImeAction.Default
            ),
        keyboardActions =
            onImeAction?.let { action -> KeyboardActions(onAny = { action() }) }
                ?: KeyboardActions.Default,
        modifier =
            Modifier.fillMaxWidth()
                .testTag(testTag)
                .semantics {
                  contentDescription = label
                  if (error != null) error(error)
                }
                .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier),
    )
  }
}

/** The validation message below a form control. */
@Composable
fun FormError(message: String, testTag: String) {
  Text(
      text = message,
      color = MaterialTheme.colorScheme.error,
      style = MaterialTheme.typography.bodySmall,
      modifier = Modifier.testTag(testTag),
  )
}

/** Test tags for the decorative icon shown beside text with a validation error. */
object FormErrorTestTags {
  /** Identifies the icon attached to the field with [fieldTestTag]. */
  fun icon(fieldTestTag: String) = "${fieldTestTag}ErrorIcon"
}

/** A visual cue for an invalid field whose message already describes the error. */
@Composable
fun FormErrorIcon(fieldTestTag: String) {
  Icon(
      imageVector = Icons.Outlined.ErrorOutline,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.error,
      modifier = Modifier.size(20.dp).testTag(FormErrorTestTags.icon(fieldTestTag)),
  )
}

/** Allows a clickable control to receive validation focus even in touch mode. */
internal fun Modifier.focusOnError(inError: Boolean): Modifier =
    if (inError) focusProperties { canFocus = true } else this

/** Brings a field and its supporting text into view before focusing its input. */
internal class FormFieldFocus {
  val focusRequester = FocusRequester()
  private val relocation = BringIntoViewRequester()
  private val coordinates = mutableStateOf<LayoutCoordinates?>(null)
  val container = Modifier.bringIntoViewRequester(relocation).onPlaced { coordinates.value = it }
  val input = Modifier.focusRequester(focusRequester)

  suspend fun reveal() {
    snapshotFlow { coordinates.value?.isAttached == true }.first { it }
    relocation.bringIntoView()
    focusRequester.requestFocus()
  }
}

/** Reacts to a rejected submission, including when a second submit finds the same errors. */
@Composable
internal fun RevealFormError(rejectedSubmissions: Int, target: FormFieldFocus?) {
  val lastHandled = remember { mutableIntStateOf(rejectedSubmissions) }
  LaunchedEffect(rejectedSubmissions, target) {
    if (target != null && rejectedSubmissions != lastHandled.intValue) {
      target.reveal()
      lastHandled.intValue = rejectedSubmissions
    }
  }
}

/**
 * The full-width submit button of a form. While [isLoading], it shows a progress indicator instead
 * of [text]. For a standalone action such as Apply, use PrimaryButton instead.
 *
 * @param loadingIndicatorTestTag test tag of the progress indicator, none when null.
 */
@Composable
fun FormPrimaryButton(
    text: String,
    onClick: () -> Unit,
    testTag: String,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    loadingIndicatorTestTag: String? = null,
) {
  Button(
      onClick = onClick,
      enabled = enabled,
      shape = MaterialTheme.shapes.medium,
      modifier = Modifier.fillMaxWidth().height(48.dp).testTag(testTag),
  ) {
    if (isLoading) {
      ShifterLoadingIndicator(
          modifier = loadingIndicatorTestTag?.let { Modifier.testTag(it) } ?: Modifier,
          size = ShifterLoadingIndicatorDefaults.SmallSize,
          color = MaterialTheme.colorScheme.onPrimary,
      )
    } else {
      Text(
          text = text,
          style = MaterialTheme.typography.labelLarge,
          fontWeight = FontWeight.SemiBold,
      )
    }
  }
}
