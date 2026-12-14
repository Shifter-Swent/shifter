// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.swent.shifter.ui.theme.ShifterTheme

// Previews of NotificationsOffBanner, kept apart from the banner itself: they are tooling the IDE
// renders and no test ever runs, so coverage is told to leave this file alone.

@Preview(name = "Light")
@Composable
private fun NotificationsOffBannerLightPreview() = BannerPreview(darkTheme = false)

@Preview(name = "Dark")
@Composable
private fun NotificationsOffBannerDarkPreview() = BannerPreview(darkTheme = true)

/** The banner on the screen's background, in the light or the dark theme. */
@Composable
private fun BannerPreview(darkTheme: Boolean) {
  ShifterTheme(darkTheme = darkTheme) {
    Box(modifier = Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) {
      NotificationsOffBanner(onOpenSettings = {})
    }
  }
}
