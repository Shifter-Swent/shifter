// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.membership

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.shift.formatStartDays
import com.swent.shifter.model.shift.formatStretch
import com.swent.shifter.ui.components.Pill
import com.swent.shifter.ui.components.RefreshableList
import com.swent.shifter.ui.components.membershipStatusColors
import com.swent.shifter.ui.components.refreshAction
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** Tags of the requests list, per request: the volunteer's id identifies it within an event. */
object MembershipRequestsTestTags {
  fun status(userId: String) = "MembershipRequestStatus_$userId"

  fun acceptButton(userId: String) = "MembershipRequestAccept_$userId"

  /** The header of the shifts the volunteer chose, which folds and unfolds them. */
  fun shiftsFold(userId: String) = "MembershipRequestShifts_$userId"

  /** The [index]-th stretch of shifts the volunteer chose, by start, once unfolded. */
  fun shiftRow(userId: String, index: Int) = "MembershipRequestShift_${userId}_$index"
}

/**
 * The requests to join the event, one card each. Pulling the list down reloads it with [onRetry].
 */
@Composable
fun MembershipRequestsScreen(
    uiState: MembershipRequestUIState,
    onAccept: (String) -> Unit,
    onReject: (String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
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
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      if (firstLoad) {
        item { CircularProgressIndicator(color = colors.primary) }
      }
      uiState.errorMsg?.let { message ->
        item {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = message,
                color = colors.error,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            )
            TextButton(
                onClick = onRetry,
                enabled = !uiState.isLoading && uiState.processingRequestIds.isEmpty(),
            ) {
              Text(
                  text = stringResource(R.string.membership_requests_retry),
                  fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }
      }
      if (!firstLoad && uiState.errorMsg == null && uiState.requests.isEmpty()) {
        item {
          Text(
              text = stringResource(R.string.membership_requests_empty),
              color = colors.onSurfaceVariant,
              fontSize = 14.sp,
              textAlign = TextAlign.Center,
              modifier = Modifier.padding(24.dp),
          )
        }
      }
      items(uiState.requests, key = { it.request.userId }) { item ->
        MembershipRequestCard(
            item = item,
            isProcessing = item.request.id in uiState.processingRequestIds,
            onAccept = { onAccept(item.request.userId) },
            onReject = { onReject(item.request.userId) },
            canAccept = !uiState.hasEnded,
        )
      }
    }
  }
}

/** One request, drawn like the cards of My Events. */
@Composable
fun MembershipRequestCard(
    item: MembershipRequestItemUIState,
    isProcessing: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier,
    canAccept: Boolean,
    zone: ZoneId = ZoneId.systemDefault(),
) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(16.dp)
  Column(
      verticalArrangement = Arrangement.spacedBy(10.dp),
      modifier =
          modifier
              .fillMaxWidth()
              .clip(shape)
              .background(colors.surfaceVariant)
              .border(1.dp, colors.outlineVariant, shape)
              .padding(16.dp),
  ) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
      Text(
          text = item.displayName,
          color = colors.onSurface,
          fontSize = 16.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          // TalkBack focuses the name: it offers the list's Refresh there.
          modifier = Modifier.weight(1f).refreshAction(),
      )
      RequestStatusPill(
          item.request.status,
          Modifier.testTag(MembershipRequestsTestTags.status(item.request.userId)),
      )
    }
    if (item.shifts.isNotEmpty()) ChosenShifts(item, zone)
    if (item.request.status == MembershipRequestStatus.PENDING) {
      val buttonShape = RoundedCornerShape(14.dp)
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Once the event has ended, a request can only be rejected (#409).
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
              modifier =
                  Modifier.weight(1f)
                      .height(40.dp)
                      .testTag(MembershipRequestsTestTags.acceptButton(item.request.userId)),
          ) {
            ActionLabel(R.string.membership_requests_accept)
          }
        }
        OutlinedButton(
            onClick = onReject,
            enabled = !isProcessing,
            shape = buttonShape,
            border = BorderStroke(1.dp, colors.outline),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurface),
            modifier = Modifier.weight(1f).height(40.dp),
        ) {
          ActionLabel(R.string.membership_requests_reject)
        }
      }
    }
  }
}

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
              .clip(RoundedCornerShape(10.dp))
              .background(colors.background)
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
private fun ActionLabel(@StringRes text: Int) {
  Text(text = stringResource(text), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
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

@Preview
@Composable
private fun MembershipRequestsScreenPreview() {
  val request =
      MembershipRequest(
          id = "alice",
          userId = "alice",
          teamId = "bar",
          availability = listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(3600))),
          createdAt = Instant.EPOCH,
      )
  ShifterTheme {
    MembershipRequestsScreen(
        MembershipRequestUIState(
            requests = listOf(MembershipRequestItemUIState(request, "Alice Martin")),
            isLoading = false,
        ),
        {},
        {},
        {},
    )
  }
}
