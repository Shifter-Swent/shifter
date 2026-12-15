// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.user

import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.firestore.invalidField
import com.swent.shifter.model.firestore.listen
import com.swent.shifter.model.firestore.optionalBoolean
import com.swent.shifter.model.firestore.optionalInstant
import com.swent.shifter.model.firestore.optionalString
import com.swent.shifter.model.firestore.requireBoolean
import com.swent.shifter.model.firestore.requireString
import com.swent.shifter.model.location.LiveLocationSchema
import com.swent.shifter.model.location.LiveLocationTarget
import com.swent.shifter.model.notification.NotificationKind
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamSchema
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.tasks.await

const val USERS_COLLECTION = "users"

const val PUBLIC_PROFILES_COLLECTION = "publicProfiles"

/** What the administrative cleanup still has to remove for a deleted account. */
const val DELETION_REQUESTS_COLLECTION = "deletionRequests"

/** The name the rules fix for a deletion tombstone, which the uid keeps instead of its own. */
const val DELETED_NAME = "Deleted user"

/** Names this entity in the failure a malformed document raises. */
private const val ENTITY = "User"

private const val PUBLIC_PROFILE_ENTITY = "PublicProfile"

/**
 * [UserRepository] backed by the Firestore collections `users/{uid}`, which only its owner reads,
 * and `publicProfiles/{uid}`, which any signed-in user may read one at a time.
 */
class UserRepositoryFirestore(private val db: FirebaseFirestore) : UserRepository {

  override suspend fun getUser(uid: String): User? = translatingErrors {
    db.collection(USERS_COLLECTION)
        .document(uid)
        .get()
        .await()
        .takeIf { it.exists() }
        ?.let { userFromFirestoreOrThrow(it) }
  }

  override suspend fun getOrCreateUser(
      uid: String,
      displayName: String,
      email: String,
      acceptedTermsVersion: String?,
      mode: UserMode?,
  ): User = translatingErrors {
    val ref = db.collection(USERS_COLLECTION).document(uid)
    val publicRef = db.collection(PUBLIC_PROFILES_COLLECTION).document(uid)
    // A transaction makes check-then-create atomic, so concurrent sign-ins cannot both create.
    // It returns the profile, or why the stored one could not be mapped.
    val profile =
        db.runTransaction { transaction ->
              // A transaction reads everything before it writes.
              val stored = transaction.get(ref).takeIf { it.exists() }
              val publicProfile = transaction.get(publicRef)
              val hasPublicProfile = publicProfile.exists()
              // Guarded around this pure read alone, as the stored profile is: a malformed flag is
              // a schema problem, reported as one rather than thrown raw. An IllegalStateException
              // caught around an await() could be a coroutine cancellation instead.
              val deleted =
                  try {
                    publicProfile.optionalBoolean(PUBLIC_PROFILE_ENTITY, DELETED)
                  } catch (e: IllegalStateException) {
                    return@runTransaction Result.failure<User>(e)
                  }
              if (deleted == true) {
                // The account is being deleted: the rules refuse a profile again, and signing in
                // must not turn it into a new one. The caller offers to finish the deletion.
                Result.failure(UserRepositoryException.DeletionInProgress())
              } else if (stored == null) {
                Result.success(
                    transaction.createUser(
                        ref,
                        publicRef,
                        User(
                            uid = uid,
                            displayName = displayName,
                            email = email,
                            mode = mode,
                            acceptedTermsVersion = acceptedTermsVersion,
                        ),
                        hasPublicProfile,
                    )
                )
              } else {
                transaction.completeStoredUser(
                    ref,
                    publicRef,
                    stored,
                    hasPublicProfile,
                    mode,
                    acceptedTermsVersion,
                )
              }
            }
            .await()
    profile.getOrElse {
      throw it as? UserRepositoryException ?: UserRepositoryException.Unknown(it)
    }
  }

  /**
   * Writes the profile of a first sign-in for [user] at [ref], and its public profile at
   * [publicRef] unless [hasPublicProfile].
   */
  private fun Transaction.createUser(
      ref: DocumentReference,
      publicRef: DocumentReference,
      user: User,
      hasPublicProfile: Boolean,
  ): User {
    set(ref, newUserFields(user.displayName, user.email, user.acceptedTermsVersion, user.mode))
    if (!hasPublicProfile) set(publicRef, publicProfileFields(user.displayName))
    return user
  }

  /**
   * Maps the [stored] profile at [ref], then gives it what it lacks: its public profile at
   * [publicRef] unless [hasPublicProfile], and the [mode] of this sign-in if it has none. It also
   * takes the [acceptedTermsVersion] just accepted, when given. Returns the profile, or why the
   * stored one could not be mapped.
   */
  private fun Transaction.completeStoredUser(
      ref: DocumentReference,
      publicRef: DocumentReference,
      stored: DocumentSnapshot,
      hasPublicProfile: Boolean,
      mode: UserMode?,
      acceptedTermsVersion: String?,
  ): Result<User> {
    // Mapped before writing anything: a malformed profile gets neither a mode nor a public
    // profile, so a sign-in that fails leaves nothing behind. Only this pure call is guarded, as an
    // IllegalStateException caught around an await() could be a coroutine cancellation.
    val user =
        try {
          userFromFirestore(stored)
        } catch (e: IllegalStateException) {
          return Result.failure(e)
        }
    // The rules require the public name to be the private one.
    if (!hasPublicProfile) set(publicRef, publicProfileFields(user.displayName))
    // A profile from before modes takes the mode of this sign-in. One already set, even unknown to
    // this version, is never overwritten at sign-in.
    val newMode = mode?.takeIf { stored.get(MODE) == null }
    // A single update, which the rules accept with both.
    val changes =
        listOfNotNull(newMode?.let { MODE to it.name }) +
            acceptedTermsFields(acceptedTermsVersion).toList()
    if (changes.isNotEmpty()) update(ref, changes.toMap())
    return Result.success(
        user.copy(
            mode = newMode ?: user.mode,
            acceptedTermsVersion = acceptedTermsVersion ?: user.acceptedTermsVersion,
        )
    )
  }

  override suspend fun setMode(uid: String, mode: UserMode): Unit = translatingErrors {
    // An update, not a set: the rules refuse it when there is no profile, rather than creating one.
    db.collection(USERS_COLLECTION).document(uid).update(MODE, mode.name).await()
  }

  override suspend fun acceptTerms(uid: String, version: String): Unit = translatingErrors {
    // The date is the server's, as the rules require: the device's clock could be anything. An
    // update, not a set: the rules refuse it when there is no profile, rather than creating one.
    db.collection(USERS_COLLECTION)
        .document(uid)
        .update(ACCEPTED_TERMS_VERSION, version, TERMS_ACCEPTED_AT, FieldValue.serverTimestamp())
        .await()
  }

  override suspend fun setLocationSharing(
      uid: String,
      enabled: Boolean,
      sharedIn: Collection<Team>,
  ): Unit = translatingErrors {
    val batch = db.batch()
    // An update, not a set: the rules refuse it when there is no profile, rather than creating one.
    batch.update(db.collection(USERS_COLLECTION).document(uid), LOCATION_SHARING_ENABLED, enabled)
    if (!enabled) {
      sharedIn.forEach { batch.delete(liveLocationOf(it.eventId, it.id, uid)) }
      eventsOrganizedBy(uid).forEach {
        batch.delete(liveLocationOf(it, LiveLocationTarget.STAFF_CHANNEL, uid))
      }
    }
    batch.commit().await()
  }

  /**
   * The ids of the events [uid] organizes, whose staff channel holds their position (#889), read
   * from the cache only: a read from the server could wait for the network before the batch is even
   * queued, and the caller's timeout would then drop the change. An event never loaded on this
   * device is therefore missed: the publisher removes that position at its next session.
   */
  private suspend fun eventsOrganizedBy(uid: String): List<String> =
      db.collection(EventSchema.COLLECTION)
          .whereEqualTo(EventSchema.ORGANIZER_ID, uid)
          .get(Source.CACHE)
          .await()
          .documents
          .map { it.id }

  /**
   * Where [uid] last shared their position in the team [teamId] of [eventId], or in its staff
   * channel. Only the path is taken from the schemas, as in the team repository: this one does not
   * depend on the live location one.
   */
  private fun liveLocationOf(eventId: String, teamId: String, uid: String) =
      db.collection(EventSchema.COLLECTION)
          .document(eventId)
          .collection(TeamSchema.COLLECTION)
          .document(teamId)
          .collection(LiveLocationSchema.COLLECTION)
          .document(uid)

  /**
   * Listens to `users/{uid}`, so a publishing session follows the consent without polling.
   *
   * Firestore delivers a local write to this listener before the server confirms it (the snapshot
   * then carries `hasPendingWrites`), so turning sharing off through [setLocationSharing] stops GPS
   * at once even while that batch is still queued offline, without waiting for the call to return.
   *
   * The first snapshot is the current value, so the flow emits nothing before the setting is known:
   * no placeholder `false` that would delete a valid position, nor a `true` that would authorize
   * GPS too early. A document that does not exist reads as `false`, consent being opt-in.
   * [distinctUntilChanged] suppresses duplicate consent values: the listener fires on any change to
   * `users/{uid}`, so editing another field such as `mode` (#436) re-delivers the unchanged
   * boolean, which is dropped rather than forwarded as a spurious change. The listener does not
   * request `MetadataChanges.INCLUDE`, so it receives no metadata-only acknowledgement snapshots to
   * filter.
   *
   * A listener error ends the flow with a [UserRepositoryException]; a malformed profile ends it
   * with [UserRepositoryException.Unknown]. The flow never goes quiet on the last value read, so a
   * lost observation cannot keep authorizing GPS; the caller decides what to do with the failure.
   */
  override fun observeLocationSharing(uid: String): Flow<Boolean> =
      db.collection(USERS_COLLECTION)
          .document(uid)
          .listen(::toRepositoryException, UserRepositoryException::Unknown) { snapshot ->
            snapshot.exists() && snapshot.requireBoolean(ENTITY, LOCATION_SHARING_ENABLED)
          }
          .distinctUntilChanged()

  override suspend fun setNotificationEnabled(
      uid: String,
      kind: NotificationKind,
      enabled: Boolean,
  ): Unit = translatingErrors {
    // An update of the one key, not of the whole map: a choice made on another phone for another
    // kind is kept. An update, not a set: the rules refuse it when there is no profile.
    db.collection(USERS_COLLECTION)
        .document(uid)
        .update(FieldPath.of(NOTIFICATION_SETTINGS, kind.name), enabled)
        .await()
  }

  /**
   * Listens to `users/{uid}`, as [observeLocationSharing] does: the first snapshot is the current
   * value, a local write is delivered before the server confirms it, and a listener error or a
   * malformed field ends the flow with a [UserRepositoryException]. [distinctUntilChanged] drops
   * the unchanged sets the listener re-delivers when another field of the profile changes.
   *
   * A document that does not exist reads as no kind turned off, but only once the server says so.
   * Offline, without a cached copy of the profile, Firestore delivers a snapshot from the cache
   * that only means "unknown": reading it as "every kind on" would show kinds the user turned off,
   * so it is skipped and the flow waits for the server. The listener asks for metadata changes
   * ([MetadataChanges.INCLUDE]) because the server confirming that the profile is still missing
   * changes no data, only `isFromCache`: without them, that answer would never be delivered and the
   * flow would stay silent.
   */
  override fun observeDisabledNotifications(uid: String): Flow<Set<NotificationKind>> =
      db.collection(USERS_COLLECTION)
          .document(uid)
          .listen(
              ::toRepositoryException,
              UserRepositoryException::Unknown,
              includeMetadataChanges = true,
          ) { snapshot ->
            when {
              // Only the cache answering: unknown, so nothing is emitted until the server says.
              !snapshot.exists() && snapshot.metadata.isFromCache -> null
              !snapshot.exists() -> emptySet()
              else -> disabledNotificationsFrom(snapshot)
            }
          }
          .distinctUntilChanged()

  override suspend fun getPublicProfile(uid: String): PublicProfile? = translatingErrors {
    db.collection(PUBLIC_PROFILES_COLLECTION)
        .document(uid)
        .get()
        .await()
        .takeIf { it.exists() }
        ?.let { publicProfileFromFirestoreOrThrow(it) }
  }

  override suspend fun hasCachedDeletionTombstone(uid: String): Boolean =
      try {
        profileOf(PUBLIC_PROFILES_COLLECTION, uid).get(Source.CACHE).await().getBoolean(DELETED) ==
            true
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // Nothing held for this account, which is not knowing rather than knowing it is whole.
        false
      }

  override suspend fun cachedDeletionTombstones(): Set<String> = translatingErrors {
    db.collection(PUBLIC_PROFILES_COLLECTION)
        .whereEqualTo(DELETED, true)
        .get(Source.CACHE)
        .await()
        .documents
        .map { it.id }
        .toSet()
  }

  override suspend fun hasDeletionTombstone(uid: String): Boolean = translatingErrors {
    // Settled before the read: Source.SERVER still merges this device's unconfirmed writes, so a
    // commit still queued would read as a tombstone the backend may never have seen.
    db.waitForPendingWrites().await()
    val profile = profileOf(PUBLIC_PROFILES_COLLECTION, uid).get(Source.SERVER).await()
    profile.getBoolean(DELETED) == true
  }

  override suspend fun deleteAccountData(uid: String): Unit = translatingErrors {
    val profile = profileOf(USERS_COLLECTION, uid)
    db.batch()
        .delete(profile)
        .set(
            db.collection(PUBLIC_PROFILES_COLLECTION).document(uid),
            mapOf(DISPLAY_NAME to DELETED_NAME, DELETED to true),
        )
        .set(
            db.collection(DELETION_REQUESTS_COLLECTION).document(uid),
            mapOf(REQUESTED_AT to FieldValue.serverTimestamp()),
        )
        .commit()
        .await()
  }

  /**
   * The document of [uid] in [collection]. An id no user can have is not a Firestore error, and
   * translatingErrors would let it through raw, as the deletion does not. A '/' is refused here
   * rather than by document(), which takes an even number of segments as another user's document.
   */
  private fun profileOf(collection: String, uid: String): DocumentReference =
      try {
        require('/' !in uid) { "A user id holds no '/': '$uid'" }
        db.collection(collection).document(uid)
      } catch (e: IllegalArgumentException) {
        throw UserRepositoryException.Unknown(e)
      }

  companion object {
    const val DISPLAY_NAME = "displayName"
    const val EMAIL = "email"
    const val LOCATION_SHARING_ENABLED = "locationSharingEnabled"
    const val CREATED_AT = "createdAt"
    const val MODE = "mode"
    const val NOTIFICATION_SETTINGS = "notificationSettings"
    const val DELETED = "deleted"
    const val REQUESTED_AT = "requestedAt"
    const val ACCEPTED_TERMS_VERSION = "acceptedTermsVersion"
    const val TERMS_ACCEPTED_AT = "termsAcceptedAt"

    /**
     * Fields of a newly created profile, with the [acceptedTermsVersion] and [mode] when given.
     * Location sharing starts disabled until opt-in.
     */
    fun newUserFields(
        displayName: String,
        email: String,
        acceptedTermsVersion: String?,
        mode: UserMode? = null,
    ): Map<String, Any> =
        mapOf(
            DISPLAY_NAME to displayName,
            EMAIL to email,
            LOCATION_SHARING_ENABLED to false,
            CREATED_AT to FieldValue.serverTimestamp(),
        ) + listOfNotNull(mode?.let { MODE to it.name }) + acceptedTermsFields(acceptedTermsVersion)

    /**
     * Fields of an acceptance of [version] of the terms, none when `null`. The date is the
     * server's, as the rules require: the device's clock could be anything.
     */
    private fun acceptedTermsFields(version: String?): Map<String, Any> =
        if (version == null) emptyMap()
        else
            mapOf(
                ACCEPTED_TERMS_VERSION to version,
                TERMS_ACCEPTED_AT to FieldValue.serverTimestamp(),
            )

    /** Fields of a public profile: only what any signed-in user may see. */
    fun publicProfileFields(displayName: String): Map<String, Any> =
        mapOf(DISPLAY_NAME to displayName)

    /**
     * Maps a `publicProfiles/{uid}` document to a [PublicProfile], taking its uid from the document
     * id. Throws [IllegalStateException] when the name is missing or not a string.
     */
    fun publicProfileFromFirestore(snapshot: DocumentSnapshot): PublicProfile =
        PublicProfile(
            uid = snapshot.id,
            displayName = snapshot.requireString(PUBLIC_PROFILE_ENTITY, DISPLAY_NAME),
            deleted = snapshot.optionalBoolean(PUBLIC_PROFILE_ENTITY, DELETED) ?: false,
        )

    /**
     * Maps a `users/{uid}` document to a [User], taking [User.uid] from the document id.
     *
     * Throws [IllegalStateException] when a field is missing or has an unexpected type, like the
     * other mappers: a malformed profile is a schema problem, not an empty one. Only
     * [User.createdAt] may be absent, while the server timestamp is still pending, [User.mode],
     * until the user chooses it, and [User.acceptedTermsVersion], until the user accepts the terms.
     * A mode this version does not know, added by a later one, is read as `null` rather than
     * failing the whole profile, so an older install can still sign in.
     */
    fun userFromFirestore(snapshot: DocumentSnapshot): User =
        User(
            uid = snapshot.id,
            displayName = snapshot.requireString(ENTITY, DISPLAY_NAME),
            email = snapshot.requireString(ENTITY, EMAIL),
            locationSharingEnabled = snapshot.requireBoolean(ENTITY, LOCATION_SHARING_ENABLED),
            createdAt = snapshot.optionalInstant(ENTITY, CREATED_AT),
            mode =
                snapshot.optionalString(ENTITY, MODE)?.let { name ->
                  UserMode.entries.firstOrNull { it.name == name }
                },
            acceptedTermsVersion = snapshot.optionalString(ENTITY, ACCEPTED_TERMS_VERSION),
        )

    /**
     * The kinds [snapshot] turns off. [NOTIFICATION_SETTINGS] maps the name of a kind to whether it
     * is on, and a missing map or kind is on. A name this version does not know, added by a later
     * one, is skipped, as for [User.mode], so an older install still reads the others.
     *
     * Throws [IllegalStateException] when the field is not a map, or when a kind this version knows
     * is not a boolean: a malformed choice is a schema problem, not "on".
     */
    private fun disabledNotificationsFrom(snapshot: DocumentSnapshot): Set<NotificationKind> {
      val settings = snapshot.get(NOTIFICATION_SETTINGS) ?: return emptySet()
      if (settings !is Map<*, *>) snapshot.invalidField(ENTITY, NOTIFICATION_SETTINGS)
      return NotificationKind.entries.filterTo(mutableSetOf()) { kind ->
        val enabled = settings[kind.name] ?: return@filterTo false
        if (enabled !is Boolean) snapshot.invalidField(ENTITY, "$NOTIFICATION_SETTINGS.$kind")
        !enabled
      }
    }

    /** Translates a Firestore error into the [UserRepositoryException] callers handle. */
    internal fun toRepositoryException(e: FirebaseFirestoreException): UserRepositoryException =
        when (e.code) {
          Code.PERMISSION_DENIED,
          Code.UNAUTHENTICATED -> UserRepositoryException.PermissionDenied(e)
          Code.UNAVAILABLE,
          Code.DEADLINE_EXCEEDED -> UserRepositoryException.Unavailable(e)
          else -> UserRepositoryException.Unknown(e)
        }

    private inline fun <T> translatingErrors(block: () -> T): T =
        try {
          block()
        } catch (e: FirebaseFirestoreException) {
          throw toRepositoryException(e)
        }

    /**
     * Maps a stored profile, reporting one that does not match the schema as
     * [UserRepositoryException.Unknown]. The [IllegalStateException] is only caught around this
     * pure call: catching it around an `await()` would also swallow coroutine cancellation, a
     * subclass of it.
     */
    private fun userFromFirestoreOrThrow(snapshot: DocumentSnapshot): User =
        try {
          userFromFirestore(snapshot)
        } catch (e: IllegalStateException) {
          throw UserRepositoryException.Unknown(e)
        }

    /** Like [userFromFirestoreOrThrow], for a public profile. */
    private fun publicProfileFromFirestoreOrThrow(snapshot: DocumentSnapshot): PublicProfile =
        try {
          publicProfileFromFirestore(snapshot)
        } catch (e: IllegalStateException) {
          throw UserRepositoryException.Unknown(e)
        }
  }
}
