// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.model.team

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Transaction
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.notification.InboxDocs
import com.swent.shifter.model.notification.MissionLine
import com.swent.shifter.model.notification.NotificationData
import com.swent.shifter.model.notification.NotificationKind
import com.swent.shifter.model.user.PUBLIC_PROFILES_COLLECTION
import com.swent.shifter.model.user.UserRepositoryFirestore.Companion.DISPLAY_NAME
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await

/*
 * What the writers of a team's changes share: the membership requests and the teams both move
 * volunteers in and out of a team, and both tell its manager in the same commit as the change.
 */

/**
 * The non-blank string stored in [field], or null when it is absent, blank or of another type: what
 * a notification shows must never refuse the change it tells, which the mappers' strict
 * [com.swent.shifter.model.firestore.optionalString] and the typed getters would.
 */
private fun DocumentSnapshot.shownString(field: String): String? =
    (get(field) as? String)?.takeIf { it.isNotBlank() }

/** Whether [userId] is one of the members stored in this team, which its manager never is. */
internal fun DocumentSnapshot.hasMember(userId: String): Boolean =
    (get(TeamSchema.MEMBER_IDS) as? List<*>).orEmpty().contains(userId)

/**
 * One change of the teams of an event, made by [senderId], as the notifications of the teams it
 * concerns tell it: [eventTitle] heads them and [userName] names the volunteer who moves.
 *
 * Read by [teamChangeOf] before the commit that writes them rather than in it, so that an event
 * renamed or a profile edited meanwhile does not make that commit run again, and so that [tell]
 * only writes, whatever order a caller does its own reads and writes in.
 */
internal class TeamChange(
    private val eventId: String,
    private val eventTitle: String,
    private val senderId: String,
    private val userName: String?,
) {

  /**
   * Tells the manager of [team], in [transaction] and so in the same commit as the change, that the
   * volunteer joined it ([NotificationData.Value.JOINED]) or is no longer in it
   * ([NotificationData.Value.LEFT]).
   *
   * Nothing is written when the team has no manager or no name to show, which the notification
   * needs to say which team changed, nor when its manager is the one making the change, whom
   * [InboxDocs.documents] leaves out: nobody is told what they did themselves. The caller tells
   * only a change the same commit really writes, so what a manager reads always happened.
   *
   * [missions] are the ones that commit takes the volunteer off, which only a departure carries: a
   * departure that leaves the missions alone carries none, rather than naming missions it did not
   * touch.
   */
  fun tell(
      transaction: Transaction,
      team: DocumentSnapshot,
      change: String,
      missions: List<MissionLine> = emptyList(),
  ) {
    val managerId = team.shownString(TeamSchema.MANAGER_ID) ?: return
    val teamName = team.shownString(TeamSchema.NAME) ?: return
    val data =
        mapOf(
            NotificationData.Key.CHANGE to change,
            NotificationData.Key.TEAM_ID to team.id,
            NotificationData.Key.TEAM_NAME to teamName,
        ) +
            listOfNotNull(
                userName?.let { NotificationData.Key.USER_NAME to it },
                missions
                    .takeIf { it.isNotEmpty() }
                    ?.let { NotificationData.Key.MISSIONS to MissionLine.encodeAll(it) },
            )
    InboxDocs.documents(
            team.reference.firestore,
            listOf(managerId),
            NotificationKind.TEAM_CHANGED,
            eventId,
            eventTitle,
            senderId,
            data,
        )
        .forEach { (document, fields) -> transaction.set(document, fields) }
  }
}

/**
 * Reads what the notifications of a change to [userId]'s teams in [eventId], made by [senderId],
 * carry: the title of the event, and the volunteer's name, the only thing their public profile
 * holds and all a manager needs to recognise them.
 *
 * A title or a name that is missing, blank or of another type leaves the notification poorer and
 * tells the manager all the same. A read that fails, offline or refused, fails the change it goes
 * with, as every read its commit depends on does: neither read waits for the other, and the first
 * to fail cancels its sibling and is the one the caller translates.
 */
internal suspend fun teamChangeOf(
    db: FirebaseFirestore,
    eventId: String,
    senderId: String,
    userId: String,
): TeamChange = coroutineScope {
  val event = async { db.collection(EventSchema.COLLECTION).document(eventId).get().await() }
  val profile = async { db.collection(PUBLIC_PROFILES_COLLECTION).document(userId).get().await() }
  TeamChange(
      eventId = eventId,
      eventTitle = event.await().shownString(EventSchema.TITLE).orEmpty(),
      senderId = senderId,
      userName = profile.await().shownString(DISPLAY_NAME),
  )
}
