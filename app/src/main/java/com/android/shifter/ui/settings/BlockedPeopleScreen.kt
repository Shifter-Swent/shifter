// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.time.formatDay
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.ShifterTopBar
import com.swent.shifter.ui.components.avatarInitials
import com.swent.shifter.ui.theme.shifterColors
import java.time.LocalDate
import java.time.ZoneId

object BlockedPeopleTestTags {
  const val SCREEN = "BlockedPeopleScreen"
  const val LOADING = "BlockedPeopleLoading"
  const val EMPTY = "BlockedPeopleEmpty"
  const val LOAD_FAILED = "BlockedPeopleLoadFailed"
  const val RETRY = "BlockedPeopleRetry"

  fun row(userId: String) = "BlockedPeopleRow_$userId"

  fun unblock(userId: String) = "BlockedPeopleUnblock_$userId"
}

/**
 * [BlockedPeopleScreen] wired to its [BlockedPeopleViewModel]: unblocks people, and tells in a
 * Snackbar when someone could not be unblocked.
 */
@Composable
fun BlockedPeopleRoute(viewModel: BlockedPeopleViewModel, onBack: () -> Unit) {
  val uiState by viewModel.uiState.collectAsState()
  val snackbarHostState = remember { SnackbarHostState() }
  val failed = uiState.unblockFailed
  val failedMessage = failed?.let {
    stringResource(R.string.blocked_people_unblock_failed, nameOf(it))
  }
  LaunchedEffect(failed) {
    if (failedMessage != null) {
      snackbarHostState.showSnackbar(failedMessage)
      viewModel.onUnblockErrorShown()
    }
  }
  BlockedPeopleScreen(
      state = uiState,
      onBack = onBack,
      onUnblock = viewModel::unblock,
      onRetry = viewModel::load,
      snackbarHostState = snackbarHostState,
  )
}

/**
 * Figma "Blocked people", opened from Settings: what blocking does, then the people blocked, each
 * with Unblock. Stateless: the caller unblocks them.
 *
 * @param zone the time zone the days of the blocks are read in, replaceable in tests.
 * @param today the day whose blocks read "Blocked today", replaceable in tests.
 */
@Composable
fun BlockedPeopleScreen(
    state: BlockedPeopleUiState,
    onBack: () -> Unit,
    onUnblock: (userId: String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
) {
  val colors = MaterialTheme.colorScheme
  Scaffold(
      modifier = modifier.fillMaxSize().testTag(BlockedPeopleTestTags.SCREEN),
      containerColor = colors.background,
      topBar = {
        ShifterTopBar(title = stringResource(R.string.settings_blocked_people), onBack = onBack)
      },
      snackbarHost = { SnackbarHost(snackbarHostState) },
  ) { padding ->
    Column(
        modifier = Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text(
          text = stringResource(R.string.blocked_people_explanation),
          color = colors.onSurfaceVariant,
          fontSize = 12.sp,
          lineHeight = 16.sp,
      )
      when {
        state.loadFailed -> LoadFailed(onRetry)
        state.isLoading ->
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
              ShifterLoadingIndicator(modifier = Modifier.testTag(BlockedPeopleTestTags.LOADING))
            }
        state.people.isEmpty() ->
            Text(
                text = stringResource(R.string.blocked_people_empty),
                color = MaterialTheme.shifterColors.mutedText,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 12.dp).testTag(BlockedPeopleTestTags.EMPTY),
            )
        else -> BlockedList(state.people, onUnblock, zone, today)
      }
    }
  }
}

/** Why the list is not shown, with Retry. */
@Composable
private fun LoadFailed(onRetry: () -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(
        text = stringResource(R.string.blocked_people_load_failed),
        color = MaterialTheme.colorScheme.error,
        fontSize = 12.sp,
        modifier = Modifier.weight(1f).testTag(BlockedPeopleTestTags.LOAD_FAILED),
    )
    TextButton(onClick = onRetry, modifier = Modifier.testTag(BlockedPeopleTestTags.RETRY)) {
      Text(stringResource(R.string.blocked_people_retry), fontWeight = FontWeight.SemiBold)
    }
  }
}

/** Figma "Blocked list": the people on one rounded card, one row each. */
@Composable
private fun BlockedList(
    people: List<BlockedPerson>,
    onUnblock: (userId: String) -> Unit,
    zone: ZoneId,
    today: LocalDate,
) {
  Column(
      modifier =
          Modifier.fillMaxWidth()
              .clip(RoundedCornerShape(22.dp))
              .background(MaterialTheme.colorScheme.surfaceContainer)
  ) {
    people.forEachIndexed { index, person ->
      if (index > 0) {
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 16.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
      }
      BlockedRow(person, onUnblock, zone, today)
    }
  }
}

/** Figma "BlockedPeople.row": their initials, name and when they were blocked, then Unblock. */
@Composable
private fun BlockedRow(
    person: BlockedPerson,
    onUnblock: (userId: String) -> Unit,
    zone: ZoneId,
    today: LocalDate,
) {
  val colors = MaterialTheme.colorScheme
  val name = nameOf(person)
  val unblockLabel = stringResource(R.string.blocked_people_unblock_named, name)
  Row(
      modifier =
          Modifier.fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 14.dp)
              .testTag(BlockedPeopleTestTags.row(person.userId)),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier.size(40.dp)
                .background(colors.errorContainer, CircleShape)
                // Hidden from TalkBack: the name beside it already says who it is.
                .clearAndSetSemantics {},
    ) {
      Text(
          text = avatarInitials(person.name),
          color = colors.onErrorContainer,
          fontSize = 14.sp,
          fontWeight = FontWeight.Bold,
      )
    }
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
          text = name,
          color = colors.onSurface,
          fontSize = 14.sp,
          fontWeight = FontWeight.SemiBold,
      )
      Text(
          text = blockedOn(person, zone, today),
          color = colors.onSurfaceVariant,
          fontSize = 11.sp,
      )
    }
    OutlinedButton(
        onClick = { onUnblock(person.userId) },
        modifier =
            Modifier.height(36.dp)
                // "Unblock Maya Bernard", so TalkBack says whom each button unblocks.
                .semantics { contentDescription = unblockLabel }
                .testTag(BlockedPeopleTestTags.unblock(person.userId)),
    ) {
      Text(stringResource(R.string.blocked_people_unblock), fontSize = 13.sp)
    }
  }
}

/** The name of [person], or "Unnamed member" when they have none or it could not be read. */
@Composable
private fun nameOf(person: BlockedPerson): String =
    person.name ?: stringResource(R.string.blocked_people_unnamed)

/** "Blocked today", "Blocked yesterday", or "Blocked on" its day. */
@Composable
private fun blockedOn(person: BlockedPerson, zone: ZoneId, today: LocalDate): String {
  val day = person.blockedAt.atZone(zone).toLocalDate()
  return when (day) {
    today -> stringResource(R.string.blocked_people_blocked_today)
    today.minusDays(1) -> stringResource(R.string.blocked_people_blocked_yesterday)
    else ->
        stringResource(
            R.string.blocked_people_blocked_on,
            day.formatDay(withYear = day.year != today.year),
        )
  }
}
