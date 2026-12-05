// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.ui.theme.shifterColors

/**
 * Says that what it is shown on was saved on this phone but not confirmed by the backend yet, e.g.
 * created offline: it is sent once the connection is back, and the label goes then. Muted, as
 * nothing has to be done about it.
 */
@Composable
fun PendingSyncLabel(modifier: Modifier = Modifier) {
  Row(
      // Read as one phrase by screen readers: the icon only repeats it.
      modifier = modifier.semantics(mergeDescendants = true) {},
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
        Icons.Outlined.CloudOff,
        contentDescription = null,
        tint = MaterialTheme.shifterColors.mutedText,
        modifier = Modifier.size(14.dp),
    )
    Text(
        text = stringResource(R.string.pending_sync),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.shifterColors.mutedText,
    )
  }
}
