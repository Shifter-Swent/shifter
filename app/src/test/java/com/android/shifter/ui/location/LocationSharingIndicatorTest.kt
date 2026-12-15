// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.location

import android.Manifest
import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.testing.TestLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.location.LiveLocationSharingState
import com.swent.shifter.model.location.LiveLocationSharingState.NO_LOCATION_ACCESS
import com.swent.shifter.model.location.LiveLocationSharingState.OFF
import com.swent.shifter.model.location.LiveLocationSharingState.REFUSED
import com.swent.shifter.model.location.LiveLocationSharingState.SHARED
import com.swent.shifter.model.location.LiveLocationSharingState.WAITING
import com.swent.shifter.model.location.LiveLocationTarget
import com.swent.shifter.ui.components.ShifterTopBar
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** The location sharing icon of the top bars and the sheet it opens (#405). */
@RunWith(AndroidJUnit4::class)
class LocationSharingIndicatorTest {

  @get:Rule val compose = createComposeRule()

  private val app = ApplicationProvider.getApplicationContext<Application>()

  private var opened = 0
  private var settingsOpened = 0
  private var statusRefreshed = 0

  private fun show(states: Map<LiveLocationTarget, LiveLocationSharingState>?) {
    compose.setContent {
      ShifterTheme {
        CompositionLocalProvider(
            LocalLocationSharing provides states?.let { ui(it) },
        ) {
          ShifterTopBar(title = "City Marathon", onBack = {})
        }
      }
    }
  }

  private fun ui(states: Map<LiveLocationTarget, LiveLocationSharingState>) =
      LocationSharingUi(
          states = states,
          labels =
              mapOf(
                  HYDRATION to SharingTargetLabel("City Marathon", "Hydration", "Alex"),
                  STAFF to SharingTargetLabel("City Marathon", null, null),
              ),
          onOpen = { opened++ },
          onOpenSettings = { settingsOpened++ },
          onRefreshStatus = { statusRefreshed++ },
      )

  @Test
  fun withoutTheSharingProvided_showsNoIcon() {
    show(null)

    compose.onNodeWithTag(LocationSharingTestTags.INDICATOR).assertDoesNotExist()
  }

  @Test
  fun withNoSessionRunning_showsNoIcon() {
    show(emptyMap())

    compose.onNodeWithTag(LocationSharingTestTags.INDICATOR).assertDoesNotExist()
  }

  @Test
  fun eachState_hasItsOwnDescription() {
    var states by mutableStateOf(mapOf(HYDRATION to SHARED))
    compose.setContent {
      ShifterTheme {
        CompositionLocalProvider(LocalLocationSharing provides ui(states)) {
          ShifterTopBar(title = "City Marathon", onBack = {})
        }
      }
    }
    mapOf(
            SHARED to "Location shared with your team",
            WAITING to "Waiting to share your position",
            REFUSED to "Position not accepted",
            NO_LOCATION_ACCESS to "Location access is off",
            OFF to "Location sharing is off",
        )
        .forEach { (state, description) ->
          states = mapOf(HYDRATION to state)
          compose.onNodeWithContentDescription(description).assertIsDisplayed()
        }
  }

  @Test
  fun theIcon_saysWhatTappingItDoes() {
    show(mapOf(HYDRATION to SHARED))

    // The description is the state; the action is announced apart, as for the avatar.
    val onClick =
        compose
            .onNodeWithTag(LocationSharingTestTags.INDICATOR)
            .fetchSemanticsNode()
            .config[SemanticsActions.OnClick]
    assertEquals("Show details", onClick.label)
  }

  @Test
  fun theMostUrgentStateWins() {
    // One team refused is not hidden behind another whose position is shared.
    show(mapOf(HYDRATION to SHARED, FINISH to REFUSED))

    compose.onNodeWithContentDescription("Position not accepted").assertIsDisplayed()
  }

  @Test
  fun tapping_opensTheSheetWithEveryTargetAndItsState() {
    show(mapOf(HYDRATION to SHARED, FINISH to WAITING))

    compose.onNodeWithTag(LocationSharingTestTags.INDICATOR).performClick()

    assertEquals(1, opened)
    compose.onNodeWithText("Waiting to share your position").assertIsDisplayed()
    compose.onNodeWithText("Shared with right now").assertIsDisplayed()
    compose.onNodeWithText("Hydration · Manager: Alex").assertIsDisplayed()
    compose.onNode(hasTestTag(LocationSharingTestTags.targetRow(HYDRATION))).assertExists()
    compose.onNodeWithText("Shared").assertIsDisplayed()
    // A target whose names could not be read is still listed, with its state.
    compose.onNodeWithText("Details not available").assertIsDisplayed()
    compose.onNodeWithText("Waiting").assertIsDisplayed()
    compose.onNodeWithText("You can turn sharing off in Settings.").assertIsDisplayed()
  }

  @Test
  fun theStaffChannel_isListedAsTheEventsManagers() {
    show(mapOf(STAFF to SHARED))

    compose.onNodeWithTag(LocationSharingTestTags.INDICATOR).performClick()

    compose.onNodeWithText("The event's managers").assertIsDisplayed()
    compose.onNode(hasTestTag(LocationSharingTestTags.targetRow(STAFF))).assertExists()
  }

  @Test
  fun withoutLocationAccess_listsTheTargetsAsNotShared() {
    show(mapOf(HYDRATION to NO_LOCATION_ACCESS))

    compose.onNodeWithTag(LocationSharingTestTags.INDICATOR).performClick()

    compose.onNodeWithText("Location access is off").assertIsDisplayed()
    compose.onNodeWithText("Not shared").assertIsDisplayed()
  }

  @Test
  fun whenSharingIsOff_saysSoWithoutListingTheTeams() {
    show(mapOf(HYDRATION to OFF))

    compose.onNodeWithTag(LocationSharingTestTags.INDICATOR).performClick()

    compose.onNodeWithText("Location sharing is off").assertIsDisplayed()
    compose.onNodeWithText("Shared with right now").assertDoesNotExist()
    compose.onNodeWithText("You can turn sharing on in Settings.").assertIsDisplayed()
  }

  @Test
  fun openSettings_closesTheSheetAndAsksForSettings() {
    show(mapOf(HYDRATION to SHARED))
    compose.onNodeWithTag(LocationSharingTestTags.INDICATOR).performClick()

    compose
        .onNodeWithTag(LocationSharingTestTags.OPEN_SETTINGS)
        .assertTextEquals("Open Settings")
        .performClick()

    assertEquals(1, settingsOpened)
    assertNull(shadowOf(app).nextStartedActivity)
    compose.onNodeWithTag(LocationSharingTestTags.SHEET).assertDoesNotExist()
  }

  @Test
  fun openSettings_withoutAnyLocationPermission_opensTheAppsPageInThePhonesSettings() {
    show(mapOf(HYDRATION to NO_LOCATION_ACCESS))

    assertTheButtonOpensTheAppsPage()
  }

  @Test
  fun openSettings_withOnlyTheApproximateLocation_opensTheAppsPageInThePhonesSettings() {
    shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
    show(mapOf(HYDRATION to NO_LOCATION_ACCESS))

    assertTheButtonOpensTheAppsPage()
  }

  @Test
  fun openSettings_whenSharingIsOffWithoutThePermission_asksForShiftersSettings() {
    // Sharing is turned on in Shifter's Settings, whatever the permission.
    show(mapOf(HYDRATION to OFF))
    compose.onNodeWithTag(LocationSharingTestTags.INDICATOR).performClick()

    compose
        .onNodeWithTag(LocationSharingTestTags.OPEN_SETTINGS)
        .assertTextEquals("Open Settings")
        .performClick()

    assertEquals(1, settingsOpened)
    assertNull(shadowOf(app).nextStartedActivity)
  }

  @Test
  fun openSettings_withTheLocationOffOnThePhone_opensThePhonesLocationSettings() {
    // The permission is granted: the app's page in the phone's settings would change nothing.
    grantPreciseLocation()
    show(mapOf(HYDRATION to NO_LOCATION_ACCESS))

    val started = tapTheButtonToThePhonesSettings("Turn on location")

    assertEquals(Settings.ACTION_LOCATION_SOURCE_SETTINGS, started.action)
  }

  @Test
  fun resume_afterThePreciseLocationIsAllowed_saysThePhonesLocationIsOff() {
    val owner = TestLifecycleOwner(Lifecycle.State.RESUMED)
    compose.setContent {
      ShifterTheme {
        CompositionLocalProvider(
            LocalLifecycleOwner provides owner,
            LocalLocationSharing provides ui(mapOf(HYDRATION to NO_LOCATION_ACCESS)),
        ) {
          ShifterTopBar(title = "City Marathon", onBack = {})
        }
      }
    }

    compose.runOnIdle { owner.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE) }
    grantPreciseLocation()
    compose.runOnIdle { owner.handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }

    compose.onNodeWithContentDescription("Your phone's location is off").assertIsDisplayed()
  }

  private fun grantPreciseLocation() =
      shadowOf(app)
          .grantPermissions(
              Manifest.permission.ACCESS_COARSE_LOCATION,
              Manifest.permission.ACCESS_FINE_LOCATION,
          )

  private fun assertTheButtonOpensTheAppsPage() {
    val started = tapTheButtonToThePhonesSettings("Open phone settings")

    assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.action)
    assertEquals("package:${app.packageName}", started.dataString)
  }

  /**
   * Opens the sheet and taps its button, which says [label] and leads out of Shifter: returns the
   * screen of the phone it opened.
   */
  private fun tapTheButtonToThePhonesSettings(label: String): Intent {
    compose.onNodeWithTag(LocationSharingTestTags.INDICATOR).performClick()
    // The hint is about Shifter's Settings, which this button does not open.
    compose.onNodeWithText("You can turn sharing off in Settings.").assertDoesNotExist()

    compose
        .onNodeWithTag(LocationSharingTestTags.OPEN_SETTINGS)
        .assertTextEquals(label)
        .performClick()

    assertEquals(0, settingsOpened)
    compose.onNodeWithTag(LocationSharingTestTags.SHEET).assertDoesNotExist()
    return shadowOf(app).nextStartedActivity
  }

  @Test
  fun whenTheLastSessionStops_theSheetClosesAndDoesNotReopen() {
    var states by mutableStateOf(mapOf(HYDRATION to SHARED))
    compose.setContent {
      ShifterTheme {
        CompositionLocalProvider(LocalLocationSharing provides ui(states)) {
          ShifterTopBar(title = "City Marathon", onBack = {})
        }
      }
    }
    compose.onNodeWithTag(LocationSharingTestTags.INDICATOR).performClick()
    compose.onNodeWithTag(LocationSharingTestTags.SHEET).assertExists()

    states = emptyMap()
    compose.waitForIdle()
    compose.onNodeWithTag(LocationSharingTestTags.SHEET).assertDoesNotExist()

    // The next event's session shows the icon again, but not the sheet nobody opened.
    states = mapOf(FINISH to SHARED)
    compose.onNodeWithTag(LocationSharingTestTags.INDICATOR).assertIsDisplayed()
    compose.onNodeWithTag(LocationSharingTestTags.SHEET).assertDoesNotExist()
  }

  @Test
  fun withOnlyTheApproximateLocation_saysThePreciseOneIsMissing() {
    shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
    show(mapOf(HYDRATION to NO_LOCATION_ACCESS))

    compose
        .onNodeWithContentDescription("Only your approximate location is allowed")
        .assertIsDisplayed()
    compose.onNodeWithTag(LocationSharingTestTags.INDICATOR).performClick()
    compose
        .onNodeWithTag(LocationSharingTestTags.SHEET_TITLE)
        .assertTextEquals("Only your approximate location is allowed")
    compose.onNodeWithText("“Use precise location”", substring = true).assertIsDisplayed()
    compose.onNodeWithText("Not shared").assertIsDisplayed()
  }

  @Test
  fun withoutAnyLocationPermission_saysLocationAccessIsOff() {
    show(mapOf(HYDRATION to NO_LOCATION_ACCESS))

    compose.onNodeWithContentDescription("Location access is off").assertIsDisplayed()
    compose.onNodeWithTag(LocationSharingTestTags.INDICATOR).performClick()
    compose
        .onNodeWithText("Allow location access for Shifter", substring = true)
        .assertIsDisplayed()
  }

  @Test
  fun withThePreciseLocation_andNoAccess_saysThePhonesLocationIsOff() {
    // The precise location is granted: without access, the location is off on the phone.
    grantPreciseLocation()
    show(mapOf(HYDRATION to NO_LOCATION_ACCESS))

    compose.onNodeWithContentDescription("Your phone's location is off").assertIsDisplayed()
    compose.onNodeWithTag(LocationSharingTestTags.INDICATOR).performClick()
    compose
        .onNodeWithTag(LocationSharingTestTags.SHEET_TITLE)
        .assertTextEquals("Your phone's location is off")
    compose
        .onNodeWithText("while your phone's location is off. Turn it on", substring = true)
        .assertIsDisplayed()
  }

  @Test
  fun resume_afterTheApproximateLocationIsAllowed_saysThePreciseOneIsMissing() {
    val owner = TestLifecycleOwner(Lifecycle.State.RESUMED)
    compose.setContent {
      ShifterTheme {
        CompositionLocalProvider(
            LocalLifecycleOwner provides owner,
            LocalLocationSharing provides ui(mapOf(HYDRATION to NO_LOCATION_ACCESS)),
        ) {
          ShifterTopBar(title = "City Marathon", onBack = {})
        }
      }
    }
    compose.onNodeWithContentDescription("Location access is off").assertIsDisplayed()

    // The volunteer leaves for the settings and only allows the approximate location there.
    compose.runOnIdle { owner.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE) }
    shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
    compose.runOnIdle { owner.handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }

    compose
        .onNodeWithContentDescription("Only your approximate location is allowed")
        .assertIsDisplayed()
  }

  @Test
  fun resume_refreshesTheLocationStatus() {
    val owner = TestLifecycleOwner(Lifecycle.State.RESUMED)
    compose.setContent {
      ShifterTheme {
        CompositionLocalProvider(
            LocalLifecycleOwner provides owner,
            LocalLocationSharing provides ui(mapOf(HYDRATION to NO_LOCATION_ACCESS)),
        ) {
          ShifterTopBar(title = "City Marathon", onBack = {})
        }
      }
    }
    compose.runOnIdle { assertEquals(1, statusRefreshed) }

    // Back from the settings, where the precise location may have been allowed.
    compose.runOnIdle { owner.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE) }
    compose.runOnIdle { owner.handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }

    compose.runOnIdle { assertEquals(2, statusRefreshed) }
  }

  private companion object {
    /** The event's period, which the targets carry and the indicator never reads. */
    val START: Instant = Instant.parse("2026-06-14T09:00:00Z")
    val END: Instant = START.plusSeconds(3600)
    val HYDRATION = LiveLocationTarget("marathon", "hydration", START, END)
    val FINISH = LiveLocationTarget("marathon", "finish", START, END)
    val STAFF = LiveLocationTarget("marathon", LiveLocationTarget.STAFF_CHANNEL, START, END)
  }
}
