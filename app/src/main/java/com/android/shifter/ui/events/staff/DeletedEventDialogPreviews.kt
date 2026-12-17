// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events.staff

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.swent.shifter.ui.theme.ShifterTheme

@Preview
@Composable
private fun DeletedEventDialogPreview() {
  ShifterTheme { DeletedEventDialog(eventTitle = "City Marathon", onRemove = {}, onDismiss = {}) }
}
