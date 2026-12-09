// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.tutorial

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swent.shifter.R
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.ui.theme.LocalDarkTheme
import com.swent.shifter.ui.theme.shifterColors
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

/** How long each step of an illustration stays, as in the Figma prototype. */
private const val STEP_MILLIS = 1_600L

/** One step of a page's illustration, pictured once for the light theme and once for the dark. */
private data class TutorialStep(@DrawableRes val light: Int, @DrawableRes val dark: Int)

/**
 * One page of a tutorial: who it is for, what to do, and the steps of its illustration, the app's
 * own screens with the finger on what to tap, shown one after the other in a loop.
 */
private data class TutorialPage(
    @StringRes val role: Int,
    @StringRes val title: Int,
    @StringRes val text: Int,
    val steps: List<TutorialStep>,
)

private fun steps(vararg pictures: Pair<Int, Int>) = pictures.map { (light, dark) ->
  TutorialStep(light, dark)
}

private fun volunteer(@StringRes title: Int, @StringRes text: Int, steps: List<TutorialStep>) =
    TutorialPage(R.string.tutorial_role_volunteer, title, text, steps)

private fun organizer(@StringRes title: Int, @StringRes text: Int, steps: List<TutorialStep>) =
    TutorialPage(R.string.tutorial_role_organizer, title, text, steps)

/**
 * The pages of [mode]'s tutorial, in the order the user meets them. The Volunteer one ends with
 * what a manager does, for the Manager role, as any volunteer can be made one.
 */
private fun tutorialPages(mode: UserMode): List<TutorialPage> =
    when (mode) {
      UserMode.VOLUNTEER ->
          listOf(
              volunteer(
                  R.string.tutorial_volunteer_join_title,
                  R.string.tutorial_volunteer_join,
                  steps(
                      R.drawable.tutorial_volunteer_1_1_light to
                          R.drawable.tutorial_volunteer_1_1_dark,
                      R.drawable.tutorial_volunteer_1_2_light to
                          R.drawable.tutorial_volunteer_1_2_dark,
                      R.drawable.tutorial_volunteer_1_3_light to
                          R.drawable.tutorial_volunteer_1_3_dark,
                      R.drawable.tutorial_volunteer_1_4_light to
                          R.drawable.tutorial_volunteer_1_4_dark,
                  ),
              ),
              volunteer(
                  R.string.tutorial_volunteer_answer_title,
                  R.string.tutorial_volunteer_answer,
                  steps(
                      R.drawable.tutorial_volunteer_2_1_light to
                          R.drawable.tutorial_volunteer_2_1_dark,
                      R.drawable.tutorial_volunteer_2_2_light to
                          R.drawable.tutorial_volunteer_2_2_dark,
                      // A locked phone, dark in both themes.
                      R.drawable.tutorial_volunteer_2_3_dark to
                          R.drawable.tutorial_volunteer_2_3_dark,
                  ),
              ),
              volunteer(
                  R.string.tutorial_volunteer_day_title,
                  R.string.tutorial_volunteer_day,
                  steps(
                      R.drawable.tutorial_volunteer_3_1_light to
                          R.drawable.tutorial_volunteer_3_1_dark,
                      R.drawable.tutorial_volunteer_3_2_light to
                          R.drawable.tutorial_volunteer_3_2_dark,
                      R.drawable.tutorial_volunteer_3_3_light to
                          R.drawable.tutorial_volunteer_3_3_dark,
                  ),
              ),
              volunteer(
                  R.string.tutorial_volunteer_chat_title,
                  R.string.tutorial_volunteer_chat,
                  steps(
                      R.drawable.tutorial_volunteer_4_1_light to
                          R.drawable.tutorial_volunteer_4_1_dark,
                      R.drawable.tutorial_volunteer_4_2_light to
                          R.drawable.tutorial_volunteer_4_2_dark,
                      R.drawable.tutorial_volunteer_4_3_light to
                          R.drawable.tutorial_volunteer_4_3_dark,
                  ),
              ),
              TutorialPage(
                  R.string.tutorial_role_manager,
                  R.string.tutorial_volunteer_manager_title,
                  R.string.tutorial_volunteer_manager,
                  steps(
                      R.drawable.tutorial_volunteer_5_1_light to
                          R.drawable.tutorial_volunteer_5_1_dark,
                      R.drawable.tutorial_volunteer_5_2_light to
                          R.drawable.tutorial_volunteer_5_2_dark,
                      R.drawable.tutorial_volunteer_5_3_light to
                          R.drawable.tutorial_volunteer_5_3_dark,
                      R.drawable.tutorial_volunteer_5_4_light to
                          R.drawable.tutorial_volunteer_5_4_dark,
                  ),
              ),
          )
      UserMode.ORGANIZER ->
          listOf(
              organizer(
                  R.string.tutorial_organizer_create_title,
                  R.string.tutorial_organizer_create,
                  steps(
                      R.drawable.tutorial_organizer_1_1_light to
                          R.drawable.tutorial_organizer_1_1_dark,
                      R.drawable.tutorial_organizer_1_2_light to
                          R.drawable.tutorial_organizer_1_2_dark,
                      R.drawable.tutorial_organizer_1_3_light to
                          R.drawable.tutorial_organizer_1_3_dark,
                  ),
              ),
              organizer(
                  R.string.tutorial_organizer_missions_title,
                  R.string.tutorial_organizer_missions,
                  steps(
                      R.drawable.tutorial_organizer_2_1_light to
                          R.drawable.tutorial_organizer_2_1_dark,
                      R.drawable.tutorial_organizer_2_2_light to
                          R.drawable.tutorial_organizer_2_2_dark,
                      R.drawable.tutorial_organizer_2_3_light to
                          R.drawable.tutorial_organizer_2_3_dark,
                      R.drawable.tutorial_organizer_2_4_light to
                          R.drawable.tutorial_organizer_2_4_dark,
                  ),
              ),
              organizer(
                  R.string.tutorial_organizer_schedule_title,
                  R.string.tutorial_organizer_schedule,
                  steps(
                      R.drawable.tutorial_organizer_3_1_light to
                          R.drawable.tutorial_organizer_3_1_dark,
                      R.drawable.tutorial_organizer_3_2_light to
                          R.drawable.tutorial_organizer_3_2_dark,
                      R.drawable.tutorial_organizer_3_3_light to
                          R.drawable.tutorial_organizer_3_3_dark,
                      R.drawable.tutorial_organizer_3_4_light to
                          R.drawable.tutorial_organizer_3_4_dark,
                  ),
              ),
              organizer(
                  R.string.tutorial_organizer_day_title,
                  R.string.tutorial_organizer_day,
                  steps(
                      R.drawable.tutorial_organizer_4_1_light to
                          R.drawable.tutorial_organizer_4_1_dark,
                      R.drawable.tutorial_organizer_4_2_light to
                          R.drawable.tutorial_organizer_4_2_dark,
                      R.drawable.tutorial_organizer_4_3_light to
                          R.drawable.tutorial_organizer_4_3_dark,
                  ),
              ),
              organizer(
                  R.string.tutorial_organizer_chat_title,
                  R.string.tutorial_organizer_chat,
                  steps(
                      R.drawable.tutorial_organizer_5_1_light to
                          R.drawable.tutorial_organizer_5_1_dark,
                      R.drawable.tutorial_organizer_5_2_light to
                          R.drawable.tutorial_organizer_5_2_dark,
                      R.drawable.tutorial_organizer_5_3_light to
                          R.drawable.tutorial_organizer_5_3_dark,
                      R.drawable.tutorial_organizer_5_4_light to
                          R.drawable.tutorial_organizer_5_4_dark,
                  ),
              ),
          )
    }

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
        PageContent(pages[index], Modifier.testTag(TutorialTestTags.page(index)))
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
private fun PageContent(page: TutorialPage, modifier: Modifier = Modifier) {
  BoxWithConstraints(modifier.fillMaxSize()) {
    val textMaxHeight = maxHeight / 2
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
      StepsLoop(
          page.steps,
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
 * The [steps] of a page's illustration, each for [STEP_MILLIS], fading into the next and starting
 * over after the last. Decorative: the page's text says the same for TalkBack.
 */
@Composable
private fun StepsLoop(steps: List<TutorialStep>, modifier: Modifier = Modifier) {
  var current by remember(steps) { mutableIntStateOf(0) }
  LaunchedEffect(steps) {
    while (true) {
      delay(STEP_MILLIS)
      current = (current + 1) % steps.size
    }
  }
  val dark = LocalDarkTheme.current
  Crossfade(targetState = current, modifier = modifier, label = "tutorialStep") { index ->
    val step = steps[index]
    Image(
        painter = painterResource(if (dark) step.dark else step.light),
        contentDescription = null,
        modifier = Modifier.fillMaxSize().testTag(TutorialTestTags.step(index)),
        contentScale = ContentScale.Fit,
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
