// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PersonSheetTest {
  @get:Rule val compose = createComposeRule()

  private var dismissals = 0
  private val contacted = mutableListOf<ChatChannelId>()

  private fun show(person: MapPerson = MAYA, distanceMeters: Double? = 120.0) {
    compose.setContent {
      ShifterTheme {
        PersonSheet(
            SelectedPerson(person, distanceMeters),
            onDismiss = { dismissals++ },
            onContact = { contacted += it },
        )
      }
    }
  }

  @Test
  fun volunteer_showsTheirNameTeamRoleDistanceAndAge() {
    show()

    compose.onNodeWithTag(PersonSheetTestTags.SHEET).assertIsDisplayed()
    compose.onNodeWithTag(PersonSheetTestTags.NAME).assertTextEquals("Maya Rossi")
    compose.onNodeWithText("Water team").assertIsDisplayed()
    compose.onNodeWithTag(PersonSheetTestTags.ROLE).assertTextEquals("Volunteer")
    compose.onNodeWithTag(PersonSheetTestTags.DISTANCE).assertTextEquals("120 m away")
    compose.onNodeWithTag(PersonSheetTestTags.AGE).assertTextEquals("2 min ago")
    // Their dot, with their initials.
    compose.onNodeWithText("MR").assertIsDisplayed()
  }

  @Test
  fun roleBadge_sitsAtTheTopRightOfTheCard() {
    show()

    val badge = compose.onNodeWithTag(PersonSheetTestTags.ROLE).getUnclippedBoundsInRoot()
    val name = compose.onNodeWithTag(PersonSheetTestTags.NAME).getUnclippedBoundsInRoot()
    val sheet = compose.onNodeWithTag(PersonSheetTestTags.SHEET).getUnclippedBoundsInRoot()
    assertTrue("right of the name", badge.left >= name.right)
    assertTrue("at the card's end", sheet.right - badge.right < name.left - sheet.left)
  }

  @Test
  fun teamName_isUnderTheName() {
    show()

    val name = compose.onNodeWithTag(PersonSheetTestTags.NAME).getUnclippedBoundsInRoot()
    val team = compose.onNodeWithText("Water team").getUnclippedBoundsInRoot()
    assertTrue(team.top >= name.bottom)
  }

  @Test
  fun severalTeams_areAllListedUnderTheName() {
    show(MAYA.copy(teams = listOf("Bar team", "Water team")))

    compose.onNodeWithText("Bar team, Water team").assertIsDisplayed()
  }

  @Test
  fun manager_hasTheirRoleOnTheBadge() {
    show(MAYA.copy(role = PersonRole.MANAGER))
    compose.onNodeWithTag(PersonSheetTestTags.ROLE).assertTextEquals("Manager")
  }

  @Test
  fun organizer_hasTheirRoleOnTheBadge() {
    show(MAYA.copy(role = PersonRole.ORGANIZER))
    compose.onNodeWithTag(PersonSheetTestTags.ROLE).assertTextEquals("Organizer")
  }

  @Test
  fun unknownName_showsTheGenericOne() {
    show(MAYA.copy(name = null))

    compose.onNodeWithTag(PersonSheetTestTags.NAME).assertTextEquals("Volunteer")
  }

  @Test
  fun unknownTeam_leavesItsLineOut() {
    show(MAYA.copy(teams = emptyList()))

    compose.onNodeWithText("Water team").assertDoesNotExist()
    compose.onNodeWithTag(PersonSheetTestTags.NAME).assertIsDisplayed()
  }

  @Test
  fun unknownPositionOfTheUser_showsNoDistance() {
    show(distanceMeters = null)

    compose.onNodeWithTag(PersonSheetTestTags.DISTANCE).assertDoesNotExist()
    compose.onNodeWithTag(PersonSheetTestTags.AGE).assertTextEquals("2 min ago")
  }

  @Test
  fun stalePosition_saysWhenTheyWereLastSeen() {
    show(MAYA.copy(minutesAgo = 25, isStale = true), distanceMeters = null)

    compose.onNodeWithTag(PersonSheetTestTags.AGE).assertTextEquals("Last seen 25 min ago")
  }

  @Test
  fun positionJustMeasured_saysJustNow() {
    show(MAYA.copy(minutesAgo = 0))

    compose.onNodeWithTag(PersonSheetTestTags.AGE).assertTextEquals("Just now")
  }

  @Test
  fun oldPosition_countsWholeHours() {
    show(MAYA.copy(minutesAgo = 61, isStale = true))

    compose.onNodeWithTag(PersonSheetTestTags.AGE).assertTextEquals("Last seen 1 h ago")
  }

  @Test
  fun contact_opensTheirChannel() {
    show(MAYA.copy(channel = ChatChannelId.Admin("festival")))

    compose.onNodeWithTag(PersonSheetTestTags.CONTACT).assertTextEquals("Contact").performClick()

    compose.runOnIdle { assertEquals(listOf(ChatChannelId.Admin("festival")), contacted) }
    assertEquals(0, dismissals)
  }

  @Test
  fun contact_namesThePersonForAScreenReader() {
    show()

    compose
        .onNodeWithTag(PersonSheetTestTags.CONTACT)
        .assertContentDescriptionEquals("Contact Maya Rossi")
  }

  @Test
  fun contact_ofAPersonWithNoName_namesTheGenericOne() {
    show(MAYA.copy(name = null))

    compose
        .onNodeWithTag(PersonSheetTestTags.CONTACT)
        .assertContentDescriptionEquals("Contact Volunteer")
  }

  @Test
  fun swipeDown_closesTheCard() {
    show()

    compose.onNodeWithTag(PersonSheetTestTags.SHEET).performTouchInput { swipeDown() }

    compose.runOnIdle { assertEquals(1, dismissals) }
  }

  @Test
  fun dismissAction_onTheHandle_closesTheCardForAScreenReader() {
    show()

    compose
        .onNodeWithTag(PersonSheetTestTags.HANDLE)
        .performSemanticsAction(SemanticsActions.Dismiss)

    compose.runOnIdle { assertEquals(1, dismissals) }
  }

  @Test
  fun distance_isGivenInMetersThenTensThenKilometers() {
    var meters by mutableStateOf(0.0)
    compose.setContent {
      ShifterTheme {
        PersonSheet(
            SelectedPerson(MAYA, meters),
            onDismiss = { dismissals++ },
            onContact = { contacted += it },
        )
      }
    }

    listOf(
            7.4 to "7 m away",
            123.0 to "120 m away",
            994.0 to "990 m away",
            996.0 to "1.0 km away",
            1_840.0 to "1.8 km away",
        )
        .forEach { (distance, shown) ->
          meters = distance
          compose.onNodeWithTag(PersonSheetTestTags.DISTANCE).assertTextEquals(shown)
        }
  }

  private companion object {
    val MAYA =
        MapPerson(
            "maya",
            PersonRole.VOLUNTEER,
            "Maya Rossi",
            GeoPosition(46.52, 6.57),
            minutesAgo = 2,
            isStale = false,
            teams = listOf("Water team"),
            channel = ChatChannelId.Team("festival", "water"),
        )
  }
}
