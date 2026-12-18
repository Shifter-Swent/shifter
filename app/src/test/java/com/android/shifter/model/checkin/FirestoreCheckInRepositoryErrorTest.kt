// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.checkin

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Source
import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.WriteKind
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.mission.MissionSchema
import io.mockk.every
import io.mockk.mockk
import java.time.Instant
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Error translation, and the refusals of a check-in nobody waits for any more, with Firestore
 * mocked; the emulator tests cover the real SDK.
 */
class FirestoreCheckInRepositoryErrorTest {

  private val refusedWrites = RefusedWrites()
  private val write = TaskCompletionSource<Void>()
  private val document = mockk<DocumentReference>()

  @Test
  fun toRepositoryException_translatesFirestoreErrors() {
    fun map(code: Code) =
        FirestoreCheckInRepository.toRepositoryException(FirebaseFirestoreException("", code))
    assertTrue(map(Code.PERMISSION_DENIED) is CheckInRepositoryException.NotAllowed)
    assertTrue(map(Code.UNAUTHENTICATED) is CheckInRepositoryException.NotAllowed)
    assertTrue(map(Code.UNAVAILABLE) is CheckInRepositoryException.Unavailable)
    assertTrue(map(Code.DEADLINE_EXCEEDED) is CheckInRepositoryException.Unavailable)
    assertTrue(map(Code.INTERNAL) is CheckInRepositoryException.Unknown)
  }

  /** Only `PERMISSION_DENIED` is read back: any other write error is translated as is. */
  @Test
  fun checkIn_onAnotherWriteError_throwsTheDomainErrorWithoutReadingBack() = runTest {
    val error = FirebaseFirestoreException("offline", Code.UNAVAILABLE)
    val firestore = mockk<FirebaseFirestore>()
    every {
      firestore
          .collection(EventSchema.COLLECTION)
          .document("event-1")
          .collection(MissionSchema.COLLECTION)
          .document("mission-1")
          .collection(CheckInSchema.COLLECTION)
          .document("user-1")
          .set(any())
    } returns Tasks.forException(error)
    val auth = mockk<FirebaseAuth> { every { currentUser?.uid } returns "user-1" }

    val thrown = runCatching {
      FirestoreCheckInRepository(firestore, auth)
          .checkIn("event-1", "mission-1", "user-1", CheckInMethod.SELF, Instant.EPOCH)
    }
        .exceptionOrNull()

    assertTrue(thrown is CheckInRepositoryException.Unavailable)
    assertEquals(error, thrown!!.cause)
  }

  @Test
  fun checkIn_byAManagerLeftThenRefused_reportsTheVolunteer() = runTest {
    val refused = leaveThenSettle(CheckInMethod.MANAGER, PERMISSION_DENIED, stored = false)

    assertEquals(listOf(RefusedWrite(WriteKind.MANUAL_CHECK_IN, "Ann")), refused)
  }

  /** Someone checked the volunteer in first: they are present, which was the aim. */
  @Test
  fun checkIn_byAManagerLeftThenRefusedAsAlreadyCheckedIn_reportsNothing() = runTest {
    val refused = leaveThenSettle(CheckInMethod.MANAGER, PERMISSION_DENIED, stored = true)

    assertEquals(emptyList<RefusedWrite>(), refused)
  }

  /** The server cannot tell why: the manager is told, so they look rather than trust it. */
  @Test
  fun checkIn_byAManagerLeftThenRefusedAndUnreadable_reportsTheVolunteer() = runTest {
    val refused = leaveThenSettle(CheckInMethod.MANAGER, PERMISSION_DENIED, stored = null)

    assertEquals(listOf(RefusedWrite(WriteKind.MANUAL_CHECK_IN, "Ann")), refused)
  }

  @Test
  fun checkIn_byAManagerLeftThenFailedOtherwise_reportsTheVolunteer() = runTest {
    val refused =
        leaveThenSettle(
            CheckInMethod.MANAGER,
            FirebaseFirestoreException("invalid", Code.INVALID_ARGUMENT),
            stored = false,
        )

    assertEquals(listOf(RefusedWrite(WriteKind.MANUAL_CHECK_IN, "Ann")), refused)
  }

  @Test
  fun checkIn_byAManagerLeftThenAccepted_reportsNothing() = runTest {
    val refused = leaveThenSettle(CheckInMethod.MANAGER, refusal = null, stored = false)

    assertEquals(emptyList<RefusedWrite>(), refused)
  }

  /** The volunteer's own check-in is told too, as one the app tries again (#1106). */
  @Test
  fun checkIn_selfLeftThenRefused_reportsIt() = runTest {
    val refused = leaveThenSettle(CheckInMethod.SELF, PERMISSION_DENIED, stored = false)

    assertEquals(listOf(RefusedWrite(WriteKind.SELF_CHECK_IN)), refused)
  }

  /** A refusal its caller still waits for is thrown to it, as before, and not reported again. */
  @Test
  fun checkIn_refusedWhileWaited_throwsWithoutReporting() = runTest {
    val write = TaskCompletionSource<Void>()
    val refusedWrites = RefusedWrites()
    val repository = repositoryWriting(write.task, refusedWrites, storedOnServer(false))
    write.setException(PERMISSION_DENIED)

    val thrown = runCatching {
      repository.checkIn(
          "event-1",
          "mission-1",
          "user-1",
          CheckInMethod.MANAGER,
          Instant.EPOCH,
          volunteerName = "Ann",
      )
    }

    assertTrue(thrown.exceptionOrNull() is CheckInRepositoryException.NotAllowed)
    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)
  }

  /** The refusal is already known: leaving while the server is asked why still reports it. */
  @Test
  fun checkIn_byAManagerLeftWhileTheRefusalIsReadBack_reportsTheVolunteer() = runTest {
    val refused = leaveWhileReadingBack(CheckInMethod.MANAGER, stored = false)

    assertEquals(listOf(RefusedWrite(WriteKind.MANUAL_CHECK_IN, "Ann")), refused)
  }

  @Test
  fun checkIn_byAManagerLeftWhileReadingBackAnExistingCheckIn_reportsNothing() = runTest {
    val refused = leaveWhileReadingBack(CheckInMethod.MANAGER, stored = true)

    assertEquals(emptyList<RefusedWrite>(), refused)
  }

  @Test
  fun checkIn_selfLeftWhileTheRefusalIsReadBack_reportsIt() = runTest {
    val refused = leaveWhileReadingBack(CheckInMethod.SELF, stored = false)

    assertEquals(listOf(RefusedWrite(WriteKind.SELF_CHECK_IN)), refused)
  }

  /**
   * Starts a check-in with [method] that the backend refuses at once, cancels its caller while the
   * server is read back, then answers that read with [stored]. Returns what was reported.
   */
  private fun TestScope.leaveWhileReadingBack(
      method: CheckInMethod,
      stored: Boolean,
  ): List<RefusedWrite> {
    val read = TaskCompletionSource<DocumentSnapshot>()
    val refusedWrites = RefusedWrites()
    val repository =
        repositoryWriting(Tasks.forException(PERMISSION_DENIED), refusedWrites, read.task)
    val caller = launch {
      repository.checkIn(
          "event-1",
          "mission-1",
          "user-1",
          method,
          Instant.EPOCH,
          volunteerName = "Ann",
      )
    }
    runCurrent()
    caller.cancel()
    runCurrent()
    read.setResult(mockk<DocumentSnapshot> { every { exists() } returns stored })
    return refusedWrites.refused.value
  }

  /**
   * Starts a check-in with [method], cancels its caller as a screen being left does, then settles
   * its write: refused with [refusal], or accepted when null. [stored] is what the server holds
   * when asked afterwards, and null when it cannot be read. Returns what was reported.
   */
  private fun TestScope.leaveThenSettle(
      method: CheckInMethod,
      refusal: Exception?,
      stored: Boolean?,
  ): List<RefusedWrite> {
    val write = TaskCompletionSource<Void>()
    val refusedWrites = RefusedWrites()
    val repository = repositoryWriting(write.task, refusedWrites, storedOnServer(stored))
    val caller = launch {
      repository.checkIn(
          "event-1",
          "mission-1",
          "user-1",
          method,
          Instant.EPOCH,
          volunteerName = "Ann",
      )
    }
    runCurrent()
    caller.cancel()
    runCurrent()
    if (refusal == null) write.setResult(null) else write.setException(refusal)
    return refusedWrites.refused.value
  }

  /** What reading the check-in from the server answers: [stored], or a failure when null. */
  private fun storedOnServer(stored: Boolean?): Task<DocumentSnapshot> =
      if (stored == null)
          Tasks.forException(FirebaseFirestoreException("offline", Code.UNAVAILABLE))
      else Tasks.forResult(mockk<DocumentSnapshot> { every { exists() } returns stored })

  /** A repository whose check-in of user-1 to mission-1 writes [write], signed in as a manager. */
  private fun repositoryWriting(
      write: Task<Void>,
      refusedWrites: RefusedWrites,
      serverRead: Task<DocumentSnapshot>,
  ): FirestoreCheckInRepository {
    val document = mockk<DocumentReference>()
    every { document.set(any()) } returns write
    every { document.get(Source.SERVER) } returns serverRead
    val firestore = mockk<FirebaseFirestore>()
    every {
      firestore
          .collection(EventSchema.COLLECTION)
          .document("event-1")
          .collection(MissionSchema.COLLECTION)
          .document("mission-1")
          .collection(CheckInSchema.COLLECTION)
          .document("user-1")
    } returns document
    val auth = mockk<FirebaseAuth> { every { currentUser?.uid } returns "manager-1" }
    return FirestoreCheckInRepository(firestore, auth, refusedWrites)
  }

  private companion object {
    val PERMISSION_DENIED = FirebaseFirestoreException("denied", Code.PERMISSION_DENIED)
  }
}
