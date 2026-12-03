// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.report

import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.model.chat.ChatChannelId
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.tasks.await

/** A user the report tests sign in as, again and again. */
internal data class ReportTestUser(val uid: String, val credential: AuthCredential)

/**
 * An event with a message in each of its channels, for the report tests. It is stored with
 * [FirestoreEmulatorAdmin] in one commit, whatever the rules say, so a test only depends on what
 * the rules say about the reports.
 * - [organizer] runs the event.
 * - [manager] leads the team [TEAM_ID], whose member is [member], and is in the managers index.
 * - [otherTeamMember] is in the team [OTHER_TEAM_ID], which has no manager.
 * - [manager], [member] and [otherTeamMember] are its participants; [outsider] is not in it.
 *
 * Its messages: [teamMessage], sent by [manager] in the channel of [TEAM_ID]; [generalMessage], by
 * [member] in the general channel; [adminMessage], by [organizer] in the admin channel.
 */
internal class ReportScene
private constructor(
    val organizer: ReportTestUser,
    val manager: ReportTestUser,
    val member: ReportTestUser,
    val otherTeamMember: ReportTestUser,
    val outsider: ReportTestUser,
) {
  val eventId = "event-${UUID.randomUUID()}"

  val teamMessage = message(ChatChannelId.Team(eventId, TEAM_ID), manager, "Tickets for sale")
  val generalMessage = message(ChatChannelId.General(eventId), member, "Anyone for a drink?")
  val adminMessage = message(ChatChannelId.Admin(eventId), organizer, "Doors open at 18:00")

  /** Every document the scene and its tests store, to delete after the test. */
  private val paths = mutableListOf<String>()

  /** The path of the report [id] of the event, deleted after the test. */
  fun reportPath(id: String): String = "events/$eventId/reports/$id".also { paths += it }

  /** Stores [fields] at [path] whatever the rules say, such as a report no client may write. */
  suspend fun storeAsAdmin(path: String, fields: Map<String, Any?>) {
    paths += path
    FirestoreEmulatorAdmin.createDocument(path, fields)
  }

  /**
   * Marks the team [TEAM_ID] as being deleted (#398), as its organizer does before deleting it,
   * whatever the rules say.
   */
  suspend fun markTeamBeingDeleted() {
    val path = "events/$eventId/teams/$TEAM_ID"
    FirestoreEmulatorAdmin.deleteDocument(path)
    FirestoreEmulatorAdmin.createDocument(path, team() + ("deleting" to true))
  }

  /**
   * Marks the event as being deleted (#799), as its organizer does before deleting it, whatever the
   * rules say.
   */
  suspend fun markEventBeingDeleted() {
    val path = "events/$eventId"
    FirestoreEmulatorAdmin.deleteDocument(path)
    FirestoreEmulatorAdmin.createDocument(path, event() + ("deleting" to true))
  }

  /** Deletes everything the scene and its tests stored, in one commit. */
  suspend fun cleanUp() {
    FirestoreEmulatorAdmin.deleteDocuments(paths.distinct())
  }

  private suspend fun store() {
    val event = "events/$eventId"
    val documents =
        mapOf(
            event to event(),
            "$event/teams/$TEAM_ID" to team(),
            "$event/teams/$OTHER_TEAM_ID" to
                mapOf("managerId" to null, "memberIds" to listOf(otherTeamMember.uid)),
            "eventParticipants/$eventId" to
                mapOf("participantIds" to listOf(manager, member, otherTeamMember).map { it.uid }),
            "$event/managers/${manager.uid}" to mapOf("teamIds" to listOf(TEAM_ID)),
        ) +
            listOf(teamMessage, generalMessage, adminMessage).associate { message ->
              pathOf(message) to
                  mapOf(
                      "senderId" to message.senderId,
                      "text" to message.text,
                      "sentAt" to message.sentAt,
                      "announcement" to false,
                  )
            }
    paths += documents.keys
    FirestoreEmulatorAdmin.createDocuments(documents)
  }

  /** The event, organized by [organizer]. */
  private fun event(): Map<String, Any?> =
      mapOf("organizerId" to organizer.uid, "title" to "Festival")

  /** The team [TEAM_ID], led by [manager], with [member] in it. */
  private fun team(): Map<String, Any?> =
      mapOf("managerId" to manager.uid, "memberIds" to listOf(member.uid))

  private fun message(channel: ChatChannelId, sender: ReportTestUser, text: String) =
      ReportSubject.Message(channel, "message-${UUID.randomUUID()}", sender.uid, text, SENT_AT)

  private fun pathOf(message: ReportSubject.Message): String {
    val channel =
        when (val id = message.channel) {
          is ChatChannelId.Team -> "teams/${id.teamId}"
          is ChatChannelId.General -> "channels/general"
          is ChatChannelId.Admin -> "channels/admin"
        }
    return "events/$eventId/$channel/messages/${message.messageId}"
  }

  companion object {
    const val TEAM_ID = "team-1"
    const val OTHER_TEAM_ID = "team-2"

    /** When every message of the scene was sent. */
    val SENT_AT: Instant = Instant.parse("2026-11-29T09:00:00Z")

    /** Creating five accounts and the event takes longer than a single call. */
    const val SETUP_TIMEOUT_MILLIS = 60_000L

    /** Creates the accounts, stores the event and its messages, and returns the scene. */
    suspend fun create(): ReportScene =
        ReportScene(account(), account(), account(), account(), account()).also { it.store() }

    suspend fun signIn(user: ReportTestUser) {
      val auth = FirestoreEmulator.auth
      auth.signInForFirestore { auth.signInWithCredential(user.credential).await() }
    }

    private suspend fun account(): ReportTestUser {
      val auth = FirestoreEmulator.auth
      val email = "reports-${UUID.randomUUID()}@example.test"
      val password = "test-password-123"
      val user =
          checkNotNull(
              auth
                  .signInForFirestore {
                    auth.createUserWithEmailAndPassword(email, password).await()
                  }
                  .user
          )
      return ReportTestUser(user.uid, EmailAuthProvider.getCredential(email, password))
    }
  }
}
