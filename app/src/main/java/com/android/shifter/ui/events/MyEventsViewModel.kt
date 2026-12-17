// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.Synced
import com.swent.shifter.model.event.EventRepositoryException
import com.swent.shifter.model.membership.MembershipRequestRepositoryException
import com.swent.shifter.model.sync.SyncScope
import com.swent.shifter.model.sync.SyncTimeRepository
import com.swent.shifter.model.sync.SyncTracker
import com.swent.shifter.ui.components.ActionFailure
import com.swent.shifter.ui.components.OFFLINE_NOTICE_GRACE_MILLIS
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Loads the cards of a My Events screen. ViewModels depend on this, never on a backend. */
fun interface MyEventsLoader {
  suspend fun load(): List<EventCardUi>

  /**
   * The cards, then again each time they change, marked [Synced.fromCache] while they come from the
   * phone's cache and may miss events never read on it. The mark is only reliable for an empty
   * answer: a loader may leave cards read offline unmarked. By default, those of a single [load].
   */
  fun cards(): Flow<Synced<List<EventCardUi>>> = flow { emit(Synced(load())) }
}

/** Withdraws the user from an event they take part in. Throws when the backend refuses or fails. */
fun interface EventWithdrawer {
  suspend fun withdraw(eventId: String)
}

/**
 * Removes the notice that an event the user was in was deleted by its organizer (#802), so its card
 * leaves My events for good. Throws when the backend refuses or fails.
 */
fun interface DeletedEventRemover {
  suspend fun remove(eventId: String)
}

/**
 * State holder of a My Events screen. The staff and the organizer views share it and only differ by
 * the [loader] they are given; [StaffEventsViewModel] adds what only volunteers can do. The cards
 * are followed for as long as the loader's [MyEventsLoader.cards] gives new ones.
 *
 * Cards whose badge is [EventBadge.ENDED] go to the Past tab, every other card to Upcoming.
 *
 * The cover photo of each card that [EventCardUi.hasCover] is read once through [covers] and kept
 * in [MyEventsUiState.covers]: each read downloads the whole JPEG, and the cards come again at
 * every change. Only a read that threw, as when the backend fails, is tried again at the next
 * [refresh]; a read that gave no photo, as when the cover was removed or does not decode, is not
 * tried again until its card leaves the list or the ViewModel is made again. The cover of a card
 * that is gone is dropped, to free its photo.
 *
 * A list given a [syncTracker] says when its cards came from the phone's cache for longer than
 * [OFFLINE_GRACE_MILLIS] ([MyEventsUiState.offline]), and since when they were last synced
 * ([MyEventsUiState.lastSyncedAt], #1055). The tracker is given to the constructor, not to a
 * subclass, as the first cards may be shown while this class is still being built. A list without
 * one, such as the organizer's, whose cards read offline are not marked as such, never says it.
 *
 * @param syncTracker keeps when the cards were last synced, or null for a list that does not say it
 *   is offline.
 */
open class MyEventsViewModel
protected constructor(
    private val loader: MyEventsLoader,
    private val syncTracker: SyncTracker?,
    private val covers: EventCoverReader,
) : ViewModel() {

  /** A list that does not say it is offline, such as the organizer's. */
  constructor(loader: MyEventsLoader, covers: EventCoverReader) : this(loader, null, covers)

  protected val mutableUiState = MutableStateFlow(MyEventsUiState())
  val uiState: StateFlow<MyEventsUiState> = mutableUiState.asStateFlow()

  private var loadJob: Job? = null

  /**
   * The events [remove]d and still in the cards followed: those may have been read before the
   * backend applied the change, and must not bring them back. An event is forgotten once the cards
   * come without it, so a later application to it shows again.
   */
  private val removedSinceLoad = mutableSetOf<String>()

  /**
   * The reads of the covers that were read, are being read, or failed since the last [refresh], by
   * event id: a read still running is cancelled when its card goes.
   */
  private val coversRead = mutableMapOf<String, Job>()

  /** The events whose cover could not be read, to read again at the next [refresh]. */
  private val coversFailed = mutableSetOf<String>()

  /** The wait before the cards read from the cache are said offline, cancelled by the next read. */
  private var offlineNotice: Job? = null

  init {
    syncTracker?.let { tracker ->
      viewModelScope.launch {
        tracker.followLastSynced { at -> mutableUiState.update { it.copy(lastSyncedAt = at) } }
      }
    }
    refresh()
  }

  fun selectTab(tab: EventTab) {
    mutableUiState.update { it.copy(selectedTab = tab) }
  }

  /**
   * Follows the cards from a new read, keeping the selected tab: a change, such as the organizer's
   * decision on an application (#739), shows without reloading. Following again stops the following
   * running, so an older answer can never overwrite a newer one.
   *
   * A failure before any card is shown is reported. Once cards are shown, they stay with the
   * failure reported above them: a backend failure that may clear is followed again after
   * [RETRY_DELAY_MILLIS], while a refusal of the rules or any other failure stops the following
   * until the next refresh, rather than reading everything again every few seconds for nothing.
   */
  fun refresh() {
    loadJob?.cancel()
    removedSinceLoad.clear()
    coversRead -= coversFailed
    coversFailed.clear()
    mutableUiState.update { it.copy(isLoading = true, loadFailed = false) }
    loadJob = viewModelScope.launch {
      var shown = false
      try {
        loader
            .cards()
            .retryWhen { cause, _ ->
              val retry = shown && cause.mayClear()
              if (retry) {
                Log.e(TAG, "Stopped following the events", cause)
                mutableUiState.update { it.copy(loadFailed = true) }
                delay(RETRY_DELAY_MILLIS)
              }
              retry
            }
            .collect { cards ->
              shown = true
              show(cards.value, cards.fromCache)
              trackSync(this, cards.fromCache)
            }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // The screen shows a generic message: backend errors are logged, never displayed.
        Log.e(TAG, "Could not load the events", e)
        mutableUiState.update { it.copy(isLoading = false, loadFailed = true) }
      }
    }
  }

  /**
   * Passes a read of the cards, from the phone's cache when [fromCache], to the [syncTracker] and
   * to the offline notice, whose wait runs in [scope]; nothing for a list without a tracker.
   */
  private suspend fun trackSync(scope: CoroutineScope, fromCache: Boolean) {
    val tracker = syncTracker ?: return
    offlineNotice?.cancel()
    offlineNotice = scope.noticeIfCached(fromCache)
    // After the notice, so it follows the cards while the time is being saved.
    tracker.onRead(fromCache)
  }

  /**
   * Says the cards are offline once they have come from the cache for [OFFLINE_GRACE_MILLIS], and
   * clears it at once when they come from the backend. Online, the cache answers first for a moment
   * on every opening: the notice would flash each time without the delay.
   */
  private fun CoroutineScope.noticeIfCached(fromCache: Boolean): Job? {
    if (!fromCache) {
      mutableUiState.update { it.copy(offline = false) }
      return null
    }
    return launch {
      delay(OFFLINE_GRACE_MILLIS)
      mutableUiState.update { it.copy(offline = true) }
    }
  }

  /** Shows [cards] in their tabs, leaving out the events removed that they still hold. */
  private fun show(cards: List<EventCardUi>, fromCache: Boolean) {
    removedSinceLoad.retainAll(cards.map { it.id }.toSet())
    val (past, upcoming) =
        cards.filterNot { it.id in removedSinceLoad }.partition { it.badge == EventBadge.ENDED }
    val shownIds = (upcoming + past).map { it.id }.toSet()
    (coversRead.keys - shownIds).forEach(::forgetCover)
    mutableUiState.update {
      it.copy(
          upcoming = upcoming,
          past = past,
          fromCache = fromCache,
          isLoading = false,
          loadFailed = false,
          covers = it.covers.filterKeys { id -> id in shownIds },
          failedWithdrawal =
              it.failedWithdrawal?.takeIf { failed ->
                (upcoming + past).any { card -> card.id == failed.target && card.canWithdraw }
              },
          failedRemoval =
              it.failedRemoval?.takeIf { failed ->
                (upcoming + past).any { card -> card.id == failed.target && card.isDeleted }
              },
      )
    }
    for (card in upcoming + past) {
      if (card.hasCover && card.id !in coversRead) coversRead[card.id] = readCover(card.id)
    }
  }

  /**
   * Reads the cover of [eventId] into [MyEventsUiState.covers]. A failure leaves its card on the
   * default cover of its type, and is only logged: the cover is not essential.
   */
  private fun readCover(eventId: String): Job = viewModelScope.launch {
    try {
      val cover = covers.read(eventId) ?: return@launch
      mutableUiState.update { it.copy(covers = it.covers + (eventId to cover)) }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "Could not read the cover of $eventId", e)
      coversFailed += eventId
    }
  }

  /**
   * Stops reading the cover of [eventId] and forgets it, so it is read again if its card returns.
   */
  private fun forgetCover(eventId: String) {
    coversRead.remove(eventId)?.cancel()
    coversFailed -= eventId
  }

  /**
   * Takes the card of [eventId] off at once, once its organizer deleted it on this phone (#1231):
   * the list stays in the back stack while the event is open, and would otherwise show the card,
   * which still opens the event, until its next read answers.
   */
  fun onEventDeleted(eventId: String) {
    remove(eventId)
  }

  /** Takes the card of [eventId] off both tabs and out of the cards followed, with its cover. */
  protected fun remove(eventId: String) {
    removedSinceLoad += eventId
    forgetCover(eventId)
    mutableUiState.update { state ->
      state.copy(
          upcoming = state.upcoming.filterNot { it.id == eventId },
          past = state.past.filterNot { it.id == eventId },
          covers = state.covers - eventId,
      )
    }
  }

  companion object {
    private const val TAG = "MyEventsViewModel"

    /** How long the cards shown wait before being followed again after a failure. */
    const val RETRY_DELAY_MILLIS = 10_000L

    /**
     * How long the cards may come from the phone's cache before the list says it is offline: the
     * shared grace of the offline notices.
     */
    const val OFFLINE_GRACE_MILLIS = OFFLINE_NOTICE_GRACE_MILLIS

    fun factory(loader: MyEventsLoader, covers: EventCoverReader): ViewModelProvider.Factory =
        viewModelFactory {
          initializer { MyEventsViewModel(loader, covers) }
        }
  }
}

/**
 * [MyEventsViewModel] of the staff view, which can also withdraw from an event and remove the card
 * of one its organizer deleted (#802). It says when its cards are offline, and keeps in [syncTimes]
 * when they were last synced, under [SyncScope.MyEvents] (#1055).
 *
 * @param currentUserId returns the signed-in user's id, whose sync times are kept, or null when
 *   nobody is signed in, and then no time is kept nor shown.
 * @param now the time a read happens at, the phone's clock by default.
 */
class StaffEventsViewModel(
    loader: MyEventsLoader,
    private val withdrawer: EventWithdrawer,
    private val deletedEventRemover: DeletedEventRemover,
    covers: EventCoverReader,
    currentUserId: () -> String?,
    syncTimes: SyncTimeRepository,
    now: () -> Instant = Instant::now,
) :
    MyEventsViewModel(
        loader,
        currentUserId()?.let { SyncTracker(syncTimes, it, SyncScope.MyEvents, now) },
        covers,
    ) {

  /** Deleted events whose removal is still waiting for the backend. */
  private val pendingRemovals = mutableSetOf<String>()

  /**
   * Withdraws from [eventId] and removes its card once the backend confirmed it.
   *
   * A second call for the same event while the first is pending is ignored, e.g. after a double
   * tap: the first request may already have reached the backend, so it is not cancelled, and the
   * backend would refuse the second one once the user is no longer a participant. The event is in
   * [MyEventsUiState.withdrawingIds] meanwhile, so its card shows the withdrawal in progress.
   */
  fun withdraw(eventId: String) {
    if (eventId in uiState.value.withdrawingIds) return
    mutableUiState.update {
      it.copy(failedWithdrawal = null, withdrawingIds = it.withdrawingIds + eventId)
    }
    viewModelScope.launch {
      try {
        withdrawer.withdraw(eventId)
        remove(eventId)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Could not withdraw from $eventId", e)
        val failed = ActionFailure(eventId, retryable = e.mayClear())
        // One failure at a time in the Snackbar: the newer one replaces the other.
        mutableUiState.update { it.copy(failedWithdrawal = failed, failedRemoval = null) }
      } finally {
        mutableUiState.update { it.copy(withdrawingIds = it.withdrawingIds - eventId) }
      }
    }
  }

  /**
   * Removes the card of the deleted event [eventId] once the backend confirmed it, so it never
   * shows again. A second call for the same event while the first is pending is ignored, as for
   * [withdraw].
   */
  fun removeDeletedEvent(eventId: String) {
    if (!pendingRemovals.add(eventId)) return
    mutableUiState.update { it.copy(failedRemoval = null) }
    viewModelScope.launch {
      try {
        deletedEventRemover.remove(eventId)
        remove(eventId)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Could not remove the deleted event $eventId", e)
        val failed = ActionFailure(eventId, retryable = e.mayClear())
        mutableUiState.update { it.copy(failedRemoval = failed, failedWithdrawal = null) }
      } finally {
        pendingRemovals.remove(eventId)
      }
    }
  }

  /** Forgets the failed action once the screen has said it, so that it is said only once. */
  fun onErrorShown() {
    mutableUiState.update { it.copy(failedWithdrawal = null, failedRemoval = null) }
  }

  companion object {
    private const val TAG = "StaffEventsViewModel"

    fun factory(
        loader: MyEventsLoader,
        withdrawer: EventWithdrawer,
        deletedEventRemover: DeletedEventRemover,
        covers: EventCoverReader,
        currentUserId: () -> String?,
        syncTimes: SyncTimeRepository,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        StaffEventsViewModel(
            loader,
            withdrawer,
            deletedEventRemover,
            covers,
            currentUserId,
            syncTimes,
        )
      }
    }
  }
}

/** Whether this failure may clear by itself: a backend error, not a refusal of the rules. */
private fun Throwable.mayClear(): Boolean =
    when (this) {
      is MembershipRequestRepositoryException ->
          this !is MembershipRequestRepositoryException.PermissionDenied
      is EventRepositoryException -> this !is EventRepositoryException.PermissionDenied
      else -> false
    }
