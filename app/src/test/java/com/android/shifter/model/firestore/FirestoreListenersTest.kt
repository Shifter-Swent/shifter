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
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The snapshot listener every Firestore repository follows its data with. */
class FirestoreListenersTest {

  private val query = mockk<Query>()
  private val document = mockk<DocumentReference>()
  private val registration = mockk<ListenerRegistration>(relaxed = true)
  private val querySnapshot = mockk<QuerySnapshot>()
  private val documentSnapshot = mockk<DocumentSnapshot>()

  /** What a listener failure ends the flow with. */
  private class ListenerFailed(cause: Throwable) : Exception(cause)

  /** What a malformed document ends the flow with. */
  private class Malformed(cause: Throwable) : Exception(cause)

  private fun listenToQuery(
      includeMetadataChanges: Boolean = false,
      read: (QuerySnapshot) -> String,
  ) = query.listen(::ListenerFailed, ::Malformed, includeMetadataChanges, read)

  private fun captureQueryListener() =
      slot<EventListener<QuerySnapshot>>().also {
        every { query.addSnapshotListener(capture(it)) } returns registration
      }

  /** Collects [flow], returning what it emitted and what it failed with, if it did. */
  private class Collected<T> {
    val seen = mutableListOf<T>()
    var failure: Throwable? = null
  }

  private fun <T> TestScope.collect(flow: Flow<T>): Collected<T> {
    val collected = Collected<T>()
    backgroundScope.launch {
      try {
        flow.collect { collected.seen += it }
      } catch (e: Exception) {
        collected.failure = e
      }
    }
    runCurrent()
    return collected
  }

  @Test
  fun listen_emitsWhatIsReadOfEachSnapshot() = runTest {
    val listener = captureQueryListener()
    var reads = 0
    val collected = collect(listenToQuery { "read ${++reads}" })

    listener.captured.onEvent(querySnapshot, null)
    listener.captured.onEvent(querySnapshot, null)
    runCurrent()

    assertEquals(listOf("read 1", "read 2"), collected.seen)
  }

  @Test
  fun listen_withMetadataChanges_listensToThem() = runTest {
    val listener = slot<EventListener<QuerySnapshot>>()
    every { query.addSnapshotListener(MetadataChanges.INCLUDE, capture(listener)) } returns
        registration
    val collected = collect(listenToQuery(includeMetadataChanges = true) { "read" })

    listener.captured.onEvent(querySnapshot, null)
    runCurrent()

    assertEquals(listOf("read"), collected.seen)
  }

  @Test
  fun listen_whenTheListenerFails_endsWithTheRepositoryError() = runTest {
    val listener = captureQueryListener()
    val collected = collect(listenToQuery { "read" })
    val error = FirebaseFirestoreException("offline", FirebaseFirestoreException.Code.UNAVAILABLE)

    listener.captured.onEvent(null, error)
    runCurrent()

    assertTrue(collected.failure is ListenerFailed)
    assertSame(error, collected.failure?.cause)
  }

  @Test
  fun listen_withAMalformedDocument_endsAsMalformed() = runTest {
    val listener = captureQueryListener()
    val malformed = IllegalStateException("Mission document 'm1' has a missing 'title' field")
    val collected = collect(listenToQuery { throw malformed })

    listener.captured.onEvent(querySnapshot, null)
    runCurrent()

    assertTrue(collected.failure is Malformed)
    assertSame(malformed, collected.failure?.cause)
  }

  @Test
  fun listen_whenNoLongerCollected_removesTheListener() = runTest {
    captureQueryListener()
    val job = backgroundScope.launch { listenToQuery { "read" }.collect {} }
    runCurrent()

    job.cancel()
    runCurrent()

    verify { registration.remove() }
  }

  @Test
  fun listenToADocument_skipsASnapshotReadAsNull() = runTest {
    val listener = slot<EventListener<DocumentSnapshot>>()
    every { document.addSnapshotListener(capture(listener)) } returns registration
    var answers = listOf<String?>(null, "known")
    val collected =
        collect(
            document.listen(::ListenerFailed, ::Malformed) {
              answers.first().also { answers = answers.drop(1) }
            }
        )

    listener.captured.onEvent(documentSnapshot, null)
    listener.captured.onEvent(documentSnapshot, null)
    runCurrent()

    assertEquals(listOf("known"), collected.seen)
  }
}
