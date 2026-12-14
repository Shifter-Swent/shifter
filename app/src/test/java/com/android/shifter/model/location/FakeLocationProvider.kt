// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.model.location

import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow

/**
 * In-memory [LocationProvider] for unit tests: a test moves the volunteer with [emit] and changes
 * the permission with [setStatus], or with [deviceStatus] to change it only on the next
 * [refreshStatus], like a user who changes it in the settings.
 *
 * Like the Android provider, [positions] reads the status again when collected and delivers
 * positions only while it is [LocationStatus.GRANTED]. [positionsFailure] makes it fail, as the
 * Android provider does when Play services refuse the updates.
 */
class FakeLocationProvider(initialStatus: LocationStatus = LocationStatus.GRANTED) :
    LocationProvider {

  private val mutableStatus = MutableStateFlow(initialStatus)
  override val status: StateFlow<LocationStatus> = mutableStatus.asStateFlow()

  /** The status the next [refreshStatus] reads, as the device settings would give it. */
  var deviceStatus: LocationStatus = initialStatus

  /** How many times [refreshStatus] was called. */
  var refreshCount = 0
    private set

  private val updates = MutableSharedFlow<MeasuredPosition>()

  private val positionsFailures = MutableStateFlow<Exception?>(null)

  /**
   * When set, [positions] being collected, and every new collection, fail with it; cleared, a new
   * collection delivers positions again.
   */
  var positionsFailure: Exception?
    get() = positionsFailures.value
    set(value) {
      positionsFailures.value = value
    }

  /** How many collectors are listening for positions right now, to check the updates stop. */
  val activeCollectors: Int
    get() = updates.subscriptionCount.value

  /** Changes the status right away, as if it was refreshed after a change in the settings. */
  fun setStatus(newStatus: LocationStatus) {
    deviceStatus = newStatus
    mutableStatus.value = newStatus
  }

  /** Delivers [position] to every collector; it is lost if nobody is listening. */
  suspend fun emit(position: MeasuredPosition) = updates.emit(position)

  override fun refreshStatus() {
    refreshCount++
    mutableStatus.value = deviceStatus
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  override fun positions(): Flow<MeasuredPosition> = flow {
    refreshStatus()
    emitAll(
        positionsFailures.flatMapLatest { failure ->
          if (failure != null) flow { throw failure }
          else status.flatMapLatest { if (it == LocationStatus.GRANTED) updates else emptyFlow() }
        }
    )
  }
}

/**
 * [position] measured precisely at [measuredAt], for a test where the accuracy plays no part.
 *
 * The time defaults to a fixed instant rather than the current one, so two calls for the same
 * position are equal, as a test comparing the positions a provider emitted expects. A test the
 * measure's time matters to passes it, usually the clock it moves itself.
 */
fun accurate(position: GeoPosition, measuredAt: Instant = MEASURED_AT) =
    MeasuredPosition(position, ACCURATE_METERS, measuredAt)

/** The accuracy of [accurate]: an outdoor GPS fix, well within any check-in rule. */
private const val ACCURATE_METERS = 5.0

/** When [accurate] measured its position, for a test where the time plays no part. */
private val MEASURED_AT: Instant = Instant.parse("2026-11-02T09:00:00Z")
