// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MissionCardTest {

  @get:Rule val compose = createComposeRule()

  private fun show(
      team: String? = "Logistics",
      accent: Color? = null,
      onClick: () -> Unit = {},
      onHeaderClick: () -> Unit = {},
  ) {
    compose.setContent {
      ShifterTheme {
        MissionCard(
            title = "Set up equipment",
            slot = "09:00–11:00",
            team = team,
            modifier = Modifier.width(300.dp).clickable(onClick = onClick).testTag(CARD),
            accent = accent,
            headerModifier = Modifier.clickable(onClick = onHeaderClick).testTag(HEADER),
            subtitle = { Text("Waiting to sync") },
            trailing = { Text("2/3") },
        ) {
          Text("Body of the role")
        }
      }
    }
  }

  /** The colour at the middle of the card's left edge, on its border, past the rounded corners. */
  private fun leftBorderColor(): Color {
    val pixels = compose.onNodeWithTag(CARD).captureToImage().toPixelMap()
    return pixels[0, pixels.height / 2]
  }

  @Test
  fun missionCard_showsTheTitleThenTheSlotAndTheTeam() {
    show()

    compose.onNodeWithText("Set up equipment").assertIsDisplayed()
    compose.onNodeWithText("09:00–11:00 · Logistics").assertIsDisplayed()
  }

  @Test
  fun missionCard_withoutATeam_showsTheSlotAlone() {
    show(team = null)

    compose.onNodeWithText("09:00–11:00").assertIsDisplayed()
  }

  @Test
  fun missionCard_showsTheSubtitleTrailingAndBodyOfTheRole() {
    show()

    compose.onNodeWithText("Waiting to sync").assertIsDisplayed()
    compose.onNodeWithText("2/3").assertIsDisplayed()
    compose.onNodeWithText("Body of the role").assertIsDisplayed()
  }

  /** Where the text itself is, not the clickable header that merges it. */
  private fun boundsOf(text: String) =
      compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

  @Test
  fun missionCard_putsTheTrailingContentRightOfTheTitleAndTheBodyUnderIt() {
    show()

    val title = boundsOf("Set up equipment")
    val trailing = boundsOf("2/3")
    val body = boundsOf("Body of the role")
    assertTrue("the trailing content must be right of the title", trailing.left >= title.right)
    assertTrue("the body must be under the header", body.top >= title.bottom)
  }

  @Test
  fun tap_onTheCardOrItsHeader_callsTheirOwnModifier() {
    var cardClicks = 0
    var headerClicks = 0
    show(onClick = { cardClicks++ }, onHeaderClick = { headerClicks++ })

    // Under the body, in the card's padding: not in its header.
    compose.onNodeWithTag(CARD).performTouchInput { click(Offset(centerX, height - 4f)) }
    compose.onNodeWithTag(HEADER).performClick()

    // The header's own click takes the tap meant for it, so the card's is not called again.
    assertEquals(1, cardClicks)
    assertEquals(1, headerClicks)
  }

  @Test
  fun missionCard_withoutAnAccent_hasTheOutlineBorder() {
    var outline = Color.Unspecified
    compose.setContent {
      ShifterTheme {
        outline = MaterialTheme.colorScheme.outline
        MissionCard(
            title = "Set up equipment",
            slot = "09:00–11:00",
            team = null,
            modifier = Modifier.width(300.dp).testTag(CARD),
        )
      }
    }

    assertEquals(outline, leftBorderColor())
  }

  @Test
  fun missionCard_withAnAccent_hasItsBorderInIt() {
    show(accent = ACCENT)

    assertEquals(ACCENT, leftBorderColor())
  }

  private companion object {
    const val CARD = "card"
    const val HEADER = "header"
    // A colour of no theme, so the border cannot be taken for the outline by chance.
    val ACCENT = Color(0xFFFF0000)
  }
}
