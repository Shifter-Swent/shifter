// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.notification

import com.swent.shifter.R
import com.swent.shifter.model.notification.NotificationData.Key
import com.swent.shifter.model.notification.NotificationData.Value
import com.swent.shifter.model.user.UserMode

/**
 * Shows the [NotificationKind.APPLICATION_DECIDED] of a volunteer: one notification per event,
 * keyed by the event, telling the latest decision, so an application accepted then rejected reads
 * as rejected. "You're in!", "Summer Festival accepted your application.", whose tap opens the
 * event's Overview, or "Application declined", "Summer Festival declined your application.", whose
 * tap opens My Events, where the rejected application shows.
 */
class ApplicationDecidedFormat : NotificationFormat {

  override val kind = NotificationKind.APPLICATION_DECIDED

  override fun format(
      items: List<InboxNotification>,
      texts: NotificationTexts,
  ): List<AppNotification> =
      items
          .groupBy { it.eventId }
          .mapNotNull { (eventId, ofEvent) -> notify(eventId, ofEvent, texts) }

  /**
   * The notification of the event [eventId], from the latest of its [items] with a known decision,
   * or null when none has one.
   */
  private fun notify(
      eventId: String,
      items: List<InboxNotification>,
      texts: NotificationTexts,
  ): AppNotification? {
    // The items come oldest first, so the last one is the latest decision.
    val latest = items.lastOrNull { it.data[Key.DECISION] in DECISIONS } ?: return null
    val eventTitle = latest.eventTitle
    val at = latest.createdAt
    return if (latest.data[Key.DECISION] == Value.ACCEPTED) {
      AppNotification(
          kind = kind,
          key = eventId,
          title = texts.string(R.string.notification_application_decided_accepted_title),
          text = texts.string(R.string.notification_application_decided_accepted, eventTitle),
          at = at,
          target =
              NotificationTarget.EventOverview(
                  eventId = eventId,
                  eventTitle = eventTitle,
                  mode = UserMode.VOLUNTEER,
                  teamId = null,
              ),
      )
    } else {
      AppNotification(
          kind = kind,
          key = eventId,
          title = texts.string(R.string.notification_application_decided_rejected_title),
          text = texts.string(R.string.notification_application_decided_rejected, eventTitle),
          at = at,
          target = NotificationTarget.MyEvents(UserMode.VOLUNTEER),
      )
    }
  }

  private companion object {
    /** The decisions a writer stores: an item with another one is skipped. */
    val DECISIONS = setOf(Value.ACCEPTED, Value.REJECTED)
  }
}
