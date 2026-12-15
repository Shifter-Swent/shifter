// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.model.location.GeoPosition

/**
 * The test tags of a form's [PlaceOnMap], which each form names after itself, so its tests and its
 * Testing board keep their own names.
 *
 * @property map the box holding the map.
 * @property remove the button that removes the place.
 */
data class PlaceOnMapTestTags(val map: String, val remove: String)

private val MAP_SHAPE = RoundedCornerShape(20.dp)

/**
 * The place of a form, picked under the pin of a [CenterPinPicker] and never typed as numbers
 * (#747), shared by the event and the mission forms so it reads and works the same in both: the map
 * in a box with rounded corners and a fine border, and over it, once a point is picked, a button
 * that removes it and keeps the address. The form keeps its address field, its errors and its rule,
 * which differ between the two, and gives the box its size through [modifier].
 *
 * In a scrolling form, the page would take the vertical drags meant for the map: [onTouchChange]
 * reports when a finger lands on the map and when the last one leaves it, for the form to hold its
 * scroll meanwhile.
 *
 * @param pinLabel what the pin says, e.g. "Event location".
 * @param initialCenter where the map opens with no [position], or else the app's default place.
 * @param enabled false while the form saves or is read-only: the map then takes no gesture and the
 *   point cannot be removed.
 */
@Composable
fun PlaceOnMap(
    position: GeoPosition?,
    onPick: (GeoPosition) -> Unit,
    onRemove: () -> Unit,
    pinLabel: String,
    tags: PlaceOnMapTestTags,
    modifier: Modifier = Modifier,
    initialCenter: GeoPosition? = null,
    enabled: Boolean = true,
    onTouchChange: (touching: Boolean) -> Unit = {},
) {
  PlaceOnMap(position, onRemove, tags, modifier, enabled, onTouchChange) { map ->
    CenterPinPicker(
        selected = position,
        onSelect = onPick,
        pinLabel = pinLabel,
        modifier = map,
        initialCenter = initialCenter,
        enabled = enabled,
    )
  }
}

/**
 * The [PlaceOnMap] drawing [picker] in the modifier it is given, which a test replaces with a
 * stand-in.
 */
@Composable
internal fun PlaceOnMap(
    position: GeoPosition?,
    onRemove: () -> Unit,
    tags: PlaceOnMapTestTags,
    modifier: Modifier,
    enabled: Boolean,
    onTouchChange: (Boolean) -> Unit,
    picker: @Composable (Modifier) -> Unit,
) {
  // Read when a touch changes rather than keyed on: a new lambda at each recomposition of the form
  // would restart the watch, and end the touch, as the touch itself recomposes the form.
  val currentOnTouchChange by rememberUpdatedState(onTouchChange)
  Box(modifier.clip(MAP_SHAPE).testTag(tags.map)) {
    picker(
        Modifier.fillMaxSize()
            .then(
                if (enabled) Modifier.watchTouches { currentOnTouchChange(it) }
                else Modifier.blockTouches()
            )
    )
    if (position != null) {
      TextButton(
          onClick = onRemove,
          enabled = enabled,
          colors =
              ButtonDefaults.textButtonColors(
                  containerColor = MaterialTheme.colorScheme.surface,
                  disabledContainerColor = MaterialTheme.colorScheme.surface,
              ),
          modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).testTag(tags.remove),
      ) {
        Text(stringResource(R.string.map_remove_place), fontWeight = FontWeight.SemiBold)
      }
    }
    // Over the map rather than around it: the native map draws over what is behind it.
    Box(
        Modifier.matchParentSize()
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, MAP_SHAPE)
    )
  }
}

/**
 * Reports to [onTouchChange] when a finger lands here and when the last one leaves, before the map
 * and the page read the touches, consuming none. Leaving mid-touch reports the touch over, so the
 * page is not left holding its scroll.
 */
private fun Modifier.watchTouches(onTouchChange: (Boolean) -> Unit) =
    pointerInput(Unit) {
      var touching = false
      try {
        awaitPointerEventScope {
          while (true) {
            val pressed = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
            if (pressed != touching) {
              touching = pressed
              onTouchChange(pressed)
            }
          }
        }
      } finally {
        if (touching) onTouchChange(false)
      }
    }

/**
 * Takes every touch before what is under it, so a disabled map neither moves nor picks: the native
 * map drops the touches it finds consumed.
 */
private fun Modifier.blockTouches() =
    pointerInput(Unit) {
      awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
      }
    }
