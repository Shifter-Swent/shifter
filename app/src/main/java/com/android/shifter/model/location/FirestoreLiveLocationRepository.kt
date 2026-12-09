// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.location

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.swent.shifter.model.Synced
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.firestore.listen
import com.swent.shifter.model.team.TeamSchema
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [LiveLocationRepository] backed by Cloud Firestore, storing each shared position under its team,
 * keyed by the volunteer's uid: `/events/{eventId}/teams/{teamId}/liveLocations/{userId}`.
 *
 * The rules of [LiveLocationRepository] are enforced by `firestore.rules`, not here: this class
 * only translates what Firestore refuses into [LiveLocationRepositoryException]. In particular, the
 * volunteer's consent is read from their profile by the rules, so nothing here reads or changes it.
 *
 * [firestore] and [auth] are injected so tests can point them at the emulators. Whose position is
 * written or removed is taken from [auth] and never from an argument, so a caller cannot touch
 * another volunteer's position even by mistake; the rules refuse it either way.
 *
 * **A write is confirmed within [OPERATION_TIMEOUT_MILLIS], or reported unconfirmed.** Offline,
 * Firestore answers a write only once the server has it (#181): it neither fails nor throws
 * `UNAVAILABLE`, it simply never completes. A volunteer on site is offline often, so both
 * [shareLocation] and [removeLocation] bound that wait the way the automatic check-in does, and
 * report giving up as [LiveLocationRepositoryException.Unavailable].
 *
 * That exception then means the operation was **not confirmed**, and nothing more. Firestore keeps
 * the write or the deletion in its local queue and sends it when the connection is back, so it may
 * well reach the backend later; it is neither cancelled nor lost. A caller may retry, since the
 * rules accept the same measure twice and a removal is idempotent, but it must not read "nothing
 * was stored" or "the position is gone" into a timeout. Cancelling the caller's coroutine is a
 * different matter and still propagates as a [kotlinx.coroutines.CancellationException].
 */
class FirestoreLiveLocationRepository(
    private val firestore: FirebaseFirestore,
    private val auth: FirebaseAuth,
) : LiveLocationRepository {

  private fun liveLocationsOf(eventId: String, teamId: String) =
      firestore
          .collection(EventSchema.COLLECTION)
          .document(eventId)
          .collection(TeamSchema.COLLECTION)
          .document(teamId)
          .collection(LiveLocationSchema.COLLECTION)

  /**
   * Writes the whole document, so the position shared before is replaced rather than merged, and
   * waits for the backend to accept it. Nothing is read first: a volunteer may write their position
   * without being allowed to read the team's.
   *
   * A [measuredAt] older than the one already stored is refused by the rules, and so arrives as a
   * [LiveLocationRepositoryException.PermissionDenied] like any other refusal; see that class for
   * why a publisher must not read a revoked consent into it.
   *
   * The wait for that acceptance is bounded by [OPERATION_TIMEOUT_MILLIS]: see the class KDoc for
   * what the resulting [LiveLocationRepositoryException.Unavailable] does and does not say about
   * the write.
   */
  override suspend fun shareLocation(
      eventId: String,
      teamId: String,
      position: GeoPosition,
      measuredAt: Instant,
  ) {
    val userId = signedInUid()
    confirmedWithin {
      liveLocationsOf(eventId, teamId)
          .document(userId)
          .set(liveLocationFields(position, measuredAt))
          .await()
    }
  }

  /**
   * Deleting a document that is not there succeeds in Firestore, which is the idempotent removal
   * [LiveLocationRepository] promises, and the rules allow the volunteer theirs even once their
   * consent is off, they have left the team or the event is over.
   *
   * Bounded by [OPERATION_TIMEOUT_MILLIS] like [shareLocation], and for the same reason: this is
   * the call the cleanup of #305 makes when a volunteer turns sharing off or leaves the team, often
   * exactly when they have no network. A timeout leaves the deletion queued, so the position may
   * disappear later rather than never; see the class KDoc.
   */
  override suspend fun removeLocation(eventId: String, teamId: String) {
    val userId = signedInUid()
    confirmedWithin { liveLocationsOf(eventId, teamId).document(userId).delete().await() }
  }

  /**
   * Listens to the team's collection, so the manager's map follows every volunteer without polling.
   * A listener error or a malformed position ends the flow with a
   * [LiveLocationRepositoryException].
   *
   * **Losing the right to read ends an open observation.** The rules bound reading by the event's
   * period and by still leading the team or organizing the event, so an hour after `endAt`, or once
   * the organizer replaces the reader as the team's manager, Firestore answers this listener with
   * `PERMISSION_DENIED` and the flow fails with [LiveLocationRepositoryException.PermissionDenied].
   * When that arrives is not promised: Firestore bills a rule evaluation both when a query's result
   * changes and when a document its rules read changes, the team included, so it may follow the
   * change of the team rather than the next position written. Either way this is the normal end of
   * every event, which a screen should present as sharing having ended rather than as an error.
   *
   * **That next write may never come, so the denial may never arrive.** Past `endAt` plus the
   * margin `duringEvent()` refuses the volunteers' writes as well, and a replaced manager sees
   * nothing change while it is idle. With no snapshot to deliver, this flow emits nothing further:
   * the listener stays open without a [LiveLocationRepositoryException.PermissionDenied], while the
   * screen goes on displaying the positions it received last. No new position reaches it, only the
   * ones already shown.
   *
   * A manager's screen therefore cannot wait for an error that may not come. It has to stop
   * observing on its own once `endAt` plus the hour has passed, and on a change of the team's
   * manager judge again whether the signed-in user may read: cancel the observation it has, and
   * start a new one only if they still may.
   *
   * Offline, the listener serves Firestore's local cache first, so the positions emitted may be
   * older than they look and carry no mark saying so: it neither fails nor emits again until the
   * connection is back. [followTeamLocations] says when a list came from the cache.
   */
  override fun observeTeamLocations(eventId: String, teamId: String): Flow<List<LiveLocation>> =
      liveLocationsOf(eventId, teamId).listen(
          ::toRepositoryException,
          LiveLocationRepositoryException::Unknown,
      ) { snapshot ->
        snapshot.documents.map { it.toLiveLocation() }
      }

  /**
   * Listens to the one document of [userId], the only read the rules give a team's members. The
   * listener asks for the metadata changes and skips every snapshot served from the cache: without
   * them, the cache would show again a position the backend has since refused, and without the
   * metadata changes, a document the backend confirms unchanged would never be delivered.
   *
   * A missing document is an emission of null, a person who shares nothing. A refusal ends the flow
   * with [LiveLocationRepositoryException.PermissionDenied], see the interface.
   */
  override fun observeLocation(
      eventId: String,
      teamId: String,
      userId: String,
  ): Flow<LiveLocation?> =
      liveLocationsOf(eventId, teamId)
          .document(userId)
          .listen(
              ::toRepositoryException,
              LiveLocationRepositoryException::Unknown,
              includeMetadataChanges = true,
          ) { snapshot ->
            if (snapshot.metadata.isFromCache) null
            else Shared(if (snapshot.exists()) snapshot.toLiveLocation() else null)
          }
          .map { it.location }

  /**
   * A confirmed read of one position. [listen] skips a null from its reader, so "nobody shares
   * here" needs a value of its own to be emitted rather than skipped like a cached snapshot.
   */
  private data class Shared(val location: LiveLocation?)

  /**
   * The listener of [observeTeamLocations], which also emits when only the snapshot's origin
   * changes, so a list read from the cache is followed by the same list from the backend once it
   * answers.
   */
  override fun followTeamLocations(
      eventId: String,
      teamId: String,
  ): Flow<Synced<List<LiveLocation>>> =
      liveLocationsOf(eventId, teamId).listen(
          ::toRepositoryException,
          LiveLocationRepositoryException::Unknown,
          includeMetadataChanges = true,
      ) { snapshot ->
        Synced(snapshot.documents.map { it.toLiveLocation() }, snapshot.metadata.isFromCache)
      }

  /**
   * The signed-in volunteer, whose position this is. Nobody signed in means the rules would refuse
   * the write anyway, so it is reported as the refusal it is without a round trip.
   */
  private fun signedInUid(): String =
      auth.currentUser?.uid ?: throw LiveLocationRepositoryException.PermissionDenied()

  companion object {
    /** Translates a Firestore error into the [LiveLocationRepositoryException] callers handle. */
    internal fun toRepositoryException(
        e: FirebaseFirestoreException
    ): LiveLocationRepositoryException =
        when (e.code) {
          Code.PERMISSION_DENIED,
          Code.UNAUTHENTICATED -> LiveLocationRepositoryException.PermissionDenied(e)
          Code.UNAVAILABLE,
          Code.DEADLINE_EXCEEDED -> LiveLocationRepositoryException.Unavailable(e)
          else -> LiveLocationRepositoryException.Unknown(e)
        }

    /**
     * How long a write or a removal may wait for the backend before it is reported unconfirmed. The
     * ten seconds of the automatic check-in, which bounds the same offline write of #181: long
     * enough for a slow connection, and well inside the 30 s between two positions of the
     * publisher, so a sharing session cannot pile up waiting writes.
     */
    const val OPERATION_TIMEOUT_MILLIS = 10_000L

    /**
     * Runs [block] within [OPERATION_TIMEOUT_MILLIS], rethrowing its Firestore errors as
     * [LiveLocationRepositoryException] and **this** bound expiring as
     * [LiveLocationRepositoryException.Unavailable].
     *
     * [withTimeoutOrNull] answers `null` only when its own bound is the one that expired, and
     * rethrows every other cancellation, a deadline the caller imposed included. Catching
     * `TimeoutCancellationException` around a `withTimeout` cannot do that: the caller's timeout
     * carries the very same type, so their cancellation would come back from here as a write that
     * failed and their cancelled coroutine would carry on.
     *
     * [block] answers `true` rather than its own result, because `Task<Void>.await()` answers
     * `null` when it succeeds: without that marker a confirmed write would look like a timeout.
     */
    private suspend fun confirmedWithin(block: suspend () -> Unit) {
      val confirmed =
          try {
            withTimeoutOrNull(OPERATION_TIMEOUT_MILLIS.milliseconds) {
              block()
              true
            }
          } catch (e: FirebaseFirestoreException) {
            throw toRepositoryException(e)
          }
      if (confirmed == null) throw LiveLocationRepositoryException.Unavailable()
    }
  }
}
