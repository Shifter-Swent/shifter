// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.sync

import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.sync.PendingWrites
import com.swent.shifter.model.theme.FakeThemeRepository
import com.swent.shifter.model.user.FakeAccountLocalData
import com.swent.shifter.ui.sync.PendingWritesStatus.NONE
import com.swent.shifter.ui.sync.PendingWritesStatus.SENT
import com.swent.shifter.ui.sync.PendingWritesStatus.WAITING
import com.swent.shifter.utils.MainDispatcherRule
import io.mockk.mockk
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test

/** What the pill says about the changes made on the phone, from Firestore's queue (#1109). */
class PendingWritesViewModelTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  /** Answers each wait with [answer], sent at once by default, and counts the waits asked. */
  private class FakePendingWrites : PendingWrites {
    var answer = CompletableDeferred(true)
    var asked = 0

    override suspend fun awaitSent(): Boolean {
      asked++
      return answer.await()
    }
  }

  private val pendingWrites = FakePendingWrites()
  // Lazy, so it is built once the rule has replaced the main dispatcher.
  private val viewModel by lazy { PendingWritesViewModel(pendingWrites) }
  private val seen = mutableListOf<PendingWritesStatus>()

  private fun TestScope.collect() {
    backgroundScope.launch { viewModel.status.collect { seen += it } }
    runCurrent()
  }

  private fun TestScope.after(duration: Duration) {
    advanceTimeBy(duration + 1.milliseconds)
    runCurrent()
  }

  @Test
  fun status_whenTheWritesAreSentAtOnce_staysNone() = runTest {
    collect()
    after(PendingWritesViewModel.GRACE * 5)

    assertEquals(listOf(NONE), seen)
  }

  @Test
  fun status_whenTheWaitOutlastsTheGrace_waitsThenSaysSentThenNothing() = runTest {
    pendingWrites.answer = CompletableDeferred()
    collect()

    after(PendingWritesViewModel.GRACE)
    assertEquals(WAITING, viewModel.status.value)

    pendingWrites.answer.complete(true)
    runCurrent()
    assertEquals(SENT, viewModel.status.value)

    after(PendingWritesViewModel.SENT_SHOWN)
    assertEquals(listOf(NONE, WAITING, SENT, NONE), seen)
  }

  @Test
  fun status_whenTheWaitIsGivenUp_saysNothingWasSent() = runTest {
    pendingWrites.answer = CompletableDeferred()
    collect()
    after(PendingWritesViewModel.GRACE)

    pendingWrites.answer.complete(false)
    runCurrent()

    assertEquals(listOf(NONE, WAITING, NONE), seen)
  }

  @Test
  fun status_afterTheChangesWereSent_showsANewWaitAtTheNextAsk() = runTest {
    pendingWrites.answer = CompletableDeferred()
    collect()
    after(PendingWritesViewModel.GRACE)
    pendingWrites.answer.complete(true)
    after(PendingWritesViewModel.SENT_SHOWN)

    pendingWrites.answer = CompletableDeferred()
    after(PendingWritesViewModel.POLL + PendingWritesViewModel.GRACE)

    assertEquals(listOf(NONE, WAITING, SENT, NONE, WAITING), seen)
  }

  @Test
  fun status_withoutCollector_asksNothing() = runTest {
    after(PendingWritesViewModel.GRACE * 5)

    assertEquals(0, pendingWrites.asked)
    assertEquals(NONE, viewModel.status.value)
  }

  @Test
  fun factory_readsThePendingWritesOfTheProvider() = runTest {
    val repositories =
        RepositoryProvider(
            mockk(),
            mockk(),
            mockk(),
            mockk(),
            mockk(),
            mockk(),
            mockk(),
            mockk(),
            mockk(),
            mockk(),
            mockk(),
            mockk(),
            mockk(),
            mockk(),
            FakeAccountLocalData(),
            mockk(),
            mockk(),
            FakeThemeRepository(),
            mockk(),
            pendingWrites = pendingWrites,
        )
    pendingWrites.answer = CompletableDeferred()

    val created =
        PendingWritesViewModel.factory(repositories)
            .create(PendingWritesViewModel::class.java, CreationExtras.Empty)
    backgroundScope.launch { created.status.collect {} }
    after(PendingWritesViewModel.GRACE)

    assertSame(WAITING, created.status.value)
  }
}
