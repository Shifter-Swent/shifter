// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.block

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.FieldValue
import com.swent.shifter.model.firestore.invalidField

/** Names this entity in the failure a malformed document raises. */
private const val ENTITY = "BlockedUser"

/**
 * Names of the blocked people subcollection and of every field of a block document. The user who
 * blocked is carried by the path, and the person blocked by the document id:
 * `users/{uid}/blockedUsers/{blockedUid}`.
 */
internal object BlockSchema {

  /**
   * The `blockedUsers` subcollection of each `users/{uid}` document, keyed by the uid blocked, so a
   * rule can tell in one read whether someone is blocked, as the direct messages will (#400).
   */
  const val COLLECTION = "blockedUsers"

  const val BLOCKED_AT = "blockedAt"
}

/**
 * The document body of a new block. [BlockedUser.blockedAt] is a server timestamp:
 * `firestore.rules` require it to be the request time.
 */
internal fun newBlockFields(): Map<String, Any> =
    mapOf(BlockSchema.BLOCKED_AT to FieldValue.serverTimestamp())

/**
 * Rebuilds the [BlockedUser] stored in this document, taking [BlockedUser.userId] from the document
 * id. A block whose write is still pending has no server time yet: it is read with an estimate of
 * it, as [BlockRepository.blocked] promises.
 *
 * Throws [IllegalStateException] when [BlockSchema.BLOCKED_AT] is missing or not a timestamp.
 */
internal fun DocumentSnapshot.toBlockedUser(): BlockedUser =
    BlockedUser(
        userId = id,
        blockedAt =
            (get(BlockSchema.BLOCKED_AT, ServerTimestampBehavior.ESTIMATE) as? Timestamp)
                ?.toInstant() ?: invalidField(ENTITY, BlockSchema.BLOCKED_AT),
    )
