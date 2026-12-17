// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.ui.theme.ShifterTheme
import com.swent.shifter.ui.theme.shifterColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** The dot a person is drawn as on the map, and the initials it shows. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PersonDotTest {

  @get:Rule val compose = createComposeRule()

  /** The colours of the theme, read once the content is set. */
  private lateinit var theme: Map<String, Color>

  /** A box around a label, so the space above its bubble can be read too. */
  private val labelTag = "PersonLabel"

  /**
   * Shows the dots of [people] in the app's theme, dark if [appDark], and reads the dark theme's
   * colours, which the dots keep in both.
   */
  private fun setDots(vararg people: MapPerson, appDark: Boolean = false) {
    compose.setContent {
      ShifterTheme(darkTheme = true) {
        val colors = MaterialTheme.colorScheme
        val shifterColors = MaterialTheme.shifterColors
        theme =
            mapOf(
                "success" to shifterColors.success,
                "successContainer" to shifterColors.successContainer,
                "warning" to shifterColors.warning,
                "warningContainer" to shifterColors.warningContainer,
                "mutedText" to shifterColors.mutedText,
                "onSurface" to colors.onSurface,
                "inverseOnSurface" to colors.inverseOnSurface,
                "surfaceVariant" to colors.surfaceVariant,
            )
      }
      ShifterTheme(darkTheme = appDark) { Row { people.forEach { PersonDot(it) } } }
    }
  }

  /** The fill and the ring of [userId]'s dot, read left of the initials on its middle row. */
  private fun dotColors(userId: String): Pair<Color, Color> {
    val pixels =
        compose.onNodeWithTag(MapScreenTestTags.person(userId)).captureToImage().toPixelMap()
    val middle = pixels.height / 2
    // The ring is the outer twelfth of the dot: the fill is read just inside it, clear of the text.
    return pixels[pixels.width / 8, middle] to pixels[pixels.width / 30, middle]
  }

  @Test
  fun initials_ofSeveralWords_takeTheFirstAndTheLast() {
    assertEquals("MR", initials("Maya Rossi"))
    assertEquals("JS", initials("Jean Paul Sartre"))
    assertEquals("ÉZ", initials("  émile   zola "))
  }

  @Test
  fun initials_ofOneWord_takeItsFirstLetter() {
    assertEquals("A", initials("alice"))
  }

  @Test
  fun initials_ofABlankName_areEmpty() {
    assertEquals("", initials(""))
    assertEquals("", initials("   "))
  }

  @Test
  fun initials_startingOutsideTheBasicPlane_keepTheWholeLetter() {
    assertEquals("𝓐B", initials("𝓐lice Bob"))
  }

  @Test
  fun personDot_ofEachPerson_showsTheirInitials() {
    setDots(
        person("maya", "Maya Rossi", PersonRole.VOLUNTEER),
        person("ana", "Ana Xavier", PersonRole.MANAGER),
    )

    compose
        .onNode(hasText("MR") and hasAnyAncestor(hasTestTag(MapScreenTestTags.person("maya"))))
        .assertIsDisplayed()
    compose
        .onNode(hasText("AX") and hasAnyAncestor(hasTestTag(MapScreenTestTags.person("ana"))))
        .assertIsDisplayed()
    compose.onNodeWithTag(MapScreenTestTags.STALE_PERSON).assertDoesNotExist()
  }

  @Test
  fun personDot_ofEachRole_isFilledWithItsColour() {
    setDots(
        person("maya", "Maya Rossi", PersonRole.VOLUNTEER),
        person("ana", "Ana Xavier", PersonRole.MANAGER),
        person("lea", "Léa Bernard", PersonRole.ORGANIZER),
    )

    assertEquals(theme.getValue("success") to theme.getValue("onSurface"), dotColors("maya"))
    assertEquals(theme.getValue("warning") to theme.getValue("onSurface"), dotColors("ana"))
    assertEquals(
        theme.getValue("onSurface") to theme.getValue("inverseOnSurface"),
        dotColors("lea"),
    )
  }

  /** The other tests show the dots in the light theme: the dark one draws them the same. */
  @Test
  fun personDot_inTheDarkTheme_keepsTheSameColours() {
    setDots(person("maya", "Maya Rossi", PersonRole.VOLUNTEER), appDark = true)

    assertEquals(theme.getValue("success") to theme.getValue("onSurface"), dotColors("maya"))
  }

  @Test
  fun personDot_whenStale_isMutedButKeepsItsRole() {
    setDots(
        person("jonas", "Jonas Dubois", PersonRole.VOLUNTEER, isStale = true),
        person("tom", "Tom Martin", PersonRole.MANAGER, isStale = true),
        person("lea", "Léa Bernard", PersonRole.ORGANIZER, isStale = true),
    )

    compose
        .onNode(hasText("JD") and hasAnyAncestor(hasTestTag(MapScreenTestTags.STALE_PERSON)))
        .assertIsDisplayed()
    compose
        .onNode(hasText("TM") and hasAnyAncestor(hasTestTag(MapScreenTestTags.STALE_PERSON)))
        .assertIsDisplayed()
    assertEquals(
        theme.getValue("successContainer") to theme.getValue("mutedText"),
        dotColors("jonas"),
    )
    assertEquals(
        theme.getValue("warningContainer") to theme.getValue("mutedText"),
        dotColors("tom"),
    )
    assertEquals(
        theme.getValue("surfaceVariant") to theme.getValue("mutedText"),
        dotColors("lea"),
    )
  }

  @Test
  fun personDot_withoutAName_showsTheInitialOfTheGenericName() {
    setDots(person("someone", null, PersonRole.VOLUNTEER))

    compose
        .onNode(hasText("V") and hasAnyAncestor(hasTestTag(MapScreenTestTags.person("someone"))))
        .assertIsDisplayed()
  }

  @Test
  fun personDot_whenSelected_isCircledInTheVolunteerGreen() {
    compose.setContent {
      ShifterTheme(darkTheme = true) {
        theme = mapOf("success" to MaterialTheme.shifterColors.success)
      }
      Row {
        PersonDot(person("maya", "Maya Rossi", PersonRole.MANAGER), selected = true)
        PersonDot(person("ana", "Ana Xavier", PersonRole.MANAGER))
      }
    }

    // The ring is 4 dp off the 30 dp dot, so a selected one is 38 dp across.
    compose.onNodeWithTag(MapScreenTestTags.person("maya")).assertWidthIsEqualTo(38.dp)
    compose.onNodeWithTag(MapScreenTestTags.person("ana")).assertWidthIsEqualTo(30.dp)
    val pixels =
        compose.onNodeWithTag(MapScreenTestTags.person("maya")).captureToImage().toPixelMap()
    assertEquals(theme.getValue("success"), pixels[1, pixels.height / 2])
  }

  @Test
  fun personLabel_showsTheNameAndHowOldThePositionIs() {
    compose.setContent { PersonLabel(person("maya", "Maya Rossi", PersonRole.VOLUNTEER, 2)) }

    compose.onNodeWithTag(MapScreenTestTags.PERSON_NAME).assertIsDisplayed()
    compose.onNodeWithText("Maya Rossi").assertIsDisplayed()
    compose.onNodeWithText("· 2 min ago").assertIsDisplayed()
  }

  @Test
  fun personLabel_ofAJustMeasuredPositionWithoutAName_saysNowAndTheGenericName() {
    compose.setContent { PersonLabel(person("someone", null, PersonRole.VOLUNTEER, 0)) }

    compose.onNodeWithText("Volunteer").assertIsDisplayed()
    // Never "now ago".
    compose.onNodeWithText("· now").assertIsDisplayed()
  }

  @Test
  fun personLabel_pointsUpFromTheBubbleToTheDot() {
    compose.setContent {
      ShifterTheme(darkTheme = true) {
        theme = mapOf("surfaceContainer" to MaterialTheme.colorScheme.surfaceContainer)
      }
      Box(Modifier.testTag(labelTag)) {
        PersonLabel(person("maya", "Maya Rossi", PersonRole.VOLUNTEER, 2))
      }
    }

    val pixels = compose.onNodeWithTag(labelTag).captureToImage().toPixelMap()
    // The tag is on the bubble's content, inside its 6 dp padding.
    val bubbleTop =
        compose.onNodeWithTag(MapScreenTestTags.PERSON_NAME).getUnclippedBoundsInRoot().top - 6.dp
    val middle = pixels.width / 2
    with(compose.density) {
      // The 7 dp pointer stands on the bubble, in its fill: wide at its base, narrow at its tip.
      val nearTheBase = (bubbleTop - 2.dp).roundToPx()
      assertEquals(theme.getValue("surfaceContainer"), pixels[middle, nearTheBase])
      assertNotEquals(
          theme.getValue("surfaceContainer"),
          pixels[middle + 6.dp.roundToPx(), (bubbleTop - 5.dp).roundToPx()],
      )
    }
  }

  @Test
  fun personLabel_ofAnHourOldPosition_countsInHours() {
    compose.setContent { PersonLabel(person("maya", "Maya Rossi", PersonRole.VOLUNTEER, 75)) }

    compose.onNodeWithText("· 1 h ago").assertIsDisplayed()
  }

  @Test
  fun showsAllNames_onlyFromTheStreetZoom() {
    assertFalse(showsAllNames(15f))
    assertFalse(showsAllNames(16.9f))
    assertTrue(showsAllNames(17f))
    assertTrue(showsAllNames(19f))
  }

  @Test
  fun personDescription_readsTheNameAndHowOldThePositionIs() {
    val descriptions = mutableListOf<String>()
    compose.setContent {
      descriptions += personDescription(person("alice", "Alice", PersonRole.VOLUNTEER, 3))
      descriptions += personDescription(person("someone", " ", PersonRole.VOLUNTEER, 0))
    }

    compose.runOnIdle { assertEquals(listOf("Alice, 3 min", "Volunteer, now"), descriptions) }
  }

  private fun person(
      userId: String,
      name: String?,
      role: PersonRole,
      minutesAgo: Long = 1,
      isStale: Boolean = false,
  ) =
      MapPerson(
          userId,
          role,
          name,
          GeoPosition(46.52, 6.57),
          minutesAgo,
          isStale,
          channel = ChatChannelId.Admin("festival"),
      )
}
