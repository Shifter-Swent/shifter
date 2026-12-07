// Co-authored-by: Claude Opus 4.8 <noreply@anthropic.com>
package com.swent.shifter.model.location

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow

/**
 * In-memory [LocationProvider] for instrumented tests, so a test needs no GPS.
 *
 * The latest position set with [setPosition] is replayed to every collector of [positions], so a
 * publishing session that starts after the position is set still receives it. That keeps a test
 * free of emission-order races: it can set the position before or after rendering and still observe
 * it shared.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FakeLocationProvider(initialStatus: LocationStatus = LocationStatus.GRANTED) :
    LocationProvider {

  private val mutableStatus = MutableStateFlow(initialStatus)
  override val status: StateFlow<LocationStatus> = mutableStatus.asStateFlow()

  private val position = MutableStateFlow<MeasuredPosition?>(null)

  /** How many sessions are collecting [positions] right now, to check that GPS collection stops. */
  val activeCollectors: Int
    get() = position.subscriptionCount.value

  /** When true, [positions] fails once collected, to exercise a session fault. */
  var failing = false

  /** Set to true the moment a failing [positions] stream is collected. */
  val faultTriggered = MutableStateFlow(false)

  /** Sets the current position, replayed to any session collecting [positions]. */
  fun setPosition(newPosition: MeasuredPosition) {
    position.value = newPosition
  }

  /** The status the next [refreshStatus] reads, as the device settings would give it. */
  var deviceStatus: LocationStatus = initialStatus

  override fun refreshStatus() {
    mutableStatus.value = deviceStatus
  }

  override fun positions(): Flow<MeasuredPosition> = status.flatMapLatest {
    when {
      it != LocationStatus.GRANTED -> emptyFlow()
      failing ->
          flow {
            faultTriggered.value = true
            throw RuntimeException("GPS failure")
          }
      else -> position.filterNotNull()
    }
  }
}

/** [position] measured precisely, for a test where the accuracy plays no part. */
fun accurate(position: GeoPosition) = MeasuredPosition(position, ACCURATE_METERS)

/** The accuracy of [accurate]: an outdoor GPS fix, well within any check-in rule. */
private const val ACCURATE_METERS = 5.0
