// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The place section of the two forms: its summary, its two buttons and when they are offered. */
@RunWith(AndroidJUnit4::class)
class PlaceOnMapTest {

  @get:Rule val compose = createComposeRule()

  private var picks = 0
  private var removals = 0

  private fun show(
      hasPlace: Boolean,
      address: String = "",
      canPick: Boolean = true,
      canRemove: Boolean = hasPlace,
      enabled: Boolean = true,
  ) {
    compose.setContent {
      ShifterTheme {
        PlaceOnMap(
            hasPlace = hasPlace,
            address = address,
            onPick = { picks++ },
            onRemove = { removals++ },
            tags = TAGS,
            canPick = canPick,
            canRemove = canRemove,
            enabled = enabled,
        )
      }
    }
  }

  @Test
  fun withoutAPlace_offersToChooseItAndNothingElse() {
    show(hasPlace = false, address = "Hall B")

    compose.onNodeWithTag(TAGS.pick).assertTextEquals("Choose on the map").performClick()
    compose.onNodeWithTag(TAGS.summary).assertDoesNotExist()
    compose.onNodeWithTag(TAGS.remove).assertDoesNotExist()
    assertEquals(1, picks)
  }

  @Test
  fun withAPlace_showsItsAddressNeverItsNumbers() {
    show(hasPlace = true, address = "  Place de la Riponne, Lausanne ")

    compose.onNodeWithTag(TAGS.summary).assertTextEquals("Place de la Riponne, Lausanne")
    compose.onNodeWithTag(TAGS.pick).assertTextEquals("Change on the map")
  }

  @Test
  fun withAPlaceButNoAddressYet_saysAPlaceIsChosen() {
    show(hasPlace = true, address = " ")

    compose.onNodeWithTag(TAGS.summary).assertTextEquals("Place chosen")
  }

  @Test
  fun remove_isOfferedWithAPlaceAndCallsBack() {
    show(hasPlace = true)

    compose.onNodeWithText("Remove the place").performClick()

    assertEquals(1, removals)
  }

  @Test
  fun remove_canBeOfferedForAnAddressAlone() {
    show(hasPlace = false, address = "Hall B", canRemove = true)

    compose.onNodeWithTag(TAGS.remove).assertIsEnabled()
  }

  @Test
  fun pick_whileTheMapCannotOpen_isDisabled() {
    show(hasPlace = false, canPick = false)

    compose.onNodeWithTag(TAGS.pick).assertIsNotEnabled()
  }

  @Test
  fun disabled_disablesBothButtons() {
    show(hasPlace = true, enabled = false)

    compose.onNodeWithTag(TAGS.pick).assertIsNotEnabled()
    compose.onNodeWithTag(TAGS.remove).assertIsNotEnabled()
  }

  private companion object {
    val TAGS = PlaceOnMapTestTags(summary = "summary", pick = "pick", remove = "remove")
  }
}
