// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.tutorial

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.ui.theme.LocalDarkTheme
import com.swent.shifter.ui.theme.shifterColors
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

object TutorialTestTags {
  const val SCREEN = "tutorialScreen"
  const val SKIP = "tutorialSkip"
  const val NEXT = "tutorialNext"
  const val GET_STARTED = "tutorialGetStarted"
  const val ROLE = "tutorialRole"

  fun page(index: Int) = "tutorialPage_$index"

  /** The step of the illustration on screen, counted from 0. */
  fun step(index: Int) = "tutorialStep_$index"
}

/** How long each step of an illustration stays, its tap included. */
private const val STEP_MILLIS = 2_000L

/** How long the finger takes to reach the next point, and then to tap it. */
private const val GLIDE_MILLIS = 600
private const val TAP_MILLIS = 400

/**
 * Figma "Tutorial": the pages of [mode]'s tutorial, swiped or turned with Next. Skip, on every page
 * but the last, Get started, on the last, and the system back all call [onDone], so that whoever
 * opened it decides where leaving it goes.
 */
@Composable
fun TutorialScreen(mode: UserMode, onDone: () -> Unit, modifier: Modifier = Modifier) {
  // Leaving is the caller's to decide, the system back included, so it goes through onDone too.
  BackHandler(onBack = onDone)
  val pages = remember(mode) { tutorialPages(mode) }
  val pagerState = rememberPagerState { pages.size }
  val scope = rememberCoroutineScope()
  val current = pagerState.currentPage
  val isLast = current == pages.lastIndex
  Scaffold(
      modifier = modifier.fillMaxSize().testTag(TutorialTestTags.SCREEN),
      containerColor = MaterialTheme.colorScheme.background,
  ) { padding ->
    Column(
        modifier = Modifier.padding(padding).padding(horizontal = 28.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      // A fixed height, so the pages do not move when Skip leaves on the last one.
      Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        RolePill(pages[current].role)
        Spacer(Modifier.weight(1f))
        if (!isLast) {
          TextButton(onClick = onDone, modifier = Modifier.testTag(TutorialTestTags.SKIP)) {
            Text(stringResource(R.string.tutorial_skip))
          }
        }
      }
      HorizontalPager(state = pagerState, modifier = Modifier.weight(1f)) { index ->
        PageContent(
            pages[index],
            onScreen = index == current,
            Modifier.testTag(TutorialTestTags.page(index)),
        )
      }
      PageDots(count = pages.size, current = current)
      Button(
          onClick = {
            if (isLast) onDone() else scope.launch { pagerState.animateScrollToPage(current + 1) }
          },
          modifier =
              Modifier.fillMaxWidth()
                  .padding(top = 24.dp)
                  .height(56.dp)
                  .testTag(if (isLast) TutorialTestTags.GET_STARTED else TutorialTestTags.NEXT),
          shape = RoundedCornerShape(18.dp),
      ) {
        Text(
            stringResource(if (isLast) R.string.tutorial_get_started else R.string.tutorial_next),
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
        )
      }
    }
  }
}

/** Who the page is for: the mode, or Manager on the volunteer's page about leading a team. */
@Composable
private fun RolePill(@StringRes role: Int) {
  Text(
      text = stringResource(role),
      color = MaterialTheme.colorScheme.onPrimaryContainer,
      fontSize = 12.sp,
      fontWeight = FontWeight.SemiBold,
      modifier =
          Modifier.background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
              .padding(horizontal = 10.dp, vertical = 4.dp)
              .testTag(TutorialTestTags.ROLE),
  )
}

/**
 * The illustration of [page] above its title and text. The text takes the height it needs, up to
 * half the page, and scrolls past it when a large font makes it taller, in landscape for instance;
 * the illustration takes the rest, so it never disappears.
 */
@Composable
private fun PageContent(page: TutorialPage, onScreen: Boolean, modifier: Modifier = Modifier) {
  BoxWithConstraints(modifier.fillMaxSize()) {
    val textMaxHeight = maxHeight / 2
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
      StepsLoop(
          page,
          onScreen,
          Modifier.weight(1f).fillMaxWidth().padding(vertical = 16.dp),
      )
      Column(
          modifier = Modifier.heightIn(max = textMaxHeight).verticalScroll(rememberScrollState()),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(
            text = stringResource(page.title),
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(page.text),
            color = MaterialTheme.shifterColors.mutedText,
            fontSize = 15.sp,
            textAlign = TextAlign.Center,
        )
      }
    }
  }
}

/**
 * The steps of [page]'s illustration, one after the other in a loop: the finger glides to what to
 * tap, taps it, and the next screen fades in. It runs from the first step while the page is
 * [onScreen], as the pager prepares the next page before it is shown. Decorative: the page's text
 * says the same for TalkBack.
 */
@Composable
private fun StepsLoop(page: TutorialPage, onScreen: Boolean, modifier: Modifier = Modifier) {
  val steps = page.steps
  var current by remember(steps) { mutableIntStateOf(0) }
  // The tap of the current step, from 0, not yet, to 1, done.
  val tap = remember(steps) { Animatable(0f) }
  LaunchedEffect(steps, onScreen) {
    if (!onScreen) return@LaunchedEffect
    current = 0
    tap.snapTo(0f)
    while (true) {
      delay(STEP_MILLIS - TAP_MILLIS)
      if (steps[current].taps) tap.animateTo(1f, tween(TAP_MILLIS)) else delay(TAP_MILLIS.toLong())
      current = (current + 1) % steps.size
      tap.snapTo(0f)
    }
  }
  val dark = LocalDarkTheme.current
  Box(modifier, contentAlignment = Alignment.Center) {
    BoxWithConstraints(Modifier.aspectRatio(PICTURE_WIDTH / PICTURE_HEIGHT)) {
      val unit = maxWidth / PICTURE_WIDTH
      Crossfade(targetState = current, label = "tutorialStep") { index ->
        val step = steps[index]
        Image(
            painter = painterResource(if (dark) step.dark else step.light),
            contentDescription = null,
            modifier = Modifier.fillMaxSize().testTag(TutorialTestTags.step(index)),
            contentScale = ContentScale.Fit,
        )
      }
      StepLabel(stringArrayResource(page.labels)[current], current, steps[current].y, unit)
      Finger(steps[current], tap = { tap.value })
    }
  }
}

/** The label of the step, beside the phone, sliding to the height of what it is about. */
@Composable
private fun StepLabel(text: String, index: Int, y: Int, unit: Dp) {
  val colors = MaterialTheme.colorScheme
  val top by animateDpAsState(unit * (y - 28), tween(GLIDE_MILLIS), label = "tutorialLabel")
  // Part of the picture: its text is sized with it rather than by the font scale.
  val fontSize = with(LocalDensity.current) { (unit * 12).toSp() }
  Box(
      modifier =
          Modifier.offset { IntOffset((unit * 234).roundToPx(), top.roundToPx()) }
              .size(width = unit * 112, height = unit * 56)
              .clearAndSetSemantics {},
      contentAlignment = Alignment.CenterStart,
  ) {
    Row(
        modifier =
            Modifier.background(colors.primary, RoundedCornerShape(unit * 12))
                .padding(horizontal = unit * 6, vertical = unit * 7),
        horizontalArrangement = Arrangement.spacedBy(unit * 6),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
          modifier = Modifier.size(unit * 18).background(colors.onPrimary, CircleShape),
          contentAlignment = Alignment.Center,
      ) {
        Text("${index + 1}", color = colors.primary, style = labelStyle(fontSize))
      }
      Text(text, color = colors.onPrimary, style = labelStyle(fontSize))
    }
  }
}

private fun labelStyle(fontSize: TextUnit) =
    TextStyle(fontSize = fontSize, lineHeight = fontSize * 1.2f, fontWeight = FontWeight.SemiBold)

/** The finger: it glides to the point of [step], and a ring spreads from it as it taps. */
@Composable
private fun Finger(step: TutorialStep, tap: () -> Float) {
  val ink = MaterialTheme.colorScheme.onBackground
  val point by
      animateOffsetAsState(
          Offset(step.x.toFloat(), step.y.toFloat()),
          tween(GLIDE_MILLIS),
          label = "tutorialFinger",
      )
  val alpha by animateFloatAsState(if (step.taps) 1f else 0f, label = "tutorialFingerAlpha")
  Canvas(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }) {
    val unit = size.width / PICTURE_WIDTH
    val center = point * unit
    val tapped = tap()
    // Pressed halfway through the tap, then released.
    val pressed = 1f - 0.3f * sin(PI.toFloat() * tapped)
    drawCircle(ink, radius = 22 * unit, center = center, alpha = 0.14f)
    drawCircle(ink, radius = 22 * unit, center = center, alpha = 0.6f, style = Stroke(unit * 1.5f))
    drawCircle(ink, radius = 10 * unit * pressed, center = center, alpha = 0.85f)
    drawCircle(
        ink,
        radius = (10 + 30 * tapped) * unit,
        center = center,
        alpha = if (tapped == 0f) 0f else 0.6f * (1 - tapped),
        style = Stroke(unit * 3),
    )
  }
}

/**
 * Where the user is in the tutorial: the current page's dot is longer. Read as "Page 2 of 5", and
 * said again when the page turns.
 */
@Composable
private fun PageDots(count: Int, current: Int) {
  val description = stringResource(R.string.tutorial_page_of, current + 1, count)
  Row(
      modifier =
          Modifier.padding(top = 16.dp).semantics {
            contentDescription = description
            liveRegion = LiveRegionMode.Polite
          },
      horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    repeat(count) { index ->
      val colors = MaterialTheme.colorScheme
      Box(
          Modifier.height(8.dp)
              .width(if (index == current) 24.dp else 8.dp)
              .background(
                  if (index == current) colors.primary else colors.outlineVariant,
                  CircleShape,
              )
      )
    }
  }
}
