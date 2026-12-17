// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.Synced
import com.swent.shifter.model.event.EventCoverRepositoryException
import com.swent.shifter.model.event.EventRepositoryException
import com.swent.shifter.model.membership.MembershipRequestRepositoryException
import com.swent.shifter.utils.MainDispatcherRule
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MyEventsViewModelTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

  private fun card(id: String, badge: EventBadge) =
      EventCardUi(
          id = id,
          title = "Event $id",
          dateLabel = "Sat 14 Jun 2025",
          timeLabel = "08:00 – 14:00",
          badge = badge,
          footer = EventCardFooter.VOLUNTEER,
      )

  private val confirmed = card("confirmed", EventBadge.CONFIRMED)
  private val pending = card("pending", EventBadge.PENDING_APPROVAL)
  private val preparation = card("preparation", EventBadge.IN_PREPARATION)
  private val ongoing = card("ongoing", EventBadge.ONGOING)
  private val ended = card("ended", EventBadge.ENDED)

  private val withCover = card("withCover", EventBadge.CONFIRMED).copy(hasCover = true)
  private val photo = mockk<ImageBitmap>()
  private val photos = mapOf(withCover.id to photo)

  /** The events whose cover was read, in order. */
  private val coversRead = mutableListOf<String>()

  /** When set, every cover read throws it, as the backend failing would. */
  private var coverFailure: Exception? = null

  /** Reads the covers of [photos], unless [coverFailure] is set. */
  private val covers = EventCoverReader { eventId ->
    coversRead += eventId
    coverFailure?.let { throw it }
    photos[eventId]
  }

  private fun viewModel(loader: MyEventsLoader) = MyEventsViewModel(loader, covers)

  /** A loader following [cards], as one following the backend does. */
  private fun following(cards: Flow<List<EventCardUi>>) = followingSynced(cards.map { Synced(it) })

  /** A loader following [cards], each marked as the cache's or the backend's. */
  private fun followingSynced(cards: Flow<Synced<List<EventCardUi>>>) =
      object : MyEventsLoader {
        override suspend fun load() = cards.first().value

        override fun cards() = cards
      }

  @Test
  fun cardsFromTheCache_withoutATracker_neverSayOffline() = runTest {
    // The organizer's list, whose cards read offline are not marked, never says it is offline.
    val cards = MutableSharedFlow<Synced<List<EventCardUi>>>(replay = 1)
    val viewModel = viewModel(followingSynced(cards))

    cards.emit(Synced(listOf(preparation), fromCache = true))
    advanceTimeBy(MyEventsViewModel.OFFLINE_GRACE_MILLIS * 2)

    assertFalse(viewModel.uiState.value.offline)
    assertEquals(null, viewModel.uiState.value.lastSyncedAt)
  }

  @Test
  fun refresh_noCardInTheCache_isNotANewUserUntilTheBackendConfirms() = runTest {
    val cards = MutableSharedFlow<Synced<List<EventCardUi>>>(replay = 1)
    val viewModel = viewModel(followingSynced(cards))

    cards.emit(Synced(emptyList(), fromCache = true))
    advanceUntilIdle()
    assertTrue(viewModel.uiState.value.fromCache)
    assertFalse(viewModel.uiState.value.hasNoEvents)

    cards.emit(Synced(emptyList()))
    advanceUntilIdle()
    assertFalse(viewModel.uiState.value.fromCache)
    assertTrue(viewModel.uiState.value.hasNoEvents)
  }

  @Test
  fun init_showsLoadingUntilTheLoaderAnswers() = runTest {
    val answer = CompletableDeferred<List<EventCardUi>>()
    val viewModel = viewModel { answer.await() }
    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.isLoading)

    answer.complete(listOf(confirmed))
    advanceUntilIdle()

    assertFalse(viewModel.uiState.value.isLoading)
    assertEquals(listOf(confirmed), viewModel.uiState.value.upcoming)
  }

  @Test
  fun load_putsEndedEventsInPastAndTheOthersInUpcoming() = runTest {
    val viewModel = viewModel { listOf(confirmed, ended, pending, preparation, ongoing) }
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(listOf(confirmed, pending, preparation, ongoing), state.upcoming)
    assertEquals(listOf(ended), state.past)
    assertFalse(state.loadFailed)
  }

  @Test
  fun load_offersToSwitchOnlyToTheUpcomingEventsTheUserCanEnter() = runTest {
    val rejected = card("rejected", EventBadge.REJECTED)
    val viewModel = viewModel { listOf(confirmed, ended, pending, rejected, preparation, ongoing) }
    advanceUntilIdle()

    // Neither a pending nor a rejected application lets the user in, and an ended event is past.
    assertEquals(
        listOf(confirmed, preparation, ongoing),
        viewModel.uiState.value.switchable(confirmed.id),
    )
  }

  @Test
  fun load_offersToSwitchFromAPastEventFirst() = runTest {
    val viewModel = viewModel { listOf(confirmed, ended) }
    advanceUntilIdle()

    // Inside an ended event, the menu still shows it, ticked, before the upcoming ones.
    assertEquals(listOf(ended, confirmed), viewModel.uiState.value.switchable(ended.id))
  }

  @Test
  fun selectTab_changesTheVisibleEvents() = runTest {
    val viewModel = viewModel { listOf(confirmed, ended) }
    advanceUntilIdle()

    assertEquals(EventTab.UPCOMING, viewModel.uiState.value.selectedTab)
    assertEquals(listOf(confirmed), viewModel.uiState.value.visibleEvents)

    viewModel.selectTab(EventTab.PAST)

    assertEquals(EventTab.PAST, viewModel.uiState.value.selectedTab)
    assertEquals(listOf(ended), viewModel.uiState.value.visibleEvents)
  }

  @Test
  fun loaderFailure_isReportedWithoutItsMessage() = runTest {
    val viewModel = viewModel { throw IllegalStateException("PERMISSION_DENIED: …") }
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.isLoading)
    assertTrue(state.loadFailed)
    assertTrue(state.upcoming.isEmpty())
  }

  @Test
  fun refresh_cancelsTheLoadStillRunning() = runTest {
    val stale = CompletableDeferred<List<EventCardUi>>()
    var calls = 0
    val viewModel = viewModel {
      calls++
      if (calls == 1) stale.await() else listOf(ongoing)
    }
    advanceUntilIdle()

    // The second load answers first, then the first one finishes with older data.
    viewModel.refresh()
    advanceUntilIdle()
    stale.complete(listOf(confirmed))
    advanceUntilIdle()

    assertEquals(listOf(ongoing), viewModel.uiState.value.upcoming)
    assertFalse(viewModel.uiState.value.isLoading)
  }

  @Test
  fun refresh_clearsTheErrorAndKeepsTheSelectedTab() = runTest {
    var fail = true
    val viewModel = viewModel {
      if (fail) throw IllegalStateException("offline") else listOf(ended)
    }
    advanceUntilIdle()
    viewModel.selectTab(EventTab.PAST)

    fail = false
    viewModel.refresh()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.loadFailed)
    assertEquals(EventTab.PAST, state.selectedTab)
    assertEquals(listOf(ended), state.visibleEvents)
  }

  @Test
  fun factory_createsAViewModelUsingTheLoader() = runTest {
    val viewModel =
        MyEventsViewModel.factory(
                loader = { listOf(ongoing, withCover) },
                covers = { photos.getValue(it) },
            )
            .create(MyEventsViewModel::class.java, CreationExtras.Empty)
    advanceUntilIdle()

    assertEquals(listOf(ongoing, withCover), viewModel.uiState.value.upcoming)
    assertEquals(mapOf(withCover.id to photo), viewModel.uiState.value.covers)
  }

  @Test
  fun refresh_requestDecidedWhileShown_showsEachDecision() = runTest {
    val cards = MutableSharedFlow<List<EventCardUi>>(replay = 1)
    val viewModel = viewModel(following(cards))
    val accepted = card(pending.id, EventBadge.CONFIRMED)
    val rejected = card(pending.id, EventBadge.REJECTED)

    cards.emit(listOf(pending))
    advanceUntilIdle()
    assertEquals(listOf(pending), viewModel.uiState.value.upcoming)

    cards.emit(listOf(accepted))
    advanceUntilIdle()
    assertEquals(listOf(accepted), viewModel.uiState.value.upcoming)

    cards.emit(listOf(rejected))
    advanceUntilIdle()
    assertEquals(listOf(rejected), viewModel.uiState.value.upcoming)
    assertFalse(viewModel.uiState.value.isLoading)
  }

  @Test
  fun refresh_failingAfterCardsShown_keepsThemAndFollowsAgain() = runTest {
    // Backend failures that may clear, from the requests followed or from an event read.
    for (failure in
        listOf(
            MembershipRequestRepositoryException.Unavailable(),
            EventRepositoryException.Unavailable(),
        )) {
      var follows = 0
      val accepted = card(pending.id, EventBadge.CONFIRMED)
      val cards = flow {
        if (follows++ == 0) {
          emit(listOf(pending))
          throw failure
        }
        emit(listOf(accepted))
        awaitCancellation()
      }
      val viewModel = viewModel(following(cards))
      runCurrent()

      assertTrue(viewModel.uiState.value.loadFailed)
      assertEquals(listOf(pending), viewModel.uiState.value.upcoming)

      advanceTimeBy(MyEventsViewModel.RETRY_DELAY_MILLIS + 1)

      assertFalse(viewModel.uiState.value.loadFailed)
      assertEquals(listOf(accepted), viewModel.uiState.value.upcoming)
      assertEquals(2, follows)
    }
  }

  @Test
  fun refresh_refusedAfterCardsShown_keepsThemAndStopsFollowing() = runTest {
    // Failures that will not clear by themselves: following again would only read for nothing.
    for (failure in
        listOf(
            MembershipRequestRepositoryException.PermissionDenied(),
            EventRepositoryException.PermissionDenied(),
            IllegalStateException("My Events needs a signed-in user"),
        )) {
      var follows = 0
      val cards = flow {
        follows++
        emit(listOf(pending))
        throw failure
      }
      val viewModel = viewModel(following(cards))
      runCurrent()

      advanceTimeBy(MyEventsViewModel.RETRY_DELAY_MILLIS + 1)

      assertEquals(1, follows)
      assertTrue(viewModel.uiState.value.loadFailed)
      assertFalse(viewModel.uiState.value.isLoading)
      assertEquals(listOf(pending), viewModel.uiState.value.upcoming)
    }
  }

  @Test
  fun covers_ofTheEventsWithOne_areReadAndShown() = runTest {
    val viewModel = viewModel { listOf(confirmed, withCover) }
    advanceUntilIdle()

    assertEquals(listOf(withCover.id), coversRead)
    assertEquals(mapOf(withCover.id to photo), viewModel.uiState.value.covers)
  }

  @Test
  fun covers_ofAnEventWithout_areNeverRead() = runTest {
    val viewModel = viewModel { listOf(confirmed, ended) }
    advanceUntilIdle()

    assertTrue(coversRead.isEmpty())
    assertTrue(viewModel.uiState.value.covers.isEmpty())
  }

  @Test
  fun covers_cardsFollowed_areReadOnlyOnce() = runTest {
    val cards = MutableSharedFlow<List<EventCardUi>>(replay = 1)
    val viewModel = viewModel(following(cards))

    cards.emit(listOf(withCover))
    advanceUntilIdle()
    cards.emit(listOf(withCover.copy(badge = EventBadge.ONGOING)))
    advanceUntilIdle()
    viewModel.refresh()
    advanceUntilIdle()

    assertEquals(listOf(withCover.id), coversRead)
    assertEquals(mapOf(withCover.id to photo), viewModel.uiState.value.covers)
  }

  @Test
  fun covers_withoutAPhotoOrUndecodable_keepTheDefaultCover() = runTest {
    // The reader answers null for this event, as for a cover missing or that does not decode.
    val unreadable = card("unreadable", EventBadge.CONFIRMED).copy(hasCover = true)
    val viewModel = viewModel { listOf(unreadable) }
    advanceUntilIdle()
    viewModel.refresh()
    advanceUntilIdle()

    assertEquals(listOf(unreadable.id), coversRead)
    assertTrue(viewModel.uiState.value.covers.isEmpty())
    assertFalse(viewModel.uiState.value.loadFailed)
  }

  @Test
  fun covers_readFailure_showsTheCardsWithoutErrorAndRetriesAtTheNextRefresh() = runTest {
    // Offline, a cover never seen is not in the cache.
    coverFailure = EventCoverRepositoryException.Unavailable()
    val viewModel = viewModel { listOf(withCover) }
    advanceUntilIdle()

    var state = viewModel.uiState.value
    assertEquals(listOf(withCover), state.upcoming)
    assertTrue(state.covers.isEmpty())
    assertFalse(state.loadFailed)

    coverFailure = null
    viewModel.refresh()
    advanceUntilIdle()

    state = viewModel.uiState.value
    assertEquals(listOf(withCover.id, withCover.id), coversRead)
    assertEquals(mapOf(withCover.id to photo), state.covers)
  }

  @Test
  fun covers_ofACardGone_areDroppedAndReadAgainWhenItComesBack() = runTest {
    val cards = MutableSharedFlow<List<EventCardUi>>(replay = 1)
    val viewModel = viewModel(following(cards))
    cards.emit(listOf(withCover))
    advanceUntilIdle()

    cards.emit(listOf(confirmed))
    advanceUntilIdle()
    assertTrue(viewModel.uiState.value.covers.isEmpty())

    cards.emit(listOf(withCover))
    advanceUntilIdle()
    assertEquals(listOf(withCover.id, withCover.id), coversRead)
    assertEquals(mapOf(withCover.id to photo), viewModel.uiState.value.covers)
  }

  @Test
  fun covers_ofACardGoneWhileRead_areNotKept() = runTest {
    val cards = MutableSharedFlow<List<EventCardUi>>(replay = 1)
    val read = CompletableDeferred<Unit>()
    val viewModel =
        MyEventsViewModel(following(cards)) { eventId ->
          read.await()
          photos[eventId]
        }
    cards.emit(listOf(withCover))
    advanceUntilIdle()

    cards.emit(listOf(confirmed))
    advanceUntilIdle()
    read.complete(Unit)
    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.covers.isEmpty())
  }

  @Test
  fun onEventDeleted_takesItsCardOffAtOnce() = runTest {
    // #1231: the list, kept while the event was open, still holds the event just deleted.
    val cards = MutableSharedFlow<List<EventCardUi>>(replay = 1)
    val viewModel = viewModel(following(cards))
    cards.emit(listOf(preparation, withCover, ended))
    advanceUntilIdle()

    viewModel.onEventDeleted(withCover.id)
    viewModel.onEventDeleted(ended.id)

    val state = viewModel.uiState.value
    assertEquals(listOf(preparation), state.upcoming)
    assertTrue(state.past.isEmpty())
    assertTrue(state.covers.isEmpty())
  }

  @Test
  fun onEventDeleted_readStillHoldingTheEvent_doesNotBringItBack() = runTest {
    // A stale read on the same following; in the app, the refresh on return reads after the
    // deletion instead, and that is what keeps the card away there.
    val cards = MutableSharedFlow<List<EventCardUi>>(replay = 1)
    val viewModel = viewModel(following(cards))
    cards.emit(listOf(preparation, confirmed))
    advanceUntilIdle()

    viewModel.onEventDeleted(confirmed.id)
    cards.emit(listOf(preparation, confirmed))
    advanceUntilIdle()

    assertEquals(listOf(preparation), viewModel.uiState.value.upcoming)
  }
}
