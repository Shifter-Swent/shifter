// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.mission

import com.swent.shifter.model.location.GeoPosition
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [Mission.conflictsWith], [Mission.overlaps], [MissionLocation] and [isCompleted].
 */
class MissionTest {

  @Test
  fun isGeoTimed_followsTheLocation() {
    assertTrue(geoTimed(10, 11).isGeoTimed)
    assertTrue(addressOnly(10, 11).isGeoTimed)
    assertFalse(geoTimed(10, 11).copy(location = null).isGeoTimed)
  }

  @Test
  fun hasPoint_followsThePointOfTheLocation() {
    assertTrue(geoTimed(10, 11).hasPoint)
    assertFalse(addressOnly(10, 11).hasPoint)
    assertFalse(geoTimed(10, 11).copy(location = null).hasPoint)
  }

  @Test
  fun conflictsWith_overlappingSlotsOfTheSameTeam_returnsTrue() {
    assertConflict(true, geoTimed(10, 12), geoTimed(11, 13))
  }

  @Test
  fun conflictsWith_sameStartOrSameEnd_returnsTrue() {
    assertConflict(true, geoTimed(10, 12), geoTimed(10, 11))
    assertConflict(true, geoTimed(10, 12), geoTimed(11, 12))
  }

  @Test
  fun conflictsWith_slotInsideAnother_returnsTrue() {
    assertConflict(true, geoTimed(9, 14), geoTimed(10, 11))
  }

  @Test
  fun conflictsWith_adjacentSlots_returnsFalse() {
    assertConflict(false, geoTimed(10, 11), geoTimed(11, 12))
  }

  @Test
  fun conflictsWith_separateSlots_returnsFalse() {
    assertConflict(false, geoTimed(10, 11), geoTimed(12, 13))
  }

  @Test
  fun conflictsWith_differentTeams_returnsFalse() {
    assertConflict(false, geoTimed(10, 12), geoTimed(10, 12).copy(teamId = "team-bar"))
  }

  @Test
  fun conflictsWith_noTeam_returnsFalse() {
    assertConflict(
        false,
        geoTimed(10, 12).copy(teamId = null),
        geoTimed(10, 12).copy(teamId = null),
    )
  }

  @Test
  fun conflictsWith_missionWithoutLocation_returnsFalse() {
    assertConflict(false, geoTimed(10, 12), geoTimed(10, 12).copy(location = null))
  }

  @Test
  fun conflictsWith_missionPlacedByItsAddressAlone_returnsTrue() {
    // A team cannot be in two places at once, whether or not those places are on the map.
    assertConflict(true, geoTimed(10, 12), addressOnly(10, 12))
    assertConflict(true, addressOnly(10, 12), addressOnly(10, 12))
  }

  @Test
  fun conflictsWith_differentEvents_returnsFalse() {
    assertConflict(false, geoTimed(10, 12), geoTimed(10, 12).copy(eventId = "event-2"))
  }

  @Test
  fun overlaps_slotsOfAnyTeamOrPlace_comparesTheTimesOnly() {
    val general = geoTimed(10, 12).copy(teamId = null, location = null)

    assertTrue(general.overlaps(geoTimed(11, 13)))
    assertFalse(general.overlaps(geoTimed(12, 13)))
    assertFalse(geoTimed(12, 13).overlaps(general))
  }

  // The coordinate ranges are checked by GeoPosition, see GeoPositionTest.
  @Test
  fun location_rejectsABlankAddress() {
    assertThrows(IllegalArgumentException::class.java) {
      MissionLocation(" ", GeoPosition(46.21, 6.14))
    }
  }

  @Test
  fun location_withoutAPoint_keepsItsAddress() {
    val location = MissionLocation("Rue de Lausanne 1, Genève")

    assertEquals("Rue de Lausanne 1, Genève", location.address)
    assertNull(location.position)
  }

  @Test
  fun location_withoutAPoint_stillRejectsABlankAddress() {
    assertThrows(IllegalArgumentException::class.java) { MissionLocation(" ") }
  }

  /** Checks [expected] both ways, since a conflict does not depend on which mission comes first. */
  @Test
  fun isCompleted_beforeItsEnd_isFalseUntilClosedByHand() {
    assertFalse(isCompleted(completed = false, endAt = at(12), now = at(11)))
    assertTrue(isCompleted(completed = true, endAt = at(12), now = at(11)))
  }

  @Test
  fun isCompleted_fromItsEnd_isTrueWithoutBeingClosed() {
    assertTrue(isCompleted(completed = false, endAt = at(12), now = at(12)))
    assertTrue(isCompleted(completed = false, endAt = at(12), now = at(13)))
  }

  // ── requireFreeAssignees (#784) ──

  /**
   * A mission may be created already completed, closed by hand or over, with the assignees it is
   * written with: recording a shift after the fact is allowed on purpose, by the app and the rules
   * alike (#1122).
   */
  @Test
  fun requireValidCreation_ofAMissionClosedByHand_keepsItsAssignees() {
    requireValidCreation(geoTimed(9, 10).copy(assigneeIds = listOf("ann"), completed = true))
  }

  @Test
  fun requireValidCreation_ofAMissionEndingNow_keepsItsAssignees() {
    val mission = geoTimed(9, 10).copy(assigneeIds = listOf("ann"))

    // From its very end, it is completed, and still created with its assignees.
    assertTrue(isCompleted(mission.completed, mission.endAt, now = mission.endAt))
    requireValidCreation(mission)
  }

  @Test
  fun requireValidCreation_ofAMissionAlreadyOver_keepsItsAssignees() {
    val mission = geoTimed(9, 10).copy(assigneeIds = listOf("ann"))

    assertTrue(isCompleted(mission.completed, mission.endAt, mission.endAt.plusSeconds(3_600)))
    requireValidCreation(mission)
  }

  @Test
  fun requireFreeAssignees_onAnOverlappingMission_throws() {
    // Any mission they hold counts, even one of no team and no place.
    val held =
        mission("held", 10, 12).copy(teamId = null, location = null, assigneeIds = listOf("ana"))

    val failure =
        assertThrows(MissionOverlapException::class.java) {
          requireFreeAssignees(listOf(adding("ana", 11, 13)), listOf(held))
        }

    assertEquals("held", failure.conflictingMission.id)
    assertEquals("ana", failure.busyUserId)
  }

  @Test
  fun requireFreeAssignees_onMissionsThatOnlyTouch_passes() {
    val held = mission("held", 10, 12).copy(assigneeIds = listOf("ana"))

    requireFreeAssignees(listOf(adding("ana", 12, 13)), listOf(held))
  }

  @Test
  fun requireFreeAssignees_twiceAtTheSameTimeInOneCall_throws() {
    val first = adding("ana", 10, 12, id = "first")
    val second = adding("ana", 11, 13, id = "second")

    assertThrows(MissionOverlapException::class.java) {
      requireFreeAssignees(listOf(first, second), emptyList())
    }
  }

  @Test
  fun requireFreeAssignees_ofSomeoneAlreadyOnTheMission_passes() {
    // Already booked twice by hand: only who is added now is checked, so a repeated call passes.
    val stored = mission("wanted", 10, 12).copy(assigneeIds = listOf("ana"))
    val updated = stored.copy(assigneeIds = listOf("ana", "ben"))
    val held = mission("held", 11, 13).copy(assigneeIds = listOf("ana"))

    requireFreeAssignees(listOf(stored to updated), listOf(held, updated))
  }

  @Test
  fun withAdded_keepsTheAssigneesAndAddsOnlyWhoIsNew() {
    val mission = geoTimed(10, 12).copy(volunteersNeeded = 3, assigneeIds = listOf("ana"))

    val updated = mission.withAdded(listOf("ben", "ana", "eva"), now = at(9))

    assertEquals(listOf("ana", "ben", "eva"), updated!!.assigneeIds)
  }

  @Test
  fun withAdded_withNobodyNew_changesNothingEvenOnceCompleted() {
    val mission = geoTimed(10, 12).copy(volunteersNeeded = 1, assigneeIds = listOf("ana"))

    // Already full and over: a repeated write is not refused for either.
    assertNull(mission.withAdded(listOf("ana"), now = at(13)))
  }

  @Test
  fun withAdded_toACompletedMission_isRefusedBeforeTheRoom() {
    val closed = geoTimed(10, 12).copy(volunteersNeeded = 1, completed = true)
    val ended = geoTimed(10, 12).copy(volunteersNeeded = 1)

    assertThrows(MissionCompletedException::class.java) {
      closed.withAdded(listOf("ana", "ben"), now = at(9))
    }
    assertThrows(MissionCompletedException::class.java) {
      ended.withAdded(listOf("ana"), now = at(12))
    }
  }

  @Test
  fun withAdded_aboveTheVolunteersNeeded_isRefused() {
    val mission = geoTimed(10, 12).copy(volunteersNeeded = 2, assigneeIds = listOf("ana"))

    val refused =
        assertThrows(AssigneesAboveVolunteersException::class.java) {
          mission.withAdded(listOf("ben", "eva"), now = at(9))
        }
    assertEquals(2, refused.volunteersNeeded)
  }

  @Test
  fun requireValidAdditions_withSomeoneTwiceInAList_isRefused() {
    requireValidAdditions(mapOf("m1" to listOf("ana"), "m2" to listOf("ana")))
    assertThrows(IllegalArgumentException::class.java) {
      requireValidAdditions(mapOf("m1" to listOf("ana", "ana")))
    }
  }

  @Test
  fun requireValidAdditions_withAnIdOutsideTheMissions_isRefused() {
    assertThrows(IllegalArgumentException::class.java) {
      requireValidAdditions(mapOf("" to listOf("ana")))
    }
    for (id in listOf("m1/checkIns/ana", ".", "..", "__m1__")) {
      assertThrows(id, IllegalArgumentException::class.java) {
        requireValidAdditions(mapOf(id to listOf("ana")))
      }
    }
    // Only a whole id made of dots, or wrapped in double underscores, is refused.
    requireValidAdditions(mapOf("..." to listOf("ana"), "__m1" to listOf("ana")))
  }

  @Test
  fun requireValidAdditions_aboveTheMissionCap_isRefused() {
    // 100 missions, the most one call takes, whatever the number of people.
    val fits = (1..100).associate { "m$it" to listOf("user-$it", "user-${it + 100}") }
    requireValidAdditions(fits)
    // The empty list adds no one and is not counted.
    requireValidAdditions(fits + ("m0" to emptyList()))

    assertThrows(IllegalArgumentException::class.java) {
      requireValidAdditions(fits + ("m101" to listOf("user-1")))
    }
  }

  private fun assertConflict(expected: Boolean, a: Mission, b: Mission) {
    assertEquals(expected, a.conflictsWith(b))
    assertEquals(expected, b.conflictsWith(a))
  }

  /** A GeoTimed mission of `team-logistics` from [startHour] to [endHour] on the same day. */
  private fun geoTimed(startHour: Int, endHour: Int) =
      Mission(
          eventId = "event-1",
          title = "Sort the food donations",
          description = "",
          teamId = "team-logistics",
          volunteersNeeded = 2,
          startAt = at(startHour),
          endAt = at(endHour),
          location = MissionLocation("Rue de Lausanne 1, Genève", GeoPosition(46.21, 6.14)),
          createdAt = at(0),
      )

  /** The same mission with its place kept by its address alone, with no point. */
  private fun addressOnly(startHour: Int, endHour: Int) =
      geoTimed(startHour, endHour).copy(location = MissionLocation("Rue de Lausanne 1, Genève"))

  private fun at(hour: Int): Instant =
      Instant.parse("2026-06-20T00:00:00Z").plusSeconds(hour * 3600L)

  private fun mission(id: String, startHour: Int, endHour: Int) =
      geoTimed(startHour, endHour).copy(id = id)

  /** The mission [id] from [startHour] to [endHour], before and after [userId] is added to it. */
  private fun adding(userId: String, startHour: Int, endHour: Int, id: String = "wanted") =
      mission(id, startHour, endHour).let { it to it.copy(assigneeIds = listOf(userId)) }
}
