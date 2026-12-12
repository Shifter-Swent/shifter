// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.model.checkin

import com.swent.shifter.model.checkin.CheckInEligibility.Eligible
import com.swent.shifter.model.checkin.CheckInEligibility.Ineligible
import com.swent.shifter.model.checkin.CheckInEligibility.Reason
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.location.MeasuredPosition
import com.swent.shifter.model.location.accurate
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionLocation
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class CheckInEligibilityTest {

  private val start = Instant.parse("2026-11-07T14:00:00Z")
  private val end = Instant.parse("2026-11-07T15:30:00Z")
  private val opening = start - CheckInRules.OPENS_BEFORE_START
  private val place = GeoPosition(46.5191, 6.5668)
  private val mission =
      Mission(
          eventId = "event",
          title = "Bar",
          description = "Serve drinks",
          volunteersNeeded = 2,
          startAt = start,
          endAt = end,
          location = MissionLocation("Rolex Learning Center", place),
          createdAt = Instant.parse("2026-10-01T00:00:00Z"),
      )

  @Test
  fun checkInWindow_opensBeforeTheStartAndClosesAtTheEnd() {
    assertEquals(opening..end, mission.checkInWindow())
  }

  @Test
  fun checkInEligibility_inTheZoneDuringTheMission_isEligible() {
    assertEquals(Eligible, checkInEligibility(mission, start, accurate(place)))
  }

  @Test
  fun checkInEligibility_withoutLocation_isNoLocation() {
    val result = checkInEligibility(mission.copy(location = null), start, accurate(place))

    assertEquals(Ineligible(Reason.NO_LOCATION), result)
  }

  @Test
  fun checkInEligibility_withAnAddressAndNoPoint_isNoLocation() {
    // Nothing says where the zone is, even standing at the address.
    val addressOnly = mission.copy(location = MissionLocation("Rolex Learning Center"))

    val result = checkInEligibility(addressOnly, start, accurate(place))

    assertEquals(Ineligible(Reason.NO_LOCATION), result)
  }

  @Test
  fun checkInEligibility_exactlyWhenTheWindowOpens_isEligible() {
    assertEquals(Eligible, checkInEligibility(mission, opening, accurate(place)))
  }

  @Test
  fun checkInEligibility_justBeforeTheWindowOpens_isTooEarly() {
    val result = checkInEligibility(mission, opening - Duration.ofSeconds(1), accurate(place))

    assertEquals(Ineligible(Reason.TOO_EARLY), result)
  }

  @Test
  fun checkInEligibility_exactlyAtTheEnd_isEligible() {
    assertEquals(Eligible, checkInEligibility(mission, end, accurate(place)))
  }

  @Test
  fun checkInEligibility_justAfterTheEnd_isTooLate() {
    val result = checkInEligibility(mission, end + Duration.ofSeconds(1), accurate(place))

    assertEquals(Ineligible(Reason.TOO_LATE), result)
  }

  @Test
  fun checkInEligibility_withoutPosition_isNoPosition() {
    assertEquals(Ineligible(Reason.NO_POSITION), checkInEligibility(mission, start, null))
  }

  @Test
  fun checkInEligibility_justInsideTheRadius_isEligible() {
    assertEquals(
        Eligible,
        checkInEligibility(mission, start, accurate(northOfPlace(CheckInRules.RADIUS_METERS - 1))),
    )
  }

  @Test
  fun checkInEligibility_exactlyAtTheRadius_isEligible() {
    val edge = northOfPlace(CheckInRules.RADIUS_METERS)
    // Guards the test itself: the point must really be on the edge for the boundary to be tested.
    assertEquals(CheckInRules.RADIUS_METERS, edge.distanceTo(place), 1e-6)

    assertEquals(Eligible, checkInEligibility(mission, start, accurate(edge)))
  }

  @Test
  fun checkInEligibility_justOutsideTheRadius_isTooFar() {
    val result =
        checkInEligibility(mission, start, accurate(northOfPlace(CheckInRules.RADIUS_METERS + 1)))

    assertEquals(Ineligible(Reason.TOO_FAR), result)
  }

  @Test
  fun checkInEligibility_atTheFormer200Meters_isTooFar() {
    val result = checkInEligibility(mission, start, accurate(northOfPlace(200.0)))

    assertEquals(Ineligible(Reason.TOO_FAR), result)
  }

  @Test
  fun checkInEligibility_atTheMaximumAccuracyOnTheEdge_isEligible() {
    val position =
        MeasuredPosition(
            northOfPlace(CheckInRules.RADIUS_METERS),
            CheckInRules.MAX_ACCURACY_METERS,
            start,
        )

    assertEquals(Eligible, checkInEligibility(mission, start, position))
  }

  @Test
  fun checkInEligibility_justLessPreciseThanTheMaximum_isImprecisePosition() {
    val position = MeasuredPosition(place, CheckInRules.MAX_ACCURACY_METERS + 1, start)

    assertEquals(
        Ineligible(Reason.IMPRECISE_POSITION),
        checkInEligibility(mission, start, position),
    )
  }

  @Test
  fun checkInEligibility_impreciseIndoorsInTheZone_isImprecisePosition() {
    // The measured point is on the place, but the volunteer may be 120 m away: not trusted.
    val position = MeasuredPosition(place, 120.0, start)

    assertEquals(
        Ineligible(Reason.IMPRECISE_POSITION),
        checkInEligibility(mission, start, position),
    )
  }

  @Test
  fun checkInEligibility_impreciseOutsideTheZone_isImprecisePositionRatherThanTooFar() {
    // The volunteer may be on the spot: they are not told they are outside the zone.
    val position = MeasuredPosition(northOfPlace(100.0), 120.0, start)

    assertEquals(
        Ineligible(Reason.IMPRECISE_POSITION),
        checkInEligibility(mission, start, position),
    )
  }

  @Test
  fun checkInEligibility_withoutAccuracy_isImprecisePosition() {
    val position = MeasuredPosition(place, Double.POSITIVE_INFINITY, start)

    assertEquals(
        Ineligible(Reason.IMPRECISE_POSITION),
        checkInEligibility(mission, start, position),
    )
  }

  @Test
  fun checkInEligibility_tooEarlyAndTooFar_isTooEarly() {
    val result =
        checkInEligibility(mission, opening - Duration.ofHours(1), accurate(northOfPlace(5_000.0)))

    assertEquals(Ineligible(Reason.TOO_EARLY), result)
  }

  @Test
  fun checkInEligibility_tooEarlyAndImprecise_isTooEarly() {
    val before = opening - Duration.ofSeconds(1)
    val position = MeasuredPosition(place, 120.0, before)

    val result = checkInEligibility(mission, before, position)

    assertEquals(Ineligible(Reason.TOO_EARLY), result)
  }

  @Test
  fun checkInEligibility_tooLateWithoutPosition_isTooLate() {
    val result = checkInEligibility(mission, end + Duration.ofHours(1), null)

    assertEquals(Ineligible(Reason.TOO_LATE), result)
  }

  /** The point [meters] north of the mission's place, along its meridian. */
  private fun northOfPlace(meters: Double) =
      GeoPosition(
          place.latitude + Math.toDegrees(meters / GeoPosition.EARTH_RADIUS_METERS),
          place.longitude,
      )
}
