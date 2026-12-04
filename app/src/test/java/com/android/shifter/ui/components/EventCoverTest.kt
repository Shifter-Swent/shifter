// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.event.EventType
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EventCoverTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun cover_withATitle_showsTheTitle() {
    composeTestRule.setContent {
      ShifterTheme {
        EventCover(
            EventType.MUSIC,
            title = "Summer Jazz Night",
            pillModifier = Modifier.testTag(PILL),
        )
      }
    }

    composeTestRule.onNodeWithTag(PILL).assertTextEquals("Music")
    composeTestRule.onNodeWithText("Summer Jazz Night").assertIsDisplayed()
  }

  @Test
  fun cover_withoutATitle_showsOnlyThePill() {
    composeTestRule.setContent {
      ShifterTheme { EventCover(EventType.MUSIC, pillModifier = Modifier.testTag(PILL)) }
    }

    composeTestRule.onNodeWithTag(PILL).assertTextEquals("Music")
    composeTestRule.onNodeWithText("Summer Jazz Night").assertDoesNotExist()
  }

  @Test
  fun colors_differForEveryTypeInBothThemes() {
    val dark = mutableListOf<EventTypeColors>()
    val light = mutableListOf<EventTypeColors>()
    composeTestRule.setContent {
      ShifterTheme(darkTheme = true) { EventType.entries.forEach { dark += it.colors } }
      ShifterTheme(darkTheme = false) { EventType.entries.forEach { light += it.colors } }
    }
    composeTestRule.waitForIdle()

    val types = EventType.entries.size
    listOf(dark, light).forEach { colors ->
      assertEquals(types, colors.map { it.container }.distinct().size)
      assertEquals(types, colors.map { it.accent }.distinct().size)
    }
  }

  private companion object {
    const val PILL = "pill"
  }
}
