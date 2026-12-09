// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.time.formatTime
import com.swent.shifter.ui.components.nowcard.CountdownBar
import com.swent.shifter.ui.components.nowcard.NowCardContainer
import com.swent.shifter.ui.components.nowcard.NowCardRules
import com.swent.shifter.ui.components.nowcard.NowTone
import com.swent.shifter.ui.components.nowcard.TimeBar
import com.swent.shifter.ui.components.nowcard.accent
import com.swent.shifter.ui.components.time.formatDuration
import com.swent.shifter.ui.components.time.minutesLeft
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

object MissionSheetTestTags {
  const val SHEET = "MapMissionSheet"
  const val HANDLE = "MapMissionSheetHandle"
  const val TITLE = "MapMissionTitle"
  const val PAGER = "MapMissionPager"
  const val PAGE_DOTS = "MapMissionPageDots"
}

/** Within this of its start, a mission's headline counts down rather than giving its hour. */
private val COUNTDOWN_UNDER: Duration = Duration.ofHours(1)

/**
 * How far the pager reaches past the sheet on each side: the padding of the map's overlay, so the
 * neighbouring cards peek from the edges of the screen, as in the Figma.
 */
private val PAGER_BLEED = 16.dp

/** The gap between two cards of the pager. */
private val PAGE_SPACING = 8.dp

/** The space each side of the card: the next one peeks by the bleed, after the gap. */
private val PAGE_INSET = PAGER_BLEED + PAGE_SPACING

/** The most dots the page indicator shows; past them, the dots at its ends shrink. */
private const val MAX_DOTS = 7

private val DOT = 6.dp
private val CURRENT_DOT_WIDTH = 18.dp
private const val END_DOT_SCALE = 0.66f

/**
 * The cards of the map's [missions], rising over the map in the now card's look, opened on
 * [selected]: each one gives its phase, when it starts or ends, its title and its hours. A swipe
 * sideways goes to the next or previous mission, in the order of [missions], and the page it
 * settles on is selected with [onSelect], so the pin and the camera follow (#878); a [selected]
 * changed elsewhere, by a tap on a pin, brings its page. Pulling the sheet down closes it
 * ([onDismiss]).
 *
 * @param now the time the cards count from, such as [MapUiState.now].
 * @param zone the time zone the hours are shown in.
 */
@Composable
fun MissionSheet(
    missions: List<MissionPin>,
    selected: MissionPin,
    now: Instant,
    onDismiss: () -> Unit,
    onSelect: (MissionPin) -> Unit,
    zone: ZoneId,
    modifier: Modifier = Modifier,
) {
  // The selected mission may leave the list while its card slides away: it is then shown alone.
  val pages =
      if (missions.any { it.marker.id == selected.marker.id }) missions else listOf(selected)
  val selectedPage = pages.indexOfFirst { it.marker.id == selected.marker.id }
  val pagerState = rememberPagerState(initialPage = selectedPage) { pages.size }
  // A selection made elsewhere, or the missions reordered as their phases change, brings the
  // selected mission's page at once, found by its id: no animation for a tap on a pin. A swipe
  // under way is not cut short, since the finger's scroll has the higher priority; the page it
  // settles on is selected instead.
  LaunchedEffect(selected.marker.id, selectedPage) {
    if (pagerState.currentPage != selectedPage) pagerState.scrollToPage(selectedPage)
  }
  // Only the page the pager settles on is selected, so the map stays still during a drag.
  val currentPages by rememberUpdatedState(pages)
  val currentSelected by rememberUpdatedState(selected)
  val currentOnSelect by rememberUpdatedState(onSelect)
  LaunchedEffect(pagerState) {
    snapshotFlow { pagerState.settledPage }
        .collect { page ->
          val pin = currentPages.getOrNull(page) ?: return@collect
          if (pin.marker.id != currentSelected.marker.id) currentOnSelect(pin)
        }
  }
  SwipeDownSheet(
      onDismiss = onDismiss,
      handleTag = MissionSheetTestTags.HANDLE,
      modifier = modifier.testTag(MissionSheetTestTags.SHEET),
  ) {
    if (pages.size > 1) {
      PageDots(
          count = pages.size,
          position = { pagerState.currentPage + pagerState.currentPageOffsetFraction },
          modifier = Modifier.padding(bottom = 8.dp),
      )
    }
    MissionPager(pagerState, pages, now, zone)
  }
}

/**
 * The missions' cards side by side, one page each, keyed by mission so a card follows its mission
 * when the order changes. A screen reader goes from one to the next with its actions.
 */
@Composable
private fun MissionPager(
    pagerState: PagerState,
    pages: List<MissionPin>,
    now: Instant,
    zone: ZoneId,
) {
  val scope = rememberCoroutineScope()
  val next = stringResource(R.string.map_card_next_mission)
  val previous = stringResource(R.string.map_card_previous_mission)
  HorizontalPager(
      state = pagerState,
      modifier =
          Modifier.bleed(PAGER_BLEED)
              .fillMaxWidth()
              .semantics {
                customActions = buildList {
                  if (pagerState.currentPage < pages.lastIndex) {
                    add(
                        CustomAccessibilityAction(next) {
                          scope.launch {
                            pagerState.animateScrollToPage(pagerState.currentPage + 1)
                          }
                          true
                        }
                    )
                  }
                  if (pagerState.currentPage > 0) {
                    add(
                        CustomAccessibilityAction(previous) {
                          scope.launch {
                            pagerState.animateScrollToPage(pagerState.currentPage - 1)
                          }
                          true
                        }
                    )
                  }
                }
              }
              .testTag(MissionSheetTestTags.PAGER),
      contentPadding = PaddingValues(horizontal = PAGE_INSET),
      pageSpacing = PAGE_SPACING,
      key = { pages[it].marker.id },
      verticalAlignment = Alignment.Top,
  ) { page ->
    MissionCard(pages[page], now, zone, isShown = page == pagerState.currentPage)
  }
}

/**
 * Lays the content out [amount] wider on each side than the space it is given, centred on it, so it
 * reaches past its parent's padding.
 */
private fun Modifier.bleed(amount: Dp): Modifier = layout { measurable, constraints ->
  val extra = (amount * 2).roundToPx()
  val placeable =
      measurable.measure(
          constraints.copy(
              minWidth = constraints.minWidth + extra,
              maxWidth =
                  if (constraints.hasBoundedWidth) constraints.maxWidth + extra
                  else constraints.maxWidth,
          )
      )
  val width = (placeable.width - extra).coerceAtLeast(0)
  layout(width, placeable.height) { placeable.place(-extra / 2, 0) }
}

/**
 * Figma "Page dots": where the pager is among [count] missions, in a capsule over the map. The dot
 * of the current page is stretched, and stretches toward the next one as the cards follow the
 * finger, from [position], the page plus how far the pager is past it. Past [MAX_DOTS], only those
 * around the current page show, the ones at the ends smaller.
 */
@Composable
private fun PageDots(count: Int, position: () -> Float, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val currentPosition by rememberUpdatedState(position)
  // Composed again only when the page changes; the dots follow the finger in the draw phase.
  val current by
      remember(count) { derivedStateOf { currentPosition().roundToInt().coerceIn(0, count - 1) } }
  val first = (current - MAX_DOTS / 2).coerceIn(0, maxOf(0, count - MAX_DOTS))
  val last = minOf(count, first + MAX_DOTS) - 1
  val description = stringResource(R.string.map_card_page, current + 1, count)
  val dim = colors.onSurfaceVariant.copy(alpha = 0.5f)
  val bright = colors.onSurface
  Box(
      modifier =
          modifier
              .background(colors.surfaceContainer.copy(alpha = 0.85f), CircleShape)
              .padding(horizontal = 10.dp, vertical = 6.dp)
              .clearAndSetSemantics {
                contentDescription = description
                testTag = MissionSheetTestTags.PAGE_DOTS
              }
  ) {
    Canvas(Modifier.size(width = dotsWidth(count, first, last), height = DOT)) {
      val at = currentPosition()
      var x = 0f
      for (index in first..last) {
        val emphasis = (1f - abs(at - index)).coerceIn(0f, 1f)
        val scale = dotScale(index, first, last, count)
        val width = lerp(DOT, CURRENT_DOT_WIDTH, emphasis).toPx() * scale
        val height = DOT.toPx() * scale
        drawRoundRect(
            color = lerp(dim, bright, emphasis),
            topLeft = Offset(x, (size.height - height) / 2),
            size = Size(width, height),
            cornerRadius = CornerRadius(height / 2),
        )
        x += width + DOT.toPx()
      }
    }
  }
}

/** How much smaller the dot at [index] is: the ones at the ends shrink when more are cut off. */
private fun dotScale(index: Int, first: Int, last: Int, count: Int): Float {
  val atAnEnd = (index == first && first > 0) || (index == last && last < count - 1)
  return if (atAnEnd) END_DOT_SCALE else 1f
}

/**
 * The width the dots from [first] to [last] take with one of them stretched, so the capsule keeps
 * its size during a swipe, when the stretch moves from one dot to the next.
 */
private fun dotsWidth(count: Int, first: Int, last: Int): Dp {
  var width = CURRENT_DOT_WIDTH - DOT + DOT * (last - first)
  for (index in first..last) width += DOT * dotScale(index, first, last, count)
  return width
}

/** What the card's body draws, compared by its fields as [NowCardContainer] asks. */
private data class CardState(val pin: MissionPin, val now: Instant)

private val MissionPhase.tone: NowTone
  get() =
      when (this) {
        MissionPhase.LIVE -> NowTone.LIVE
        MissionPhase.NEXT -> NowTone.SOON
        MissionPhase.UPCOMING,
        MissionPhase.PAST -> NowTone.CALM
      }

@Composable
private fun MissionCard(pin: MissionPin, now: Instant, zone: ZoneId, isShown: Boolean) {
  val status =
      stringResource(
          when (pin.phase) {
            MissionPhase.LIVE -> R.string.map_phase_live
            MissionPhase.NEXT -> R.string.map_phase_next
            MissionPhase.UPCOMING -> R.string.map_phase_upcoming
            MissionPhase.PAST -> R.string.map_phase_past
          }
      )
  NowCardContainer(
      tone = pin.phase.tone,
      status = status,
      headline = headline(pin, now, zone),
      state = CardState(pin, now),
  ) { state ->
    Text(
        text = state.pin.marker.title,
        color = MaterialTheme.colorScheme.onSurface,
        fontSize = 17.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        // Only the card shown carries the tag, not a neighbour peeking at the edge.
        modifier = if (isShown) Modifier.testTag(MissionSheetTestTags.TITLE) else Modifier,
    )
    // The bar carries the hours, and the pin the place: the card does not repeat them.
    val soon =
        state.pin.phase == MissionPhase.NEXT &&
            minutesLeft(state.now, state.pin.startAt) <= NowCardRules.SOON_BEFORE_START
    if (soon) {
      CountdownBar(
          start = state.pin.startAt,
          now = state.now,
          window = NowCardRules.SOON_BEFORE_START,
          color = NowTone.SOON.accent,
          zone = zone,
      )
    } else {
      // A mission closed before its end shows its bar full, without the time it had left.
      val barNow =
          if (state.pin.phase == MissionPhase.PAST) maxOf(state.now, state.pin.endAt) else state.now
      TimeBar(state.pin.startAt, state.pin.endAt, barNow, state.pin.phase.tone.accent, zone)
    }
  }
}

/**
 * What the card says first: the time left of a live mission, when a past one ended, and when one to
 * come starts, counted down in its last hour. A mission closed before its end only says it is
 * completed: its end is still to come, and when it was closed is not known.
 */
@Composable
private fun headline(pin: MissionPin, now: Instant, zone: ZoneId): String =
    when (pin.phase) {
      MissionPhase.LIVE ->
          stringResource(R.string.now_card_left, formatDuration(minutesLeft(now, pin.endAt)))
      MissionPhase.PAST ->
          if (pin.endAt > now) stringResource(R.string.map_card_completed)
          else stringResource(R.string.map_card_ended_at, pin.endAt.formatTime(zone))
      MissionPhase.NEXT,
      MissionPhase.UPCOMING -> {
        val wait = minutesLeft(now, pin.startAt)
        if (wait < COUNTDOWN_UNDER) {
          stringResource(R.string.now_card_in, formatDuration(maxOf(wait, Duration.ofMinutes(1))))
        } else {
          stringResource(R.string.now_card_at, pin.startAt.formatTime(zone))
        }
      }
    }
