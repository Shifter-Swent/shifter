// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.chat

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Source
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.firestore.WRITE_CONFIRMATION_TIMEOUT
import com.swent.shifter.model.firestore.confirmedWithin
import com.swent.shifter.model.firestore.listen
import com.swent.shifter.model.firestore.requireString
import com.swent.shifter.model.firestore.requireStringList
import com.swent.shifter.model.membership.EventParticipantsSchema
import com.swent.shifter.model.network.Connectivity
import com.swent.shifter.model.notification.InboxDocs
import com.swent.shifter.model.notification.NotificationKind
import com.swent.shifter.model.team.TeamSchema
import com.swent.shifter.model.team.teamManagerId
import com.swent.shifter.model.team.teamMemberIds
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [ChatRepository] backed by Cloud Firestore, storing each message under its channel: a team's
 * under the team, `/events/{eventId}/teams/{teamId}/messages/{messageId}`, and the event's general
 * channel under the event, `/events/{eventId}/channels/general/messages/{messageId}`.
 *
 * The rules of [ChatRepository] are enforced by `firestore.rules`, not here: this class only
 * translates what Firestore refuses into [ChatRepositoryException]. [firestore] and [auth] are
 * injected so tests can point them at the emulators; [auth] gives the sender, never an argument.
 *
 * [connectivity] says when the phone is known to be offline, so a write is reported kept on the
 * phone at once instead of after the wait (#992).
 */
class FirestoreChatRepository(
    private val firestore: FirebaseFirestore,
    private val auth: FirebaseAuth,
    private val connectivity: Connectivity = Connectivity.UNKNOWN,
) : ChatRepository {

  /** The document of the event [eventId]. */
  private fun eventOf(eventId: String): DocumentReference =
      firestore.collection(EventSchema.COLLECTION).document(eventId)

  /** The collection holding the messages of [channel]. */
  private fun messagesOf(channel: ChatChannelId): CollectionReference {
    val parent =
        when (channel) {
          is ChatChannelId.Team ->
              eventOf(channel.eventId).collection(TeamSchema.COLLECTION).document(channel.teamId)
          is ChatChannelId.General ->
              eventOf(channel.eventId)
                  .collection(ChatMessageSchema.CHANNELS)
                  .document(ChatMessageSchema.GENERAL)
          is ChatChannelId.Admin ->
              eventOf(channel.eventId)
                  .collection(ChatMessageSchema.CHANNELS)
                  .document(ChatMessageSchema.ADMIN)
          // Before reading anything, so nothing is read or written for it.
          is ChatChannelId.Direct -> throw directNotStored()
        }
    return parent.collection(ChatMessageSchema.COLLECTION)
  }

  /**
   * Listens to the last [ChatRules.MAX_MESSAGES] messages by [ChatMessageSchema.SENT_AT]. A
   * listener error or a malformed message ends the flow with a [ChatRepositoryException].
   *
   * Metadata changes are listened to as well: the backend confirming a pending message changes
   * nothing but its metadata, so it would not be emitted otherwise and would stay
   * [ChatMessage.pending]. The other metadata changes give the same messages again, which are not
   * emitted twice. Each snapshot is the whole list, so only the latest one is kept for a slow
   * collector.
   */
  override fun messages(channel: ChatChannelId): Flow<List<ChatMessage>> =
      if (channel is ChatChannelId.Direct) flow { throw directNotStored() }
      else
          messagesOf(channel)
              .orderBy(ChatMessageSchema.SENT_AT)
              .limitToLast(ChatRules.MAX_MESSAGES.toLong())
              .listen(
                  ::toRepositoryException,
                  ChatRepositoryException::Unknown,
                  includeMetadataChanges = true,
              ) { snapshot ->
                snapshot.documents.map { it.toChatMessage() }
              }
              .conflate()
              .distinctUntilChanged()

  /**
   * Writes the message, then waits for the backend to accept it, with the shared [confirmedWithin]
   * (#992), for at most [WRITE_CONFIRMATION_TIMEOUT] over the whole call. Offline, Firestore
   * answers a write only once the server has it (#181): past the deadline, the write stays queued
   * and goes out once the connection is back, and the answer returned is still open. It is the
   * commit's own answer, listened to from the start, so if the rules refuse the write on
   * reconnection (#860), the sender learns it, while Firestore rolls it back from [messages].
   *
   * An announcement, if [announce], goes in one batch with its notifications (#618), so neither is
   * stored without the other: see [notificationsOf]. Reading its members takes from the same
   * [WRITE_CONFIRMATION_TIMEOUT].
   */
  override suspend fun send(
      channel: ChatChannelId,
      text: String,
      announce: Boolean,
  ): Deferred<Unit> {
    val trimmed = chatMessageText(text)
    val senderId = auth.currentUser?.uid ?: throw ChatRepositoryException.NotAllowed()
    // First, so a channel with no messages, such as a direct conversation, writes nothing.
    val messages = messagesOf(channel)
    val deadline = TimeSource.Monotonic.markNow() + WRITE_CONFIRMATION_TIMEOUT
    val batch = firestore.batch()
    batch.set(messages.document(), newMessageFields(senderId, trimmed, announce))
    if (announce) {
      notificationsOf(channel, senderId, trimmed, deadline).forEach { (document, fields) ->
        batch.set(document, fields)
      }
    }
    // Before waiting, so the write is queued even with no time left.
    val answer = CompletableDeferred<Unit>()
    // Run where the commit ends: completing the answer needs no particular thread.
    val commit = batch.commit()
    commit.addOnCompleteListener(Runnable::run) { done ->
      val failure = done.exception
      if (failure == null) answer.complete(Unit)
      else answer.completeExceptionally(sendFailure(failure))
    }
    // A refusal in time is thrown here; past the deadline, the answer is returned still open.
    try {
      commit.confirmedWithin(deadline.remaining(), connectivity)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      throw sendFailure(e)
    }
    return answer
  }

  /**
   * Writes the change without waiting for the backend, like
   * [com.swent.shifter.model.notification.FirestoreNotificationInbox.remove]: the write is applied
   * to the cache at once, so [messages] shows the message removed, and queued offline. A refusal
   * only rolls it back, and is logged.
   */
  override suspend fun remove(channel: ChatChannelId, messageId: String) {
    val message =
        try {
          require('/' !in messageId) { "A message id holds no '/': '$messageId'" }
          messagesOf(channel).document(messageId)
        } catch (e: IllegalArgumentException) {
          // Firestore refuses an empty id, but would take `a/b/c` as a deeper path: see the check.
          throw ChatRepositoryException.Unknown(e)
        }
    message.update(removedMessageFields()).addOnFailureListener { e ->
      Log.w(TAG, "The server refused to remove the message ${message.path}", e)
    }
  }

  /** What [send] throws for the failure of its commit: a refusal of the rules, or another error. */
  private fun sendFailure(failure: Exception): ChatRepositoryException =
      if (failure is FirebaseFirestoreException) toRepositoryException(failure)
      else ChatRepositoryException.Unknown(failure)

  /**
   * A notification of the announcement [text] for each member of [channel] but [senderId], read
   * from the server, so it needs a connection. Nothing is written yet: a failure is
   * [ChatRepositoryException.NotAllowed] when the sender may not read them or the event or the team
   * is gone, else [ChatRepositoryException.Unknown]: offline, past [deadline], or past
   * [MAX_BATCH_WRITES] writes with the message (#677). Never [ChatRepositoryException.Unavailable],
   * which would tell the caller the message is queued.
   */
  private suspend fun notificationsOf(
      channel: ChatChannelId,
      senderId: String,
      text: String,
      deadline: TimeMark,
  ): List<Pair<DocumentReference, Map<String, Any>>> =
      try {
        withTimeoutOrNull(deadline.remaining()) {
          coroutineScope {
            val event = async { eventOf(channel.eventId).get(Source.SERVER).await() }
            val audience = audienceOf(channel)
            val notifications =
                InboxDocs.documents(
                    firestore,
                    audience.userIds,
                    NotificationKind.ANNOUNCEMENT,
                    channel.eventId,
                    event.await().eventTitle(),
                    senderId,
                    announcementData(channel, audience.teamName, text),
                )
            check(notifications.size < MAX_BATCH_WRITES) {
              "An announcement notifies at most ${MAX_BATCH_WRITES - 1} people"
            }
            notifications
          }
        } ?: throw ChatRepositoryException.Unknown()
      } catch (e: FirebaseFirestoreException) {
        throw when (e.code) {
          Code.PERMISSION_DENIED,
          Code.UNAUTHENTICATED,
          Code.NOT_FOUND -> ChatRepositoryException.NotAllowed(e)
          else -> ChatRepositoryException.Unknown(e)
        }
      } catch (e: CancellationException) {
        // A CancellationException is an IllegalStateException: the caller's cancellation goes on.
        throw e
      } catch (e: IllegalStateException) {
        // A malformed event, team or participants document, or too many people to notify.
        throw ChatRepositoryException.Unknown(e)
      }

  /**
   * Who reads [channel], the sender among them: the participants, the team's members and manager,
   * or the managers of the event's teams, read from the teams rather than `ManagerIndexSchema`. A
   * team marked [TeamSchema.DELETING] is left out, as its manager is about to lose the channel.
   */
  private suspend fun audienceOf(channel: ChatChannelId): Audience {
    val event = eventOf(channel.eventId)
    return when (channel) {
      is ChatChannelId.Team -> {
        val team =
            event
                .collection(TeamSchema.COLLECTION)
                .document(channel.teamId)
                .get(Source.SERVER)
                .await()
        if (!team.exists()) {
          throw FirebaseFirestoreException(
              "Team '${team.reference.path}' does not exist",
              Code.NOT_FOUND,
          )
        }
        Audience(
            team.teamMemberIds() + listOfNotNull(team.teamManagerId()),
            team.requireString(TEAM, TeamSchema.NAME),
        )
      }
      is ChatChannelId.General -> {
        val participants =
            firestore
                .collection(EventParticipantsSchema.COLLECTION)
                .document(channel.eventId)
                .get(Source.SERVER)
                .await()
        // An event nobody joined yet has no participants document: it reads as empty.
        Audience(
            participants.requireStringList(PARTICIPANTS, EventParticipantsSchema.PARTICIPANT_IDS),
            teamName = null,
        )
      }
      is ChatChannelId.Admin -> {
        val teams = event.collection(TeamSchema.COLLECTION).get(Source.SERVER).await()
        val kept = teams.documents.filter { it.getBoolean(TeamSchema.DELETING) != true }
        Audience(kept.mapNotNull { it.teamManagerId() }, teamName = null)
      }
      // Nobody heads a direct conversation, so it has no announcements to notify.
      is ChatChannelId.Direct -> throw ChatRepositoryException.NotAllowed()
    }
  }

  /**
   * No direct conversation yet: they are not stored before #401, which adds them to Firestore and
   * to the rules. Until then a [ChatChannelId.Direct] is refused like a channel the user may not
   * read, so no screen offers one.
   */
  override fun conversations(eventId: String): Flow<List<DirectConversation>> = flowOf(emptyList())

  /** Refuses a direct conversation, which is not stored before #401. */
  private fun directNotStored() =
      ChatRepositoryException.NotAllowed(
          UnsupportedOperationException("Direct conversations are not stored yet (#401)")
      )

  /** The title of the event in this snapshot, failing with NOT_FOUND when the event is gone. */
  private fun DocumentSnapshot.eventTitle(): String {
    if (!exists()) {
      throw FirebaseFirestoreException("Event '${reference.path}' does not exist", Code.NOT_FOUND)
    }
    return requireString(EVENT, EventSchema.TITLE)
  }

  /** The time left until this deadline, negative once it passed. */
  private fun TimeMark.remaining(): Duration = -elapsedNow()

  /** Who [audienceOf] found, and the team's name for a team's channel. */
  private data class Audience(val userIds: List<String>, val teamName: String?)

  companion object {
    private const val TAG = "FirestoreChatRepository"

    /** The most writes of an announcement's batch, its message included (#677). */
    private const val MAX_BATCH_WRITES = 500

    /** Name the documents read by [audienceOf] in the failure a malformed one raises. */
    private const val EVENT = "Event"
    private const val TEAM = "Team"
    private const val PARTICIPANTS = "EventParticipants"

    /** Translates a Firestore error into the [ChatRepositoryException] callers handle. */
    internal fun toRepositoryException(e: FirebaseFirestoreException): ChatRepositoryException =
        when (e.code) {
          Code.PERMISSION_DENIED,
          Code.UNAUTHENTICATED -> ChatRepositoryException.NotAllowed(e)
          Code.UNAVAILABLE,
          Code.DEADLINE_EXCEEDED -> ChatRepositoryException.Unavailable(e)
          else -> ChatRepositoryException.Unknown(e)
        }
  }
}
