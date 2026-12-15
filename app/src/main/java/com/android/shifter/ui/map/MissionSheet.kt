// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.NearMe
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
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
import com.swent.shifter.ui.theme.shifterColors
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
  const val DIRECTIONS = "MapMissionDirections"
  /** What the expanded card adds under the time bar (#880). */
  const val DETAILS = "MapMissionDetails"
  const val PLACE = "MapMissionPlace"
  /** How many people the mission has and needs, then its team. */
  const val STAFFING = "MapMissionStaffing"
  const val DESCRIPTION = "MapMissionDescription"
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
 * The space between the time bar and the details, revealed with them: the spacing of the now card's
 * compact body (`COMPACT_BODY` in `NowCardContainer`), which gave this gap before; change both
 * together.
 */
private val DETAILS_GAP = 10.dp

/**
 * The cards of the map's [missions], rising over the map in the now card's look, opened on
 * [selected]: each one gives its phase, when it starts or ends, its title and its hours. A swipe
 * sideways goes to the next or previous mission, in the order of [missions], and the page it
 * settles on is selected with [onSelect], so the pin and the camera follow (#878); a [selected]
 * changed elsewhere, by a tap on a pin, brings its page. Pulling the sheet down closes it
 * ([onDismiss]). Each card's Directions button asks for the walking route to its mission
 * ([onDirections], #879).
 *
 * The cards fold (#880): compact, they leave the map around the mission visible; [expanded], they
 * add the mission's place, staffing, team and description under the same header. A tap or a swipe
 * up asks to expand them with [onExpandedChange], a swipe down to fold them, then closes the sheet.
 * Every page is folded or expanded at once, so a swipe sideways keeps the card as it was.
 *
 * @param now the time the cards count from, such as [MapUiState.now].
 * @param zone the time zone the hours are shown in.
 * @param expanded whether the cards show their details, kept by the screen.
 */
@Composable
fun MissionSheet(
    missions: List<MissionPin>,
    selected: MissionPin,
    now: Instant,
    onDismiss: () -> Unit,
    onSelect: (MissionPin) -> Unit,
    zone: ZoneId,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onDirections: (MissionPin) -> Unit = {},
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
      expanded = expanded,
      onExpandedChange = onExpandedChange,
  ) { expansion ->
    if (pages.size > 1) {
      PageDots(
          count = pages.size,
          position = { pagerState.currentPage + pagerState.currentPageOffsetFraction },
          modifier = Modifier.padding(bottom = 8.dp),
      )
    }
    MissionPager(pagerState, pages, now, expansion, zone, onDirections)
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
    expansion: SheetExpansion,
    zone: ZoneId,
    onDirections: (MissionPin) -> Unit,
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
    MissionCard(
        CardState(pages[page], now),
        expansion,
        zone,
        isShown = page == pagerState.currentPage,
        onDirections = onDirections,
    )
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

/**
 * What the card's body draws, compared by its fields as [NowCardContainer] asks: the mission and
 * the time. Not how far it is expanded, which follows the finger at each frame (#1130): a change of
 * the state would run the container's own transition, whose size animation would lag behind the
 * finger.
 */
private data class CardState(val pin: MissionPin, val now: Instant)

/** Tags the node with [tag] on the card shown only, not on a neighbour peeking at the edge. */
private fun Modifier.tagIfShown(isShown: Boolean, tag: String): Modifier =
    if (isShown) testTag(tag) else this

private val MissionPhase.tone: NowTone
  get() =
      when (this) {
        MissionPhase.LIVE -> NowTone.LIVE
        MissionPhase.NEXT -> NowTone.SOON
        MissionPhase.UPCOMING,
        MissionPhase.PAST -> NowTone.CALM
      }

/**
 * The card of [card]'s mission, compact: its phase and headline on one row, its title and its time
 * bar; as far as it is expanded ([expansion]), its details under them, which grow with the finger.
 */
@Composable
private fun MissionCard(
    card: CardState,
    expansion: SheetExpansion,
    zone: ZoneId,
    isShown: Boolean,
    onDirections: (MissionPin) -> Unit,
) {
  val pin = card.pin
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
      headline = headline(pin, card.now, zone),
      state = card,
      compact = true,
  ) { state ->
    // Composed again only when the details appear or fill the card, not at each frame of a swipe.
    val detailsShown by remember(expansion) { derivedStateOf { expansion.fraction > 0f } }
    val discShown by remember(expansion) { derivedStateOf { expansion.fraction < 1f } }
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
          text = state.pin.marker.title,
          color = MaterialTheme.colorScheme.onSurface,
          fontSize = 17.sp,
          lineHeight = 21.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f).tagIfShown(isShown, MissionSheetTestTags.TITLE),
      )
      // Expanded, the full-width button under the details takes its place: it fades out as they
      // grow.
      if (discShown) {
        DirectionsButton(
            state.pin.marker.title,
            isShown,
            Modifier.foldedShareOf(expansion),
        ) {
          onDirections(state.pin)
        }
      }
    }
    // One item of the card with the time bar, so the gap above the details grows with them.
    Column {
      MissionTimeBar(state.pin, state.now, zone)
      // Grows under the same header, so nothing above it moves. Composed even folded, at no
      // height, so their height is known before the first swipe up and a swipe grows them over
      // it from its first frame; hidden then from a screen reader and the tests.
      Column(
          modifier =
              Modifier.revealedBy(expansion, measures = isShown)
                  .hiddenUnless(detailsShown)
                  .padding(top = DETAILS_GAP),
          verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        MissionDetails(state.pin, isShown)
        WideDirectionsButton(state.pin.marker.title, isShown) { onDirections(state.pin) }
      }
    }
  }
}

/**
 * Hides the content unless [shown]: from the semantics, so from a screen reader and the tests, and
 * from the focus, so a keyboard or a D-pad cannot reach a button drawn at no height.
 */
private fun Modifier.hiddenUnless(shown: Boolean): Modifier =
    if (shown) this else clearAndSetSemantics {}.focusProperties { canFocus = false }

/**
 * Gives the disc of the title row the height it takes in the row as far as the card is folded
 * ([expansion]): all of it folded, none expanded, and a share that follows the finger in between,
 * so the row neither grows at once when a fold begins nor shrinks at once when an expand ends: the
 * card's top edge stays under the finger (#1130). The disc keeps its size, centred on that space,
 * and fades with it.
 */
private fun Modifier.foldedShareOf(expansion: SheetExpansion): Modifier =
    layout { measurable, constraints ->
      val placeable = measurable.measure(constraints.copy(minHeight = 0))
      val height = (placeable.height * (1f - expansion.fraction)).roundToInt()
      layout(placeable.width, height) { placeable.place(0, (height - placeable.height) / 2) }
    }
    .graphicsLayer { alpha = 1f - expansion.fraction }

/**
 * The bar of [pin]'s hours: a countdown in the minutes before the user's next mission, else the
 * time bar. The bar carries the hours, and the pin the place: the card does not repeat them.
 */
@Composable
private fun MissionTimeBar(pin: MissionPin, now: Instant, zone: ZoneId) {
  val soon =
      pin.phase == MissionPhase.NEXT &&
          minutesLeft(now, pin.startAt) <= NowCardRules.SOON_BEFORE_START
  if (soon) {
    CountdownBar(
        start = pin.startAt,
        now = now,
        window = NowCardRules.SOON_BEFORE_START,
        color = NowTone.SOON.accent,
        zone = zone,
    )
  } else {
    // A mission closed before its end shows its bar full, without the time it had left.
    val barNow = if (pin.phase == MissionPhase.PAST) maxOf(now, pin.endAt) else now
    TimeBar(pin.startAt, pin.endAt, barNow, pin.phase.tone.accent, zone)
  }
}

/**
 * Figma "Details (expanded)": under a divider, the mission's place, its staffing and team, then its
 * description on three lines at most. A value the mission does not have leaves its line out.
 */
@Composable
private fun MissionDetails(pin: MissionPin, isShown: Boolean) {
  Column(
      modifier = Modifier.fillMaxWidth().tagIfShown(isShown, MissionSheetTestTags.DETAILS),
      verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    HorizontalDivider(color = MaterialTheme.shifterColors.divider)
    pin.address?.let {
      DetailRow(
          icon = Icons.Outlined.LocationOn,
          text = it,
          modifier = Modifier.tagIfShown(isShown, MissionSheetTestTags.PLACE),
      )
    }
    staffing(pin)?.let {
      DetailRow(
          icon = Icons.Outlined.Group,
          text = it,
          modifier = Modifier.tagIfShown(isShown, MissionSheetTestTags.STAFFING),
      )
    }
    pin.description?.let {
      Text(
          text = it,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          fontSize = 14.sp,
          lineHeight = 21.sp,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.tagIfShown(isShown, MissionSheetTestTags.DESCRIPTION),
      )
    }
  }
}

/**
 * Figma "Directions in the compact card": a primary disc at the end of the title row, which asks
 * for the walking route to the mission titled [title]. Only the card shown, [isShown], tags it.
 */
@Composable
private fun DirectionsButton(
    title: String,
    isShown: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
  // Material's filled icon button: a 40 dp primary disc in a 48 dp touch target, its ripple
  // following the disc.
  FilledIconButton(
      onClick = onClick,
      modifier = modifier.tagIfShown(isShown, MissionSheetTestTags.DIRECTIONS),
  ) {
    Icon(
        imageVector = Icons.Outlined.NearMe,
        contentDescription = stringResource(R.string.map_card_directions_description, title),
        modifier = Modifier.size(20.dp),
    )
  }
}

/**
 * Figma "Directions" of the expanded card: a full-width primary button under the details, which
 * asks for the walking route to the mission titled [title], with the disc's tag and description.
 * Only the card shown, [isShown], tags it. Not the app's `PrimaryButton`, which is taller and
 * rounder for a screen's main action than this button inside a card.
 */
@Composable
private fun WideDirectionsButton(title: String, isShown: Boolean, onClick: () -> Unit) {
  val description = stringResource(R.string.map_card_directions_description, title)
  Button(
      onClick = onClick,
      shape = RoundedCornerShape(14.dp),
      contentPadding = PaddingValues(horizontal = 16.dp),
      modifier =
          Modifier.fillMaxWidth()
              .height(48.dp)
              .semantics { contentDescription = description }
              .tagIfShown(isShown, MissionSheetTestTags.DIRECTIONS),
  ) {
    Icon(
        imageVector = Icons.Outlined.NearMe,
        contentDescription = null,
        modifier = Modifier.size(18.dp),
    )
    Spacer(Modifier.width(8.dp))
    Text(
        text = stringResource(R.string.map_card_directions),
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
    )
  }
}

/**
 * A line of the details: its [text] after a decorative [icon], which the text already says; one
 * node for a screen reader.
 */
@Composable
private fun DetailRow(icon: ImageVector, text: String, modifier: Modifier = Modifier) {
  Row(
      modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(18.dp),
    )
    Text(
        text = text,
        color = MaterialTheme.colorScheme.onSurface,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
  }
}

/**
 * How many people [pin] has of those it needs, then its team, such as "3 of 4 volunteers · Water
 * team"; either one alone when the other is unknown, or null when both are.
 */
@Composable
private fun staffing(pin: MissionPin): String? {
  val count =
      if (pin.volunteersNeeded > 0) {
        pluralStringResource(
            R.plurals.map_card_staffing,
            pin.volunteersNeeded,
            pin.assigned,
            pin.volunteersNeeded,
        )
      } else null
  val team = pin.teamName
  return if (count != null && team != null) {
    stringResource(R.string.map_card_staffing_team, count, team)
  } else count ?: team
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
