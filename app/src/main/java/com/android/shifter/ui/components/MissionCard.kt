// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.ui.theme.shifterColors

/**
 * One mission, drawn the same way for every role: a [RoundedCard] with the mission's [title], then
 * its [slot] and [team] on one line, and [trailing] on the right of them; under that header, the
 * [content] the role adds. The Planning, the manager's Overview and the organizer's Overview all
 * draw their missions with it, so a mission looks the same whoever opens it.
 *
 * [modifier] is applied inside the card's rounded corners, so a `clickable` on it keeps its ripple
 * in them.
 *
 * @param slot when the mission takes place, as the screen words it.
 * @param team the mission's team, after the slot; the slot alone when null.
 * @param accent the border's colour when the mission calls for attention, such as amber for one
 *   still short of people; the usual outline when null.
 * @param headerModifier for the header alone, e.g. to make only it tappable.
 * @param titleModifier for the title alone, e.g. for an accessibility action on it.
 * @param titleMaxLines the lines the title may take before it is cut, all of them by default.
 * @param subtitle what goes under the slot and team, inside the header, such as a pending label.
 * @param trailing what goes right of the title, such as a count, a pencil or a chevron.
 * @param content the role's own part of the card, under the header.
 */
@Composable
fun MissionCard(
    title: String,
    slot: String,
    team: String?,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    headerModifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    titleMaxLines: Int = Int.MAX_VALUE,
    subtitle: @Composable ColumnScope.() -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit = {},
) {
  RoundedCard(
      modifier = Modifier.clip(RoundedCardShape).then(modifier),
      borderColor = accent ?: MaterialTheme.colorScheme.outline,
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
          modifier = Modifier.fillMaxWidth().then(headerModifier),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
              text = title,
              style = MaterialTheme.typography.bodyMedium,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = titleMaxLines,
              overflow = TextOverflow.Ellipsis,
              modifier = titleModifier,
          )
          Text(
              text = team?.let { stringResource(R.string.mission_slot_team, slot, it) } ?: slot,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.shifterColors.mutedText,
          )
          subtitle()
        }
        trailing()
      }
      content()
    }
  }
}
