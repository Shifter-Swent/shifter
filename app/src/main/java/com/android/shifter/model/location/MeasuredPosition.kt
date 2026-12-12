// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.model.location

import java.time.Instant

/**
 * A position measured by the device, with how far off it may be and when it was measured. Kept
 * apart from [GeoPosition], which also stands for fixed points such as a mission's location, that
 * have no accuracy.
 *
 * @property accuracyMeters the radius around [position] in which the device most likely is (68%
 *   confidence, as Android gives it): a few meters outdoors, often 50 to 150 indoors. Infinite when
 *   the device gave none.
 * @property measuredAt when the device measured [position], its `Location.time`, rather than when
 *   the app read it: a provider may answer from its cache with a measure made a while before, and a
 *   reader has to be able to tell how old the position really is.
 */
data class MeasuredPosition(
    val position: GeoPosition,
    val accuracyMeters: Double,
    val measuredAt: Instant,
) {
  init {
    require(accuracyMeters >= 0) { "Accuracy must not be negative, but was $accuracyMeters" }
  }
}
