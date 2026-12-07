// Co-authored-by: Claude Fable 5.1 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import com.swent.shifter.model.location.GeoPosition
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * A form that places something by a point picked on a map, never typed as numbers (#747): what the
 * picker's lifecycle, [LocationPicking], reads and writes on its state. The mission and the event
 * forms implement it on their UI states.
 *
 * @param S the implementing state, which the two writers return as it is.
 */
interface LocationPickingForm<S : LocationPickingForm<S>> {
  /** The point picked, or null while there is none. */
  val position: GeoPosition?

  /** Whether the map to pick the point on is open. */
  val isPickingLocation: Boolean

  /** The point picked on the open map, not used until it is confirmed. */
  val locationDraft: GeoPosition?

  /** This state with the map open or closed, and the given point picked on it. */
  fun withPicker(isPickingLocation: Boolean, locationDraft: GeoPosition?): S

  /** This state with [position] as its point, or none. */
  fun withPosition(position: GeoPosition?): S
}

/**
 * The lifecycle of a form's map picker (#303, #408), shared by the mission and the event forms so
 * picking a place works the same in both: the map opens on the form's current point, the point
 * picked is a draft until it is confirmed, and closing the map leaves the point as it was.
 */
internal class LocationPicking<S : LocationPickingForm<S>>(private val state: MutableStateFlow<S>) {

  /** Opens the map on the form's point, or with no draft when it has none. */
  fun open() {
    state.update { it.withPicker(isPickingLocation = true, locationDraft = it.position) }
  }

  /** Moves the point picked on the open map, without touching the form yet. */
  fun moveTo(position: GeoPosition) {
    state.update { if (it.isPickingLocation) it.withPicker(true, position) else it }
  }

  /** Closes the map and leaves the point as it was. */
  fun close() {
    state.update { it.withPicker(isPickingLocation = false, locationDraft = null) }
  }

  /**
   * What confirming the map writes: the point picked, with the map closed. Applied by the caller
   * through its own edit, so the form is revalidated as for any other change. Null when no point
   * was picked, or the point picked is the form's already: the caller then just closes the map,
   * leaving the form and its errors as they are.
   */
  fun confirmed(): ((S) -> S)? {
    val draft = state.value.locationDraft?.takeIf { it != state.value.position } ?: return null
    return { form ->
      form.withPosition(draft).withPicker(isPickingLocation = false, locationDraft = null)
    }
  }
}
