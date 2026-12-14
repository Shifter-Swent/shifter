// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Based on Bootcamp authentication material.
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>

package com.swent.shifter.model.authentication

import androidx.credentials.Credential
import kotlinx.coroutines.flow.Flow

/** Defines the authentication operations required by the UI layer. */
interface AuthRepository {
  /** Authenticates the user with a Google credential. */
  suspend fun signInWithGoogle(credential: Credential): Result<AuthUser>

  /** The account of the session restored at launch or opened since, `null` when signed out. */
  fun currentUser(): AuthUser?

  /**
   * The account of the current session, emitted on collection and again whenever a session opens or
   * ends, including when it ends outside the app.
   *
   * An account disabled or deleted on the server is reported once the SDK finds it gone, at its
   * next ID token refresh (within the hour); until then the local session stays.
   */
  val authState: Flow<AuthUser?>

  /**
   * Authenticates the Google account of [credential] again for the user already signed in, which
   * proves they are still the person holding the phone shortly before [deleteAccount].
   *
   * It never opens another session: [credential] is authenticated against the account already
   * signed in, so one picked for another Google account fails instead of signing that account in or
   * standing in for the signed-in one. Without a session there is nobody to reauthenticate, which
   * fails as well.
   *
   * It returns the account it proved, the one signed in when it was called. A caller that goes on
   * to delete takes the account from here rather than reading the session again, so the data it
   * deletes and the [deleteAccount] it ends with are the very account that was just proved.
   *
   * Every failure it answers for comes back as a [Result.failure]: a credential that is not the
   * signed-in account's, one that is no longer valid, or a backend out of reach. The caller may ask
   * for a credential again. A [kotlinx.coroutines.CancellationException] propagates instead, so a
   * caller that gave up is never told the reauthentication failed.
   */
  suspend fun reauthenticateWithGoogle(credential: Credential): Result<AuthUser>

  /**
   * Deletes the authentication account [uid] and ends its session. It cannot be taken back, and it
   * leaves the data the account owns untouched: that data has to be deleted first, since once the
   * account is gone nobody can sign in as it to finish the job.
   *
   * [uid] names the account the caller means to delete and nothing else is ever deleted: a session
   * that is no longer that account, or no session at all, fails the call instead. The account also
   * has to have been authenticated recently, which [reauthenticateWithGoogle] does; once that
   * window has passed the call fails with [RecentLoginRequiredException] and a further attempt
   * needs the same account reauthenticated first.
   *
   * Cancelling only stops the waiting: a deletion already sent may still go through, so a caller
   * that must not lose the outcome runs it where cancellation cannot reach it.
   */
  suspend fun deleteAccount(uid: String): Result<Unit>

  /**
   * Signs out the current user. It fails, and the user stays signed in, when the phone could not
   * remember that Firestore may still hold writes of theirs (#999).
   */
  fun signOut(): Result<Unit>
}
