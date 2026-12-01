// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.membership

/**
 * Names of `/eventParticipants/{eventId}`, which lists the accepted volunteers of an event. It is
 * written by [MembershipRequestRepositoryFirestore] along with their requests, and read by the
 * rules and by the chat, which notifies the participants of an announcement.
 */
internal object EventParticipantsSchema {

  /** The top-level collection, one document per event, under the event's id. */
  const val COLLECTION = "eventParticipants"

  /** The uids of the event's accepted volunteers. */
  const val PARTICIPANT_IDS = "participantIds"
}
