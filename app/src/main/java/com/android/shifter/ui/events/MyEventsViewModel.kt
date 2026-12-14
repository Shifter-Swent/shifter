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
import com.swent.shifter.ui.components.ActionFailure
import kotlinx.coroutines.CancellationException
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
 */
open class MyEventsViewModel(
    private val loader: MyEventsLoader,
    private val covers: EventCoverReader,
) : ViewModel() {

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

  init {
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

    fun factory(loader: MyEventsLoader, covers: EventCoverReader): ViewModelProvider.Factory =
        viewModelFactory {
          initializer { MyEventsViewModel(loader, covers) }
        }
  }
}

/** [MyEventsViewModel] of the staff view, which can also withdraw from an event. */
class StaffEventsViewModel(
    loader: MyEventsLoader,
    private val withdrawer: EventWithdrawer,
    covers: EventCoverReader,
) : MyEventsViewModel(loader, covers) {

  /** Events whose withdrawal is still waiting for the backend. */
  private val pendingWithdrawals = mutableSetOf<String>()

  /**
   * Withdraws from [eventId] and removes its card once the backend confirmed it.
   *
   * A second call for the same event while the first is pending is ignored, e.g. after a double
   * tap: the first request may already have reached the backend, so it is not cancelled, and the
   * backend would refuse the second one once the user is no longer a participant.
   */
  fun withdraw(eventId: String) {
    if (!pendingWithdrawals.add(eventId)) return
    mutableUiState.update { it.copy(failedWithdrawal = null) }
    viewModelScope.launch {
      try {
        withdrawer.withdraw(eventId)
        remove(eventId)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Could not withdraw from $eventId", e)
        val failed = ActionFailure(eventId, retryable = e.mayClear())
        mutableUiState.update { it.copy(failedWithdrawal = failed) }
      } finally {
        pendingWithdrawals.remove(eventId)
      }
    }
  }

  /** Forgets the failed withdrawal once the screen has said it, so that it is said only once. */
  fun onErrorShown() {
    mutableUiState.update { it.copy(failedWithdrawal = null) }
  }

  companion object {
    private const val TAG = "StaffEventsViewModel"

    fun factory(
        loader: MyEventsLoader,
        withdrawer: EventWithdrawer,
        covers: EventCoverReader,
    ): ViewModelProvider.Factory = viewModelFactory {
      initializer { StaffEventsViewModel(loader, withdrawer, covers) }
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
