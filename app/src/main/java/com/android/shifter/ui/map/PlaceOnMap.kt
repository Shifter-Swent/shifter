// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.swent.shifter.R

/**
 * The test tags of a form's [PlaceOnMap], which each form names after itself, so its tests and its
 * Testing board keep their own names, as with [LocationPickerDialog].
 *
 * @property summary the line that shows the place chosen.
 * @property pick the button that opens the map.
 * @property remove the button that removes the place.
 */
data class PlaceOnMapTestTags(val summary: String, val pick: String, val remove: String)

/**
 * The place of a form, chosen on the map and never typed as numbers (#747), shared by the event and
 * the mission forms so it reads and works the same in both. With a place, a line shows it by its
 * [address], or as "Place chosen" while the address is empty; then a button opens the map, to
 * choose the place or change it, and another removes it. The form keeps its address field, its
 * errors and its rule, which differ between the two.
 *
 * @param hasPlace whether a point was chosen.
 * @param canPick whether the map can open, e.g. not before the event it opens on has loaded.
 * @param canRemove whether to offer removing the place: by default once a point is chosen, but a
 *   form that removes the address along with it offers it for an address alone too.
 * @param enabled false while the form saves or is read-only, which disables both buttons.
 */
@Composable
fun PlaceOnMap(
    hasPlace: Boolean,
    address: String,
    onPick: () -> Unit,
    onRemove: () -> Unit,
    tags: PlaceOnMapTestTags,
    modifier: Modifier = Modifier,
    canPick: Boolean = true,
    canRemove: Boolean = hasPlace,
    enabled: Boolean = true,
) {
  Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (hasPlace) {
      Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
            Icons.Outlined.LocationOn,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = address.trim().ifEmpty { stringResource(R.string.map_place_chosen) },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag(tags.summary),
        )
      }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      OutlinedButton(
          onClick = onPick,
          enabled = enabled && canPick,
          shape = MaterialTheme.shapes.medium,
          modifier = Modifier.testTag(tags.pick),
      ) {
        Icon(Icons.Outlined.Map, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(
            text =
                stringResource(
                    if (hasPlace) R.string.map_change_on_map else R.string.map_choose_on_map
                ),
            modifier = Modifier.padding(start = 8.dp),
        )
      }
      if (canRemove) {
        TextButton(
            onClick = onRemove,
            enabled = enabled,
            modifier = Modifier.testTag(tags.remove),
        ) {
          Text(stringResource(R.string.map_remove_place))
        }
      }
    }
  }
}
