// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Based on Bootcamp authentication material.
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>

package com.swent.shifter.model.authentication

import androidx.credentials.Credential
import androidx.credentials.CustomCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseUser
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.tasks.await

/**
 * AuthRepository implementation backed by Firebase Authentication.
 *
 * [auth] is injected explicitly. Current production construction is centralized in
 * [com.swent.shifter.model.RepositoryProviderFactory]. [sessionWrites] is told of every sign-out
 * made here, so the accounts whose writes Firestore may still hold are known.
 */
class AuthRepositoryFirebase(
    private val auth: FirebaseAuth,
    private val sessionWrites: SessionWrites,
    private val helper: GoogleSignInHelper = DefaultGoogleSignInHelper(),
) : AuthRepository {

  /**
   * Validates the Google credential and signs the user in with Firebase Authentication. Returns
   * once Firestore runs as the new user (see [signInForFirestore]), so the caller can read their
   * profile at once, even right after another account signed out on this device (#872).
   */
  override suspend fun signInWithGoogle(credential: Credential): Result<AuthUser> {
    unsupportedCredentialFailure(credential)?.let {
      return it
    }

    return try {
      val idToken = helper.extractIdTokenCredential(credential.data).idToken
      val firebaseUser =
          auth
              .signInForFirestore {
                auth.signInWithCredential(helper.toFirebaseCredential(idToken)).await()
              }
              .user ?: error("Firebase returned no authenticated user")
      Result.success(firebaseUser.toAuthUser())
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  /** Reads the session Firebase persisted on the device, without any network call. */
  override fun currentUser(): AuthUser? = auth.currentUser?.toAuthUser()

  /**
   * Turns Firebase's [FirebaseAuth.AuthStateListener] callback into a [Flow].
   *
   * Nothing runs until the flow is collected; each collector then registers its own listener, which
   * Firebase calls once on registration with the current session, then on every sign-in or
   * sign-out, including a session ending outside the app: the SDK signs out by itself when a token
   * refresh or a reload finds the account disabled or deleted on the server.
   *
   * A sign-in notification still pending when the listener is added reaches it too, after the
   * registration call: the same session reported twice in a row is emitted once. Each call reads
   * the session when it arrives, so a quick sign-out then sign-in as the same account can show up
   * as that account alone.
   */
  override val authState: Flow<AuthUser?> = callbackFlow {
    // Sends the session Firebase reports to the collector, mapped to the app's own type.
    val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser?.toAuthUser()) }
    auth.addAuthStateListener(listener)
    // Keeps the flow open while collected, then removes the listener so Firebase does not keep it.
    awaitClose { auth.removeAuthStateListener(listener) }
  }
      .distinctUntilChanged()

  /**
   * Reauthenticates the signed-in Firebase user rather than signing in with [credential]: the SDK
   * refuses it on the device unless the account it authenticated is the one signed in, and opens no
   * session either way, so another Google account can neither take over the session nor stand in
   * for the signed-in one. The session is read again afterwards and has to be the same one, since
   * what this authorizes cannot be taken back.
   */
  override suspend fun reauthenticateWithGoogle(credential: Credential): Result<AuthUser> {
    unsupportedCredentialFailure(credential)?.let {
      return it
    }

    return try {
      val user = auth.currentUser ?: error("No signed-in user to reauthenticate")
      val uid = user.uid
      val idToken = helper.extractIdTokenCredential(credential.data).idToken
      user.reauthenticate(helper.toFirebaseCredential(idToken)).await()
      check(auth.currentUser?.uid == uid) { "The session changed while reauthenticating" }
      Result.success(user.toAuthUser())
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  /**
   * Deletes the signed-in Firebase user, which the SDK follows by ending the session.
   *
   * The session is checked to still be [uid] first: by the time this runs the account's data is
   * already gone, so deleting whoever is signed in now would destroy an account whose data is
   * untouched. Firebase refuses an account it did not authenticate recently, which
   * [reauthenticateWithGoogle] answers.
   */
  override suspend fun deleteAccount(uid: String): Result<Unit> {
    return try {
      val user = auth.currentUser ?: error("No signed-in account to delete")
      check(user.uid == uid) { "The account to delete is not the signed-in one" }
      user.delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: FirebaseAuthRecentLoginRequiredException) {
      Result.failure(RecentLoginRequiredException(e))
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  /**
   * Clears the current Firebase Authentication session, once [sessionWrites] has marked the account
   * whose writes Firestore may still hold. A mark the phone refuses fails the sign-out instead.
   */
  override fun signOut(): Result<Unit> = runCatching {
    auth.currentUser?.uid?.let(sessionWrites::beforeSignOut)
    auth.signOut()
  }

  /** The failure both Google calls answer for a credential that is not a Google ID token. */
  private fun unsupportedCredentialFailure(credential: Credential): Result<Nothing>? =
      if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
        null
      } else {
        Result.failure(IllegalArgumentException("Unsupported Google credential"))
      }
}

/** Maps the Firebase account to the provider-independent [AuthUser]. */
private fun FirebaseUser.toAuthUser() =
    AuthUser(uid = uid, email = email, displayName = displayName)
