// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import com.swent.shifter.ui.theme.shifterColors

/** A row of [UnderlinedTab]s, followed by a full-width divider. */
@Composable
fun UnderlinedTabRow(modifier: Modifier = Modifier, tabs: @Composable RowScope.() -> Unit) {
  Column(modifier = modifier.fillMaxWidth()) {
    Row(modifier = Modifier.padding(horizontal = 24.dp), content = tabs)
    Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.shifterColors.divider))
  }
}

/**
 * A tab of an [UnderlinedTabRow]: its [label] above a bar, highlighted while [isSelected].
 *
 * @param width the tab's width, or [Dp.Unspecified] to size it with [modifier], such as
 *   `Modifier.weight(1f)` to share the row.
 * @param badgeCount a count shown in a badge after the label, such as the items to handle, or 0 for
 *   no badge.
 * @param badgeDescription what TalkBack says of the badge, such as "2 messages reported".
 */
@Composable
fun UnderlinedTab(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    width: Dp,
    modifier: Modifier = Modifier,
    badgeCount: Int = 0,
    badgeDescription: String? = null,
) {
  val colors = MaterialTheme.colorScheme
  val inset = if (width.isSpecified) 16.dp else 8.dp
  Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(6.dp),
      modifier =
          Modifier.then(if (width.isSpecified) Modifier.width(width) else Modifier)
              .semantics { selected = isSelected }
              .clickable(role = Role.Tab, onClick = onClick)
              // Narrower when the tabs share the row, so three still fit on a small phone.
              .padding(start = inset, end = inset, top = 8.dp)
              .then(modifier),
  ) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
          text = label,
          color = if (isSelected) colors.onBackground else MaterialTheme.shifterColors.tabInactive,
          fontSize = 14.sp,
          fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
      )
      if (badgeCount > 0) {
        // Read as its description rather than a bare number, when it has one.
        Badge(
            if (badgeDescription == null) Modifier
            else Modifier.clearAndSetSemantics { contentDescription = badgeDescription }
        ) {
          Text(badgeCount.toString())
        }
      }
    }
    Box(
        Modifier.fillMaxWidth()
            .height(2.dp)
            .clip(RoundedCornerShape(1.dp))
            .background(if (isSelected) colors.primary else MaterialTheme.shifterColors.divider)
    )
  }
}
