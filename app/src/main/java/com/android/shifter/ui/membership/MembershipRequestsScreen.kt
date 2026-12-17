// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.membership

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.shift.formatDaySpan
import com.swent.shifter.model.shift.formatStartDays
import com.swent.shifter.model.shift.formatStretch
import com.swent.shifter.ui.chat.chatTint
import com.swent.shifter.ui.components.ErrorMessage
import com.swent.shifter.ui.components.Pill
import com.swent.shifter.ui.components.RefreshableList
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.TeamFilterMenu
import com.swent.shifter.ui.components.avatarInitials
import com.swent.shifter.ui.components.membershipStatusColors
import com.swent.shifter.ui.components.refreshAction
import com.swent.shifter.ui.theme.shifterColors
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Tags of the requests list, per request: the volunteer's id identifies it within an event. */
object MembershipRequestsTestTags {
  /** The header of the requests to review, with their count. */
  const val TO_REVIEW = "MembershipRequestsToReview"

  /** The header of the requests accepted or rejected, with their count. */
  const val DECIDED = "MembershipRequestsDecided"

  /** Why the requests could not be loaded, or a decision could not be saved. */
  const val ERROR = "MembershipRequestsError"

  /** The Retry next to [ERROR], which loads the requests again. */
  const val RETRY = "MembershipRequestsRetry"

  /** The "All teams" entry of the team filter. */
  const val TEAM_FILTER_ALL = "MembershipRequestsTeamFilterAll"

  /** The "No team" entry of the team filter, offered while a request has no team. */
  const val TEAM_FILTER_NO_TEAM = "MembershipRequestsTeamFilterNoTeam"

  /** The entry of the team [teamId] in the team filter. */
  fun teamFilter(teamId: String) = "MembershipRequestsTeamFilter_$teamId"

  /** The avatar of a volunteer, with their initials. */
  fun avatar(userId: String) = "MembershipRequestAvatar_$userId"

  /** The card of a request to review. */
  fun card(userId: String) = "MembershipRequestCard_$userId"

  /** The row of a request accepted or rejected. */
  fun decided(userId: String) = "MembershipRequestDecided_$userId"

  /** The status of a request accepted or rejected. */
  fun status(userId: String) = "MembershipRequestStatus_$userId"

  fun acceptButton(userId: String) = "MembershipRequestAccept_$userId"

  fun rejectButton(userId: String) = "MembershipRequestReject_$userId"

  /** The header of the shifts the volunteer chose, which folds and unfolds them. */
  fun shiftsFold(userId: String) = "MembershipRequestShifts_$userId"

  /** The [index]-th stretch of shifts the volunteer chose, by start, once unfolded. */
  fun shiftRow(userId: String, index: Int) = "MembershipRequestShift_${userId}_$index"
}

/**
 * The requests to join the event: those to review as cards, then those decided as compact rows,
 * both filtered by the team picked next to the first section. Pulling the list down reloads it with
 * [onRetry].
 *
 * @param onSelectTeamFilter called with what the filter picked: every team, one, or no team.
 * @param now the time the requests are dated from: "applied 2 h ago". The caller moves it on, e.g.
 *   with `rememberNow`, so the dates age with the screen open.
 * @param zone the time zone of the days of the shifts and of when the volunteers applied.
 */
@Composable
fun MembershipRequestsScreen(
    uiState: MembershipRequestUIState,
    onAccept: (String) -> Unit,
    onReject: (String) -> Unit,
    onRetry: () -> Unit,
    onSelectTeamFilter: (RequestTeamFilter) -> Unit,
    now: Instant,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
) {
  val colors = MaterialTheme.colorScheme
  // Until a first answer, there is nothing to keep: the spinner takes the place of the list.
  val firstLoad = uiState.isLoading && !uiState.hasLoaded
  RefreshableList(
      isLoading = uiState.isLoading,
      hasContent = !firstLoad,
      onRefresh = onRetry,
      modifier = modifier.fillMaxSize(),
  ) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(colors.background),
        contentPadding = PaddingValues(16.dp),
        // No spacing between items: the rows of the decided group touch, so each other item
        // brings its own gap.
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      if (firstLoad) {
        spacedItem { ShifterLoadingIndicator() }
      }
      uiState.errorMsg?.let { message -> spacedItem { Failure(message, uiState, onRetry) } }
      if (!firstLoad && uiState.errorMsg == null && uiState.requests.isEmpty()) {
        spacedItem { EmptyMessage(stringResource(R.string.membership_requests_empty)) }
      }
      if (uiState.requests.isNotEmpty()) {
        requestSections(uiState, RequestActions(onAccept, onReject, onSelectTeamFilter), zone, now)
      }
    }
  }
}

/** An item followed by the gap between items, which the rows of the decided group go without. */
private fun LazyListScope.spacedItem(key: Any? = null, content: @Composable () -> Unit) {
  item(key = key) { Box(Modifier.padding(bottom = ITEM_GAP)) { content() } }
}

private val ITEM_GAP = 12.dp

/** What the organizer can do from the list: decide a request, by volunteer id, and filter. */
private class RequestActions(
    val onAccept: (String) -> Unit,
    val onReject: (String) -> Unit,
    val onSelectTeamFilter: (RequestTeamFilter) -> Unit,
)

/**
 * "To review" and its cards, then "Decided" and its rows, each hidden without requests. The team
 * filter sits in the header of the first one shown, or alone when the team picked has none.
 */
private fun LazyListScope.requestSections(
    uiState: MembershipRequestUIState,
    actions: RequestActions,
    zone: ZoneId,
    now: Instant,
) {
  val toReview = uiState.toReview
  val decided = uiState.decided
  // Kept while a filter is on, even once the event has no team, so it can still be cleared.
  val filter: (@Composable () -> Unit)? =
      if (uiState.teams.isEmpty() && uiState.teamFilter == RequestTeamFilter.All) null
      else {
        { RequestsTeamFilter(uiState, actions.onSelectTeamFilter) }
      }
  if (toReview.isNotEmpty()) {
    spacedItem(key = "toReview") {
      SectionHeader(
          R.string.membership_requests_to_review,
          toReview.size,
          MembershipRequestsTestTags.TO_REVIEW,
          filter,
      )
    }
    items(toReview, key = { "request_${it.request.userId}" }) { item ->
      MembershipRequestCard(
          item = item,
          isProcessing = item.request.id in uiState.processingRequestIds,
          onAccept = { actions.onAccept(item.request.userId) },
          onReject = { actions.onReject(item.request.userId) },
          canAccept = !uiState.hasEnded,
          now = now,
          modifier = Modifier.padding(bottom = ITEM_GAP),
          zone = zone,
      )
    }
  }
  if (decided.isNotEmpty()) {
    spacedItem(key = "decided") {
      SectionHeader(
          R.string.membership_requests_decided,
          decided.size,
          MembershipRequestsTestTags.DECIDED,
          filter.takeIf { toReview.isEmpty() },
      )
    }
    decidedRows(decided, zone)
  }
  if (toReview.isEmpty() && decided.isEmpty()) {
    spacedItem(key = "noneForTeam") {
      Column(horizontalAlignment = Alignment.End, modifier = Modifier.fillMaxWidth()) {
        filter?.invoke()
        EmptyMessage(stringResource(R.string.membership_requests_none_for_team))
      }
    }
  }
}

/**
 * Why the requests could not be loaded, or a decision saved, with Retry, which waits for the
 * decisions still being saved.
 */
@Composable
private fun Failure(
    @StringRes message: Int,
    uiState: MembershipRequestUIState,
    onRetry: () -> Unit,
) =
    ErrorMessage(
        message = stringResource(message),
        testTag = MembershipRequestsTestTags.ERROR,
        modifier = Modifier.fillMaxWidth(),
        onRetry = onRetry,
        retryTestTag = MembershipRequestsTestTags.RETRY,
        retryEnabled = !uiState.isLoading && uiState.processingRequestIds.isEmpty(),
    )

@Composable
private fun EmptyMessage(text: String) {
  Text(
      text = text,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      fontSize = 14.sp,
      textAlign = TextAlign.Center,
      // TalkBack offers the list's Refresh here, as on the name of each request.
      modifier = Modifier.fillMaxWidth().padding(24.dp).refreshAction(),
  )
}

/** The title of a section and its count, "To review 2", with the team filter at the end. */
@Composable
private fun SectionHeader(
    @StringRes title: Int,
    count: Int,
    tag: String,
    filter: (@Composable () -> Unit)?,
) {
  val colors = MaterialTheme.colorScheme
  Row(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
  ) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier =
            Modifier.weight(1f).semantics(mergeDescendants = true) { heading() }.testTag(tag),
    ) {
      Text(
          text = stringResource(title),
          color = colors.onSurface,
          fontSize = 15.sp,
          fontWeight = FontWeight.Bold,
      )
      Text(
          text = count.toString(),
          color = colors.onSurfaceVariant,
          fontSize = 15.sp,
          fontWeight = FontWeight.Medium,
      )
    }
    filter?.invoke()
  }
}

/**
 * The team filter: "All teams", each team, then "No team" while a request names none. The shared
 * menu only knows teams, so "No team" goes in as one more, under [NO_TEAM_KEY].
 */
@Composable
private fun RequestsTeamFilter(
    uiState: MembershipRequestUIState,
    onSelectTeamFilter: (RequestTeamFilter) -> Unit,
) {
  val noTeam =
      if (uiState.hasRequestsOfNoTeam) {
        listOf(NO_TEAM_KEY to stringResource(R.string.no_team))
      } else emptyList()
  TeamFilterMenu(
      teams = uiState.teams.map { it.id to it.name } + noTeam,
      selectedTeamId =
          when (val filter = uiState.teamFilter) {
            RequestTeamFilter.All -> null
            is RequestTeamFilter.Team -> filter.id
            RequestTeamFilter.NoTeam -> NO_TEAM_KEY
          },
      onSelectTeam = { key ->
        onSelectTeamFilter(
            when (key) {
              null -> RequestTeamFilter.All
              NO_TEAM_KEY -> RequestTeamFilter.NoTeam
              else -> RequestTeamFilter.Team(key)
            }
        )
      },
      allTestTag = MembershipRequestsTestTags.TEAM_FILTER_ALL,
      teamTestTag = { key ->
        if (key == NO_TEAM_KEY) MembershipRequestsTestTags.TEAM_FILTER_NO_TEAM
        else MembershipRequestsTestTags.teamFilter(key)
      },
  )
}

/** The key of "No team" in the filter: a Firestore document id, as a team's, never has a slash. */
private const val NO_TEAM_KEY = "/"

/** A request to review: who applied, to which team and when, their shifts, and the decision. */
@Composable
fun MembershipRequestCard(
    item: MembershipRequestItemUIState,
    isProcessing: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier,
    canAccept: Boolean,
    now: Instant,
    zone: ZoneId = ZoneId.systemDefault(),
) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(16.dp)
  val userId = item.request.userId
  Column(
      verticalArrangement = Arrangement.spacedBy(12.dp),
      modifier =
          modifier
              .fillMaxWidth()
              .clip(shape)
              .background(colors.surfaceVariant)
              .border(1.dp, colors.outlineVariant, shape)
              .padding(16.dp)
              .testTag(MembershipRequestsTestTags.card(userId)),
  ) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
      RequestAvatar(item, size = 40.dp, fontSize = 14.sp)
      Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
        Text(
            text = item.shownName(),
            color = colors.onSurface,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // TalkBack focuses the name: it offers the list's Refresh there.
            modifier = Modifier.refreshAction(),
        )
        val applied = appliedAgo(item.request.createdAt, now, zone)
        Subtitle(subtitle(item.teamLabel(), applied) ?: applied, fontSize = 13.sp)
      }
    }
    if (item.shifts.isNotEmpty()) ChosenShifts(item, zone)
    RequestDecision(item, isProcessing, canAccept, onAccept, onReject)
  }
}

/**
 * Accept, into the request's team when its name is known, and Reject. Once the event has ended, a
 * request can only be rejected (#409).
 */
@Composable
private fun RequestDecision(
    item: MembershipRequestItemUIState,
    isProcessing: Boolean,
    canAccept: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val buttonShape = RoundedCornerShape(14.dp)
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    if (canAccept) {
      Button(
          onClick = onAccept,
          enabled = !isProcessing,
          shape = buttonShape,
          colors =
              ButtonDefaults.buttonColors(
                  containerColor = colors.primary,
                  contentColor = colors.onPrimary,
              ),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
          modifier =
              Modifier.weight(1f)
                  .testTag(MembershipRequestsTestTags.acceptButton(item.request.userId)),
      ) {
        ActionLabel(
            item.teamName?.let { stringResource(R.string.membership_requests_accept_into, it) }
                ?: stringResource(R.string.membership_requests_accept)
        )
      }
    }
    OutlinedButton(
        onClick = onReject,
        enabled = !isProcessing,
        shape = buttonShape,
        border = BorderStroke(1.dp, colors.outline),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurface),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        // Alone once the event has ended, it takes the width Accept leaves.
        modifier =
            (if (canAccept) Modifier else Modifier.weight(1f)).testTag(
                MembershipRequestsTestTags.rejectButton(item.request.userId)
            ),
    ) {
      ActionLabel(stringResource(R.string.membership_requests_reject))
    }
  }
}

/**
 * The requests accepted or rejected, in what looks like one rounded group: each row is an item of
 * its own, so only those on screen are composed, with the top corners rounded on the first one and
 * the bottom ones on the last.
 */
private fun LazyListScope.decidedRows(decided: List<MembershipRequestItemUIState>, zone: ZoneId) {
  itemsIndexed(decided, key = { _, item -> "decided_${item.request.userId}" }) { index, item ->
    val first = index == 0
    val last = index == decided.lastIndex
    DecidedRow(
        item,
        zone,
        decidedRowShape(first, last),
        last = last,
        // The group is followed by the gap between items, its rows are not.
        modifier = Modifier.padding(bottom = if (last) ITEM_GAP else 0.dp),
    )
  }
}

/** The corners of a decided row: rounded only where the group starts and ends. */
private fun decidedRowShape(first: Boolean, last: Boolean): RoundedCornerShape {
  val top = if (first) GROUP_CORNER else 0.dp
  val bottom = if (last) GROUP_CORNER else 0.dp
  return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

private val GROUP_CORNER = 16.dp

private val GROUP_BORDER = 1.dp

/**
 * The outline of the decided group, drawn row by row in [shape]: a row other than the [last] leaves
 * out its bottom line, which the top line of the next row draws, so the rows are divided by a
 * single line.
 */
private fun Modifier.groupBorder(shape: Shape, color: Color, last: Boolean): Modifier =
    drawWithContent {
      drawContent()
      val stroke = GROUP_BORDER.toPx()
      // Drawn as Modifier.border does, inset by half a stroke; extended by a stroke past the
      // bottom, then cut, so the bottom line falls outside the row.
      val extra = if (last) 0f else stroke
      val outline =
          shape.createOutline(
              Size(size.width - stroke, size.height - stroke + extra),
              layoutDirection,
              this,
          )
      clipRect {
        translate(stroke / 2, stroke / 2) { drawOutline(outline, color, style = Stroke(stroke)) }
      }
    }

/**
 * A request accepted or rejected: who applied, their team and the days of their shifts, and where
 * the request stands. Drawn as a slice of the decided group, in [shape]; the [last] one closes it.
 */
@Composable
private fun DecidedRow(
    item: MembershipRequestItemUIState,
    zone: ZoneId,
    shape: RoundedCornerShape,
    last: Boolean,
    modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val userId = item.request.userId
  Row(
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
      modifier =
          modifier
              .fillMaxWidth()
              .clip(shape)
              .background(colors.surfaceVariant)
              .groupBorder(shape, colors.outlineVariant, last)
              .semantics(mergeDescendants = true) {}
              .padding(horizontal = 16.dp, vertical = 12.dp)
              .testTag(MembershipRequestsTestTags.decided(userId)),
  ) {
    RequestAvatar(item, size = 32.dp, fontSize = 12.sp)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
      Text(
          text = item.shownName(),
          color = MaterialTheme.colorScheme.onSurface,
          fontSize = 14.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          // TalkBack focuses the row: it offers the list's Refresh there, as on a card.
          modifier = Modifier.refreshAction(),
      )
      subtitle(item.teamLabel(), item.shifts.formatDaySpan(zone).ifEmpty { null })?.let {
        Subtitle(it, fontSize = 12.sp)
      }
    }
    RequestStatusPill(
        item.request.status,
        Modifier.testTag(MembershipRequestsTestTags.status(userId)),
    )
  }
}

/**
 * The team of the request: its name, "No team" for a request that names none (#1083), or null when
 * the name could not be read, which leaves the team out.
 */
@Composable
private fun MembershipRequestItemUIState.teamLabel(): String? =
    if (request.hasNoTeam) stringResource(R.string.no_team) else teamName

/** The volunteer's public name, or "Unknown volunteer" as in the participants list without one. */
@Composable
private fun MembershipRequestItemUIState.shownName(): String =
    displayName ?: stringResource(R.string.participants_unknown_volunteer)

/**
 * The volunteer's initials on a round avatar, in their own tint, as the chat colors them. Hidden
 * from TalkBack: the name beside it says who it is.
 */
@Composable
private fun RequestAvatar(item: MembershipRequestItemUIState, size: Dp, fontSize: TextUnit) {
  val initials = avatarInitials(item.shownName())
  Box(
      contentAlignment = Alignment.Center,
      modifier =
          Modifier.size(size)
              .clip(CircleShape)
              .background(MaterialTheme.shifterColors.avatarBackground)
              .clearAndSetSemantics {
                testTag = MembershipRequestsTestTags.avatar(item.request.userId)
              },
  ) {
    Text(
        text = initials,
        color = MaterialTheme.shifterColors.chatTint(item.request.userId).strong,
        fontSize = fontSize,
        fontWeight = FontWeight.Bold,
    )
  }
}

@Composable
private fun Subtitle(text: String, fontSize: TextUnit) {
  Text(
      text = text,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      fontSize = fontSize,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
  )
}

/** "[first] · [second]", or the one of them known, or null without either. */
@Composable
private fun subtitle(first: String?, second: String?): String? =
    if (first != null && second != null) {
      stringResource(R.string.membership_requests_subtitle, first, second)
    } else first ?: second

/**
 * When the volunteer applied, seen from [now]: "applied just now", "applied 5 min ago", "applied 2
 * h ago" the same day, "applied yesterday", then "applied 3 days ago".
 */
@Composable
private fun appliedAgo(createdAt: Instant, now: Instant, zone: ZoneId): String {
  val minutes = Duration.between(createdAt, now).toMinutes().coerceAtLeast(0).toInt()
  val days =
      ChronoUnit.DAYS.between(createdAt.atZone(zone).toLocalDate(), now.atZone(zone).toLocalDate())
          .toInt()
  return when {
    minutes < 1 -> stringResource(R.string.membership_requests_applied_now)
    minutes < MINUTES_PER_HOUR ->
        pluralStringResource(R.plurals.membership_requests_applied_minutes, minutes, minutes)
    days < 1 -> {
      val hours = minutes / MINUTES_PER_HOUR
      pluralStringResource(R.plurals.membership_requests_applied_hours, hours, hours)
    }
    days == 1 -> stringResource(R.string.membership_requests_applied_yesterday)
    else -> pluralStringResource(R.plurals.membership_requests_applied_days, days, days)
  }
}

private const val MINUTES_PER_HOUR = 60

/**
 * The shifts the volunteer chose, folded by default to their hours and days: "4 hours Sat 20".
 * Unfolded, it counts them and lists each stretch, back-to-back ones joined, with its length
 * (#602).
 */
@Composable
private fun ChosenShifts(item: MembershipRequestItemUIState, zone: ZoneId) {
  val colors = MaterialTheme.colorScheme
  val userId = item.request.userId
  var expanded by rememberSaveable(userId) { mutableStateOf(false) }
  val foldLabel =
      stringResource(
          if (expanded) R.string.membership_requests_shifts_fold
          else R.string.membership_requests_shifts_unfold
      )
  val state =
      stringResource(
          if (expanded) R.string.membership_requests_shifts_expanded
          else R.string.membership_requests_shifts_collapsed
      )
  val hours = item.shifts.sumOf { Duration.between(it.startAt, it.endAt).toHours() }.toInt()
  Column(
      modifier =
          Modifier.fillMaxWidth()
              .clip(RoundedCornerShape(12.dp))
              .background(colors.surfaceContainer)
              .padding(bottom = if (expanded) 6.dp else 0.dp)
  ) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(onClickLabel = foldLabel, role = Role.Button) { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 10.dp)
                // Said as Android says any element that unfolds, with its expand and collapse
                // actions.
                .semantics(mergeDescendants = true) {
                  stateDescription = state
                  if (expanded) {
                    collapse(label = foldLabel) {
                      expanded = false
                      true
                    }
                  } else {
                    expand(label = foldLabel) {
                      expanded = true
                      true
                    }
                  }
                }
                .testTag(MembershipRequestsTestTags.shiftsFold(userId)),
    ) {
      Icon(
          Icons.Outlined.Schedule,
          contentDescription = null,
          tint = colors.onSurfaceVariant,
          modifier = Modifier.size(12.dp),
      )
      Text(
          text =
              if (expanded) {
                pluralStringResource(
                    R.plurals.membership_requests_shifts,
                    item.shiftCount,
                    item.shiftCount,
                )
              } else pluralStringResource(R.plurals.membership_requests_hours, hours, hours),
          color = colors.onSurface,
          fontSize = 14.sp,
          fontWeight = FontWeight.SemiBold,
      )
      if (expanded) Spacer(Modifier.weight(1f))
      else {
        Text(
            text = item.shifts.formatStartDays(zone),
            color = colors.onSurfaceVariant,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
      }
      Icon(
          if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
          // The click label and the state already say it.
          contentDescription = null,
          tint = colors.onSurfaceVariant,
          modifier = Modifier.size(16.dp),
      )
    }
    if (expanded) {
      item.shifts.forEachIndexed { index, slot ->
        val length = Duration.between(slot.startAt, slot.endAt).toHours().toInt()
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier.fillMaxWidth()
                    .padding(start = 32.dp, end = 12.dp, top = 6.dp, bottom = 6.dp)
                    .semantics(mergeDescendants = true) {}
                    .testTag(MembershipRequestsTestTags.shiftRow(userId, index)),
        ) {
          Text(
              text = slot.formatStretch(zone),
              color = colors.onSurface,
              fontSize = 14.sp,
              fontWeight = FontWeight.Medium,
              modifier = Modifier.weight(1f),
          )
          Text(
              text = pluralStringResource(R.plurals.membership_requests_hours, length, length),
              color = colors.onSurfaceVariant,
              fontSize = 13.sp,
          )
        }
      }
    }
  }
}

@Composable
private fun ActionLabel(text: String) {
  Text(
      text = text,
      fontSize = 14.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
  )
}

/** Where the request stands, in the colors of the matching status of My Events. */
@Composable
private fun RequestStatusPill(status: MembershipRequestStatus, modifier: Modifier = Modifier) {
  val text =
      when (status) {
        MembershipRequestStatus.PENDING -> R.string.membership_requests_status_pending
        MembershipRequestStatus.ACCEPTED -> R.string.membership_requests_status_accepted
        MembershipRequestStatus.REJECTED -> R.string.membership_requests_status_rejected
      }
  Pill(text = stringResource(text), colors = membershipStatusColors(status), modifier = modifier)
}
