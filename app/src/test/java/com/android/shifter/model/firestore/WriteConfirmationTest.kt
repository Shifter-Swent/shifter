// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.firestore

import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.WriteKind
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What [confirmedOrReported] tells [RefusedWrites], with the write's task completed by hand. */
class WriteConfirmationTest {

  private val refusedWrites = RefusedWrites()
  private val refusal = RefusedWrite(WriteKind.MISSION_CREATED, "Set up the stands")
  private val write = TaskCompletionSource<Void?>()

  @Test
  fun confirmedOrReported_whenConfirmedInTime_answersTrueAndReportsNothing() = runTest {
    write.setResult(null)

    assertTrue(write.task.confirmedOrReported(refusal, refusedWrites, TIMEOUT))
    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)
  }

  @Test
  fun confirmedOrReported_whenRefusedInTime_throwsAndReportsNothing() = runTest {
    val error = FirebaseFirestoreException("refused", Code.PERMISSION_DENIED)

    val thrown = runCatching {
      Tasks.forException<Void>(error).confirmedOrReported(refusal, refusedWrites, TIMEOUT)
    }
        .exceptionOrNull()

    assertSame(error, thrown)
    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)
  }

  @Test
  fun confirmedOrReported_whenConfirmedAfterTheWait_reportsNothing() = runTest {
    assertFalse(write.task.confirmedOrReported(refusal, refusedWrites, TIMEOUT))

    write.setResult(null)

    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)
  }

  @Test
  fun confirmedOrReported_whenRefusedAfterTheWait_reportsTheRefusalOnce() = runTest {
    assertFalse(write.task.confirmedOrReported(refusal, refusedWrites, TIMEOUT))
    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)

    write.setException(FirebaseFirestoreException("refused", Code.PERMISSION_DENIED))

    assertEquals(listOf(refusal), refusedWrites.refused.value)
  }

  @Test
  fun confirmedOrReported_whenRefusedWithAnotherError_reportsItToo() = runTest {
    write.task.confirmedOrReported(refusal, refusedWrites, TIMEOUT)

    write.setException(IllegalStateException("not a Firestore error"))

    assertEquals(listOf(refusal), refusedWrites.refused.value)
  }

  @Test
  fun confirmedOrReported_whenTheCallerIsCancelledThenRefused_reportsTheRefusal() = runTest {
    val waiting = launch { write.task.confirmedOrReported(refusal, refusedWrites, TIMEOUT) }
    runCurrent()

    waiting.cancel()
    runCurrent()
    assertTrue(waiting.isCancelled)
    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)

    write.setException(FirebaseFirestoreException("refused", Code.PERMISSION_DENIED))

    assertEquals(listOf(refusal), refusedWrites.refused.value)
  }

  @Test
  fun confirmedOrReported_whenTheCallerIsCancelledThenConfirmed_reportsNothing() = runTest {
    val waiting = launch { write.task.confirmedOrReported(refusal, refusedWrites, TIMEOUT) }
    runCurrent()

    waiting.cancel()
    runCurrent()
    write.setResult(null)

    assertTrue(waiting.isCancelled)
    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)
  }

  private companion object {
    val TIMEOUT = 10.seconds
  }
}
