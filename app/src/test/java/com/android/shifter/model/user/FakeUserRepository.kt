// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.user

import com.swent.shifter.model.notification.NotificationKind
import com.swent.shifter.model.team.Team
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update

/**
 * In-memory [UserRepository] for ViewModel unit tests. Set [failure] to make every call throw it.
 *
 * Every user in [users] has a public profile with their name, as after signing in.
 *
 * [observeLocationSharing] is live: a test changes the consent with [setLocationSharing] and the
 * flow emits the new value, as a snapshot listener would, or set [observeFailure] to make it fail
 * like a lost observation. [observeDisabledNotifications] is live in the same way, with
 * [setNotificationEnabled] and [observeNotificationsFailure].
 */
class FakeUserRepository(initialUsers: List<User> = emptyList()) : UserRepository {

  val users: MutableMap<String, User> = initialUsers.associateBy { it.uid }.toMutableMap()

  /** The accounts [deleteAccountData] left a tombstone for. */
  private val deleted = mutableSetOf<String>()

  var failure: Exception? = null

  /** When set, only [getOrCreateUser] fails with it, as the one call that reads the tombstone. */
  var getOrCreateFailure: Exception? = null

  /** When set, [observeLocationSharing] fails with it, to test the fail-safe. */
  var observeFailure: UserRepositoryException? = null

  /** Per-user consent streams, so [observeLocationSharing] reflects [setLocationSharing] live. */
  private val consentFlows = mutableMapOf<String, MutableStateFlow<Boolean>>()

  private fun consentFlow(uid: String): MutableStateFlow<Boolean> =
      consentFlows.getOrPut(uid) { MutableStateFlow(users[uid]?.locationSharingEnabled ?: false) }

  override suspend fun getUser(uid: String): User? {
    failure?.let { throw it }
    return users[uid]
  }

  override suspend fun getOrCreateUser(
      uid: String,
      displayName: String,
      email: String,
      acceptedTermsVersion: String?,
      mode: UserMode?,
  ): User {
    failure?.let { throw it }
    getOrCreateFailure?.let { throw it }
    if (uid in deleted) throw UserRepositoryException.DeletionInProgress()
    // Like the rules, which refuse a new profile without the terms accepted.
    if (uid !in users && acceptedTermsVersion == null) {
      throw UserRepositoryException.PermissionDenied()
    }
    val user =
        users[uid]
            ?: User(uid = uid, displayName = displayName, email = email, createdAt = Instant.now())
    // Like the real repository, a mode already set is never replaced at sign-in.
    return user
        .copy(
            mode = user.mode ?: mode,
            acceptedTermsVersion = acceptedTermsVersion ?: user.acceptedTermsVersion,
        )
        .also { users[uid] = it }
  }

  /** Like the rules, refuses a uid with no profile. */
  override suspend fun setMode(uid: String, mode: UserMode) {
    failure?.let { throw it }
    val user = users[uid] ?: throw UserRepositoryException.PermissionDenied()
    users[uid] = user.copy(mode = mode)
  }

  /** Like the rules, refuses a uid with no profile. */
  override suspend fun acceptTerms(uid: String, version: String) {
    failure?.let { throw it }
    val user = users[uid] ?: throw UserRepositoryException.PermissionDenied()
    users[uid] = user.copy(acceptedTermsVersion = version)
    unconfirmedWrite?.await()
  }

  /** The teams whose position the last [setLocationSharing] turning sharing off deleted. */
  var positionsRemovedFrom: List<Team> = emptyList()

  /**
   * When set, [setLocationSharing], [setNotificationEnabled] and [acceptTerms] wait for it after
   * saving, as Firestore does offline. Completed with a [UserRepositoryException], it is the server
   * refusing the write once online.
   */
  var unconfirmedWrite: CompletableDeferred<Unit>? = null

  /** Like the rules, refuses a uid with no profile. */
  override suspend fun setLocationSharing(
      uid: String,
      enabled: Boolean,
      sharedIn: Collection<Team>,
  ) {
    failure?.let { throw it }
    val user = users[uid] ?: throw UserRepositoryException.PermissionDenied()
    users[uid] = user.copy(locationSharingEnabled = enabled)
    if (!enabled) positionsRemovedFrom = sharedIn.toList()
    consentFlow(uid).value = enabled
    unconfirmedWrite?.await()
  }

  override fun observeLocationSharing(uid: String): Flow<Boolean> = flow {
    observeFailure?.let { throw it }
    emitAll(consentFlow(uid))
  }

  /** When set, [observeDisabledNotifications] fails with it, like a lost observation. */
  var observeNotificationsFailure: UserRepositoryException? = null

  /** Per-user streams of the kinds turned off, so the flow reflects [setNotificationEnabled]. */
  private val disabledNotificationFlows =
      mutableMapOf<String, MutableStateFlow<Set<NotificationKind>>>()

  private fun disabledNotificationsFlow(uid: String): MutableStateFlow<Set<NotificationKind>> =
      disabledNotificationFlows.getOrPut(uid) { MutableStateFlow(emptySet()) }

  /**
   * The server's answers to the next [setNotificationEnabled] calls, one per write and in order,
   * taken before [unconfirmedWrite].
   */
  val notificationWriteAnswers = ArrayDeque<CompletableDeferred<Unit>>()

  /**
   * Like the rules, refuses a uid with no profile. Like Firestore, applies the change on the device
   * at once, and undoes it when its answer, from [notificationWriteAnswers] or [unconfirmedWrite],
   * says the server refused it.
   */
  override suspend fun setNotificationEnabled(
      uid: String,
      kind: NotificationKind,
      enabled: Boolean,
  ) {
    failure?.let { throw it }
    if (uid !in users) throw UserRepositoryException.PermissionDenied()
    val answer = notificationWriteAnswers.removeFirstOrNull() ?: unconfirmedWrite
    val choices = disabledNotificationsFlow(uid)
    val wasDisabled = kind in choices.value
    choices.update { if (enabled) it - kind else it + kind }
    try {
      answer?.await()
    } catch (e: UserRepositoryException) {
      choices.update { if (wasDisabled) it + kind else it - kind }
      throw e
    }
  }

  override fun observeDisabledNotifications(uid: String): Flow<Set<NotificationKind>> = flow {
    observeNotificationsFailure?.let { throw it }
    emitAll(disabledNotificationsFlow(uid))
  }

  /** What this phone holds, which [failure] never touches: a cache needs no network. */
  override suspend fun hasCachedDeletionTombstone(uid: String): Boolean = uid in deleted

  /** When set, [cachedDeletionTombstones] fails with it, as a cache that cannot be read. */
  var cachedTombstonesFailure: Exception? = null

  override suspend fun cachedDeletionTombstones(): Set<String> {
    cachedTombstonesFailure?.let { throw it }
    return deleted.toSet()
  }

  override suspend fun getPublicProfile(uid: String): PublicProfile? {
    failure?.let { throw it }
    if (uid in deleted) return PublicProfile(uid, DELETED_NAME, deleted = true)
    return users[uid]?.let { PublicProfile(it.uid, it.displayName) }
  }

  override suspend fun deleteAccountData(uid: String) {
    failure?.let { throw it }
    // Like the rules, which require the private profile the commit deletes to be there: a uid
    // already deleted no longer has one, so this refuses a second deletion as well.
    if (uid !in users) throw UserRepositoryException.PermissionDenied()
    users -= uid
    deleted += uid
  }
}
