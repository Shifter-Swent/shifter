// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events.staff

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.swent.shifter.ui.events.WithdrawConsequence
import com.swent.shifter.ui.theme.ShifterTheme

@Composable
private fun WithdrawDialogPreview(consequence: WithdrawConsequence) {
  ShifterTheme {
    WithdrawDialog(
        eventTitle = "City Marathon",
        consequence = consequence,
        onConfirm = {},
        onDismiss = {},
    )
  }
}

@Preview
@Composable
private fun WithdrawDialogPendingPreview() {
  WithdrawDialogPreview(WithdrawConsequence.CANCEL_APPLICATION)
}

@Preview
@Composable
private fun WithdrawDialogAcceptedPreview() {
  WithdrawDialogPreview(WithdrawConsequence.LEAVE)
}

@Preview
@Composable
private fun WithdrawDialogManagerPreview() {
  WithdrawDialogPreview(WithdrawConsequence.LEAVE_AS_MANAGER)
}
