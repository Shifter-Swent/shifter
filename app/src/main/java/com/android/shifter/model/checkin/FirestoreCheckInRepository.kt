// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.checkin

import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.WriteKind
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.firestore.listen
import com.swent.shifter.model.mission.MissionSchema
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.tasks.await

/**
 * [CheckInRepository] backed by Cloud Firestore, storing each check-in under its mission, keyed by
 * the volunteer's uid: `/events/{eventId}/missions/{missionId}/checkIns/{userId}`.
 *
 * The rules of [CheckInRepository] are enforced by `firestore.rules`, not here: this class only
 * translates what Firestore refuses into [CheckInRepositoryException]. [firestore] and [auth] are
 * injected so tests can point them at the emulators; [auth] gives the signed-in user recorded as
 * [CheckIn.checkedInBy].
 *
 * @param refusedWrites told about a check-in the backend refuses once its caller has stopped
 *   waiting for it (#391, #1106); the production one is shared by the whole app.
 */
class FirestoreCheckInRepository(
    private val firestore: FirebaseFirestore,
    private val auth: FirebaseAuth,
    private val refusedWrites: RefusedWrites = RefusedWrites(),
) : CheckInRepository {

  private fun checkInsOf(eventId: String, missionId: String) =
      firestore
          .collection(EventSchema.COLLECTION)
          .document(eventId)
          .collection(MissionSchema.COLLECTION)
          .document(missionId)
          .collection(CheckInSchema.COLLECTION)

  /**
   * Writes the check-in, then waits for the backend to accept it. Offline, the write is kept and
   * sent once the connection is back: this call suspends until then, while [observeMyCheckIns]
   * already emits the pending check-in.
   *
   * The rules refuse a second check-in like any other forbidden write, with `PERMISSION_DENIED`.
   * Only then is the document read, to tell [CheckInRepositoryException.AlreadyCheckedIn] apart
   * from [CheckInRepositoryException.NotAllowed]. Reading after the write rather than before leaves
   * no gap in which another check-in could slip in unnoticed.
   *
   * A caller cancelled while it waits, by its timeout or by the screen it runs for, leaves the
   * write queued all the same. If the backend refuses it then, the refusal is told to
   * [refusedWrites], as no screen is left to say it, unless someone else checked the volunteer in
   * meanwhile: a manager's check-in naming [volunteerName] (#391), a [CheckInMethod.SELF] one as
   * [WriteKind.SELF_CHECK_IN], as the automatic check-in tries it again, so its message says so
   * (#1106).
   */
  override suspend fun checkIn(
      eventId: String,
      missionId: String,
      userId: String,
      method: CheckInMethod,
      occurredAt: Instant,
      volunteerName: String?,
  ) {
    val checkedInBy = auth.currentUser?.uid ?: throw CheckInRepositoryException.NotAllowed()
    val document = checkInsOf(eventId, missionId).document(userId)
    val write = document.set(newCheckInFields(userId, method, checkedInBy, occurredAt))
    val refusal =
        if (method == CheckInMethod.MANAGER) RefusedWrite(WriteKind.MANUAL_CHECK_IN, volunteerName)
        else RefusedWrite(WriteKind.SELF_CHECK_IN)
    try {
      write.await()
    } catch (e: CancellationException) {
      write.reportLateRefusal(document, refusal)
      throw e
    } catch (e: FirebaseFirestoreException) {
      if (e.code != Code.PERMISSION_DENIED) throw toRepositoryException(e)
      throw whyRefused(document, e, refusal)
    }
  }

  /**
   * Reads [document] from the server to tell why the backend refused its check-in with [denied]:
   * the cache may still hold the refused write, so only the server knows what is stored. A caller
   * cancelled during this read still has [refusal] told, if any, the way [reportLateRefusal] does
   * (#391).
   */
  private suspend fun whyRefused(
      document: DocumentReference,
      denied: FirebaseFirestoreException,
      refusal: RefusedWrite?,
  ): CheckInRepositoryException {
    val read = document.get(Source.SERVER)
    val existing =
        try {
          translatingErrors { read.await() }
        } catch (e: CancellationException) {
          refusal?.let { read.reportUnlessCheckedIn(it) }
          throw e
        }
    return if (existing.exists()) CheckInRepositoryException.AlreadyCheckedIn(denied)
    else CheckInRepositoryException.NotAllowed(denied)
  }

  /**
   * Tells [refusedWrites] that the check-in to [document] was not recorded if the backend refuses
   * this write from now on, unless someone checked the volunteer of [refusal] in first: they are
   * present then, which was the aim. Only the server knows which it is, as in [checkIn]; when it
   * cannot be asked, the refusal is told, so the user looks rather than trusts a check-in that may
   * not exist.
   *
   * The listener runs on the thread that completes the task, as [RefusedWrites.report] may be
   * called from any. Only the error code is logged, never the name.
   */
  private fun Task<Void>.reportLateRefusal(document: DocumentReference, refusal: RefusedWrite) {
    addOnFailureListener(Runnable::run) { e ->
      val code = (e as? FirebaseFirestoreException)?.code
      Log.w(TAG, "The backend refused a check-in no screen waits for ($code)")
      if (code != Code.PERMISSION_DENIED) {
        refusedWrites.report(refusal)
        return@addOnFailureListener
      }
      document.get(Source.SERVER).reportUnlessCheckedIn(refusal)
    }
  }

  /**
   * Tells [refusal] to [refusedWrites] once this server read of a refused check-in completes,
   * unless it shows the volunteer checked in, or when it fails.
   */
  private fun Task<DocumentSnapshot>.reportUnlessCheckedIn(refusal: RefusedWrite) {
    addOnCompleteListener(Runnable::run) { read ->
      if (!read.isSuccessful || !read.result.exists()) refusedWrites.report(refusal)
    }
  }

  override fun observeCheckIns(eventId: String, missionId: String): Flow<List<CheckIn>> =
      observe(checkInsOf(eventId, missionId)) { it }

  /**
   * A plain `get()`: its default source waits for the server when it is reachable and falls back to
   * the cache offline, pending writes included. A listener's first snapshot, by contrast, may come
   * from the cache while online, before the server has answered.
   */
  override suspend fun getCheckIns(eventId: String, missionId: String): List<CheckIn> {
    val snapshot = translatingErrors { checkInsOf(eventId, missionId).get().await() }
    return try {
      snapshot.toCheckIns()
    } catch (e: IllegalStateException) {
      throw CheckInRepositoryException.Unknown(e)
    }
  }

  /**
   * Queries the `checkIns` collection group, the only way to reach every mission at once, then
   * keeps the check-ins of [eventId] here: filtering on the path in the query would need a
   * composite index, and a volunteer only has a handful of check-ins. `firestore.rules` only allow
   * this query for the signed-in user's own [userId].
   */
  override fun observeMyCheckIns(eventId: String, userId: String): Flow<List<CheckIn>> =
      observe(
          firestore
              .collectionGroup(CheckInSchema.COLLECTION)
              .whereEqualTo(CheckInSchema.USER_ID, userId)
      ) { checkIns ->
        checkIns.filter { it.eventId == eventId }
      }

  /**
   * Emits the check-ins of [query], passed through [select], each time its result changes. A
   * listener error or a malformed check-in ends the flow with a [CheckInRepositoryException].
   *
   * Metadata changes are listened to as well: the backend confirming a pending check-in changes
   * nothing but its metadata, so it would not be emitted otherwise and would stay
   * [CheckIn.pending]. The other metadata changes, such as a snapshot only moving from the cache to
   * the server, give the same check-ins again, which are not emitted twice.
   */
  private fun observe(query: Query, select: (List<CheckIn>) -> List<CheckIn>): Flow<List<CheckIn>> =
      query
          .listen(
              ::toRepositoryException,
              CheckInRepositoryException::Unknown,
              includeMetadataChanges = true,
          ) {
            select(it.toCheckIns())
          }
          .distinctUntilChanged()

  private fun QuerySnapshot.toCheckIns(): List<CheckIn> = documents.map { it.toCheckIn() }

  companion object {
    private const val TAG = "FirestoreCheckInRepo"

    /** Translates a Firestore error into the [CheckInRepositoryException] callers handle. */
    internal fun toRepositoryException(e: FirebaseFirestoreException): CheckInRepositoryException =
        when (e.code) {
          Code.PERMISSION_DENIED,
          Code.UNAUTHENTICATED -> CheckInRepositoryException.NotAllowed(e)
          Code.UNAVAILABLE,
          Code.DEADLINE_EXCEEDED -> CheckInRepositoryException.Unavailable(e)
          else -> CheckInRepositoryException.Unknown(e)
        }

    /** Runs [block], rethrowing its Firestore errors as [CheckInRepositoryException]. */
    private inline fun <T> translatingErrors(block: () -> T): T =
        try {
          block()
        } catch (e: FirebaseFirestoreException) {
          throw toRepositoryException(e)
        }
  }
}
