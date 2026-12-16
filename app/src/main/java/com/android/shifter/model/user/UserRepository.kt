// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.user

import com.swent.shifter.model.notification.NotificationKind
import com.swent.shifter.model.team.Team
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow

/**
 * Access to user profiles. ViewModels depend on this interface, never on an implementation.
 *
 * Every method throws a [UserRepositoryException] when the operation fails.
 */
interface UserRepository {

  /** Returns the profile of [uid], or `null` if it does not exist. */
  suspend fun getUser(uid: String): User?

  /**
   * Returns the profile of [uid], creating it first if it does not exist yet. Call it after every
   * successful sign-in: an existing profile is returned and never overwritten, apart from [mode]
   * and [acceptedTermsVersion] below.
   *
   * Its [PublicProfile] is created at the same time, with the same name, when it is missing: also
   * for a profile created before public profiles existed.
   *
   * [mode] is the mode of the sign-in screen used. It is saved on a new profile, and on an existing
   * one without a mode, but never replaces a mode already set: only [setMode] changes it. When
   * `null`, the mode is left as it is.
   *
   * [acceptedTermsVersion] is the version of the terms the user has just accepted, saved with the
   * server's date in the same transaction as the profile, so a profile never exists without it: the
   * rules refuse a new profile without an acceptance. On an existing profile it replaces the one
   * stored, as [acceptTerms] does. When `null`, as at sign-in, an existing profile keeps its
   * acceptance, and none is created: the call throws [UserRepositoryException.PermissionDenied].
   *
   * A newly created profile has [User.createdAt] set to `null`, since the server sets the date.
   *
   * @throws UserRepositoryException.DeletionInProgress when the account started being deleted: the
   *   public profile is a tombstone, so no profile is written and the account is not taken for a
   *   new one.
   */
  suspend fun getOrCreateUser(
      uid: String,
      displayName: String,
      email: String,
      acceptedTermsVersion: String?,
      mode: UserMode? = null,
  ): User

  /**
   * Sets [mode] as how [uid] uses Shifter, replacing the current one, on a profile created by
   * [getOrCreateUser]. Throws [UserRepositoryException.PermissionDenied] when there is no profile.
   *
   * Offline, the mode is saved locally at once, where [getUser] reads it, but the call only returns
   * once the device reconnects: a caller should not wait for it, or stop waiting after a timeout,
   * as for the other offline writes.
   */
  suspend fun setMode(uid: String, mode: UserMode)

  /**
   * Records that [uid] accepted [version] of the terms of use and the privacy policy, with the
   * server's date, on a profile created by [getOrCreateUser]. Accepting again, for instance after a
   * new version, replaces both. Throws [UserRepositoryException.PermissionDenied] when there is no
   * profile.
   *
   * Offline, the acceptance is saved locally at once but the call only returns once the device
   * reconnects: a caller should stop waiting after a timeout, as for [setMode].
   */
  suspend fun acceptTerms(uid: String, version: String)

  /**
   * Turns [uid]'s consent to share their location with their teams on or off, on a profile created
   * by [getOrCreateUser]. Throws [UserRepositoryException.PermissionDenied] when there is no
   * profile.
   *
   * Turning it off also deletes the position [uid] shared in each team of [sharedIn], **in the same
   * commit**: the rules let the team read a position until it is deleted, whatever the consent
   * says, so the team stops seeing it exactly when the server receives the new setting, and never
   * sees one without the other. The position [uid] shared as an organizer, in the staff channel of
   * each event they organize (#889), is deleted in that commit too: it is in no team. [sharedIn] is
   * ignored when turning it on.
   *
   * Offline, the change is queued and sent as a whole when the device reconnects, also if the app
   * is closed meanwhile; until then the team still sees the last position. It is visible at once on
   * this device only if the profile is already cached, for instance read with [getUser]: without a
   * local copy, there is nothing to apply it to until the server answers. The call only returns
   * once the server has it, so a caller should stop waiting after a timeout, as for [setMode].
   */
  suspend fun setLocationSharing(uid: String, enabled: Boolean, sharedIn: Collection<Team>)

  /**
   * Emits [uid]'s current [locationSharingEnabled][User.locationSharingEnabled] consent, then again
   * each time it changes, so a live-location session stops collecting GPS as soon as the volunteer
   * turns sharing off.
   *
   * It is the reactive counterpart of the one-shot [getUser], for the one field a publishing
   * session must follow while it runs. Only the signed-in user may observe their own profile, as
   * for [getUser].
   *
   * The contract a publisher relies on:
   * - **No placeholder while it loads.** The flow emits nothing until the first value is known, so
   *   it never reports a default `false` that would delete a valid position, nor a `true` that
   *   would authorize GPS before the real setting is read. A profile that does not exist yet reads
   *   as `false`, consent being opt-in.
   * - **Local writes first.** An implementation backed by a snapshot listener emits a change the
   *   moment it is written on this device, before the server confirms it, so turning sharing off
   *   stops GPS at once even while the write is still queued offline. It does **not** wait for
   *   [setLocationSharing] to return.
   * - **A failure is reported, never swallowed into a stale `true`.** The flow fails with a
   *   [UserRepositoryException] when the observation cannot continue, rather than going quiet on
   *   the last value read: the caller decides what a lost observation means, and must not let it
   *   keep authorizing GPS. See `sharingConsent` for the fail-safe the app applies.
   */
  fun observeLocationSharing(uid: String): Flow<Boolean>

  /**
   * Turns notifications of [kind] on or off for [uid], on a profile created by [getOrCreateUser].
   * Only [kind] changes: a choice made at the same time on another phone for another kind is kept.
   * Throws [UserRepositoryException.PermissionDenied] when there is no profile.
   *
   * The choice lives on the profile, so it follows the user to another phone. Offline, it is queued
   * and sent when the device reconnects. It is visible at once on this device, to
   * [observeDisabledNotifications], only if the profile is already cached, for instance read with
   * [getUser] or observed: without a local copy, there is nothing to apply it to until the server
   * answers. The call only returns once the server has it, so a caller should stop waiting after a
   * timeout, as for [setMode].
   */
  suspend fun setNotificationEnabled(uid: String, kind: NotificationKind, enabled: Boolean)

  /**
   * Emits the kinds of notifications [uid] turned off, then again each time they change. Every kind
   * is on until turned off with [setNotificationEnabled], so a profile that has never changed one,
   * or that the server says does not exist, emits an empty set. Only the signed-in user may observe
   * their own profile, as for [getUser].
   *
   * As for [observeLocationSharing], the flow emits nothing until the profile is read, emits a
   * change made on this device at once, before the server confirms it, and fails with a
   * [UserRepositoryException] when the observation cannot continue, rather than going quiet on the
   * last value read. Offline, a profile this device has never cached is not read yet: the flow
   * emits nothing until the device reconnects, rather than "every kind on". It backs
   * `NotificationPreferences`.
   */
  fun observeDisabledNotifications(uid: String): Flow<Set<NotificationKind>>

  /**
   * Returns the public profile of [uid], or `null` if it does not exist yet. Unlike [getUser], it
   * works for any user, not only the signed-in one: it is how other people's names are shown. It
   * may answer from the phone's cache, and shows a write of this device the backend has not
   * confirmed.
   */
  suspend fun getPublicProfile(uid: String): PublicProfile?

  /**
   * Whether [uid]'s public profile is a deletion tombstone, read from the server: an account
   * deletion resumed after an interruption asks this to tell a commit that landed from one that
   * never did, which [getPublicProfile] cannot, since it may answer from the cache and show a
   * commit the backend may never have seen.
   *
   * An implementation that can answer from a cache **must** override it.
   *
   * How it ends offline depends on what this device still holds. With no write of its own waiting,
   * it fails with [UserRepositoryException.Unavailable] as soon as the server cannot be reached.
   * With one waiting (a check-in or a profile edit made offline, a deletion's own commit included)
   * it does not return until the backend has taken that write: until then a tombstone read here
   * could be this device's own unconfirmed commit, the very ambiguity this exists to resolve.
   * Giving a deletion a timeout, or the user a way to cancel it, is therefore the caller's job.
   *
   * @throws UserRepositoryException when the profile cannot be read, an unreachable server
   *   included: with no answer from the server the deletion must not guess.
   */
  suspend fun hasDeletionTombstone(uid: String): Boolean = getPublicProfile(uid)?.deleted == true

  /**
   * Whether [uid]'s public profile is a tombstone according to what this phone already holds, with
   * no network call and no waiting, so a slow read can never let the account in. False means *not
   * known here*, never *not deleted*: the caller reads on before deciding, and there is no default,
   * which would let a new implementation leave the gate open unnoticed.
   */
  suspend fun hasCachedDeletionTombstone(uid: String): Boolean

  /**
   * The accounts whose public profile this phone holds as a deletion tombstone, read from what it
   * already holds, with no network call. A deletion keeps them on the phone before Firestore's
   * cache is cleared, so those accounts stay refused offline afterwards (#999). There is no
   * default, for the reason [hasCachedDeletionTombstone] has none.
   *
   * @throws UserRepositoryException when what the phone holds cannot be read: an empty answer would
   *   let the cache be cleared under accounts still to refuse.
   */
  suspend fun cachedDeletionTombstones(): Set<String>

  /**
   * Starts the deletion of [uid]'s account, who must be the signed-in user: their private profile
   * goes, their public one becomes the tombstone every screen then shows, and the administrative
   * cleanup gets its request. The three are one commit, so none of them lands without the others,
   * and once it has the deletion can no longer be taken back: the account is kept out by
   * [getOrCreateUser], which then reports [UserRepositoryException.DeletionInProgress].
   *
   * It does not empty what hangs under the profile: the inbox and the blocked users go through
   * their own repositories, since the backend does not delete a subcollection with its parent.
   *
   * It needs the network. Offline the call does not return, and the commit is already in
   * Firestore's persisted write queue when the wait starts, so cancelling or timing out the call
   * stops the waiting, not the write: it reaches the backend on reconnect, a later app start
   * included. A caller that resumes a deletion therefore confirms the tombstone from the server,
   * never from [getPublicProfile], which may answer from the cache and already shows a commit the
   * backend may never have seen. [getOrCreateUser] reads it in a transaction and so from the
   * server, but it is not a read: with no tombstone it writes, creating the profile or completing
   * it, so a caller that only wants to know has to live with that or read the tombstone itself.
   *
   * @throws UserRepositoryException.PermissionDenied when the account is already deleted, since a
   *   stored tombstone refuses every later write, or when [uid] is not the signed-in user.
   */
  suspend fun deleteAccountData(uid: String)
}

/**
 * The display names of [userIds], read with one [UserRepository.getPublicProfile] per user, all in
 * parallel: `publicProfiles` cannot be listed, so a single query is not an option.
 *
 * A missing profile or a blank name maps to `null`. A profile that cannot be read
 * ([UserRepositoryException]) leaves its user out of the map without failing the others:
 * `names[id]` is `null` in both cases, and `id !in names` tells a failed read apart.
 */
suspend fun UserRepository.displayNames(userIds: Collection<String>): Map<String, String?> =
    coroutineScope {
      userIds
          .distinct()
          .map { id ->
            async {
              try {
                id to getPublicProfile(id)?.displayName?.takeIf { it.isNotBlank() }
              } catch (e: UserRepositoryException) {
                null
              }
            }
          }
          .awaitAll()
          .filterNotNull()
          .toMap()
    }
