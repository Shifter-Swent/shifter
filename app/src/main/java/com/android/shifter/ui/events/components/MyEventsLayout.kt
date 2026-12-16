// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.ui.components.ErrorMessage
import com.swent.shifter.ui.components.OfflineNotice
import com.swent.shifter.ui.components.RefreshableList
import com.swent.shifter.ui.components.ShifterLoadingIndicator
import com.swent.shifter.ui.components.refreshAction
import com.swent.shifter.ui.events.EventCardUi
import com.swent.shifter.ui.events.EventTab
import com.swent.shifter.ui.events.MyEventsTestTags
import com.swent.shifter.ui.events.MyEventsUiState

/**
 * Layout shared by the staff and the organizer My Events screens: header, tabs, the cards of the
 * selected tab, and [floatingContent] drawn over the bottom of the list.
 *
 * The floating buttons are the [Scaffold]'s bottom bar: the list still scrolls behind them, but it
 * reserves exactly their height, so the last card always stops above them whatever the font size.
 *
 * @param emptyHint what to do next, said in place of the cards while the user has no event at all.
 * @param cardAction the action link of each card, or null to hide it.
 * @param cardOpen what tapping each card does, or null for a card that cannot be opened.
 * @param cardChangeShifts what the Change my shifts button of each card does, or null to hide it.
 * @param onRefresh reloads the cards when the list, or its message, is pulled down, or when Retry
 *   of a failed load is tapped.
 * @param snackbarHost shown above the floating buttons, e.g. to confirm a request just sent or to
 *   say that a withdrawal failed.
 */
@Composable
fun MyEventsLayout(
    state: MyEventsUiState,
    avatarInitial: String,
    onTabSelected: (EventTab) -> Unit,
    onAvatarClick: () -> Unit,
    emptyHint: EmptyEventsHint,
    cardAction: (EventCardUi) -> EventCardAction?,
    modifier: Modifier = Modifier,
    cardOpen: (EventCardUi) -> (() -> Unit)? = { null },
    cardChangeShifts: (EventCardUi) -> (() -> Unit)? = { null },
    subtitle: String? = null,
    onRefresh: () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    floatingContent: @Composable BoxScope.() -> Unit = {},
) {
  Scaffold(
      modifier = modifier.fillMaxSize().safeDrawingPadding(),
      containerColor = MaterialTheme.colorScheme.background,
      // The insets are already handled by safeDrawingPadding.
      contentWindowInsets = WindowInsets(0),
      bottomBar = { Box(Modifier.fillMaxWidth()) { floatingContent() } },
      snackbarHost = snackbarHost,
  ) { innerPadding ->
    Column(Modifier.fillMaxSize()) {
      MyEventsTopBar(
          avatarInitial = avatarInitial,
          onAvatarClick = onAvatarClick,
          subtitle = subtitle,
      )
      EventTabs(selected = state.selectedTab, onSelect = onTabSelected)
      // The cards stay usable under it: they only may be out of date.
      if (state.offline) {
        OfflineNotice(
            Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp)
                .testTag(MyEventsTestTags.OFFLINE_NOTICE),
            lastSynced = state.lastSyncedAt,
        )
      }
      // A reload that fails keeps the cards already shown: the error goes above them.
      if (state.loadFailed && state.visibleEvents.isNotEmpty()) {
        LoadError(state.isLoading, onRefresh)
      }
      RefreshableList(
          isLoading = state.isLoading,
          // The centred spinner says it while there are no cards to keep.
          hasContent = state.visibleEvents.isNotEmpty(),
          onRefresh = onRefresh,
          modifier = Modifier.fillMaxSize(),
      ) {
        when {
          // A reload keeps the cards already shown instead of replacing them with the spinner.
          state.isLoading && state.visibleEvents.isEmpty() ->
              ShifterLoadingIndicator(
                  modifier = Modifier.align(Alignment.Center).testTag(MyEventsTestTags.LOADING)
              )
          // In a list, so that it can be pulled to reload too.
          state.loadFailed && state.visibleEvents.isEmpty() ->
              LazyColumn(Modifier.fillMaxSize()) { item { LoadError(state.isLoading, onRefresh) } }
          // A first-time user, who has no event in either tab, is told how to get one.
          state.selectedTab == EventTab.UPCOMING && state.hasNoEvents ->
              EmptyEventsHintCard(emptyHint, innerPadding.calculateBottomPadding())
          state.visibleEvents.isEmpty() ->
              CenteredMessage(
                  stringResource(
                      if (state.selectedTab == EventTab.UPCOMING) R.string.my_events_empty_upcoming
                      else R.string.my_events_empty_past
                  ),
                  MyEventsTestTags.EMPTY_STATE,
              )
          else ->
              LazyColumn(
                  contentPadding =
                      PaddingValues(
                          start = 16.dp,
                          top = 16.dp,
                          end = 16.dp,
                          bottom = innerPadding.calculateBottomPadding() + 16.dp,
                      ),
                  verticalArrangement = Arrangement.spacedBy(16.dp),
                  modifier = Modifier.fillMaxSize().testTag(MyEventsTestTags.EVENT_LIST),
              ) {
                items(state.visibleEvents, key = { it.id }) { card ->
                  EventCard(
                      card = card,
                      action = cardAction(card),
                      onOpen = cardOpen(card),
                      onChangeShifts = cardChangeShifts(card),
                      cover = state.covers[card.id],
                  )
                }
              }
        }
      }
    }
  }
}

/** A message centred in the list's place, in a list so that it can be pulled to reload too. */
@Composable
private fun CenteredMessage(text: String, testTag: String) {
  LazyColumn(Modifier.fillMaxSize()) {
    item {
      Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(24.dp).refreshAction().testTag(testTag),
        )
      }
    }
  }
}

/**
 * Why the events could not be loaded, under the tabs, in place of the cards or above the ones a
 * failed reload keeps, with a Retry that reloads them, disabled while a reload runs.
 */
@Composable
private fun LoadError(isLoading: Boolean, onRetry: () -> Unit) =
    ErrorMessage(
        message = stringResource(R.string.my_events_load_error),
        testTag = MyEventsTestTags.ERROR,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        onRetry = onRetry,
        retryTestTag = MyEventsTestTags.RETRY,
        retryEnabled = !isLoading,
    )
