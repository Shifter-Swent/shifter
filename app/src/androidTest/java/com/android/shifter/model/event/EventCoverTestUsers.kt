// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.event

import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.StorageEmulator
import com.swent.shifter.firebase.step
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * The users of the cover tests, and the covers they upload, deleted by [deleteCovers].
 *
 * Each test signs up fresh users, so no test can see another's covers. They are email accounts
 * rather than anonymous ones, so the owner of a cover can sign in again to delete it once another
 * user has signed in.
 */
class EventCoverTestUsers {

  private val auth = FirestoreEmulator.auth
  private val credentials = mutableMapOf<String, AuthCredential>()

  /** The covers uploaded so far, as (organizer, event id). */
  private val covers = mutableSetOf<Pair<String, String>>()

  /** Signs up a new user, who stays signed in, and returns their uid. */
  suspend fun signUp(): String {
    val email = "cover-${UUID.randomUUID()}@example.test"
    val password = "test-password-123"
    val user =
        step("sign-up") { auth.createUserWithEmailAndPassword(email, password).await() }.user!!
    credentials[user.uid] = EmailAuthProvider.getCredential(email, password)
    return user.uid
  }

  /** Signs [uid] in again, in place of whoever is signed in. */
  suspend fun signIn(uid: String) {
    step("sign-in") { auth.signInWithCredential(credentials.getValue(uid)).await() }
  }

  /** Remembers the cover of [eventId] uploaded by [organizerId], for [deleteCovers]. */
  fun track(organizerId: String, eventId: String) {
    covers += organizerId to eventId
  }

  /** Deletes every tracked cover, each as its owner, then signs out. */
  suspend fun deleteCovers() {
    try {
      step("cleanup") {
        val repository = FirebaseEventCoverRepository(StorageEmulator.storage, auth)
        covers.forEach { (organizerId, eventId) ->
          signIn(organizerId)
          repository.delete(eventId, organizerId)
        }
      }
    } finally {
      // Even when a delete fails, so the next test class does not start signed in as one of these.
      covers.clear()
      auth.signOut()
    }
  }

  companion object {
    /** A few bytes standing for a JPEG: Storage and its rules never decode them. */
    fun image(seed: Int): ByteArray = ByteArray(64) { (it * seed).toByte() }

    /** Downloads [url] with no Firebase credentials, as anyone the link reaches would. */
    suspend fun download(url: String): ByteArray =
        withContext(Dispatchers.IO) {
          val connection = URL(url).openConnection() as HttpURLConnection
          try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            check(connection.responseCode == HttpURLConnection.HTTP_OK) {
              "downloading $url failed: HTTP ${connection.responseCode}"
            }
            connection.inputStream.use { it.readBytes() }
          } finally {
            connection.disconnect()
          }
        }
  }
}
