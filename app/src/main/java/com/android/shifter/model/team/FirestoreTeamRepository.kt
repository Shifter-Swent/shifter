// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.team

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.Saved
import com.swent.shifter.model.Synced
import com.swent.shifter.model.WriteKind
import com.swent.shifter.model.chat.ChatMessageSchema
import com.swent.shifter.model.checkin.CheckInSchema
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.firestore.WRITE_CONFIRMATION_TIMEOUT
import com.swent.shifter.model.firestore.confirmedOrReported
import com.swent.shifter.model.firestore.listen
import com.swent.shifter.model.location.LiveLocationSchema
import com.swent.shifter.model.membership.MembershipRequestSchema
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.mission.MissionSchema
import com.swent.shifter.model.network.Connectivity
import com.swent.shifter.model.notification.NotificationData
import com.swent.shifter.model.shift.ShiftSchema
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.tasks.await

/**
 * [TeamRepository] backed by Cloud Firestore, storing each team in the subcollection of its event:
 * `/events/{eventId}/teams/{teamId}`.
 *
 * All Firebase types stay inside this class and the [toTeam] / [toFirestoreMap] mappers: callers
 * only ever see domain models. [firestore] is injected so tests can point it at the emulator.
 * Firestore errors are rethrown as [TeamRepositoryException].
 *
 * Members are added and removed with `arrayUnion` / `arrayRemove` rather than by rewriting the
 * list, so two organizers editing the same team at once cannot overwrite each other's change. The
 * one exception is [setManager], which rewrites the list, since the previous manager goes back to
 * it: it does so in a transaction, which Firestore retries when the team changes meanwhile.
 *
 * A volunteer joining or leaving a team through [addMember] or [removeMember] tells its manager in
 * the same commit, sent by the signed-in user that [auth] gives, the organizer who makes the
 * change. [setManager] changes the members too, but to name a manager, not to move a volunteer.
 *
 * [writeTimeout] bounds [createTeam] and [updateTeam], and is injected so tests need not wait for
 * it. [refusedWrites] hears of those two when the backend refuses them after that wait (#1058): the
 * app's own instance, shared with the screen that tells the user.
 *
 * [connectivity] says when the phone is known to be offline, so a write is reported kept on the
 * phone at once instead of after the wait (#992).
 */
class FirestoreTeamRepository(
    private val firestore: FirebaseFirestore,
    private val auth: FirebaseAuth,
    private val writeTimeout: Duration = WRITE_CONFIRMATION_TIMEOUT,
    private val refusedWrites: RefusedWrites = RefusedWrites(),
    private val connectivity: Connectivity = Connectivity.UNKNOWN,
) : TeamRepository {

  /**
   * The events whose cards [ensurePublicCards] already wrote, so it reads them only once per event
   * while this repository lives, the app's session.
   */
  private val cardsEnsured = ConcurrentHashMap.newKeySet<String>()

  private fun eventDocument(eventId: String) =
      firestore.collection(EventSchema.COLLECTION).document(eventId)

  private fun teamsOf(eventId: String) = eventDocument(eventId).collection(TeamSchema.COLLECTION)

  private fun teamDocument(eventId: String, teamId: String) = teamsOf(eventId).document(teamId)

  private fun publicCardsOf(eventId: String) =
      eventDocument(eventId).collection(PublicTeamSchema.COLLECTION)

  /** The public card of the team [teamId], under the same id. */
  private fun publicCardOf(eventId: String, teamId: String) =
      publicCardsOf(eventId).document(teamId)

  /**
   * Writes [team] in the subcollection of its event, under [Team.id] when it is not blank, or else
   * under a freshly generated document id, and indexes its manager, if it has one, and writes its
   * public card in the same commit.
   *
   * The id is the caller's so that a retry, e.g. after a write kept on the phone offline, rewrites
   * the same team instead of creating a second one (#181). Do not use it to edit a team: it
   * replaces the whole document, members and manager included, and would index the manager again
   * without taking the previous one out. [updateTeam] and [setManager] do that.
   *
   * The commit waits at most [writeTimeout], [WRITE_CONFIRMATION_TIMEOUT] by default: offline, the
   * team is then [Saved.pending], kept on the phone until the connection is back.
   *
   * [Team.createdAt] is persisted as the caller supplied it: the repository does not invent time,
   * which keeps writes deterministic and testable.
   */
  override suspend fun createTeam(team: Team): Saved<Team> {
    // Firestore would also reject an empty id, but with a message that does not say which one.
    require(team.eventId.isNotEmpty()) { "A team must belong to an event" }
    require(team.managerId == null || team.managerId !in team.memberIds) {
      "The manager of a team cannot also be one of its members"
    }
    return translatingErrors {
      val teams = teamsOf(team.eventId)
      val document = if (team.id.isBlank()) teams.document() else teams.document(team.id)
      val persisted = team.copy(id = document.id)
      val batch =
          firestore
              .batch()
              .set(document, persisted.toFirestoreMap())
              .set(
                  publicCardOf(team.eventId, document.id),
                  publicCardOf(persisted.name, persisted.description, persisted.icon),
              )
      persisted.managerId?.let { batch.indexManager(document, it) }
      val refusal = RefusedWrite(WriteKind.TEAM_CREATED, persisted.name)
      Saved(
          persisted,
          pending =
              !batch
                  .commit()
                  .confirmedOrReported(refusal, refusedWrites, writeTimeout, connectivity),
      )
    }
  }

  override suspend fun getTeam(eventId: String, teamId: String): Team? = translatingErrors {
    teamDocument(eventId, teamId).get().await().takeIf { it.exists() }?.toTeam()
  }

  override suspend fun getTeamsByEvent(eventId: String): List<Team> = teamsOf(eventId).fetch()

  override suspend fun getTeamChoices(eventId: String): List<TeamChoice> = translatingErrors {
    publicCardsOf(eventId).get().await().documents.map { it.toTeamChoice() }
  }

  /**
   * Listens with the metadata changes, so the backend confirming teams first read from the cache is
   * delivered even when they did not change: otherwise [Synced.fromCache] would stay true. The same
   * goes for a write this phone has not had confirmed yet, which [Team.pending] says.
   */
  override fun observeTeamsByEvent(eventId: String): Flow<Synced<List<Team>>> =
      teamsOf(eventId)
          .listen(
              ::toRepositoryException,
              TeamRepositoryException::Unknown,
              includeMetadataChanges = true,
          ) {
            Synced(
                it.documents.map { team ->
                  team.toTeam().copy(pending = team.metadata.hasPendingWrites())
                },
                it.metadata.isFromCache,
            )
          }
          // The other metadata changes give the same teams.
          .distinctUntilChanged()

  override suspend fun getTeamsOfMember(eventId: String, userId: String): List<Team> =
      teamsOf(eventId).whereArrayContains(TeamSchema.MEMBER_IDS, userId).fetch()

  override suspend fun getTeamsManagedBy(eventId: String, userId: String): List<Team> =
      teamsOf(eventId).whereEqualTo(TeamSchema.MANAGER_ID, userId).fetch()

  /**
   * A transaction, because the members written depend on the current manager and members: the
   * previous manager goes back to the members while the new one leaves them, which a single
   * `arrayUnion` or `arrayRemove` cannot do. Like every transaction, it needs a connection.
   *
   * The index of the event's managers ([ManagerIndexSchema]) changes in the same commit, so the
   * previous manager loses what managing gives access to as soon as the new one gets it.
   */
  override suspend fun setManager(eventId: String, teamId: String, managerId: String?) {
    val document = teamDocument(eventId, teamId)
    translatingErrors {
      firestore
          .runTransaction { transaction ->
            val snapshot = transaction.get(document)
            if (!snapshot.exists()) {
              throw FirebaseFirestoreException(
                  "Team '$teamId' of event '$eventId' does not exist",
                  Code.NOT_FOUND,
              )
            }
            val team = snapshot.toTeam()
            require(
                managerId == null || managerId == team.managerId || managerId in team.memberIds
            ) {
              "Only a member of the team can be appointed its manager"
            }
            transaction.update(
                document,
                mapOf(
                    TeamSchema.MANAGER_ID to managerId,
                    TeamSchema.MEMBER_IDS to team.membersAfterAppointing(managerId),
                ),
            )
            transaction.indexManagerChange(document, team.managerId, managerId)
            // No position to delete (#888): a manager shares theirs under the same uid as a member,
            // so the member appointed keeps the one they shared, now read as the manager's, and the
            // previous manager goes back to the members with theirs.
            null
          }
          .await()
    }
  }

  /**
   * An update of the fields given, and only them, which Firestore refuses with `NOT_FOUND` when the
   * team is gone, in one batch with the team's public card, which the rules require with them.
   *
   * Once [ensurePublicCards] wrote the event's cards, every team has one, so only the same fields
   * are merged into it: it still equals the team after the commit, even when another organizer
   * changed one of the others meanwhile. Before, e.g. when Team setup opened offline, as that read
   * needs the server, a team created before the cards may have none, which the rules refuse a
   * partial one: the card then gets the three fields of [updated], when given, in full.
   *
   * The commit waits at most [writeTimeout]: offline, the change is then [Saved.pending], kept on
   * the phone until the connection is back.
   */
  /**
   * The full card of [updated] for an edit of [eventId] whose cards may still be missing, or null
   * once [ensurePublicCards] wrote them, when the edit merges only the fields it changes.
   */
  private fun cardOf(eventId: String, updated: Team?): Map<String, Any>? =
      updated
          ?.takeIf { eventId !in cardsEnsured }
          ?.let { publicCardOf(it.name, it.description, it.icon) }

  override suspend fun updateTeam(
      eventId: String,
      teamId: String,
      name: String?,
      description: String?,
      icon: String?,
      updated: Team?,
  ): Saved<Unit> {
    val changes =
        listOfNotNull(
                name?.let { TeamSchema.NAME to it },
                description?.let { TeamSchema.DESCRIPTION to it },
                icon?.let { TeamSchema.ICON to it },
            )
            .toMap()
    if (changes.isEmpty()) return Saved(Unit)
    return translatingErrors {
      val commit =
          firestore
              .batch()
              .update(teamDocument(eventId, teamId), changes)
              .set(
                  publicCardOf(eventId, teamId),
                  cardOf(eventId, updated) ?: changes,
                  SetOptions.merge(),
              )
              .commit()
      // The name the user knows the team by: the new one, or the one it keeps.
      val refusal = RefusedWrite(WriteKind.TEAM_UPDATED, name ?: updated?.name)
      Saved(
          Unit,
          pending = !commit.confirmedOrReported(refusal, refusedWrites, writeTimeout, connectivity),
      )
    }
  }

  /**
   * A transaction, because whether [userId] may join depends on the current manager: checking it
   * before a plain write would let a concurrent [setManager] slip in between. Like every
   * transaction, it needs a connection.
   */
  override suspend fun addMember(eventId: String, teamId: String, userId: String) {
    val senderId = signedInUserId()
    val document = teamDocument(eventId, teamId)
    translatingErrors {
      val change = teamChangeOf(firestore, eventId, senderId, userId)
      firestore
          .runTransaction { transaction ->
            val team = transaction.get(document)
            if (!team.exists()) {
              throw FirebaseFirestoreException(
                  "Team '$teamId' of event '$eventId' does not exist",
                  Code.NOT_FOUND,
              )
            }
            require(team.get(TeamSchema.MANAGER_ID) != userId) {
              "The manager of a team cannot also be one of its members"
            }
            // Someone already a member joins nothing, so nothing is told.
            if (!team.hasMember(userId)) {
              change.tell(transaction, team, NotificationData.Value.JOINED)
            }
            transaction.update(document, TeamSchema.MEMBER_IDS, FieldValue.arrayUnion(userId))
            null
          }
          .await()
    }
  }

  /**
   * A removal from a team that is gone fails with `NOT_FOUND`, reported as
   * [TeamRepositoryException.NotFound], and deletes nothing. The transaction reads the team, and
   * Firestore refuses to update a document read as missing with another error of its own, so the
   * removal reports it itself, as [addMember] and [setManager] do.
   *
   * One commit, so the position the volunteer shared with this team's manager goes out together
   * with their membership instead of in a second write that a killed app would never make. A
   * transaction, because whether the volunteer really leaves, and so whether their manager is told,
   * depends on the members the write lands on: unlike the batch it replaces, it needs a connection,
   * so an offline removal now fails instead of landing on reconnection.
   */
  override suspend fun removeMember(eventId: String, teamId: String, userId: String) {
    val senderId = signedInUserId()
    translatingErrors {
      val document = teamDocument(eventId, teamId)
      val change = teamChangeOf(firestore, eventId, senderId, userId)
      firestore
          .runTransaction { transaction ->
            val team = transaction.get(document)
            if (!team.exists()) {
              throw FirebaseFirestoreException(
                  "Team '$teamId' of event '$eventId' does not exist",
                  Code.NOT_FOUND,
              )
            }
            // Someone who is not a member leaves nothing, so nothing is told.
            if (team.hasMember(userId)) {
              change.tell(transaction, team, NotificationData.Value.LEFT)
            }
            transaction.update(document, TeamSchema.MEMBER_IDS, FieldValue.arrayRemove(userId))
            transaction.delete(liveLocationOf(document, userId))
            null
          }
          .await()
    }
  }

  /**
   * Several commits, since a batch holds at most [MAX_BATCH_WRITES] writes, ordered so that an
   * interrupted deletion is completed by calling it again:
   * 1. The team is marked [TeamSchema.DELETING], which the rules require to delete its messages,
   *    and which stops new messages, missions and applications, so none arrives after they were
   *    read.
   * 2. Its missions, each in one commit with its check-ins, which the rules only let go with it.
   * 3. Its chat messages.
   * 4. The shifts its pending applicants are in, freed of them: once the team is marked, the app no
   *    longer lets them join one, and the rules let the organizer take anyone out of a shift. The
   *    rules do not stop a request already listing a shift from joining it again meanwhile, nor the
   *    organizer accepting an applicant, who then loses their shifts and makes the final batch fail
   *    until the deletion is run again: both need someone to act in a few round trips.
   * 5. The team itself last, in one batch with its public card, its manager's index entry, the
   *    positions its members and its manager shared with it and the pending applications to it, all
   *    taken from the team as it is then: the rules read the team to let the organizer list its
   *    messages and to delete those applications, so nothing under it could be found once it is
   *    gone.
   *
   * Everything is read from the server: offline, the cache could miss documents, which would be
   * left behind once the team is gone.
   *
   * Check-ins recorded after a mission's were read are left behind: the window lasts a few round
   * trips and needs someone to act in it, unlike a member's app, which republishes its position on
   * its own. The final batch holds one write per member and per pending application, plus four, so
   * a team with more than 496 of them together cannot be deleted. The same for a position of a
   * former member, who left the team outside these repositories without deleting it: positions are
   * deleted by the uids of the members and the manager, since the rules only let the organizer list
   * them during the event.
   */
  override suspend fun deleteTeam(eventId: String, teamId: String) {
    val document = teamDocument(eventId, teamId)
    translatingErrors {
      if (!document.get(Source.SERVER).await().exists()) return
      document.update(TeamSchema.DELETING, true).await()
      deleteMissionsOf(eventId, teamId)
      val messages = document.collection(ChatMessageSchema.COLLECTION).get(Source.SERVER).await()
      deleteInBatches(messages.documents.map { it.reference })
      val pendingApplications =
          eventDocument(eventId)
              .collection(MembershipRequestSchema.COLLECTION)
              .whereEqualTo(MembershipRequestSchema.TEAM_ID, teamId)
              .whereEqualTo(MembershipRequestSchema.STATUS, MembershipRequestStatus.PENDING.name)
              .get(Source.SERVER)
              .await()
      freeShifts(eventId, pendingApplications.documents)
      // Read last, as the manager or the members may have changed since the start: what goes with
      // the team is what it has when it goes. Gone meanwhile: another deletion finished it.
      val current = document.get(Source.SERVER).await()
      if (!current.exists()) return
      val batch = firestore.batch().delete(document).delete(publicCardOf(eventId, teamId))
      // In this commit rather than before it: a member's or the manager's app republishes its
      // position every few minutes, which the rules refuse only once the team is gone (#888).
      current.teamManagerId()?.let {
        batch.unindexManager(document, it)
        batch.delete(liveLocationOf(document, it))
      }
      current.teamMemberIds().forEach { batch.delete(liveLocationOf(document, it)) }
      pendingApplications.documents.forEach { batch.delete(it.reference) }
      batch.commit().await()
    }
  }

  /**
   * Reads the teams and the cards of the event from the server, the cache possibly missing some,
   * then writes the card of each team whose card is missing or differs, [MAX_CARDS_PER_BATCH] per
   * batch. A team missing its name, description or icon, or holding one that is not a string, gets
   * none: no card could equal it.
   *
   * Once it succeeded for an event, it reads nothing more for it while this repository lives: every
   * later change of a team writes its card in the same commit.
   */
  override suspend fun ensurePublicCards(eventId: String) {
    if (eventId in cardsEnsured) return
    translatingErrors {
      val cards =
          publicCardsOf(eventId).get(Source.SERVER).await().documents.associate { it.id to it.data }
      val missing =
          teamsOf(eventId).get(Source.SERVER).await().documents.mapNotNull { team ->
            val card =
                publicCardOf(
                    name = team.get(TeamSchema.NAME) as? String ?: return@mapNotNull null,
                    description =
                        team.get(TeamSchema.DESCRIPTION) as? String ?: return@mapNotNull null,
                    icon = team.get(TeamSchema.ICON) as? String ?: return@mapNotNull null,
                )
            (team.id to card).takeIf { cards[team.id] != card }
          }
      for (chunk in missing.chunked(MAX_CARDS_PER_BATCH)) {
        val batch = firestore.batch()
        chunk.forEach { (teamId, card) -> batch.set(publicCardOf(eventId, teamId), card) }
        batch.commit().await()
      }
    }
    cardsEnsured += eventId
  }

  /**
   * Takes the volunteers of [applications] out of the shifts they are in, one write per shift, in
   * as few batches as Firestore allows. The shifts are found by their volunteers, since a request
   * may no longer list a shift its volunteer is still in, at most [MAX_ARRAY_CONTAINS_ANY]
   * volunteers per query.
   */
  private suspend fun freeShifts(eventId: String, applications: List<DocumentSnapshot>) {
    val applicants = applications.map { it.id }.toSet()
    val shifts = eventDocument(eventId).collection(ShiftSchema.COLLECTION)
    // By path, as a shift listing volunteers of two queries is found twice but written once.
    val listing: Collection<DocumentSnapshot> =
        applicants
            .chunked(MAX_ARRAY_CONTAINS_ANY)
            .flatMap {
              shifts
                  .whereArrayContainsAny(ShiftSchema.VOLUNTEER_IDS, it)
                  .get(Source.SERVER)
                  .await()
                  .documents
            }
            .associateBy { it.reference.path }
            .values
    for (chunk in listing.chunked(MAX_BATCH_WRITES)) {
      val batch = firestore.batch()
      for (shift in chunk) {
        val leaving =
            (shift[ShiftSchema.VOLUNTEER_IDS] as? List<*>).orEmpty().filter { it in applicants }
        batch.update(
            shift.reference,
            ShiftSchema.VOLUNTEER_IDS,
            FieldValue.arrayRemove(*leaving.toTypedArray()),
        )
      }
      batch.commit().await()
    }
  }

  /** Deletes the missions of the team [teamId], each in one commit with its check-ins. */
  private suspend fun deleteMissionsOf(eventId: String, teamId: String) {
    val missions =
        eventDocument(eventId)
            .collection(MissionSchema.COLLECTION)
            .whereEqualTo(MissionSchema.TEAM_ID, teamId)
            .get(Source.SERVER)
            .await()
    for (mission in missions.documents) {
      val checkIns =
          mission.reference.collection(CheckInSchema.COLLECTION).get(Source.SERVER).await()
      val batch = firestore.batch()
      checkIns.documents.forEach { batch.delete(it.reference) }
      batch.delete(mission.reference).commit().await()
    }
  }

  /** Deletes [documents] in as few batches as Firestore allows. */
  private suspend fun deleteInBatches(documents: List<DocumentReference>) {
    for (chunk in documents.chunked(MAX_BATCH_WRITES)) {
      val batch = firestore.batch()
      chunk.forEach { batch.delete(it) }
      batch.commit().await()
    }
  }

  /**
   * Where [userId] last shared their position with the manager of [team]. Only the path is taken
   * from [LiveLocationSchema], which names that collection once for the whole module: this
   * repository does not depend on the live location repository, and `docs/firestore-schema.md`
   * records the path.
   */
  private fun liveLocationOf(team: DocumentReference, userId: String) =
      team.collection(LiveLocationSchema.COLLECTION).document(userId)

  /** The signed-in user, who acts and so sends the notifications, read before any request. */
  private fun signedInUserId(): String =
      auth.currentUser?.uid ?: throw TeamRepositoryException.PermissionDenied()

  private suspend fun Query.fetch(): List<Team> = translatingErrors {
    get().await().documents.map { it.toTeam() }
  }

  companion object {
    /** The most writes Firestore accepts in one batch. */
    private const val MAX_BATCH_WRITES = 500

    /**
     * The most cards [ensurePublicCards] writes in one batch. The rules of a card read its team
     * twice (`existsAfter`, `getAfter`), and those of the batch the event, out of the 20 document
     * accesses Firestore allows a batch: 10 cards are already refused, so 5 leave a margin.
     */
    private const val MAX_CARDS_PER_BATCH = 5

    /** The most values Firestore accepts in one `whereArrayContainsAny`. */
    private const val MAX_ARRAY_CONTAINS_ANY = 30

    /** Translates a Firestore error into the [TeamRepositoryException] callers handle. */
    internal fun toRepositoryException(e: FirebaseFirestoreException): TeamRepositoryException =
        when (e.code) {
          Code.NOT_FOUND -> TeamRepositoryException.NotFound(e)
          Code.PERMISSION_DENIED,
          Code.UNAUTHENTICATED -> TeamRepositoryException.PermissionDenied(e)
          Code.UNAVAILABLE,
          Code.DEADLINE_EXCEEDED -> TeamRepositoryException.Unavailable(e)
          else -> TeamRepositoryException.Unknown(e)
        }

    /**
     * Runs [block], rethrowing its Firestore errors as [TeamRepositoryException]. Other errors,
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
