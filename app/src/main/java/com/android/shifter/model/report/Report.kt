// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.report

import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.chat.ChatMessage
import java.time.Instant

/**
 * A report a user made of what someone else posted in an event, for the event's organizer to
 * handle. Handling a report deletes it, so every report read is still open.
 *
 * The model stays free of Firebase types so it can be used by ViewModels and tested without a
 * backend.
 *
 * @property id the report's id, unique in its event. A user reports a subject only once until it is
 *   handled, so two open reports of the same subject are always by two different people.
 * @property subject what is reported, as it was when it was reported.
 * @property reporterId id of the user who made the report.
 * @property reason why it was reported.
 * @property details what the reporter added, already trimmed, from 1 to
 *   [ReportRules.MAX_DETAILS_LENGTH] characters, or null when they added nothing.
 * @property createdAt when the backend received it, set by the backend rather than the reporter.
 *   For a report not confirmed yet, it is an estimate.
 */
data class Report(
    val id: String,
    val subject: ReportSubject,
    val reporterId: String,
    val reason: ReportReason,
    val details: String?,
    val createdAt: Instant,
) {
  internal companion object {
    /** The order of the organizer's list: the most recent report first, then by id. */
    val MOST_RECENT_FIRST: Comparator<Report> =
        compareByDescending<Report> { it.createdAt }.thenBy { it.id }
  }
}

/**
 * What a [Report] is about. Two reports of the same thing have equal subjects, so the organizer's
 * list can group them with `groupBy { it.subject }`.
 *
 * Only a [Message] can be reported for now; a person could be added here later as another case.
 */
sealed interface ReportSubject {

  /** The event the subject belongs to, whose organizer handles its reports. */
  val eventId: String

  /** The user the report is about, who cannot report themself. */
  val reportedUserId: String

  /**
   * The message [messageId] of [channel], copied as it was sent, so the report still shows it if
   * the message is removed. The backend checks the copy is the message it stores, so nobody can
   * report something that was never said.
   */
  data class Message(
      val channel: ChatChannelId,
      val messageId: String,
      val senderId: String,
      val text: String,
      val sentAt: Instant,
  ) : ReportSubject {

    /** The [message] of [channel], as the chat shows it. */
    constructor(
        channel: ChatChannelId,
        message: ChatMessage,
    ) : this(channel, message.id, message.senderId, message.text, message.sentAt)

    override val eventId: String
      get() = channel.eventId

    override val reportedUserId: String
      get() = senderId
  }
}

/** Why something is reported, in the order the report sheet lists the reasons. */
enum class ReportReason {
  HARASSMENT,
  HATE_SPEECH,
  SPAM,
  ILLEGAL,
  /** Anything else, which the reporter can explain in the details. */
  OTHER,
}

/** The limits of a report, in one place so they are easy to change. */
object ReportRules {
  /** The longest details a report can have, once trimmed. */
  const val MAX_DETAILS_LENGTH = 500
}

/**
 * Returns [details] trimmed, as they are stored, or null when there are none: absent, empty or
 * blank details all mean the reporter added nothing.
 *
 * @throws IllegalArgumentException if the trimmed details are longer than
 *   [ReportRules.MAX_DETAILS_LENGTH].
 */
fun reportDetails(details: String?): String? {
  val trimmed = details?.trim().orEmpty()
  require(trimmed.length <= ReportRules.MAX_DETAILS_LENGTH) {
    "The details of a report cannot be longer than ${ReportRules.MAX_DETAILS_LENGTH} characters"
  }
  return trimmed.ifEmpty { null }
}
