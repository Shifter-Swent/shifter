// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.user

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.assertDenied
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.firebase.step
import com.swent.shifter.model.location.LiveLocationTarget
import com.swent.shifter.model.notification.NotificationKind
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.user.UserRepositoryFirestore.Companion.ACCEPTED_TERMS_VERSION
import com.swent.shifter.model.user.UserRepositoryFirestore.Companion.DELETED
import com.swent.shifter.model.user.UserRepositoryFirestore.Companion.DISPLAY_NAME
import com.swent.shifter.model.user.UserRepositoryFirestore.Companion.LOCATION_SHARING_ENABLED
import com.swent.shifter.model.user.UserRepositoryFirestore.Companion.MODE
import com.swent.shifter.model.user.UserRepositoryFirestore.Companion.NOTIFICATION_SETTINGS
import com.swent.shifter.model.user.UserRepositoryFirestore.Companion.TERMS_ACCEPTED_AT
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Runs [UserRepositoryFirestore] against the Firebase emulators, with `firestore.rules`. */
@RunWith(AndroidJUnit4::class)
class UserRepositoryFirestoreEmulatorTest {

  private val auth = FirestoreEmulator.auth
  private val db = FirestoreEmulator.firestore
  private val repository = UserRepositoryFirestore(db)
  private lateinit var uid: String

  @Before
  fun signIn() = emulatorTest {
    // A fresh anonymous account per test, so tests never share a profile.
    uid = auth.signInForFirestore { auth.signInAnonymously().await() }.user!!.uid
  }

  /** Documents created by a test, deleted after it, children first. */
  private val cleanup = mutableListOf<String>()

  @After
  fun signOut() = emulatorTest {
    try {
      step("cleanup") { cleanup.forEach { FirestoreEmulatorAdmin.deleteDocument(it) } }
    } finally {
      auth.signOut()
    }
  }

  @Test
  fun getOrCreateUser_createsProfileOnFirstSignIn() = emulatorTest {
    assertNull(step("read profile") { repository.getUser(uid) })

    val created =
        step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }

    assertEquals(User(uid, "Ada", "ada@example.com", acceptedTermsVersion = TERMS), created)
    val stored = step("read profile") { repository.getUser(uid) }!!
    assertEquals(created, stored.copy(createdAt = null))
    assertNotNull(stored.createdAt)
    // The acceptance is dated by the server, in the same commit as the profile.
    val document = step("read stored profile") { profileRef().get(Source.SERVER).await() }
    assertEquals(document.getTimestamp("createdAt"), document.getTimestamp(TERMS_ACCEPTED_AT))
  }

  @Test
  fun getOrCreateUser_withoutTheTerms_createsNothing() = emulatorTest {
    val thrown =
        step("create profile") {
          runCatching { repository.getOrCreateUser(uid, "Ada", "ada@example.com", null) }
              .exceptionOrNull()
        }

    // The rules refuse a profile without an acceptance, and its public profile with it.
    assertTrue("Got $thrown", thrown is UserRepositoryException.PermissionDenied)
    assertNull(step("read profile") { repository.getUser(uid) })
    signInAsAnotherUser()
    assertNull(step("read public profile") { repository.getPublicProfile(uid) })
  }

  /** Only a version and the server's date are an acceptance, on a new profile as on an old one. */
  @Test
  fun rules_forbidCreatingAProfileWithoutAValidAcceptance() = emulatorTest {
    val profile = db.collection(USERS_COLLECTION).document(uid)
    val withoutTerms = UserRepositoryFirestore.newUserFields("Ada", "ada@example.com", null)

    assertDenied { profile.set(withoutTerms).await() }
    assertDenied { profile.set(withoutTerms + (ACCEPTED_TERMS_VERSION to TERMS)).await() }
    // A date chosen by the device.
    assertDenied {
      profile
          .set(
              withoutTerms +
                  (ACCEPTED_TERMS_VERSION to TERMS) +
                  (TERMS_ACCEPTED_AT to Timestamp(0, 0))
          )
          .await()
    }
    // A version that is empty or not a string.
    val now = FieldValue.serverTimestamp()
    assertDenied {
      profile
          .set(withoutTerms + (ACCEPTED_TERMS_VERSION to "") + (TERMS_ACCEPTED_AT to now))
          .await()
    }
    assertDenied {
      profile.set(withoutTerms + (ACCEPTED_TERMS_VERSION to 1) + (TERMS_ACCEPTED_AT to now)).await()
    }
    assertNull(step("read profile") { repository.getUser(uid) })
  }

  @Test
  fun getOrCreateUser_withTheTermsOnAProfileWithoutMode_savesBoth() = emulatorTest {
    // A profile without a mode, as an older version created them.
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }

    val user =
        step("choose mode") {
          repository.getOrCreateUser(uid, "Ada", "ada@example.com", "2027-03", UserMode.ORGANIZER)
        }

    assertEquals(UserMode.ORGANIZER, user.mode)
    val stored = step("read profile") { repository.getUser(uid) }!!
    assertEquals(UserMode.ORGANIZER, stored.mode)
    assertEquals("2027-03", stored.acceptedTermsVersion)
  }

  @Test
  fun getOrCreateUser_returnsExistingProfileWithoutOverwritingIt() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }
    val createdAt = step("read profile") { repository.getUser(uid) }!!.createdAt
    // A new name goes to both profiles in one commit, as the rules require.
    step("rename") {
      db.batch()
          .update(
              db.collection(USERS_COLLECTION).document(uid),
              mapOf(DISPLAY_NAME to "Ada L.", LOCATION_SHARING_ENABLED to true),
          )
          .update(publicProfile(uid), DISPLAY_NAME, "Ada L.")
          .commit()
          .await()
    }

    val user =
        step("get profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }

    assertEquals("Ada L.", user.displayName)
    assertTrue(user.locationSharingEnabled)
    assertEquals(createdAt, user.createdAt)
  }

  @Test
  fun getOrCreateUser_createsThePublicProfileThatOtherUsersRead() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }

    signInAsAnotherUser()

    assertEquals(
        PublicProfile(uid, "Ada"),
        step("read public profile") { repository.getPublicProfile(uid) },
    )
    assertNull(step("read public profile") { repository.getPublicProfile("nobody") })
  }

  @Test
  fun getOrCreateUser_afterARealDeletion_reportsDeletionInProgress() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }
    cleanup += listOf("$PUBLIC_PROFILES_COLLECTION/$uid", "$DELETION_REQUESTS_COLLECTION/$uid")

    // The deletion as `firestore.rules` demand it, so the flag the rules accept is the one the
    // mapper reads: a field renamed on either side fails here rather than in production.
    step("delete the account") {
      db.batch()
          .delete(db.collection(USERS_COLLECTION).document(uid))
          .set(publicProfile(uid), mapOf(DISPLAY_NAME to "Deleted user", DELETED to true))
          .set(
              db.collection(DELETION_REQUESTS_COLLECTION).document(uid),
              mapOf("requestedAt" to FieldValue.serverTimestamp()),
          )
          .commit()
          .await()
    }

    val signIn = runCatching {
      step("sign in again") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }
    }

    assertTrue(
        "Expected DeletionInProgress, got ${signIn.exceptionOrNull()}",
        signIn.exceptionOrNull() is UserRepositoryException.DeletionInProgress,
    )
    // And nothing was written back: the account stays deleted.
    assertNull(step("read profile") { repository.getUser(uid) })
  }

  @Test
  fun deleteAccountData_leavesOnlyTheTombstoneAndTheRequest() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }
    cleanup += listOf("$PUBLIC_PROFILES_COLLECTION/$uid", "$DELETION_REQUESTS_COLLECTION/$uid")
    assertFalse(step("read the tombstone") { repository.hasDeletionTombstone(uid) })

    step("delete the account") { repository.deleteAccountData(uid) }

    // The rules take the three writes together or not at all, so one of them landing proves them
    // all; what this checks is that the repository sends the shape they accept.
    assertNull(step("read profile") { repository.getUser(uid) })
    assertEquals(
        PublicProfile(uid, DELETED_NAME, deleted = true),
        step("read public profile") { repository.getPublicProfile(uid) },
    )
    assertTrue(FirestoreEmulatorAdmin.documentExists("$DELETION_REQUESTS_COLLECTION/$uid"))
    // The same commit as the server reports it, which is what a resumed deletion reads.
    assertTrue(step("read the tombstone") { repository.hasDeletionTombstone(uid) })
  }

  @Test
  fun cachedDeletionTombstones_listsTheTombstonesThePhoneHoldsAlone() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }
    cleanup += listOf("$PUBLIC_PROFILES_COLLECTION/$uid", "$DELETION_REQUESTS_COLLECTION/$uid")
    // Other tests share this instance's cache, so only this account is looked at.
    assertFalse(
        "a whole profile is no tombstone",
        uid in step("read the cached tombstones") { repository.cachedDeletionTombstones() },
    )

    step("delete the account") { repository.deleteAccountData(uid) }

    // Read from the cache alone, as the deletion does before that cache is cleared (#999).
    assertTrue(uid in step("read the cached tombstones") { repository.cachedDeletionTombstones() })
  }

  @Test
  fun deleteAccountData_offline_doesNotConfirm_whileItAlreadyReadsAsDeletedHere() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }
    cleanup += listOf("$PUBLIC_PROFILES_COLLECTION/$uid", "$DELETION_REQUESTS_COLLECTION/$uid")

    db.disableNetwork().await()
    coroutineScope {
      val deleting = async { repository.deleteAccountData(uid) }
      try {
        // Queued, not confirmed: the call does not return, while what this device reads already
        // shows the tombstone, so whatever resumes a deletion cannot tell from here whether the
        // backend has it.
        assertNull(withTimeoutOrNull(OFFLINE_WAIT_MILLIS) { deleting.await() })
        assertEquals(
            PublicProfile(uid, DELETED_NAME, deleted = true),
            step("read public profile") { repository.getPublicProfile(uid) },
        )
      } finally {
        db.enableNetwork().await()
      }
      // Back online the queued commit lands on its own.
      deleting.await()
    }
    assertTrue(FirestoreEmulatorAdmin.documentExists("$DELETION_REQUESTS_COLLECTION/$uid"))
  }

  @Test
  fun deleteAccountData_onAnAccountAlreadyDeleted_isDenied() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }
    cleanup += listOf("$PUBLIC_PROFILES_COLLECTION/$uid", "$DELETION_REQUESTS_COLLECTION/$uid")
    step("delete the account") { repository.deleteAccountData(uid) }

    val thrown = runCatching { repository.deleteAccountData(uid) }.exceptionOrNull()

    // A stored tombstone refuses every later write, so a deletion is resumed from where it got to,
    // never started again.
    assertTrue("Got $thrown", thrown is UserRepositoryException.PermissionDenied)
  }

  @Test
  fun getOrCreateUser_givesAProfileFromBeforePublicProfilesItsPublicProfile() = emulatorTest {
    step("write profile") {
      db.collection(USERS_COLLECTION)
          .document(uid)
          .set(UserRepositoryFirestore.newUserFields("Ada", "ada@example.com", TERMS))
          .await()
    }
    assertNull(step("read public profile") { repository.getPublicProfile(uid) })

    step("get profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }

    assertEquals(
        PublicProfile(uid, "Ada"),
        step("read public profile") { repository.getPublicProfile(uid) },
    )
  }

  @Test
  fun rules_forbidListingPublicProfiles() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }

    assertDenied { db.collection(PUBLIC_PROFILES_COLLECTION).get().await() }
  }

  @Test
  fun rules_keepThePublicProfileTheNameOfItsOwner() = emulatorTest {
    step("write profile") {
      db.collection(USERS_COLLECTION)
          .document(uid)
          .set(UserRepositoryFirestore.newUserFields("Ada", "ada@example.com", TERMS))
          .await()
    }

    assertDenied { publicProfile(uid).set(mapOf(DISPLAY_NAME to "Eve")).await() }
    assertDenied { publicProfile(uid).set(mapOf(DISPLAY_NAME to "Ada", "email" to "x")).await() }
    assertDenied { publicProfile("someone-else").set(mapOf(DISPLAY_NAME to "Ada")).await() }
    step("write public profile") { publicProfile(uid).set(mapOf(DISPLAY_NAME to "Ada")).await() }
    // Renaming one profile without the other would make them disagree.
    assertDenied {
      db.collection(USERS_COLLECTION).document(uid).update(DISPLAY_NAME, "Ada L.").await()
    }
    assertDenied { publicProfile(uid).update(DISPLAY_NAME, "Ada L.").await() }
    assertDenied { publicProfile(uid).delete().await() }
    assertEquals(
        PublicProfile(uid, "Ada"),
        step("read public profile") { repository.getPublicProfile(uid) },
    )
  }

  @Test
  fun rules_forbidAccessingAnotherUsersProfile() = emulatorTest {
    val thrown =
        step("get another profile") {
          runCatching {
            repository.getOrCreateUser("someone-else", "Eve", "eve@example.com", TERMS)
          }
              .exceptionOrNull()
        }

    assertTrue(thrown is UserRepositoryException.PermissionDenied)
  }

  @Test
  fun rules_forbidCreatingProfileWithLocationSharingAlreadyEnabled() = emulatorTest {
    val fields =
        UserRepositoryFirestore.newUserFields("Ada", "ada@example.com", TERMS).toMutableMap()
    fields[LOCATION_SHARING_ENABLED] = true
    try {
      step("write profile") { db.collection(USERS_COLLECTION).document(uid).set(fields).await() }
      fail("Expected PERMISSION_DENIED")
    } catch (e: FirebaseFirestoreException) {
      assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, e.code)
    }
  }

  @Test
  fun getOrCreateUser_withMode_createsTheProfileWithIt() = emulatorTest {
    step("create profile") {
      repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS, UserMode.ORGANIZER)
    }

    assertEquals(UserMode.ORGANIZER, step("read profile") { repository.getUser(uid) }?.mode)
  }

  @Test
  fun getOrCreateUser_withMode_savesItOnlyOnAProfileWithout() = emulatorTest {
    // A profile from before modes.
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }

    step("sign in as organizer") {
      repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS, UserMode.ORGANIZER)
    }
    val user =
        step("sign in as volunteer") {
          repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS, UserMode.VOLUNTEER)
        }

    assertEquals(UserMode.ORGANIZER, user.mode)
    assertEquals(UserMode.ORGANIZER, step("read profile") { repository.getUser(uid) }?.mode)
  }

  @Test
  fun getOrCreateUser_withModeOnAMalformedProfile_savesNoMode() = emulatorTest {
    // A profile without an email: no client may create it, but the rules let its owner add a mode.
    step("write malformed profile") {
      FirestoreEmulatorAdmin.createDocument(
          "$USERS_COLLECTION/$uid",
          mapOf(DISPLAY_NAME to "Ada", LOCATION_SHARING_ENABLED to false),
      )
    }
    val profile = db.collection(USERS_COLLECTION).document(uid)

    val thrown =
        step("sign in as organizer") {
          runCatching {
            repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS, UserMode.ORGANIZER)
          }
              .exceptionOrNull()
        }

    assertTrue(thrown is UserRepositoryException.Unknown)
    val stored = step("read raw profile") { profile.get().await() }
    assertNull(stored.get(MODE))
    assertFalse(step("read public profile") { publicProfile(uid).get().await() }.exists())
  }

  @Test
  fun setMode_changesTheMode() = emulatorTest {
    step("create profile") {
      repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS, UserMode.VOLUNTEER)
    }

    step("set mode") { repository.setMode(uid, UserMode.ORGANIZER) }
    assertEquals(UserMode.ORGANIZER, step("read profile") { repository.getUser(uid) }?.mode)
    step("set mode back") { repository.setMode(uid, UserMode.VOLUNTEER) }
    assertEquals(UserMode.VOLUNTEER, step("read profile") { repository.getUser(uid) }?.mode)
  }

  @Test
  fun setMode_withoutProfile_throwsPermissionDenied() = emulatorTest {
    val thrown =
        step("set mode") {
          runCatching { repository.setMode(uid, UserMode.VOLUNTEER) }.exceptionOrNull()
        }

    assertTrue(thrown is UserRepositoryException.PermissionDenied)
    assertNull(step("read profile") { repository.getUser(uid) })
  }

  @Test
  fun rules_forbidAnUnknownOrRemovedMode() = emulatorTest {
    val profile = db.collection(USERS_COLLECTION).document(uid)
    val withUnknownMode =
        UserRepositoryFirestore.newUserFields("Ada", "ada@example.com", TERMS) + (MODE to "ADMIN")
    assertDenied { profile.set(withUnknownMode).await() }
    step("create profile") {
      repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS, UserMode.VOLUNTEER)
    }

    assertDenied { profile.update(MODE, "ADMIN").await() }
    assertDenied { profile.update(MODE, 1).await() }
    assertDenied { profile.update(MODE, FieldValue.delete()).await() }
    assertEquals(UserMode.VOLUNTEER, step("read profile") { repository.getUser(uid) }?.mode)
  }

  @Test
  fun rules_forbidChangingAnotherUsersMode() = emulatorTest {
    val owner = uid
    step("create profile") {
      repository.getOrCreateUser(owner, "Ada", "ada@example.com", TERMS, UserMode.VOLUNTEER)
    }
    signInAsAnotherUser()

    val thrown =
        step("set another mode") {
          runCatching { repository.setMode(owner, UserMode.ORGANIZER) }.exceptionOrNull()
        }

    assertTrue(thrown is UserRepositoryException.PermissionDenied)
  }

  @Test
  fun acceptTerms_aNewVersionReplacesTheOldOne() = emulatorTest {
    step("create profile") {
      repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS, UserMode.VOLUNTEER)
    }
    val firstDate =
        step("read stored profile") { profileRef().get(Source.SERVER).await() }
            .getTimestamp(TERMS_ACCEPTED_AT)!!

    step("accept new terms") { repository.acceptTerms(uid, "2027-03") }

    val stored = step("read stored profile") { profileRef().get(Source.SERVER).await() }
    assertEquals("2027-03", stored.getString(ACCEPTED_TERMS_VERSION))
    assertTrue(stored.getTimestamp(TERMS_ACCEPTED_AT)!! > firstDate)
  }

  @Test
  fun acceptTerms_withoutProfile_throwsPermissionDenied() = emulatorTest {
    val thrown =
        step("accept terms") {
          runCatching { repository.acceptTerms(uid, "2026-11") }.exceptionOrNull()
        }

    assertTrue(thrown is UserRepositoryException.PermissionDenied)
    assertNull(step("read profile") { repository.getUser(uid) })
  }

  @Test
  fun rules_forbidAcceptingTheTermsForAnotherUser() = emulatorTest {
    val owner = uid
    step("create profile") {
      repository.getOrCreateUser(owner, "Ada", "ada@example.com", TERMS, UserMode.VOLUNTEER)
    }
    signInAsAnotherUser()

    val thrown =
        step("accept terms for another") {
          runCatching { repository.acceptTerms(owner, "2026-11") }.exceptionOrNull()
        }

    assertTrue(thrown is UserRepositoryException.PermissionDenied)
  }

  /** Only a version and the server's date are an acceptance: anything else would be forged. */
  @Test
  fun rules_forbidAMalformedAcceptanceOfTheTerms() = emulatorTest {
    step("create profile") {
      repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS, UserMode.VOLUNTEER)
    }
    val now = FieldValue.serverTimestamp()

    // A date chosen by the device, or no date at all.
    assertDenied {
      profileRef()
          .update(ACCEPTED_TERMS_VERSION, "2027-03", TERMS_ACCEPTED_AT, Timestamp(0, 0))
          .await()
    }
    assertDenied { profileRef().update(ACCEPTED_TERMS_VERSION, "2027-03").await() }
    // A version that is empty, too long or not a string.
    assertDenied { profileRef().update(ACCEPTED_TERMS_VERSION, "", TERMS_ACCEPTED_AT, now).await() }
    assertDenied {
      profileRef().update(ACCEPTED_TERMS_VERSION, "v".repeat(33), TERMS_ACCEPTED_AT, now).await()
    }
    assertDenied { profileRef().update(ACCEPTED_TERMS_VERSION, 1, TERMS_ACCEPTED_AT, now).await() }
    // Changed with another field than the mode.
    assertDenied {
      profileRef()
          .update(
              ACCEPTED_TERMS_VERSION,
              "2027-03",
              TERMS_ACCEPTED_AT,
              now,
              LOCATION_SHARING_ENABLED,
              true,
          )
          .await()
    }
    assertEquals(TERMS, step("read profile") { repository.getUser(uid) }?.acceptedTermsVersion)
  }

  @Test
  fun rules_forbidRemovingOrBackdatingTheAcceptanceOfTheTerms() = emulatorTest {
    step("create profile") {
      repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS, UserMode.VOLUNTEER)
    }

    assertDenied {
      profileRef()
          .update(
              ACCEPTED_TERMS_VERSION,
              FieldValue.delete(),
              TERMS_ACCEPTED_AT,
              FieldValue.delete(),
          )
          .await()
    }
    assertDenied { profileRef().update(TERMS_ACCEPTED_AT, FieldValue.delete()).await() }
    // A new version under the date of the old acceptance would backdate it.
    assertDenied { profileRef().update(ACCEPTED_TERMS_VERSION, "2027-03").await() }
    assertEquals(TERMS, step("read profile") { repository.getUser(uid) }?.acceptedTermsVersion)
  }

  @Test
  fun setLocationSharing_savesTheConsentAndOnlyTurningItOffDeletesThePositions() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }
    // A volunteer accepted to two events, so the batch spans two teams of different events.
    val teams = listOf(runningEventWithTeam("first"), runningEventWithTeam("second"))

    step("turn on") { repository.setLocationSharing(uid, true, teams) }
    assertEquals(true, step("read profile") { repository.getUser(uid) }?.locationSharingEnabled)
    teams.forEach { step("share in ${it.eventId}") { shareLocation(it) } }
    // Turning it on deletes nothing, even with teams given.
    step("turn on again") { repository.setLocationSharing(uid, true, teams) }
    teams.forEach { assertTrue(step("read position") { serverPositionExists(it) }) }

    step("turn off") { repository.setLocationSharing(uid, false, teams) }

    assertEquals(false, step("read profile") { repository.getUser(uid) }?.locationSharingEnabled)
    teams.forEach {
      assertFalse(
          "position left in ${it.eventId}",
          step("read position") { serverPositionExists(it) },
      )
    }
  }

  @Test
  fun setLocationSharing_off_alsoDeletesThePositionOfAnOrganizerInTheirStaffChannel() =
      emulatorTest {
        step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }
        val staff = runningEventOrganized()
        step("turn on") { repository.setLocationSharing(uid, true, emptyList()) }
        step("share as the organizer") { shareLocation(staff) }
        // As the organizer's own screens do: only the events this device has cached are found.
        step("load organized events") {
          db.collection("events").whereEqualTo("organizerId", uid).get(Source.SERVER).await()
        }

        // No team given: the organizer is in none, and their events are found by the repository.
        step("turn off") { repository.setLocationSharing(uid, false, emptyList()) }

        assertFalse(step("read position") { serverPositionExists(staff) })
      }

  /**
   * Turned off offline, the consent and the deletion are queued together and reach the server
   * together once the device reconnects, so the manager stops seeing the position at that moment.
   */
  @Test
  fun setLocationSharing_offOffline_deletesThePositionOnceBackOnline() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }
    val team = runningEventWithTeam()
    step("turn on") { repository.setLocationSharing(uid, true, emptyList()) }
    step("share") { shareLocation(team) }
    // As Settings does before showing the switch, so the device has the profile to update.
    step("read profile") { repository.getUser(uid) }

    db.disableNetwork().await()
    coroutineScope {
      val turningOff = async { repository.setLocationSharing(uid, false, listOf(team)) }
      try {
        // Not confirmed while offline, but already what this device reads.
        assertNull(withTimeoutOrNull(OFFLINE_WAIT_MILLIS) { turningOff.await() })
        val cached = step("read cached profile") { profileRef().get(Source.CACHE).await() }
        assertEquals(false, cached.getBoolean(LOCATION_SHARING_ENABLED))
      } finally {
        db.enableNetwork().await()
      }
      step("send the queued change") { turningOff.await() }
    }

    assertFalse(step("read position") { serverPositionExists(team) })
    val stored = step("read profile") { profileRef().get(Source.SERVER).await() }
    assertEquals(false, stored.getBoolean(LOCATION_SHARING_ENABLED))
  }

  @Test
  fun observeLocationSharing_emitsTheCurrentValueThenEachChange() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }
    val seen = MutableStateFlow(emptyList<Boolean>())
    coroutineScope {
      val collector = launch {
        repository.observeLocationSharing(uid).collect { v -> seen.update { it + v } }
      }

      // The first snapshot is the stored value, off by default, with no placeholder before it.
      step("await current") { seen.first { it.lastOrNull() == false } }
      step("turn on") { repository.setLocationSharing(uid, true, emptyList()) }
      // The listener then reflects the change.
      step("await on") { seen.first { it.lastOrNull() == true } }

      collector.cancel()
    }
  }

  /**
   * Firestore fires the snapshot listener on a local write before the server confirms it, so a
   * volunteer turning sharing off offline stops GPS at once, without waiting for
   * [UserRepository.setLocationSharing] to return. The live-location publisher relies on this.
   */
  @Test
  fun observeLocationSharing_seesALocalOffBeforeTheServerConfirmsIt() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }
    step("turn on") { repository.setLocationSharing(uid, true, emptyList()) }
    // As the app does before showing the switch, so the device has the profile to update offline.
    step("prime cache") { repository.getUser(uid) }
    val seen = MutableStateFlow(emptyList<Boolean>())
    coroutineScope {
      val collector = launch {
        repository.observeLocationSharing(uid).collect { v -> seen.update { it + v } }
      }
      step("await on") { seen.first { it.lastOrNull() == true } }

      db.disableNetwork().await()
      try {
        val turningOff = async { repository.setLocationSharing(uid, false, emptyList()) }
        // The listener sees the off while the write is still queued, unconfirmed by the server.
        step("await local off") { seen.first { it.lastOrNull() == false } }
        assertNull(withTimeoutOrNull(OFFLINE_WAIT_MILLIS) { turningOff.await() })
      } finally {
        db.enableNetwork().await()
      }
      collector.cancel()
    }
  }

  @Test
  fun setLocationSharing_withoutProfile_throwsPermissionDenied() = emulatorTest {
    val thrown =
        step("turn on") {
          runCatching { repository.setLocationSharing(uid, true, emptyList()) }.exceptionOrNull()
        }

    assertTrue(thrown is UserRepositoryException.PermissionDenied)
  }

  @Test
  fun setNotificationEnabled_turnsAKindOffThenOnAgain() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }
    val seen = MutableStateFlow(emptyList<Set<NotificationKind>>())
    coroutineScope {
      val collector = launch {
        // listOf: a list plus a set would add the set's kinds, not the set itself.
        repository.observeDisabledNotifications(uid).collect { v -> seen.update { it + listOf(v) } }
      }

      // A profile that never changed a choice has every kind on.
      step("await all on") { seen.first { it.lastOrNull() == emptySet<NotificationKind>() } }
      step("turn off") {
        repository.setNotificationEnabled(uid, NotificationKind.ANNOUNCEMENT, enabled = false)
      }
      step("await off") { seen.first { it.lastOrNull() == setOf(NotificationKind.ANNOUNCEMENT) } }
      step("turn on") {
        repository.setNotificationEnabled(uid, NotificationKind.ANNOUNCEMENT, enabled = true)
      }
      step("await on") { seen.first { it.lastOrNull() == emptySet<NotificationKind>() } }

      collector.cancel()
    }
  }

  @Test
  fun setNotificationEnabled_changesOnlyThatKind() = emulatorTest {
    // The other kinds and fields are kept. That a choice made at the same time on another phone is
    // kept too comes from writing one key, checked in UserRepositoryFirestoreTest.
    step("create profile") {
      repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS, UserMode.VOLUNTEER)
    }
    val before = step("read profile") { repository.getUser(uid) }
    step("turn off two kinds") {
      repository.setNotificationEnabled(uid, NotificationKind.ANNOUNCEMENT, enabled = false)
      repository.setNotificationEnabled(uid, NotificationKind.OPEN_SPOTS, enabled = false)
    }

    step("turn one back on") {
      repository.setNotificationEnabled(uid, NotificationKind.ANNOUNCEMENT, enabled = true)
    }

    assertEquals(
        setOf(NotificationKind.OPEN_SPOTS),
        step("read choices") { repository.observeDisabledNotifications(uid).first() },
    )
    assertEquals(before, step("read profile") { repository.getUser(uid) })
  }

  /** The rules list the kinds by name: this catches a kind added to the app but not to them. */
  @Test
  fun rules_acceptEveryNotificationKind() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }

    NotificationKind.entries.forEach { kind ->
      step("turn off $kind") { repository.setNotificationEnabled(uid, kind, enabled = false) }
    }

    assertEquals(
        NotificationKind.entries.toSet(),
        step("read choices") { repository.observeDisabledNotifications(uid).first() },
    )
  }

  @Test
  fun rules_forbidAnUnknownKindOrAChoiceThatIsNotABoolean() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }
    val profile = profileRef()

    assertDenied { profile.update(FieldPath.of(NOTIFICATION_SETTINGS, "UNKNOWN"), false).await() }
    assertDenied {
      profile.update(FieldPath.of(NOTIFICATION_SETTINGS, "ANNOUNCEMENT"), "off").await()
    }
    assertDenied { profile.update(NOTIFICATION_SETTINGS, "off").await() }
    assertEquals(
        emptySet<NotificationKind>(),
        step("read choices") { repository.observeDisabledNotifications(uid).first() },
    )
  }

  @Test
  fun rules_forbidChangingAnotherUsersNotifications() = emulatorTest {
    val owner = uid
    step("create profile") { repository.getOrCreateUser(owner, "Ada", "ada@example.com", TERMS) }
    signInAsAnotherUser()

    val thrown =
        step("turn off another user's kind") {
          runCatching {
            repository.setNotificationEnabled(
                owner,
                NotificationKind.ANNOUNCEMENT,
                enabled = false,
            )
          }
              .exceptionOrNull()
        }

    assertTrue(thrown is UserRepositoryException.PermissionDenied)
  }

  @Test
  fun rules_forbidChangingTheNotificationsWithAnotherField() = emulatorTest {
    step("create profile") {
      repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS, UserMode.VOLUNTEER)
    }

    assertDenied {
      profileRef()
          .update(
              FieldPath.of(NOTIFICATION_SETTINGS, "ANNOUNCEMENT"),
              false,
              FieldPath.of(MODE),
              "ORGANIZER",
          )
          .await()
    }
    assertEquals(UserMode.VOLUNTEER, step("read profile") { repository.getUser(uid) }?.mode)
  }

  /**
   * A kind removed from the app, and from the rules, stays in the profiles that turned it off: it
   * must not block the next change.
   */
  @Test
  fun setNotificationEnabled_withAKindTheAppNoLongerKnowsStored_savesTheChange() = emulatorTest {
    step("store profile") {
      FirestoreEmulatorAdmin.createDocument(
          "$USERS_COLLECTION/$uid",
          mapOf(
              DISPLAY_NAME to "Ada",
              UserRepositoryFirestore.EMAIL to "ada@example.com",
              LOCATION_SHARING_ENABLED to false,
              UserRepositoryFirestore.CREATED_AT to Instant.now(),
              NOTIFICATION_SETTINGS to mapOf("A_REMOVED_KIND" to false),
          ),
      )
    }

    step("turn off") {
      repository.setNotificationEnabled(uid, NotificationKind.ANNOUNCEMENT, enabled = false)
    }

    assertEquals(
        setOf(NotificationKind.ANNOUNCEMENT),
        step("read choices") { repository.observeDisabledNotifications(uid).first() },
    )
  }

  /**
   * Offline, a profile this device never cached is unknown, not "every kind on": the flow waits for
   * the server, then reports a missing profile once it is confirmed.
   */
  @Test
  fun observeDisabledNotifications_offlineWithoutACachedProfile_waitsForTheServer() = emulatorTest {
    val seen = MutableStateFlow(emptyList<Set<NotificationKind>>())
    db.disableNetwork().await()
    try {
      coroutineScope {
        val collector = launch {
          repository.observeDisabledNotifications(uid).collect { v ->
            seen.update { it + listOf(v) }
          }
        }

        assertNull(withTimeoutOrNull(OFFLINE_WAIT_MILLIS) { seen.first { it.isNotEmpty() } })
        db.enableNetwork().await()
        step("await server") { seen.first { it == listOf(emptySet<NotificationKind>()) } }

        collector.cancel()
      }
    } finally {
      db.enableNetwork().await()
    }
  }

  /**
   * As for location sharing, the listener sees a choice made offline at once, while
   * [UserRepository.setNotificationEnabled] waits for the server to confirm it.
   */
  @Test
  fun observeDisabledNotifications_seesALocalChangeBeforeTheServerConfirmsIt() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }
    // As Settings does before showing the switches, so the device has the profile to update.
    step("prime cache") { repository.getUser(uid) }
    val seen = MutableStateFlow(emptyList<Set<NotificationKind>>())
    coroutineScope {
      val collector = launch {
        repository.observeDisabledNotifications(uid).collect { v -> seen.update { it + listOf(v) } }
      }
      step("await all on") { seen.first { it.lastOrNull() == emptySet<NotificationKind>() } }

      db.disableNetwork().await()
      try {
        val turningOff = async {
          repository.setNotificationEnabled(uid, NotificationKind.ANNOUNCEMENT, enabled = false)
        }
        // The listener sees the change while the write is still queued, unconfirmed by the server.
        step("await local off") {
          seen.first { it.lastOrNull() == setOf(NotificationKind.ANNOUNCEMENT) }
        }
        assertNull(withTimeoutOrNull(OFFLINE_WAIT_MILLIS) { turningOff.await() })
      } finally {
        db.enableNetwork().await()
      }
      collector.cancel()
    }
  }

  /**
   * A choice made offline is queued: the call returns once the device reconnects and the server has
   * it.
   */
  @Test
  fun setNotificationEnabled_offline_savesTheChoiceOnceBackOnline() = emulatorTest {
    step("create profile") { repository.getOrCreateUser(uid, "Ada", "ada@example.com", TERMS) }
    // As Settings does before showing the switches, so the device has the profile to update.
    step("read profile") { repository.getUser(uid) }

    db.disableNetwork().await()
    coroutineScope {
      val turningOff = async {
        repository.setNotificationEnabled(uid, NotificationKind.ANNOUNCEMENT, enabled = false)
      }
      try {
        // Not confirmed while offline.
        assertNull(withTimeoutOrNull(OFFLINE_WAIT_MILLIS) { turningOff.await() })
      } finally {
        db.enableNetwork().await()
      }
      step("send the queued change") { turningOff.await() }
    }

    val stored = step("read profile") { profileRef().get(Source.SERVER).await() }
    assertEquals(false, stored.get(FieldPath.of(NOTIFICATION_SETTINGS, "ANNOUNCEMENT")))
  }

  @Test
  fun setNotificationEnabled_withoutProfile_throwsPermissionDenied() = emulatorTest {
    val thrown =
        step("turn off") {
          runCatching {
            repository.setNotificationEnabled(
                uid,
                NotificationKind.ANNOUNCEMENT,
                enabled = false,
            )
          }
              .exceptionOrNull()
        }

    assertTrue(thrown is UserRepositoryException.PermissionDenied)
    assertNull(step("read profile") { repository.getUser(uid) })
  }

  /**
   * An event running now, named after [name], with a team of which the signed-in user is a member.
   */
  private suspend fun runningEventWithTeam(name: String = "event"): Team {
    val eventId = "$name-$uid"
    val now = Instant.now()
    step("create event") {
      FirestoreEmulatorAdmin.createDocument(
          "events/$eventId",
          mapOf(
              "organizerId" to "organizer",
              "startAt" to now.minus(Duration.ofHours(1)),
              "endAt" to now.plus(Duration.ofHours(1)),
          ),
      )
      FirestoreEmulatorAdmin.createDocument(
          "events/$eventId/teams/$TEAM_ID",
          mapOf("managerId" to "manager", "memberIds" to listOf(uid)),
      )
    }
    cleanup += listOf("events/$eventId/teams/$TEAM_ID", "events/$eventId")
    return Team(
        id = TEAM_ID,
        eventId = eventId,
        name = "Bar",
        description = "",
        icon = "",
        createdAt = now,
    )
  }

  /**
   * An event running now that the signed-in user organizes, as the staff channel where they share
   * their position (#889): no team document is written there.
   */
  private suspend fun runningEventOrganized(): Team {
    val eventId = "organized-$uid"
    val now = Instant.now()
    step("create event") {
      FirestoreEmulatorAdmin.createDocument(
          "events/$eventId",
          mapOf(
              "organizerId" to uid,
              "startAt" to now.minus(Duration.ofHours(1)),
              "endAt" to now.plus(Duration.ofHours(1)),
          ),
      )
    }
    cleanup += "events/$eventId"
    return Team(
        id = LiveLocationTarget.STAFF_CHANNEL,
        eventId = eventId,
        name = "Staff",
        description = "",
        icon = "",
        createdAt = now,
    )
  }

  /** Shares a position in [team] as the signed-in user, as the location publisher would. */
  private suspend fun shareLocation(team: Team) {
    cleanup.add(0, positionOf(team).path)
    positionOf(team)
        .set(
            mapOf(
                "position" to mapOf("latitude" to 46.2044, "longitude" to 6.1432),
                "measuredAt" to Timestamp.now(),
            )
        )
        .await()
  }

  private fun positionOf(team: Team) =
      db.document("events/${team.eventId}/teams/${team.id}/liveLocations/$uid")

  private suspend fun serverPositionExists(team: Team) =
      positionOf(team).get(Source.SERVER).await().exists()

  private fun profileRef() = db.collection(USERS_COLLECTION).document(uid)

  private fun publicProfile(uid: String) = db.collection(PUBLIC_PROFILES_COLLECTION).document(uid)

  private suspend fun signInAsAnotherUser() {
    auth.signOut()
    auth.signInForFirestore { auth.signInAnonymously().await() }
  }

  private companion object {
    const val TEAM_ID = "team-bar"

    /** The version of the terms accepted with every profile created here. */
    const val TERMS = "2026-11"

    /** How long to check that a write made offline is not confirmed. */
    const val OFFLINE_WAIT_MILLIS = 2_000L
  }
}
