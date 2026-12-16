// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.mission

import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.Saved
import com.swent.shifter.model.Synced
import com.swent.shifter.model.WriteKind
import com.swent.shifter.model.checkin.CheckInSchema
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.firestore.WRITE_CONFIRMATION_TIMEOUT
import com.swent.shifter.model.firestore.confirmedOrReported
import com.swent.shifter.model.firestore.confirmedWithin
import com.swent.shifter.model.firestore.listen
import com.swent.shifter.model.firestore.requireString
import com.swent.shifter.model.network.Connectivity
import com.swent.shifter.model.notification.InboxDocs
import com.swent.shifter.model.notification.NotificationData
import com.swent.shifter.model.notification.NotificationKind
import java.time.Clock
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [MissionRepository] backed by Cloud Firestore, storing each mission in the subcollection of its
 * event: `/events/{eventId}/missions/{missionId}`.
 *
 * All Firebase types stay inside this class and the [toMission] / [toFirestoreMap] mappers: callers
 * only ever see domain models. [firestore] is injected so tests can point it at the emulator.
 * Firestore errors are rethrown as [MissionRepositoryException]. [auth] gives the signed-in user
 * who sends the notifications of a write. [clock] tells [updateMission], [addAssignees] and
 * [updateAssignees] whether a mission is past its end, and is injected so tests can fix it.
 * [writeTimeout] bounds [createMission], [updateAssignees] and [markCompleted], and is injected so
 * tests need not wait for it. [refusedWrites] hears of [createMission] and [markCompleted] when the
 * backend refuses them after that wait (#1058): the app's own instance, shared with the screen that
 * tells the user.
 *
 * [connectivity] says when the phone is known to be offline, so a write is reported kept on the
 * phone at once instead of after the wait (#992).
 */
class FirestoreMissionRepository(
    private val firestore: FirebaseFirestore,
    private val auth: FirebaseAuth,
    private val clock: Clock = Clock.systemUTC(),
    private val writeTimeout: Duration = WRITE_CONFIRMATION_TIMEOUT,
    private val refusedWrites: RefusedWrites = RefusedWrites(),
    private val connectivity: Connectivity = Connectivity.UNKNOWN,
) : MissionRepository {

  private fun missionsOf(eventId: String) =
      firestore
          .collection(EventSchema.COLLECTION)
          .document(eventId)
          .collection(MissionSchema.COLLECTION)

  /**
   * Writes [mission] in the subcollection of its event, under [Mission.id] when it is set, so a
   * retry overwrites the same document instead of creating a duplicate, or else under a freshly
   * generated id.
   *
   * [Mission.createdAt] is persisted as the caller supplied it: the repository does not invent
   * time, which keeps writes deterministic and testable.
   *
   * The overlap check reads the team's missions, then writes: it is not atomic, because the client
   * SDK cannot run a query inside a transaction. Two organizers creating conflicting missions at
   * the same moment could both succeed. Offline, it reads the missions in the cache.
   *
   * The whole call takes at most [writeTimeout], [WRITE_CONFIRMATION_TIMEOUT] by default (#181).
   * Offline, the mission is then [Saved.pending], kept on the phone until the connection is back.
   * When the phone has just lost the network and Firestore has not noticed yet, the overlap check
   * would wait for the server as long again: past the deadline, it reads the cache instead, and the
   * write is queued without waiting. This holds online too, when the server is slower than the
   * deadline: the cache only holds the missions read or followed before, so it can miss a
   * conflicting one, and the mission is then saved pending without an overlap being reported.
   */
  override suspend fun createMission(mission: Mission): Saved<Mission> = translatingErrors {
    val deadline = TimeSource.Monotonic.markNow() + writeTimeout
    // Before the overlap check, so an invalid mission is refused without any read.
    requireValidCreation(mission)
    // A list, as a null result means the deadline passed, not that there is no conflict.
    val conflict =
        withTimeoutOrNull(deadline.remaining()) { listOfNotNull(findConflict(mission)) }
            ?: listOfNotNull(findConflict(mission, Source.CACHE))
    conflict.firstOrNull()?.let { throw MissionOverlapException(it) }
    val missions = missionsOf(mission.eventId)
    val document = if (mission.id.isBlank()) missions.document() else missions.document(mission.id)
    val persisted = mission.copy(id = document.id)
    val confirmed =
        document
            .set(persisted.toFirestoreMap())
            .confirmedOrReported(
                RefusedWrite(WriteKind.MISSION_CREATED, persisted.title),
                refusedWrites,
                deadline.remaining(),
                connectivity,
            )
    Saved(persisted, pending = !confirmed)
  }

  override suspend fun getMission(eventId: String, missionId: String): Mission? =
      translatingErrors {
        missionsOf(eventId).document(missionId).get().await().takeIf { it.exists() }?.toMission()
      }

  override suspend fun getMissionsByEvent(eventId: String): List<Mission> = translatingErrors {
    missionsOf(eventId).get().await().documents.map { it.toMission() }
  }

  /**
   * Listens with the metadata changes, so the backend confirming missions first read from the cache
   * is delivered even when they did not change: otherwise [Synced.fromCache] would stay true. The
   * same goes for a write this phone has not had confirmed yet, which [Mission.pending] says.
   */
  override fun observeMissionsByEvent(eventId: String): Flow<Synced<List<Mission>>> =
      missionsOf(eventId)
          .listen(
              ::toRepositoryException,
              MissionRepositoryException::Unknown,
              includeMetadataChanges = true,
          ) {
            Synced(
                it.documents.map { mission ->
                  mission.toMission().copy(pending = mission.metadata.hasPendingWrites())
                },
                it.metadata.isFromCache,
            )
          }
          // The other metadata changes give the same missions.
          .distinctUntilChanged()

  /**
   * One query per team on [MissionSchema.TEAM_ID], inside the event's subcollection, so the server
   * returns the missions of those teams only and the others are never downloaded.
   *
   * One equality query per team rather than a single `in` filter over all of them: a rule
   * restricting a manager to their own teams then has a single team id to check per request, and no
   * request grows past the document limits such a rule is subject to. Each team is a separate
   * request, but they are sent concurrently, so the call takes about as long as the slowest of them
   * rather than their sum. A mission belongs to one team, so none comes back twice, and no team
   * means no request at all, which is why an empty [teamIds] never reaches Firestore.
   */
  override suspend fun getMissionsByTeams(eventId: String, teamIds: Set<String>): List<Mission> =
      translatingErrors {
        coroutineScope {
          teamIds
              .map { teamId ->
                async {
                  missionsOf(eventId)
                      .whereEqualTo(MissionSchema.TEAM_ID, teamId)
                      .get()
                      .await()
                      .documents
                      .map { it.toMission() }
                }
              }
              .awaitAll()
              .flatten()
        }
      }

  /**
   * Queries the `missions` collection group, so one request covers every event. The missions are
   * sorted here rather than by Firestore: ordering an array-contains query on another field would
   * need a composite index, and a volunteer only has a handful of missions.
   */
  override suspend fun getMissionsAssignedTo(userId: String): List<Mission> = translatingErrors {
    assignedTo(userId).get().await().toAssignedMissions()
  }

  /**
   * Listens to the query of [getMissionsAssignedTo], so the same rules and indexes apply, and
   * leaves out the same malformed missions. A listener error ends the flow with a
   * [MissionRepositoryException].
   *
   * Metadata changes are listened to as well: the backend confirming the missions read from the
   * cache changes nothing but `isFromCache`, so it would not be emitted otherwise. The other
   * metadata changes give the same missions again, which are not emitted twice.
   */
  override fun observeMissionsAssignedTo(userId: String): Flow<AssignedMissions> =
      assignedTo(userId)
          .listen(
              ::toRepositoryException,
              MissionRepositoryException::Unknown,
              includeMetadataChanges = true,
          ) {
            AssignedMissions(it.toAssignedMissions(), it.metadata.isFromCache)
          }
          .distinctUntilChanged()

  override suspend fun assignedMissionEvents(userId: String): Set<String> = translatingErrors {
    assignedDocuments(userId).mapNotNull { it.reference.parent.parent?.id }.toSet()
  }

  override suspend fun leaveAssignedMissions(userId: String) {
    if (auth.currentUser?.uid != userId) throw MissionRepositoryException.PermissionDenied()
    translatingErrors {
      // As leaveEveryEvent does: a mission the backend keeps refusing blocks itself, not the ones
      // after it, and the first refusal is thrown once they have all been tried.
      var refused: FirebaseFirestoreException? = null
      assignedDocuments(userId).forEach { document ->
        try {
          leaveMission(document.reference, userId)
        } catch (e: FirebaseFirestoreException) {
          val first = refused
          if (first == null) refused = e else first.addSuppressed(e)
        }
      }
      refused?.let { throw it }
    }
  }

  /**
   * The missions [userId] is assigned to, from the server, with what this device still has queued
   * settled first: Source.SERVER compensates latency, so an unconfirmed write would otherwise hide
   * a mission the backend still assigns them. The documents are not mapped: a malformed one has to
   * be left all the same, and [toAssignedMissions] would drop it.
   */
  private suspend fun assignedDocuments(userId: String): List<DocumentSnapshot> {
    firestore.waitForPendingWrites().await()
    return assignedTo(userId).get(Source.SERVER).await().documents
  }

  /**
   * Takes [userId] out of [mission] unless it records them: completed, at or past its end, without
   * an end to tell it from one already over, or holding their check-in. The mission and that
   * check-in are read in the transaction, the missing check-in included, so a check-in written
   * meanwhile runs it again and the mission is then kept.
   *
   * The end is judged against the phone's clock and by the rules against the server's. A phone
   * running ahead sees as over a mission the server still has open, and keeps it; one running
   * behind sends a write the rules refuse, failing the call until real time catches up. No margin
   * is taken: it would keep a mission the policy says to free.
   */
  private suspend fun leaveMission(mission: DocumentReference, userId: String) {
    val checkIn = mission.collection(CheckInSchema.COLLECTION).document(userId)
    firestore
        .runTransaction { transaction ->
          val snapshot = transaction.get(mission)
          val checkedIn = transaction.get(checkIn).exists()
          val assignees = (snapshot.get(MissionSchema.ASSIGNEE_IDS) as? List<*>).orEmpty()
          // Read with safe casts, as the mappers do: the typed getters raise a bare Firebase
          // failure on a field of another type, and a malformed mission must be kept, not fail
          // the sweep.
          val endAt = (snapshot.get(MissionSchema.END_AT) as? Timestamp)?.toInstant()
          val records =
              checkedIn ||
                  snapshot.get(MissionSchema.COMPLETED) == true ||
                  endAt == null ||
                  !endAt.isAfter(clock.instant())
          if (snapshot.exists() && userId in assignees && !records) {
            transaction.update(mission, MissionSchema.ASSIGNEE_IDS, FieldValue.arrayRemove(userId))
          }
          null
        }
        .await()
  }

  private fun assignedTo(userId: String): Query =
      firestore
          .collectionGroup(MissionSchema.COLLECTION)
          .whereArrayContains(MissionSchema.ASSIGNEE_IDS, userId)

  /**
   * Maps the missions of every event a user is assigned in, leaving out and logging those that do
   * not match the schema: one malformed mission in an old event must not hide the missions of all
   * the others. The reads limited to one event still fail on it, as a schema problem must not pass
   * for "no mission" there.
   */
  private fun QuerySnapshot.toAssignedMissions(): List<Mission> =
      documents
          .mapNotNull { document ->
            try {
              document.toMission()
            } catch (e: IllegalStateException) {
              // Only around this pure mapping: around an await() it would swallow cancellation.
              Log.w(TAG, "Left out the malformed mission ${document.reference.path}", e)
              null
            }
          }
          .sortedBy { it.startAt }

  /**
   * A read, then a batch rather than a transaction, so the change is kept on the phone offline
   * (#1077): a transaction needs a connection. The mission, and the event when someone is told, are
   * read from the server within [writeTimeout], or else from the cache, as [createMission] reads
   * its overlap check. The commit waits for the rest of [writeTimeout]: offline, the change is then
   * [Saved.pending], kept on the phone until the connection is back.
   *
   * The limit and the completion are checked against the mission read, which may be older than the
   * stored one. `firestore.rules` checks both again on the stored mission, so the backend refuses
   * an assignment above the need or onto a completed mission; a refusal that comes after the wait
   * is not reported (#1058). The read and the commit are not atomic, online as well as offline: the
   * whole list is written, so a change made meanwhile on another phone or by a cleanup (someone
   * leaving the event, or deleting their account) is overwritten, and the notifications are worked
   * out from the mission read, so they may tell someone of a change that the stored list had
   * already made or undone (see Known gaps in `docs/firestore-schema.md`).
   *
   * In the same batch, each person added gets a MISSION_ASSIGNED (ADDED) and each person removed
   * one (REMOVED), so a volunteer is never told of an assignment that was not written. The one
   * acting is never told, even when they assign themself, and the event's title is read only when
   * someone else is. A completed mission tells nobody: once it is over, changing its assignees only
   * records who was really there.
   */
  override suspend fun updateAssignees(
      eventId: String,
      missionId: String,
      assigneeIds: List<String>,
  ): Saved<Unit> {
    requireDistinctAssignees(assigneeIds)
    val senderId = signedInUserId()
    val document = missionsOf(eventId).document(missionId)
    return translatingErrors {
      val deadline = TimeSource.Monotonic.markNow() + writeTimeout
      val stored = document.readWithin(deadline).toStoredMission()
      requireRoomInMission(stored.volunteersNeeded, assigneeIds.size)
      val changes =
          if (isCompleted(stored.completed, stored.endAt, clock.instant())) emptyList()
          else listOf(stored to stored.copy(assigneeIds = assigneeIds))
      val added = missionsByAddedPerson(changes) - senderId
      val removed = missionsByRemovedPerson(changes) - senderId
      val batch = firestore.batch().update(document, MissionSchema.ASSIGNEE_IDS, assigneeIds)
      if (added.isNotEmpty() || removed.isNotEmpty()) {
        val eventTitle = eventOf(eventId).readWithin(deadline).toEventTitle()
        val notices =
            assignedNotices(eventId, eventTitle, senderId, NotificationData.Value.ADDED, added) +
                assignedNotices(
                    eventId,
                    eventTitle,
                    senderId,
                    NotificationData.Value.REMOVED,
                    removed,
                )
        notices.forEach { (inboxDocument, fields) -> batch[inboxDocument] = fields }
      }
      Saved(Unit, pending = !batch.commit().confirmedWithin(deadline.remaining(), connectivity))
    }
  }

  /**
   * A transaction rather than a batch: the number of assignees and the completion of each mission
   * are read here, with the titles and times the notifications list, and the writes go through only
   * if none of them changed meanwhile. Every read comes before any write, as a transaction
   * requires, and the block keeps nothing outside itself, since Firestore runs it again when a
   * document changes in between. Like every transaction, it needs a connection.
   *
   * Completion is measured by [clock], the device's, so a completed mission is reported as a
   * [MissionCompletedException]. `firestore.rules` checks the same by the server's clock (#753): on
   * a device whose clock is behind, a mission the server sees over fails the whole commit with
   * [MissionRepositoryException.PermissionDenied].
   *
   * The other missions a person added already holds at the same time are found before it, by
   * [missionsInTheWay], as a transaction cannot query, and read again in it, so one they left
   * meanwhile no longer counts (#784).
   */
  override suspend fun addAssignees(eventId: String, additions: Map<String, List<String>>) {
    requireValidAdditions(additions)
    val wanted = additions.filterValues { it.isNotEmpty() }
    if (wanted.isEmpty()) return
    val senderId = signedInUserId()
    translatingErrors {
      val inTheWay = missionsInTheWay(eventId, wanted)
      firestore
          .runTransaction { transaction ->
            val eventTitle = transaction.get(eventOf(eventId)).toEventTitle()
            val stored =
                wanted.keys.map {
                  transaction.get(missionsOf(eventId).document(it)).toStoredMission()
                }
            val now = clock.instant()
            val changes = stored.mapNotNull { mission ->
              mission.withAdded(wanted.getValue(mission.id), now)?.let { mission to it }
            }
            // A mission of the call that adds nobody new still holds its people, so it counts too.
            // The others are read again, before any write: one gone or malformed meanwhile is left
            // out.
            requireFreeAssignees(
                changes,
                stored + inTheWay.mapNotNull { transaction.get(it).toMissionOrNull() },
            )
            for ((_, updated) in changes) {
              transaction.update(
                  missionsOf(eventId).document(updated.id),
                  MissionSchema.ASSIGNEE_IDS,
                  updated.assigneeIds,
              )
            }
            assignedNotices(
                    eventId,
                    eventTitle,
                    senderId,
                    NotificationData.Value.ADDED,
                    missionsByAddedPerson(changes),
                )
                .forEach { (inboxDocument, fields) -> transaction.set(inboxDocument, fields) }
            null
          }
          .await()
    }
  }

  /**
   * The other missions of [eventId] in the way of [wanted]: those that hold someone added to a
   * mission of [wanted] and whose slot overlaps it, read with one query of the event's missions.
   * The missions of [wanted] are left out, as the transaction reads each of them anyway. In a
   * schedule just proposed there are none, so the transaction reads nothing more.
   *
   * A query the backend refuses finds none: the rules refuse it for an event that is gone or that
   * the user may not read, which the transaction then reports as it reads the event and the
   * missions, as [MissionRepositoryException.NotFound] or
   * [MissionRepositoryException.PermissionDenied].
   */
  private suspend fun missionsInTheWay(
      eventId: String,
      wanted: Map<String, List<String>>,
  ): List<DocumentReference> {
    val missions =
        try {
          missionsOf(eventId).get().await().documents.mapNotNull { it.toMissionOrNull() }
        } catch (e: FirebaseFirestoreException) {
          if (e.code != Code.PERMISSION_DENIED) throw e
          emptyList()
        }
    val byId = missions.associateBy { it.id }
    return missions
        .filter { other ->
          other.id !in wanted &&
              wanted.any { (id, people) ->
                people.any { it in other.assigneeIds } && byId[id]?.overlaps(other) == true
              }
        }
        .map { missionsOf(eventId).document(it.id) }
  }

  /** The mission stored in this snapshot, or null when it is gone or does not match the schema. */
  private fun DocumentSnapshot.toMissionOrNull(): Mission? =
      if (!exists()) null
      else
          try {
            toMission()
          } catch (_: IllegalStateException) {
            // Only around this pure mapping: around an await() it would swallow cancellation.
            null
          }

  /**
   * For each person of [missionsByPerson], one MISSION_ASSIGNED listing their missions, as a
   * document and its fields for the caller's write, leaving out [senderId] as [InboxDocs.documents]
   * does.
   */
  private fun assignedNotices(
      eventId: String,
      eventTitle: String,
      senderId: String,
      change: String,
      missionsByPerson: Map<String, List<Mission>>,
  ): List<Pair<DocumentReference, Map<String, Any>>> =
      missionsByPerson.flatMap { (userId, missions) ->
        InboxDocs.documents(
            firestore,
            listOf(userId),
            NotificationKind.MISSION_ASSIGNED,
            eventId,
            eventTitle,
            senderId,
            missionAssignedData(change, missions),
        )
      }

  /**
   * This document read from the server until [deadline], or else from the cache: offline, a read
   * from the server would wait until Firestore notices the connection is gone. A document the cache
   * does not hold then fails with UNAVAILABLE.
   */
  private suspend fun DocumentReference.readWithin(deadline: TimeMark): DocumentSnapshot =
      withTimeoutOrNull(deadline.remaining()) { get().await() } ?: get(Source.CACHE).await()

  /** The signed-in user, who acts and so sends the notifications, read before any request. */
  private fun signedInUserId(): String =
      auth.currentUser?.uid ?: throw MissionRepositoryException.PermissionDenied()

  private fun eventOf(eventId: String) =
      firestore.collection(EventSchema.COLLECTION).document(eventId)

  /** The title of the event stored in this snapshot, failing with NOT_FOUND when it is missing. */
  private fun DocumentSnapshot.toEventTitle(): String {
    if (!exists()) {
      throw FirebaseFirestoreException("Event '${reference.path}' does not exist", Code.NOT_FOUND)
    }
    return requireString("Event", EventSchema.TITLE)
  }

  /**
   * Updates the editable fields only, so the document keeps its id, team, assignees, creation time
   * and completion, and its check-ins are left as they are.
   *
   * The overlap check reads the team's missions before the write, so like in [createMission] it is
   * not atomic. The limit on [Mission.volunteersNeeded] depends on the stored mission, so it is
   * checked again in a transaction, as in [addAssignees]. Like every transaction, it needs a
   * connection.
   *
   * `firestore.rules` is what refuses the change of a completed mission, measured by the server's
   * clock. The completion is checked here only to report it as a [MissionCompletedException] rather
   * than a denied write: before the overlap check, and again in the transaction, for a mission
   * completed in between.
   *
   * When the time or the place changes, each assignee but the one acting gets a MISSION_CHANGED in
   * the same transaction, with the mission as it is once changed (see [missionChangedData]).
   */
  override suspend fun updateMission(mission: Mission) {
    requireValidUpdate(mission)
    val senderId = signedInUserId()
    val document = missionsOf(mission.eventId).document(mission.id)
    translatingErrors {
      val stored = document.get().await().toStoredMission()
      requireNotCompleted(stored, clock.instant())
      findConflict(stored.withEditableFieldsOf(mission))?.let { throw MissionOverlapException(it) }
      firestore
          .runTransaction { transaction ->
            val current = transaction.get(document).toStoredMission()
            requireNotCompleted(current, clock.instant())
            requireRoomForAssignees(current, mission)
            val told = current.assigneeIds - senderId
            val data =
                if (told.isEmpty()) null
                else missionChangedData(current, current.withEditableFieldsOf(mission))
            // Every read before any write, as a transaction requires.
            val eventTitle = data?.let { transaction.get(eventOf(mission.eventId)).toEventTitle() }
            transaction.update(document, mission.toEditableFieldsMap())
            if (data != null && eventTitle != null) {
              InboxDocs.documents(
                      firestore,
                      told,
                      NotificationKind.MISSION_CHANGED,
                      mission.eventId,
                      eventTitle,
                      senderId,
                      data,
                  )
                  .forEach { (inboxDocument, fields) -> transaction.set(inboxDocument, fields) }
            }
            null
          }
          .await()
    }
  }

  /**
   * Waits at most [writeTimeout] for the backend; offline, the update stays queued and the
   * completion is [Saved.pending]. Firestore refuses an update of a missing document only once the
   * server answers, so offline a missing mission is not reported as
   * [MissionRepositoryException.NotFound].
   */
  override suspend fun markCompleted(eventId: String, missionId: String): Saved<Unit> =
      translatingErrors {
        val update = missionsOf(eventId).document(missionId).update(MissionSchema.COMPLETED, true)
        val refusal = RefusedWrite(WriteKind.MISSION_COMPLETED)
        Saved(
            Unit,
            pending =
                !update.confirmedOrReported(refusal, refusedWrites, writeTimeout, connectivity),
        )
      }

  /**
   * The first other existing mission [mission] conflicts with, or null. Only a GeoTimed mission of
   * a team can conflict, so only then are that team's missions read. The stored version of
   * [mission] itself is skipped, so an update never conflicts with its own former slot. They are
   * read from [source].
   */
  private suspend fun findConflict(mission: Mission, source: Source = Source.DEFAULT): Mission? {
    if (!mission.isGeoTimed || mission.teamId == null) return null
    return missionsOf(mission.eventId)
        .whereEqualTo(MissionSchema.TEAM_ID, mission.teamId)
        .get(source)
        .await()
        .documents
        .map { it.toMission() }
        .firstOrNull { it.id != mission.id && mission.conflictsWith(it) }
  }

  /** The time left until this deadline, negative once it passed. */
  private fun TimeMark.remaining(): Duration = -elapsedNow()

  /** The mission stored in this snapshot, failing with NOT_FOUND when it does not exist. */
  private fun DocumentSnapshot.toStoredMission(): Mission {
    if (!exists()) {
      throw FirebaseFirestoreException("Mission '${reference.path}' does not exist", Code.NOT_FOUND)
    }
    return toMission()
  }

  companion object {
    private const val TAG = "FirestoreMissionRepository"

    /** Translates a Firestore error into the [MissionRepositoryException] callers handle. */
    internal fun toRepositoryException(e: FirebaseFirestoreException): MissionRepositoryException =
        when (e.code) {
          Code.NOT_FOUND -> MissionRepositoryException.NotFound(e)
          Code.PERMISSION_DENIED,
          Code.UNAUTHENTICATED -> MissionRepositoryException.PermissionDenied(e)
          Code.UNAVAILABLE,
          Code.DEADLINE_EXCEEDED -> MissionRepositoryException.Unavailable(e)
          else -> MissionRepositoryException.Unknown(e)
        }

    /**
     * Runs [block], rethrowing its Firestore errors as [MissionRepositoryException]. Other errors,
     * such as an [IllegalArgumentException] for invalid input, pass through unchanged.
     */
    private inline fun <T> translatingErrors(block: () -> T): T =
        try {
          block()
        } catch (e: FirebaseFirestoreException) {
          throw toRepositoryException(e)
        }
  }
}
