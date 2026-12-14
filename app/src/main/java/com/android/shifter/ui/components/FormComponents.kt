// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

/** The label shown above a form field. */
@Composable
fun FieldLabel(text: String) {
  Text(
      text = text,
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
 * @param supportingText shown under the field inside its frame, typically the error.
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
    isError: Boolean,
    enabled: Boolean,
    testTag: String,
    singleLine: Boolean = true,
    minLines: Int = 3,
    supportingText: (@Composable () -> Unit)? = null,
    imeAction: ImeAction? = null,
    onImeAction: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
) {
  val colorScheme = MaterialTheme.colorScheme
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    FieldLabel(label)
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        isError = isError,
        supportingText = supportingText,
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
                .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier),
    )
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
