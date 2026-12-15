// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.membership

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.swent.shifter.model.firestore.optionalString
import com.swent.shifter.model.firestore.requireStringList
import java.time.Instant

/** Names this entity in the failure a malformed document raises. */
private const val ENTITY = "Membership request"

/**
 * Names of the membership requests subcollection and of every field of a request document.
 *
 * [MembershipRequest.id] and the event id are deliberately absent: the first is the document id,
 * the second the id of the parent document, so the path already carries both and storing them would
 * be a second source of truth.
 */
internal object MembershipRequestSchema {

  /** The `/events/{eventId}/membershipRequests/{requestId}` subcollection. */
  const val COLLECTION = "membershipRequests"

  const val USER_ID = "userId"
  const val TEAM_ID = "teamId"
  const val AVAILABILITY = "availability"
  const val SHIFT_IDS = "shiftIds"
  const val STATUS = "status"
  const val CREATED_AT = "createdAt"

  /** Fields of each map in the [AVAILABILITY] array. */
  object SlotFields {
    const val START_AT = "startAt"
    const val END_AT = "endAt"
  }
}

/** The document body written to `/events/{eventId}/membershipRequests/{requestId}`. */
internal fun MembershipRequest.toFirestoreMap(): Map<String, Any?> = buildMap {
  put(MembershipRequestSchema.USER_ID, userId)
  // Absent rather than null without a team: the rules read it with get('teamId', null).
  if (teamId != null) put(MembershipRequestSchema.TEAM_ID, teamId)
  put(MembershipRequestSchema.AVAILABILITY, availability.map { it.toFirestoreMap() })
  put(MembershipRequestSchema.SHIFT_IDS, shiftIds)
  put(MembershipRequestSchema.STATUS, status.name)
  put(MembershipRequestSchema.CREATED_AT, createdAt.toFirestoreTimestamp())
}

/**
 * Rebuilds the [MembershipRequest] stored in this document, taking [MembershipRequest.id] from the
 * document id.
 *
 * Throws [NoSuchElementException] when the document does not exist, so that "there is no such
 * request" is never reported as a malformed one: without the check, an absent document reads as a
 * document whose every field is missing, and the caller would be told its `userId` is invalid.
 *
 * Throws [IllegalStateException] when the document exists but a required field is missing or has an
 * unexpected type: a document that cannot be mapped is a schema problem, which must not be mistaken
 * for "no request". Hence [DocumentSnapshot.get] everywhere rather than `getString`/`getTimestamp`,
 * which raise a bare Firebase `RuntimeException` on a type mismatch.
 */
internal fun DocumentSnapshot.toMembershipRequest(): MembershipRequest {
  if (!exists()) {
    throw NoSuchElementException("Membership request document '$id' does not exist")
  }
  return MembershipRequest(
      id = id,
      userId = requireString(MembershipRequestSchema.USER_ID),
      teamId = optionalTeamId(),
      availability = requireAvailability(),
      // Absent for a request with no shifts, and for those sent before shifts existed.
      shiftIds = requireStringList(ENTITY, MembershipRequestSchema.SHIFT_IDS),
      status = requireStatus(),
      createdAt = requireInstant(MembershipRequestSchema.CREATED_AT),
  )
}

internal fun AvailabilitySlot.toFirestoreMap(): Map<String, Any?> =
    mapOf(
        MembershipRequestSchema.SlotFields.START_AT to startAt.toFirestoreTimestamp(),
        MembershipRequestSchema.SlotFields.END_AT to endAt.toFirestoreTimestamp(),
    )

/**
 * An unknown name is rejected rather than mapped to a default: the status decides whether a
 * volunteer takes part in the event, and [MembershipRequestStatus] has no catch-all member, so
 * guessing one would either enrol someone an organizer rejected or drop someone they accepted.
 */
private fun DocumentSnapshot.requireStatus(): MembershipRequestStatus {
  val name = requireString(MembershipRequestSchema.STATUS)
  return MembershipRequestStatus.entries.firstOrNull { it.name == name }
      ?: invalid(MembershipRequestSchema.STATUS)
}

/**
 * Absent, or null, for a request that names no team (#1083), as the rules' `get('teamId', null)`
 * reads it. A blank one is rejected rather than read as no team: no mapper writes one, so it is a
 * malformed document, and reading it as none would accept the volunteer outside the team the
 * document meant.
 */
private fun DocumentSnapshot.optionalTeamId(): String? =
    optionalString(ENTITY, MembershipRequestSchema.TEAM_ID)?.also {
      if (it.isBlank()) invalid(MembershipRequestSchema.TEAM_ID)
    }

/**
 * Whether this request exists and its team, or that it has none, can be read by the same rule as
 * [toMembershipRequest]. Nothing else is checked, so a request no screen could show can still be
 * rejected, but never as one of no team when its team is malformed: the volunteer would be left in
 * the team the document meant.
 */
internal fun DocumentSnapshot.hasReadableTeam(): Boolean =
    exists() && runCatching { optionalTeamId() }.isSuccess

/**
 * Required, and required to hold at least one slot: an organizer cannot schedule a volunteer who
 * declared no time window, so an absent, null or empty field is a malformed document rather than a
 * request with nothing to schedule.
 *
 * A malformed slot is rejected rather than skipped: dropping one would schedule a volunteer outside
 * the hours they offered.
 */
private fun DocumentSnapshot.requireAvailability(): List<AvailabilitySlot> {
  val field =
      get(MembershipRequestSchema.AVAILABILITY) ?: invalid(MembershipRequestSchema.AVAILABILITY)
  val entries = field as? List<*> ?: invalid(MembershipRequestSchema.AVAILABILITY)
  if (entries.isEmpty()) invalid(MembershipRequestSchema.AVAILABILITY)
  return entries.map { entry ->
    val slot = entry as? Map<*, *> ?: invalid(MembershipRequestSchema.AVAILABILITY)
    AvailabilitySlot(
        startAt = requireSlotInstant(slot, MembershipRequestSchema.SlotFields.START_AT),
        endAt = requireSlotInstant(slot, MembershipRequestSchema.SlotFields.END_AT),
    )
  }
}

/** Both ends of a slot are required: a slot with one end is not a stretch of time. */
private fun DocumentSnapshot.requireSlotInstant(slot: Map<*, *>, field: String): Instant =
    (slot[field] as? Timestamp)?.toInstant() ?: invalid(MembershipRequestSchema.AVAILABILITY)

private fun DocumentSnapshot.requireString(field: String): String =
    get(field) as? String ?: invalid(field)

private fun DocumentSnapshot.requireInstant(field: String): Instant =
    (get(field) as? Timestamp)?.toInstant() ?: invalid(field)

/**
 * Throws itself rather than calling `invalidField`, which raises the same failure: the coverage
 * tool counts a line whose call always throws as never run.
 */
private fun DocumentSnapshot.invalid(field: String): Nothing =
    throw IllegalStateException("$ENTITY document '$id' has a missing or invalid '$field' field")

/** Firestore keeps microsecond precision, so a sub-microsecond [Instant] is truncated on write. */
private fun Instant.toFirestoreTimestamp(): Timestamp = Timestamp(epochSecond, nano)
