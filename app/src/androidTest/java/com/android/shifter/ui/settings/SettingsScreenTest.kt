// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.shifter.R
import com.swent.shifter.model.notification.NotificationKind
import com.swent.shifter.model.theme.ThemeChoice
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.ui.legal.LegalPage
import com.swent.shifter.ui.navigation.NavigationTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  private var backClicks = 0
  private var signOutClicks = 0
  private var changeModeClicks = 0
  private var blockedPeopleClicks = 0
  private var replayTutorialClicks = 0

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val sharingChanges = mutableListOf<Boolean>()
  private val notificationChanges = mutableListOf<Pair<NotificationKind, Boolean>>()
  private val themeChanges = mutableListOf<ThemeChoice>()

  /** The links the screen asked to open in the browser. */
  private val openedLinks = mutableListOf<String>()

  private val uriHandler =
      object : UriHandler {
        override fun openUri(uri: String) {
          openedLinks += uri
        }
      }

  /** What the screen shows: a test changes it after [setScreen] to have the screen recompose. */
  private var state by mutableStateOf(SettingsUiState())

  /** True while a deletion runs, which closes every other way out of the account. */
  private var deleting by mutableStateOf(false)

  private var deleteAccountClicks = 0

  /** Whether Android shows no notification of Shifter, as the route reads it (#764). */
  private var notificationsOff by mutableStateOf(false)

  private var openNotificationSettingsClicks = 0

  private fun setScreen(initial: SettingsUiState = SettingsUiState()) {
    state = initial
    composeTestRule.setContent {
      ShifterTheme {
        CompositionLocalProvider(LocalUriHandler provides uriHandler) {
          SettingsScreen(
              state = state,
              onBack = { backClicks++ },
              onChangeMode = { changeModeClicks++ },
              onSignOut = { signOutClicks++ },
              onLocationSharingChange = { sharingChanges += it },
              onNotificationChange = { kind, enabled -> notificationChanges += kind to enabled },
              onThemeChange = { themeChanges += it },
              onOpenBlockedPeople = { blockedPeopleClicks++ },
              onDeleteAccount = { deleteAccountClicks++ },
              deleting = deleting,
              onReplayTutorial = { replayTutorialClicks++ },
              notificationsOff = notificationsOff,
              onOpenNotificationSettings = { openNotificationSettingsClicks++ },
          )
        }
      }
    }
  }

  // The screen scrolls: each helper brings its node into view first.
  private fun sharingSwitch() =
      composeTestRule
          .onNodeWithTag(SettingsScreenTestTags.LOCATION_SHARING_SWITCH)
          .performScrollTo()

  private fun signOutButton() =
      composeTestRule.onNodeWithTag(SettingsScreenTestTags.SIGN_OUT_BUTTON).performScrollTo()

  private fun deleteAccountButton() =
      composeTestRule.onNodeWithTag(SettingsScreenTestTags.DELETE_ACCOUNT).performScrollTo()

  private fun changeModeButton() =
      composeTestRule.onNodeWithTag(SettingsScreenTestTags.CHANGE_MODE_BUTTON).performScrollTo()

  private fun notificationSwitch(kind: NotificationKind) =
      composeTestRule
          .onNodeWithTag(SettingsScreenTestTags.notificationSwitch(kind))
          .performScrollTo()

  /** The notice of the Notifications section, or of a switch, whose row merges it into itself. */
  private fun notificationsNotice() =
      composeTestRule.onNodeWithTag(
          SettingsScreenTestTags.NOTIFICATIONS_NOTICE,
          useUnmergedTree = true,
      )

  private fun noticeUnder(kind: NotificationKind) =
      hasTestTag(SettingsScreenTestTags.NOTIFICATIONS_NOTICE) and
          hasAnyAncestor(hasTestTag(SettingsScreenTestTags.notificationSwitch(kind)))

  private fun text(id: Int, vararg args: Any) =
      composeTestRule.onNodeWithText(context.getString(id, *args)).performScrollTo()

  /** The row that says which theme is in use and opens the menu of them all. */
  private fun themeRow() =
      composeTestRule.onNodeWithTag(SettingsScreenTestTags.THEME).performScrollTo()

  /** An entry of the theme menu, which is a popup and so is never scrolled to. */
  private fun themeItem(choice: ThemeChoice) =
      composeTestRule.onNodeWithTag(SettingsScreenTestTags.theme(choice))

  @Test
  fun theme_showsTheOneInUseThenOffersThemAllOnceOpened() {
    setScreen(SettingsUiState(theme = ThemeChoice.LIGHT))

    // The section titles are drawn in capitals, as every other one is.
    composeTestRule
        .onNodeWithText(context.getString(R.string.settings_appearance_section).uppercase())
        .performScrollTo()
        .assertIsDisplayed()
    // Closed, the row names the setting and the theme in use.
    themeRow()
        .assertIsDisplayed()
        .assertTextContains(context.getString(R.string.settings_theme_title))
        .assertTextContains(context.getString(R.string.settings_theme_light))
    themeItem(ThemeChoice.SYSTEM).assertDoesNotExist()

    themeRow().performClick()

    // Opened, every theme is offered and the one in use is marked. Read on the entries rather
    // than by their text, which the row itself also carries once a theme is in use.
    themeItem(ThemeChoice.SYSTEM)
        .assertIsDisplayed()
        .assertIsNotSelected()
        .assertTextEquals(context.getString(R.string.settings_theme_system))
    themeItem(ThemeChoice.DARK)
        .assertIsDisplayed()
        .assertIsNotSelected()
        .assertTextEquals(context.getString(R.string.settings_theme_dark))
    themeItem(ThemeChoice.LIGHT).assertIsDisplayed().assertIsSelected()
    // Offered in that order: the phone's own theme first, then the two that override it.
    val tops =
        listOf(ThemeChoice.SYSTEM, ThemeChoice.DARK, ThemeChoice.LIGHT).map {
          themeItem(it).getUnclippedBoundsInRoot().top
        }
    assertEquals(tops.sorted(), tops)
  }

  @Test
  fun themeClick_asksForTheThemeChosenAndClosesTheMenu() {
    setScreen(SettingsUiState(theme = ThemeChoice.SYSTEM))

    themeRow().performClick()
    themeItem(ThemeChoice.DARK).performClick()
    themeItem(ThemeChoice.DARK).assertDoesNotExist()
    themeRow().performClick()
    themeItem(ThemeChoice.LIGHT).performClick()

    assertEquals(listOf(ThemeChoice.DARK, ThemeChoice.LIGHT), themeChanges)
  }

  @Test
  fun theme_whenItCouldNotBeKept_tellsSoUnderTheChoices() {
    setScreen(SettingsUiState(theme = ThemeChoice.SYSTEM))

    composeTestRule.onNodeWithTag(SettingsScreenTestTags.THEME_NOTICE).assertDoesNotExist()
    state = SettingsUiState(theme = ThemeChoice.SYSTEM, themeSaveFailed = true)

    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.THEME_NOTICE)
        .performScrollTo()
        .assertTextEquals(context.getString(R.string.settings_theme_save_failed))
    // The row still shows the theme the app is drawing: nothing was kept.
    themeRow().assertTextContains(context.getString(R.string.settings_theme_system))
  }

  @Test
  fun notificationsOff_showsTheBannerAboveTheSwitches() {
    notificationsOff = true
    setScreen()

    val banner =
        composeTestRule
            .onNodeWithTag(SettingsScreenTestTags.NOTIFICATIONS_OFF_BANNER)
            .performScrollTo()
            .assertIsDisplayed()
    text(R.string.settings_notifications_off_title).assertIsDisplayed()

    // The first switch the screen shows: only the groups of the user's mode are there.
    val firstKind = NotificationGroup.shownIn(SettingsUiState().mode).first().kinds.first()
    val firstSwitch =
        composeTestRule.onNodeWithTag(SettingsScreenTestTags.notificationSwitch(firstKind))
    assertTrue(
        banner.getUnclippedBoundsInRoot().bottom <= firstSwitch.getUnclippedBoundsInRoot().top
    )
  }

  @Test
  fun notificationsOn_hidesTheBanner() {
    setScreen()

    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.NOTIFICATIONS_OFF_BANNER)
        .assertDoesNotExist()
  }

  @Test
  fun openSettings_onTheBanner_opensTheNotificationSettings() {
    notificationsOff = true
    setScreen()

    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.OPEN_NOTIFICATION_SETTINGS_BUTTON)
        .performScrollTo()
        .performClick()

    assertEquals(1, openNotificationSettingsClicks)
  }

  @Test
  fun notifications_inVolunteerMode_showTheVolunteerAndManagerGroups() {
    setScreen(SettingsUiState(disabledNotifications = emptySet()))

    for (group in listOf(NotificationGroup.VOLUNTEER, NotificationGroup.MANAGER)) {
      text(group.title).assertIsDisplayed()
      for (kind in group.kinds) notificationSwitch(kind).assertIsOn().assertIsEnabled()
    }
    text(R.string.notification_channel_missed_check_in_description, 10).assertIsDisplayed()
    text(R.string.settings_notifications_help).assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.notificationGroup(NotificationGroup.ORGANIZER))
        .assertDoesNotExist()
    sharingSwitch().assertIsDisplayed()
  }

  @Test
  fun notifications_inOrganizerMode_showTheOrganizerGroupOnly() {
    setScreen(SettingsUiState(mode = UserMode.ORGANIZER, disabledNotifications = emptySet()))

    text(R.string.settings_notifications_as_organizer).assertIsDisplayed()
    for (kind in NotificationGroup.ORGANIZER.kinds) notificationSwitch(kind).assertIsOn()
    text(R.string.notification_channel_open_spots_description, 24).assertIsDisplayed()
    for (group in listOf(NotificationGroup.VOLUNTEER, NotificationGroup.MANAGER)) {
      composeTestRule
          .onNodeWithTag(SettingsScreenTestTags.notificationGroup(group))
          .assertDoesNotExist()
    }
  }

  @Test
  fun locationSharing_inOrganizerMode_isStillShown() {
    // The position is published whatever the mode: the same account may volunteer elsewhere.
    setScreen(SettingsUiState(mode = UserMode.ORGANIZER, locationSharing = true))

    sharingSwitch().assertIsDisplayed().assertIsOn()
  }

  @Test
  fun notificationClick_asksForTheOtherValue() {
    setScreen(SettingsUiState(disabledNotifications = setOf(NotificationKind.ANNOUNCEMENT)))

    notificationSwitch(NotificationKind.MISSION_CHANGED).assertIsOn().performClick()
    notificationSwitch(NotificationKind.ANNOUNCEMENT).assertIsOff().assertIsEnabled().performClick()

    assertEquals(
        listOf(NotificationKind.MISSION_CHANGED to false, NotificationKind.ANNOUNCEMENT to true),
        notificationChanges,
    )
  }

  @Test
  fun notifications_whileUnknown_cannotBeChanged() {
    setScreen()

    notificationSwitch(NotificationKind.ANNOUNCEMENT).assertIsOn().assertIsNotEnabled()
    notificationSwitch(NotificationKind.ANNOUNCEMENT).performClick()

    assertEquals(emptyList<Pair<NotificationKind, Boolean>>(), notificationChanges)
  }

  @Test
  fun notifications_showEachNoticeWhereItBelongs() {
    setScreen(SettingsUiState(notificationsNotice = NotificationsNotice.LOAD_FAILED))
    notificationsNotice()
        .assertTextEquals(context.getString(R.string.settings_notifications_load_failed))
    composeTestRule
        .onNode(noticeUnder(NotificationKind.ANNOUNCEMENT), useUnmergedTree = true)
        .assertDoesNotExist()

    state =
        SettingsUiState(
            disabledNotifications = emptySet(),
            notificationsNotice = NotificationsNotice.SAVE_FAILED,
            notificationsNoticeKind = NotificationKind.ANNOUNCEMENT,
        )

    // Under the switch just tapped, so it shows where the user is, wherever the screen scrolled.
    composeTestRule
        .onNode(noticeUnder(NotificationKind.ANNOUNCEMENT), useUnmergedTree = true)
        .assertTextEquals(context.getString(R.string.settings_notifications_save_failed))
  }

  @Test
  fun locationSharing_showsTheSettingAndExplainsWhoSeesIt() {
    setScreen(SettingsUiState(locationSharing = true))

    sharingSwitch().assertIsOn().assertIsEnabled()
    composeTestRule
        .onNodeWithText(context.getString(R.string.settings_privacy_section).uppercase())
        .performScrollTo()
        .assertIsDisplayed()
    text(R.string.settings_location_sharing_explanation).assertIsDisplayed()
    composeTestRule
        .onNodeWithText(context.getString(R.string.settings_location_sharing_explanation_organizer))
        .assertDoesNotExist()
    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.LOCATION_SHARING_NOTICE)
        .assertDoesNotExist()
  }

  @Test
  fun locationSharing_inOrganizerMode_explainsWhyItApplies() {
    // The same account may be a volunteer or a manager in another event (#901).
    setScreen(SettingsUiState(mode = UserMode.ORGANIZER, locationSharing = true))

    text(R.string.settings_location_sharing_explanation_organizer).assertIsDisplayed()
    composeTestRule
        .onNodeWithText(context.getString(R.string.settings_location_sharing_explanation))
        .assertDoesNotExist()
  }

  @Test
  fun locationSharing_inOrganizerMode_saysTheManagersOfTheirEventsSeeThem() {
    // The organizer turns it on here, so this text is their consent to the staff channel (#889).
    setScreen(SettingsUiState(mode = UserMode.ORGANIZER, locationSharing = true))

    composeTestRule
        .onNodeWithText(
            "In the events you organize, their managers see where you are",
            substring = true,
        )
        .assertIsDisplayed()
  }

  @Test
  fun blockedPeople_isInThePrivacySectionAndOpensTheList() {
    setScreen()

    text(R.string.settings_blocked_people_explanation).assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.BLOCKED_PEOPLE)
        .performScrollTo()
        .performClick()

    assertEquals(1, blockedPeopleClicks)
  }

  @Test
  fun replayTutorial_saysWhichModeItShows_andOpensIt() {
    setScreen(SettingsUiState(mode = UserMode.ORGANIZER))

    text(R.string.settings_replay_tutorial_organizer).performScrollTo().assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.REPLAY_TUTORIAL)
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        .performClick()

    assertEquals(1, replayTutorialClicks)
    assertEquals(0, blockedPeopleClicks + changeModeClicks)
  }

  @Test
  fun replayTutorial_ofAVolunteer_saysItShowsTheVolunteerMode() {
    setScreen(SettingsUiState(mode = UserMode.VOLUNTEER))

    text(R.string.settings_replay_tutorial_volunteer).performScrollTo().assertIsDisplayed()
  }

  @Test
  fun blockedPeople_isAnnouncedAsAButtonThatOpens() {
    setScreen()

    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.BLOCKED_PEOPLE)
        .performScrollTo()
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        .assert(
            SemanticsMatcher("has the click label Open") {
              it.config.getOrNull(SemanticsActions.OnClick)?.label ==
                  context.getString(R.string.settings_blocked_people_open)
            }
        )
  }

  @Test
  fun locationSharingClick_asksForTheOtherValue() {
    setScreen(SettingsUiState(locationSharing = false))

    sharingSwitch().performClick()

    assertEquals(listOf(true), sharingChanges)
  }

  @Test
  fun locationSharing_whileUnknownOrSaving_cannotBeChanged() {
    setScreen()
    sharingSwitch().assertIsOff().assertIsNotEnabled()

    state = SettingsUiState(locationSharing = true, savingLocationSharing = true)

    sharingSwitch().assertIsOn().assertIsNotEnabled().performClick()
    assertEquals(emptyList<Boolean>(), sharingChanges)
  }

  @Test
  fun locationSharing_showsEachNotice() {
    setScreen()
    val messages =
        mapOf(
            LocationSharingNotice.LOAD_FAILED to R.string.settings_location_sharing_load_failed,
            LocationSharingNotice.SAVE_FAILED to R.string.settings_location_sharing_save_failed,
            LocationSharingNotice.SAVED_OFFLINE to R.string.settings_location_sharing_saved_offline,
        )

    for ((notice, message) in messages) {
      state = SettingsUiState(locationSharing = false, locationSharingNotice = notice)

      composeTestRule
          .onNodeWithTag(SettingsScreenTestTags.LOCATION_SHARING_NOTICE)
          .assertTextEquals(context.getString(message))
    }
  }

  @Test
  fun about_opensThePrivacyPolicyAndTheTermsOfUse() {
    setScreen()
    composeTestRule
        .onNodeWithText(context.getString(R.string.settings_about_section).uppercase())
        .performScrollTo()
        .assertIsDisplayed()

    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.PRIVACY_POLICY)
        .performScrollTo()
        .performClick()
    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.TERMS_OF_USE)
        .performScrollTo()
        .performClick()

    assertEquals(listOf(LegalPage.PRIVACY_POLICY.url, LegalPage.TERMS_OF_USE.url), openedLinks)
    assertEquals(
        0,
        backClicks + signOutClicks + changeModeClicks + blockedPeopleClicks + replayTutorialClicks,
    )
  }

  @Test
  fun locationSharingNotice_showsUnderItsSwitch_aboveTheBlockedPeople() {
    setScreen(
        SettingsUiState(
            locationSharing = false,
            locationSharingNotice = LocationSharingNotice.SAVED_OFFLINE,
        )
    )

    val notice =
        composeTestRule
            .onNodeWithTag(SettingsScreenTestTags.LOCATION_SHARING_NOTICE)
            .getUnclippedBoundsInRoot()
    val blockedPeople =
        composeTestRule
            .onNodeWithTag(SettingsScreenTestTags.BLOCKED_PEOPLE)
            .getUnclippedBoundsInRoot()
    assertTrue("$notice should end above $blockedPeople", notice.bottom <= blockedPeople.top)
  }

  @Test
  fun changeModeClick_callsOnChangeModeOnly() {
    setScreen()

    changeModeButton().performClick()

    assertEquals(1, changeModeClicks)
    assertEquals(0, signOutClicks)
  }

  @Test
  fun changeMode_offersTheOtherMode() {
    setScreen(SettingsUiState(mode = UserMode.ORGANIZER))

    text(R.string.settings_switch_to_volunteer).assertIsDisplayed()
  }

  @Test
  fun changingMode_disablesTheButton() {
    setScreen(SettingsUiState(changingMode = true))

    composeTestRule.onNodeWithTag(SettingsScreenTestTags.CHANGE_MODE_BUTTON).assertIsNotEnabled()
  }

  @Test
  fun opening_displaysHeaderAndSignOut() {
    setScreen()

    composeTestRule.onNodeWithTag(SettingsScreenTestTags.SCREEN).assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE)
        .assertTextEquals(context.getString(R.string.settings_title))
    composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).assertIsDisplayed()
    text(R.string.settings_sign_out).assertIsDisplayed()
    text(R.string.settings_switch_to_organizer).assertIsDisplayed()
  }

  @Test
  fun signOutClick_callsOnSignOutOnly() {
    setScreen()

    signOutButton().performClick()

    assertEquals(1, signOutClicks)
    assertEquals(0, backClicks)
  }

  @Test
  fun signOut_whileLocationSharingIsSaved_cannotBeClicked() {
    setScreen()
    signOutButton().assertIsEnabled()

    state = SettingsUiState(locationSharing = false, savingLocationSharing = true)
    signOutButton().assertIsNotEnabled().performClick()
    assertEquals(0, signOutClicks)

    state = SettingsUiState(locationSharing = false)
    signOutButton().assertIsEnabled().performClick()
    assertEquals(1, signOutClicks)
  }

  @Test
  fun deleteAccount_isOfferedInBothModesAndReportsTheRequest() {
    setScreen(SettingsUiState(mode = UserMode.VOLUNTEER))
    deleteAccountButton().assertIsEnabled().performClick()

    state = SettingsUiState(mode = UserMode.ORGANIZER)
    deleteAccountButton().assertIsEnabled().performClick()

    // Google Play asks for it in the app, whichever mode the account is using (#685).
    assertEquals(2, deleteAccountClicks)
    assertEquals(0, signOutClicks)
  }

  @Test
  fun whileDeleting_everyOtherWayOutOfTheAccountIsClosed() {
    setScreen()
    deleting = true

    // A second deletion, a mode change or a sign-out would all run beside one already under way.
    deleteAccountButton().assertIsNotEnabled().performClick()
    signOutButton().assertIsNotEnabled().performClick()
    changeModeButton().assertIsNotEnabled().performClick()

    assertEquals(0, deleteAccountClicks)
    assertEquals(0, signOutClicks)
    assertEquals(0, changeModeClicks)
  }

  @Test
  fun backClick_callsOnBackOnly() {
    setScreen()

    composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()

    assertEquals(1, backClicks)
    assertEquals(0, signOutClicks)
  }
}
