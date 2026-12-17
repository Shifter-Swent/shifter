// Co-authored-by: Codex (GPT-6) <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.ui.components.time.formatLastSynced
import com.swent.shifter.ui.theme.shifterColors
import java.time.Instant
import java.time.ZoneId

/**
 * How long a screen's data may come from the phone's cache before its [OfflineNotice] shows, shared
 * by every screen that says it is offline (#1050). Online, the cache answers first for a moment on
 * every opening: without this wait, the notice would flash each time.
 */
const val OFFLINE_NOTICE_GRACE_MILLIS = 2_000L

/** The test tags of [OfflineNotice]. */
object OfflineNoticeTestTags {
  /** The line saying when the data was last synced, under the notice's text. */
  const val LAST_SYNCED = "OfflineNoticeLastSynced"
}

/**
 * Says that what a screen shows was saved on the phone and may be out of date or incomplete, while
 * the backend cannot be reached. An amber banner, in the warning colors of the app, shown above
 * what it qualifies, which stays usable; it stays as long as the screen is offline, unlike a
 * snackbar that would leave while the data is still stale. A screen may also use it to explain that
 * an upcoming action needs a connection while the user can still fill in a draft.
 *
 * @param text what it says, by default that the data shown was saved and may be incomplete; a
 *   screen that may show nothing at all, such as the map's people, says what cannot be read.
 * @param lastSynced when the data shown was last up to date, said on a second line (#1055); null
 *   when the screen does not know, e.g. it was never synced on this phone, and the line is left
 *   out.
 */
@Composable
fun OfflineNotice(
    modifier: Modifier = Modifier,
    text: String = stringResource(R.string.offline_saved_data),
    lastSynced: Instant? = null,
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
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
          text = text,
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Medium,
          color = MaterialTheme.shifterColors.warning,
      )
      if (lastSynced != null) LastSynced(lastSynced)
    }
  }
}

/**
 * The line saying when the data was last synced, [at]. Whether it was today is decided once per
 * time shown: a notice left open past midnight keeps its wording until the next sync time.
 */
@Composable
private fun LastSynced(at: Instant) {
  val resources = LocalResources.current
  val text =
      remember(at, resources) {
        formatLastSynced(resources, at, Instant.now(), ZoneId.systemDefault())
      }
  Text(
      text = text,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.shifterColors.warning,
      modifier = Modifier.testTag(OfflineNoticeTestTags.LAST_SYNCED),
  )
}
