// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.ui.theme.shifterColors

/**
 * Figma "Settings · Notifications", frame 5: says that Android shows no notification of Shifter,
 * whatever the switches below say, with a button to the app's system settings where they can be
 * turned on again (#764). Shown at the top of the Notifications section while they are off.
 */
@Composable
internal fun NotificationsOffBanner(onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
  val shape = RoundedCornerShape(16.dp)
  Column(
      modifier =
          modifier
              .fillMaxWidth()
              .clip(shape)
              .background(MaterialTheme.shifterColors.warningContainer)
              .border(1.dp, MaterialTheme.shifterColors.warning, shape)
              .padding(14.dp)
              .testTag(SettingsScreenTestTags.NOTIFICATIONS_OFF_BANNER),
      verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // The title and its explanation are read as one: the icon only repeats the title.
    Row(
        modifier = Modifier.semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
      Icon(
          Icons.Outlined.NotificationsOff,
          contentDescription = null,
          tint = MaterialTheme.shifterColors.warning,
          modifier = Modifier.size(20.dp),
      )
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.settings_notifications_off_title),
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = stringResource(R.string.settings_notifications_off_text),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
      }
    }
    OutlinedButton(
        onClick = onOpenSettings,
        modifier =
            Modifier.fillMaxWidth()
                .height(48.dp)
                .testTag(SettingsScreenTestTags.OPEN_NOTIFICATION_SETTINGS_BUTTON),
        shape = RoundedCornerShape(14.dp),
    ) {
      Text(
          text = stringResource(R.string.settings_notifications_off_open),
          fontSize = 13.sp,
          fontWeight = FontWeight.SemiBold,
      )
    }
  }
}
