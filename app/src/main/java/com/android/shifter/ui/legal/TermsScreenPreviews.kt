// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.legal

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.swent.shifter.ui.theme.ShifterTheme

@Preview(showBackground = true)
@Composable
private fun TermsContentDarkPreview() {
  ShifterTheme(darkTheme = true) { TermsContent(leaving = false, onAccept = {}, onSignOut = {}) }
}

@Preview(showBackground = true)
@Composable
private fun TermsContentLightPreview() {
  ShifterTheme(darkTheme = false) { TermsContent(leaving = false, onAccept = {}, onSignOut = {}) }
}
