// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import com.swent.shifter.model.location.GeoPosition
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The missions that share a place, merged into one pin. */
class PinStacksTest {

  /**
   * A mission [metersNorth] meters north of the entrance, about: a degree of latitude is 111 km.
   */
  private fun pin(id: String, metersNorth: Double = 0.0, isAssigned: Boolean = false) =
      MissionPin(
          marker = MapMarker(id, GeoPosition(46.5191 + metersNorth / 111_195.0, 6.5668), id),
          phase = MissionPhase.UPCOMING,
          startTime = "10:00",
          endTime = "12:00",
          startAt = Instant.EPOCH,
          endAt = Instant.EPOCH,
          isAssigned = isAssigned,
      )

  private fun List<PinStack>.tops() = map { it.top.marker.id }

  @Test
  fun pinStacks_withNoMission_makesNoStack() {
    assertTrue(pinStacks(emptyList(), selectedId = null).isEmpty())
  }

  @Test
  fun pinStacks_withMissionsAtTheSamePlace_makesOneStack() {
    val stacks = pinStacks(listOf(pin("a"), pin("b")), selectedId = null)

    assertEquals(1, stacks.size)
    assertEquals("a", stacks.single().top.marker.id)
    assertEquals(listOf("b"), stacks.single().others.map { it.marker.id })
  }

  @Test
  fun pinStacks_withAloneMission_hidesNothing() {
    val stack = pinStacks(listOf(pin("a")), selectedId = null).single()

    assertTrue(stack.others.isEmpty())
  }

  @Test
  fun pinStacks_justUnderTheThreshold_merges() {
    assertEquals(1, pinStacks(listOf(pin("a"), pin("b", 9.0)), selectedId = null).size)
  }

  @Test
  fun pinStacks_justOverTheThreshold_keepsThemApart() {
    assertEquals(
        listOf("a", "b"),
        pinStacks(listOf(pin("a"), pin("b", 11.0)), selectedId = null).tops(),
    )
  }

  @Test
  fun pinStacks_putsTheFirstOfTheFeedOnTop() {
    val stack = pinStacks(listOf(pin("a"), pin("b"), pin("c")), selectedId = null).single()

    assertEquals("a", stack.top.marker.id)
    assertEquals(listOf("b", "c"), stack.others.map { it.marker.id })
  }

  @Test
  fun pinStacks_putsTheSelectedOnTop() {
    val stack = pinStacks(listOf(pin("a"), pin("b"), pin("c")), selectedId = "b").single()

    assertEquals("b", stack.top.marker.id)
    assertEquals(listOf("a", "c"), stack.others.map { it.marker.id })
  }

  @Test
  fun pinStacks_withASelectedElsewhere_changesNoOtherStack() {
    val pins = listOf(pin("a"), pin("b"), pin("far", 500.0))

    val stacks = pinStacks(pins, selectedId = "far")

    assertEquals(listOf("a", "far"), stacks.tops())
    assertEquals(listOf("b"), stacks.first().others.map { it.marker.id })
  }

  @Test
  fun pinStacks_withAnUnknownSelected_putsTheFirstOnTop() {
    assertEquals(listOf("a"), pinStacks(listOf(pin("a"), pin("b")), selectedId = "x").tops())
  }

  @Test
  fun pinStacks_keepsTheOrderOfTheFeedBetweenStacks() {
    val pins = listOf(pin("a"), pin("far", 500.0), pin("b"))

    assertEquals(listOf("a", "far"), pinStacks(pins, selectedId = null).tops())
  }

  @Test
  fun pinStacks_measuresFromTheFirstMission_soAChainDoesNotDrift() {
    // Each is 8 m from the next, but the third is 16 m from the first: it stands apart.
    val pins = listOf(pin("a"), pin("b", 8.0), pin("c", 16.0))

    val stacks = pinStacks(pins, selectedId = null)

    assertEquals(listOf("a", "c"), stacks.tops())
    assertEquals(listOf("b"), stacks.first().others.map { it.marker.id })
  }

  @Test
  fun pinStacks_withNoSelected_putsTheUsersOwnMissionOnTop() {
    val pins = listOf(pin("a"), pin("mine", isAssigned = true), pin("c"))

    val stack = pinStacks(pins, selectedId = null).single()

    assertEquals("mine", stack.top.marker.id)
    assertEquals(listOf("a", "c"), stack.others.map { it.marker.id })
  }

  @Test
  fun pinStacks_putsTheSelectedOnTopOfTheUsersOwn() {
    val pins = listOf(pin("mine", isAssigned = true), pin("b"))

    assertEquals(listOf("b"), pinStacks(pins, selectedId = "b").tops())
  }

  @Test
  fun pinStacks_standsAtTheFirstMission_whicheverIsOnTop() {
    val first = pin("a")
    val pins = listOf(first, pin("b", 8.0))

    assertEquals(first.marker.position, pinStacks(pins, selectedId = "b").single().position)
  }
}
