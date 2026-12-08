// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.team

import com.google.firebase.firestore.DocumentSnapshot
import com.swent.shifter.model.firestore.optionalInt
import com.swent.shifter.model.firestore.optionalString
import com.swent.shifter.model.firestore.requireInstant
import com.swent.shifter.model.firestore.requireParentEventId
import com.swent.shifter.model.firestore.requireString
import com.swent.shifter.model.firestore.requireStringList
import com.swent.shifter.model.firestore.toFirestoreTimestamp

/** Names this entity in the failure a malformed document raises. */
private const val ENTITY = "Team"

/** Names a team's public card in the failure a malformed card raises. */
private const val CARD = "Public team card"

/**
 * Names of the teams subcollection and of every field of a team document.
 *
 * [Team.id] and [Team.eventId] are deliberately absent: they are carried by the document path
 * `/events/{eventId}/teams/{teamId}`, never by fields, so the path stays the single source of truth
 * for both.
 */
internal object TeamSchema {

  /** The `/events/{eventId}/teams/{teamId}` subcollection. */
  const val COLLECTION = "teams"

  const val NAME = "name"
  const val DESCRIPTION = "description"
  const val ICON = "icon"
  const val MANAGER_ID = "managerId"
  const val MEMBER_IDS = "memberIds"
  const val VOLUNTEERS_NEEDED = "volunteersNeeded"
  const val CREATED_AT = "createdAt"

  /**
   * Set to `true` while the organizer deletes the team, so nobody sends a message the deletion
   * would miss (#398). Read by `firestore.rules` only: the app never reads it, and [toTeam] ignores
   * it.
   */
  const val DELETING = "deleting"
}

/**
 * Names of the public cards of the teams, `/events/{eventId}/publicTeams/{teamId}`: what any
 * signed-in user may see of a team (#474), under the team's id. A card holds the [TeamSchema.NAME],
 * [TeamSchema.DESCRIPTION] and [TeamSchema.ICON] of its team and nothing else, always equal to
 * them, as `firestore.rules` checks.
 */
internal object PublicTeamSchema {

  /** The `/events/{eventId}/publicTeams/{teamId}` subcollection. */
  const val COLLECTION = "publicTeams"
}

/** The public card of a team with this [name], [description] and [icon]. */
internal fun publicCardOf(name: String, description: String, icon: String): Map<String, Any> =
    mapOf(TeamSchema.NAME to name, TeamSchema.DESCRIPTION to description, TeamSchema.ICON to icon)

/**
 * Rebuilds the [TeamChoice] this public card shows, taking [TeamChoice.id] from the document id,
 * which is the team's. Like [toTeam], throws [IllegalStateException] when a field is missing or has
 * an unexpected type.
 */
internal fun DocumentSnapshot.toTeamChoice(): TeamChoice =
    TeamChoice(
        id = id,
        name = requireString(CARD, TeamSchema.NAME),
        description = requireString(CARD, TeamSchema.DESCRIPTION),
        icon = requireString(CARD, TeamSchema.ICON),
    )

/**
 * The document body written to `/events/{eventId}/teams/{teamId}`.
 *
 * [Team.managerId] is stored as the `/users` document id alone: copying the manager's profile here
 * would go stale the moment they rename themselves.
 */
internal fun Team.toFirestoreMap(): Map<String, Any?> =
    mapOf(
        TeamSchema.NAME to name,
        TeamSchema.DESCRIPTION to description,
        TeamSchema.ICON to icon,
        TeamSchema.MANAGER_ID to managerId,
        TeamSchema.MEMBER_IDS to memberIds,
        TeamSchema.VOLUNTEERS_NEEDED to volunteersNeeded,
        TeamSchema.CREATED_AT to createdAt.toFirestoreTimestamp(),
    )

/**
 * Rebuilds the [Team] stored in this document, taking [Team.id] from the document id and
 * [Team.eventId] from the id of the event document it is nested under.
 *
 * Throws [IllegalStateException] when a required field is missing or has an unexpected type: a
 * document that cannot be mapped is a schema problem, which must not be mistaken for "no team".
 * Hence [DocumentSnapshot.get] everywhere rather than `getString`/`getTimestamp`, which raise a
 * bare Firebase `RuntimeException` on a type mismatch.
 */
internal fun DocumentSnapshot.toTeam(): Team =
    Team(
        id = id,
        eventId = requireParentEventId(ENTITY),
        name = requireString(ENTITY, TeamSchema.NAME),
        description = requireString(ENTITY, TeamSchema.DESCRIPTION),
        icon = requireString(ENTITY, TeamSchema.ICON),
        managerId = teamManagerId(),
        memberIds = teamMemberIds(),
        // Absent means no staffing need has been set yet, which is how a team is created.
        volunteersNeeded = optionalInt(ENTITY, TeamSchema.VOLUNTEERS_NEEDED),
        createdAt = requireInstant(ENTITY, TeamSchema.CREATED_AT),
    )

/**
 * [Team.managerId] read on its own, as the deletion of a team needs nothing else: a team malformed
 * in another field can still be deleted.
 */
internal fun DocumentSnapshot.teamManagerId(): String? =
    optionalString(ENTITY, TeamSchema.MANAGER_ID)

/**
 * [Team.memberIds] read on its own, like [teamManagerId]. Absent means nobody was assigned yet; a
 * malformed entry fails rather than quietly removing a volunteer from the team.
 */
internal fun DocumentSnapshot.teamMemberIds(): List<String> =
    requireStringList(ENTITY, TeamSchema.MEMBER_IDS)
