// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.swent.shifter.R
import com.swent.shifter.ui.theme.shifter_mutedText

/**
 * Says that what a screen shows was saved on the phone and may be out of date or incomplete, while
 * the backend cannot be reached. It is shown above what it qualifies, which stays usable.
 */
@Composable
fun OfflineNotice(modifier: Modifier = Modifier) {
  Text(
      text = stringResource(R.string.offline_saved_data),
      style = MaterialTheme.typography.bodySmall,
      color = shifter_mutedText,
      modifier = modifier,
  )
}
