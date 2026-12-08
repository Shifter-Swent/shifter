// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.firebase

import com.google.firebase.firestore.DocumentReference
import kotlinx.coroutines.tasks.await

/**
 * The public card of the team at [this] path, `events/{eventId}/publicTeams/{teamId}`, which the
 * rules require with the team (#474).
 */
fun DocumentReference.publicCard(): DocumentReference =
    checkNotNull(parent.parent) { "$path is not a team of an event" }
        .collection("publicTeams")
        .document(id)

/**
 * Creates the team at [this] path with [fields], as the event's organizer signed in, with its
 * public card in the same batch, as the rules require (#474): the card shows the team's `name`,
 * `description` and `icon`, null for those the team has not.
 */
suspend fun DocumentReference.setTeam(fields: Map<String, Any?>) {
  val card = listOf("name", "description", "icon").associateWith { fields[it] }
  firestore.batch().set(this, fields).set(publicCard(), card).commit().await()
}

/** Deletes the team at [this] path with its public card, in one batch, as the rules require. */
suspend fun DocumentReference.deleteTeam() {
  firestore.batch().delete(this).delete(publicCard()).commit().await()
}
