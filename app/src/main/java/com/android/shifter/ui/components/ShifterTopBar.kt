// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.swent.shifter.R
import com.swent.shifter.ui.location.LocationSharingIndicator
import com.swent.shifter.ui.navigation.NavigationTestTags

// The surface of the ShifterNavigationBar, so the two bars read as one set.
private val BubbleBorder = 0.5.dp
private val BubbleElevation = 6.dp
private val BubbleHeight = 48.dp

// The bubbles sit 16 dp from the sides and 12 dp below the status bar, as in the Figma.
private val BarSide = 16.dp
private val BarVertical = 12.dp

// Room left on each side of the title for a bubble of 48 dp and its gap.
private val SideRoom = BubbleHeight + 8.dp

/**
 * The header of every screen with a way back, as floating bubbles like the navigation bar: a round
 * one around the back button calling [onBack] on the left, a pill holding the [title], centered on
 * the screen and ellipsized when too long, and the [LocationSharingIndicator] on the right. With a
 * [backIcon], the back bubble shows that icon instead of the chevron, such as the list an event's
 * tabs go back to, and [backLabel] says where it leads. The bar has no background: a screen keeps
 * its content below it, or draws it over its own layers and keeps their room with a
 * [ShifterTopBarSpace].
 */
@Composable
fun ShifterTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backIcon: ImageVector? = null,
    backLabel: String = stringResource(R.string.content_description_back),
) {
  Box(modifier = modifier.fillMaxWidth().barPadding().height(BubbleHeight)) {
    BackBubble(
        onBack = onBack,
        icon = backIcon,
        label = backLabel,
        modifier = Modifier.align(Alignment.CenterStart),
    )
    Bubble(
        modifier =
            Modifier.align(Alignment.Center).padding(horizontal = SideRoom).height(BubbleHeight)
    ) {
      Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 24.dp)) {
        Text(
            text = title,
            modifier = Modifier.semantics { heading() }.testTag(NavigationTestTags.TOP_BAR_TITLE),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
      }
    }
    Box(modifier = Modifier.align(Alignment.CenterEnd).size(BubbleHeight)) {
      LocationSharingIndicator()
    }
  }
}

/** The room the [ShifterTopBar] takes, for a screen that draws the bar over its own layers. */
@Composable
fun ShifterTopBarSpace(modifier: Modifier = Modifier) {
  Spacer(modifier.fillMaxWidth().barPadding().height(BubbleHeight))
}

/**
 * The back button of the [ShifterTopBar] alone, in its bubble, calling [onBack], for a screen that
 * keeps its own title, such as the code step of joining an event. Shows [icon] instead of the
 * chevron when given, read out as [label]. Either sits right on the bubble, which already draws the
 * surface, as in the Figma, so the two look alike in both themes.
 */
@Composable
fun BackBubble(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    label: String = stringResource(R.string.content_description_back),
) {
  Bubble(modifier = modifier.size(BubbleHeight)) {
    Box(contentAlignment = Alignment.Center) {
      if (icon == null)
          BackButton(
              onClick = onBack,
              containerColor = Color.Transparent,
              contentColor = LocalContentColor.current,
          )
      else
          IconButton(
              onClick = onBack,
              modifier = Modifier.testTag(NavigationTestTags.GO_BACK_BUTTON),
          ) {
            Icon(icon, contentDescription = label)
          }
    }
  }
}

/** The space around the bubbles of the bar, below the status bar. */
private fun Modifier.barPadding(): Modifier =
    statusBarsPadding().padding(horizontal = BarSide, vertical = BarVertical)

/** A floating bubble of the bars: the surface, border and shadow of the navigation bar. */
@Composable
private fun Bubble(modifier: Modifier, content: @Composable () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Surface(
      modifier = modifier,
      shape = CircleShape,
      color = colors.surfaceContainer,
      contentColor = colors.onSurface,
      border = BorderStroke(BubbleBorder, colors.outline),
      shadowElevation = BubbleElevation,
      content = content,
  )
}
