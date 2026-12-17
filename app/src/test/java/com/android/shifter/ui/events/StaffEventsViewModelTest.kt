// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.Synced
import com.swent.shifter.model.event.EventRepositoryException
import com.swent.shifter.model.membership.MembershipRequestRepositoryException
import com.swent.shifter.model.sync.FakeSyncTimeRepository
import com.swent.shifter.model.sync.SyncScope
import com.swent.shifter.utils.MainDispatcherRule
import io.mockk.mockk
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StaffEventsViewModelTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

  private val upcoming = SampleMyEvents.staff.filter { it.badge != EventBadge.ENDED }
  private val past = SampleMyEvents.staff.filter { it.badge == EventBadge.ENDED }

  /** Every request sent to the backend, including the ones it refuses. */
  private val requests = mutableListOf<String>()
  private val withdrawn = mutableListOf<String>()
  private var failure: Exception? = null
  /** When set, each request waits for it, as a slow backend would. */
  private var answer: CompletableDeferred<Unit>? = null
  private val withdrawer = EventWithdrawer { eventId ->
    requests += eventId
    answer?.await()
    failure?.let { throw it }
    // Like the backend, someone who already withdrew is no longer a participant.
    check(eventId !in withdrawn) { "Not a participant of $eventId" }
    withdrawn += eventId
  }

  /** The notices removed, and the failure the backend answers a removal with, when set. */
  private val removed = mutableListOf<String>()
  private var removalFailure: Exception? = null
  private val remover = DeletedEventRemover { eventId ->
    removalFailure?.let { throw it }
    removed += eventId
  }

  private val noCovers = EventCoverReader { null }

  private val syncTimes = FakeSyncTimeRepository()

  private fun viewModel(loader: MyEventsLoader = SampleMyEvents.staffLoader) =
      StaffEventsViewModel(loader, withdrawer, remover, noCovers, { USER }, syncTimes)

  /** A ViewModel following [cards], as it follows the backend's changes. */
  private fun followingViewModel(cards: MutableSharedFlow<List<EventCardUi>>) =
      StaffEventsViewModel(
          object : MyEventsLoader {
            override suspend fun load() = cards.first()

            override fun cards() = cards.map { Synced(it) }
          },
          withdrawer,
          remover,
          noCovers,
          { USER },
          syncTimes,
      )

  @Test
  fun withdraw_removesTheCardOnceTheBackendConfirmed() = runTest {
    val viewModel = viewModel()
    advanceUntilIdle()

    viewModel.withdraw("city-marathon")
    advanceUntilIdle()

    assertEquals(listOf("city-marathon"), withdrawn)
    assertEquals(
        upcoming.map { it.id } - "city-marathon",
        viewModel.uiState.value.upcoming.map { it.id },
    )
    assertEquals(past, viewModel.uiState.value.past)
    assertNull(viewModel.uiState.value.failedWithdrawal)
  }

  @Test
  fun withdrawFailure_keepsTheCardAndReportsIt() = runTest {
    val viewModel = viewModel()
    advanceUntilIdle()
    failure = MembershipRequestRepositoryException.Unavailable()

    viewModel.withdraw("city-marathon")
    advanceUntilIdle()

    assertEquals("city-marathon", viewModel.uiState.value.failedWithdrawal?.target)
    assertEquals(upcoming, viewModel.uiState.value.upcoming)
  }

  @Test
  fun withdraw_whenTheBackendIsUnreachable_canBeRetried() = runTest {
    val viewModel = viewModel()
    advanceUntilIdle()
    failure = MembershipRequestRepositoryException.Unavailable()

    viewModel.withdraw("city-marathon")
    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.failedWithdrawal?.retryable == true)
  }

  @Test
  fun withdraw_whenTheRulesRefuseIt_cannotBeRetried() = runTest {
    // E.g. the organizer rejected the user while the card was still shown.
    val viewModel = viewModel()
    advanceUntilIdle()
    failure = MembershipRequestRepositoryException.PermissionDenied()

    viewModel.withdraw("city-marathon")
    advanceUntilIdle()

    assertEquals("city-marathon", viewModel.uiState.value.failedWithdrawal?.target)
    assertFalse(viewModel.uiState.value.failedWithdrawal?.retryable ?: true)
  }

  @Test
  fun reload_makingTheEventUnwithdrawable_forgetsTheFailedWithdrawal() = runTest {
    val cards = MutableSharedFlow<List<EventCardUi>>(replay = 1)
    val viewModel = followingViewModel(cards)
    cards.emit(SampleMyEvents.staff)
    advanceUntilIdle()
    failure = MembershipRequestRepositoryException.Unavailable()
    viewModel.withdraw("city-marathon")
    advanceUntilIdle()

    // The organizer rejected the user meanwhile: Withdraw is gone, so is its Retry.
    cards.emit(
        SampleMyEvents.staff.map {
          if (it.id == "city-marathon") it.copy(badge = EventBadge.REJECTED) else it
        }
    )
    advanceUntilIdle()

    assertNull(viewModel.uiState.value.failedWithdrawal)
  }

  @Test
  fun reload_removingTheEvent_forgetsTheFailedWithdrawal() = runTest {
    val cards = MutableSharedFlow<List<EventCardUi>>(replay = 1)
    val viewModel = followingViewModel(cards)
    cards.emit(SampleMyEvents.staff)
    advanceUntilIdle()
    failure = MembershipRequestRepositoryException.Unavailable()
    viewModel.withdraw("city-marathon")
    advanceUntilIdle()

    cards.emit(SampleMyEvents.staff.filterNot { it.id == "city-marathon" })
    advanceUntilIdle()

    assertNull(viewModel.uiState.value.failedWithdrawal)
  }

  @Test
  fun reload_keepingTheEventWithdrawable_keepsTheFailedWithdrawal() = runTest {
    val cards = MutableSharedFlow<List<EventCardUi>>(replay = 1)
    val viewModel = followingViewModel(cards)
    cards.emit(SampleMyEvents.staff)
    advanceUntilIdle()
    failure = MembershipRequestRepositoryException.Unavailable()
    viewModel.withdraw("city-marathon")
    advanceUntilIdle()
    val failed = viewModel.uiState.value.failedWithdrawal

    cards.emit(SampleMyEvents.staff)
    advanceUntilIdle()

    assertSame(failed, viewModel.uiState.value.failedWithdrawal)
  }

  @Test
  fun withdraw_failingAgain_reportsANewFailure() = runTest {
    val viewModel = viewModel()
    advanceUntilIdle()
    failure = MembershipRequestRepositoryException.Unavailable()
    viewModel.withdraw("city-marathon")
    advanceUntilIdle()
    val first = viewModel.uiState.value.failedWithdrawal

    viewModel.withdraw("city-marathon")
    advanceUntilIdle()

    // A new instance, so that the screen says the second failure too.
    assertNotSame(first, viewModel.uiState.value.failedWithdrawal)
    assertEquals("city-marathon", viewModel.uiState.value.failedWithdrawal?.target)
  }

  @Test
  fun onErrorShown_forgetsTheFailedWithdrawal() = runTest {
    val viewModel = viewModel()
    advanceUntilIdle()
    failure = MembershipRequestRepositoryException.Unavailable()
    viewModel.withdraw("city-marathon")
    advanceUntilIdle()

    viewModel.onErrorShown()

    assertNull(viewModel.uiState.value.failedWithdrawal)
    assertEquals(upcoming, viewModel.uiState.value.upcoming)
  }

  @Test
  fun withdraw_ofAnotherEventAfterAFailure_forgetsTheFirstOne() = runTest {
    val viewModel = viewModel()
    advanceUntilIdle()
    failure = MembershipRequestRepositoryException.Unavailable()
    viewModel.withdraw("city-marathon")
    advanceUntilIdle()

    failure = null
    viewModel.withdraw("tech-summit")
    advanceUntilIdle()

    assertNull(viewModel.uiState.value.failedWithdrawal)
    assertEquals(listOf("tech-summit"), withdrawn)
  }

  @Test
  fun withdraw_afterAFailure_canBeRetried() = runTest {
    val viewModel = viewModel()
    advanceUntilIdle()
    failure = MembershipRequestRepositoryException.Unavailable()
    viewModel.withdraw("city-marathon")
    advanceUntilIdle()

    failure = null
    // The failed withdrawal released the event: otherwise this second call would be ignored.
    viewModel.withdraw("city-marathon")
    advanceUntilIdle()

    assertNull(viewModel.uiState.value.failedWithdrawal)
    assertEquals(listOf("city-marathon"), withdrawn)
  }

  @Test
  fun withdraw_twiceWhilePending_sendsOneRequest() = runTest {
    val viewModel = viewModel()
    advanceUntilIdle()
    answer = CompletableDeferred()

    viewModel.withdraw("city-marathon")
    advanceUntilIdle()
    viewModel.withdraw("city-marathon")
    advanceUntilIdle()
    answer!!.complete(Unit)
    advanceUntilIdle()

    assertEquals(listOf("city-marathon"), requests)
    assertFalse(viewModel.uiState.value.upcoming.any { it.id == "city-marathon" })
    assertNull(viewModel.uiState.value.failedWithdrawal)
  }

  @Test
  fun withdraw_whilePending_marksTheEventUntilTheBackendAnswers() = runTest {
    val viewModel = viewModel()
    advanceUntilIdle()
    answer = CompletableDeferred()

    viewModel.withdraw("city-marathon")
    advanceUntilIdle()
    assertEquals(setOf("city-marathon"), viewModel.uiState.value.withdrawingIds)

    answer?.complete(Unit)
    advanceUntilIdle()
    assertEquals(emptySet<String>(), viewModel.uiState.value.withdrawingIds)
  }

  @Test
  fun withdraw_failing_stopsMarkingTheEventAndKeepsItsCard() = runTest {
    val viewModel = viewModel()
    advanceUntilIdle()
    answer = CompletableDeferred()
    failure = MembershipRequestRepositoryException.Unavailable()

    viewModel.withdraw("city-marathon")
    advanceUntilIdle()
    assertEquals(setOf("city-marathon"), viewModel.uiState.value.withdrawingIds)

    answer?.complete(Unit)
    advanceUntilIdle()
    assertEquals(emptySet<String>(), viewModel.uiState.value.withdrawingIds)
    assertEquals(upcoming, viewModel.uiState.value.upcoming)
  }

  @Test
  fun withdraw_ofTwoEventsWhilePending_marksBoth() = runTest {
    val viewModel = viewModel()
    advanceUntilIdle()
    answer = CompletableDeferred()

    viewModel.withdraw("city-marathon")
    viewModel.withdraw("tech-summit")
    advanceUntilIdle()

    assertEquals(setOf("city-marathon", "tech-summit"), viewModel.uiState.value.withdrawingIds)
  }

  @Test
  fun withdraw_whilePending_staysMarkedAcrossACardRefresh() = runTest {
    val cards = MutableSharedFlow<List<EventCardUi>>(replay = 1)
    val viewModel = followingViewModel(cards)
    cards.emit(SampleMyEvents.staff)
    advanceUntilIdle()
    answer = CompletableDeferred()
    viewModel.withdraw("city-marathon")
    advanceUntilIdle()

    // The backend's cards change meanwhile, the withdrawal still pending.
    cards.emit(SampleMyEvents.staff.map { it.copy(title = it.title + " (updated)") })
    advanceUntilIdle()

    assertEquals(setOf("city-marathon"), viewModel.uiState.value.withdrawingIds)
  }

  @Test
  fun withdraw_completingOne_keepsTheOtherMarked() = runTest {
    val answers =
        mapOf(
            "city-marathon" to CompletableDeferred<Unit>(),
            "tech-summit" to CompletableDeferred(),
        )
    val viewModel =
        StaffEventsViewModel(
            SampleMyEvents.staffLoader,
            { eventId -> answers.getValue(eventId).await() },
            remover,
            noCovers,
            { USER },
            syncTimes,
        )
    advanceUntilIdle()
    viewModel.withdraw("city-marathon")
    viewModel.withdraw("tech-summit")
    advanceUntilIdle()

    answers.getValue("city-marathon").complete(Unit)
    advanceUntilIdle()

    assertEquals(setOf("tech-summit"), viewModel.uiState.value.withdrawingIds)
  }

  @Test
  fun withdraw_ofAnotherEventWhilePending_isSent() = runTest {
    val viewModel = viewModel()
    advanceUntilIdle()
    answer = CompletableDeferred()

    viewModel.withdraw("city-marathon")
    viewModel.withdraw("tech-summit")
    advanceUntilIdle()
    answer!!.complete(Unit)
    advanceUntilIdle()

    assertEquals(listOf("city-marathon", "tech-summit"), requests)
    assertEquals(listOf("city-marathon", "tech-summit"), withdrawn)
  }

  @Test
  fun refresh_answeredAfterAWithdrawal_doesNotBringTheEventBack() = runTest {
    // The reload reads the events before the withdrawal reaches the backend, and answers after.
    val reload = CompletableDeferred<List<EventCardUi>>()
    var loads = 0
    val viewModel =
        StaffEventsViewModel(
            { if (loads++ == 0) SampleMyEvents.staff else reload.await() },
            withdrawer,
            remover,
            noCovers,
            { USER },
            syncTimes,
        )
    advanceUntilIdle()

    viewModel.refresh()
    viewModel.withdraw("city-marathon")
    advanceUntilIdle()
    reload.complete(SampleMyEvents.staff)
    advanceUntilIdle()

    assertFalse(viewModel.uiState.value.upcoming.any { it.id == "city-marathon" })
    assertFalse(viewModel.uiState.value.isLoading)
  }

  @Test
  fun refresh_afterAWithdrawal_showsWhatTheBackendSays() = runTest {
    // The sample loader still lists the event, as after joining it again.
    val viewModel = viewModel()
    advanceUntilIdle()
    viewModel.withdraw("city-marathon")
    advanceUntilIdle()

    // Joined again later: a load that started after the withdrawal lists it.
    viewModel.refresh()
    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.upcoming.any { it.id == "city-marathon" })
  }

  @Test
  fun withdraw_thenAppliedAgainWhileFollowed_showsTheCardBack() = runTest {
    val cards = MutableSharedFlow<List<EventCardUi>>(replay = 1)
    val viewModel = followingViewModel(cards)
    val withoutIt = SampleMyEvents.staff.filterNot { it.id == "city-marathon" }
    cards.emit(SampleMyEvents.staff)
    advanceUntilIdle()

    viewModel.withdraw("city-marathon")
    advanceUntilIdle()
    // Read before the backend applied the withdrawal: the card stays away.
    cards.emit(SampleMyEvents.staff)
    advanceUntilIdle()
    assertFalse(viewModel.uiState.value.upcoming.any { it.id == "city-marathon" })

    // The withdrawal applied, then a new application: the card is back.
    cards.emit(withoutIt)
    advanceUntilIdle()
    cards.emit(SampleMyEvents.staff)
    advanceUntilIdle()
    assertTrue(viewModel.uiState.value.upcoming.any { it.id == "city-marathon" })
  }

  @Test
  fun factory_createsAViewModelUsingTheLoaderAndTheWithdrawer() = runTest {
    val viewModel =
        StaffEventsViewModel.factory(
                SampleMyEvents.staffLoader,
                withdrawer,
                remover,
                noCovers,
                { USER },
                syncTimes,
            )
            .create(StaffEventsViewModel::class.java, CreationExtras.Empty)
    advanceUntilIdle()

    viewModel.withdraw("tech-summit")
    advanceUntilIdle()

    assertEquals(listOf("tech-summit"), withdrawn)
    assertFalse(viewModel.uiState.value.upcoming.any { it.id == "tech-summit" })
  }

  @Test
  fun withdraw_dropsTheCoverOfTheEvent() = runTest {
    val photo = mockk<ImageBitmap>()
    val cards =
        SampleMyEvents.staff.map { if (it.id == "city-marathon") it.copy(hasCover = true) else it }
    val viewModel =
        StaffEventsViewModel({ cards }, withdrawer, remover, { photo }, { USER }, syncTimes)
    advanceUntilIdle()
    assertEquals(mapOf("city-marathon" to photo), viewModel.uiState.value.covers)

    viewModel.withdraw("city-marathon")
    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.covers.isEmpty())
  }

  private val deletedCard =
      EventCardUi(
          id = "gone",
          title = "Closing party",
          dateLabel = "Sat 14 Jun 2025",
          timeLabel = "08:00 – 14:00",
          badge = EventBadge.DELETED,
          footer = EventCardFooter.DELETED,
      )

  private fun viewModelWithADeletedCard() = viewModel({ SampleMyEvents.staff + deletedCard })

  @Test
  fun removalFailure_afterAWithdrawFailure_replacesIt() = runTest {
    val viewModel = viewModelWithADeletedCard()
    advanceUntilIdle()
    failure = MembershipRequestRepositoryException.Unavailable()
    viewModel.withdraw("city-marathon")
    advanceUntilIdle()
    removalFailure = EventRepositoryException.Unavailable(Exception("offline"))

    viewModel.removeDeletedEvent("gone")
    advanceUntilIdle()

    assertEquals("gone", viewModel.uiState.value.failedRemoval?.target)
    assertNull(viewModel.uiState.value.failedWithdrawal)
  }

  @Test
  fun withdrawFailure_afterARemovalFailure_replacesIt() = runTest {
    val viewModel = viewModelWithADeletedCard()
    advanceUntilIdle()
    removalFailure = EventRepositoryException.Unavailable(Exception("offline"))
    viewModel.removeDeletedEvent("gone")
    advanceUntilIdle()
    failure = MembershipRequestRepositoryException.Unavailable()

    viewModel.withdraw("city-marathon")
    advanceUntilIdle()

    assertEquals("city-marathon", viewModel.uiState.value.failedWithdrawal?.target)
    assertNull(viewModel.uiState.value.failedRemoval)
  }

  @Test
  fun removeDeletedEvent_removesTheCardOnceTheBackendConfirmed() = runTest {
    val viewModel = viewModelWithADeletedCard()
    advanceUntilIdle()

    viewModel.removeDeletedEvent("gone")
    advanceUntilIdle()

    assertEquals(listOf("gone"), removed)
    assertFalse(viewModel.uiState.value.upcoming.any { it.id == "gone" })
    assertNull(viewModel.uiState.value.failedRemoval)
    assertEquals(upcoming, viewModel.uiState.value.upcoming)
  }

  @Test
  fun removeDeletedEvent_failure_keepsTheCardAndReportsIt() = runTest {
    val viewModel = viewModelWithADeletedCard()
    advanceUntilIdle()
    removalFailure = EventRepositoryException.Unavailable(Exception("offline"))

    viewModel.removeDeletedEvent("gone")
    advanceUntilIdle()

    assertEquals("gone", viewModel.uiState.value.failedRemoval?.target)
    assertTrue(viewModel.uiState.value.failedRemoval?.retryable == true)
    assertTrue(viewModel.uiState.value.upcoming.any { it.id == "gone" })
    assertTrue(removed.isEmpty())
  }

  @Test
  fun removeDeletedEvent_refusedByTheRules_cannotBeRetried() = runTest {
    val viewModel = viewModelWithADeletedCard()
    advanceUntilIdle()
    removalFailure = EventRepositoryException.PermissionDenied(Exception("denied"))

    viewModel.removeDeletedEvent("gone")
    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.failedRemoval?.retryable == false)
  }

  @Test
  fun removeDeletedEvent_afterAFailure_canBeRetried() = runTest {
    val viewModel = viewModelWithADeletedCard()
    advanceUntilIdle()
    removalFailure = EventRepositoryException.Unavailable(Exception("offline"))
    viewModel.removeDeletedEvent("gone")
    advanceUntilIdle()
    removalFailure = null

    viewModel.removeDeletedEvent("gone")
    advanceUntilIdle()

    assertEquals(listOf("gone"), removed)
    assertNull(viewModel.uiState.value.failedRemoval)
    assertFalse(viewModel.uiState.value.upcoming.any { it.id == "gone" })
  }

  @Test
  fun removeDeletedEvent_calledTwiceWhilePending_removesOnce() = runTest {
    val waiting = CompletableDeferred<Unit>()
    val slow =
        StaffEventsViewModel(
            { SampleMyEvents.staff + deletedCard },
            withdrawer,
            { eventId ->
              waiting.await()
              removed += eventId
            },
            noCovers,
            { USER },
            syncTimes,
        )
    advanceUntilIdle()

    slow.removeDeletedEvent("gone")
    slow.removeDeletedEvent("gone")
    waiting.complete(Unit)
    advanceUntilIdle()

    assertEquals(listOf("gone"), removed)
  }

  @Test
  fun onErrorShown_forgetsAFailedRemoval() = runTest {
    val viewModel = viewModelWithADeletedCard()
    advanceUntilIdle()
    removalFailure = EventRepositoryException.Unavailable(Exception("offline"))
    viewModel.removeDeletedEvent("gone")
    advanceUntilIdle()

    viewModel.onErrorShown()

    assertNull(viewModel.uiState.value.failedRemoval)
  }

  @Test
  fun refresh_withoutTheDeletedCard_forgetsItsFailedRemoval() = runTest {
    val cards = MutableSharedFlow<List<EventCardUi>>(replay = 1)
    val viewModel = followingViewModel(cards)
    cards.emit(SampleMyEvents.staff + deletedCard)
    advanceUntilIdle()
    removalFailure = EventRepositoryException.Unavailable(Exception("offline"))
    viewModel.removeDeletedEvent("gone")
    advanceUntilIdle()

    cards.emit(SampleMyEvents.staff)
    advanceUntilIdle()

    assertNull(viewModel.uiState.value.failedRemoval)
  }

  @Test
  fun removeDeletedEvent_cancelled_isNotReportedAsAFailure() = runTest {
    val viewModel = viewModelWithADeletedCard()
    advanceUntilIdle()
    removalFailure = CancellationException("cancelled")

    viewModel.removeDeletedEvent("gone")
    advanceUntilIdle()

    assertNull(viewModel.uiState.value.failedRemoval)
    assertTrue(viewModel.uiState.value.upcoming.any { it.id == "gone" })
  }

  /** The phone's clock in the tests, moved by hand. */
  private var now = EARLIER

  /** A ViewModel following [cards], each marked as the cache's or the backend's, for [user]. */
  private fun syncedViewModel(
      cards: MutableSharedFlow<Synced<List<EventCardUi>>>,
      user: String? = USER,
  ) =
      StaffEventsViewModel(
          object : MyEventsLoader {
            override suspend fun load() = cards.first().value

            override fun cards() = cards
          },
          withdrawer,
          remover,
          noCovers,
          { user },
          syncTimes,
          { now },
      )

  private suspend fun storedSyncTime(): Instant? =
      syncTimes.lastSynced(USER, SyncScope.MyEvents).first()

  /** Cards read from the backend at [EARLIER], then from the cache at [LATER]. */
  private suspend fun TestScope.syncThenLoseTheConnection(
      cards: MutableSharedFlow<Synced<List<EventCardUi>>>
  ) {
    cards.emit(Synced(SampleMyEvents.staff))
    advanceUntilIdle()
    now = LATER
    cards.emit(Synced(SampleMyEvents.staff, fromCache = true))
    runCurrent()
  }

  @Test
  fun cardsFromTheServer_keepTheSyncTime_withoutAnyNotice() = runTest {
    val cards = MutableSharedFlow<Synced<List<EventCardUi>>>(replay = 1)
    val viewModel = syncedViewModel(cards)

    cards.emit(Synced(SampleMyEvents.staff))
    advanceUntilIdle()

    assertFalse(viewModel.uiState.value.offline)
    assertEquals(EARLIER, storedSyncTime())
    assertEquals(EARLIER, viewModel.uiState.value.lastSyncedAt)
  }

  @Test
  fun connectionLost_afterASync_saysWhenItWentOffline_afterTheGrace() = runTest {
    val cards = MutableSharedFlow<Synced<List<EventCardUi>>>(replay = 1)
    val viewModel = syncedViewModel(cards)

    syncThenLoseTheConnection(cards)
    advanceTimeBy(MyEventsViewModel.OFFLINE_GRACE_MILLIS - 1)
    assertFalse(viewModel.uiState.value.offline)
    advanceTimeBy(2)

    assertTrue(viewModel.uiState.value.offline)
    assertEquals(LATER, viewModel.uiState.value.lastSyncedAt)
    assertEquals(
        SampleMyEvents.staff.size,
        viewModel.uiState.value.let { it.upcoming + it.past }.size,
    )
  }

  /** A refresh reads the cache again: the notice must not go away until that read is known. */
  @Test
  fun refresh_whileOffline_keepsTheNotice() = runTest {
    val cards = MutableSharedFlow<Synced<List<EventCardUi>>>(replay = 1)
    val viewModel = syncedViewModel(cards)
    syncThenLoseTheConnection(cards)
    advanceTimeBy(MyEventsViewModel.OFFLINE_GRACE_MILLIS + 1)
    assertTrue(viewModel.uiState.value.offline)

    viewModel.refresh()
    assertTrue(viewModel.uiState.value.offline)
    // Not past the grace: a reset of the notice would still show here.
    runCurrent()

    assertTrue(viewModel.uiState.value.offline)
    assertEquals(LATER, viewModel.uiState.value.lastSyncedAt)
  }

  @Test
  fun offlineAndNeverSynced_saysOfflineWithoutATime() = runTest {
    val cards = MutableSharedFlow<Synced<List<EventCardUi>>>(replay = 1)
    val viewModel = syncedViewModel(cards)

    cards.emit(Synced(SampleMyEvents.staff, fromCache = true))
    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.offline)
    assertNull(viewModel.uiState.value.lastSyncedAt)
    assertNull(storedSyncTime())
  }

  @Test
  fun offlineFromTheStart_keepsTheTimeOfAnEarlierVisit() = runTest {
    syncTimes.markSynced(USER, SyncScope.MyEvents, EARLIER)
    val cards = MutableSharedFlow<Synced<List<EventCardUi>>>(replay = 1)
    val viewModel = syncedViewModel(cards)
    now = LATER

    cards.emit(Synced(SampleMyEvents.staff, fromCache = true))
    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.offline)
    assertEquals(EARLIER, viewModel.uiState.value.lastSyncedAt)
  }

  @Test
  fun backOnline_syncsAgain_andClearsTheNotice() = runTest {
    val cards = MutableSharedFlow<Synced<List<EventCardUi>>>(replay = 1)
    val viewModel = syncedViewModel(cards)
    syncThenLoseTheConnection(cards)
    advanceUntilIdle()
    assertTrue(viewModel.uiState.value.offline)

    now = LATEST
    cards.emit(Synced(SampleMyEvents.staff))
    runCurrent()

    assertFalse(viewModel.uiState.value.offline)
    assertEquals(LATEST, storedSyncTime())
  }

  @Test
  fun backOnline_whileTheSyncTimeIsSaved_clearsTheNoticeAtOnce() = runTest {
    // A slow write of the time must not let the grace of the read from the cache say offline.
    val cards = MutableSharedFlow<Synced<List<EventCardUi>>>(replay = 1)
    val viewModel = syncedViewModel(cards)
    cards.emit(Synced(SampleMyEvents.staff, fromCache = true))
    advanceTimeBy(MyEventsViewModel.OFFLINE_GRACE_MILLIS - 500)
    val write = CompletableDeferred<Unit>()
    syncTimes.writeGate = write

    cards.emit(Synced(SampleMyEvents.staff))
    advanceTimeBy(MyEventsViewModel.OFFLINE_GRACE_MILLIS)

    assertFalse(viewModel.uiState.value.offline)
    write.complete(Unit)
    runCurrent()
    assertEquals(EARLIER, storedSyncTime())
  }

  @Test
  fun nobodySignedIn_keepsNoTime_andShowsTheCards() = runTest {
    val cards = MutableSharedFlow<Synced<List<EventCardUi>>>(replay = 1)
    val viewModel = syncedViewModel(cards, user = null)

    cards.emit(Synced(SampleMyEvents.staff))
    advanceUntilIdle()
    cards.emit(Synced(SampleMyEvents.staff, fromCache = true))
    advanceUntilIdle()

    assertNull(storedSyncTime())
    assertNull(viewModel.uiState.value.lastSyncedAt)
    assertFalse(viewModel.uiState.value.offline)
    assertNotNull(viewModel.uiState.value.upcoming.firstOrNull())
  }

  private companion object {
    const val USER = "volunteer-1"
    val EARLIER: Instant = Instant.parse("2026-12-10T08:12:00Z")
    val LATER: Instant = Instant.parse("2026-12-10T09:30:00Z")
    val LATEST: Instant = Instant.parse("2026-12-10T10:00:00Z")
  }
}
