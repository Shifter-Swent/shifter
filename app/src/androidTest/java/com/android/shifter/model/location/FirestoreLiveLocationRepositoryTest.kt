// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.location

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.publicCard
import com.swent.shifter.firebase.setTeam
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.firebase.step
import com.swent.shifter.model.Synced
import com.swent.shifter.model.user.CURRENT_TERMS_VERSION
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [FirestoreLiveLocationRepository] against the emulators, with the real `firestore.rules`.
 * `LiveLocationRulesTest` covers each rule on its own; these tests check what the repository makes
 * of them: the document it writes, what its flow emits, and the errors it throws.
 */
@RunWith(AndroidJUnit4::class)
class FirestoreLiveLocationRepositoryTest {
  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val repository = FirestoreLiveLocationRepository(db, auth)
  private val paths = mutableSetOf<String>()
  private lateinit var organizer: Account
  private lateinit var manager: Account
  private lateinit var volunteer: Account
  private lateinit var otherVolunteer: Account
  private lateinit var eventId: String

  @Before
  fun setUp() = emulatorTest {
    organizer = account()
    manager = account()
    volunteer = account()
    otherVolunteer = account()
    eventId = event()
  }

  @After
  fun cleanUp() = emulatorTest {
    try {
      step("cleanup") { paths.forEach { FirestoreEmulatorAdmin.deleteDocument(it) } }
    } finally {
      auth.signOut()
    }
  }

  @Test
  fun shareLocation_storesTheDocumentTheSchemaDescribes() = emulatorTest {
    signIn(volunteer)

    share(volunteer, GENEVA)

    // Read as the manager, one of those allowed to: the stored fields are the ones the rules
    // validate.
    signIn(manager)
    val stored = locationRef(volunteer).get(Source.SERVER).await()
    assertEquals(setOf("position", "measuredAt"), stored.data?.keys)
    assertEquals(GENEVA.latitude, stored.getDouble("position.latitude"))
    assertEquals(GENEVA.longitude, stored.getDouble("position.longitude"))
    assertEquals(
        Timestamp(MEASURED_AT.epochSecond, MEASURED_AT.nano),
        stored.getTimestamp("measuredAt"),
    )
  }

  /** The other half of the round trip: what the repository reads back out of its own document. */
  @Test
  fun followTeamLocations_mapsThePositionTheTimeAndTheVolunteer() = emulatorTest {
    signIn(volunteer)
    share(volunteer, GENEVA)

    signIn(manager)
    val mapped = repository.followTeamLocations(eventId, TEAM_ID).first().value.single()

    assertEquals(LiveLocation(volunteer.uid, GENEVA, MEASURED_AT), mapped)
  }

  /** What tells the map, offline, that the positions it shows may be out of date (#490). */
  @Test
  fun followTeamLocations_offline_saysTheyComeFromTheCache() = emulatorTest {
    signIn(volunteer)
    share(volunteer, GENEVA)
    signIn(manager)
    val online = repository.followTeamLocations(eventId, TEAM_ID).first { !it.fromCache }
    assertEquals(listOf(volunteer.uid), online.value.map { it.userId })

    db.disableNetwork().await()
    try {
      val offline =
          withTimeout(OFFLINE_TIMEOUT_MILLIS) {
            repository.followTeamLocations(eventId, TEAM_ID).first()
          }

      assertTrue(offline.fromCache)
      assertEquals(listOf(volunteer.uid), offline.value.map { it.userId })
    } finally {
      db.enableNetwork().await()
    }
  }

  @Test
  fun shareLocation_twice_replacesThePositionWithoutDuplicating() = emulatorTest {
    signIn(volunteer)
    share(volunteer, GENEVA)

    share(volunteer, LAUSANNE, LATER)

    signIn(manager)
    val shared = repository.followTeamLocations(eventId, TEAM_ID).first().value
    assertEquals(listOf(LiveLocation(volunteer.uid, LAUSANNE, LATER)), shared)
  }

  @Test
  fun shareLocation_withAnOlderMeasure_throwsPermissionDenied() = emulatorTest {
    signIn(volunteer)
    share(volunteer, LAUSANNE, LATER)

    // The rules refuse a measure older than the stored one, and it reaches the caller as any other
    // refusal does. See LiveLocationRepositoryException.PermissionDenied: a publisher must not read
    // a revoked consent into this, which is why the case is pinned here and not only in the rules.
    assertFailsWith<LiveLocationRepositoryException.PermissionDenied> {
      share(volunteer, GENEVA, MEASURED_AT)
    }
  }

  @Test
  fun removeLocation_deletesThePositionAndCanBeRepeated() = emulatorTest {
    signIn(volunteer)
    share(volunteer, GENEVA)

    repository.removeLocation(eventId, TEAM_ID)
    // Idempotent, as the contract says: neither a second removal nor one by a volunteer who never
    // shared a position fails.
    repository.removeLocation(eventId, TEAM_ID)
    signIn(otherVolunteer)
    repository.removeLocation(eventId, TEAM_ID)

    signIn(manager)
    assertFalse(locationRef(volunteer).get(Source.SERVER).await().exists())
    assertEquals(
        emptyList<LiveLocation>(),
        repository.followTeamLocations(eventId, TEAM_ID).first().value,
    )
  }

  /**
   * Offline, Firestore answers a write only once the server has it, so without the repository's own
   * bound this call would wait for the network to come back (#181) and the publisher of #305 would
   * hang on its first position.
   */
  @Test
  fun shareLocation_whileOffline_failsWithUnavailableRatherThanWaiting() =
      emulatorTest(OFFLINE_TIMEOUT_MILLIS) {
        signIn(volunteer)
        // Registered for cleanup by hand: the write below goes through the repository, but only
        // once the network is back, so `share` cannot be used to register it.
        paths += locationPath(volunteer)

        assertUnavailableWhileOffline("offline share") {
          repository.shareLocation(eventId, TEAM_ID, GENEVA, MEASURED_AT)
        }
      }

  /** The same bound on the call the cleanup of #305 makes, which runs offline just as often. */
  @Test
  fun removeLocation_whileOffline_failsWithUnavailableRatherThanWaiting() =
      emulatorTest(OFFLINE_TIMEOUT_MILLIS) {
        signIn(volunteer)
        share(volunteer, GENEVA)

        assertUnavailableWhileOffline("offline removal") {
          repository.removeLocation(eventId, TEAM_ID)
        }
      }

  @Test
  fun followTeamLocations_emitsEachChangeToTheTeam() = emulatorTest {
    signIn(manager)
    coroutineScope {
      // Without an operator in between, a failure closes the channel rather than this scope.
      val emissions = repository.followTeamLocations(eventId, TEAM_ID).produceIn(this)
      try {
        assertEquals(emptyList<LiveLocation>(), emissions.receive().value)

        // The positions are written through the emulator's admin API: only the volunteers may write
        // them, and signing one in would take the listener's permission to read the collection away
        // from the manager.
        shareAsAdmin(volunteer, GENEVA)
        assertEquals(
            LiveLocation(volunteer.uid, GENEVA, MEASURED_AT),
            emissions.receiveUntil { it.isNotEmpty() }.single(),
        )

        shareAsAdmin(volunteer, LAUSANNE, LATER)
        assertEquals(
            LiveLocation(volunteer.uid, LAUSANNE, LATER),
            emissions.receiveUntil { it.singleOrNull()?.position == LAUSANNE }.single(),
        )

        shareAsAdmin(otherVolunteer, GENEVA)
        assertEquals(
            setOf(volunteer.uid, otherVolunteer.uid),
            emissions.receiveUntil { it.size == 2 }.map { it.userId }.toSet(),
        )

        removeAsAdmin(volunteer)
        assertEquals(otherVolunteer.uid, emissions.receiveUntil { it.size == 1 }.single().userId)
      } finally {
        // Cancelling the collection removes the listener, which `awaitClose` is there for.
        emissions.cancel()
      }
    }
  }

  @Test
  fun shareLocation_inTheStaffChannel_isFollowedByTheEventsManagers() = emulatorTest {
    // A manager as the rules know one: taking part in the event, with a team in the index.
    paths += FirestoreEmulatorAdmin.createParticipants(eventId, listOf(manager.uid))
    val entry = "events/$eventId/managers/${manager.uid}"
    FirestoreEmulatorAdmin.createDocument(entry, mapOf("teamIds" to listOf(TEAM_ID)))
    paths += entry
    signIn(organizer)
    val staff = LiveLocationTarget.STAFF_CHANNEL
    paths += "events/$eventId/teams/$staff/liveLocations/${organizer.uid}"

    repository.shareLocation(eventId, staff, GENEVA, MEASURED_AT)

    signIn(manager)
    val shared = repository.followTeamLocations(eventId, staff).first().value
    assertEquals(listOf(organizer.uid), shared.map { it.userId })
    assertEquals(GENEVA, shared.single().position)
  }

  @Test
  fun shareLocation_withoutTheConsent_throwsPermissionDenied() = emulatorTest {
    setSharing(volunteer, false)

    assertFailsWith<LiveLocationRepositoryException.PermissionDenied> { share(volunteer, GENEVA) }
  }

  @Test
  fun followTeamLocations_byAMemberOrAnOutsider_failsWithPermissionDenied() = emulatorTest {
    // The rules keep the query of the collection to the team's manager and the event's
    // organizer, so a member is refused it as much as an outsider.
    val outsider = account()

    for (user in listOf(volunteer, outsider)) {
      signIn(user)
      assertFailsWith<LiveLocationRepositoryException.PermissionDenied> {
        repository.followTeamLocations(eventId, TEAM_ID).first().value
      }
    }
  }

  /**
   * The end of every event, and of a manager who is replaced: the right to read is lost while the
   * flow is open, and the flow has to end with the refusal rather than go quiet. The screen of a
   * later PR turns it into "sharing has ended" instead of an error.
   *
   * A manager replaced through `setManager` goes back among the members, who do not query the
   * collection, so replacing them would be enough; the team is still rewritten without them, which
   * does not depend on that.
   */
  @Test
  fun followTeamLocations_whenTheManagerIsReplaced_failsWithPermissionDenied() = emulatorTest {
    signIn(manager)
    coroutineScope {
      // Without an operator in between, a failure closes the channel rather than this scope.
      val emissions = repository.followTeamLocations(eventId, TEAM_ID).produceIn(this)
      try {
        // Active before anything is taken away, so the refusal below cannot be the listener never
        // having been allowed in the first place.
        assertEquals(emptyList<LiveLocation>(), emissions.receive().value)

        // Through the admin API so the manager stays signed in: signing the new manager in would
        // take the permission away by itself and prove nothing about the rules.
        replaceManagerAsAdmin(otherVolunteer)
        // A position is written so the listener is certain to be re-evaluated; whether the team
        // changing is enough on its own is not promised.
        shareAsAdmin(volunteer, GENEVA)

        val failure = runCatching { step("denial") { emissions.receiveUntilFailure() } }
        assertTrue(
            "Expected PermissionDenied, got ${failure.exceptionOrNull()}",
            failure.exceptionOrNull() is LiveLocationRepositoryException.PermissionDenied,
        )
      } finally {
        emissions.cancel()
      }
    }
  }

  @Test
  fun observeLocation_byATeammate_emitsThePositionThenNullOnceRemoved() = emulatorTest {
    signIn(volunteer)
    share(volunteer, GENEVA)

    signIn(otherVolunteer)
    coroutineScope {
      val emissions = repository.observeLocation(eventId, TEAM_ID, volunteer.uid).produceIn(this)
      try {
        assertEquals(
            LiveLocation(volunteer.uid, GENEVA, MEASURED_AT),
            step("position") { emissions.receive() },
        )

        removeAsAdmin(volunteer)

        assertEquals(null, step("removal") { emissions.receive() })
      } finally {
        emissions.cancel()
      }
    }
  }

  @Test
  fun observeLocation_ofATeammateWhoSharesNothing_emitsNull() = emulatorTest {
    signIn(otherVolunteer)

    assertEquals(null, repository.observeLocation(eventId, TEAM_ID, volunteer.uid).first())
  }

  @Test
  fun observeLocation_byAnOutsider_failsWithPermissionDenied() = emulatorTest {
    signIn(volunteer)
    share(volunteer, GENEVA)
    signIn(account())

    assertFailsWith<LiveLocationRepositoryException.PermissionDenied> {
      repository.observeLocation(eventId, TEAM_ID, volunteer.uid).first()
    }
  }

  @Test
  fun observeLocation_byATeammateTheVolunteerBlocked_failsWithPermissionDenied() = emulatorTest {
    signIn(volunteer)
    share(volunteer, GENEVA)
    // The teammate reads the position first, so it is in the local cache when the block comes.
    signIn(otherVolunteer)
    assertEquals(
        LiveLocation(volunteer.uid, GENEVA, MEASURED_AT),
        repository.observeLocation(eventId, TEAM_ID, volunteer.uid).first(),
    )
    val blockPath = "users/${volunteer.uid}/blockedUsers/${otherVolunteer.uid}"
    paths += blockPath
    FirestoreEmulatorAdmin.createDocument(blockPath, mapOf("blockedAt" to Timestamp.now()))

    // Reopened, the observation must be refused without first showing the cached position, which
    // the repository never serves.
    assertFailsWith<LiveLocationRepositoryException.PermissionDenied> {
      repository.observeLocation(eventId, TEAM_ID, volunteer.uid).first()
    }
  }

  @Test
  fun followTeamLocations_withAMalformedPosition_failsWithUnknown() = emulatorTest {
    val path = locationPath(volunteer)
    paths += path
    // No client may write any of these: the rules only accept a well-formed position.
    val malformed =
        listOf(
            mapOf("position" to "46.2044,6.1432", "measuredAt" to MEASURED_AT),
            mapOf("position" to mapOf("latitude" to 46.2044), "measuredAt" to MEASURED_AT),
            mapOf(
                "position" to mapOf("latitude" to 91.0, "longitude" to 6.1432),
                "measuredAt" to MEASURED_AT,
            ),
            mapOf("position" to mapOf("latitude" to 46.2044, "longitude" to 6.1432)),
        )
    for (fields in malformed) {
      FirestoreEmulatorAdmin.deleteDocument(path)
      FirestoreEmulatorAdmin.createDocument(path, fields)
      signIn(manager)

      assertFailsWith<LiveLocationRepositoryException.Unknown> {
        repository.followTeamLocations(eventId, TEAM_ID).first().value
      }
    }
  }

  /**
   * Creates an ongoing event of [organizer] with the team [TEAM_ID], led by [manager] with
   * [volunteer] and [otherVolunteer] as members. The period matters: the rules only allow sharing
   * and reading a position while the event is running.
   */
  private suspend fun event(): String {
    signIn(organizer)
    val ref = db.collection("events").document()
    paths += ref.path
    ref.set(
            mapOf(
                "organizerId" to organizer.uid,
                "startAt" to minutesFromNow(-60),
                "endAt" to minutesFromNow(60),
            )
        )
        .await()
    val team = ref.collection("teams").document(TEAM_ID)
    paths += listOf(team.path, team.publicCard().path)
    team.setTeam(
        mapOf(
            "managerId" to manager.uid,
            "memberIds" to listOf(volunteer.uid, otherVolunteer.uid),
        )
    )
    return ref.id
  }

  /**
   * Shares [position] through the repository, which takes the volunteer from the signed-in user:
   * [user] only says whose document to clean up, and must be the one signed in.
   */
  private suspend fun share(
      user: Account,
      position: GeoPosition,
      measuredAt: Instant = MEASURED_AT,
  ) {
    paths += locationPath(user)
    repository.shareLocation(eventId, TEAM_ID, position, measuredAt)
  }

  /** A timestamp [minutes] from now, negative for the past, to place the event's period. */
  private fun minutesFromNow(minutes: Long) = Timestamp(Instant.now().epochSecond + minutes * 60, 0)

  /** Shares [position] for [user] whatever the rules say, replacing the one there, if any. */
  private suspend fun shareAsAdmin(
      user: Account,
      position: GeoPosition,
      measuredAt: Instant = MEASURED_AT,
  ) {
    val path = locationPath(user)
    paths += path
    // A missing document is accepted by the cleanup API, so this doubles as a replacement.
    FirestoreEmulatorAdmin.deleteDocument(path)
    FirestoreEmulatorAdmin.createDocument(
        path,
        mapOf(
            "position" to mapOf("latitude" to position.latitude, "longitude" to position.longitude),
            "measuredAt" to measuredAt,
        ),
    )
  }

  private suspend fun removeAsAdmin(user: Account) =
      FirestoreEmulatorAdmin.deleteDocument(locationPath(user))

  /**
   * Makes [user] the manager of the team and leaves the previous one out of it altogether, whatever
   * the rules say and without touching who is signed in.
   *
   * The rewritten document keeps only `managerId`, so the previous manager is in no member list
   * either; the admin API stores no list anyway.
   */
  private suspend fun replaceManagerAsAdmin(user: Account) {
    val path = "events/$eventId/teams/$TEAM_ID"
    FirestoreEmulatorAdmin.deleteDocument(path)
    FirestoreEmulatorAdmin.createDocument(path, mapOf("managerId" to user.uid))
  }

  /**
   * Runs [block] as the step [name] with the network off, the way a volunteer loses it on site, and
   * expects it to give up with [LiveLocationRepositoryException.Unavailable] instead of waiting for
   * the network to come back.
   *
   * What Firestore queued meanwhile is flushed before returning: the write or the deletion is not
   * cancelled by the timeout and would otherwise go out during a later test, after this one's
   * cleanup had already deleted the document it recreates.
   */
  private suspend fun assertUnavailableWhileOffline(name: String, block: suspend () -> Unit) {
    db.disableNetwork().await()
    try {
      step(name) { assertFailsWith<LiveLocationRepositoryException.Unavailable> { block() } }
    } finally {
      db.enableNetwork().await()
      db.waitForPendingWrites().await()
    }
  }

  private fun locationRef(user: Account) =
      db.collection("events")
          .document(eventId)
          .collection("teams")
          .document(TEAM_ID)
          .collection("liveLocations")
          .document(user.uid)

  private fun locationPath(user: Account) =
      "events/$eventId/teams/$TEAM_ID/liveLocations/${user.uid}"

  /** Signs [user] in and sets the consent in their own profile, the way the settings would. */
  private suspend fun setSharing(user: Account, enabled: Boolean) {
    signIn(user)
    db.collection("users").document(user.uid).update("locationSharingEnabled", enabled).await()
  }

  /** A new account, signed in, with a profile that shares its location. */
  private suspend fun account(): Account {
    val email = "live-location-repo-${UUID.randomUUID()}@example.test"
    val password = "test-password-123"
    val user =
        checkNotNull(
            auth
                .signInForFirestore { auth.createUserWithEmailAndPassword(email, password).await() }
                .user
        )
    val profile = db.collection("users").document(user.uid)
    paths += profile.path
    // The rules only let a profile start with the consent off, as the app's opt-in does.
    profile
        .set(
            mapOf(
                "displayName" to "Volunteer",
                "email" to email,
                "locationSharingEnabled" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "acceptedTermsVersion" to CURRENT_TERMS_VERSION,
                "termsAcceptedAt" to FieldValue.serverTimestamp(),
            )
        )
        .await()
    profile.update("locationSharingEnabled", true).await()
    return Account(user.uid, EmailAuthProvider.getCredential(email, password))
  }

  private suspend fun signIn(user: Account) {
    auth.signInForFirestore { auth.signInWithCredential(user.credential).await() }
  }

  /** Receives until the flow behind this channel fails, and throws what it failed with. */
  private suspend fun ReceiveChannel<Synced<List<LiveLocation>>>.receiveUntilFailure(): Nothing {
    while (true) receive()
  }

  /**
   * Skips the emissions before the first list [predicate] accepts, whether from the cache or the
   * backend, and returns it.
   */
  private suspend fun ReceiveChannel<Synced<List<LiveLocation>>>.receiveUntil(
      predicate: (List<LiveLocation>) -> Boolean
  ): List<LiveLocation> {
    while (true) {
      val emission = receive().value
      if (predicate(emission)) return emission
    }
  }

  private inline fun <reified T : Throwable> assertFailsWith(block: () -> Unit) {
    val failure = runCatching { block() }.exceptionOrNull()
    assertTrue("Expected ${T::class.simpleName}, got $failure", failure is T)
  }

  private data class Account(val uid: String, val credential: AuthCredential)

  private companion object {
    const val TEAM_ID = "team-bar"

    /**
     * Room for [FirestoreLiveLocationRepository.OPERATION_TIMEOUT_MILLIS] to expire for real, plus
     * the round trips around it: the default budget of an emulator test does not leave enough.
     */
    const val OFFLINE_TIMEOUT_MILLIS = 60_000L
    val GENEVA = GeoPosition(46.2044, 6.1432)
    val LAUSANNE = GeoPosition(46.5197, 6.6323)
    val MEASURED_AT: Instant = Instant.parse("2026-11-01T09:00:00Z")
    val LATER: Instant = MEASURED_AT.plusSeconds(60)
  }
}
