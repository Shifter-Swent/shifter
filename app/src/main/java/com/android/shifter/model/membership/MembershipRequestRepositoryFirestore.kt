// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.membership

import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import com.swent.shifter.model.Synced
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.firestore.listen
import com.swent.shifter.model.location.LiveLocationSchema
import com.swent.shifter.model.mission.MissionSchema
import com.swent.shifter.model.mission.isCompleted
import com.swent.shifter.model.notification.InboxDocs
import com.swent.shifter.model.notification.MissionLine
import com.swent.shifter.model.notification.NotificationData
import com.swent.shifter.model.notification.NotificationKind
import com.swent.shifter.model.shift.PublicShiftSchema
import com.swent.shifter.model.shift.ShiftSchema
import com.swent.shifter.model.team.ManagerIndexSchema
import com.swent.shifter.model.team.TeamChange
import com.swent.shifter.model.team.TeamSchema
import com.swent.shifter.model.team.hasMember
import com.swent.shifter.model.team.indexManagerChange
import com.swent.shifter.model.team.teamChangeOf
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.tasks.await

/**
 * [MembershipRequestRepository] backed by `events/{eventId}/membershipRequests/{userId}`.
 *
 * The document id is the volunteer's user id, so a volunteer cannot send two requests to the same
 * event and the security rules can check they only write their own.
 *
 * A decision that changes a team's members tells its manager in the same commit, sent by the
 * signed-in user that [auth] gives: the organizer who decides, or the volunteer who withdraws. A
 * decision also drops an APPLICATION_DECIDED in the volunteer's inbox in the same commit (#603),
 * and a new application a NEW_APPLICATION in the organizer's (#595).
 *
 * [now] tells which shifts have not started, to put a volunteer back in when a rejection is undone.
 */
class MembershipRequestRepositoryFirestore(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth,
    private val now: () -> Instant = Instant::now,
) : MembershipRequestRepository {

  /**
   * The chosen shifts are checked before the transaction, through their public slots (#474), and
   * written in it without being read, so volunteers applying to the same shifts at once do not make
   * each other's transaction run again. One closed in between fails the commit, which is then
   * reported as [MembershipRequestRepositoryException.ShiftClosed].
   *
   * A new request also drops a NEW_APPLICATION in the organizer's inbox in the same commit (#595),
   * unless the organizer applies to their own event. A request already sent drops nothing.
   */
  override suspend fun apply(eventId: String, request: MembershipRequest): MembershipRequest =
      translatingErrors {
        val ref = requests(eventId).document(request.userId)
        val pending =
            request.copy(
                id = request.userId,
                status = MembershipRequestStatus.PENDING,
                shiftIds = request.shiftIds.distinct(),
            )
        requireShiftsWithinLimit(pending.shiftIds)
        val shifts = pending.shiftIds.map { shift(eventId, it) }
        val slots = pending.shiftIds.map { publicSlot(eventId, it) }
        failIfClosed(slots)
        // A transaction makes check-then-create atomic, so a double tap cannot overwrite a
        // decision, and writes the request with its shifts, so neither lists the other alone. It
        // returns the existing document, or null once it wrote the pending request.
        val existing =
            reportingClosedShifts(slots) {
              db.runTransaction { transaction ->
                    val sent = transaction.get(ref)
                    sent.takeIf { it.exists() }
                        ?: null.also {
                          // Read only for a new request, still before any write.
                          val event = transaction.get(event(eventId))
                          transaction.set(ref, pending.toFirestoreMap())
                          shifts.forEach { transaction.join(it, pending.userId) }
                          applicationNotifications(eventId, event, pending.userId).forEach {
                              (document, fields) ->
                            transaction.set(document, fields)
                          }
                        }
                  }
                  .await()
            }
        existing?.toRequestOrThrow() ?: pending
      }

  /**
   * The request, the participants, the team and the notifications of its manager and of the
   * volunteer commit atomically: a failed write prevents the others from being applied.
   *
   * A request of no team (#1083) joins no team, and so tells no manager.
   *
   * A transaction, because whether the volunteer really joins the team, and so whether its manager
   * is told, depends on the members the write lands on. Unlike the batch it replaces, it needs a
   * connection, so an offline acceptance now fails instead of landing on reconnection. A request
   * that cannot be decided is refused by it and reported after it, as in [undoRejection].
   *
   * The volunteer is told only when the request the transaction reads was not accepted already, so
   * two acceptances never notify them twice, and when the event has a title, which the notification
   * shows. Only a request it reads as rejected has its shifts read, to put the volunteer back in
   * them, so volunteers joining the shifts of a pending one never make it run again.
   */
  override suspend fun accept(eventId: String, userId: String, seen: MembershipRequestStatus?) {
    val senderId = signedInUserId()
    translatingErrors {
      val request = requests(eventId).document(userId)
      val change = teamChangeOf(db, eventId, senderId, userId)
      val refusal =
          db.runTransaction { transaction ->
                val snapshot = transaction.get(request)
                val allowed = allowedFor(seen, MembershipRequestStatus.ACCEPTED)
                snapshot.refusalUnless(allowed, eventId, userId)?.let {
                  return@runTransaction it
                }
                val stored = snapshot.toRequestOrThrow()
                val acceptedAlready = stored.status == MembershipRequestStatus.ACCEPTED
                // Every read before any write, as a transaction requires.
                val eventTitle =
                    if (acceptedAlready) null else transaction.get(event(eventId)).eventTitle()
                val team = stored.teamId?.let { team(eventId, it) }
                val teamSnapshot = team?.let { transaction.get(it) }
                val rejected = stored.status == MembershipRequestStatus.REJECTED
                val shifts =
                    if (rejected) transaction.shiftsToRejoin(eventId, snapshot, userId)
                    else emptyList()
                transaction.update(
                    request,
                    MembershipRequestSchema.STATUS,
                    MembershipRequestStatus.ACCEPTED.name,
                )
                transaction.set(
                    participants(eventId),
                    mapOf(EventParticipantsSchema.PARTICIPANT_IDS to FieldValue.arrayUnion(userId)),
                    SetOptions.merge(),
                )
                if (team != null && teamSnapshot != null) {
                  transaction.joinTeam(team, teamSnapshot, userId, change)
                }
                shifts.forEach { transaction.join(it, userId) }
                eventTitle?.let {
                  decisionNotifications(
                          eventId,
                          it,
                          userId,
                          senderId,
                          NotificationData.Value.ACCEPTED,
                      )
                      .forEach { (document, fields) -> transaction.set(document, fields) }
                }
                null
              }
              .await()
      refusal?.let { throw it }
    }
  }

  /**
   * The volunteer is told only when the request was not rejected already, as in [accept]. The
   * event's title is read in the transaction, with the other reads.
   */
  override suspend fun reject(eventId: String, userId: String, seen: MembershipRequestStatus?) {
    val senderId = signedInUserId()
    translatingErrors {
      val request = requests(eventId).document(userId)
      val listing = shiftsListing(eventId, userId)
      val change = teamChangeOf(db, eventId, senderId, userId)
      // A transaction, so the team is left alone only if it is really gone when the write lands. It
      // returns why the request cannot be decided, or null once the decision is written.
      val refusal =
          db.runTransaction { transaction ->
                val snapshot = transaction.get(request)
                rejectionRefusal(snapshot, eventId, userId, seen)?.let {
                  return@runTransaction it
                }
                val rejectedAlready =
                    snapshot.get(MembershipRequestSchema.STATUS) ==
                        MembershipRequestStatus.REJECTED.name
                // Every read before any write, as a transaction requires.
                val eventTitle =
                    if (rejectedAlready) null else transaction.get(event(eventId)).eventTitle()
                val teamId = snapshot.get(MembershipRequestSchema.TEAM_ID) as? String
                val team = teamId?.let { team(eventId, it) }
                val teamSnapshot = team?.let { transaction.get(it) }
                val shifts = transaction.shiftsToLeave(eventId, snapshot, listing)
                // Only a volunteer really taken out of the team has its manager told.
                if (teamSnapshot?.hasMember(userId) == true) {
                  change.tell(transaction, teamSnapshot, NotificationData.Value.LEFT)
                }
                transaction.update(
                    request,
                    MembershipRequestSchema.STATUS,
                    MembershipRequestStatus.REJECTED.name,
                )
                shifts.forEach { transaction.leave(it, userId) }
                // Merge also handles rejection before a participants document exists.
                transaction.set(
                    participants(eventId),
                    mapOf(
                        EventParticipantsSchema.PARTICIPANT_IDS to FieldValue.arrayRemove(userId)
                    ),
                    SetOptions.merge(),
                )
                // Rejecting an accepted request takes the volunteer out of their team as well,
                // unless the team was deleted meanwhile: then there is nothing to leave.
                if (team != null && teamSnapshot?.exists() == true) {
                  transaction.leaveTeam(team, teamSnapshot, userId)
                }
                eventTitle?.let {
                  decisionNotifications(
                          eventId,
                          it,
                          userId,
                          senderId,
                          NotificationData.Value.REJECTED,
                      )
                      .forEach { (document, fields) -> transaction.set(document, fields) }
                }
                null
              }
              .await()
      refusal?.let { throw it }
    }
  }

  /**
   * A transaction, so the request is still rejected when the write lands, and the volunteer is put
   * back in the shifts it lists then. A refusal is returned by it and thrown after it, as in
   * [moveToTeam]. The volunteer is not told: My Events shows them the request pending again.
   */
  override suspend fun undoRejection(eventId: String, userId: String) {
    translatingErrors {
      val request = requests(eventId).document(userId)
      val refusal =
          db.runTransaction { transaction ->
                val snapshot = transaction.get(request)
                val allowed =
                    allowedFor(MembershipRequestStatus.REJECTED, MembershipRequestStatus.PENDING)
                snapshot.refusalUnless(allowed, eventId, userId)?.let {
                  return@runTransaction it
                }
                // Undone already, by a call whose answer was lost: the rules refuse to write it
                // again.
                if (snapshot.toRequestOrThrow().status == MembershipRequestStatus.PENDING) {
                  return@runTransaction null
                }
                val shifts = transaction.shiftsToRejoin(eventId, snapshot, userId)
                transaction.update(
                    request,
                    MembershipRequestSchema.STATUS,
                    MembershipRequestStatus.PENDING.name,
                )
                shifts.forEach { transaction.join(it, userId) }
                null
              }
              .await()
      refusal?.let { throw it }
    }
  }

  override suspend fun withdraw(eventId: String, userId: String, notifyManager: Boolean) {
    val senderId = signedInUserId()
    translatingErrors {
      val request = requests(eventId).document(userId)
      val listing = shiftsListing(eventId, userId)
      val change = if (notifyManager) teamChangeOf(db, eventId, senderId, userId) else null
      // The rules keep an ACCEPTED request and participation in step, so the volunteer's own
      // request says whether they are a participant: they need not read the participants document.
      // A pending request may have no participants document yet, and a volunteer may not create it.
      db.runTransaction { transaction ->
            val snapshot = transaction.get(request)
            val accepted =
                snapshot.getString(MembershipRequestSchema.STATUS) ==
                    MembershipRequestStatus.ACCEPTED.name
            val team =
                snapshot
                    .getString(MembershipRequestSchema.TEAM_ID)
                    ?.takeIf { accepted }
                    ?.let { team(eventId, it) }
            // Read before any write, as a transaction requires.
            val teamSnapshot = team?.let { transaction.get(it) }
            val shifts = transaction.shiftsToLeave(eventId, snapshot, listing)
            // Only a volunteer really taken out of the team has its manager told, and here it
            // is the volunteer themself who tells them.
            if (teamSnapshot?.hasMember(userId) == true) {
              change?.tell(transaction, teamSnapshot, NotificationData.Value.LEFT)
            }
            if (accepted) {
              transaction.update(
                  participants(eventId),
                  EventParticipantsSchema.PARTICIPANT_IDS,
                  FieldValue.arrayRemove(userId),
              )
            }
            if (team != null && teamSnapshot != null) {
              transaction.leaveTeam(team, teamSnapshot, userId)
            }
            transaction.delete(request)
            shifts.forEach { transaction.leave(it, userId) }
            null
          }
          .await()
    }
  }

  override suspend fun leaveEveryEvent(userId: String, alsoLeaving: Set<String>) {
    if (auth.currentUser?.uid != userId) {
      throw MembershipRequestRepositoryException.PermissionDenied()
    }
    translatingErrors {
      db.waitForPendingWrites().await()
      val requested =
          db.collectionGroup(MembershipRequestSchema.COLLECTION)
              .whereEqualTo(MembershipRequestSchema.USER_ID, userId)
              .get(Source.SERVER)
              .await()
              .documents
              .mapNotNull { it.reference.parent.parent?.id }
      // Each event is left on its own, so one the backend keeps refusing — a commit over its
      // write limit, or an event that is gone — blocks itself and not the events after it. The
      // first refusal is kept and thrown once they have all been tried, so the sweep never reports
      // success while an event is left behind. Anything else, a cancellation included, ends it at
      // once.
      var refused: FirebaseFirestoreException? = null
      (requested + alsoLeaving).toSet().forEach { eventId ->
        try {
          leaveEvent(eventId, userId)
        } catch (e: FirebaseFirestoreException) {
          val first = refused
          if (first == null) refused = e else first.addSuppressed(e)
        }
      }
      refused?.let { throw it }
    }
  }

  /**
   * Leaves [eventId] in one commit. The teams and the shifts are found first, as a transaction
   * cannot run a query, and read again inside it: one left or deleted meanwhile is skipped.
   *
   * One commit, never several: the request is the only thing a later run finds this event by once
   * no mission of it is assigned, and the rules only let a team be left after that request is gone,
   * so splitting the work would leave the rest unreachable. The five hundred writes a commit holds
   * are the bound, the request, the participants and the index, two per team and one per shift, so
   * the 490 shifts the rules allow leave room for three teams. Beyond that the commit is refused
   * and nothing is written, which the caller sees as a failure, not a half deletion.
   *
   * The participants are written without being read, which the rules do not allow this user to do:
   * `arrayRemove` leaves the next list to the server, and a merging set writes the empty list when
   * the event has no such document, which an organizer assigning someone who never joined leaves.
   * It is skipped for a request still pending, the one state with no participation to take.
   */
  private suspend fun leaveEvent(eventId: String, userId: String) {
    val request = requests(eventId).document(userId)
    val listing = shiftsListing(eventId, userId, fromServer = true)
    val teams = teamsOf(eventId, userId)
    db.runTransaction { transaction ->
          val snapshot = transaction.get(request)
          // Read before any write, as a transaction requires, and read now rather than trusted
          // from the search: the status may have changed since.
          val snapshots = teams.map { it to transaction.get(it) }
          val shifts = transaction.shiftsToLeave(eventId, snapshot, listing)
          val pending =
              snapshot.getString(MembershipRequestSchema.STATUS) ==
                  MembershipRequestStatus.PENDING.name
          if (!pending) {
            transaction.set(
                participants(eventId),
                mapOf(EventParticipantsSchema.PARTICIPANT_IDS to FieldValue.arrayRemove(userId)),
                SetOptions.merge(),
            )
          }
          snapshots.forEach { (team, teamSnapshot) ->
            if (teamSnapshot.exists()) {
              transaction.leaveTeam(team, teamSnapshot, userId, mirrorIndex = false)
            }
          }
          // Deleted outright, not mirrored: nothing of it is left to agree with, and a team the
          // deletion cannot reach is for the administrative cleanup.
          transaction.delete(managerIndexEntry(eventId, userId))
          if (snapshot.exists()) transaction.delete(request)
          shifts.forEach { transaction.leave(it, userId) }
          null
        }
        .await()
  }

  /**
   * The teams of [eventId] that [userId] is in or manages, read from the server, so the deletion
   * finds the ones its request does not name. Only these two queries, never the whole collection: a
   * user reads a team only as the organizer, a participant, its manager or one of its members
   * (#474), so a pending applicant would be refused the listing.
   */
  private suspend fun teamsOf(eventId: String, userId: String): List<DocumentReference> =
      coroutineScope {
        val teams =
            db.collection(EventSchema.COLLECTION)
                .document(eventId)
                .collection(TeamSchema.COLLECTION)
        listOf(
                teams.whereArrayContains(TeamSchema.MEMBER_IDS, userId),
                teams.whereEqualTo(TeamSchema.MANAGER_ID, userId),
            )
            .map { query -> async { query.get(Source.SERVER).await().documents } }
            .awaitAll()
            .flatten()
            .map { it.reference }
            .distinctBy { it.path }
      }

  private fun managerIndexEntry(eventId: String, userId: String): DocumentReference =
      db.collection(EventSchema.COLLECTION)
          .document(eventId)
          .collection(ManagerIndexSchema.COLLECTION)
          .document(userId)

  /**
   * The missions are found before the transaction, which cannot run a query: the open missions of
   * the old team that [userId] is assigned to. A mission assigned to them meanwhile keeps them, as
   * it would if it were assigned right after the move. If their request changed team meanwhile,
   * that list is outdated, so the move is refused rather than leaving them on the missions of their
   * old team. A volunteer of no team (#1083) leaves no mission: those of no team, the General ones,
   * are not a team's they leave.
   *
   * A refusal is returned by the transaction and thrown after it: thrown inside, a
   * [FirebaseFirestoreException] would make the SDK run the transaction again, up to five times.
   */
  override suspend fun moveToTeam(eventId: String, userId: String, teamId: String) {
    require(teamId.isNotBlank()) { "The team to move '$userId' to is blank" }
    val senderId = signedInUserId()
    translatingErrors {
      val now = Instant.now()
      val previousTeamId =
          requests(eventId)
              .document(userId)
              .get()
              .await()
              .getString(MembershipRequestSchema.TEAM_ID)
      val missions = previousTeamId?.let { openMissions(eventId, userId, it, now) }.orEmpty()
      val change = teamChangeOf(db, eventId, senderId, userId)
      val refusal: String? =
          db.runTransaction { transaction ->
                transaction.move(eventId, change, userId, teamId, previousTeamId, missions, now)
              }
              .await()
      refusal?.let { throw MembershipRequestRepositoryException.Unknown(IllegalStateException(it)) }
    }
  }

  /** The open missions of [teamId] in [eventId] that [userId] is assigned to, at [now]. */
  private suspend fun openMissions(
      eventId: String,
      userId: String,
      teamId: String,
      now: Instant,
  ): List<DocumentReference> =
      db.collection(EventSchema.COLLECTION)
          .document(eventId)
          .collection(MissionSchema.COLLECTION)
          .whereArrayContains(MissionSchema.ASSIGNEE_IDS, userId)
          .get()
          .await()
          .documents
          .filter { it.isOpenMissionOf(userId, teamId, now) }
          .map { it.reference }

  /**
   * Moves [userId] to [teamId] in this transaction, from [previousTeamId], the team their request
   * named when [missions] were found: out of that team and off those of its [missions] still open.
   * Every read comes before the first write, as a transaction requires. Returns why the move is
   * refused, or null once it is written.
   */
  private fun Transaction.move(
      eventId: String,
      change: TeamChange,
      userId: String,
      teamId: String,
      previousTeamId: String?,
      missions: List<DocumentReference>,
      now: Instant,
  ): String? {
    val request = requests(eventId).document(userId)
    val snapshot = get(request)
    if (
        snapshot.getString(MembershipRequestSchema.STATUS) != MembershipRequestStatus.ACCEPTED.name
    ) {
      return "'$userId' is not an accepted volunteer of event '$eventId'"
    }
    val target = team(eventId, teamId)
    val targetSnapshot = get(target)
    if (!targetSnapshot.exists()) return "Team '$teamId' of event '$eventId' does not exist"
    val from = snapshot.getString(MembershipRequestSchema.TEAM_ID)
    if (from == teamId) {
      rejoin(target, targetSnapshot, userId, change)
      return null
    }
    if (from != previousTeamId) return "The team of '$userId' changed meanwhile, try again"
    val previous = from?.let { team(eventId, it) }
    val previousSnapshot = previous?.let { get(it) }
    if (previousSnapshot?.getString(TeamSchema.MANAGER_ID) == userId) {
      return "'$userId' manages their team and cannot be moved"
    }
    // Read again, so a mission deleted, given to another team, closed or already left meanwhile
    // is left alone, and named by no notification.
    val assigned = missions.map { get(it) }.filter { it.isOpenMissionOf(userId, from, now) }
    // Both managers are told of their own team's change: the one who loses the volunteer, with
    // the missions this move takes them off, and the one who gains them.
    if (previousSnapshot?.hasMember(userId) == true) {
      change.tell(
          this,
          previousSnapshot,
          NotificationData.Value.LEFT,
          assigned.mapNotNull { it.toMissionLine() },
      )
    }
    if (previous != null && previousSnapshot?.exists() == true) {
      leaveTeam(previous, previousSnapshot, userId)
    }
    joinTeam(target, targetSnapshot, userId, change)
    update(request, MembershipRequestSchema.TEAM_ID, teamId)
    assigned.forEach {
      update(it.reference, MissionSchema.ASSIGNEE_IDS, FieldValue.arrayRemove(userId))
    }
    return null
  }

  /**
   * A transaction, so the shifts the volunteer leaves are those their request lists when it
   * changes, and those whose volunteers list them. The chosen shifts are checked before it and
   * joined without being read, as in [apply]. A refusal is returned by the transaction and thrown
   * after it, as in [moveToTeam].
   */
  override suspend fun updateShifts(
      eventId: String,
      userId: String,
      shiftIds: List<String>,
      availability: List<AvailabilitySlot>,
  ) {
    require(availability.isNotEmpty()) { "The availability of '$userId' is empty" }
    val chosen = shiftIds.distinct()
    requireShiftsWithinLimit(chosen)
    translatingErrors {
      val slots = chosen.map { publicSlot(eventId, it) }
      failIfClosed(slots)
      val listing = shiftsListing(eventId, userId)
      val refusal =
          reportingClosedShifts(slots) {
            db.runTransaction { transaction ->
                  transaction.changeShifts(eventId, userId, chosen, availability, listing)
                }
                .await()
          }
      refusal?.let { throw it }
    }
  }

  /**
   * Replaces the shifts of [userId]'s pending request in this transaction: they leave the shifts it
   * no longer lists and those [listing] found that are not chosen, unless gone, and join the new
   * ones. Returns the error that refuses it, or null once written.
   */
  private fun Transaction.changeShifts(
      eventId: String,
      userId: String,
      shiftIds: List<String>,
      availability: List<AvailabilitySlot>,
      listing: List<DocumentReference>,
  ): MembershipRequestRepositoryException? {
    val request = requests(eventId).document(userId)
    val snapshot = get(request)
    if (
        snapshot.getString(MembershipRequestSchema.STATUS) != MembershipRequestStatus.PENDING.name
    ) {
      return MembershipRequestRepositoryException.Unknown(
          IllegalStateException("'$userId' has no pending request for event '$eventId'")
      )
    }
    val before = snapshot.shiftIds()
    val chosen = shiftIds.map { shift(eventId, it).path }.toSet()
    val left = shiftsToLeave(eventId, snapshot, listing).filter { it.path !in chosen }
    update(
        request,
        mapOf(
            MembershipRequestSchema.SHIFT_IDS to shiftIds,
            MembershipRequestSchema.AVAILABILITY to availability.map { it.toFirestoreMap() },
        ),
    )
    (shiftIds - before.toSet()).forEach { join(shift(eventId, it), userId) }
    left.forEach { leave(it, userId) }
    return null
  }

  /** Refuses more shifts than a request can hold, see [MAX_SHIFTS]. */
  private fun requireShiftsWithinLimit(shiftIds: List<String>) {
    require(shiftIds.size <= MAX_SHIFTS) {
      "A request chooses at most $MAX_SHIFTS shifts, not ${shiftIds.size}"
    }
  }

  /**
   * Throws [MembershipRequestRepositoryException.ShiftClosed] if the shift of one of [slots] is
   * closed, read from the server, all at once. Each shift is read through its public slot (#474),
   * which any signed-in user may read and which goes with its shift: a shift opened before the
   * public slots existed has none, so it reads as closed.
   */
  private suspend fun failIfClosed(slots: List<DocumentReference>) {
    val closed = coroutineScope {
      slots
          .map { async { it.takeUnless { slot -> slot.get(Source.SERVER).await().exists() } } }
          .awaitAll()
          .firstNotNullOfOrNull { it }
    }
    if (closed != null) throw MembershipRequestRepositoryException.ShiftClosed(closed.id)
  }

  /**
   * Runs [block], a transaction joining shifts without reading them: one closed meanwhile fails its
   * commit with NOT_FOUND, then reported as [MembershipRequestRepositoryException.ShiftClosed] by
   * reading their public [slots].
   */
  private suspend fun <T> reportingClosedShifts(
      slots: List<DocumentReference>,
      block: suspend () -> T,
  ): T =
      try {
        block()
      } catch (e: FirebaseFirestoreException) {
        if (e.code == Code.NOT_FOUND) {
          try {
            failIfClosed(slots)
          } catch (_: FirebaseFirestoreException) {
            // Failing itself, e.g. offline, the check must not hide why the commit failed.
          }
        }
        throw e
      }

  /**
   * The shifts of [eventId] whose volunteers list [userId], found before the transaction, which
   * cannot run a query. A request may stop listing a shift its volunteer is still in, so its
   * `shiftIds` alone could leave them there. [fromServer] is asked only by the account deletion,
   * which reads the server throughout.
   */
  private suspend fun shiftsListing(
      eventId: String,
      userId: String,
      fromServer: Boolean = false,
  ): List<DocumentReference> {
    val chosen =
        db.collection(EventSchema.COLLECTION)
            .document(eventId)
            .collection(ShiftSchema.COLLECTION)
            .whereArrayContains(ShiftSchema.VOLUNTEER_IDS, userId)
    val read = if (fromServer) chosen[Source.SERVER] else chosen.get()
    return read.await().documents.map { it.reference }
  }

  /**
   * The shifts the volunteer leaves, checked in this transaction: those [listing] found, and those
   * the request in [snapshot] chose, in case one was joined since. A shift that is gone is skipped:
   * the organizer can close one once they took its volunteers out, which no write can then update.
   *
   * Only the organizer, the participants and a shift's own volunteers read it (#474), so a pending
   * or rejected volunteer is refused a shift they are no longer in. The shifts [listing] found
   * still list them and are read; one only the request names is checked through its public slot,
   * which anyone signed in reads. A shift opened before the slots has none, but if the volunteer is
   * in it, [listing] found it.
   */
  private fun Transaction.shiftsToLeave(
      eventId: String,
      snapshot: DocumentSnapshot,
      listing: List<DocumentReference>,
  ): List<DocumentReference> {
    val listed = listing.map { it.path }.toSet()
    val named =
        snapshot.shiftIds().map { shift(eventId, it) }.filter { it.path !in listed }.distinct()
    return listing.filter { get(it).exists() } +
        named.filter { get(publicSlot(eventId, it.id)).exists() }
  }

  /**
   * The shifts the request in [snapshot] chose that [userId] gets back when their rejection is
   * undone or reversed, read in this transaction: those that still exist, do not list them already
   * and start after [REJOIN_MARGIN] from [now]. A shift with no readable start is left out.
   */
  private fun Transaction.shiftsToRejoin(
      eventId: String,
      snapshot: DocumentSnapshot,
      userId: String,
  ): List<DocumentReference> {
    val earliest = now().plus(REJOIN_MARGIN)
    return snapshot
        .shiftIds()
        .map { get(shift(eventId, it)) }
        .filter { shift ->
          val startAt = (shift.get(ShiftSchema.START_AT) as? Timestamp)?.toInstant()
          val volunteers = (shift.get(ShiftSchema.VOLUNTEER_IDS) as? List<*>).orEmpty()
          startAt != null && startAt.isAfter(earliest) && userId !in volunteers
        }
        .map { it.reference }
  }

  private fun Transaction.join(shift: DocumentReference, userId: String) {
    update(shift, ShiftSchema.VOLUNTEER_IDS, FieldValue.arrayUnion(userId))
  }

  private fun Transaction.leave(shift: DocumentReference, userId: String) {
    update(shift, ShiftSchema.VOLUNTEER_IDS, FieldValue.arrayRemove(userId))
  }

  /**
   * The shift ids a request lists, at most [MAX_SHIFTS] as the rules allow. Only epoch milliseconds
   * are kept, as `shiftIdOf` makes them: the rules only check that `shiftIds` is a list, and an id
   * such as "" or "a/b" would make no document path.
   */
  private fun DocumentSnapshot.shiftIds(): List<String> =
      (get(MembershipRequestSchema.SHIFT_IDS) as? List<*>)
          .orEmpty()
          .filterIsInstance<String>()
          .filter { it.toLongOrNull() != null }
          .take(MAX_SHIFTS)

  private fun shift(eventId: String, shiftId: String): DocumentReference =
      db.collection(EventSchema.COLLECTION)
          .document(eventId)
          .collection(ShiftSchema.COLLECTION)
          .document(shiftId)

  /** The public slot of the shift [shiftId] (#474), which any signed-in user may read. */
  private fun publicSlot(eventId: String, shiftId: String): DocumentReference =
      db.collection(EventSchema.COLLECTION)
          .document(eventId)
          .collection(PublicShiftSchema.COLLECTION)
          .document(shiftId)

  override suspend fun getMembershipRequest(eventId: String, userId: String): MembershipRequest? =
      translatingErrors {
        requests(eventId).document(userId).get().await().takeIf { it.exists() }?.toRequestOrThrow()
      }

  override suspend fun getMembershipRequestsByEId(eventId: String): List<MembershipRequest> =
      translatingErrors {
        requests(eventId).get().await().documents.toReadableRequests()
      }

  // A malformed request is skipped, as by the reads, so the listener never ends on one.
  override fun observeMembershipRequestsByEId(eventId: String): Flow<List<MembershipRequest>> =
      requests(eventId).listen(
          ::toRepositoryException,
          MembershipRequestRepositoryException::Unknown,
      ) {
        it.documents.toReadableRequests()
      }

  /**
   * A request that is malformed or under no event is skipped, so the listener never ends on one.
   * Listens with the metadata changes, so the backend confirming requests first read from the cache
   * is delivered even when they did not change: otherwise [Synced.fromCache] would stay true.
   */
  override fun observeMembershipRequestsByUId(
      userId: String
  ): Flow<Synced<Map<String, MembershipRequest>>> =
      requestsOf(userId).listen(
          ::toRepositoryException,
          MembershipRequestRepositoryException::Unknown,
          includeMetadataChanges = true,
      ) { snapshot ->
        val requests =
            snapshot.documents
                .mapNotNull { document ->
                  val eventId = document.reference.parent.parent?.id ?: return@mapNotNull null
                  document.toRequestOrNull()?.let { eventId to it }
                }
                .toMap()
        Synced(requests, snapshot.metadata.isFromCache)
      }

  override suspend fun getMembershipRequestsByUId(userId: String): Map<String, MembershipRequest> =
      translatingErrors {
        requestsOf(userId).get().await().documents.associate { document ->
          val eventId =
              document.reference.parent.parent?.id
                  ?: throw MembershipRequestRepositoryException.Unknown(
                      IllegalStateException(
                          "Membership request '${document.id}' has no parent event"
                      )
                  )
          eventId to document.toRequestOrThrow()
        }
      }

  private fun requests(eventId: String): CollectionReference =
      db.collection(EventSchema.COLLECTION)
          .document(eventId)
          .collection(MembershipRequestSchema.COLLECTION)

  /** The requests of [userId], across events. */
  private fun requestsOf(userId: String): Query =
      db.collectionGroup(MembershipRequestSchema.COLLECTION)
          .whereEqualTo(MembershipRequestSchema.USER_ID, userId)

  private fun participants(eventId: String): DocumentReference =
      db.collection(EventParticipantsSchema.COLLECTION).document(eventId)

  private fun team(eventId: String, teamId: String): DocumentReference =
      db.collection(EventSchema.COLLECTION)
          .document(eventId)
          .collection(TeamSchema.COLLECTION)
          .document(teamId)

  /**
   * Takes [userId] out of [team], read as [snapshot] earlier in this transaction: out of its
   * members, out of its management when they lead it, or they would keep managing a team of an
   * event they no longer take part in, with the index of the event's managers, and out of the
   * positions shared in it, as a member or as its manager. Nothing is written to the team itself
   * when they are in neither: the rules refuse a withdrawal that changes nothing on the team, which
   * would fail the whole transaction.
   *
   * The position goes in the same commit as the membership, so the manager never keeps reading the
   * position of someone who has left (#305). It is deleted whether one is stored or not: a delete
   * needs no read, which a transaction would otherwise have to do before every write, and deleting
   * a document that is not there is a no-op in Firestore. That also takes out a position left
   * behind by a `memberIds` written directly, outside this repository.
   */
  private fun Transaction.leaveTeam(
      team: DocumentReference,
      snapshot: DocumentSnapshot,
      userId: String,
      mirrorIndex: Boolean = true,
  ) {
    if (snapshot.hasMember(userId)) {
      update(team, TeamSchema.MEMBER_IDS, FieldValue.arrayRemove(userId))
    }
    if (snapshot.getString(TeamSchema.MANAGER_ID) == userId) {
      update(team, TeamSchema.MANAGER_ID, null)
      // An account deletion deletes the whole entry instead, in the same commit: mirroring it
      // first would write a document that commit removes, and one write per team would break the
      // one change at a time the index allows.
      if (mirrorIndex) indexManagerChange(team, previous = userId, next = null)
    }
    delete(team.collection(LiveLocationSchema.COLLECTION).document(userId))
  }

  /**
   * Puts [userId] among the members of [team], read as [snapshot] earlier in this transaction, and
   * tells its manager unless they are in it already: they then join nothing.
   */
  private fun Transaction.joinTeam(
      team: DocumentReference,
      snapshot: DocumentSnapshot,
      userId: String,
      change: TeamChange,
  ) {
    if (!snapshot.hasMember(userId)) {
      change.tell(this, snapshot, NotificationData.Value.JOINED)
    }
    update(team, TeamSchema.MEMBER_IDS, FieldValue.arrayUnion(userId))
  }

  /**
   * Puts [userId] back among the members of [team], read as [snapshot] earlier in this transaction,
   * when their request names it but they are missing from its `memberIds`, and tells its manager of
   * the membership it really puts back. Nothing is written when they are in it already, or when
   * they manage it, since a manager is never one of its members.
   */
  private fun Transaction.rejoin(
      team: DocumentReference,
      snapshot: DocumentSnapshot,
      userId: String,
      change: TeamChange,
  ) {
    if (snapshot.hasMember(userId) || snapshot.getString(TeamSchema.MANAGER_ID) == userId) return
    joinTeam(team, snapshot, userId, change)
  }

  /**
   * The APPLICATION_DECIDED of [decision] for [userId], from [senderId], to write with the
   * decision. None when the organizer decides on their own request.
   */
  private fun decisionNotifications(
      eventId: String,
      eventTitle: String,
      userId: String,
      senderId: String,
      decision: String,
  ): List<Pair<DocumentReference, Map<String, Any>>> =
      InboxDocs.documents(
          db,
          listOf(userId),
          NotificationKind.APPLICATION_DECIDED,
          eventId,
          eventTitle,
          senderId,
          mapOf(NotificationData.Key.DECISION to decision),
      )

  /**
   * The NEW_APPLICATION of [applicantId] for the organizer of the event in [event], to write with
   * the request. None when the organizer applies to their own event, nor for an event with no
   * organizer or no title. The applicant's name is only a fallback: the organizer's phone shows the
   * name of their public profile.
   */
  private fun applicationNotifications(
      eventId: String,
      event: DocumentSnapshot,
      applicantId: String,
  ): List<Pair<DocumentReference, Map<String, Any>>> {
    val organizerId = event.getString(EventSchema.ORGANIZER_ID) ?: return emptyList()
    val eventTitle = event.eventTitle() ?: return emptyList()
    val userName = auth.currentUser?.displayName?.takeIf { it.isNotBlank() }
    return InboxDocs.documents(
        db,
        listOf(organizerId),
        NotificationKind.NEW_APPLICATION,
        eventId,
        eventTitle,
        applicantId,
        userName?.let { mapOf(NotificationData.Key.USER_NAME to it) }.orEmpty(),
    )
  }

  /** The signed-in user, who acts and so sends the notifications, read before any request. */
  private fun signedInUserId(): String =
      auth.currentUser?.uid ?: throw MembershipRequestRepositoryException.PermissionDenied()

  private fun event(eventId: String): DocumentReference =
      db.collection(EventSchema.COLLECTION).document(eventId)

  /**
   * The title of the event in this snapshot, which the notification shows, or null when it has
   * none. The app always writes one, but the rules do not require it: such an event is decided
   * without telling the volunteer, rather than not at all.
   */
  private fun DocumentSnapshot.eventTitle(): String? = get(EventSchema.TITLE) as? String

  /**
   * Why the request in [snapshot] cannot be rejected, or null when it can. A request no screen
   * could show can still be rejected (#1186), as long as its team, or that it has none, can be
   * read. One [seen] on a screen could be read whole, so it is refused if it changed since (#200).
   */
  private fun rejectionRefusal(
      snapshot: DocumentSnapshot,
      eventId: String,
      userId: String,
      seen: MembershipRequestStatus?,
  ): MembershipRequestRepositoryException? =
      when {
        !snapshot.hasReadableTeam() -> undecidable(snapshot, eventId, userId)
        seen == null -> null
        else ->
            snapshot.refusalUnless(
                allowedFor(seen, MembershipRequestStatus.REJECTED),
                eventId,
                userId,
            )
      }

  /**
   * Why the request in [snapshot] cannot be decided: it does not exist, or it does not match the
   * schema. Both are reported as [MembershipRequestRepositoryException.Unknown].
   */
  private fun undecidable(
      snapshot: DocumentSnapshot,
      eventId: String,
      userId: String,
  ): MembershipRequestRepositoryException =
      MembershipRequestRepositoryException.Unknown(
          if (!snapshot.exists()) {
            NoSuchElementException("No request from '$userId' for event '$eventId'")
          } else {
            runCatching { snapshot.toMembershipRequest() }.exceptionOrNull()
                ?: IllegalStateException("Membership request '${snapshot.id}' cannot be decided")
          }
      )

  companion object {
    /**
     * The most shifts a request chooses, as the rules allow: a product bound, more than 40 days of
     * 2 h slots, that keeps the commits leaving them all within Firestore's limits per request, the
     * notification of the departure among their writes.
     */
    private const val MAX_SHIFTS = 490

    /**
     * How long before its start a shift is no longer given back with an undone rejection: the rules
     * refuse to join a shift once it has started by the server's clock, which a device may be
     * behind.
     */
    private val REJOIN_MARGIN = Duration.ofMinutes(5)

    /**
     * The statuses a request may have for [target] to be written on it: [seen], the one the
     * organizer decided on, or [target] itself, reached already by a call whose answer was lost.
     * Any status without [seen].
     */
    private fun allowedFor(
        seen: MembershipRequestStatus?,
        target: MembershipRequestStatus,
    ): Set<MembershipRequestStatus> =
        if (seen == null) MembershipRequestStatus.entries.toSet() else setOf(seen, target)

    /**
     * Why the request in this snapshot, from [userId] for [eventId], is refused when it should be
     * one of [allowed]: it does not exist or does not match the schema, reported as
     * [MembershipRequestRepositoryException.Unknown], or it is another status, reported as
     * [MembershipRequestRepositoryException.Conflict]. Null when it is one of [allowed], so the
     * whole document is mapped before any decision, and a request no screen could show is refused.
     */
    private fun DocumentSnapshot.refusalUnless(
        allowed: Set<MembershipRequestStatus>,
        eventId: String,
        userId: String,
    ): MembershipRequestRepositoryException? {
      if (!exists()) {
        return MembershipRequestRepositoryException.Unknown(
            NoSuchElementException("No request from '$userId' for event '$eventId'")
        )
      }
      val current =
          toRequestOrNull()?.status
              ?: return MembershipRequestRepositoryException.Unknown(
                  IllegalStateException("Membership request '$id' cannot be read")
              )
      return if (current in allowed) null
      else MembershipRequestRepositoryException.Conflict(current)
    }

    /**
     * Translates a Firestore error into the [MembershipRequestRepositoryException] callers handle.
     */
    internal fun toRepositoryException(
        e: FirebaseFirestoreException
    ): MembershipRequestRepositoryException =
        when (e.code) {
          Code.PERMISSION_DENIED,
          Code.UNAUTHENTICATED -> MembershipRequestRepositoryException.PermissionDenied(e)
          Code.UNAVAILABLE,
          Code.DEADLINE_EXCEEDED -> MembershipRequestRepositoryException.Unavailable(e)
          else -> MembershipRequestRepositoryException.Unknown(e)
        }

    /**
     * Whether this mission exists, still lists [userId] among its assignees, belongs to [teamId]
     * and is still open at [now]: neither closed by hand nor over. A move leaves the volunteer on
     * the others, whose attendance is built from their assignees, so the missions they already
     * worked keep showing their check-in. A mission without an end is kept open, as the mapper
     * would reject it anyway.
     *
     * Read again inside the transaction, the assignees also tell whether this move is really what
     * takes the volunteer off the mission: one unassigned meanwhile is left alone, and named by no
     * notification.
     */
    private fun DocumentSnapshot.isOpenMissionOf(
        userId: String,
        teamId: String?,
        now: Instant,
    ): Boolean {
      if (!exists() || getString(MissionSchema.TEAM_ID) != teamId) return false
      if (userId !in (get(MissionSchema.ASSIGNEE_IDS) as? List<*>).orEmpty()) return false
      val endAt = getTimestamp(MissionSchema.END_AT)?.toInstant() ?: return true
      return !isCompleted(getBoolean(MissionSchema.COMPLETED) == true, endAt, now)
    }

    /**
     * This mission as one line of a notification, or null when its times are missing or of another
     * type: a malformed mission still leaves the volunteer, rather than failing their move over the
     * wording of a notification. Read with a safe cast for the same reason, as the mappers do,
     * since the typed getters raise a bare Firebase failure on a field of another type.
     */
    private fun DocumentSnapshot.toMissionLine(): MissionLine? {
      val startAt = (get(MissionSchema.START_AT) as? Timestamp)?.toInstant() ?: return null
      val endAt = (get(MissionSchema.END_AT) as? Timestamp)?.toInstant() ?: return null
      val title = get(MissionSchema.TITLE) as? String
      return if (endAt.isBefore(startAt)) null else MissionLine(id, title.orEmpty(), startAt, endAt)
    }

    private inline fun <T> translatingErrors(block: () -> T): T =
        try {
          block()
        } catch (e: FirebaseFirestoreException) {
          throw toRepositoryException(e)
        }

    /**
     * Maps a stored document, reporting one that does not match the schema as
     * [MembershipRequestRepositoryException.Unknown]. The mapper signals it with an
     * [IllegalStateException], which is only caught around this pure call: catching it around an
     * `await()` would also swallow coroutine cancellation, a subclass of it.
     */
    private fun DocumentSnapshot.toRequestOrThrow(): MembershipRequest =
        try {
          toMembershipRequest()
        } catch (e: IllegalStateException) {
          throw MembershipRequestRepositoryException.Unknown(e)
        }

    /**
     * Maps the stored requests, leaving out one that does not match the schema, so one malformed
     * document does not hide the others from the organizer.
     */
    private fun List<DocumentSnapshot>.toReadableRequests(): List<MembershipRequest> = mapNotNull {
      it.toRequestOrNull()
    }

    /** Maps a stored document, or null when it does not match the schema. */
    private fun DocumentSnapshot.toRequestOrNull(): MembershipRequest? = runCatching {
      toMembershipRequest()
    }
        .getOrElse { e -> if (e is IllegalStateException) null else throw e }
  }
}
