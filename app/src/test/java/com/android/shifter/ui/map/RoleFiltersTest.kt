// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import com.swent.shifter.ui.theme.shifterColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The chips over the map that hide or show each role's people (#885). */
@RunWith(AndroidJUnit4::class)
class RoleFiltersTest {

  @get:Rule val compose = createComposeRule()

  private val toggled = mutableListOf<PersonRole>()

  /** The muted text colour of the theme, read once the content is set. */
  private var muted = Color.Unspecified

  private fun show(vararg filters: RoleFilter) {
    compose.setContent {
      ShifterTheme {
        muted = MaterialTheme.shifterColors.mutedText
        RoleFilters(filters.toList(), onToggle = { toggled += it })
      }
    }
  }

  private fun chip(role: PersonRole) = compose.onNodeWithTag(MapScreenTestTags.roleFilter(role))

  private fun count(role: PersonRole) =
      compose.onNodeWithTag(MapScreenTestTags.roleFilterCount(role), useUnmergedTree = true)

  /** The colour [text] is drawn in, inside the chip of [role]. */
  private fun colorOf(role: PersonRole, text: String): Color {
    val layouts = mutableListOf<TextLayoutResult>()
    compose
        .onNode(
            hasText(text) and hasAnyAncestor(hasTestTag(MapScreenTestTags.roleFilter(role))),
            useUnmergedTree = true,
        )
        .fetchSemanticsNode()
        .config
        .getOrNull(SemanticsActions.GetTextLayoutResult)
        ?.action
        ?.invoke(layouts)
    return layouts.single().layoutInput.style.color
  }

  @Test
  fun chips_showEachRoleWithItsCount() {
    show(
        RoleFilter(PersonRole.VOLUNTEER, 3, shown = true),
        RoleFilter(PersonRole.MANAGER, 1, shown = true),
        RoleFilter(PersonRole.ORGANIZER, 1, shown = true),
    )

    chip(PersonRole.VOLUNTEER).assert(hasText("Volunteers") and hasText("3")).assertIsOn()
    chip(PersonRole.MANAGER).assert(hasText("Managers") and hasText("1")).assertIsOn()
    chip(PersonRole.ORGANIZER).assert(hasText("Organizers") and hasText("1")).assertIsOn()
    count(PersonRole.VOLUNTEER).assertTextEquals("3")
  }

  @Test
  fun chip_whenTapped_reportsItsRole() {
    show(
        RoleFilter(PersonRole.VOLUNTEER, 3, shown = true),
        RoleFilter(PersonRole.MANAGER, 1, shown = false),
    )

    chip(PersonRole.MANAGER).performClick()
    chip(PersonRole.VOLUNTEER).performClick()

    assertEquals(listOf(PersonRole.MANAGER, PersonRole.VOLUNTEER), toggled)
  }

  @Test
  fun chip_ofAHiddenRole_isOffAndMuted() {
    show(
        RoleFilter(PersonRole.VOLUNTEER, 3, shown = true),
        RoleFilter(PersonRole.MANAGER, 1, shown = false),
    )

    chip(PersonRole.MANAGER).assertIsOff()
    // Still there with its count, so the managers can be shown again.
    assertEquals(muted, colorOf(PersonRole.MANAGER, "Managers"))
    assertEquals(muted, colorOf(PersonRole.MANAGER, "1"))
    count(PersonRole.MANAGER).assertTextEquals("1")
    assertNotEquals(muted, colorOf(PersonRole.VOLUNTEER, "Volunteers"))
  }

  @Test
  fun chip_isAtLeast48dpHighToTap() {
    show(RoleFilter(PersonRole.VOLUNTEER, 3, shown = true))

    chip(PersonRole.VOLUNTEER).assertTouchHeightIsEqualTo(48.dp)
  }
}
