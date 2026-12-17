// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Source
import com.swent.shifter.model.chat.ChatMessageSchema
import com.swent.shifter.model.checkin.CheckInSchema
import com.swent.shifter.model.firestore.MAX_BATCH_WRITES
import com.swent.shifter.model.firestore.deleteAllOnServer
import com.swent.shifter.model.location.LiveLocationSchema
import com.swent.shifter.model.location.LiveLocationTarget
import com.swent.shifter.model.membership.EventParticipantsSchema
import com.swent.shifter.model.membership.MembershipRequestSchema
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.mission.MissionSchema
import com.swent.shifter.model.report.ReportSchema
import com.swent.shifter.model.shift.PublicShiftSchema
import com.swent.shifter.model.shift.ShiftSchema
import com.swent.shifter.model.team.ManagerIndexSchema
import com.swent.shifter.model.team.PublicTeamSchema
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.team.TeamSchema
import com.swent.shifter.model.team.publicCardOf
import com.swent.shifter.model.team.toFirestoreMap as toTeamFields
import com.swent.shifter.model.user.USERS_COLLECTION
import java.time.Instant
import kotlin.random.Random
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

/**
 * [EventRepository] backed by Cloud Firestore, storing events under `/events/{eventId}` and their
 * join codes under `/joinCodes/{code}`.
 *
 * All Firebase types stay inside this class and the [toEvent] / [toFirestoreMap] mappers: callers
 * only ever see domain models. [firestore] is injected so tests can point it at the emulator.
 * Firestore errors are rethrown as [EventRepositoryException].
 *
 * @param teams deletes each team of an event being deleted, as the organizer's screen does, so a
 *   team goes the same way whichever deletion removes it.
 * @param random source of randomness for join codes; inject a seeded [Random] to make collisions
 *   reproducible in tests.
 */
class FirestoreEventRepository(
    private val firestore: FirebaseFirestore,
    private val teams: TeamRepository,
    private val random: Random = Random.Default,
) : EventRepository {

  private val events
    get() = firestore.collection(EventSchema.COLLECTION)

  private val joinCodes
    get() = firestore.collection(JoinCodeSchema.COLLECTION)

  /**
   * Lets one deletion run at a time, so a double tap does not race the deletion it repeats. It is
   * shared by every event: a deletion waiting for the connection makes the next one wait too, which
   * is fine for an action this rare.
   */
  private val deletions = Mutex()

  /** The id Firestore generates on the device for a new document of `/events`. */
  override fun newEventId(): String = events.document().id

  /**
   * Writes [event] under a freshly generated join code, and under [Event.id] when it is set or a
   * freshly generated document id otherwise, with its [teams] and their public cards.
   *
   * The code is reserved in `/joinCodes/{code}` in the same transaction as the event and its teams,
   * so two events never share a code: a code already taken is detected inside the transaction and
   * another one is drawn. With a 31-character alphabet and 6 characters, a few attempts are enough.
   * An event already stored under [Event.id], as when a create is retried, keeps its code.
   *
   * A transaction needs the server: offline, this fails with [EventRepositoryException.Unavailable]
   * instead of being queued until the connection is back. That is why an event is never created
   * offline: only the server can tell that its join code is free (#415).
   *
   * [Event.createdAt] is persisted as the caller supplied it: the repository does not invent time,
   * which keeps writes deterministic and testable.
   */
  override suspend fun createEvent(event: Event, teams: List<Team>): Event {
    EventRepository.requireNewTeams(teams)
    return translatingErrors { createWithCode(event, teams) }
  }

  /** The body of [createEvent], drawing join codes until one is free. */
  private suspend fun createWithCode(event: Event, teams: List<Team>): Event {
    val document = if (event.id.isEmpty()) events.document() else events.document(event.id)
    repeat(JOIN_CODE_ATTEMPTS) {
      val persisted = reserve(event.copy(id = document.id, joinCode = randomJoinCode()), teams)
      if (persisted != null) return persisted
    }
    throw IllegalStateException(
        "Could not find an unused join code after $JOIN_CODE_ATTEMPTS attempts"
    )
  }

  override suspend fun getEvent(eventId: String): Event? = translatingErrors {
    events.document(eventId).get().await().takeIf { it.exists() }?.toEvent()
  }

  override suspend fun getEventByJoinCode(joinCode: String): Event? = translatingErrors {
    // Never drawn by the generator, so no event uses it; some, such as "..", are not even a valid
    // document id.
    if (!JoinCode.isValid(joinCode)) return@translatingErrors null
    val eventId =
        joinCodes.document(joinCode).get().await().getString(JoinCodeSchema.EVENT_ID)
            ?: return@translatingErrors null
    getEvent(eventId)
  }

  override suspend fun getEventsByOrganizer(organizerId: String): List<Event> = translatingErrors {
    organizedBy(organizerId, Source.DEFAULT)
  }

  override suspend fun getEventsByOrganizerFromServer(organizerId: String): List<Event> =
      translatingErrors {
        // Settled first, as the deletion's other server reads are: an event deletion this device
        // has queued hides the event from the answer, and the backend puts it back if it refuses.
        firestore.waitForPendingWrites().await()
        organizedBy(organizerId, Source.SERVER)
      }

  private suspend fun organizedBy(organizerId: String, source: Source): List<Event> {
    val found = events.whereEqualTo(EventSchema.ORGANIZER_ID, organizerId).get(source).await()
    return found.documents.map { it.toEvent() }
  }

  /**
   * Several commits, ordered so that an interrupted deletion is completed by calling it again, as
   * the rules allow it (#799, "Deleting an event" in `docs/firestore-schema.md`):
   * 1. The event is marked [EventSchema.DELETING], which closes every write under it but those of
   *    its deletion, so nothing arrives once a collection was read. Every collection is read after
   *    the server acknowledged the mark, and from the server: the cache could miss documents.
   * 2. The notice of each accepted volunteer and pending applicant, unless the event is over
   *    (#802): the requests that find them go with the teams and the requests below, so this comes
   *    before, and a notice already left by an interrupted attempt is written again. A deletion
   *    never finished leaves its notices next to an event that is still there.
   * 3. Each team, through [TeamRepository.deleteTeam], with its public card, missions, check-ins,
   *    messages, shared positions and pending applications, then any card left without its team,
   *    then the organizer's position in the staff channel (#889), which has no team document to
   *    list it.
   * 4. The missions left, which belong to no team by then, each in one commit with its check-ins.
   * 5. The shifts: emptied first, since the rules only delete a shift nobody is in before the
   *    commit, then deleted, each with its public slot, then any slot left without its shift.
   * 6. The messages of the general and admin channels, the reports, the requests left, whatever
   *    their status, and the managers index.
   * 7. The participants and the join code, in one batch with the event itself: their rules read the
   *    event to find its organizer, so nobody could delete them once it is gone. Its cover goes in
   *    the same batch (#923): a Firestore delete leaves the subcollections, and a cover already
   *    gone, or never uploaded, deletes nothing.
   *
   * Anyone but the organizer gets [EventRepositoryException.PermissionDenied] from the mark, before
   * anything is deleted.
   *
   * The deletions of this repository run one at a time, so a second tap waits for the first and
   * then finds the event gone. One running at the same time on another device may still make this
   * one fail on a document it deleted first; the event ends up deleted all the same.
   */
  override suspend fun deleteEvent(eventId: String) {
    val event = events.document(eventId)
    deletions.withLock {
      try {
        translatingErrors { deleteWithEverythingUnder(event) }
      } catch (e: EventRepositoryException.PermissionDenied) {
        // Another device deleted the event meanwhile: the rules no longer find its organizer, so
        // they refuse what this deletion had left, which is gone already.
        val stillThere =
            try {
              translatingErrors { event.get(Source.SERVER).await().exists() }
            } catch (check: EventRepositoryException) {
              throw check.apply { addSuppressed(e) }
            }
        if (stillThere) throw e
      }
    }
  }

  /** The `deletedEvents` collection of the user [userId]. */
  private fun noticesOf(userId: String) =
      firestore
          .collection(USERS_COLLECTION)
          .document(userId)
          .collection(DeletedEventSchema.COLLECTION)

  override suspend fun getDeletedEvents(userId: String): List<DeletedEvent> = translatingErrors {
    noticesOf(userId).get().await().documents.map { it.toDeletedEvent() }
  }

  override suspend fun removeDeletedEvent(userId: String, eventId: String) {
    translatingErrors { noticesOf(userId).document(eventId).delete().await() }
  }

  override suspend fun removeAllDeletedEvents(userId: String) = translatingErrors {
    noticesOf(userId).deleteAllOnServer()
  }

  /**
   * Leaves a notice to each accepted volunteer and pending applicant of [event], whose requests the
   * deletion is about to remove, unless it is over: nobody needs to be told about an event that
   * already ended, nor about one too malformed to say what it was. The event is read again, now
   * that it is marked and no longer changes: the rules compare each notice to it, so one read
   * before the mark could be refused after an edit from another device. Each notice is keyed by the
   * event's id, so writing it again lands on the same document, and goes by a few per batch, since
   * the rules of each read its request.
   */
  private suspend fun leaveDeletedEventNotices(event: DocumentReference) {
    val notice = event.get(Source.SERVER).await().toNoticeOrNull() ?: return
    if (!notice.endAt.isAfter(Instant.now())) return
    val fields = notice.toFirestoreMap()
    val memberIds =
        event
            .collection(MembershipRequestSchema.COLLECTION)
            .whereIn(
                MembershipRequestSchema.STATUS,
                listOf(MembershipRequestStatus.ACCEPTED.name, MembershipRequestStatus.PENDING.name),
            )
            .get(Source.SERVER)
            .await()
            .documents
            .map { it.id }
    for (chunk in memberIds.chunked(NOTICES_PER_BATCH)) {
      val batch = firestore.batch()
      chunk.forEach { batch.set(noticesOf(it).document(event.id), fields) }
      batch.commit().await()
    }
  }

  private suspend fun deleteWithEverythingUnder(event: DocumentReference) {
    val found = event.get(Source.SERVER).await()
    if (!found.exists()) return
    event.update(EventSchema.DELETING, true).await()
    leaveDeletedEventNotices(event)
    // The server acknowledges this device's writes in order, so once the mark is, none sent before
    // it is still queued: the teams, missions and shifts are read without settling the queue first,
    // as deleteAllOnServer does for the collections it empties.
    deleteTeams(event)
    // Each went with its team: these are the cards of teams deleted outside the repositories.
    event.collection(PublicTeamSchema.COLLECTION).deleteAllOnServer()
    // Only the organizer shares in the staff channel, so theirs is the one position to delete. By
    // its id rather than by listing the channel, which the rules allow only within the period.
    (found.get(EventSchema.ORGANIZER_ID) as? String)?.let { organizerId ->
      event
          .collection(TeamSchema.COLLECTION)
          .document(LiveLocationTarget.STAFF_CHANNEL)
          .collection(LiveLocationSchema.COLLECTION)
          .document(organizerId)
          .delete()
          .await()
    }
    deleteMissions(event)
    deleteShifts(event)
    val channels = event.collection(ChatMessageSchema.CHANNELS)
    for (channel in listOf(ChatMessageSchema.GENERAL, ChatMessageSchema.ADMIN)) {
      channels.document(channel).collection(ChatMessageSchema.COLLECTION).deleteAllOnServer()
    }
    event.collection(ReportSchema.COLLECTION).deleteAllOnServer()
    val requests = event.collection(MembershipRequestSchema.COLLECTION)
    // The pending ones first, a few per batch; the others read no team, so they go 500 at a time.
    requests
        .whereEqualTo(MembershipRequestSchema.STATUS, MembershipRequestStatus.PENDING.name)
        .deleteAllOnServer(batchSize = PENDING_REQUESTS_PER_BATCH)
    requests.deleteAllOnServer()
    event.collection(ManagerIndexSchema.COLLECTION).deleteAllOnServer()
    // Gone meanwhile: another deletion finished it.
    val current = event.get(Source.SERVER).await()
    if (!current.exists()) return
    val batch =
        firestore
            .batch()
            .delete(firestore.collection(EventParticipantsSchema.COLLECTION).document(event.id))
    (current.get(EventSchema.JOIN_CODE) as? String)
        ?.takeIf { it.isNotEmpty() }
        ?.let { batch.delete(joinCodes.document(it)) }
    batch
        .delete(event.collection(EventCoverSchema.COLLECTION).document(EventCoverSchema.DOCUMENT))
        .delete(event)
        .commit()
        .await()
  }

  private suspend fun deleteTeams(event: DocumentReference) {
    val teamIds = event.collection(TeamSchema.COLLECTION).get(Source.SERVER).await().map { it.id }
    for (teamId in teamIds) {
      try {
        teams.deleteTeam(event.id, teamId)
      } catch (e: TeamRepositoryException) {
        throw fromTeamException(e)
      }
    }
  }

  /** Deletes the missions of the event, each in one commit with its check-ins. */
  private suspend fun deleteMissions(event: DocumentReference) {
    val missions = event.collection(MissionSchema.COLLECTION).get(Source.SERVER).await()
    for (mission in missions) {
      val checkIns =
          mission.reference.collection(CheckInSchema.COLLECTION).get(Source.SERVER).await()
      val batch = firestore.batch()
      checkIns.forEach { batch.delete(it.reference) }
      batch.delete(mission.reference).commit().await()
    }
  }

  /** Empties the shifts that volunteers are in, then deletes every shift of the event. */
  private suspend fun deleteShifts(event: DocumentReference) {
    val shifts = event.collection(ShiftSchema.COLLECTION)
    val taken =
        shifts.get(Source.SERVER).await().filter {
          (it.get(ShiftSchema.VOLUNTEER_IDS) as? List<*>).orEmpty().isNotEmpty()
        }
    for (chunk in taken.chunked(MAX_BATCH_WRITES)) {
      val batch = firestore.batch()
      chunk.forEach { batch.update(it.reference, ShiftSchema.VOLUNTEER_IDS, emptyList<String>()) }
      batch.commit().await()
    }
    // Each shift goes with its public slot, as the rules require.
    val slots = event.collection(PublicShiftSchema.COLLECTION)
    for (chunk in shifts.get(Source.SERVER).await().chunked(SHIFTS_PER_BATCH)) {
      val batch = firestore.batch()
      chunk.forEach { batch.delete(it.reference).delete(slots.document(it.id)) }
      batch.commit().await()
    }
    // Each went with its shift: these are the slots of shifts deleted outside the repositories.
    slots.deleteAllOnServer()
  }

  /**
   * Writes [event] with its [teams] and reserves its join code in one transaction, unless the code
   * is already taken.
   *
   * An event already stored under [Event.id], such as a create retried after a timeout that went
   * through, keeps the code it has: that code is reserved for it already, and the rules never let
   * an event's code change. Its teams are written again over those of the first attempt: a team
   * left out of [teams] would stay, which is why the creation keeps its teams from being deleted
   * once a save went unconfirmed.
   *
   * @return the event as written, or null when another event already uses its join code.
   */
  private suspend fun reserve(event: Event, teams: List<Team>): Event? {
    val document = events.document(event.id)
    val code = joinCodes.document(event.joinCode)
    return firestore
        .runTransaction { transaction ->
          val stored = transaction.get(document).getString(EventSchema.JOIN_CODE)
          val written =
              when {
                stored != null -> event.copy(joinCode = stored)
                transaction.get(code).exists() -> return@runTransaction null
                else ->
                    event.also { transaction.set(code, mapOf(JoinCodeSchema.EVENT_ID to it.id)) }
              }
          transaction.set(document, written.toFirestoreMap())
          teams.forEach { team ->
            val teamDocument = document.collection(TeamSchema.COLLECTION).document(team.id)
            transaction.set(teamDocument, team.toTeamFields())
            transaction.set(
                document.collection(PublicTeamSchema.COLLECTION).document(team.id),
                publicCardOf(team.name, team.description, team.icon),
            )
          }
          written
        }
        .await()
  }

  private fun randomJoinCode(): String =
      String(
          CharArray(JoinCode.LENGTH) { JoinCode.ALPHABET[random.nextInt(JoinCode.ALPHABET.length)] }
      )

  companion object {
    /** Translates a Firestore error into the [EventRepositoryException] callers handle. */
    internal fun toRepositoryException(e: FirebaseFirestoreException): EventRepositoryException =
        when (e.code) {
          Code.PERMISSION_DENIED,
          Code.UNAUTHENTICATED -> EventRepositoryException.PermissionDenied(e)
          Code.UNAVAILABLE,
          Code.DEADLINE_EXCEEDED -> EventRepositoryException.Unavailable(e)
          else -> EventRepositoryException.Unknown(e)
        }

    /** Translates the failure of a team's deletion into the error of the event's. */
    private fun fromTeamException(e: TeamRepositoryException): EventRepositoryException =
        when (e) {
          is TeamRepositoryException.PermissionDenied ->
              EventRepositoryException.PermissionDenied(e)
          is TeamRepositoryException.Unavailable -> EventRepositoryException.Unavailable(e)
          else -> EventRepositoryException.Unknown(e)
        }

    private inline fun <T> translatingErrors(block: () -> T): T =
        try {
          block()
        } catch (e: FirebaseFirestoreException) {
          throw toRepositoryException(e)
        }

    private const val JOIN_CODE_ATTEMPTS = 5

    /**
     * The organizer's delete of a pending request may read its team, a different one per request at
     * worst, if the rules evaluate the branch that lets one go with its team too. A batch may read
     * at most 20 documents: 10 teams and the event stay under it. The emulator does not enforce it,
     * so this is a precaution for the production rules.
     */
    private const val PENDING_REQUESTS_PER_BATCH = 10

    /**
     * The notices written in one batch. The rules of each read its request, and all of them the
     * event, out of the 20 documents a batch may read: 10 notices read 11. The emulator does not
     * enforce it, so this is a precaution for the production rules.
     */
    private const val NOTICES_PER_BATCH = 10

    /**
     * The shifts deleted in one batch, each with its public slot (#474). The rules of each read the
     * other after the commit (`existsAfter`), and those of the batch the event, out of the 20
     * documents a batch may read: 8 shifts read 16 and the event, leaving a margin. The emulator
     * does not enforce it, so this is a precaution for the production rules.
     */
    private const val SHIFTS_PER_BATCH = 8
  }
}
