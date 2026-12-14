// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.location.LiveLocationSharingState
import com.swent.shifter.model.location.LiveLocationTarget
import com.swent.shifter.ui.location.LocalLocationSharing
import com.swent.shifter.ui.location.LocationSharingTestTags
import com.swent.shifter.ui.location.LocationSharingUi
import com.swent.shifter.ui.navigation.NavigationTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
class ShifterTopBarTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val title
    get() = composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE)

  private val backButton
    get() = composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON)

  private val bar
    get() = composeTestRule.onNodeWithTag(BAR).getUnclippedBoundsInRoot()

  private fun setBar(
      text: String = "Title",
      onBack: () -> Unit = {},
      actions: (@Composable () -> Unit)? = null,
  ) {
    composeTestRule.setContent {
      ShifterTheme {
        ShifterTopBar(
            title = text,
            onBack = onBack,
            modifier = Modifier.testTag(BAR),
            actions = actions,
        )
      }
    }
  }

  /** A menu button, as a screen passes it, counting its clicks in [onClick]. */
  private fun menuButton(onClick: () -> Unit = {}): @Composable () -> Unit = {
    IconButton(onClick = onClick, modifier = Modifier.testTag(ACTION)) {
      Icon(Icons.Filled.MoreVert, contentDescription = "More actions")
    }
  }

  private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
    val results = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
    return results.single()
  }

  @Test
  fun shifterTopBar_showsTheTitle() {
    setBar(text = "Create an event")

    title.assertTextEquals("Create an event")
  }

  @Test
  fun shifterTopBar_marksTheTitleAsAHeading() {
    setBar()

    title.assert(isHeading())
  }

  @Test
  fun shifterTopBar_callsOnBack() {
    var backCalls = 0
    setBar(onBack = { backCalls++ })

    backButton.performClick()

    assertEquals(1, backCalls)
  }

  @Test
  fun shifterTopBar_hasTheHeightOfItsBubblesAndTheirMargins() {
    setBar()

    composeTestRule.onNodeWithTag(BAR).assertHeightIsEqualTo(BAR_HEIGHT)
  }

  @Test
  fun shifterTopBar_whenTheStatusBarIsHidden_keepsItsHeight() {
    lateinit var view: View
    composeTestRule.setContent {
      view = LocalView.current
      ShifterTheme { ShifterTopBar(title = "Title", onBack = {}, modifier = Modifier.testTag(BAR)) }
    }
    composeTestRule.runOnIdle {
      ViewCompat.dispatchApplyWindowInsets(view, statusBar(visible = true))
    }
    val shown = composeTestRule.onNodeWithTag(BAR).getUnclippedBoundsInRoot().height

    // As the system reports it to the app while another window, such as the share sheet, is on top.
    composeTestRule.runOnIdle {
      ViewCompat.dispatchApplyWindowInsets(view, statusBar(visible = false))
    }

    val hidden = composeTestRule.onNodeWithTag(BAR).getUnclippedBoundsInRoot().height
    assertTrue("the status bar is taken into account, at $shown", shown > BAR_HEIGHT)
    assertEquals(shown.value, hidden.value, 0.5f)
  }

  /** A status bar of [STATUS_BAR_PX], shown or hidden. */
  private fun statusBar(visible: Boolean): WindowInsetsCompat {
    val type = WindowInsetsCompat.Type.statusBars()
    val height = Insets.of(0, STATUS_BAR_PX, 0, 0)
    return WindowInsetsCompat.Builder()
        .setInsets(type, if (visible) height else Insets.NONE)
        .setInsetsIgnoringVisibility(type, height)
        .setVisible(type, visible)
        .build()
  }

  @Test
  fun shifterTopBar_centersTheTitle() {
    setBar()

    val bar = composeTestRule.onNodeWithTag(BAR).getUnclippedBoundsInRoot()
    val text = title.getUnclippedBoundsInRoot()
    assertEquals((bar.left + bar.right).value, (text.left + text.right).value, 0.5f)
  }

  // Robolectric's default graphics mode lays no text out, so it would never report an ellipsis.
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  @Test
  fun shifterTopBar_withALongTitle_staysOnOneLineAndEllipsizes() {
    setBar(text = LONG_TITLE)

    val layout = title.textLayout()
    assertEquals(1, layout.lineCount)
    assertTrue(layout.isLineEllipsized(0))
    composeTestRule.onNodeWithTag(BAR).assertHeightIsEqualTo(BAR_HEIGHT)
  }

  @Test
  fun shifterTopBar_withALongTitle_doesNotCoverTheBackButton() {
    setBar(text = LONG_TITLE)

    assertTrue(title.getUnclippedBoundsInRoot().left >= backButton.getUnclippedBoundsInRoot().right)
    backButton.performClick()
  }

  @Test
  fun shifterTopBar_withALongTitle_staysClearOfTheBackBubble() {
    setBar(text = LONG_TITLE)

    val bar = composeTestRule.onNodeWithTag(BAR).getUnclippedBoundsInRoot()
    // The back bubble takes 48 dp at 16 dp from the left edge.
    assertTrue(title.getUnclippedBoundsInRoot().left >= bar.left + 64.dp)
  }

  @Test
  fun shifterTopBar_withALongTitle_doesNotCoverTheIndicatorRoom() {
    setBar(text = LONG_TITLE)

    val bar = composeTestRule.onNodeWithTag(BAR).getUnclippedBoundsInRoot()
    // The location indicator takes 48 dp at 16 dp from the right edge.
    assertTrue(title.getUnclippedBoundsInRoot().right <= bar.right - 64.dp)
  }

  @Test
  fun shifterTopBar_withActions_showsThemInTheRightCorner() {
    var clicks = 0
    setBar(actions = menuButton(onClick = { clicks++ }))

    // Their bubble takes 48 dp at 16 dp from the right edge, like the back bubble on the left, and
    // centers them: its middle is 40 dp from the edge.
    val action = composeTestRule.onNodeWithTag(ACTION).getUnclippedBoundsInRoot()
    assertEquals((bar.right - 40.dp).value, ((action.left + action.right) / 2).value, 0.5f)
    composeTestRule.onNodeWithTag(ACTION).performClick()

    assertEquals(1, clicks)
  }

  @Test
  fun shifterTopBar_withActions_keepsTheTitleCentered() {
    setBar(actions = menuButton())

    val text = title.getUnclippedBoundsInRoot()
    assertEquals((bar.left + bar.right).value, (text.left + text.right).value, 0.5f)
  }

  @Test
  fun shifterTopBar_withActionsAndALongTitle_leavesRoomForTheIndicatorAndThem() {
    setBar(text = LONG_TITLE, actions = menuButton())

    // The room of the indicator and of the actions: 48 dp each at 16 dp from the right edge.
    assertTrue(title.getUnclippedBoundsInRoot().right <= bar.right - 112.dp)
  }

  @Test
  fun shifterTopBar_withActionsAndTheIndicator_putsTheIndicatorOnTheirLeft() {
    composeTestRule.setContent {
      ShifterTheme {
        CompositionLocalProvider(LocalLocationSharing provides SHARING) {
          ShifterTopBar(
              title = "Title",
              onBack = {},
              modifier = Modifier.testTag(BAR),
              actions = menuButton(),
          )
        }
      }
    }

    // The actions keep the corner, and the indicator takes the 48 dp before their bubble.
    val action = composeTestRule.onNodeWithTag(ACTION).getUnclippedBoundsInRoot()
    val indicator =
        composeTestRule.onNodeWithTag(LocationSharingTestTags.INDICATOR).getUnclippedBoundsInRoot()
    assertEquals((bar.right - 40.dp).value, ((action.left + action.right) / 2).value, 0.5f)
    assertEquals((bar.right - 64.dp).value, indicator.right.value, 0.5f)
  }

  @Test
  fun shifterTopBar_withABackIcon_showsItAndCallsOnBack() {
    var backCalls = 0
    composeTestRule.setContent {
      ShifterTheme {
        ShifterTopBar(
            title = "Lakeside",
            onBack = { backCalls++ },
            back = BackTarget(Icons.Filled.Menu, BACK_TO_EVENTS),
        )
      }
    }

    // The icon replaces the chevron and its circle, and says where back leads.
    composeTestRule
        .onNodeWithTag(BackButtonTestTags.CIRCLE, useUnmergedTree = true)
        .assertDoesNotExist()
    backButton.assertContentDescriptionEquals(BACK_TO_EVENTS)
    backButton.performClick()

    assertEquals(1, backCalls)
    title.assertTextEquals("Lakeside")
  }

  @Test
  fun shifterTopBar_withoutAMenu_hasNoTitleButton() {
    setBar()

    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE_BUTTON).assertDoesNotExist()
  }

  @Test
  fun shifterTopBar_withAMenu_togglesItFromTheTitle() {
    var expanded by mutableStateOf(false)
    composeTestRule.setContent {
      ShifterTheme {
        ShifterTopBar(
            title = "Lakeside",
            onBack = {},
            menu =
                TitleMenu(
                    expanded = expanded,
                    label = if (expanded) "Close" else "Open",
                    onToggle = { expanded = !expanded },
                ),
        )
      }
    }
    val pill = composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE_BUTTON)

    pill.assertHasClickAction().assertContentDescriptionEquals("Open")
    pill.performClick()

    assertTrue(expanded)
    pill.assertContentDescriptionEquals("Close")
    // The title stays a heading of its own, centered on the bar.
    title.assertTextEquals("Lakeside").assert(isHeading())
    pill.performClick()
    assertFalse(expanded)
  }

  // Without native graphics, Robolectric measures no text, so the title would never be long.
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  @Test
  fun shifterTopBar_withAMenuAndALongTitle_keepsTheChevronInThePill() {
    composeTestRule.setContent {
      ShifterTheme {
        ShifterTopBar(
            title = LONG_TITLE,
            onBack = {},
            modifier = Modifier.testTag(BAR),
            menu = TitleMenu(expanded = false, label = "Open", onToggle = {}),
        )
      }
    }

    val bar = composeTestRule.onNodeWithTag(BAR).getUnclippedBoundsInRoot()
    val pill =
        composeTestRule
            .onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE_BUTTON)
            .getUnclippedBoundsInRoot()
    // The title gives way to the chevron rather than pushing it out of the pill.
    assertTrue(title.getUnclippedBoundsInRoot().right < pill.right)
    assertTrue(pill.right <= bar.right - 64.dp)
    composeTestRule.onNodeWithTag(BAR).assertHeightIsEqualTo(BAR_HEIGHT)
  }

  @Test
  fun shifterTopBarSpace_takesTheHeightOfTheBar() {
    composeTestRule.setContent {
      ShifterTheme {
        Column {
          ShifterTopBarSpace(modifier = Modifier.testTag(SPACE))
          // Without a modifier, it keeps the same room.
          Box(Modifier.testTag(PLAIN_SPACE)) { ShifterTopBarSpace() }
        }
      }
    }

    composeTestRule.onNodeWithTag(SPACE).assertHeightIsEqualTo(BAR_HEIGHT)
    composeTestRule.onNodeWithTag(PLAIN_SPACE).assertHeightIsEqualTo(BAR_HEIGHT)
  }

  @Test
  fun backBubble_callsOnBackFromTheChevron() {
    var backCalls = 0
    composeTestRule.setContent { ShifterTheme { BackBubble(onBack = { backCalls++ }) } }

    composeTestRule.onNodeWithTag(BackButtonTestTags.CIRCLE, useUnmergedTree = true).assertExists()
    backButton.performClick()

    assertEquals(1, backCalls)
  }

  private companion object {
    const val BAR = "bar"
    const val STATUS_BAR_PX = 48
    const val SPACE = "space"
    const val PLAIN_SPACE = "plainSpace"
    const val ACTION = "action"
    const val BACK_TO_EVENTS = "Back to events"
    // 48 dp bubbles with 12 dp above and below; the test draws no status bar.
    val BAR_HEIGHT = 72.dp
    val LONG_TITLE = "A very long event title ".repeat(10)
    /** A running session, so the indicator shows. */
    val SHARING =
        LocationSharingUi(
            states =
                mapOf(
                    LiveLocationTarget("marathon", "hydration", Instant.EPOCH, Instant.EPOCH) to
                        LiveLocationSharingState.SHARED
                ),
            labels = emptyMap(),
            onOpen = {},
            onOpenSettings = {},
            onRefreshStatus = {},
        )
  }
}
