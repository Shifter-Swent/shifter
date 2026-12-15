// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.checkin

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Source
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.emulatorTest
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.firebase.step
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Mapping tests for [toCheckIn], run against the Firestore emulator.
 *
 * The mapper reads the event and mission ids from the path, so the documents must sit at the real
 * check-in path, whose rules reject the malformed bodies these tests need: they are written with
 * [FirestoreEmulatorAdmin]. The signed-in user is the volunteer of every document and a participant
 * of its event, which the rules require to let them read it (#337).
 */
@RunWith(AndroidJUnit4::class)
class CheckInFirestoreMapperTest {

  private val auth = FirestoreEmulator.auth
  private val firestore = FirestoreEmulator.firestore
  private val eventId = "event-" + UUID.randomUUID()
  private lateinit var uid: String

  private val path
    get() = "events/$eventId/missions/$MISSION_ID/checkIns/$uid"

  @Before
  fun signIn() = emulatorTest {
    uid = checkNotNull(auth.signInForFirestore { auth.signInAnonymously().await() }.user).uid
    FirestoreEmulatorAdmin.createDocuments(
        mapOf(
            "events/$eventId" to mapOf("organizerId" to MANAGER_ID),
            "eventParticipants/$eventId" to mapOf("participantIds" to listOf(uid)),
        )
    )
  }

  @After
  fun tearDown() = emulatorTest {
    try {
      step("cleanup") {
        FirestoreEmulatorAdmin.deleteDocuments(
            listOf(path, "eventParticipants/$eventId", "events/$eventId")
        )
      }
    } finally {
      auth.signOut()
    }
  }

  @Test
  fun toCheckIn_mapsTheFieldsAndTheIdsOfThePath() = emulatorTest {
    val mapped = storeAndRead(valid()).toCheckIn()

    assertEquals(
        CheckIn(eventId, MISSION_ID, uid, CHECKED_IN_AT, CheckInMethod.MANAGER, MANAGER_ID),
        mapped,
    )
  }

  @Test
  fun toCheckIn_readsWhenItHappenedApartFromTheServerTime() = emulatorTest {
    val mapped = storeAndRead(valid() + ("occurredAt" to OCCURRED_AT)).toCheckIn()

    assertEquals(OCCURRED_AT, mapped.occurredAt)
    assertEquals(CHECKED_IN_AT, mapped.checkedInAt)
  }

  /** Declared by a phone whose clock runs fast: it cannot have happened after the server got it. */
  @Test
  fun toCheckIn_withOccurredAtAfterTheServerTime_readsTheServerTime() = emulatorTest {
    val ahead = CHECKED_IN_AT.plusSeconds(600)

    val mapped = storeAndRead(valid() + ("occurredAt" to ahead)).toCheckIn()

    assertEquals(CHECKED_IN_AT, mapped.occurredAt)
  }

  /** A check-in written before #341 has no `occurredAt`: its server time is all there is. */
  @Test
  fun toCheckIn_withoutOccurredAt_readsTheServerTime() = emulatorTest {
    val mapped = storeAndRead(valid()).toCheckIn()

    assertEquals(CHECKED_IN_AT, mapped.occurredAt)
  }

  @Test
  fun toCheckIn_rejectsAnOccurredAtThatIsNotATimestamp() = emulatorTest {
    val stored = storeAndRead(valid() + ("occurredAt" to "18:00"))

    assertFailsNaming(stored, "'occurredAt'")
  }

  @Test
  fun toCheckIn_rejectsAnUnknownMethod() = emulatorTest {
    val stored = storeAndRead(valid() + ("method" to "GPS"))

    assertFailsNaming(stored, "'method'")
  }

  @Test
  fun toCheckIn_rejectsACheckedInAtThatIsNotATimestamp() = emulatorTest {
    val stored = storeAndRead(valid() + ("checkedInAt" to "yesterday"))

    assertFailsNaming(stored, "'checkedInAt'")
  }

  @Test
  fun toCheckIn_rejectsAMissingField() = emulatorTest {
    for (field in listOf("method", "checkedInAt", "checkedInBy")) {
      FirestoreEmulatorAdmin.deleteDocument(path)
      val stored = storeAndRead(valid() - field)

      assertFailsNaming(stored, "'$field'")
    }
  }

  @Test
  fun toCheckIn_rejectsADocumentNotNestedUnderAMissionOfAnEvent() = emulatorTest {
    // Neither needs to exist: the path is checked before any field is read. A team's public card,
    // which any signed-in user may read, unlike the team (#474).
    val topLevel = firestore.collection("publicProfiles").document(uid).get(Source.SERVER).await()
    val underAnEventOnly =
        firestore
            .collection("events")
            .document(eventId)
            .collection("publicTeams")
            .document("team")
            .get(Source.SERVER)
            .await()

    assertFailsNaming(topLevel, "not nested under a mission")
    assertFailsNaming(underAnEventOnly, "not nested under an event")
  }

  /**
   * Asserts that mapping [snapshot] fails with an [IllegalStateException] whose message contains
   * [reason], so a test cannot pass because of another malformed field than the one it breaks.
   */
  private fun assertFailsNaming(snapshot: DocumentSnapshot, reason: String) {
    val failure = runCatching { snapshot.toCheckIn() }.exceptionOrNull()

    assertTrue(
        "a malformed document must fail with IllegalStateException, but was: $failure",
        failure is IllegalStateException,
    )
    assertTrue(
        "the failure must say $reason, but said: ${failure?.message}",
        failure?.message?.contains(reason) == true,
    )
  }

  private fun valid(): Map<String, Any> =
      mapOf(
          "userId" to uid,
          "method" to "MANAGER",
          "checkedInAt" to CHECKED_IN_AT,
          "checkedInBy" to MANAGER_ID,
      )

  private suspend fun storeAndRead(fields: Map<String, Any>): DocumentSnapshot {
    FirestoreEmulatorAdmin.createDocument(path, fields)
    return firestore.document(path).get(Source.SERVER).await()
  }

  private companion object {
    const val MISSION_ID = "mission-bar"
    const val MANAGER_ID = "manager-1"
    val CHECKED_IN_AT: Instant = Instant.parse("2026-07-04T18:30:00Z")
    /** Before [CHECKED_IN_AT], as for a check-in made offline and synced later. */
    val OCCURRED_AT: Instant = Instant.parse("2026-07-04T17:02:00Z")
  }
}
