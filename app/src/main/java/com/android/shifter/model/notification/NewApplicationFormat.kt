// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.notification

import com.swent.shifter.R
import com.swent.shifter.model.notification.NotificationData.Key

/**
 * Shows the [NotificationKind.NEW_APPLICATION]s of an organizer: one notification per event, keyed
 * by the event, whose tap opens People › Requests of the event. One applicant reads "New
 * application", "Alice Martin applied to Summer Festival."; several read "3 new applications at
 * Summer Festival", "Alice Martin, Tom Weber and Nina Roth applied.", naming at most [MAX_NAMES] of
 * them, and counting each volunteer once, even one who withdrew and applied again.
 */
class NewApplicationFormat : NotificationFormat {

  override val kind = NotificationKind.NEW_APPLICATION

  override fun format(
      items: List<InboxNotification>,
      texts: NotificationTexts,
  ): List<AppNotification> =
      items.groupBy { it.eventId }.map { (eventId, ofEvent) -> notify(eventId, ofEvent, texts) }

  /** The notification of the event [eventId], from its [items], oldest first. */
  private fun notify(
      eventId: String,
      items: List<InboxNotification>,
      texts: NotificationTexts,
  ): AppNotification {
    val eventTitle = items.last().eventTitle
    // Each applicant once, in the order they applied, with the name of their latest item.
    val applicants =
        items
            .groupBy { it.senderId }
            .values
            .map { ofSender -> ofSender.last().data[Key.USER_NAME]?.takeIf { it.isNotBlank() } }
    val (title, text) =
        if (applicants.size == 1) {
          single(applicants.single(), eventTitle, texts)
        } else {
          texts.plural(
              R.plurals.notification_new_application_title,
              applicants.size,
              applicants.size,
              eventTitle,
          ) to names(applicants, texts)
        }
    return AppNotification(
        kind = kind,
        key = eventId,
        title = title,
        text = text,
        at = items.maxOf { it.createdAt },
        target = NotificationTarget.Requests(eventId, eventTitle),
    )
  }

  /** The title and the text for the one applicant named [name], or null when unknown. */
  private fun single(
      name: String?,
      eventTitle: String,
      texts: NotificationTexts,
  ): Pair<String, String> =
      texts.string(R.string.notification_new_application_title_one) to
          if (name == null) {
            texts.string(R.string.notification_new_application_one_unnamed, eventTitle)
          } else {
            texts.string(R.string.notification_new_application_one, name, eventTitle)
          }

  /**
   * "Alice and Tom applied.", "Alice, Tom and Nina applied.", or, with more applicants or some
   * without a name, the first two names and how many others applied.
   */
  private fun names(applicants: List<String?>, texts: NotificationTexts): String {
    val named = applicants.filterNotNull()
    val allNamed = named.size == applicants.size
    if (allNamed && applicants.size == 2) {
      return texts.string(R.string.notification_new_application_two, named[0], named[1])
    }
    if (allNamed && applicants.size == MAX_NAMES) {
      return texts.string(
          R.string.notification_new_application_three,
          named[0],
          named[1],
          named[2],
      )
    }
    val shown = named.take(MAX_NAMES - 1)
    val others = applicants.size - shown.size
    return when (shown.size) {
      0 -> texts.plural(R.plurals.notification_new_application_unnamed, others, others)
      1 ->
          texts.plural(
              R.plurals.notification_new_application_one_and_others,
              others,
              shown[0],
              others,
          )
      else ->
          texts.plural(
              R.plurals.notification_new_application_two_and_others,
              others,
              shown[0],
              shown[1],
              others,
          )
    }
  }

  private companion object {
    /** The most applicants a text names: beyond, it names two and counts the others. */
    const val MAX_NAMES = 3
  }
}
