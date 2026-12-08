// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.report.ReportReason
import com.swent.shifter.model.report.ReportSubject
import com.swent.shifter.model.time.formatDay
import com.swent.shifter.model.time.formatTime
import com.swent.shifter.ui.components.LoadErrorRow
import com.swent.shifter.ui.components.Pill
import com.swent.shifter.ui.components.PillColors
import com.swent.shifter.ui.components.RoundedCard
import com.swent.shifter.ui.theme.shifterColors
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

object ReportsTabTestTags {
  const val LIST = "ReportsList"
  const val LOADING = "ReportsLoading"
  const val EMPTY = "ReportsEmpty"
  const val LOAD_FAILED = "ReportsLoadFailed"
  const val RETRY = "ReportsRetry"

  /** The card of the message [messageId], with all its reports. */
  fun card(messageId: String) = "ReportsCard_$messageId"

  fun dismiss(messageId: String) = "ReportsDismiss_$messageId"
}

/**
 * Figma "People · Reports": the messages reported in the event, the one reported last first, each
 * on a card with why and by whom, and Dismiss. Stateless: the caller dismisses them.
 *
 * @param eventTitle the event's name, which the message shown when there is no report names.
 * @param onDismiss called with a message whose reports the organizer dismisses.
 * @param zone the time zone the times are read in, replaceable in tests.
 * @param now the time "2 h ago" counts from, replaceable in tests.
 */
@Composable
fun ReportsTab(
    state: ReportsUiState,
    eventTitle: String,
    onDismiss: (message: ReportSubject.Message) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
    now: Instant = Instant.now(),
) {
  // The reports shown stay while they are read again or could not be, so they can still be handled.
  when {
    state.messages.isNotEmpty() ->
        LazyColumn(
            modifier = modifier.fillMaxSize().testTag(ReportsTabTestTags.LIST),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          if (state.loadFailed) item { LoadFailed(onRetry) }
          // By channel and id, as an id is unique within its channel only; as a String, which a
          // key must be on Android, where it is saved.
          items(state.messages, key = { "${it.message.channel}/${it.messageId}" }) { message ->
            ReportCard(message, onDismiss, zone, now)
          }
        }
    state.loadFailed -> LoadFailed(onRetry, modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    state.isLoading ->
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          CircularProgressIndicator(Modifier.testTag(ReportsTabTestTags.LOADING))
        }
    else -> NoReports(eventTitle, modifier)
  }
}

/** Why the reports could not be read, with Retry. */
@Composable
private fun LoadFailed(onRetry: () -> Unit, modifier: Modifier = Modifier) {
  LoadErrorRow(
      message = stringResource(R.string.reports_load_failed),
      retryLabel = stringResource(R.string.reports_retry),
      onRetry = onRetry,
      messageTag = ReportsTabTestTags.LOAD_FAILED,
      retryTag = ReportsTabTestTags.RETRY,
      modifier = modifier,
  )
}

/** Figma "No reports": a check mark, and what shows up here. */
@Composable
private fun NoReports(eventTitle: String, modifier: Modifier) {
  val colors = MaterialTheme.colorScheme
  Column(
      modifier = modifier.fillMaxSize().padding(32.dp).testTag(ReportsTabTestTags.EMPTY),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
  ) {
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier.size(40.dp)
                .background(MaterialTheme.shifterColors.successContainer, CircleShape),
    ) {
      Icon(
          Icons.Filled.Check,
          // Decorative: the title says it.
          contentDescription = null,
          tint = MaterialTheme.shifterColors.success,
          modifier = Modifier.size(22.dp),
      )
    }
    Spacer(Modifier.size(12.dp))
    Text(
        text = stringResource(R.string.reports_empty_title),
        color = colors.onBackground,
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.size(6.dp))
    Text(
        text = stringResource(R.string.reports_empty_message, eventTitle),
        color = MaterialTheme.shifterColors.mutedText,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.widthIn(max = 260.dp),
    )
  }
}

/**
 * Figma "Report card": the reasons and how many reports, when it was last reported, the message as
 * it was sent, who reported it, and Dismiss.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReportCard(
    message: ReportedMessage,
    onDismiss: (message: ReportSubject.Message) -> Unit,
    zone: ZoneId,
    now: Instant,
) {
  val colors = MaterialTheme.colorScheme
  val senderName = message.senderName ?: stringResource(R.string.reports_unnamed)
  val dismissLabel = stringResource(R.string.reports_dismiss_named, senderName)
  RoundedCard(Modifier.testTag(ReportsTabTestTags.card(message.messageId))) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Wraps, so a message reported for many reasons still fits a small phone.
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          message.reasons.forEach { Pill(reasonLabel(it), reasonColors(it)) }
          if (message.reports.size > 1) {
            Pill(
                pluralStringResource(
                    R.plurals.reports_count,
                    message.reports.size,
                    message.reports.size,
                ),
                PillColors(colors.onSurfaceVariant, colors.surfaceContainerHighest),
            )
          }
        }
        Text(
            text = reportedAgo(message.lastReportedAt, zone, now),
            color = MaterialTheme.shifterColors.mutedText,
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 4.dp),
        )
      }
      QuotedMessage(message, senderName, zone, now)
      Text(
          text = reportedBy(message),
          color = colors.onSurfaceVariant,
          fontSize = 12.sp,
          lineHeight = 16.sp,
      )
      OutlinedButton(
          onClick = { onDismiss(message.message) },
          modifier =
              Modifier.fillMaxWidth()
                  // "Dismiss the report of Maya Bernard's message", so TalkBack tells the cards
                  // apart.
                  .semantics { contentDescription = dismissLabel }
                  .testTag(ReportsTabTestTags.dismiss(message.messageId)),
      ) {
        Text(stringResource(R.string.reports_dismiss), fontSize = 13.sp)
      }
    }
  }
}

/** The message reported, with who sent it, in which channel and when, as the chat showed it. */
@Composable
private fun QuotedMessage(
    message: ReportedMessage,
    senderName: String,
    zone: ZoneId,
    now: Instant,
) {
  val colors = MaterialTheme.colorScheme
  val sent = message.message.sentAt
  val day = sent.atZone(zone).toLocalDate()
  val time =
      if (day == now.atZone(zone).toLocalDate()) sent.formatTime(zone)
      else "${day.formatDay()} ${sent.formatTime(zone)}"
  Column(
      verticalArrangement = Arrangement.spacedBy(4.dp),
      modifier =
          Modifier.fillMaxWidth()
              .background(colors.background, RoundedCornerShape(10.dp))
              .padding(horizontal = 12.dp, vertical = 10.dp),
  ) {
    Text(
        text =
            stringResource(
                R.string.reports_message_header,
                senderName,
                channelName(message),
                time,
            ),
        color = colors.primary,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
    )
    Text(
        text = message.message.text,
        color = colors.onSurface,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    )
  }
}

/** "General", "Admin", or the team's name, as the chat names the channel. */
@Composable
private fun channelName(message: ReportedMessage): String =
    when (message.message.channel) {
      is ChatChannelId.General -> stringResource(R.string.chat_channel_general)
      is ChatChannelId.Admin -> stringResource(R.string.chat_channel_admin)
      is ChatChannelId.Team -> message.teamName ?: stringResource(R.string.reports_team_gone)
    }

/**
 * "Reported by Sam Dupont: “…”" with the details of a single report, or "Reported by Léa Petit and
 * 2 others." naming the last reporter.
 */
@Composable
private fun reportedBy(message: ReportedMessage): String {
  val last = message.reports.first()
  val name = last.reporterName ?: stringResource(R.string.reports_unnamed)
  val others = message.reports.size - 1
  return when {
    others > 0 -> pluralStringResource(R.plurals.reports_reported_by_others, others, name, others)
    last.details != null ->
        stringResource(R.string.reports_reported_by_with_details, name, last.details)
    else -> stringResource(R.string.reports_reported_by, name)
  }
}

/** "Just now", "12 min ago", "2 h ago", or the day for a report older than a day. */
@Composable
private fun reportedAgo(at: Instant, zone: ZoneId, now: Instant): String {
  val minutes = Duration.between(at, now).toMinutes().coerceAtLeast(0)
  return when {
    minutes < 1 -> stringResource(R.string.reports_just_now)
    minutes < MINUTES_PER_HOUR ->
        pluralStringResource(R.plurals.reports_minutes_ago, minutes.toInt(), minutes.toInt())
    minutes < MINUTES_PER_DAY -> {
      val hours = (minutes / MINUTES_PER_HOUR).toInt()
      pluralStringResource(R.plurals.reports_hours_ago, hours, hours)
    }
    else -> at.atZone(zone).toLocalDate().formatDay()
  }
}

@Composable
private fun reasonLabel(reason: ReportReason): String =
    stringResource(
        when (reason) {
          ReportReason.HARASSMENT -> R.string.reports_reason_harassment
          ReportReason.HATE_SPEECH -> R.string.reports_reason_hate_speech
          ReportReason.SPAM -> R.string.reports_reason_spam
          ReportReason.ILLEGAL -> R.string.reports_reason_illegal
          ReportReason.OTHER -> R.string.reports_reason_other
        }
    )

/** Red for what harms people, amber for spam and anything else. */
@Composable
private fun reasonColors(reason: ReportReason): PillColors =
    when (reason) {
      ReportReason.HARASSMENT,
      ReportReason.HATE_SPEECH,
      ReportReason.ILLEGAL ->
          PillColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.errorContainer)
      ReportReason.SPAM,
      ReportReason.OTHER ->
          PillColors(
              MaterialTheme.shifterColors.warning,
              MaterialTheme.shifterColors.warningContainer,
          )
    }

private const val MINUTES_PER_HOUR = 60L
private const val MINUTES_PER_DAY = 24 * MINUTES_PER_HOUR
