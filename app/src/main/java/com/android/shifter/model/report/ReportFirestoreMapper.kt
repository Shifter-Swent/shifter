// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.report

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.FieldValue
import com.swent.shifter.model.chat.ChannelKind
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.chat.kind
import com.swent.shifter.model.firestore.invalidField
import com.swent.shifter.model.firestore.invalidFieldException
import com.swent.shifter.model.firestore.optionalString
import com.swent.shifter.model.firestore.requireInstant
import com.swent.shifter.model.firestore.requireParentEventId
import com.swent.shifter.model.firestore.requireString
import com.swent.shifter.model.firestore.toFirestoreTimestamp

/** Names this entity in the failure a malformed document raises. */
private const val ENTITY = "Report"

/**
 * The id of the report of [subject] by [reporterId]. It is the same each time, so a user reports a
 * subject only once until it is handled, even with a double tap or a write repeated offline.
 */
internal fun reportId(subject: ReportSubject, reporterId: String): String =
    when (subject) {
      is ReportSubject.Message -> "${subject.messageId}_$reporterId"
    }

/**
 * The document body of a new report. [Report.createdAt] is a server timestamp: `firestore.rules`
 * require it to be the request time. The details are left out when there are none.
 */
internal fun newReportFields(
    subject: ReportSubject,
    reporterId: String,
    reason: ReportReason,
    details: String?,
): Map<String, Any> = buildMap {
  putAll(subjectFields(subject))
  put(ReportSchema.REPORTER_ID, reporterId)
  put(ReportSchema.REASON, reason.name)
  details?.let { put(ReportSchema.DETAILS, it) }
  put(ReportSchema.CREATED_AT, FieldValue.serverTimestamp())
}

private fun subjectFields(subject: ReportSubject): Map<String, Any> =
    when (subject) {
      is ReportSubject.Message ->
          buildMap {
            put(ReportSchema.CHANNEL, subject.channel.kind.name)
            (subject.channel as? ChatChannelId.Team)?.let { put(ReportSchema.TEAM_ID, it.teamId) }
            put(ReportSchema.MESSAGE_ID, subject.messageId)
            put(ReportSchema.SENDER_ID, subject.senderId)
            put(ReportSchema.TEXT, subject.text)
            put(ReportSchema.SENT_AT, subject.sentAt.toFirestoreTimestamp())
          }
    }

/**
 * Rebuilds the [Report] stored in this document, taking [Report.id] from the document id and the
 * event from its path.
 *
 * A report whose write is still pending has no server time yet: it is read with an estimate of it.
 * A reason this version does not know, added by a later one, is read as [ReportReason.OTHER], so
 * the organizer still sees the report.
 *
 * Throws [IllegalStateException] when a field is missing or has an unexpected type.
 */
internal fun DocumentSnapshot.toReport(): Report =
    Report(
        id = id,
        subject = toMessageSubject(),
        reporterId = requireString(ENTITY, ReportSchema.REPORTER_ID),
        reason = reason(),
        details = optionalString(ENTITY, ReportSchema.DETAILS),
        createdAt =
            (get(ReportSchema.CREATED_AT, ServerTimestampBehavior.ESTIMATE) as? Timestamp)
                ?.toInstant() ?: invalidField(ENTITY, ReportSchema.CREATED_AT),
    )

private fun DocumentSnapshot.toMessageSubject(): ReportSubject.Message {
  val eventId = requireParentEventId(ENTITY)
  val kind =
      ChannelKind.entries.firstOrNull { it.name == requireString(ENTITY, ReportSchema.CHANNEL) }
          ?: invalidField(ENTITY, ReportSchema.CHANNEL)
  val channel =
      when (kind) {
        ChannelKind.TEAM -> ChatChannelId.Team(eventId, requireString(ENTITY, ReportSchema.TEAM_ID))
        ChannelKind.GENERAL -> ChatChannelId.General(eventId)
        ChannelKind.ADMIN -> ChatChannelId.Admin(eventId)
        // Not stored before #401, which says how a report names the conversation.
        ChannelKind.DIRECT -> throw invalidFieldException(ENTITY, ReportSchema.CHANNEL)
      }
  return ReportSubject.Message(
      channel = channel,
      messageId = requireString(ENTITY, ReportSchema.MESSAGE_ID),
      senderId = requireString(ENTITY, ReportSchema.SENDER_ID),
      text = requireString(ENTITY, ReportSchema.TEXT),
      sentAt = requireInstant(ENTITY, ReportSchema.SENT_AT),
  )
}

private fun DocumentSnapshot.reason(): ReportReason {
  val name = requireString(ENTITY, ReportSchema.REASON)
  return ReportReason.entries.firstOrNull { it.name == name } ?: ReportReason.OTHER
}
