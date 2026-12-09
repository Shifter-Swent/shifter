// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.ui.theme.shifterColors

/**
 * Says that what a screen shows was saved on the phone and may be out of date or incomplete, while
 * the backend cannot be reached. An amber banner, in the warning colors of the app, shown above
 * what it qualifies, which stays usable; it stays as long as the screen is offline, unlike a
 * snackbar that would leave while the data is still stale.
 *
 * @param text what it says, by default that the data shown was saved and may be incomplete; a
 *   screen that may show nothing at all, such as the map's people, says what cannot be read.
 */
@Composable
fun OfflineNotice(
    modifier: Modifier = Modifier,
    text: String = stringResource(R.string.offline_saved_data),
) {
  Row(
      // Read as one sentence by screen readers: the icon only repeats it.
      modifier =
          modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(12.dp))
              .background(MaterialTheme.shifterColors.warningContainer)
              .padding(horizontal = 14.dp, vertical = 12.dp)
              .semantics(mergeDescendants = true) {},
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
        Icons.Outlined.CloudOff,
        contentDescription = null,
        tint = MaterialTheme.shifterColors.warning,
        modifier = Modifier.size(20.dp),
    )
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.shifterColors.warning,
    )
  }
}
