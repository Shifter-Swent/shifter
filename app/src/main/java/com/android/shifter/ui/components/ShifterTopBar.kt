// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.swent.shifter.ui.location.LocationSharingIndicator
import com.swent.shifter.ui.navigation.NavigationTestTags

// The surface of the ShifterNavigationBar, so the two bars read as one set.
private val BubbleBorder = 0.5.dp
// The edge of a bubble whose menu is open, in the primary color.
private val OpenBubbleBorder = 1.dp
private val BubbleElevation = 6.dp
private val BubbleHeight = 48.dp

// The bubbles sit 16 dp from the sides and 12 dp below the status bar, as in the Figma.
private val BarSide = 16.dp
private val BarVertical = 12.dp

// Room left on each side of the title for a bubble of 48 dp and its gap.
private val SideRoom = BubbleHeight + 8.dp

/**
 * Where a back button leads when it is not simply back: it shows [icon] instead of the chevron,
 * read out as [label], such as the list of events an event's tabs go back to.
 */
class BackTarget(val icon: ImageVector, val label: String)

/**
 * A title pill that opens a menu, such as the list of the user's events: it shows a chevron, up
 * while the menu is [expanded], and calls [onToggle] when tapped, read out as [label], such as
 * "Switch event" or, while the menu is open, "Close the events".
 */
class TitleMenu(val expanded: Boolean, val label: String, val onToggle: () -> Unit)

/**
 * The header of every screen with a way back, as floating bubbles like the navigation bar: a round
 * one around the back button calling [onBack] on the left, a pill holding the [title], centered on
 * the screen and ellipsized when too long, and the [LocationSharingIndicator] on the right. With a
 * [back] target, the back bubble shows its icon and label instead of the chevron. With a [menu],
 * the pill shows a chevron and opens it when tapped. With [actions], an action button such as a
 * menu, a round bubble like the back one holds it in the right corner, after the indicator. The bar
 * has no background: a screen keeps its content below it, or draws it over its own layers and keeps
 * their room with a [ShifterTopBarSpace].
 */
@Composable
fun ShifterTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    back: BackTarget? = null,
    menu: TitleMenu? = null,
    actions: (@Composable () -> Unit)? = null,
) {
  // The pill fits its title, so widening the room on both sides keeps a short title centered and
  // only cuts a long one before the indicator and the actions.
  val sideRoom = if (actions == null) SideRoom else SideRoom + BubbleHeight
  Box(modifier = modifier.fillMaxWidth().barPadding(statusBarInsets).height(BubbleHeight)) {
    BackBubble(onBack = onBack, back = back, modifier = Modifier.align(Alignment.CenterStart))
    TitlePill(
        title = title,
        menu = menu,
        modifier =
            Modifier.align(Alignment.Center).padding(horizontal = sideRoom).height(BubbleHeight),
    )
    Row(
        modifier = Modifier.align(Alignment.CenterEnd),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      // 48 dp when it shows, nothing otherwise, so the actions keep the corner of the Figma.
      LocationSharingIndicator()
      if (actions != null)
          Bubble(modifier = Modifier.size(BubbleHeight)) {
            Box(contentAlignment = Alignment.Center) { actions() }
          }
    }
  }
}

/**
 * The pill of the [title], tappable with a chevron when it opens a [menu]. The tap is caught by a
 * layer under the title, so the title stays a heading of its own rather than the button's text.
 */
@Composable
private fun TitlePill(title: String, menu: TitleMenu?, modifier: Modifier) {
  val colors = MaterialTheme.colorScheme
  Bubble(modifier = modifier, border = if (menu?.expanded == true) colors.primary else null) {
    Box(contentAlignment = Alignment.Center) {
      if (menu != null) {
        Box(
            Modifier.matchParentSize()
                .testTag(NavigationTestTags.TOP_BAR_TITLE_BUTTON)
                .semantics { contentDescription = menu.label }
                .clickable(role = Role.Button, onClick = menu.onToggle)
        )
      }
      Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center,
          // The chevron takes most of the padding on its side, so the title stays near the center.
          modifier = Modifier.padding(start = 24.dp, end = if (menu == null) 24.dp else 12.dp),
      ) {
        Text(
            text = title,
            modifier =
                Modifier.weight(1f, fill = false)
                    .semantics { heading() }
                    .testTag(NavigationTestTags.TOP_BAR_TITLE),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (menu != null) {
          Spacer(Modifier.width(4.dp))
          Icon(
              if (menu.expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
              // The layer under the title says what the pill does; the chevron only shows it.
              contentDescription = null,
              tint = if (menu.expanded) colors.primary else colors.onSurfaceVariant,
          )
        }
      }
    }
  }
}

/** The room the [ShifterTopBar] takes, for a screen that draws the bar over its own layers. */
@Composable
fun ShifterTopBarSpace(modifier: Modifier = Modifier) {
  Spacer(modifier.fillMaxWidth().barPadding(statusBarInsets).height(BubbleHeight))
}

/**
 * The back button of the [ShifterTopBar] alone, in its bubble, calling [onBack], for a screen that
 * keeps its own title, such as the code step of joining an event. Shows the icon of the [back]
 * target instead of the chevron when given. Either sits right on the bubble, which already draws
 * the surface, as in the Figma, so the two look alike in both themes.
 */
@Composable
fun BackBubble(onBack: () -> Unit, modifier: Modifier = Modifier, back: BackTarget? = null) {
  Bubble(modifier = modifier.size(BubbleHeight)) {
    Box(contentAlignment = Alignment.Center) {
      if (back == null) BackButton(onClick = onBack, modifier = Modifier, colors = onBubbleColors())
      else
          IconButton(
              onClick = onBack,
              modifier = Modifier.testTag(NavigationTestTags.GO_BACK_BUTTON),
          ) {
            Icon(back.icon, contentDescription = back.label)
          }
    }
  }
}

/** The colors of a back button on a bubble: no circle of its own, the bubble's content color. */
@Composable
private fun onBubbleColors(): IconButtonColors =
    IconButtonDefaults.iconButtonColors(
        containerColor = Color.Transparent,
        contentColor = LocalContentColor.current,
    )

/**
 * The status bar the bar sits below, at its height even while it is hidden (#1129): while another
 * app's window is on top, such as the share sheet, the system can report it as hidden to Shifter's
 * window, and the bar, with the page under it, would move up until that window closes. No screen of
 * the app hides the status bar itself.
 */
private val statusBarInsets: WindowInsets
  @OptIn(ExperimentalLayoutApi::class) @Composable get() = WindowInsets.statusBarsIgnoringVisibility

/** The space around the bubbles of the bar, below the [statusBar]. */
private fun Modifier.barPadding(statusBar: WindowInsets): Modifier =
    windowInsetsPadding(statusBar).padding(horizontal = BarSide, vertical = BarVertical)

/**
 * A floating bubble of the bars: the surface, border and shadow of the navigation bar, edged in
 * [border] instead of the outline when given.
 */
@Composable
private fun Bubble(modifier: Modifier, border: Color? = null, content: @Composable () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Surface(
      modifier = modifier,
      shape = CircleShape,
      color = colors.surfaceContainer,
      contentColor = colors.onSurface,
      border =
          border?.let { BorderStroke(OpenBubbleBorder, it) }
              ?: BorderStroke(BubbleBorder, colors.outline),
      shadowElevation = BubbleElevation,
      content = content,
  )
}
