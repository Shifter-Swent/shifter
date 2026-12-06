// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.legal

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.swent.shifter.ui.theme.ShifterTheme

@Preview(showBackground = true)
@Composable
private fun TermsContentNewUserDarkPreview() {
  ShifterTheme(darkTheme = true) {
    TermsContent(updated = false, leaving = false, onAccept = {}, onSignOut = {})
  }
}

@Preview(showBackground = true)
@Composable
private fun TermsContentUpdatedLightPreview() {
  ShifterTheme(darkTheme = false) {
    TermsContent(updated = true, leaving = false, onAccept = {}, onSignOut = {})
  }
}
