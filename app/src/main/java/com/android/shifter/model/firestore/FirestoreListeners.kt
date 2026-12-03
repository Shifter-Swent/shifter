// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.firestore

import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/*
 * The snapshot listener every Firestore repository follows its data with, so that each one holds
 * only what it reads and how it names its failures.
 *
 * The flow listens for as long as it is collected, then removes the listener so Firestore stops
 * it. A listener error ends it with the repository's own exception, as does a malformed document,
 * which the mappers report by throwing an IllegalStateException (see FirestoreMapperUtils). Each
 * repository then applies its own conflate or distinctUntilChanged.
 */

/**
 * Follows this query, emitting what [read] makes of each snapshot.
 *
 * @param onError the exception ending the flow when the listener fails.
 * @param onMalformed the exception ending the flow when [read] finds a malformed document.
 * @param includeMetadataChanges whether a snapshot changing only its metadata is delivered too, as
 *   when the backend confirms a pending write: it would not be otherwise.
 */
internal fun <T : Any> Query.listen(
    onError: (FirebaseFirestoreException) -> Exception,
    onMalformed: (IllegalStateException) -> Exception,
    includeMetadataChanges: Boolean = false,
    read: (QuerySnapshot) -> T,
): Flow<T> =
    listenWith(onError, onMalformed, read) { listener ->
      if (includeMetadataChanges) addSnapshotListener(MetadataChanges.INCLUDE, listener)
      else addSnapshotListener(listener)
    }

/**
 * Follows this document, as [Query.listen] does a query. A null from [read] emits nothing for that
 * snapshot, so a snapshot that does not answer yet, such as a missing document read only from the
 * cache, can be skipped.
 */
internal fun <T : Any> DocumentReference.listen(
    onError: (FirebaseFirestoreException) -> Exception,
    onMalformed: (IllegalStateException) -> Exception,
    includeMetadataChanges: Boolean = false,
    read: (DocumentSnapshot) -> T?,
): Flow<T> =
    listenWith(onError, onMalformed, read) { listener ->
      if (includeMetadataChanges) addSnapshotListener(MetadataChanges.INCLUDE, listener)
      else addSnapshotListener(listener)
    }

/**
 * The flow of [register]'s listener: what [read] makes of each snapshot, skipping a null, until the
 * listener fails or a document is malformed.
 */
private fun <S, T : Any> listenWith(
    onError: (FirebaseFirestoreException) -> Exception,
    onMalformed: (IllegalStateException) -> Exception,
    read: (S) -> T?,
    register: (EventListener<S>) -> ListenerRegistration,
): Flow<T> = callbackFlow {
  val registration = register { snapshot, error ->
    when {
      error != null -> close(onError(error))
      snapshot != null ->
          try {
            read(snapshot)?.let { trySend(it) }
          } catch (e: IllegalStateException) {
            close(onMalformed(e))
          }
    }
  }
  // Keeps the flow open while collected, then removes the listener so Firestore stops it.
  awaitClose { registration.remove() }
}
