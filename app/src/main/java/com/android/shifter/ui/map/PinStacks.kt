// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import com.swent.shifter.model.location.GeoPosition

/** How close two missions are to share one pin, in meters. */
private const val PIN_STACK_METERS = 10.0

/**
 * Missions that share a place, drawn as one pin: [top] is the mission the pin shows and a tap
 * selects, [others] are the missions it hides, in the order of the feed, and [position] is where
 * the pin stands: the place of the stack's first mission, so the pin stays put whichever is on top.
 */
internal data class PinStack(
    val top: MissionPin,
    val others: List<MissionPin>,
    val position: GeoPosition,
)

/**
 * Merges the [pins] closer than [PIN_STACK_METERS] to one another into stacks, so a place shared by
 * several missions is one pin that can be tapped instead of pins drawn over each other.
 *
 * A mission joins the first stack, in the order of [pins], whose first mission is within the
 * threshold. It is measured from that first mission rather than from the last one added, so a chain
 * of missions never drifts away from where its stack is. The mission on top of a stack is the one
 * of [selectedId] when it is in it, otherwise the first of the user's own missions in it, so their
 * small person is not hidden, otherwise the first of the stack. The stacks come in the order of
 * their first mission, and a mission alone makes a stack with no [PinStack.others].
 */
internal fun pinStacks(pins: List<MissionPin>, selectedId: String?): List<PinStack> {
  val groups = mutableListOf<MutableList<MissionPin>>()
  for (pin in pins) {
    val group = groups.firstOrNull {
      it.first().marker.position.distanceTo(pin.marker.position) <= PIN_STACK_METERS
    }
    if (group == null) groups.add(mutableListOf(pin)) else group.add(pin)
  }
  return groups.map { group ->
    val top =
        group.firstOrNull { it.marker.id == selectedId }
            ?: group.firstOrNull { it.isAssigned }
            ?: group.first()
    PinStack(top, group.filter { it !== top }, group.first().marker.position)
  }
}
