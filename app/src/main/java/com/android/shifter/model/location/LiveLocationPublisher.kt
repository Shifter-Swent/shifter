// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.location

import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.toKotlinDuration
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/**
 * Shares the signed-in volunteer's position with their team while they consent to it, reading the
 * device through [locationProvider] and writing it through [repository].
 *
 * [publish] runs until it is cancelled, so the caller decides how long a session lasts: a ViewModel
 * collecting it while its screen is on keeps the sharing to the foreground, as [LocationProvider]
 * requires. Running it twice for the same team at once would publish twice, so a caller keeps one
 * session per team.
 *
 * What it does not do:
 * - **It does not read the consent itself.** The volunteer's
 *   [locationSharingEnabled][com.swent.shifter.model.user.User.locationSharingEnabled] has no
 *   reactive API, so [publish] takes it as a flow from whoever already knows it. The rules check it
 *   again on every write, so a stale `true` is refused rather than shared.
 * - **It does not check the location permission before writing.** [LocationProvider.positions]
 *   already emits only while the status is [LocationStatus.GRANTED] and resumes on its own when it
 *   becomes so again, which is exactly the behaviour wanted here. [LocationProvider.status] is only
 *   read to tell the volunteer about it (see [publish]).
 *
 * [LocationProvider.positions] emits a [MeasuredPosition] carrying the time the device measured it,
 * and that time is what goes out as [LiveLocation.measuredAt] (#631), so a reader can tell how old
 * a position really is even when the provider answered it from its cache. [now] stamps nothing: it
 * only spaces the writes, whose timing is the app's own and not the measure's.
 *
 * @param now the clock spacing the writes, replaceable in tests.
 */
class LiveLocationPublisher(
    private val locationProvider: LocationProvider,
    private val repository: LiveLocationRepository,
    private val now: () -> Instant = Instant::now,
) {

  /**
   * Shares the volunteer's position in the team [teamId] of [eventId] while [sharingEnabled] says
   * they consent to it, until this call is cancelled.
   *
   * **The consent off means no position stored**, whether it is turned off during this call or
   * already off when it starts. A session that starts off removes it too, because the volunteer may
   * have turned it off with no session running, from another device, or with the app killed before
   * the removal went out, and nothing else would take it out. Removing a position that is not there
   * still sends a delete request to the backend. The operation is idempotent: a missing document is
   * not an error, although the request may fail for other reasons. No position is read while
   * consent is off either: the GPS is not even collected.
   *
   * **[sharingEnabled] must therefore emit the setting as it really is, never a placeholder while
   * it is still being read.** A flow starting at a default `false` until the volunteer's profile
   * loads would have a valid position removed and shared again a moment later: the manager sees
   * them vanish and come back, and every session costs a needless delete.
   *
   * Cancelling this call removes nothing: the position stays for the next session to replace, since
   * a screen going away is not a volunteer changing their mind. Turning the consent back on starts
   * sharing again.
   *
   * A write refused or lost is not fatal: the next position that passes the gates tries again, and
   * nothing is ever deleted because of it. A refusal may well be a consent revoked behind the app's
   * back, but it may just as well be a measure that arrived out of order, an event whose period is
   * over or a volunteer no longer in the team, and the backend does not tell them apart (see
   * [LiveLocationRepositoryException.PermissionDenied]). Removing the position on that alone would
   * throw away a position that is still valid, so only [sharingEnabled] turning off does it.
   *
   * **A removal the backend refuses is tried again**, after [REMOVAL_RETRY_DELAY] and then twice as
   * long each time up to [MAX_REMOVAL_RETRY_DELAY], for as long as the consent stays off and this
   * call runs. Nothing else would retry it, and the volunteer would stay on their manager's map. So
   * this call does not fail on a removal the backend refuses, and a ViewModel collecting it has
   * nothing to catch. The consent coming back cancels the retries, sharing again replacing the
   * position anyway, and so does cancelling this call, which leaves the position to the next
   * session. A device that never comes back online therefore keeps the position until the event's
   * period ends: closing that needs the backend mechanism #305 plans separately.
   *
   * **[onState] hears what the session is doing**, for the indicator of #405, on a coroutine of the
   * session and each time the state changes. The consent off reports [LiveLocationSharingState.OFF]
   * at once, whether the removal has gone out or not. The consent on reports
   * [LiveLocationSharingState.NO_LOCATION_ACCESS] while the position cannot be read, and otherwise
   * what became of the last write, [LiveLocationSharingState.WAITING] until there is one.
   * Cancelling this call reports nothing: the caller knows it ended.
   */
  suspend fun publish(
      eventId: String,
      teamId: String,
      sharingEnabled: Flow<Boolean>,
      onState: (LiveLocationSharingState) -> Unit,
  ) {
    // collectLatest cancels the sharing as soon as the consent is turned off, so no write starts
    // after it, and cancels the removal as soon as it is turned back on.
    sharingEnabled.distinctUntilChanged().collectLatest { enabled ->
      if (enabled) {
        shareWhileGranted(eventId, teamId, onState)
      } else {
        onState(LiveLocationSharingState.OFF)
        removeUntilItIsOut(eventId, teamId)
      }
    }
  }

  /**
   * Takes the position out, trying again until it is really out. Only
   * [LiveLocationRepositoryException] is caught, so cancelling this call - the consent coming back,
   * or the session ending - interrupts the wait and stops the retries at once.
   */
  private suspend fun removeUntilItIsOut(eventId: String, teamId: String) {
    var retryIn = REMOVAL_RETRY_DELAY
    while (true) {
      try {
        repository.removeLocation(eventId, teamId)
        return
      } catch (_: LiveLocationRepositoryException) {
        delay(retryIn.toKotlinDuration())
        retryIn = minOf(retryIn.multipliedBy(2), MAX_REMOVAL_RETRY_DELAY)
      }
    }
  }

  /**
   * Shares every position worth a write, for as long as this call is not cancelled, and reports to
   * [onState] whether the position can be read and what became of the last write.
   *
   * The state is worked out from both at once, the access and the last write, rather than reported
   * by each as it happens, so neither can overwrite the other:
   * - **Without access, it is [LiveLocationSharingState.NO_LOCATION_ACCESS], whatever the last
   *   write.** [LocationProvider.positions] emits nothing at all while the access is lost, so a
   *   write that answers after it would otherwise leave [LiveLocationSharingState.SHARED] for a
   *   position that no longer moves, until the access changes again.
   * - **Losing the access forgets the last write**, so getting it back is
   *   [LiveLocationSharingState.WAITING] until a new write says more, not a success from before,
   *   and that write goes out with the first position read, not once the interval since the last
   *   attempt has passed. Only a loss [LocationProvider.status] holds long enough to be read: a
   *   state flow keeps the latest value, so one lost and back before this reads it goes unseen, the
   *   last write with it.
   * - **A write that answers after a loss is dropped**, even once the access is back: started
   *   before the loss, it says nothing of now, and kept it would report
   *   [LiveLocationSharingState.SHARED] before anything is written since the access came back.
   */
  private suspend fun shareWhileGranted(
      eventId: String,
      teamId: String,
      onState: (LiveLocationSharingState) -> Unit,
  ) = coroutineScope {
    val lastWrite = MutableStateFlow<LiveLocationSharingState?>(null)
    // Counts the losses seen, so a write can tell whether one happened while it was answering.
    val accessLosses = AtomicInteger()
    // Both launched, so this block returns at once and the scope waits for them: neither ends on
    // its own, cancelling the call stops both, and a failure in one cancels the other.
    launch { reportStates(lastWrite, accessLosses, onState) }
    launch { shareEachPosition(eventId, teamId, lastWrite, accessLosses) }
  }

  /**
   * Reports to [onState] the state worked out from the access and [lastWrite], each time it
   * changes, and on each loss of the access forgets [lastWrite] and counts the loss in
   * [accessLosses] (see [shareWhileGranted]).
   */
  private suspend fun reportStates(
      lastWrite: MutableStateFlow<LiveLocationSharingState?>,
      accessLosses: AtomicInteger,
      onState: (LiveLocationSharingState) -> Unit,
  ) {
    locationProvider.status
        .onEach {
          if (it != LocationStatus.GRANTED) {
            accessLosses.incrementAndGet()
            lastWrite.value = null
          }
        }
        .combine(lastWrite) { status, write ->
          if (status == LocationStatus.GRANTED) write ?: LiveLocationSharingState.WAITING
          else LiveLocationSharingState.NO_LOCATION_ACCESS
        }
        .distinctUntilChanged()
        .collect(onState)
  }

  /**
   * Writes every position worth it, and keeps in [lastWrite] what became of the last write, unless
   * the access was lost while it was answering, which [accessLosses] tells (see
   * [shareWhileGranted]).
   */
  private suspend fun shareEachPosition(
      eventId: String,
      teamId: String,
      lastWrite: MutableStateFlow<LiveLocationSharingState?>,
      accessLosses: AtomicInteger,
  ) {
    var lastAttemptAt: Instant? = null
    var lastShared: MeasuredPosition? = null
    // Sequential on purpose: the next position waits for the write of the previous one, so two
    // writes of the same volunteer never overlap.
    locationProvider.positions().collect { measured ->
      val collectedAt = now()
      // Nothing reported since the session started or the access came back: the volunteer is
      // waiting to be shown as shared, so this position goes out at once, whatever came before.
      if (lastWrite.value == null) lastAttemptAt = null
      if (!isWorthSharing(measured, lastShared, lastAttemptAt, collectedAt)) return@collect
      // Counted as attempted whether it succeeds or not, so a backend that keeps refusing costs
      // one write per interval rather than one per position.
      lastAttemptAt = collectedAt
      val lossesBefore = accessLosses.get()
      val outcome = share(eventId, teamId, measured.position, measured.measuredAt)
      if (outcome == LiveLocationSharingState.SHARED) lastShared = measured
      // A write that answers once the access is lost belongs to before: kept, it would come back
      // as the state when the access does. The status covers a loss not seen yet, the count one
      // already over.
      if (
          locationProvider.status.value == LocationStatus.GRANTED &&
              accessLosses.get() == lossesBefore
      )
          lastWrite.value = outcome
    }
  }

  /**
   * Whether [measured] is worth a write: never when it was measured before the position already
   * shared, never before [MIN_INTERVAL] has passed, then as soon as the volunteer has moved
   * [MIN_DISTANCE_METERS], and in any case once [REFRESH_INTERVAL] has passed, so a volunteer who
   * stands still keeps a position that does not look stale.
   *
   * **A measure older than the one shared is skipped rather than sent.** The rules refuse it
   * (`isNotOlderThanStored`), so writing it would cost a refusal for a position the manager must
   * not be shown anyway. It comes before the intervals because a position may go out whatever came
   * before - the first one of an access that comes back - and would otherwise be sent out of order.
   * Skipping ends nothing, as any gate here: the next measure that passes them is shared as usual.
   *
   * [lastShared] is what this session shared, so a measure older than one an earlier session stored
   * is not seen here: the first position of a session goes out, and the rules refuse it if it is
   * older, which [publish] describes.
   *
   * The intervals are read off [collectedAt], when the app collected [measured], rather than off
   * the measure's own time, because they space the writes and it is the app that writes. A clock
   * that jumps backwards therefore only delays the next write.
   */
  private fun isWorthSharing(
      measured: MeasuredPosition,
      lastShared: MeasuredPosition?,
      lastAttemptAt: Instant?,
      collectedAt: Instant,
  ): Boolean =
      when {
        lastShared != null && measured.measuredAt < lastShared.measuredAt -> false
        // The first position of a session, or since the access came back, needs no interval: it
        // goes out whatever came before, subject only to the gate above.
        lastAttemptAt == null -> true
        collectedAt < lastAttemptAt + MIN_INTERVAL -> false
        // Nothing stored yet, because the attempts so far failed: distance has no baseline.
        lastShared == null -> true
        collectedAt >= lastAttemptAt + REFRESH_INTERVAL -> true
        else -> lastShared.position.distanceTo(measured.position) >= MIN_DISTANCE_METERS
      }

  /**
   * Shares [position] and says what became of it: [LiveLocationSharingState.SHARED] only when the
   * backend **confirmed** the write, [LiveLocationSharingState.REFUSED] when the rules refused it,
   * and [LiveLocationSharingState.WAITING] for a missing connection or an unexpected failure. All
   * three are left to the next position: this session goes on, and the position already shared is
   * kept, whatever the cause.
   *
   * [LiveLocationSharingState.WAITING] does not mean nothing was stored. Firestore keeps a write it
   * could not confirm and sends it when the connection is back, so a position reported here as
   * unconfirmed may still reach the backend later. It only means this session cannot count on it:
   * it keeps the older position as the distance baseline, which at worst costs one write more than
   * needed.
   */
  private suspend fun share(
      eventId: String,
      teamId: String,
      position: GeoPosition,
      measuredAt: Instant,
  ): LiveLocationSharingState =
      try {
        repository.shareLocation(eventId, teamId, position, measuredAt)
        LiveLocationSharingState.SHARED
      } catch (e: CancellationException) {
        throw e
      } catch (_: LiveLocationRepositoryException.PermissionDenied) {
        LiveLocationSharingState.REFUSED
      } catch (_: LiveLocationRepositoryException) {
        LiveLocationSharingState.WAITING
      }

  companion object {
    /**
     * How long before another position is written, to keep the writes and the reads down. It spaces
     * the writes only: [LocationProvider] goes on sampling the GPS as often as it does, so this is
     * no saving of battery.
     */
    val MIN_INTERVAL: Duration = Duration.ofSeconds(30)

    /** How far the volunteer has to have moved for a new position to be worth a write. */
    const val MIN_DISTANCE_METERS = 10.0

    /**
     * How long a stored position may go without being written again. Without it a volunteer who
     * stands still would keep a [LiveLocation.measuredAt] that ages until a reader drops it as
     * stale, even though they are there and still sharing.
     */
    val REFRESH_INTERVAL: Duration = Duration.ofMinutes(2)

    /** How long before a refused removal is tried again, the first time. */
    val REMOVAL_RETRY_DELAY: Duration = Duration.ofSeconds(5)

    /**
     * The longest the retries of a removal ever wait. Each attempt waits twice as long as the one
     * before, up to this, so a backend that is down for an hour costs a handful of attempts rather
     * than one every five seconds, and the position still goes out as soon as it answers.
     */
    val MAX_REMOVAL_RETRY_DELAY: Duration = Duration.ofMinutes(2)
  }
}
