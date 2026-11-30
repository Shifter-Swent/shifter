// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.report

import com.swent.shifter.model.chat.ChannelKind

/**
 * Names of the reports subcollection of each `/events/{eventId}` document and of every field of a
 * report. The event is carried by the path, and the subject is copied into the report.
 */
internal object ReportSchema {
  const val COLLECTION = "reports"

  const val REPORTER_ID = "reporterId"

  /** The [ChannelKind] name of the channel of the message reported. */
  const val CHANNEL = "channel"

  /** The team whose channel holds the message, for [ChannelKind.TEAM] only. */
  const val TEAM_ID = "teamId"

  const val MESSAGE_ID = "messageId"
  const val SENDER_ID = "senderId"
  const val TEXT = "text"
  const val SENT_AT = "sentAt"

  /** A [ReportReason] name. */
  const val REASON = "reason"

  /** Absent when the reporter added nothing. */
  const val DETAILS = "details"

  /** [OPEN], then [HANDLED] once the organizer dealt with it. */
  const val STATUS = "status"

  const val CREATED_AT = "createdAt"

  /** Absent until the report is handled. */
  const val HANDLED_AT = "handledAt"

  const val OPEN = "OPEN"
  const val HANDLED = "HANDLED"
}
