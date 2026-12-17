// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events

import androidx.compose.ui.graphics.ImageBitmap
import com.swent.shifter.model.event.EventType
import com.swent.shifter.ui.components.ActionFailure
import java.time.Instant

/** The two tabs of a My Events screen. */
enum class EventTab {
  UPCOMING,
  PAST,
}

/**
 * The status shown on an event card, as a colored dot and its word.
 *
 * Staff cards show the user's participation status ([CONFIRMED], [PENDING_APPROVAL], [REJECTED]),
 * or [DELETED] once the organizer deleted the event (#802); organizer cards show the event
 * lifecycle ([IN_PREPARATION], [ONGOING]). Both show [ENDED] once the event is over. A single enum
 * on purpose: it describes what the shared card displays, not a domain status.
 */
enum class EventBadge {
  CONFIRMED,
  PENDING_APPROVAL,
  REJECTED,
  DELETED,
  IN_PREPARATION,
  ONGOING,
  ENDED;

  /**
   * Whether the card's cover is dimmed: a rejected application, a deleted event or an event that is
   * over no longer calls for the user, so the cards that still do stand out.
   */
  val dimsCover: Boolean
    get() = this == REJECTED || this == DELETED || this == ENDED
}

/**
 * The user's part in an event, named after the status on its card: their role, the role they
 * applied for ([AWAITING_APPROVAL]), or none once their application was [DECLINED] or the event
 * [DELETED].
 */
enum class EventCardFooter {
  VOLUNTEER,
  MANAGER,
  ORGANIZER,
  AWAITING_APPROVAL,
  DECLINED,
  DELETED,
}

/**
 * Everything an event card displays.
 *
 * This model belongs to the UI layer and never references the domain `Event`, so the screens can be
 * built and tested independently of the repositories. Texts that come from a fixed set ([badge],
 * [footer], [type]) are enums, so the components can read them from the string resources.
 *
 * @property type the kind of event, which gives the card its default cover.
 * @property hasCover whether its organizer gave it a cover photo, shown instead of the default
 *   cover once read (#922).
 * @property canChangeShifts whether the user can still change the shifts they applied for: only on
 *   a pending application to an event with shifts (#601).
 */
data class EventCardUi(
    val id: String,
    val title: String,
    val dateLabel: String,
    val timeLabel: String,
    val badge: EventBadge,
    val footer: EventCardFooter,
    val type: EventType = EventType.OTHER,
    val canChangeShifts: Boolean = false,
    val hasCover: Boolean = false,
) {
  /**
   * Whether the user can enter the event: as its organizer, or once their application to it was
   * accepted, not while it is pending, after it was rejected, nor once it was deleted.
   */
  val opens: Boolean
    get() =
        badge != EventBadge.PENDING_APPROVAL &&
            badge != EventBadge.REJECTED &&
            badge != EventBadge.DELETED

  /**
   * Whether this is the notice of an event its organizer deleted (#802): tapping it explains what
   * happened, since there is no event left to open.
   */
  val isDeleted: Boolean
    get() = badge == EventBadge.DELETED

  /**
   * What withdrawing from this event does, which the user confirms before it happens (#796), or
   * null when they can no longer withdraw: from an event that is over, nor from one the organizer
   * rejected them from, as the rules refuse it so a rejection cannot be undone by applying again.
   */
  val withdrawConsequence: WithdrawConsequence?
    get() =
        when (badge) {
          EventBadge.PENDING_APPROVAL -> WithdrawConsequence.CANCEL_APPLICATION
          EventBadge.CONFIRMED ->
              if (footer == EventCardFooter.MANAGER) WithdrawConsequence.LEAVE_AS_MANAGER
              else WithdrawConsequence.LEAVE
          else -> null
        }

  /** Whether the user can still withdraw from the event, as [withdrawConsequence] says. */
  val canWithdraw: Boolean
    get() = withdrawConsequence != null
}

/** What withdrawing from an event does, as `MembershipRequestRepository.withdraw` does it. */
enum class WithdrawConsequence {
  /** The application is cancelled, and the shifts picked for it are freed. */
  CANCEL_APPLICATION,
  /** The volunteer leaves the event, their team and their shifts. */
  LEAVE,
  /** As [LEAVE], and their team is left without a manager. */
  LEAVE_AS_MANAGER,
}

/**
 * State of a My Events screen, shared by the staff and the organizer views.
 *
 * Failures are flags rather than messages: the screen shows its own generic, translated text, so a
 * backend error never reaches the user as is.
 *
 * @property loadFailed the events could not be loaded.
 * @property failedWithdrawal the last withdrawal that failed, until the screen has said it (staff
 *   view only), with the id of its event, so that Retry knows which event to leave. Forgotten once
 *   that event can no longer be withdrawn from, so that Retry never leaves it.
 * @property failedRemoval the last removal of a deleted-event card (#802) that failed, with the id
 *   of its event, until the screen has said it (staff view only). Forgotten once that card is gone.
 * @property covers the cover photos read so far, by event id. A card missing from it shows the
 *   default cover of its type: while its photo loads, when it cannot be read, or offline when it
 *   was never seen. A cover is not essential, so its failure is never shown as an error.
 * @property withdrawingIds the events whose withdrawal waits for the backend (staff view only),
 *   from the tap until it answers, success or failure: their Withdraw is disabled and shows a
 *   progress (#271).
 * @property fromCache the cards come from the phone's cache, e.g. offline, and may miss events
 *   never read on this phone. Only reliable while there are no cards: the organizer's cards read
 *   offline are not marked.
 * @property offline the cards have come from the phone's cache for more than
 *   [MyEventsViewModel.OFFLINE_GRACE_MILLIS], so they may be out of date or incomplete until they
 *   come from the backend again. Only said by the staff view.
 * @property lastSyncedAt when the cards were last known to be up to date on this phone, for the
 *   [offline] notice (#1055); null while they never were, or it cannot be read. It follows the read
 *   of the membership requests, the only one that says whether it came from the cache: the events
 *   and teams read to build the cards may fall back to the cache without saying so, so a connection
 *   lost while the cards are built can make their details older than this time.
 */
data class MyEventsUiState(
    val selectedTab: EventTab = EventTab.UPCOMING,
    val upcoming: List<EventCardUi> = emptyList(),
    val past: List<EventCardUi> = emptyList(),
    val isLoading: Boolean = false,
    val loadFailed: Boolean = false,
    val failedWithdrawal: ActionFailure<String>? = null,
    val withdrawingIds: Set<String> = emptySet(),
    val failedRemoval: ActionFailure<String>? = null,
    val covers: Map<String, ImageBitmap> = emptyMap(),
    val fromCache: Boolean = false,
    val offline: Boolean = false,
    val lastSyncedAt: Instant? = null,
) {
  /** The cards of the selected tab. */
  val visibleEvents: List<EventCardUi>
    get() =
        when (selectedTab) {
          EventTab.UPCOMING -> upcoming
          EventTab.PAST -> past
        }

  /**
   * The events the title of an event's tabs switches between, inside the event [currentId]: the
   * upcoming ones the user can enter, after the current one when it is past, so the menu always
   * shows where the user is.
   */
  fun switchable(currentId: String): List<EventCardUi> =
      past.filter { it.id == currentId } + upcoming.filter { it.opens }

  /**
   * True while the user has no event in either tab, e.g. at their first visit, as the backend
   * confirmed it: an empty cache, offline on a new phone say, may only miss the user's events.
   */
  val hasNoEvents: Boolean
    get() = upcoming.isEmpty() && past.isEmpty() && !fromCache
}
