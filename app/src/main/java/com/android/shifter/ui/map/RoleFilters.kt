// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.ui.theme.ShifterTheme
import com.swent.shifter.ui.theme.shifterColors

/** The shadow under a chip, which lifts it off the map. */
private val CHIP_SHADOW = Shadow(radius = 6.dp, offset = DpOffset(0.dp, 2.dp), alpha = 0.25f)

/**
 * A chip per role of the people the map follows, with how many share their position: a tap hides
 * that role's dots, and a second shows them again. Scrolls sideways when the chips do not fit.
 *
 * @param filters the chips, as [MapViewModel.roleFilters] gives them; none draws nothing.
 * @param onToggle called with the role of the chip tapped.
 */
@Composable
internal fun RoleFilters(
    filters: List<RoleFilter>,
    onToggle: (PersonRole) -> Unit,
    modifier: Modifier = Modifier,
) {
  Row(
      modifier = modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    filters.forEach { RoleChip(it, onToggle) }
  }
}

@Composable
private fun RoleChip(filter: RoleFilter, onToggle: (PersonRole) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val muted = MaterialTheme.shifterColors.mutedText
  Row(
      modifier =
          // A 30 dp chip, drawn in a 48 dp touch target that stands for the row's padding.
          Modifier.minimumInteractiveComponentSize()
              .dropShadow(CircleShape, CHIP_SHADOW)
              .clip(CircleShape)
              .background(colors.surfaceContainer)
              .toggleable(
                  value = filter.shown,
                  role = Role.Checkbox,
                  onValueChange = { onToggle(filter.role) },
              )
              .padding(start = 10.dp, end = 12.dp, top = 7.dp, bottom = 7.dp)
              .testTag(MapScreenTestTags.roleFilter(filter.role)),
      horizontalArrangement = Arrangement.spacedBy(7.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    RoleSwatch(filter.role, filter.shown)
    Text(
        text = stringResource(filter.role.label),
        color = if (filter.shown) colors.onSurface else muted,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
    )
    Text(
        text = filter.count.toString(),
        modifier = Modifier.testTag(MapScreenTestTags.roleFilterCount(filter.role)),
        color = if (filter.shown) colors.onSurfaceVariant else muted,
        fontSize = 13.sp,
        maxLines = 1,
    )
  }
}

/**
 * The colour of the role's dots, filled while they are shown, a ring once hidden. In the dark
 * theme's colours, as the dots are drawn whatever the app's theme.
 */
@Composable
private fun RoleSwatch(role: PersonRole, shown: Boolean) {
  // Read here, outside the dark theme: a hidden organizer's light ring would vanish on a light
  // chip.
  val muted = MaterialTheme.shifterColors.mutedText
  ShifterTheme(darkTheme = true) {
    val colors = MaterialTheme.colorScheme
    val fill =
        when (role) {
          PersonRole.VOLUNTEER -> MaterialTheme.shifterColors.success
          PersonRole.MANAGER -> MaterialTheme.shifterColors.warning
          PersonRole.ORGANIZER -> colors.onSurface
        }
    // The organizer's light dot keeps its dark ring, so it reads on a light chip too.
    val ring = if (role == PersonRole.ORGANIZER) colors.inverseOnSurface else null
    val hiddenRing = if (role == PersonRole.ORGANIZER) muted else fill
    Swatch(fill, ring, hiddenRing, shown)
  }
}

@Composable
private fun Swatch(fill: Color, ring: Color?, hiddenRing: Color, shown: Boolean) {
  Canvas(Modifier.size(12.dp)) {
    if (shown) {
      drawCircle(fill)
      ring?.let {
        drawCircle(it, radius = size.minDimension / 2 - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
      }
    } else {
      val width = 1.5.dp.toPx()
      drawCircle(hiddenRing, radius = (size.minDimension - width) / 2, style = Stroke(width))
    }
  }
}

/** The name of a role on its chip. */
@get:StringRes
private val PersonRole.label: Int
  get() =
      when (this) {
        PersonRole.VOLUNTEER -> R.string.map_role_volunteers
        PersonRole.MANAGER -> R.string.map_role_managers
        PersonRole.ORGANIZER -> R.string.map_role_organizers
      }
