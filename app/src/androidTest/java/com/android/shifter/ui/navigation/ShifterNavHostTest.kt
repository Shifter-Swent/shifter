// Co-authored-by: Codex <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.navigation

import android.Manifest
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.firestore.Source
import com.swent.shifter.R
import com.swent.shifter.firebase.AuthEmulator
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.firebase.signInForFirestore
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.RepositoryProviderFactory
import com.swent.shifter.model.Synced
import com.swent.shifter.model.authentication.AuthUser
import com.swent.shifter.model.chat.ChannelKind
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.chat.TestReadMarkers
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventSchema
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.location.FakeLocationProvider
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.location.LocationStatus
import com.swent.shifter.model.location.accurate
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionLocation
import com.swent.shifter.model.notification.NotificationTarget
import com.swent.shifter.model.scan.TestQrScanner
import com.swent.shifter.model.shift.slotOf
import com.swent.shifter.model.sync.PendingWrites
import com.swent.shifter.model.sync.TestSyncTimes
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.model.theme.TestThemes
import com.swent.shifter.model.time.eventDay
import com.swent.shifter.model.tutorial.TutorialProgress
import com.swent.shifter.model.user.CURRENT_TERMS_VERSION
import com.swent.shifter.model.user.TestAccountLocalData
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.ui.attendance.ManagerOverviewTestTags
import com.swent.shifter.ui.authentication.ChooseModeTestTags
import com.swent.shifter.ui.authentication.SignInScreenTestTags
import com.swent.shifter.ui.chat.ChatChannelsTestTags
import com.swent.shifter.ui.chat.ChatTestTags
import com.swent.shifter.ui.components.JoinCodeCardTestTags
import com.swent.shifter.ui.components.StepFlowSheetTestTags
import com.swent.shifter.ui.components.TeamFilterMenuTestTags
import com.swent.shifter.ui.components.days.DayHeaderTestTags
import com.swent.shifter.ui.components.nowcard.NowCardTestTags
import com.swent.shifter.ui.components.shifts.ShiftGridTestTags
import com.swent.shifter.ui.event.CreateEventFlowTestTags
import com.swent.shifter.ui.event.CreateEventScreenTestTags
import com.swent.shifter.ui.event.JoinEventScreenTestTags
import com.swent.shifter.ui.event.pickEventEnd
import com.swent.shifter.ui.event.pickEventStart
import com.swent.shifter.ui.event.tapShiftSelectionSlot
import com.swent.shifter.ui.events.MyEventsTestTags
import com.swent.shifter.ui.events.components.EventSwitcherTestTags
import com.swent.shifter.ui.events.staff.WithdrawDialogTestTags
import com.swent.shifter.ui.legal.TermsScreenTestTags
import com.swent.shifter.ui.location.LocationSharingTestTags
import com.swent.shifter.ui.map.MapScreenTestTags
import com.swent.shifter.ui.map.MapViewModel
import com.swent.shifter.ui.map.MissionSheetTestTags
import com.swent.shifter.ui.map.PersonSheetTestTags
import com.swent.shifter.ui.map.ShifterMapTestTags
import com.swent.shifter.ui.membership.MembershipRequestsTestTags
import com.swent.shifter.ui.mission.AddMissionScreenTestTags
import com.swent.shifter.ui.overview.DeleteEventDialogTestTags
import com.swent.shifter.ui.overview.OrganizerOverviewScreenTestTags
import com.swent.shifter.ui.overview.VolunteerOverviewTestTags
import com.swent.shifter.ui.people.ParticipantsListTestTags
import com.swent.shifter.ui.people.PeopleScreenTestTags
import com.swent.shifter.ui.planning.PlanningTestTags
import com.swent.shifter.ui.scan.ScanScreenTestTags
import com.swent.shifter.ui.schedule.AutoScheduleTestTags
import com.swent.shifter.ui.settings.BlockedPeopleTestTags
import com.swent.shifter.ui.settings.SettingsScreenTestTags
import com.swent.shifter.ui.sharing.EventSharer
import com.swent.shifter.ui.sharing.SharingScreenTestTags
import com.swent.shifter.ui.shifts.ShiftsScreenTestTags
import com.swent.shifter.ui.sync.PendingWritesTestTags
import com.swent.shifter.ui.team.CreateTeamFormTestTags
import com.swent.shifter.ui.team.TeamIcon
import com.swent.shifter.ui.team.TeamSetupScreenTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import com.swent.shifter.ui.tutorial.TutorialTestTags
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies that [ShifterNavHost] starts on the right destination and links every screen. */
@RunWith(AndroidJUnit4::class)
class ShifterNavHostTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  /** Every repository on the emulators, so no test reaches the production backend. */
  private val repositories =
      RepositoryProviderFactory.create(
          FirestoreEmulator.firestore,
          AuthEmulator.auth,
          TestReadMarkers.freshRepository(),
          TestAccountLocalData(),
          TestSyncTimes.freshRepository(),
          TestThemes.freshRepository(),
      )

  @Before
  fun setUp() {
    AuthEmulator.auth.signOut()
  }

  /** The camera of the scan screen, read by hand, so no test opens the real one. */
  private val qrScanner = TestQrScanner()

  /** The tutorials seen on this phone: none by the new accounts each test signs in. */
  private val tutorialProgress =
      TutorialProgress(InstrumentationRegistry.getInstrumentation().targetContext)

  /** Documents written by a test, deleted afterwards so the next tests start from a clean state. */
  private val createdPaths = mutableListOf<String>()

  /** The team created with each event, keyed by event id, for volunteers to apply to. */
  private val teamIds = mutableMapOf<String, String>()

  @After
  fun tearDown() {
    runBlocking { createdPaths.forEach { FirestoreEmulatorAdmin.deleteDocument(it) } }
    AuthEmulator.auth.signOut()
    AuthEmulator.clearAccounts()
  }

  @Test
  fun signedOut_startsOnSignIn() {
    composeTestRule.setContent {
      ShifterTheme {
        ShifterNavHost(
            isSignedIn = false,
            repositories = repositories,
            tutorialProgress = tutorialProgress,
        )
      }
    }

    composeTestRule.onNodeWithTag(SignInScreenTestTags.LOGIN_BUTTON).assertIsDisplayed()
  }

  @Test
  fun signedIn_skipsSignInAndStartsOnVolunteerEvents() {
    signInAndShowApp()

    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertIsDisplayed()
    composeTestRule.onNodeWithTag(SignInScreenTestTags.LOGIN_BUTTON).assertDoesNotExist()
  }

  @Test
  fun signedIn_withoutProfile_asksForTheTermsThenTheModeThenEntersIt() {
    // As after a first sign-in left before choosing: the session is open, but no profile exists.
    val user = signIn(googleCredential("Ada"))
    createdPaths += listOf("users/${user.uid}", "publicProfiles/${user.uid}")
    val navController = showAppWithNavController()
    waitForNode(TermsScreenTestTags.SCREEN)
    // Not yet in the app: MainActivity does not ask for the notification permission here.
    assertFalse(navController.currentBackStackEntry!!.isInEventsApp())

    composeTestRule.onNodeWithTag(TermsScreenTestTags.ACCEPT).performClick()
    waitForNode(ChooseModeTestTags.SCREEN)
    assertFalse(navController.currentBackStackEntry!!.isInEventsApp())
    composeTestRule.onNodeWithTag(ChooseModeTestTags.ORGANIZER).performClick()
    composeTestRule.onNodeWithTag(ChooseModeTestTags.CONFIRM).performClick()

    // The first choice of a mode opens its tutorial, saved as seen, which Skip leaves to its
    // events.
    waitForNode(TutorialTestTags.SCREEN)
    composeTestRule.onNodeWithTag(TutorialTestTags.ROLE).assertTextEquals("Organizer")
    assertTrue(tutorialProgress.isSeen(user.uid, UserMode.ORGANIZER))
    composeTestRule.onNodeWithTag(TutorialTestTags.SKIP).performClick()
    waitForNode(MyEventsTestTags.ORGANIZER_SCREEN)
    assertTrue(navController.currentBackStackEntry!!.isInEventsApp())
    // The acceptance is saved with the profile.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      runBlocking { repositories.userRepository.getUser(user.uid) }?.acceptedTermsVersion ==
          CURRENT_TERMS_VERSION
    }
    val saved = runBlocking { repositories.userRepository.getUser(user.uid) }
    assertEquals(UserMode.ORGANIZER, saved?.mode)
  }

  @Test
  fun signedIn_withOlderTerms_asksForThemThenEntersTheSavedMode() {
    // The profile accepted a version older than the current one.
    val user = signIn(googleCredential("Ada"))
    runBlocking {
      repositories.userRepository.getOrCreateUser(
          user.uid,
          "Ada",
          "",
          OLDER_TERMS,
          UserMode.ORGANIZER,
      )
    }
    createdPaths += listOf("users/${user.uid}", "publicProfiles/${user.uid}")
    val navController = showAppWithNavController()
    waitForNode(TermsScreenTestTags.SCREEN)
    composeTestRule.onNodeWithText("Our terms have changed").assertIsDisplayed()
    assertFalse(navController.currentBackStackEntry!!.isInEventsApp())

    composeTestRule.onNodeWithTag(TermsScreenTestTags.ACCEPT).performClick()

    // Straight into the saved mode: the mode is not asked again.
    waitForNode(MyEventsTestTags.ORGANIZER_SCREEN)
    composeTestRule.onNodeWithTag(ChooseModeTestTags.SCREEN).assertDoesNotExist()
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      runBlocking { repositories.userRepository.getUser(user.uid) }?.acceptedTermsVersion ==
          CURRENT_TERMS_VERSION
    }
  }

  @Test
  fun signedIn_withOlderTerms_signingOutReturnsToSignInAndKeepsTheProfile() {
    val user = signIn(googleCredential("Ada"))
    runBlocking {
      repositories.userRepository.getOrCreateUser(
          user.uid,
          "Ada",
          "",
          OLDER_TERMS,
          UserMode.ORGANIZER,
      )
    }
    createdPaths += listOf("users/${user.uid}", "publicProfiles/${user.uid}")
    showAppWithNavController()
    waitForNode(TermsScreenTestTags.SIGN_OUT)

    composeTestRule.onNodeWithTag(TermsScreenTestTags.SIGN_OUT).performClick()

    waitForNode(SignInScreenTestTags.LOGIN_BUTTON)
    // The profile stays as it was, with the older version: the next sign-in asks again.
    assertTrue(runBlocking { FirestoreEmulatorAdmin.documentExists("users/${user.uid}") })
  }

  @Test
  fun signedIn_withoutProfile_signingOutOfTheTermsReturnsToSignInWithoutAProfile() {
    val user = signIn(googleCredential("Ada"))
    createdPaths += listOf("users/${user.uid}", "publicProfiles/${user.uid}")
    showAppWithNavController()
    waitForNode(TermsScreenTestTags.SIGN_OUT)

    composeTestRule.onNodeWithTag(TermsScreenTestTags.SIGN_OUT).performClick()

    waitForNode(SignInScreenTestTags.LOGIN_BUTTON)
    composeTestRule.onNodeWithTag(ChooseModeTestTags.SCREEN).assertDoesNotExist()
    // Nothing was saved before accepting. Read as admin: the rules no longer let a signed-out user.
    assertFalse(runBlocking { FirestoreEmulatorAdmin.documentExists("users/${user.uid}") })
  }

  @Test
  fun signedIn_volunteerChoice_entersVolunteerEvents() {
    val user = signIn(googleCredential("Ada"))
    createdPaths += listOf("users/${user.uid}", "publicProfiles/${user.uid}")
    val navController = showAppWithNavController()

    acceptTheTerms()
    waitForNode(ChooseModeTestTags.VOLUNTEER)
    assertFalse(navController.currentBackStackEntry!!.isInEventsApp())
    composeTestRule.onNodeWithTag(ChooseModeTestTags.VOLUNTEER).performClick()
    composeTestRule.onNodeWithTag(ChooseModeTestTags.CONFIRM).performClick()

    // Its tutorial opens on top of its events, where the system back leaves to.
    waitForNode(TutorialTestTags.SCREEN)
    composeTestRule.onNodeWithTag(TutorialTestTags.ROLE).assertTextEquals("Volunteer")
    pressBack()
    waitForNode(MyEventsTestTags.STAFF_SCREEN)
    assertTrue(navController.currentBackStackEntry!!.isInEventsApp())
  }

  @Test
  fun signedIn_asOrganizer_startsOnOrganizerEvents() {
    val navController = signInAndShowApp(mode = UserMode.ORGANIZER)

    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertDoesNotExist()
    // Nothing to go back to: the loading screen is gone from the back stack.
    assertNull(navController.previousBackStackEntry)
  }

  @Test
  fun staffEvents_avatarOpensSettingsAndBackReturns() {
    signInAndShowApp()

    composeTestRule.onNodeWithTag(MyEventsTestTags.AVATAR).performClick()
    composeTestRule.onNodeWithTag(SettingsScreenTestTags.SCREEN).assertIsDisplayed()

    composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()
    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertIsDisplayed()
  }

  @Test
  fun settings_blockedPeopleOpensTheListAndBackReturns() {
    signInAndShowApp()

    composeTestRule.onNodeWithTag(MyEventsTestTags.AVATAR).performClick()
    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.BLOCKED_PEOPLE)
        .performScrollTo()
        .performClick()
    composeTestRule.onNodeWithTag(BlockedPeopleTestTags.SCREEN).assertIsDisplayed()

    composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()
    composeTestRule.onNodeWithTag(SettingsScreenTestTags.SCREEN).assertIsDisplayed()
  }

  @Test
  fun settings_signOutClearsTheSessionAndReturnsToSignIn() {
    val navController = signInAndShowApp()

    composeTestRule.onNodeWithTag(MyEventsTestTags.AVATAR).performClick()
    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.SIGN_OUT_BUTTON)
        .performScrollTo()
        .performClick()

    waitForNode(SignInScreenTestTags.LOGIN_BUTTON)
    assertNull(AuthEmulator.auth.currentUser)
    // Settings and the session listener both react to the sign-out: only one may navigate.
    composeTestRule.waitForIdle()
    val signInEntries =
        navController.currentBackStack.value.count { it.destination.hasRoute<SignedOut.SignIn>() }
    assertEquals(1, signInEntries)
  }

  @Test
  fun sessionAlreadyGoneAtLaunch_returnsToSignIn() {
    // Started as signed in, but the session ended before the app listened to it.
    composeTestRule.setContent {
      ShifterTheme {
        ShifterNavHost(
            isSignedIn = true,
            repositories = repositories,
            tutorialProgress = tutorialProgress,
        )
      }
    }

    waitForNode(SignInScreenTestTags.LOGIN_BUTTON)
  }

  @Test
  fun sessionEndingOutsideTheApp_returnsToSignIn() {
    signInAndShowApp()

    // The session ends without any screen asking for it, as when the SDK finds the account gone.
    AuthEmulator.auth.signOut()

    waitForNode(SignInScreenTestTags.LOGIN_BUTTON)
  }

  @Test
  fun sessionEndingOutsideTheApp_fromOrganizerMode_returnsToSignIn() {
    signInAndShowApp(mode = UserMode.ORGANIZER)

    AuthEmulator.auth.signOut()

    waitForNode(SignInScreenTestTags.LOGIN_BUTTON)
  }

  @Test
  fun staffEvents_switchesToThePastTab() {
    signInAndShowApp()

    composeTestRule.onNodeWithTag(MyEventsTestTags.PAST_TAB).performClick()

    composeTestRule.onNodeWithTag(MyEventsTestTags.PAST_TAB).assertIsSelected()
  }

  @Test
  fun staffEvents_scanQrOpensJoinEventAndBackReturns() {
    signInAndShowApp()

    composeTestRule.onNodeWithTag(MyEventsTestTags.SCAN_QR_BUTTON).performClick()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD).assertIsDisplayed()

    pressBack()
    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertIsDisplayed()
  }

  @Test
  fun staffEvents_scanQrOpensJoinEventAndItsBackButtonReturns() {
    signInAndShowApp()

    composeTestRule.onNodeWithTag(MyEventsTestTags.SCAN_QR_BUTTON).performClick()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD).assertIsDisplayed()

    composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()
    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertIsDisplayed()
  }

  @Test
  fun joinEvent_keepsTheTypedCode() {
    signInAndShowApp()

    composeTestRule.onNodeWithTag(MyEventsTestTags.SCAN_QR_BUTTON).performClick()
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD)
        .performTextInput("ABC234")

    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD)
        .assertTextContains("ABC234")
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.FIND_BUTTON).assertIsEnabled()
  }

  @Test
  fun joinEvent_appliesToTheTeamPicked() {
    val event = createEvent(signIn())
    val volunteer = signIn()
    showSignedInApp()
    composeTestRule.onNodeWithTag(MyEventsTestTags.SCAN_QR_BUTTON).performClick()
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD)
        .performTextInput(event.joinCode)
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.FIND_BUTTON).performClick()

    val teamId = teamIds.getValue(event.id)
    // The teams are the step after the event's details.
    waitForNode(JoinEventScreenTestTags.NEXT_BUTTON)
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).performClick()
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.teamOption(teamId))
        .performScrollTo()
        .performClick()
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON)
        .assertIsEnabled()
        .performClick()

    waitForRequestSent(event.title)
    // Deleted before its event, as Firestore does not cascade the deletion.
    createdPaths.add(0, "events/${event.id}/membershipRequests/${volunteer.uid}")
    val request = runBlocking {
      repositories.membershipRequestRepository.getMembershipRequest(event.id, volunteer.uid)
    }
    assertEquals(teamId, request?.teamId)
  }

  @Test
  fun joinEvent_scanningItsCode_showsTheEventThenLeavingOpensTheEventsList() {
    val event = createEvent(signIn())
    signIn()
    openScanScreen()

    composeTestRule.runOnIdle { qrScanner.read(event.joinCode) }
    waitForNode(ScanScreenTestTags.CONTINUE)
    composeTestRule.onNodeWithTag(ScanScreenTestTags.CONTINUE).performClick()

    waitForNode(JoinEventScreenTestTags.EVENT_TITLE)
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.EVENT_TITLE).assertTextEquals(event.title)
    // Leaving the application opens the events list rather than the code read (#1223).
    leaveTheApplication()
  }

  @Test
  fun joinEvent_leavingTheApplicationOfATypedCode_opensTheEventsList() {
    val event = createEvent(signIn())
    signIn()
    showSignedInApp()
    composeTestRule.onNodeWithTag(MyEventsTestTags.SCAN_QR_BUTTON).performClick()
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD)
        .performTextInput(event.joinCode)
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.FIND_BUTTON).performClick()
    waitForNode(JoinEventScreenTestTags.EVENT_TITLE)

    leaveTheApplication()
  }

  @Test
  fun joinEvent_scanningACodeNoEventUsesLetsScanAgain() {
    val event = createEvent(signIn())
    signIn()
    openScanScreen()

    composeTestRule.runOnIdle { qrScanner.read("ZZZZ22") }
    waitForNode(ScanScreenTestTags.RETRY)
    composeTestRule.onNodeWithTag(ScanScreenTestTags.RETRY).performClick()
    composeTestRule.runOnIdle { qrScanner.read(event.joinCode) }
    waitForNode(ScanScreenTestTags.CONTINUE)
    composeTestRule.onNodeWithTag(ScanScreenTestTags.CONTINUE).performClick()

    waitForNode(JoinEventScreenTestTags.EVENT_TITLE)
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.EVENT_TITLE).assertTextEquals(event.title)
  }

  @Test
  fun joinEvent_findingAnAppliedEventShowsTheRequestAndTheEventInTheList() {
    val event = createEvent(signIn())
    val volunteer = signIn()
    applyTo(event, volunteer)
    showSignedInApp()
    composeTestRule.onNodeWithTag(MyEventsTestTags.SCAN_QR_BUTTON).performClick()

    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD)
        .performTextInput(event.joinCode)
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.FIND_BUTTON).performClick()
    waitForNode(JoinEventScreenTestTags.EVENT_TITLE)
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.EVENT_TITLE).assertTextEquals(event.title)

    // Finding the event shows, on its last step, the request already sent instead of Apply.
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).performClick()
    waitForNode(JoinEventScreenTestTags.APPLIED_MESSAGE)
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).assertDoesNotExist()
    val request = runBlocking {
      repositories.membershipRequestRepository.getMembershipRequest(event.id, volunteer.uid)
    }
    assertEquals(MembershipRequestStatus.PENDING, request?.status)

    // With the request sent, closing the sheet loses nothing: it leaves for the events list.
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).performClick()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertDoesNotExist()
    waitForNode(MyEventsTestTags.STAFF_SCREEN)
    // The event applied to shows up in the list.
    waitForNode(MyEventsTestTags.eventCard(event.id))
  }

  @Test
  fun joinEvent_unknownCodeShowsAnError() {
    signIn()
    showSignedInApp()
    composeTestRule.onNodeWithTag(MyEventsTestTags.SCAN_QR_BUTTON).performClick()

    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD)
        .performTextInput("ZZZZ22")
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.FIND_BUTTON).performClick()

    waitForNode(JoinEventScreenTestTags.ERROR_MESSAGE)
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.EVENT_TITLE).assertDoesNotExist()
  }

  @Test
  fun organizerEvents_avatarOpensSettingsAndBackReturns() {
    signInAndShowApp(mode = UserMode.ORGANIZER)

    composeTestRule.onNodeWithTag(MyEventsTestTags.AVATAR).performClick()
    composeTestRule.onNodeWithTag(SettingsScreenTestTags.SCREEN).assertIsDisplayed()

    composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()
    composeTestRule.onNodeWithTag(MyEventsTestTags.ORGANIZER_SCREEN).assertIsDisplayed()
  }

  @Test
  fun organizerEvents_createEventOpensTheStepsAndCloseReturns() {
    signInAndShowApp(mode = UserMode.ORGANIZER)

    composeTestRule.onNodeWithTag(MyEventsTestTags.CREATE_EVENT_BUTTON).performClick()
    composeTestRule.onNodeWithTag(CreateEventScreenTestTags.TITLE_FIELD).assertIsDisplayed()

    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).performClick()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CONFIRM_CLOSE).performClick()
    waitForNode(MyEventsTestTags.ORGANIZER_SCREEN)
    composeTestRule.onNodeWithTag(MyEventsTestTags.ORGANIZER_SCREEN).assertIsDisplayed()
  }

  @Test
  fun createEvent_showsTheCodeOfTheSavedEventThenDoneReturnsToTheEvents() {
    val event = submitValidEventForm(openCreateEventForm())

    composeTestRule
        .onNodeWithTag(CreateEventFlowTestTags.CREATED_COVER)
        .assertTextContains(event.title)
    composeTestRule.onNodeWithTag(JoinCodeCardTestTags.CODE).assertTextEquals(event.joinCode)
    composeTestRule.onNodeWithTag(CreateEventFlowTestTags.DONE_BUTTON).performClick()

    assertReturnedToEvents(event)
  }

  @Test
  fun eventCreated_deviceBackReturnsToTheEventsAndLeavesTheEventSaved() {
    val organizer = openCreateEventForm()
    val event = submitValidEventForm(organizer)

    pressBack()

    assertReturnedToEvents(event)
    // The event stays: leaving its code does not undo it, nor create it twice.
    assertEquals(
        listOf(event.id),
        runBlocking { repositories.eventRepository.getEventsByOrganizer(organizer.uid) }
            .map { it.id },
    )
  }

  @Test
  fun eventCreated_pullDownReturnsToTheEvents() {
    val event = submitValidEventForm(openCreateEventForm())

    val distance = with(composeTestRule.density) { 210.dp.toPx() }
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.HEADER).performTouchInput {
      swipe(center, center + Offset(0f, distance), durationMillis = 1_000)
    }

    assertReturnedToEvents(event)
  }

  /** Closes the join sheet, which asks first, then leaves: the events list opens, not the code. */
  private fun leaveTheApplication() {
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE).performClick()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CLOSE_CONFIRMATION).assertIsDisplayed()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.CONFIRM_CLOSE).performClick()
    waitForNode(MyEventsTestTags.STAFF_SCREEN)
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD).assertDoesNotExist()
  }

  @Test
  fun createEvent_savesItsTeamsUnderItAndGoesStraightToItsCode() {
    val event = submitValidEventForm(openCreateEventForm())

    // The teams of the step belong to the event, written with it, and no team setup comes between.
    val teams = runBlocking { repositories.teamRepository.getTeamsByEvent(event.id) }
    assertEquals(listOf("Logistics"), teams.map { it.name })
    assertEquals(event.id, teams.single().eventId)
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.SECTION_TITLE).assertDoesNotExist()
    composeTestRule.onNodeWithTag(JoinCodeCardTestTags.CODE).assertTextEquals(event.joinCode)
  }

  /** The creation sheet is gone, and cannot come back to create a second event. */
  private fun assertReturnedToEvents(event: Event) {
    waitForNode(MyEventsTestTags.eventCard(event.id))
    composeTestRule.onNodeWithTag(MyEventsTestTags.ORGANIZER_SCREEN).assertIsDisplayed()
    composeTestRule.onNodeWithTag(StepFlowSheetTestTags.SHEET).assertDoesNotExist()
  }

  @Test
  fun settings_changeModeEntersTheEventsOfTheNewMode() {
    // Another account has seen it on this phone, which does not count for this one.
    tutorialProgress.markSeen("another-account", UserMode.ORGANIZER)
    signInAndShowApp()
    val user = checkNotNull(repositories.authRepository.currentUser())
    runBlocking {
      repositories.userRepository.getOrCreateUser(
          user.uid,
          "Ada",
          "",
          CURRENT_TERMS_VERSION,
          UserMode.VOLUNTEER,
      )
    }
    createdPaths += listOf("users/${user.uid}", "publicProfiles/${user.uid}")

    composeTestRule.onNodeWithTag(MyEventsTestTags.AVATAR).performClick()
    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.CHANGE_MODE_BUTTON)
        .performScrollTo()
        .performClick()

    // The account chooses the Organizer mode for the first time: its tutorial opens first.
    waitForNode(TutorialTestTags.SCREEN)
    composeTestRule.onNodeWithTag(TutorialTestTags.ROLE).assertTextEquals("Organizer")
    composeTestRule.onNodeWithTag(TutorialTestTags.SKIP).performClick()
    waitForNode(MyEventsTestTags.ORGANIZER_SCREEN)
    assertEquals(
        UserMode.ORGANIZER,
        runBlocking { repositories.userRepository.getUser(user.uid) }?.mode,
    )
    // The back stack is cleared: the Volunteer events are gone.
    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertDoesNotExist()
  }

  @Test
  fun settings_changeModeToAModeSeenBefore_entersItsEventsWithoutTheTutorial() {
    signInAndShowApp()
    val user = checkNotNull(repositories.authRepository.currentUser())
    tutorialProgress.markSeen(user.uid, UserMode.ORGANIZER)

    composeTestRule.onNodeWithTag(MyEventsTestTags.AVATAR).performClick()
    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.CHANGE_MODE_BUTTON)
        .performScrollTo()
        .performClick()

    waitForNode(MyEventsTestTags.ORGANIZER_SCREEN)
    composeTestRule.onNodeWithTag(TutorialTestTags.SCREEN).assertDoesNotExist()
  }

  @Test
  fun settings_replayTheTutorial_opensTheVolunteerOneAndSkipReturnsToSettings() {
    signInAndShowApp()
    // Seen already: Settings replays it anyway.
    val user = checkNotNull(repositories.authRepository.currentUser())
    tutorialProgress.markSeen(user.uid, UserMode.VOLUNTEER)
    composeTestRule.onNodeWithTag(MyEventsTestTags.AVATAR).performClick()

    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.REPLAY_TUTORIAL)
        .performScrollTo()
        .performClick()

    waitForNode(TutorialTestTags.SCREEN)
    composeTestRule
        .onNodeWithTag(TutorialTestTags.ROLE)
        .assertTextEquals(composeTestRule.activity.getString(R.string.tutorial_role_volunteer))
    composeTestRule.onNodeWithTag(TutorialTestTags.SKIP).performClick()
    waitForNode(SettingsScreenTestTags.SCREEN)
  }

  @Test
  fun settings_replayTheTutorial_opensTheOrganizerOneAndBackReturnsToSettings() {
    signInAndShowApp(mode = UserMode.ORGANIZER)
    composeTestRule.onNodeWithTag(MyEventsTestTags.AVATAR).performClick()

    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.REPLAY_TUTORIAL)
        .performScrollTo()
        .performClick()

    waitForNode(TutorialTestTags.SCREEN)
    composeTestRule
        .onNodeWithTag(TutorialTestTags.ROLE)
        .assertTextEquals(composeTestRule.activity.getString(R.string.tutorial_role_organizer))
    pressBack()
    waitForNode(SettingsScreenTestTags.SCREEN)
  }

  @Test
  fun organizerEvent_overviewOpensTeamManagementAndBackReturnsToIt() {
    val event = createEvent(signIn())
    openOrganizerEvent(event)
    waitForNode(OrganizerOverviewScreenTestTags.MANAGE_TEAMS_BUTTON)

    composeTestRule
        .onNodeWithTag(OrganizerOverviewScreenTestTags.MANAGE_TEAMS_BUTTON)
        .performClick()
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.SECTION_TITLE).assertIsDisplayed()

    pressBack()

    waitForNode(OrganizerOverviewScreenTestTags.SCREEN)
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals(event.title)
  }

  @Test
  fun organizerEvent_deleteConfirmedReturnsToTheEventsWithoutIt() {
    val event = createEvent(signIn())
    val navController = showSignedInApp(UserMode.ORGANIZER)
    // My events lists the event before it is opened, as when its card is tapped, and keeps that
    // list in the back stack while the event is open (#1231).
    waitForNode(MyEventsTestTags.eventCard(event.id))
    composeTestRule.runOnUiThread {
      NavigationActions(navController).enterEvent(OrganizerEvent(event.id, event.title))
    }
    waitForNode(OrganizerOverviewScreenTestTags.MENU_BUTTON)

    composeTestRule.onNodeWithTag(OrganizerOverviewScreenTestTags.MENU_BUTTON).performClick()
    composeTestRule.onNodeWithTag(OrganizerOverviewScreenTestTags.DELETE_EVENT_ITEM).performClick()
    waitForNode(DeleteEventDialogTestTags.CONFIRM_BUTTON)
    composeTestRule.onNodeWithTag(DeleteEventDialogTestTags.CONFIRM_BUTTON).performClick()

    waitForNode(MyEventsTestTags.ORGANIZER_SCREEN)
    // Gone as soon as My events is back, without waiting for the list to be read again: its old
    // card would still open the deleted event.
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard(event.id)).assertDoesNotExist()
    composeTestRule.onNodeWithTag(OrganizerOverviewScreenTestTags.SCREEN).assertDoesNotExist()
    // Read as the emulator's admin, so it proves the event is gone, not only hidden from the list.
    assertFalse(runBlocking { FirestoreEmulatorAdmin.documentExists("events/${event.id}") })
  }

  @Test
  fun organizerEvent_deleteKeptStaysOnTheOverview() {
    val event = createEvent(signIn())
    openOrganizerEvent(event)
    waitForNode(OrganizerOverviewScreenTestTags.MENU_BUTTON)

    composeTestRule.onNodeWithTag(OrganizerOverviewScreenTestTags.MENU_BUTTON).performClick()
    composeTestRule.onNodeWithTag(OrganizerOverviewScreenTestTags.DELETE_EVENT_ITEM).performClick()
    waitForNode(DeleteEventDialogTestTags.CANCEL_BUTTON)
    // The menu stays under the dialog, which takes every touch, as in the Figma.
    composeTestRule.onNodeWithTag(OrganizerOverviewScreenTestTags.MENU_BUTTON).assertExists()
    composeTestRule.onNodeWithTag(DeleteEventDialogTestTags.CANCEL_BUTTON).performClick()

    composeTestRule.onNodeWithTag(DeleteEventDialogTestTags.DIALOG).assertDoesNotExist()
    composeTestRule.onNodeWithTag(OrganizerOverviewScreenTestTags.SCREEN).assertIsDisplayed()
    composeTestRule.onNodeWithTag(OrganizerOverviewScreenTestTags.MENU_BUTTON).assertIsDisplayed()
  }

  @Test
  fun organizerEvent_unfinishedDeletionOffersOnlyToFinishItThenLeaves() {
    val event = createEvent(signIn())
    markAsPartlyDeleted(event)
    openOrganizerEvent(event)

    waitForNode(OrganizerOverviewScreenTestTags.FINISH_DELETION_BUTTON)
    // The menu shares the screen's ViewModel, so it goes with the Overview, bubble and all.
    composeTestRule.onNodeWithTag(OrganizerOverviewScreenTestTags.MENU_BUTTON).assertDoesNotExist()
    composeTestRule.onNodeWithTag(OrganizerOverviewScreenTestTags.SCREEN).assertDoesNotExist()
    // Nothing else of the event is reachable, but the top bar, which still leaves it.
    assertOnlyTheFinishPageIsShown()
    composeTestRule
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_BUTTON)
        .performClick()

    waitForNode(MyEventsTestTags.ORGANIZER_SCREEN)
    assertFalse(runBlocking { FirestoreEmulatorAdmin.documentExists("events/${event.id}") })
  }

  @Test
  fun organizerEvents_tappingAPartlyDeletedEventCardShowsOnlyTheFinishPage() {
    val event = createEvent(signIn())
    markAsPartlyDeleted(event)
    showSignedInApp(UserMode.ORGANIZER)

    openEvent(event)

    assertOnlyTheFinishPageIsShown()
  }

  @Test
  fun organizerEvent_titleSwitchingToAPartlyDeletedEventShowsOnlyTheFinishPage() {
    val organizer = signIn()
    val first = createEvent(organizer)
    val second = createEvent(organizer, title = "City marathon")
    markAsPartlyDeleted(second)
    showSignedInApp(UserMode.ORGANIZER)
    openEvent(first)
    waitForNode(OrganizerOverviewScreenTestTags.SCREEN)

    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE_BUTTON).performClick()
    waitForNode(EventSwitcherTestTags.event(second.id))
    composeTestRule.onNodeWithTag(EventSwitcherTestTags.event(second.id)).performClick()

    assertOnlyTheFinishPageIsShown()
    // The top bar still switches: the way out of an event whose deletion cannot be finished.
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE_BUTTON).assertIsDisplayed()
  }

  @Test
  fun notificationTarget_toAChannelOfAPartlyDeletedEvent_showsOnlyTheFinishPage() {
    tapNotificationOfAPartlyDeletedEvent { event ->
      NotificationTarget.Channel(
          event.id,
          event.title,
          UserMode.ORGANIZER,
          ChannelKind.GENERAL,
          teamId = null,
      )
    }

    // The chat may show for a moment, until the Overview says the deletion is unfinished.
    assertOnlyTheFinishPageIsShown()
    composeTestRule.onNodeWithTag(ChatTestTags.INPUT).assertDoesNotExist()
  }

  @Test
  fun notificationTarget_toTheRequestsOfAPartlyDeletedEvent_showsOnlyTheFinishPage() {
    tapNotificationOfAPartlyDeletedEvent { event ->
      NotificationTarget.Requests(event.id, event.title)
    }

    assertOnlyTheFinishPageIsShown()
    composeTestRule.onNodeWithTag(OrganizerTabs.People.testTag).assertDoesNotExist()
  }

  @Test
  fun organizerEvent_overviewOpensTheShiftsAndBackReturnsToIt() {
    val event = createEvent(signIn())
    openOrganizerEvent(event)
    waitForNode(OrganizerOverviewScreenTestTags.SHIFTS_BUTTON)

    composeTestRule.onNodeWithTag(OrganizerOverviewScreenTestTags.SHIFTS_BUTTON).performClick()

    // The event has no slot open yet, so the screen offers to open the first ones.
    waitForNode(ShiftsScreenTestTags.EMPTY)
    composeTestRule.onNodeWithTag(ShiftsScreenTestTags.EDIT).performClick()

    // Midnight of the last day the grid draws: the event ends on that day and lasts a day, so
    // that slot always runs during it and the rules accept it, even on a night the clocks go
    // back, when a day of event does not reach the next midnight. It is also the first row, on
    // screen whatever the phone's height, unlike the row of the hour the event starts at: a cell
    // clipped away cannot be tapped, and performScrollTo moves the grid's own sideways scroll
    // rather than the screen's vertical one.
    val day = event.endAt.minusNanos(1).atZone(ZoneId.systemDefault()).toLocalDate()
    val slot = ShiftGridTestTags.slot(day, 0)

    waitForNode(slot)
    val openSlots = {
      runBlocking { repositories.shiftRepository.getShifts(event.id) }.map { it.id }
    }

    composeTestRule.onNodeWithTag(slot).performClick()

    // Opened in Firestore, and the cell follows the listener without being asked again.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      openSlots() == listOf(slotOf(day, 0, ZoneId.systemDefault()).shiftId)
    }
    composeTestRule.onNodeWithTag(slot).assert(hasContentDescription(", open", substring = true))

    composeTestRule.onNodeWithTag(slot).performClick()

    // Closed again, in Firestore and in the grid.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) { openSlots().isEmpty() }
    composeTestRule.onNodeWithTag(slot).assert(hasContentDescription(", closed", substring = true))

    composeTestRule.onNodeWithTag(ShiftsScreenTestTags.DONE).performClick()
    pressBack()

    waitForNode(OrganizerOverviewScreenTestTags.SCREEN)
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals(event.title)
  }

  @Test
  fun organizerEvent_generateScheduleAcceptedReturnsToTheOverviewAndSaysSo() {
    val organizerAccount = googleCredential("Olga")
    val volunteerAccount = googleCredential("Vera")
    // Vera is accepted in the event's team, free for the whole event.
    val event = acceptedEvent(asManager = false, organizerAccount, volunteerAccount)
    val volunteer = signIn(volunteerAccount)
    signIn(organizerAccount)
    val mission = createMission(event, "Pick up the litter", teamIds.getValue(event.id))
    openOrganizerEvent(event)
    waitForNode(OrganizerOverviewScreenTestTags.GENERATE_SCHEDULE_BUTTON)

    composeTestRule
        .onNodeWithTag(OrganizerOverviewScreenTestTags.GENERATE_SCHEDULE_BUTTON)
        .performScrollTo()
        .performClick()

    // The proposal puts Vera on the mission; Accept saves it.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(AutoScheduleTestTags.proposedChip(mission.id, 0))
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    composeTestRule.onNodeWithTag(AutoScheduleTestTags.ACCEPT).performClick()

    // Back on the Overview, which says how many were assigned.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithText("Schedule saved: 1 new assignment")
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    composeTestRule.onNodeWithTag(AutoScheduleTestTags.SCREEN).assertDoesNotExist()
    val saved = runBlocking { repositories.missionRepository.getMission(event.id, mission.id) }
    assertEquals(listOf(volunteer.uid), saved?.assigneeIds)
  }

  @Test
  fun organizerEvent_generateScheduleCancelledReturnsToTheOverview() {
    val event = createEvent(signIn())
    openOrganizerEvent(event)
    waitForNode(OrganizerOverviewScreenTestTags.GENERATE_SCHEDULE_BUTTON)
    composeTestRule
        .onNodeWithTag(OrganizerOverviewScreenTestTags.GENERATE_SCHEDULE_BUTTON)
        .performScrollTo()
        .performClick()
    waitForNode(AutoScheduleTestTags.SCREEN)

    composeTestRule.onNodeWithTag(AutoScheduleTestTags.CANCEL).performClick()

    waitForNode(OrganizerOverviewScreenTestTags.GENERATE_SCHEDULE_BUTTON)
    composeTestRule.onNodeWithTag(AutoScheduleTestTags.SCREEN).assertDoesNotExist()
  }

  @Test
  fun organizerEvent_teamManagementListsTheTeamsTheEventAlreadyHas() {
    val event = createEvent(signIn())
    val bar = createTeam(event, "Bar")
    openOrganizerEvent(event)
    waitForNode(OrganizerOverviewScreenTestTags.MANAGE_TEAMS_BUTTON)

    composeTestRule
        .onNodeWithTag(OrganizerOverviewScreenTestTags.MANAGE_TEAMS_BUTTON)
        .performClick()

    waitForNode(TeamSetupScreenTestTags.savedTeam(bar.id))
  }

  @Test
  fun organizerEvent_overviewFiltersOnATeamAddedInManagement() {
    val event = createEvent(signIn())
    openOrganizerEvent(event)
    waitForNode(OrganizerOverviewScreenTestTags.MANAGE_TEAMS_BUTTON)
    composeTestRule
        .onNodeWithTag(OrganizerOverviewScreenTestTags.MANAGE_TEAMS_BUTTON)
        .performClick()
    // The event already has a team, so the step lists it rather than opening a form of its own.
    waitForNode(TeamSetupScreenTestTags.ADD_ANOTHER_BUTTON)
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.ADD_ANOTHER_BUTTON).performClick()
    waitForNode(TeamSetupScreenTestTags.ACTIVE_FORM)

    val teamId = createTeamInSetup(event, "Logistics")
    // Done returns to the Overview, which reloads and offers the new team as a filter.
    composeTestRule.onNodeWithTag(TeamSetupScreenTestTags.PROCEED_BUTTON).performClick()

    waitForNode(OrganizerOverviewScreenTestTags.SCREEN)
    composeTestRule.onNodeWithTag(TeamFilterMenuTestTags.MENU).performClick()
    waitForNode(OrganizerOverviewScreenTestTags.teamChip(teamId))
  }

  /**
   * An organizer creates an event and two teams through the real forms, then a volunteer finds the
   * event by its code and applies to one of those very teams. The other tests take one side at a
   * time, over teams seeded by hand; this is the one that shows the two halves meet.
   */
  @Test
  fun teamsCreatedByTheOrganizer_areTheOnesAVolunteerAppliesTo() {
    val navController = signInAndShowApp(name = "Olga")
    val organizer = checkNotNull(repositories.authRepository.currentUser())

    // ── The organizer creates the event, then its teams, through the forms ──
    composeTestRule.runOnUiThread { NavigationActions(navController).enterApp(Organizer) }
    composeTestRule.onNodeWithTag(MyEventsTestTags.CREATE_EVENT_BUTTON).performClick()
    val event = submitValidEventForm(organizer, teams = listOf("Logistics", "Bar"))

    // Both teams belong to this event, and nothing created a third.
    val teams = runBlocking { repositories.teamRepository.getTeamsByEvent(event.id) }
    assertEquals(setOf("Logistics", "Bar"), teams.map { it.name }.toSet())
    assertEquals(listOf(event.id, event.id), teams.map { it.eventId })
    val logistics = teams.single { it.name == "Logistics" }.id
    val bar = teams.single { it.name == "Bar" }.id

    composeTestRule.onNodeWithTag(JoinCodeCardTestTags.CODE).assertTextEquals(event.joinCode)

    // ── A volunteer takes over the session and applies with that code ──
    val volunteer = signIn()
    composeTestRule.waitForIdle()
    composeTestRule.runOnUiThread { NavigationActions(navController).enterApp(Volunteer) }
    waitForNode(MyEventsTestTags.STAFF_SCREEN)

    composeTestRule.onNodeWithTag(MyEventsTestTags.SCAN_QR_BUTTON).performClick()
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD)
        .performTextInput(event.joinCode)
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.FIND_BUTTON).performClick()

    // Both teams the organizer just made are offered, and neither belongs to another event.
    waitForNode(JoinEventScreenTestTags.NEXT_BUTTON)
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).performClick()
    waitForNode(JoinEventScreenTestTags.teamOption(logistics))
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.teamOption(bar)).assertExists()

    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.teamOption(bar))
        .performScrollTo()
        .performClick()
    // The event was created with the slot of its start open (#1157): it is picked on the last step.
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.NEXT_BUTTON).performClick()
    val slot = ShiftGridTestTags.slot(LocalDate.of(2099, 7, 21), 14)
    waitForNode(slot)
    composeTestRule.onNodeWithTag(ShiftGridTestTags.GRID).performScrollTo()
    composeTestRule.onNodeWithTag(slot).performClick()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).assertIsEnabled()
    composeTestRule.onNodeWithTag(JoinEventScreenTestTags.APPLY_BUTTON).performClick()
    waitForRequestSent(event.title)

    // Deleted before its event, as Firestore does not cascade the deletion.
    createdPaths.add(0, "events/${event.id}/membershipRequests/${volunteer.uid}")
    // Found under this event, so the request hangs where it belongs; the event is its path, not
    // one of its fields.
    val request = runBlocking {
      repositories.membershipRequestRepository.getMembershipRequest(event.id, volunteer.uid)
    }
    assertEquals(bar, request?.teamId)
    assertEquals(volunteer.uid, request?.userId)
    assertEquals(MembershipRequestStatus.PENDING, request?.status)
  }

  @Test
  fun eventsLists_showTheInitialOfTheSignedInUser() {
    val navController = signInAndShowApp(name = "grace")

    composeTestRule.onNodeWithTag(MyEventsTestTags.AVATAR).assertTextEquals("G")
    composeTestRule.runOnUiThread { NavigationActions(navController).enterApp(Organizer) }
    waitForNode(MyEventsTestTags.ORGANIZER_SCREEN)
    composeTestRule.onNodeWithTag(MyEventsTestTags.AVATAR).assertTextEquals("G")
  }

  @Test
  fun volunteerEvent_opensOnOverviewAndReachesEveryTab() {
    val nav = setAppAndGetNavigation()

    composeTestRule.runOnUiThread { nav.enterEvent(VolunteerEvent("event-1", EVENT_TITLE)) }

    assertTabsReachable(VolunteerTabs)
    pressBack()
    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertIsDisplayed()
  }

  @Test
  fun volunteerOverview_showsTheNowCard() {
    val event = acceptedEvent(asManager = false)
    showApp()

    openEvent(event)

    waitForNode(NowCardTestTags.CARD)
    composeTestRule.onNodeWithTag(NowCardTestTags.CARD).assertIsDisplayed()
  }

  @Test
  fun volunteerOverview_showsTheMissionsAssignedToTheVolunteer() {
    val organizerAccount = googleCredential("Olga")
    val volunteerAccount = googleCredential("Vera")
    val event = acceptedEvent(asManager = false, organizerAccount, volunteerAccount)
    val volunteer = signIn(volunteerAccount)
    signIn(organizerAccount)
    val mission = runBlocking {
      repositories.missionRepository
          .createMission(
              Mission(
                  eventId = event.id,
                  title = "Pick up the litter",
                  description = "Along the shore.",
                  teamId = teamIds.getValue(event.id),
                  volunteersNeeded = 1,
                  startAt = event.startAt,
                  endAt = event.startAt.plus(Duration.ofHours(1)),
                  assigneeIds = listOf(volunteer.uid),
                  createdAt = Instant.now(),
              )
          )
          .value
    }
    // Deleted before its event, as Firestore does not cascade the deletion.
    createdPaths.add(0, "events/${event.id}/missions/${mission.id}")
    signIn(volunteerAccount)
    showApp()

    openEvent(event)

    waitForNode(PlanningTestTags.mission(mission.id))
    // Under the now card, the location gate and the day strip: below the fold on a small screen.
    composeTestRule.onNodeWithText("Pick up the litter").performScrollTo().assertIsDisplayed()
  }

  @Test
  fun viewOnMap_onTheNowCard_opensTheMapOnTheMission() {
    // Near the start of an event day (DAY_STARTS_AT_HOUR), the mission falls on the next day and
    // the card has nothing to show for it.
    assumeFalse(LocalTime.now() in LocalTime.of(3, 30)..LocalTime.of(4, 0))
    val organizerAccount = googleCredential("Olga")
    val volunteerAccount = googleCredential("Vera")
    val event = acceptedEvent(asManager = false, organizerAccount, volunteerAccount, running = true)
    val volunteer = signIn(volunteerAccount)
    signIn(organizerAccount)
    // Starting soon, within the running event, so the card offers to show it on the map.
    val startAt = Instant.now().plus(Duration.ofMinutes(20))
    val mission = runBlocking {
      repositories.missionRepository
          .createMission(
              Mission(
                  eventId = event.id,
                  title = "Pick up the litter",
                  description = "Along the shore.",
                  teamId = teamIds.getValue(event.id),
                  volunteersNeeded = 1,
                  startAt = startAt,
                  endAt = startAt.plus(Duration.ofMinutes(30)),
                  location = MissionLocation("Beach", GeoPosition(46.51, 6.63)),
                  assigneeIds = listOf(volunteer.uid),
                  createdAt = Instant.now(),
              )
          )
          .value
    }
    // Deleted before its event, as Firestore does not cascade the deletion.
    createdPaths.add(0, "events/${event.id}/missions/${mission.id}")
    signIn(volunteerAccount)
    showApp()
    openEvent(event)
    waitForNode(NowCardTestTags.ACTION)

    composeTestRule.onNodeWithTag(NowCardTestTags.ACTION).performClick()

    waitForNode(MissionSheetTestTags.SHEET)
    composeTestRule
        .onNode(
            hasText("Pick up the litter") and
                hasAnyAncestor(hasTestTag(MissionSheetTestTags.SHEET)),
            useUnmergedTree = true,
        )
        .assertIsDisplayed()
  }

  @Test
  fun contactOnAPersonsCard_opensTheChannelOfTheirTeam() {
    val organizerAccount = googleCredential("Olga")
    val volunteerAccount = googleCredential("Vera")
    val event = acceptedEvent(asManager = false, organizerAccount, volunteerAccount, running = true)
    val volunteer = checkNotNull(repositories.authRepository.currentUser())
    val teamId = teamIds.getValue(event.id)
    runBlocking {
      repositories.userRepository.getOrCreateUser(
          volunteer.uid,
          "Vera",
          volunteer.email ?: "vera@example.com",
          CURRENT_TERMS_VERSION,
      )
      // The rules take a position only from a volunteer who consents to share it.
      repositories.userRepository.setLocationSharing(volunteer.uid, true, emptyList())
      repositories.liveLocationRepository.shareLocation(
          event.id,
          teamId,
          GeoPosition(46.51, 6.63),
          Instant.now(),
      )
    }
    // Children first, so tearDown deletes them before the event and the profile they belong to.
    createdPaths.add(0, "events/${event.id}/teams/$teamId/liveLocations/${volunteer.uid}")
    createdPaths.add(0, "users/${volunteer.uid}")
    createdPaths.add(0, "publicProfiles/${volunteer.uid}")
    signIn(organizerAccount)
    val navController = showSignedInApp(UserMode.ORGANIZER)
    composeTestRule.runOnUiThread {
      NavigationActions(navController).enterEvent(OrganizerEvent(event.id, event.title))
    }
    waitForNode(OrganizerTabs.Map.testTag)
    composeTestRule.onNodeWithTag(OrganizerTabs.Map.testTag).performClick()
    waitForNode(ShifterMapTestTags.MAP)
    // A dot is drawn by Google Maps, out of reach of the Compose tests: the tab's own ViewModel
    // opens the card, as a tap on the dot does.
    lateinit var map: MapViewModel
    composeTestRule.runOnUiThread {
      map =
          ViewModelProvider(navController.getBackStackEntry<OrganizerEventScreen.Tabs>())[
              MapViewModel::class.java]
    }
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      map.people.value.any { it.userId == volunteer.uid }
    }
    composeTestRule.runOnUiThread { map.selectPerson(volunteer.uid) }
    waitForNode(PersonSheetTestTags.CONTACT)

    composeTestRule.onNodeWithTag(PersonSheetTestTags.CONTACT).performClick()

    // The route has no name: the bar shows the team's once read.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodes(hasTestTag(NavigationTestTags.TOP_BAR_TITLE) and hasText("Litter pickers"))
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    composeTestRule.onNodeWithTag(ChatTestTags.INPUT).assertIsDisplayed()
  }

  @Test
  fun tellYourManager_afterTheGeneralChannelWasOpened_opensTheChannelOfTheTeam() {
    // Near the start of an event day (DAY_STARTS_AT_HOUR), the mission falls on the day before.
    assumeFalse(LocalTime.now() in LocalTime.of(4, 0)..LocalTime.of(4, 30))
    val organizerAccount = googleCredential("Olga")
    val volunteerAccount = googleCredential("Vera")
    val event = acceptedEvent(asManager = false, organizerAccount, volunteerAccount, running = true)
    val volunteer = signIn(volunteerAccount)
    signIn(organizerAccount)
    // Started without the volunteer checked in, so the card tells them to warn their manager.
    val startAt = Instant.now().minus(Duration.ofMinutes(10))
    val mission = runBlocking {
      repositories.missionRepository
          .createMission(
              Mission(
                  eventId = event.id,
                  title = "Pick up the litter",
                  description = "",
                  teamId = teamIds.getValue(event.id),
                  volunteersNeeded = 1,
                  startAt = startAt,
                  endAt = startAt.plus(Duration.ofHours(1)),
                  assigneeIds = listOf(volunteer.uid),
                  createdAt = Instant.now(),
              )
          )
          .value
    }
    // Deleted before its event, as Firestore does not cascade the deletion.
    createdPaths.add(0, "events/${event.id}/missions/${mission.id}")
    signIn(volunteerAccount)
    val nav = NavigationActions(showSignedInApp())
    openEvent(event)
    // The general channel is opened first, as it was when the bug sent messages there.
    waitForNode(NavigationTestTags.CHAT_TAB)
    composeTestRule.onNodeWithTag(NavigationTestTags.CHAT_TAB).performClick()
    waitForNode(ChatChannelsTestTags.GENERAL)
    composeTestRule.onNodeWithTag(ChatChannelsTestTags.GENERAL).performClick()
    waitForNode(ChatTestTags.INPUT)
    // A channel has no tab bar: the Overview is opened by the navigation, which closes the
    // channel.
    composeTestRule.runOnUiThread { nav.switchTab(VolunteerTabs.Overview) }
    waitForNode(NowCardTestTags.ACTION)

    composeTestRule.onNodeWithTag(NowCardTestTags.ACTION).performClick()

    // The route has no name: the bar shows the team's once read.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodes(hasTestTag(NavigationTestTags.TOP_BAR_TITLE) and hasText("Litter pickers"))
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    composeTestRule.onNodeWithTag(ChatTestTags.INPUT).performTextInput("Running late")
    composeTestRule.onNodeWithTag(ChatTestTags.SEND_BUTTON).performClick()
    val teamChannel = ChatChannelId.Team(event.id, teamIds.getValue(event.id))
    composeTestRule.waitUntil(TIMEOUT_MILLIS) { texts(teamChannel) == listOf("Running late") }
    assertEquals(emptyList<String>(), texts(ChatChannelId.General(event.id)))
    // Back leads to the channels, not to the general channel left open.
    pressBack()
    waitForNode(ChatChannelsTestTags.GENERAL)
    composeTestRule.onNodeWithTag(ChatTestTags.INPUT).assertDoesNotExist()
  }

  @Test
  fun organizerEvent_opensOnOverviewAndReachesEveryTab() {
    val nav = setAppAndGetNavigation(UserMode.ORGANIZER)

    composeTestRule.runOnUiThread { nav.enterEvent(OrganizerEvent("event-1", EVENT_TITLE)) }

    assertTabsReachable(OrganizerTabs)
    pressBack()
    composeTestRule.onNodeWithTag(MyEventsTestTags.ORGANIZER_SCREEN).assertIsDisplayed()
  }

  @Test
  fun organizerEvent_swipingMovesBetweenTheTabs() {
    val nav = setAppAndGetNavigation(UserMode.ORGANIZER)
    composeTestRule.runOnUiThread { nav.enterEvent(OrganizerEvent("event-1", EVENT_TITLE)) }
    // Swiped from People, whose content scrolls only vertically, unlike the Overview's rows.
    composeTestRule.onNodeWithTag(OrganizerTabs.People.testTag).performClick()
    assertPeopleScreenShown()

    swipeTabs(left = false)
    assertEventTabSelected(OrganizerTabs.Overview)

    composeTestRule.onNodeWithTag(OrganizerTabs.People.testTag).performClick()
    swipeTabs(left = true)
    assertTabShown(OrganizerTabs.Map)
  }

  @Test
  fun volunteerEvent_onTheMap_aSwipePansTheMapWithoutChangingTab() {
    val nav = setAppAndGetNavigation()
    composeTestRule.runOnUiThread { nav.enterEvent(VolunteerEvent("event-1", EVENT_TITLE)) }
    composeTestRule.onNodeWithTag(VolunteerTabs.Map.testTag).performClick()
    assertTabShown(VolunteerTabs.Map)

    swipeTabs(left = true)
    assertTabShown(VolunteerTabs.Map)

    swipeTabs(left = false)
    assertTabShown(VolunteerTabs.Map)
  }

  /** Swipes the pager of the event's tabs to the [left], or to the right. */
  private fun swipeTabs(left: Boolean) {
    composeTestRule.onNodeWithTag(NavigationTestTags.EVENT_TABS).performTouchInput {
      if (left) swipeLeft() else swipeRight()
    }
    composeTestRule.waitForIdle()
  }

  /**
   * The hand-off of the location provider in ShifterNavHost (#442): the volunteer's map follows the
   * user's GPS. Each map is unit tested, but if the provider stopped being passed on, the dot would
   * simply never show. The dot is drawn inside the native map, out of reach of Compose tests, so
   * the GPS being followed is what is checked.
   */
  @Test
  fun volunteerMap_followsTheUsersPosition() {
    val location =
        openMapWithAKnownPosition(
            signIn(),
            UserMode.VOLUNTEER,
            VolunteerEvent("event-1", EVENT_TITLE),
            VolunteerTabs.Map,
        )

    composeTestRule.waitUntil(TIMEOUT_MILLIS) { location.activeCollectors > 0 }
  }

  /**
   * The hand-off of the location status to the map (#653): a volunteer or a manager, who share the
   * same tabs, is asked for the location on the Map tab until they grant it. The map is unit tested
   * with a status, but nothing else fails if the screen stopped passing the ViewModel's one on.
   */
  @Test
  fun volunteerMap_withoutLocationAccess_asksForIt() {
    openMapWithAKnownPosition(
        signIn(),
        UserMode.VOLUNTEER,
        VolunteerEvent("event-1", EVENT_TITLE),
        VolunteerTabs.Map,
        status = LocationStatus.DENIED,
    )

    waitForNode(MapScreenTestTags.LOCATION_GATE)
  }

  /** The organizer's map is given the location provider too, to show them where they are (#655). */
  @Test
  fun organizerMap_followsTheUsersPosition() {
    val location =
        openMapWithAKnownPosition(
            signIn(),
            UserMode.ORGANIZER,
            OrganizerEvent("event-1", EVENT_TITLE),
            OrganizerTabs.Map,
        )

    composeTestRule.waitUntil(TIMEOUT_MILLIS) { location.activeCollectors > 0 }
  }

  /** Without the location, the organizer is asked for it on their map too (#655). */
  @Test
  fun organizerMap_withoutLocationAccess_asksForIt() {
    openMapWithAKnownPosition(
        signIn(),
        UserMode.ORGANIZER,
        OrganizerEvent("event-1", EVENT_TITLE),
        OrganizerTabs.Map,
        status = LocationStatus.DENIED,
    )

    waitForNode(MapScreenTestTags.LOCATION_GATE)
  }

  /**
   * Once their event is loaded, the organizer's map offers to center on their position, which only
   * shows when the map knows where they are. The event has only its address, as the ones created in
   * the app, so the map opens on its located mission.
   */
  @Test
  fun organizerMap_showsTheCenterOnYourPositionButton() {
    val organizer = signIn()
    val event = createEvent(organizer)
    createMission(
        event,
        "Pick up the litter",
        teamIds.getValue(event.id),
        location = MissionLocation("Beach", GeoPosition(46.5167, 6.5953)),
    )
    openMapWithAKnownPosition(
        organizer,
        UserMode.ORGANIZER,
        OrganizerEvent(event.id, event.title),
        OrganizerTabs.Map,
    )

    waitForNode(MapScreenTestTags.CENTER_ON_ME_BUTTON)
    composeTestRule.onNodeWithTag(MapScreenTestTags.CENTER_ON_ME_BUTTON).assertIsDisplayed()
  }

  @Test
  fun organizerSharing_showsTheCodeOfTheEventAndSharesIt() {
    val organizer = signIn()
    val event = createEvent(organizer)
    val shared = mutableListOf<Pair<String, String>>()
    val nav =
        NavigationActions(
            showSignedInApp(
                UserMode.ORGANIZER,
                object : EventSharer {
                  override fun share(eventTitle: String, joinCode: String) {
                    shared += eventTitle to joinCode
                  }

                  override suspend fun shareImage(eventTitle: String, joinCode: String) = Unit
                },
            )
        )
    composeTestRule.runOnUiThread { nav.enterEvent(OrganizerEvent(event.id, event.title)) }

    composeTestRule.onNodeWithTag(OrganizerTabs.Sharing.testTag).performClick()

    waitForNode(SharingScreenTestTags.QR_CODE)
    composeTestRule.onNodeWithTag(SharingScreenTestTags.JOIN_CODE).assertTextEquals(event.joinCode)
    composeTestRule
        .onNodeWithTag(SharingScreenTestTags.SHARE_BUTTON)
        .performScrollTo()
        .performClick()
    assertEquals(listOf(event.title to event.joinCode), shared)
  }

  @Test
  fun volunteerEvent_hasNoSharingTab() {
    val nav = setAppAndGetNavigation()

    composeTestRule.runOnUiThread { nav.enterEvent(VolunteerEvent("event-1", EVENT_TITLE)) }

    composeTestRule.onNodeWithTag(NavigationTestTags.BOTTOM_NAVIGATION_MENU).assertIsDisplayed()
    composeTestRule.onNodeWithTag(NavigationTestTags.SHARING_TAB).assertDoesNotExist()
  }

  @Test
  fun organizerEvent_backButtonOnEveryTab_returnsToTheEvents() {
    val nav = setAppAndGetNavigation(UserMode.ORGANIZER)

    assertBackButtonLeavesEveryTab(
        nav,
        OrganizerEvent("event-1", EVENT_TITLE),
        MyEventsTestTags.ORGANIZER_SCREEN,
    )
  }

  @Test
  fun volunteerEvent_backButtonOnEveryTab_returnsToTheEvents() {
    val nav = setAppAndGetNavigation()

    assertBackButtonLeavesEveryTab(
        nav,
        VolunteerEvent("event-1", EVENT_TITLE),
        MyEventsTestTags.STAFF_SCREEN,
    )
  }

  @Test
  fun volunteerEvent_swipedFarOnTheOverview_returnsToTheEvents() {
    val nav = setAppAndGetNavigation()
    composeTestRule.runOnUiThread { nav.enterEvent(VolunteerEvent("event-1", EVENT_TITLE)) }
    assertEventTabSelected(VolunteerTabs.Overview)

    swipeEventRight(fraction = 0.8f)

    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertIsDisplayed()
  }

  @Test
  fun organizerEvent_swipedALittleOnTheOverview_staysOnIt() {
    val nav = setAppAndGetNavigation(UserMode.ORGANIZER)
    composeTestRule.runOnUiThread { nav.enterEvent(OrganizerEvent("event-1", EVENT_TITLE)) }

    swipeEventRight(fraction = 0.3f)

    assertEventTabSelected(OrganizerTabs.Overview)
    composeTestRule.onNodeWithTag(MyEventsTestTags.ORGANIZER_SCREEN).assertDoesNotExist()
  }

  @Test
  fun organizerEvent_addMissionOpensTheFormAndBackReturns() {
    val nav = setAppAndGetNavigation(UserMode.ORGANIZER)
    composeTestRule.runOnUiThread { nav.enterEvent(OrganizerEvent("event-1", EVENT_TITLE)) }

    composeTestRule.onNodeWithTag(OrganizerOverviewScreenTestTags.ADD_MISSION_BUTTON).performClick()
    composeTestRule.onNodeWithTag(AddMissionScreenTestTags.TITLE_FIELD).assertIsDisplayed()

    composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals(EVENT_TITLE)
  }

  @Test
  fun addMission_savesTheMissionInTheEventAndReturnsToTheOverview() {
    // The form is only shown to the organizer, so the app keeps their session.
    val event = createEvent(signIn())
    showSignedInApp(UserMode.ORGANIZER)
    waitForNode(MyEventsTestTags.eventCard(event.id))
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard(event.id)).performClick()
    composeTestRule.onNodeWithTag(OrganizerOverviewScreenTestTags.ADD_MISSION_BUTTON).performClick()
    // The form reads the event it adds the mission to.
    waitForNode(AddMissionScreenTestTags.EVENT_TITLE)
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.EVENT_TITLE)
        .assertTextContains(event.title)

    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.TITLE_FIELD)
        .performTextInput("Sort the litter")
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.DESCRIPTION_FIELD)
        .performTextInput("Separate glass and plastic")
    // The event's team is offered, as the form loads it from the team repository.
    val teamId = teamIds.getValue(event.id)
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.teamChip(teamId))
        .performScrollTo()
        .performClick()
    // The start picker opens on the event's start; the end one is moved an hour later.
    val start = event.startAt.atZone(ZoneId.systemDefault()).toLocalTime()
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.START_FIELD)
        .performScrollTo()
        .performClick()
    composeTestRule.onNodeWithTag(AddMissionScreenTestTags.PICKER_CONFIRM).performClick()
    composeTestRule.onNodeWithTag(AddMissionScreenTestTags.END_FIELD).performClick()
    composeTestRule.onNodeWithContentDescription(dialHour(start.hour + 1)).performClick()
    composeTestRule.onNodeWithTag(AddMissionScreenTestTags.PICKER_CONFIRM).performClick()
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.SUBMIT_BUTTON)
        .performScrollTo()
        .performClick()

    // The form has a title of its own, so wait for the Overview before reading the title.
    waitForNode(OrganizerOverviewScreenTestTags.SCREEN)
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals(event.title)
    val mission = runBlocking {
      repositories.missionRepository.getMissionsByEvent(event.id).single()
    }
    // Deleted before its event, as Firestore does not cascade the deletion.
    createdPaths.add(0, "events/${event.id}/missions/${mission.id}")
    assertEquals("Sort the litter", mission.title)
    assertEquals(teamId, mission.teamId)
    assertEquals(event.startAt, mission.startAt)
    assertEquals(mission.startAt.plus(Duration.ofHours(1)), mission.endAt)
  }

  @Test
  fun organizerEvent_peopleTabOpensThePeopleScreenAndBackReturns() {
    val nav = setAppAndGetNavigation(UserMode.ORGANIZER)
    composeTestRule.runOnUiThread { nav.enterEvent(OrganizerEvent("event-1", EVENT_TITLE)) }

    composeTestRule.onNodeWithTag(OrganizerTabs.People.testTag).performClick()
    assertPeopleScreenShown()

    // The event's bar, around the screen, leads to the other tabs.
    composeTestRule.onNodeWithTag(OrganizerTabs.Overview.testTag).performClick()
    composeTestRule.onNodeWithTag(OrganizerTabs.Overview.testTag).assertIsSelected()
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals(EVENT_TITLE)

    composeTestRule.onNodeWithTag(OrganizerTabs.People.testTag).performClick()
    pressBack()
    composeTestRule.onNodeWithTag(MyEventsTestTags.ORGANIZER_SCREEN).assertIsDisplayed()
  }

  @Test
  fun pendingWrites_showAboveTheBarOfEveryTabUntilSent() {
    val organizer = signIn()
    val event = createEvent(organizer)
    saveMode(organizer.uid, UserMode.ORGANIZER)
    val sent = CompletableDeferred<Boolean>()
    val asked = AtomicInteger()
    val waitingRepositories =
        repositories.copy(
            // Changes wait until the test says they are sent.
            pendingWrites =
                PendingWrites {
                  asked.incrementAndGet()
                  sent.await()
                }
        )
    lateinit var navController: NavHostController
    composeTestRule.setContent {
      navController = rememberNavController()
      ShifterTheme {
        ShifterNavHost(
            isSignedIn = true,
            repositories = waitingRepositories,
            tutorialProgress = tutorialProgress,
            navController = navController,
        )
      }
    }
    waitForNode(MyEventsTestTags.ORGANIZER_SCREEN)
    composeTestRule.waitForIdle()
    assertEquals("nothing is asked off an event's tabs", 0, asked.get())
    composeTestRule.runOnUiThread {
      NavigationActions(navController).enterEvent(OrganizerEvent(event.id, event.title))
    }

    waitForNode(PendingWritesTestTags.PILL)
    composeTestRule.onNodeWithTag(OrganizerTabs.People.testTag).performClick()
    composeTestRule.onNodeWithTag(PendingWritesTestTags.PILL).assertIsDisplayed()

    sent.complete(true)
    val sentText = composeTestRule.activity.getString(R.string.pending_writes_sent)
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodesWithText(sentText).fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodesWithTag(PendingWritesTestTags.PILL).fetchSemanticsNodes().isEmpty()
    }
  }

  @Test
  fun organizerPeople_reopeningTheTabKeepsTheListWithoutASpinner() {
    val organizer = signIn()
    val event = createEvent(organizer)
    saveMode(organizer.uid, UserMode.ORGANIZER)
    val holdReads = AtomicBoolean(false)
    val reloadStarted = CompletableDeferred<Unit>()
    val reload = CompletableDeferred<Unit>()
    val requestRepository = repositories.membershipRequestRepository
    val heldRepositories =
        RepositoryProvider(
            authRepository = repositories.authRepository,
            eventRepository = repositories.eventRepository,
            userRepository = repositories.userRepository,
            membershipRequestRepository =
                object : MembershipRequestRepository by requestRepository {
                  override fun observeMembershipRequestsByEId(
                      eventId: String
                  ): Flow<List<MembershipRequest>> = flow {
                    if (holdReads.get()) {
                      reloadStarted.complete(Unit)
                      reload.await()
                    }
                    emitAll(requestRepository.observeMembershipRequestsByEId(eventId))
                  }
                },
            missionRepository = repositories.missionRepository,
            teamRepository = repositories.teamRepository,
            checkInRepository = repositories.checkInRepository,
            chatRepository = repositories.chatRepository,
            liveLocationRepository = repositories.liveLocationRepository,
            notificationInbox = repositories.notificationInbox,
            shiftRepository = repositories.shiftRepository,
            blockRepository = repositories.blockRepository,
            reportRepository = repositories.reportRepository,
            readMarkerRepository = repositories.readMarkerRepository,
            accountLocalData = repositories.accountLocalData,
            eventCoverRepository = repositories.eventCoverRepository,
            syncTimeRepository = repositories.syncTimeRepository,
            themeRepository = repositories.themeRepository,
            assigneeCandidates = repositories.assigneeCandidates,
        )
    lateinit var navController: NavHostController
    composeTestRule.setContent {
      navController = rememberNavController()
      ShifterTheme {
        ShifterNavHost(
            isSignedIn = true,
            repositories = heldRepositories,
            tutorialProgress = tutorialProgress,
            navController = navController,
        )
      }
    }
    waitForNode(MyEventsTestTags.ORGANIZER_SCREEN)
    composeTestRule.runOnUiThread {
      NavigationActions(navController).enterEvent(OrganizerEvent(event.id, event.title))
    }
    composeTestRule.onNodeWithTag(OrganizerTabs.People.testTag).performClick()
    val teamBar = ParticipantsListTestTags.teamBar(teamIds.getValue(event.id))
    waitForNode(teamBar)

    holdReads.set(true)
    composeTestRule.onNodeWithTag(OrganizerTabs.Overview.testTag).performClick()
    composeTestRule.onNodeWithTag(OrganizerTabs.People.testTag).performClick()

    // The reload is held: the list on screen can only be the one kept from the first visit.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) { reloadStarted.isCompleted }
    composeTestRule.onNodeWithTag(teamBar).assertIsDisplayed()
    composeTestRule.onNodeWithTag(ParticipantsListTestTags.LOADING).assertDoesNotExist()
    reload.complete(Unit)
  }

  @Test
  fun organizerPeople_acceptingARequestShowsTheVolunteerUnderTheirTeam() {
    val organizerAccount = googleCredential()
    val organizer = signIn(organizerAccount)
    val event = createEvent(organizer)
    val volunteer = signIn()
    applyTo(event, volunteer)
    // Created by the acceptance, and deleted before the event like the request.
    createdPaths.add(0, "eventParticipants/${event.id}")
    signIn(organizerAccount)
    val navController = showSignedInApp(UserMode.ORGANIZER)
    composeTestRule.runOnUiThread {
      NavigationActions(navController).enterEvent(OrganizerEvent(event.id, event.title))
    }
    composeTestRule.onNodeWithTag(OrganizerTabs.People.testTag).performClick()

    composeTestRule.onNodeWithText("Requests").performClick()
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(MembershipRequestsTestTags.acceptButton(volunteer.uid))
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    composeTestRule
        .onNodeWithTag(MembershipRequestsTestTags.acceptButton(volunteer.uid))
        .performClick()
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodesWithText("Accepted").fetchSemanticsNodes().isNotEmpty()
    }

    // Coming back to the participants reloads them, with the volunteer just accepted.
    composeTestRule.onNodeWithText("Participants").performClick()
    waitForNode(ParticipantsListTestTags.participantCard(volunteer.uid))
    composeTestRule
        .onNodeWithTag(ParticipantsListTestTags.teamBar(teamIds.getValue(event.id)))
        .assertTextContains("· 1", substring = true)
  }

  @Test
  fun staffEvents_showTheAppliedEventAndWithdrawRemovesIt() {
    val organizer = signIn()
    val event = createEvent(organizer)
    val volunteer = signIn()
    applyTo(event, volunteer)
    showSignedInApp()

    waitForNode(MyEventsTestTags.eventCard(event.id))
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventAction(event.id)).performClick()
    composeTestRule.onNodeWithTag(WithdrawDialogTestTags.CONFIRM_BUTTON).performClick()

    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(MyEventsTestTags.eventCard(event.id))
          .fetchSemanticsNodes()
          .isEmpty()
    }
    val requests = runBlocking {
      repositories.membershipRequestRepository.getMembershipRequestsByUId(volunteer.uid)
    }
    assertTrue(requests.isEmpty())
  }

  @Test
  fun volunteerEvent_asAManager_opensTheAttendanceOfTheirTeam() {
    val event = acceptedEvent(asManager = true)
    showApp()

    openEvent(event)

    // The manager watches the live attendance of the missions of the team they were given.
    waitForNode(ManagerOverviewTestTags.SCREEN)
    // The mission form is theirs: the subtitle is the organizer's, who is shown no now card.
    composeTestRule.onNodeWithTag(ManagerOverviewTestTags.ADD_MISSION_BUTTON).assertIsDisplayed()
    // The tabs of the event are still the navigation's, under the screen.
    composeTestRule.onNodeWithTag(NavigationTestTags.BOTTOM_NAVIGATION_MENU).assertIsDisplayed()
  }

  /**
   * A manager can be assigned to missions too, and is checked in to them like a volunteer (#319).
   */
  @Test
  fun volunteerEvent_asAManagerAssignedToAMission_asksForTheLocationAboveTheAttendance() {
    val organizerAccount = googleCredential("Olga")
    val managerAccount = googleCredential("Vera")
    val event = acceptedEvent(asManager = true, organizerAccount, managerAccount, running = true)
    val manager = signIn(managerAccount)
    signIn(organizerAccount)
    val startAt = Instant.now().minus(Duration.ofMinutes(10))
    val mission = runBlocking {
      repositories.missionRepository
          .createMission(
              Mission(
                  eventId = event.id,
                  title = "Welcome desk",
                  description = "",
                  teamId = teamIds.getValue(event.id),
                  volunteersNeeded = 1,
                  startAt = startAt,
                  endAt = startAt.plus(Duration.ofHours(1)),
                  location = MissionLocation("Beach", GENEVA),
                  assigneeIds = listOf(manager.uid),
                  createdAt = Instant.now(),
              )
          )
          .value
    }
    // Deleted before its event, as Firestore does not cascade the deletion.
    createdPaths.add(0, "events/${event.id}/missions/${mission.id}")
    signIn(managerAccount)
    saveMode(manager.uid, UserMode.VOLUNTEER)
    composeTestRule.setContent {
      ShifterTheme {
        ShifterNavHost(
            isSignedIn = true,
            repositories = repositories,
            tutorialProgress = tutorialProgress,
            locationProvider = FakeLocationProvider(LocationStatus.DENIED),
        )
      }
    }

    openEvent(event)

    waitForNode(VolunteerOverviewTestTags.LOCATION_GATE)
    val gate =
        composeTestRule
            .onNodeWithTag(VolunteerOverviewTestTags.LOCATION_GATE)
            .assertIsDisplayed()
            .getBoundsInRoot()
    val attendance =
        composeTestRule
            .onNodeWithTag(ManagerOverviewTestTags.SCREEN)
            .assertIsDisplayed()
            .getBoundsInRoot()
    assertTrue(gate.bottom <= attendance.top)
  }

  @Test
  fun volunteerEvent_asAManager_addMissionOpensTheFormAndBackReturns() {
    val event = acceptedEvent(asManager = true)
    showApp()
    openEvent(event)
    waitForNode(ManagerOverviewTestTags.ADD_MISSION_BUTTON)

    composeTestRule.onNodeWithTag(ManagerOverviewTestTags.ADD_MISSION_BUTTON).performClick()
    waitForNode(AddMissionScreenTestTags.EVENT_TITLE)
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.EVENT_TITLE)
        .assertTextContains(event.title)

    composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()
    waitForNode(ManagerOverviewTestTags.SCREEN)
  }

  @Test
  fun volunteerEvent_asAManager_savedMissionShowsInTheOverview() {
    val event = acceptedEvent(asManager = true)
    showApp()
    openEvent(event)
    waitForNode(ManagerOverviewTestTags.ADD_MISSION_BUTTON)
    composeTestRule.onNodeWithTag(ManagerOverviewTestTags.ADD_MISSION_BUTTON).performClick()
    waitForNode(AddMissionScreenTestTags.EVENT_TITLE)

    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.TITLE_FIELD)
        .performTextInput("Sort the litter")
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.DESCRIPTION_FIELD)
        .performTextInput("Separate glass and plastic")
    // The manager's only team is already picked: no "General", and no team they do not manage.
    val teamId = teamIds.getValue(event.id)
    // The start picker opens on the event's start; the end one is moved an hour later.
    val start = event.startAt.atZone(ZoneId.systemDefault()).toLocalTime()
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.START_FIELD)
        .performScrollTo()
        .performClick()
    composeTestRule.onNodeWithTag(AddMissionScreenTestTags.PICKER_CONFIRM).performClick()
    composeTestRule.onNodeWithTag(AddMissionScreenTestTags.END_FIELD).performClick()
    composeTestRule.onNodeWithContentDescription(dialHour(start.hour + 1)).performClick()
    composeTestRule.onNodeWithTag(AddMissionScreenTestTags.PICKER_CONFIRM).performClick()
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.SUBMIT_BUTTON)
        .performScrollTo()
        .performClick()

    waitForNode(ManagerOverviewTestTags.SCREEN)
    val mission = runBlocking {
      repositories.missionRepository.getMissionsByEvent(event.id).single()
    }
    // Deleted before its event, as Firestore does not cascade the deletion.
    createdPaths.add(0, "events/${event.id}/missions/${mission.id}")
    assertEquals("Sort the litter", mission.title)
    assertEquals(teamId, mission.teamId)
    // Read again on the way back, so the manager sees the mission they just added.
    waitForNode(ManagerOverviewTestTags.mission(mission.id))
  }

  @Test
  fun volunteerEvent_asAManager_editMissionSavesTheChangeAndShowsItInTheOverview() {
    val event = acceptedEvent(asManager = true)
    // Created by the manager, signed in after the acceptance, for the team they lead.
    val mission =
        createMission(
            event,
            "Sort the litter",
            teamId = teamIds.getValue(event.id),
            description = "Separate glass and plastic.",
        )
    showApp()
    openEvent(event)
    waitForNode(ManagerOverviewTestTags.edit(mission.id))

    composeTestRule.onNodeWithTag(ManagerOverviewTestTags.edit(mission.id)).performClick()
    // The form only appears once the mission is read, filled with it.
    waitForNode(AddMissionScreenTestTags.TITLE_FIELD)
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.TITLE_FIELD)
        .assertTextContains("Sort the litter")
        .performTextReplacement("Sort the bottles")
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.SUBMIT_BUTTON)
        .performScrollTo()
        .performClick()

    // Back on the Overview, read again, whose card of the mission shows the new title: looked for
    // in the card, since the form's field holds the same text until it is gone.
    waitForNode(ManagerOverviewTestTags.SCREEN)
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodes(
              hasText("Sort the bottles") and
                  hasAnyAncestor(hasTestTag(ManagerOverviewTestTags.mission(mission.id))),
              useUnmergedTree = true,
          )
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    val saved = runBlocking { repositories.missionRepository.getMission(event.id, mission.id) }
    assertEquals(mission.copy(title = "Sort the bottles"), saved)
  }

  @Test
  fun volunteerEvent_asAVolunteer_opensTheOverviewWithoutTheAttendance() {
    val event = acceptedEvent(asManager = false)
    showApp()

    openEvent(event)

    // Their own Overview, with their Planning; the manager's view is not theirs to see.
    waitForNode(PlanningTestTags.PLANNING)
    composeTestRule.onNodeWithTag(ManagerOverviewTestTags.SCREEN).assertDoesNotExist()
  }

  @Test
  fun volunteerEvent_whenTheRoleCannotBeRead_offersToTryAgainWithoutTheAttendance() {
    val event = acceptedEvent(asManager = true)
    // The events still list, since a team that cannot be read only costs the role label.
    showApp(
        RepositoryProvider(
            repositories.authRepository,
            repositories.eventRepository,
            repositories.userRepository,
            repositories.membershipRequestRepository,
            repositories.missionRepository,
            UnreadableTeams(),
            repositories.checkInRepository,
            repositories.chatRepository,
            repositories.liveLocationRepository,
            repositories.notificationInbox,
            repositories.shiftRepository,
            repositories.blockRepository,
            repositories.reportRepository,
            repositories.readMarkerRepository,
            repositories.accountLocalData,
            repositories.eventCoverRepository,
            repositories.syncTimeRepository,
            repositories.themeRepository,
            repositories.assigneeCandidates,
        )
    )

    openEvent(event)

    // The part they have in the event is unknown, so no attendance is shown, only a way back in.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodesWithText("Retry").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText("Could not load the missions.").assertIsDisplayed()
    composeTestRule.onNodeWithTag(ManagerOverviewTestTags.SCREEN).assertDoesNotExist()
  }

  @Test
  fun staffEvents_reloadWhenComingBackToTheList() {
    val event = createEvent(signIn())
    val volunteer = signIn()
    showSignedInApp()
    // Loaded once with no request yet.
    waitForNode(MyEventsTestTags.EMPTY_STATE)

    // The request is sent while another screen is on top of the list.
    composeTestRule.onNodeWithTag(MyEventsTestTags.AVATAR).performClick()
    composeTestRule.onNodeWithTag(SettingsScreenTestTags.SCREEN).assertIsDisplayed()
    applyTo(event, volunteer)
    composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()

    waitForNode(MyEventsTestTags.eventCard(event.id))
  }

  @Test
  fun organizerEvents_showTheOrganizedEventAndTappingItsCardOpensIt() {
    val event = createEvent(signIn())
    showSignedInApp(UserMode.ORGANIZER)

    waitForNode(MyEventsTestTags.eventCard(event.id))
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard(event.id)).performClick()

    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals(event.title)
    // Once the attendance is loaded, the name is still only in the top bar.
    waitForNode(OrganizerOverviewScreenTestTags.SCREEN)
    composeTestRule.onAllNodesWithText(event.title).assertCountEquals(1)
  }

  /**
   * The title of an event's tabs switches to another of the user's events (#895): the menu lists
   * them from the events list's loader, and picking one enters it, in the same mode.
   */
  @Test
  fun organizerEvent_titleSwitchesToAnotherEventOfTheOrganizer() {
    val organizer = signIn()
    val first = createEvent(organizer)
    val second = createEvent(organizer, title = "City marathon")
    showSignedInApp(UserMode.ORGANIZER)
    openEvent(first)

    switchToEvent(first, second)

    composeTestRule.onNodeWithTag(EventSwitcherTestTags.MENU).assertDoesNotExist()
    // Back leaves the event switched to for the list, not for the first event.
    pressBack()
    composeTestRule.onNodeWithTag(MyEventsTestTags.ORGANIZER_SCREEN).assertIsDisplayed()
  }

  /**
   * A volunteer switches between the events they were accepted to (#895): the menu lists them from
   * the staff events' loader, and picking one enters it as a volunteer.
   */
  @Test
  fun volunteerEvent_titleSwitchesToAnotherEventOfTheVolunteer() {
    val organizerAccount = googleCredential("Olga")
    val volunteerAccount = googleCredential()
    val first = acceptedEvent(asManager = false, organizerAccount, volunteerAccount)
    val second =
        acceptedEvent(
            asManager = false,
            organizerAccount,
            volunteerAccount,
            title = "City marathon",
        )
    showApp()
    openEvent(first)

    switchToEvent(first, second)

    // Entered as a volunteer: Back leads to the staff events, not the organizer's.
    pressBack()
    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertIsDisplayed()
  }

  /**
   * Switching event from the title keeps the tab the organizer was on (#1133): People, which draws
   * its own bar, opens on the event picked rather than on its Overview.
   */
  @Test
  fun organizerEvent_switchFromPeople_staysOnPeopleOfTheOtherEvent() {
    val organizer = signIn()
    val first = createEvent(organizer)
    val second = createEvent(organizer, title = "City marathon")
    showSignedInApp(UserMode.ORGANIZER)
    openEvent(first)
    waitForNode(NavigationTestTags.PEOPLE_TAB)
    composeTestRule.onNodeWithTag(NavigationTestTags.PEOPLE_TAB).performClick()
    waitForNode(ParticipantsListTestTags.teamBar(teamIds.getValue(first.id)))

    switchToEvent(first, second)

    composeTestRule.onNodeWithTag(NavigationTestTags.PEOPLE_TAB).assertIsSelected()
    composeTestRule.onNodeWithTag(PeopleScreenTestTags.PARTICIPANTS_TAB).assertIsDisplayed()
    // The participants are the second event's: its own team, and none of the first's.
    waitForNode(ParticipantsListTestTags.teamBar(teamIds.getValue(second.id)))
    composeTestRule
        .onNodeWithTag(ParticipantsListTestTags.teamBar(teamIds.getValue(first.id)))
        .assertDoesNotExist()
    pressBack()
    composeTestRule.onNodeWithTag(MyEventsTestTags.ORGANIZER_SCREEN).assertIsDisplayed()
  }

  /**
   * A volunteer on the Chat of an event lands on the Chat of the event they switch to (#1133), and
   * Back still leads to their events.
   */
  @Test
  fun volunteerEvent_switchFromChat_staysOnChatOfTheOtherEvent() {
    val organizerAccount = googleCredential("Olga")
    val volunteerAccount = googleCredential()
    val first = acceptedEvent(asManager = false, organizerAccount, volunteerAccount)
    val second =
        acceptedEvent(
            asManager = false,
            organizerAccount,
            volunteerAccount,
            title = "City marathon",
        )
    showApp()
    openEvent(first)
    waitForNode(NavigationTestTags.CHAT_TAB)
    composeTestRule.onNodeWithTag(NavigationTestTags.CHAT_TAB).performClick()
    waitForNode(ChatChannelsTestTags.channel(teamIds.getValue(first.id)))

    switchToEvent(first, second)

    composeTestRule.onNodeWithTag(NavigationTestTags.CHAT_TAB).assertIsSelected()
    // The channels are the second event's: its team's, and not the first's.
    waitForNode(ChatChannelsTestTags.channel(teamIds.getValue(second.id)))
    composeTestRule
        .onNodeWithTag(ChatChannelsTestTags.channel(teamIds.getValue(first.id)))
        .assertDoesNotExist()
    pressBack()
    composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertIsDisplayed()
  }

  /**
   * Picks [to] in the menu of the title of [from]'s tab, where [from] is ticked, and waits for its
   * name in the bar.
   */
  private fun switchToEvent(from: Event, to: Event) {
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals(from.title)
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE_BUTTON).performClick()
    waitForNode(EventSwitcherTestTags.event(to.id))
    composeTestRule.onNodeWithTag(EventSwitcherTestTags.event(from.id)).assertIsSelected()
    composeTestRule.onNodeWithTag(EventSwitcherTestTags.event(to.id)).performClick()
    val title = hasTestTag(NavigationTestTags.TOP_BAR_TITLE) and hasText(to.title)
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodes(title).fetchSemanticsNodes().isNotEmpty()
    }
  }

  @Test
  fun organizerEvent_overviewListsTheMissionsAndFiltersThemByTeam() {
    val event = createEvent(signIn())
    val bar = createTeam(event, "Bar")
    createMission(event, "Serve drinks", bar.id)
    createMission(event, "Welcome the volunteers", teamId = null)
    openOrganizerEvent(event)

    waitForNode(DayHeaderTestTags.TITLE)
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodesWithText("Serve drinks").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText("Welcome the volunteers").performScrollTo().assertIsDisplayed()

    composeTestRule.onNodeWithTag(TeamFilterMenuTestTags.MENU).performClick()
    // The entry may not be in the tree the moment the menu opens: the Overview's other filter
    // tests wait for it as well.
    waitForNode(OrganizerOverviewScreenTestTags.teamChip(bar.id))
    composeTestRule.onNodeWithTag(OrganizerOverviewScreenTestTags.teamChip(bar.id)).performClick()
    composeTestRule.onNodeWithText("Serve drinks").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Welcome the volunteers").assertDoesNotExist()
  }

  @Test
  fun organizerEvent_editMission_savesTheChangeAndShowsItInTheOverview() {
    val event = createEvent(signIn())
    val mission =
        createMission(
            event,
            "Set up the stands",
            teamId = null,
            description = "Set up before the doors open.",
        )
    openOrganizerEvent(event)
    waitForNode(OrganizerOverviewScreenTestTags.mission(mission.id))

    // Below the buttons of the Overview, under the bottom of a small screen.
    composeTestRule
        .onNodeWithTag(OrganizerOverviewScreenTestTags.mission(mission.id))
        .performScrollTo()
        .performClick()
    // The form only appears once the mission is read, filled with it.
    waitForNode(AddMissionScreenTestTags.TITLE_FIELD)
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.TITLE_FIELD)
        .assertTextContains("Set up the stands")
        .performTextReplacement("Set up the bar")
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.SUBMIT_BUTTON)
        .performScrollTo()
        .performClick()

    // Back on the Overview, whose card of the mission shows the new title.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodes(
              hasTestTag(OrganizerOverviewScreenTestTags.mission(mission.id)) and
                  hasText("Set up the bar", substring = true)
          )
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    val saved = runBlocking { repositories.missionRepository.getMission(event.id, mission.id) }
    assertEquals(mission.copy(title = "Set up the bar"), saved)
  }

  @Test
  fun organizerEvent_overviewShowsAMissionAddedWhileTheFormWasOpen() {
    val event = createEvent(signIn())
    openOrganizerEvent(event)
    waitForNode(OrganizerOverviewScreenTestTags.EMPTY_MISSIONS)

    composeTestRule.onNodeWithTag(OrganizerOverviewScreenTestTags.ADD_MISSION_BUTTON).performClick()
    composeTestRule.onNodeWithTag(AddMissionScreenTestTags.TITLE_FIELD).assertIsDisplayed()
    createMission(event, "Set up the stands", teamId = null)
    composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()

    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodesWithText("Set up the stands").fetchSemanticsNodes().isNotEmpty()
    }
  }

  @Test
  fun organizerChat_opensTheChannelOfTheTeamPicked() {
    val event = createEvent(signIn())
    val bar = createTeam(event, "Bar")
    openOrganizerEvent(event)
    waitForNode(NavigationTestTags.CHAT_TAB)

    composeTestRule.onNodeWithTag(NavigationTestTags.CHAT_TAB).performClick()

    // Every team of the event is listed, under the general and admin channels.
    waitForNode(ChatChannelsTestTags.channel(bar.id))
    composeTestRule
        .onNodeWithTag(ChatChannelsTestTags.channel(teamIds.getValue(event.id)))
        .assertIsDisplayed()
    composeTestRule.onNodeWithTag(ChatChannelsTestTags.GENERAL).assertIsDisplayed()
    composeTestRule.onNodeWithTag(ChatChannelsTestTags.ADMIN).assertIsDisplayed()
    composeTestRule.onNodeWithTag(ChatChannelsTestTags.channel(bar.id)).performClick()
    waitForNode(ChatTestTags.INPUT)
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals("Bar")
  }

  @Test
  fun organizerChat_reloadsTheChannelsWhenComingBackToTheList() {
    val event = createEvent(signIn())
    val bar = createTeam(event, "Bar")
    openOrganizerEvent(event)
    waitForNode(NavigationTestTags.CHAT_TAB)
    composeTestRule.onNodeWithTag(NavigationTestTags.CHAT_TAB).performClick()
    waitForNode(ChatChannelsTestTags.channel(bar.id))

    // The team is created while a channel is open on top of the list.
    composeTestRule.onNodeWithTag(ChatChannelsTestTags.GENERAL).performClick()
    waitForNode(ChatTestTags.INPUT)
    val kitchen = createTeam(event, "Kitchen")
    pressBack()

    waitForNode(ChatChannelsTestTags.channel(kitchen.id))
    composeTestRule.onNodeWithTag(ChatChannelsTestTags.channel(bar.id)).assertIsDisplayed()
  }

  @Test
  fun volunteerChat_withASingleTeam_listsItAndTheGeneralChannelButNotTheAdminOne() {
    val event = acceptedEvent(asManager = false)
    showApp()
    openEvent(event)
    waitForNode(NavigationTestTags.CHAT_TAB)

    composeTestRule.onNodeWithTag(NavigationTestTags.CHAT_TAB).performClick()

    // The list is shown even with a single team, with the general channel above it.
    val team = ChatChannelsTestTags.channel(teamIds.getValue(event.id))
    waitForNode(team)
    composeTestRule.onNodeWithTag(ChatChannelsTestTags.GENERAL).assertIsDisplayed()
    composeTestRule.onNodeWithTag(ChatChannelsTestTags.ADMIN).assertDoesNotExist()
    composeTestRule.onNodeWithTag(ChatTestTags.INPUT).assertDoesNotExist()
    val teamChannel = ChatChannelId.Team(event.id, teamIds.getValue(event.id))

    composeTestRule.onNodeWithTag(team).performClick()
    waitForNode(ChatTestTags.INPUT)
    composeTestRule
        .onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE)
        .assertTextEquals("Litter pickers")
    composeTestRule.onNodeWithTag(ChatTestTags.INPUT).performTextInput("Hello team")
    composeTestRule.onNodeWithTag(ChatTestTags.SEND_BUTTON).performClick()

    // The title comes from the route, so only the message tells the team's channel was opened.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) { texts(teamChannel) == listOf("Hello team") }
    pressBack()
    waitForNode(ChatChannelsTestTags.GENERAL)

    composeTestRule.onNodeWithTag(ChatTestTags.INPUT).assertDoesNotExist()
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals(event.title)

    composeTestRule.onNodeWithTag(ChatChannelsTestTags.GENERAL).performClick()
    waitForNode(ChatTestTags.INPUT)
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals("General")
    composeTestRule.onNodeWithTag(ChatTestTags.INPUT).performTextInput("Hello everyone")
    composeTestRule.onNodeWithTag(ChatTestTags.SEND_BUTTON).performClick()

    // The message reaches the event's general channel, not the team's.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      texts(ChatChannelId.General(event.id)) == listOf("Hello everyone")
    }
    assertEquals(listOf("Hello team"), texts(teamChannel))
  }

  @Test
  fun chat_withASecondChannelTappedBeforeTheFirstOpens_opensOnlyTheFirst() {
    val event = acceptedEvent(asManager = false)
    showApp()
    openEvent(event)
    waitForNode(NavigationTestTags.CHAT_TAB)
    composeTestRule.onNodeWithTag(NavigationTestTags.CHAT_TAB).performClick()
    val team = ChatChannelsTestTags.channel(teamIds.getValue(event.id))
    waitForNode(team)

    // The clock is held, so the list is still shown, and tappable, while General opens.
    composeTestRule.mainClock.autoAdvance = false
    composeTestRule.onNodeWithTag(ChatChannelsTestTags.GENERAL).performClick()
    composeTestRule.onNodeWithTag(team).performClick()
    composeTestRule.mainClock.autoAdvance = true
    waitForNode(ChatTestTags.INPUT)

    // Before the fix, the bar named the team while the message still went to General.
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals("General")
    composeTestRule.onNodeWithTag(ChatTestTags.INPUT).performTextInput("Hello everyone")
    composeTestRule.onNodeWithTag(ChatTestTags.SEND_BUTTON).performClick()
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      texts(ChatChannelId.General(event.id)) == listOf("Hello everyone")
    }
  }

  @Test
  fun managerChat_opensTheAdminChannel() {
    val event = acceptedEvent(asManager = true)
    showApp()
    openEvent(event)
    waitForNode(NavigationTestTags.CHAT_TAB)

    composeTestRule.onNodeWithTag(NavigationTestTags.CHAT_TAB).performClick()

    waitForNode(ChatChannelsTestTags.ADMIN)
    composeTestRule.onNodeWithTag(ChatChannelsTestTags.ADMIN).performClick()
    waitForNode(ChatTestTags.INPUT)
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals("Admin")
    composeTestRule.onNodeWithTag(ChatTestTags.INPUT).performTextInput("Two more at the bar")
    composeTestRule.onNodeWithTag(ChatTestTags.SEND_BUTTON).performClick()

    // The message reaches the event's admin channel, which the rules open to the manager.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      texts(ChatChannelId.Admin(event.id)) == listOf("Two more at the bar")
    }
    assertEquals(emptyList<String>(), texts(ChatChannelId.General(event.id)))
  }

  /** The texts of the messages of [channel] as the signed-in user reads them now. */
  @Test
  fun notificationTarget_signedIn_opensItsScreenOverTheEventsList() {
    val event = createEvent(signIn())
    saveMode(checkNotNull(AuthEmulator.auth.currentUser).uid, UserMode.ORGANIZER)

    showAppTapping(
        NotificationTarget.EventOverview(event.id, event.title, UserMode.ORGANIZER, teamId = null)
    )

    waitForNode(OrganizerOverviewScreenTestTags.SCREEN)
    assertEventTabSelected(OrganizerTabs.Overview, event.title)
    assertEquals(1, targetsOpened)
    // Opened as if from the list: Back returns there.
    composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).performClick()
    waitForNode(MyEventsTestTags.ORGANIZER_SCREEN)
  }

  @Test
  fun notificationTarget_ofTheOtherMode_entersItWithoutChangingTheSavedMode() {
    val organizer = signIn()
    val event = createEvent(organizer)
    saveMode(organizer.uid, UserMode.VOLUNTEER)

    showAppTapping(NotificationTarget.Requests(event.id, event.title))

    waitForNode(PeopleScreenTestTags.REQUESTS_TAB)
    composeTestRule.onNodeWithText("Requests").assertIsSelected()
    composeTestRule.onNodeWithTag(OrganizerTabs.People.testTag).assertIsSelected()
    val saved = runBlocking { repositories.userRepository.getUser(organizer.uid) }
    assertEquals(UserMode.VOLUNTEER, saved?.mode)
  }

  @Test
  fun notificationTarget_whileInTheApp_opensAtOnce() {
    val event = createEvent(signIn())
    saveMode(checkNotNull(AuthEmulator.auth.currentUser).uid, UserMode.ORGANIZER)
    showAppTapping(target = null)
    waitForNode(MyEventsTestTags.ORGANIZER_SCREEN)

    composeTestRule.runOnUiThread {
      tapped.value =
          NotificationTarget.Channel(
              event.id,
              event.title,
              UserMode.ORGANIZER,
              ChannelKind.GENERAL,
              teamId = null,
          )
    }

    waitForNode(ChatTestTags.INPUT)
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals("General")
    assertEquals(1, targetsOpened)
    assertNull(tapped.value)
  }

  @Test
  fun notificationTarget_signedOut_opensOnceSignedIn() {
    val account = googleCredential()
    val user = signIn(account)
    saveMode(user.uid, UserMode.VOLUNTEER)
    AuthEmulator.auth.signOut()
    val target = NotificationTarget.MyEvents(UserMode.ORGANIZER)

    showAppTapping(target, isSignedIn = false, credential = account)
    waitForNode(SignInScreenTestTags.LOGIN_BUTTON)
    assertEquals(0, targetsOpened)
    composeTestRule.onNodeWithTag(SignInScreenTestTags.LOGIN_BUTTON).performClick()

    // The saved mode is Volunteer: only the target leads to the organizer's events.
    waitForNode(MyEventsTestTags.ORGANIZER_SCREEN)
    assertEquals(1, targetsOpened)
  }

  @Test
  fun notificationTarget_signedOutWithOlderTerms_opensOnceTheyAreAccepted() {
    val account = googleCredential()
    val user = signIn(account)
    runBlocking {
      repositories.userRepository.getOrCreateUser(
          user.uid,
          "Ada",
          "",
          OLDER_TERMS,
          UserMode.VOLUNTEER,
      )
    }
    createdPaths += listOf("users/${user.uid}", "publicProfiles/${user.uid}")
    AuthEmulator.auth.signOut()

    showAppTapping(NotificationTarget.MyEvents(UserMode.ORGANIZER), false, account)
    composeTestRule.onNodeWithTag(SignInScreenTestTags.LOGIN_BUTTON).performClick()
    acceptTheTerms()

    // The saved mode is Volunteer: only the target leads to the organizer's events.
    waitForNode(MyEventsTestTags.ORGANIZER_SCREEN)
    assertEquals(1, targetsOpened)
  }

  @Test
  fun notificationTarget_ofANewAccount_opensOnceTheModeIsChosen() {
    // Signed in without a profile: the mode is chosen before the target opens.
    val user = signIn()
    createdPaths += listOf("users/${user.uid}", "publicProfiles/${user.uid}")
    showAppTapping(NotificationTarget.MyEvents(UserMode.ORGANIZER))
    acceptTheTerms()
    waitForNode(ChooseModeTestTags.VOLUNTEER)
    assertEquals(0, targetsOpened)

    composeTestRule.onNodeWithTag(ChooseModeTestTags.VOLUNTEER).performClick()
    composeTestRule.onNodeWithTag(ChooseModeTestTags.CONFIRM).performClick()

    // The mode chosen is Volunteer: only the target leads to the organizer's events, instead of
    // the tutorial, which opens the next time a mode is chosen.
    waitForNode(MyEventsTestTags.ORGANIZER_SCREEN)
    assertEquals(1, targetsOpened)
    composeTestRule.onNodeWithTag(TutorialTestTags.SCREEN).assertDoesNotExist()
    assertFalse(tutorialProgress.isSeen(user.uid, UserMode.VOLUNTEER))
  }

  @Test
  fun notificationTarget_planning_opensThePlanningOnItsDay() {
    val organizerAccount = googleCredential("Olga")
    val volunteerAccount = googleCredential("Vera")
    val event = acceptedEvent(asManager = false, organizerAccount, volunteerAccount)
    val volunteer = signIn(volunteerAccount)
    signIn(organizerAccount)
    val first = assignedMission(event, volunteer, "Set up the stands", event.startAt)
    val second =
        assignedMission(event, volunteer, "Pack the stands", event.startAt.plus(Duration.ofDays(1)))
    signIn(volunteerAccount)
    saveMode(volunteer.uid, UserMode.VOLUNTEER)
    val day = second.startAt.eventDay(ZoneId.systemDefault())

    showAppTapping(NotificationTarget.Planning(event.id, event.title, day.toString()))

    // The Planning opens on the mission's day, not on the event's first one.
    waitForNode(PlanningTestTags.mission(second.id))
    composeTestRule.onNodeWithTag(PlanningTestTags.mission(first.id)).assertDoesNotExist()
    assertEquals(1, targetsOpened)
  }

  @Test
  fun notificationTarget_ofATeam_opensTheOrganizerOverviewOnIt() {
    val event = createEvent(signIn())
    saveMode(checkNotNull(AuthEmulator.auth.currentUser).uid, UserMode.ORGANIZER)
    val bar = createTeam(event, "Bar")
    createMission(event, "Serve drinks", bar.id)
    createMission(event, "Welcome the volunteers", teamId = null)

    showAppTapping(
        NotificationTarget.EventOverview(event.id, event.title, UserMode.ORGANIZER, bar.id)
    )

    // Once the teams are read, only the Bar's missions are listed.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodesWithText("Serve drinks").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText("Welcome the volunteers").assertDoesNotExist()
    composeTestRule.onNodeWithTag(TeamFilterMenuTestTags.MENU).assertTextEquals("Bar")
  }

  @Test
  fun notificationTarget_ofATeam_opensTheManagerOverviewOnIt() {
    val organizerAccount = googleCredential("Olga")
    val volunteerAccount = googleCredential("Vera")
    // Vera manages the event's first team, then the Bar too.
    val event = acceptedEvent(asManager = true, organizerAccount, volunteerAccount)
    val volunteer = signIn(volunteerAccount)
    signIn(organizerAccount)
    val bar = createTeam(event, "Bar")
    runBlocking {
      // Only a member of a team can be appointed its manager.
      repositories.teamRepository.addMember(event.id, bar.id, volunteer.uid)
      repositories.teamRepository.setManager(event.id, bar.id, volunteer.uid)
    }
    createMission(event, "Serve drinks", bar.id)
    createMission(event, "Set up the stands", teamIds.getValue(event.id))
    signIn(volunteerAccount)
    saveMode(volunteer.uid, UserMode.VOLUNTEER)

    showAppTapping(
        NotificationTarget.EventOverview(event.id, event.title, UserMode.VOLUNTEER, bar.id)
    )

    // A manager of two teams sees only the Bar's missions, not both teams'.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodesWithText("Serve drinks").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithText("Set up the stands").assertDoesNotExist()
    assertEquals(1, targetsOpened)
  }

  @Test
  fun notificationTarget_ofAMission_opensTheOrganizerOverviewOnIt() {
    val event = createEvent(signIn())
    saveMode(checkNotNull(AuthEmulator.auth.currentUser).uid, UserMode.ORGANIZER)
    val bar = createTeam(event, "Bar")
    val first = createMission(event, "Welcome the volunteers", teamId = null)
    // On the event's last day, which is not the one the Overview opens on.
    val last = runBlocking {
      repositories.missionRepository
          .createMission(
              first.copy(
                  id = "",
                  title = "Serve drinks",
                  teamId = bar.id,
                  startAt = event.endAt.minus(Duration.ofMinutes(30)),
                  endAt = event.endAt,
              )
          )
          .value
    }
    createdPaths.add(0, "events/${event.id}/missions/${last.id}")

    showAppTapping(NotificationTarget.Mission(event.id, event.title, UserMode.ORGANIZER, last.id))

    // Once the missions are read, the Overview shows the day of the mission, with it in view.
    waitForNode(OrganizerOverviewScreenTestTags.mission(last.id))
    composeTestRule
        .onNodeWithTag(OrganizerOverviewScreenTestTags.mission(last.id))
        .assertIsDisplayed()
    val zone = ZoneId.systemDefault()
    if (first.startAt.eventDay(zone) != last.startAt.eventDay(zone)) {
      composeTestRule
          .onNodeWithTag(OrganizerOverviewScreenTestTags.mission(first.id))
          .assertDoesNotExist()
    }
    assertEquals(1, targetsOpened)
  }

  @Test
  fun notificationTarget_ofAMission_opensTheManagerOverviewOnIt() {
    val organizerAccount = googleCredential("Olga")
    val volunteerAccount = googleCredential("Vera")
    // Vera manages the event's team. The event runs now: a card only expands once its check-in is
    // open, so the one under way can only be expanded by the notification.
    val event = acceptedEvent(asManager = true, organizerAccount, volunteerAccount, running = true)
    val volunteer = signIn(volunteerAccount)
    signIn(organizerAccount)
    val mission =
        assignedMission(
            event,
            volunteer,
            "Serve drinks",
            Instant.now().minus(Duration.ofMinutes(10)).truncatedTo(ChronoUnit.MINUTES),
        )
    signIn(volunteerAccount)
    saveMode(volunteer.uid, UserMode.VOLUNTEER)

    showAppTapping(
        NotificationTarget.Mission(event.id, event.title, UserMode.VOLUNTEER, mission.id)
    )

    // Once the missions are read, its card is in view and expanded.
    waitForNode(ManagerOverviewTestTags.present(mission.id))
    composeTestRule.onNodeWithTag(ManagerOverviewTestTags.mission(mission.id)).assertIsDisplayed()
    assertEquals(1, targetsOpened)
  }

  /** Creates a mission of [event] at [startAt], for an hour, with [volunteer] assigned to it. */
  private fun assignedMission(
      event: Event,
      volunteer: AuthUser,
      title: String,
      startAt: Instant,
  ): Mission {
    val mission = runBlocking {
      repositories.missionRepository
          .createMission(
              Mission(
                  eventId = event.id,
                  title = title,
                  description = "",
                  teamId = teamIds.getValue(event.id),
                  volunteersNeeded = 1,
                  startAt = startAt,
                  endAt = startAt.plus(Duration.ofHours(1)),
                  assigneeIds = listOf(volunteer.uid),
                  createdAt = Instant.now(),
              )
          )
          .value
    }
    // Deleted before its event, as Firestore does not cascade the deletion.
    createdPaths.add(0, "events/${event.id}/missions/${mission.id}")
    return mission
  }

  private fun texts(channel: ChatChannelId): List<String> = runBlocking {
    repositories.chatRepository.messages(channel).first().map { it.text }
  }

  /** Shows the app opened on the Overview of [event], whose organizer must be signed in. */
  private fun openOrganizerEvent(event: Event) {
    val navController = showSignedInApp(UserMode.ORGANIZER)
    composeTestRule.runOnUiThread {
      NavigationActions(navController).enterEvent(OrganizerEvent(event.id, event.title))
    }
  }

  /**
   * Marks [event] as the deletion does first, as if it then stopped midway: the rules let its
   * organizer.
   */
  private fun markAsPartlyDeleted(event: Event) {
    runBlocking {
      FirestoreEmulator.firestore
          .collection(EventSchema.COLLECTION)
          .document(event.id)
          .update(EventSchema.DELETING, true)
          .await()
    }
  }

  /**
   * Taps the notification [targetOf] makes for an event of the organizer that was marked partly
   * deleted, while the organizer is in the app, on their events.
   */
  private fun tapNotificationOfAPartlyDeletedEvent(targetOf: (Event) -> NotificationTarget) {
    val event = createEvent(signIn())
    markAsPartlyDeleted(event)
    saveMode(checkNotNull(AuthEmulator.auth.currentUser).uid, UserMode.ORGANIZER)
    showAppTapping(target = null)
    waitForNode(MyEventsTestTags.ORGANIZER_SCREEN)

    composeTestRule.runOnUiThread { tapped.value = targetOf(event) }
  }

  /**
   * Waits for the page that finishes a deletion, which is then the only screen of the event: no bar
   * lists its tabs, while the top bar still leaves it.
   */
  private fun assertOnlyTheFinishPageIsShown() {
    waitForNode(OrganizerOverviewScreenTestTags.FINISH_DELETION_BUTTON)
    composeTestRule.onNodeWithTag(NavigationTestTags.BOTTOM_NAVIGATION_MENU).assertDoesNotExist()
    composeTestRule.onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON).assertIsDisplayed()
  }

  /** Creates a team named [name] in [event]. */
  private fun createTeam(event: Event, name: String): Team {
    val team = runBlocking {
      repositories.teamRepository
          .createTeam(
              Team(
                  eventId = event.id,
                  name = name,
                  description = "",
                  icon = "wine",
                  createdAt = Instant.now(),
              )
          )
          .value
    }
    // Deleted before its event, as Firestore does not cascade the deletion.
    createdPaths.add(0, "events/${event.id}/teams/${team.id}")
    return team
  }

  /**
   * Creates a mission of [event] titled [title], in the team [teamId] or in no team when null, and
   * returns it.
   */
  private fun createMission(
      event: Event,
      title: String,
      teamId: String?,
      description: String = "",
      location: MissionLocation? = null,
  ): Mission {
    val mission = runBlocking {
      repositories.missionRepository
          .createMission(
              Mission(
                  eventId = event.id,
                  title = title,
                  description = description,
                  teamId = teamId,
                  volunteersNeeded = 1,
                  startAt = event.startAt,
                  endAt = event.startAt.plus(Duration.ofHours(1)),
                  location = location,
                  createdAt = Instant.now(),
              )
          )
          .value
    }
    // Deleted before its event, as Firestore does not cascade the deletion.
    createdPaths.add(0, "events/${event.id}/missions/${mission.id}")
    return mission
  }

  /** Signs in and opens the creation form; returns the signed-in organizer. */
  private fun openCreateEventForm(): AuthUser {
    val organizer = signIn()
    showSignedInApp(UserMode.ORGANIZER)
    composeTestRule.onNodeWithTag(MyEventsTestTags.CREATE_EVENT_BUTTON).performClick()
    return organizer
  }

  /**
   * Fills the steps of the creation, with a team for each of [teams] and the slot of its start,
   * creates the event on Review and waits for its join code, shown once its teams are written and
   * its slot open; returns the event saved in Firestore, the only one of [organizer], its teams and
   * its slot registered for cleanup.
   */
  private fun submitValidEventForm(
      organizer: AuthUser,
      teams: List<String> = listOf("Logistics"),
  ): Event {
    fun field(tag: String) = composeTestRule.onNodeWithTag(tag).performScrollTo()
    fun next() = composeTestRule.onNodeWithTag(CreateEventFlowTestTags.NEXT_BUTTON).performClick()
    field(CreateEventScreenTestTags.TITLE_FIELD).performTextInput("Paléo Festival")
    field(CreateEventScreenTestTags.DESCRIPTION_FIELD).performTextInput("Open-air festival")
    field(CreateEventScreenTestTags.typeChip(EventType.MUSIC)).performClick()
    next()
    field(CreateEventScreenTestTags.ADDRESS_FIELD).performTextInput("Nyon")
    next()
    composeTestRule.pickEventStart(LocalDateTime.of(2099, 7, 21, 14, 0))
    composeTestRule.pickEventEnd(LocalDateTime.of(2099, 7, 26, 23, 30))
    next()
    teams.forEachIndexed { index, name ->
      if (index > 0) {
        field(CreateEventFlowTestTags.ADD_TEAM_BUTTON).performClick()
      }
      fillTeamForm(name)
      field(CreateEventFlowTestTags.SAVE_TEAM_BUTTON).performClick()
    }
    next()
    // An event needs a slot open (#1157): the one of its start.
    composeTestRule.tapShiftSelectionSlot(LocalDate.of(2099, 7, 21), 14)
    next()
    composeTestRule.onNodeWithTag(CreateEventScreenTestTags.SUBMIT_BUTTON).performClick()

    waitForNode(JoinCodeCardTestTags.CODE)
    val event = runBlocking {
      repositories.eventRepository.getEventsByOrganizer(organizer.uid).single()
    }
    val shiftId = slotOf(LocalDate.of(2099, 7, 21), 14, ZoneId.systemDefault()).shiftId
    assertEquals(
        listOf(shiftId),
        runBlocking { repositories.shiftRepository.getShifts(event.id) }.map { it.id },
    )
    // Deleted before their event, as Firestore does not cascade the deletion.
    createdPaths.add(0, "events/${event.id}/shifts/$shiftId")
    createdPaths.add(0, "events/${event.id}/publicShifts/$shiftId")
    createdPaths += "events/${event.id}"
    runBlocking { repositories.teamRepository.getTeamsByEvent(event.id) }
        .forEach { team ->
          // Deleted before its event, as Firestore does not cascade the deletion.
          createdPaths.add(0, "events/${event.id}/teams/${team.id}")
        }
    return event
  }

  /** Fills the team form of the creation's Teams with a team called [name]. */
  private fun fillTeamForm(name: String) {
    fun field(tag: String) = composeTestRule.onNodeWithTag(tag).performScrollTo()
    field(CreateTeamFormTestTags.NAME_FIELD).performTextInput(name)
    field(CreateTeamFormTestTags.ICON_SELECTOR).performClick()
    composeTestRule.onNodeWithTag(CreateTeamFormTestTags.iconOption(TeamIcon.TRUCK)).performClick()
    field(CreateTeamFormTestTags.DESCRIPTION_FIELD).performTextInput("What $name does")
  }

  /** A node of the team form that is open, told apart from the cards of the saved teams. */
  private fun inActiveTeamForm(tag: String) =
      composeTestRule.onNode(
          hasTestTag(tag) and hasAnyAncestor(hasTestTag(TeamSetupScreenTestTags.ACTIVE_FORM))
      )

  /**
   * Creates a team named [name] through the teams step that is open, registers it for cleanup and
   * returns its id. Waits for the backend, so the step is only left once the team exists, and for
   * its form to close.
   */
  private fun createTeamInSetup(event: Event, name: String): String {
    inActiveTeamForm(CreateTeamFormTestTags.NAME_FIELD).performTextInput(name)
    inActiveTeamForm(CreateTeamFormTestTags.ICON_SELECTOR).performClick()
    composeTestRule.onNodeWithTag(CreateTeamFormTestTags.iconOption(TeamIcon.TRUCK)).performClick()
    inActiveTeamForm(CreateTeamFormTestTags.DESCRIPTION_FIELD).performTextInput("What $name does")
    inActiveTeamForm(CreateTeamFormTestTags.SUBMIT_BUTTON).performScrollTo().performClick()

    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      runBlocking { repositories.teamRepository.getTeamsByEvent(event.id) }.any { it.name == name }
    }
    val team = runBlocking {
      repositories.teamRepository.getTeamsByEvent(event.id).single { it.name == name }
    }
    // Deleted before its event, as Firestore does not cascade the deletion.
    createdPaths.add(0, "events/${event.id}/teams/${team.id}")
    waitForNode(TeamSetupScreenTestTags.savedTeam(team.id))
    // The team is listed before its form closes, and the step's actions wait for the form.
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(TeamSetupScreenTestTags.ACTIVE_FORM)
          .fetchSemanticsNodes()
          .isEmpty()
    }
    return team.id
  }

  /**
   * Shows the signed-in app and returns its navigation, to open an event: the lists have no cards
   * until an events ViewModel loads them.
   */
  private fun setAppAndGetNavigation(mode: UserMode = UserMode.VOLUNTEER): NavigationActions =
      NavigationActions(signInAndShowApp(mode = mode))

  /** The real People screen is shown, under the event's name, with the People tab selected. */
  private fun assertPeopleScreenShown() {
    composeTestRule.onNodeWithText("Participants").assertIsDisplayed()
    composeTestRule.onNodeWithTag(OrganizerTabs.People.testTag).assertIsSelected()
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals(EVENT_TITLE)
  }

  /** The event opens on the set's first tab, then each tab shows its own screen. */
  private fun assertTabsReachable(tabs: TabSet) {
    assertTabShown(tabs.all.first())
    composeTestRule.onNodeWithTag(NavigationTestTags.BOTTOM_NAVIGATION_MENU).assertIsDisplayed()
    tabs.all.forEach { tab ->
      composeTestRule.onNodeWithTag(tab.testTag).performClick()
      assertTabShown(tab)
    }
  }

  /** That the screen of [tab] is the one on, read from whatever that tab actually draws. */
  private fun assertTabShown(tab: Tab) {
    when (tab) {
      OrganizerTabs.People -> assertPeopleScreenShown()
      OrganizerTabs.Sharing -> {
        composeTestRule.onNodeWithTag(SharingScreenTestTags.SCREEN).assertIsDisplayed()
        assertEventTabSelected(tab)
      }
      VolunteerTabs.Map,
      OrganizerTabs.Map -> {
        composeTestRule.onNodeWithTag(MapScreenTestTags.SCREEN).assertIsDisplayed()
        assertEventTabSelected(tab)
      }
      // What the Overview of an event draws follows the part the reader has in it: what navigation
      // promises is the event's name, and the tab being the one selected, under the bar that
      // reaches the others.
      VolunteerTabs.Overview -> {
        assertEventTabSelected(tab)
        composeTestRule.onNodeWithTag(NavigationTestTags.BOTTOM_NAVIGATION_MENU).assertIsDisplayed()
      }
      else -> assertEventTabSelected(tab)
    }
  }

  /** [tab] is the one selected, under the name of the event, as every tab of an event shows it. */
  private fun assertEventTabSelected(tab: Tab, eventTitle: String = EVENT_TITLE) {
    composeTestRule.onNodeWithTag(tab.testTag).assertIsSelected()
    composeTestRule.onNodeWithTag(NavigationTestTags.TOP_BAR_TITLE).assertTextEquals(eventTitle)
  }

  private val backToEvents
    get() = composeTestRule.activity.getString(R.string.content_description_back_to_events)

  /** From each tab of [event], the on-screen back button leads to the list tagged [listTag]. */
  private fun assertBackButtonLeavesEveryTab(
      nav: NavigationActions,
      event: EventMode,
      listTag: String,
  ) {
    event.tabs.all.forEach { tab ->
      composeTestRule.runOnUiThread { nav.enterEvent(event) }
      composeTestRule.onNodeWithTag(tab.testTag).performClick()
      assertEventTabSelected(tab, event.eventTitle)

      // The button shows the list of events, and says so.
      composeTestRule
          .onNodeWithTag(NavigationTestTags.GO_BACK_BUTTON)
          .assertContentDescriptionEquals(backToEvents)
          .performClick()

      composeTestRule.onNodeWithTag(listTag).assertIsDisplayed()
    }
  }

  /** Drags the tabs of the event to the right by [fraction] of their width, slowly, and lets go. */
  private fun swipeEventRight(fraction: Float) {
    composeTestRule.onNodeWithTag(NavigationTestTags.EVENT_TABS).performTouchInput {
      val start = Offset(width * 0.1f, centerY)
      swipe(start, start + Offset(width * fraction, 0f), durationMillis = 1_000)
    }
    composeTestRule.waitForIdle()
  }

  /**
   * Presses the device Back button through the activity's dispatcher, the way the system delivers
   * it to `BackHandler` and the NavHost. Espresso's `pressBack()` first waits for the window to
   * have focus, which a system dialog on the CI emulator can take away, making these tests flaky.
   */
  private fun pressBack() {
    // Like Espresso, let the last action settle so the current screen's BackHandler is set.
    composeTestRule.waitForIdle()
    composeTestRule.runOnUiThread {
      composeTestRule.activity.onBackPressedDispatcher.onBackPressed()
    }
    composeTestRule.waitForIdle()
  }

  /**
   * The end-to-end publishing path. A signed-in volunteer, an accepted member of a team of an event
   * in progress with sharing turned on, has their position shared under that team while the app is
   * in the foreground, whatever screen is shown, without any screen being opened for it. This
   * exercises the ShifterNavHost wiring against the real repositories on the emulators, with a fake
   * location provider so no GPS is needed. The composition is torn down at the end of the test,
   * which cancels the publishing session.
   */
  @Test
  fun liveLocation_withAConsentingVolunteerInAnOngoingEvent_sharesTheirPosition() {
    val event = consentingVolunteerInOngoingEvent()
    val volunteer = checkNotNull(repositories.authRepository.currentUser())
    val teamId = teamIds.getValue(event.id)

    val locationProvider = FakeLocationProvider().apply { setPosition(accurate(GENEVA)) }
    try {
      composeTestRule.setContent {
        ShifterTheme {
          ShifterNavHost(
              isSignedIn = true,
              repositories = repositories,
              tutorialProgress = tutorialProgress,
              locationProvider = locationProvider,
          )
        }
      }
      waitForNode(MyEventsTestTags.STAFF_SCREEN)

      composeTestRule.waitUntil(PUBLISH_TIMEOUT_MILLIS) {
        runBlocking { sharedPosition(event.id, teamId, volunteer.uid) != null }
      }
      val shared = runBlocking { sharedPosition(event.id, teamId, volunteer.uid) }
      assertEquals(GENEVA.latitude, shared!!.latitude, COORDINATE_TOLERANCE)
      assertEquals(GENEVA.longitude, shared.longitude, COORDINATE_TOLERANCE)
    } finally {
      // Stop the publishing session before tearDown deletes the data, even if an assertion above
      // failed: signing out cancels it as in production, so no write can race the cleanup. The wait
      // confirms GPS collection has really stopped, and a successful sign-out reaches it well
      // within
      // the bound, so it does not mask an earlier failure.
      AuthEmulator.auth.signOut()
      composeTestRule.waitUntil(PUBLISH_TIMEOUT_MILLIS) { locationProvider.activeCollectors == 0 }
    }
  }

  /**
   * The wiring of the location sharing indicator (#405): the states of the publisher at the root
   * reach the top bar of every screen, and its sheet leads to Settings. Each piece is unit tested,
   * but if ShifterNavHost stopped passing the states on, the icon would simply never show.
   */
  @Test
  fun locationSharingIndicator_whileThePositionIsShared_showsOnEveryScreenAndLeadsToSettings() {
    val event = consentingVolunteerInOngoingEvent()
    val locationProvider = FakeLocationProvider().apply { setPosition(accurate(GENEVA)) }
    try {
      composeTestRule.setContent {
        ShifterTheme {
          ShifterNavHost(
              isSignedIn = true,
              repositories = repositories,
              tutorialProgress = tutorialProgress,
              locationProvider = locationProvider,
          )
        }
      }
      // On My Events, once the emulator confirmed the position.
      composeTestRule.waitUntil(PUBLISH_TIMEOUT_MILLIS) {
        composeTestRule
            .onAllNodesWithContentDescription(SHARED_DESCRIPTION)
            .fetchSemanticsNodes()
            .isNotEmpty()
      }

      // In the top bar of the event's tabs too.
      openEvent(event)
      waitForNode(NavigationTestTags.TOP_BAR_TITLE)
      composeTestRule.onNodeWithContentDescription(SHARED_DESCRIPTION).assertIsDisplayed()

      // The sheet names the event and the team the position goes to.
      composeTestRule.onNodeWithTag(LocationSharingTestTags.INDICATOR).performClick()
      composeTestRule.onNodeWithText("Your position is shared").assertIsDisplayed()
      composeTestRule.waitUntil(TIMEOUT_MILLIS) {
        composeTestRule.onAllNodesWithText("Litter pickers").fetchSemanticsNodes().isNotEmpty()
      }
      composeTestRule
          .onNode(
              hasText("Beach cleanup") and hasAnyAncestor(hasTestTag(LocationSharingTestTags.SHEET))
          )
          .assertIsDisplayed()

      composeTestRule.onNodeWithTag(LocationSharingTestTags.OPEN_SETTINGS).performClick()
      waitForNode(SettingsScreenTestTags.SCREEN)
      composeTestRule.onNodeWithTag(SettingsScreenTestTags.SCREEN).assertIsDisplayed()
    } finally {
      AuthEmulator.auth.signOut()
      composeTestRule.waitUntil(PUBLISH_TIMEOUT_MILLIS) { locationProvider.activeCollectors == 0 }
    }
  }

  /**
   * The location sharing indicator reads the location status again on resume (#850): a volunteer
   * who allowed the precise location in the settings sees their position shared on My Events, which
   * never read the status itself, rather than that the access is missing.
   */
  @Test
  fun locationSharingIndicator_afterTheLocationIsAllowed_refreshesTheStatusOnResume() {
    consentingVolunteerInOngoingEvent()
    val locationProvider =
        FakeLocationProvider(LocationStatus.DENIED).apply {
          deviceStatus = LocationStatus.GRANTED
          setPosition(accurate(GENEVA))
        }
    try {
      composeTestRule.setContent {
        ShifterTheme {
          ShifterNavHost(
              isSignedIn = true,
              repositories = repositories,
              tutorialProgress = tutorialProgress,
              locationProvider = locationProvider,
          )
        }
      }

      composeTestRule.waitUntil(PUBLISH_TIMEOUT_MILLIS) {
        composeTestRule
            .onAllNodesWithContentDescription(SHARED_DESCRIPTION)
            .fetchSemanticsNodes()
            .isNotEmpty()
      }
    } finally {
      AuthEmulator.auth.signOut()
      composeTestRule.waitUntil(PUBLISH_TIMEOUT_MILLIS) { locationProvider.activeCollectors == 0 }
    }
  }

  /**
   * A volunteer accepted into a team of an event in progress, with sharing turned on, signed in.
   * The rules accept a position only while the volunteer's profile has sharing on, so the profile
   * is created and the consent turned on, as the sign-in and Settings would.
   */
  private fun consentingVolunteerInOngoingEvent(): Event {
    val event = acceptedEvent(asManager = false, running = true)
    val volunteer = checkNotNull(repositories.authRepository.currentUser())
    val teamId = teamIds.getValue(event.id)
    runBlocking {
      repositories.userRepository.getOrCreateUser(
          volunteer.uid,
          "Vera",
          volunteer.email ?: "vera@example.com",
          CURRENT_TERMS_VERSION,
      )
      repositories.userRepository.setLocationSharing(volunteer.uid, true, emptyList())
    }
    // Children first, so tearDown deletes them before the event and the profile they belong to.
    createdPaths.add(0, "events/${event.id}/teams/$teamId/liveLocations/${volunteer.uid}")
    createdPaths.add(0, "users/${volunteer.uid}")
    createdPaths.add(0, "publicProfiles/${volunteer.uid}")
    return event
  }

  /**
   * The position the volunteer has shared in the team, read from their own live-location document,
   * which the rules let them get, or null when none is stored yet.
   */
  private suspend fun sharedPosition(eventId: String, teamId: String, uid: String): GeoPosition? {
    val snapshot =
        FirestoreEmulator.firestore
            .document("events/$eventId/teams/$teamId/liveLocations/$uid")
            .get(Source.SERVER)
            .await()
    // Only a server-confirmed write counts: a locally pending one has not reached the emulator.
    if (!snapshot.exists() || snapshot.metadata.hasPendingWrites()) return null
    val position = snapshot.get("position") as? Map<*, *> ?: return null
    val latitude = (position["latitude"] as? Number)?.toDouble() ?: return null
    val longitude = (position["longitude"] as? Number)?.toDouble() ?: return null
    return GeoPosition(latitude, longitude)
  }

  /**
   * A publishing session whose GPS source fails is reported by the app-level handler and does not
   * crash the composition: the app stays on the events screen. This drives the live-location
   * publisher's failure path end to end, which a unit test cannot reach.
   */
  @Test
  fun liveLocation_whenASessionFails_isReportedWithoutCrashingTheApp() {
    val event = acceptedEvent(asManager = false, running = true)
    val volunteer = checkNotNull(repositories.authRepository.currentUser())
    runBlocking {
      repositories.userRepository.getOrCreateUser(
          volunteer.uid,
          "Vera",
          volunteer.email ?: "vera@example.com",
          CURRENT_TERMS_VERSION,
      )
      repositories.userRepository.setLocationSharing(volunteer.uid, true, emptyList())
    }
    createdPaths.add(0, "users/${volunteer.uid}")
    createdPaths.add(0, "publicProfiles/${volunteer.uid}")

    val locationProvider = FakeLocationProvider().apply { failing = true }
    try {
      composeTestRule.setContent {
        ShifterTheme {
          ShifterNavHost(
              isSignedIn = true,
              repositories = repositories,
              tutorialProgress = tutorialProgress,
              locationProvider = locationProvider,
          )
        }
      }
      waitForNode(MyEventsTestTags.STAFF_SCREEN)

      // The eligible session starts, collects the failing GPS and throws; the handler reports it.
      composeTestRule.waitUntil(PUBLISH_TIMEOUT_MILLIS) { locationProvider.faultTriggered.value }
      composeTestRule.waitForIdle()

      // The fault did not propagate to the UI: the events screen is still usable.
      composeTestRule.onNodeWithTag(MyEventsTestTags.STAFF_SCREEN).assertIsDisplayed()
    } finally {
      AuthEmulator.auth.signOut()
    }
  }

  /** The notification tapped, as `MainActivity` holds it until the app has opened it. */
  private val tapped = mutableStateOf<NotificationTarget?>(null)

  /** How many times the app reported [tapped] open. */
  private var targetsOpened = 0

  /**
   * Launches the app as `MainActivity` does after a tap on a notification of [target], with the
   * profile already saved. Signed out, the account picker answers with [credential].
   */
  private fun showAppTapping(
      target: NotificationTarget?,
      isSignedIn: Boolean = true,
      credential: GoogleIdTokenCredential = googleCredential(),
  ) {
    tapped.value = target
    composeTestRule.setContent {
      ShifterTheme {
        ShifterNavHost(
            isSignedIn = isSignedIn,
            repositories = repositories,
            tutorialProgress = tutorialProgress,
            credentialManager = AnsweringCredentialManager(credential),
            qrScanner = qrScanner,
            notificationTarget = tapped.value,
            onNotificationTargetOpened = {
              tapped.value = null
              targetsOpened++
            },
        )
      }
    }
  }

  /** A [CredentialManager] whose account picker answers with [credential] at once. */
  private class AnsweringCredentialManager(private val credential: GoogleIdTokenCredential) :
      CredentialManager by CredentialManager.create(
          InstrumentationRegistry.getInstrumentation().targetContext
      ) {
    override suspend fun getCredential(
        context: Context,
        request: GetCredentialRequest,
    ): GetCredentialResponse = GetCredentialResponse(credential)
  }

  /** Shows the app signed in, with a navigation controller the test reads. */
  private fun showAppWithNavController(): NavHostController {
    lateinit var navController: NavHostController
    composeTestRule.setContent {
      navController = rememberNavController()
      ShifterTheme {
        ShifterNavHost(
            isSignedIn = true,
            repositories = repositories,
            tutorialProgress = tutorialProgress,
            navController = navController,
        )
      }
    }
    composeTestRule.waitForIdle()
    return navController
  }

  /**
   * Opens a real session, then shows the app on the events of [mode] and returns its controller.
   */
  private fun signInAndShowApp(
      name: String = "Ada",
      mode: UserMode = UserMode.VOLUNTEER,
  ): NavHostController {
    signIn(googleCredential(name))
    return showSignedInApp(mode)
  }

  /**
   * Launches the app with the session already open, its profile saved in [mode], and waits for the
   * events of that mode; returns its controller. A fake [eventSharer] by default, so no test opens
   * the system share sheet.
   */
  private fun showSignedInApp(
      mode: UserMode = UserMode.VOLUNTEER,
      eventSharer: EventSharer = NoEventSharer,
  ): NavHostController {
    // Without a profile, the app would ask for the mode instead.
    saveMode(checkNotNull(AuthEmulator.auth.currentUser).uid, mode)
    lateinit var navController: NavHostController
    composeTestRule.setContent {
      navController = rememberNavController()
      ShifterTheme {
        ShifterNavHost(
            isSignedIn = true,
            repositories = repositories,
            tutorialProgress = tutorialProgress,
            navController = navController,
            eventSharer = eventSharer,
            qrScanner = qrScanner,
        )
      }
    }
    waitForNode(
        if (mode == UserMode.ORGANIZER) MyEventsTestTags.ORGANIZER_SCREEN
        else MyEventsTestTags.STAFF_SCREEN
    )
    return navController
  }

  /**
   * Shows the app in [mode] to [user], who must be the signed-in account, with a GPS that knows
   * where they are, and opens [mapTab], the Map tab of [event]; returns the GPS, whose permission
   * is [status]. Nothing follows it before the map opens, so whatever follows it afterwards is the
   * map.
   */
  private fun openMapWithAKnownPosition(
      user: AuthUser,
      mode: UserMode,
      event: EventMode,
      mapTab: Tab,
      status: LocationStatus = LocationStatus.GRANTED,
  ): FakeLocationProvider {
    saveMode(user.uid, mode)
    val location = FakeLocationProvider(status).apply { setPosition(accurate(GENEVA)) }
    lateinit var navController: NavHostController
    composeTestRule.setContent {
      navController = rememberNavController()
      ShifterTheme {
        ShifterNavHost(
            isSignedIn = true,
            repositories = repositories,
            tutorialProgress = tutorialProgress,
            navController = navController,
            locationProvider = location,
        )
      }
    }
    waitForNode(
        if (mode == UserMode.ORGANIZER) MyEventsTestTags.ORGANIZER_SCREEN
        else MyEventsTestTags.STAFF_SCREEN
    )
    composeTestRule.runOnUiThread { NavigationActions(navController).enterEvent(event) }
    composeTestRule.waitForIdle()
    assertEquals(0, location.activeCollectors)
    composeTestRule.onNodeWithTag(mapTab.testTag).performClick()
    waitForNode(MapScreenTestTags.SCREEN)
    return location
  }

  /**
   * Creates the profile of [uid] with [mode], as their mode choice would, under the name of the
   * signed-in account. A profile that exists keeps its mode.
   */
  private fun saveMode(uid: String, mode: UserMode) {
    val name = AuthEmulator.auth.currentUser?.displayName ?: "Ada"
    runBlocking {
      repositories.userRepository.getOrCreateUser(uid, name, "", CURRENT_TERMS_VERSION, mode)
    }
    createdPaths += listOf("users/$uid", "publicProfiles/$uid").filter { it !in createdPaths }
  }

  /**
   * Signs in [account], a fresh fake Google account by default, which the app then reads as its
   * current user. Signing in the same account again returns to the same user.
   */
  private fun signIn(account: GoogleIdTokenCredential = googleCredential()): AuthUser =
      runBlocking {
        AuthEmulator.auth.signInForFirestore {
          repositories.authRepository.signInWithGoogle(account).getOrThrow()
        }
      }

  /**
   * Creates an event organized by [organizer], who must be the signed-in user, named [title]:
   * upcoming by default, or in progress now when [running], for the tests that need an event whose
   * period is open.
   */
  private fun createEvent(
      organizer: AuthUser,
      running: Boolean = false,
      title: String = "Beach cleanup",
  ): Event {
    val now = Instant.now()
    // On a whole minute, as a mission's time is picked to the minute.
    val startAt =
        if (running) now.minus(Duration.ofHours(1)).truncatedTo(ChronoUnit.MINUTES)
        else now.plus(Duration.ofDays(1)).truncatedTo(ChronoUnit.MINUTES)
    val endAt = if (running) now.plus(Duration.ofHours(1)) else now.plus(Duration.ofDays(2))
    val event = runBlocking {
      repositories.eventRepository.createEvent(
          Event(
              organizerId = organizer.uid,
              title = title,
              description = "Collect the litter left on the beach.",
              type = EventType.NATURE,
              startAt = startAt,
              endAt = endAt,
              location = EventLocation("Vidy beach, Lausanne"),
              createdAt = now,
          )
      )
    }
    createdPaths += "events/${event.id}"
    // Volunteers apply to a team of the event, so every event gets one.
    val team = runBlocking {
      repositories.teamRepository
          .createTeam(
              Team(
                  eventId = event.id,
                  name = "Litter pickers",
                  description = "Walk the beach and collect the litter.",
                  icon = "trash",
                  createdAt = now,
              )
          )
          .value
    }
    teamIds[event.id] = team.id
    // Deleted before its event, as Firestore does not cascade the deletion.
    createdPaths.add(0, "events/${event.id}/teams/${team.id}")
    return event
  }

  /**
   * An event the signed-in volunteer has been accepted to, managing its team when [asManager]. The
   * organizer accepts and appoints through the repositories, as the People screen does. The
   * accounts are given when the test signs in as them again afterwards.
   */
  private fun acceptedEvent(
      asManager: Boolean,
      organizerAccount: GoogleIdTokenCredential = googleCredential("Olga"),
      volunteerAccount: GoogleIdTokenCredential = googleCredential(),
      running: Boolean = false,
      title: String = "Beach cleanup",
  ): Event {
    val event = createEvent(signIn(organizerAccount), running = running, title = title)
    val volunteer = signIn(volunteerAccount)
    applyTo(event, volunteer)
    signIn(organizerAccount)
    runBlocking {
      repositories.membershipRequestRepository.accept(event.id, volunteer.uid)
      if (asManager) {
        repositories.teamRepository.setManager(
            event.id,
            teamIds.getValue(event.id),
            volunteer.uid,
        )
      }
    }
    // Created by the acceptance, and deleted before the event like the request.
    createdPaths.add(0, "eventParticipants/${'$'}{event.id}")
    signIn(volunteerAccount)
    return event
  }

  /**
   * Shows the app on the volunteer's events, on [provider] when it is not the real one. The
   * signed-in user gets a Volunteer profile first, unless they have one: without it, the app would
   * ask for the mode instead.
   */
  private fun showApp(provider: RepositoryProvider = repositories) {
    saveMode(checkNotNull(AuthEmulator.auth.currentUser).uid, UserMode.VOLUNTEER)
    composeTestRule.setContent {
      ShifterTheme {
        ShifterNavHost(
            isSignedIn = true,
            repositories = provider,
            tutorialProgress = tutorialProgress,
        )
      }
    }
    waitForNode(MyEventsTestTags.STAFF_SCREEN)
  }

  /** Taps the card of [event], which opens it on its Overview. */
  private fun openEvent(event: Event) {
    waitForNode(MyEventsTestTags.eventCard(event.id))
    composeTestRule.onNodeWithTag(MyEventsTestTags.eventCard(event.id)).performClick()
  }

  /**
   * The teams of an event cannot be read, nor followed, which neither hides it nor makes anyone its
   * manager.
   */
  private inner class UnreadableTeams : TeamRepository by repositories.teamRepository {
    override suspend fun getTeamsManagedBy(eventId: String, userId: String): List<Team> =
        throw TeamRepositoryException.Unavailable()

    override fun observeTeamsByEvent(eventId: String): Flow<Synced<List<Team>>> = flow {
      throw TeamRepositoryException.Unavailable()
    }
  }

  /** Sends a pending request to [event] for [volunteer], who must be the signed-in user. */
  private fun applyTo(event: Event, volunteer: AuthUser) {
    runBlocking {
      repositories.membershipRequestRepository.apply(
          event.id,
          MembershipRequest(
              userId = volunteer.uid,
              teamId = teamIds.getValue(event.id),
              availability = listOf(AvailabilitySlot(event.startAt, event.endAt)),
              createdAt = Instant.now(),
          ),
      )
    }
    // Deleted before its event, as Firestore does not cascade the deletion.
    createdPaths.add(0, "events/${event.id}/membershipRequests/${volunteer.uid}")
  }

  /** How the 24-hour time picker describes [hour] on its dial, in English. */
  private fun dialHour(hour: Int): String = "${hour % 24} hours"

  /** Opens the scan from the events list, through Join Event, and waits until it reads codes. */
  private fun openScanScreen() {
    // The scan screen opens the camera only once allowed, as it would ask the volunteer.
    InstrumentationRegistry.getInstrumentation()
        .uiAutomation
        .grantRuntimePermission(composeTestRule.activity.packageName, Manifest.permission.CAMERA)
    showSignedInApp()
    composeTestRule.onNodeWithTag(MyEventsTestTags.SCAN_QR_BUTTON).performClick()
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.SCAN_BUTTON)
        .performScrollTo()
        .performClick()
    waitForNode(ScanScreenTestTags.HINT)
    composeTestRule.waitUntil(TIMEOUT_MILLIS) { qrScanner.isListening }
  }

  /** Accepts the terms a user without a profile is asked first, before the mode. */
  private fun acceptTheTerms() {
    waitForNode(TermsScreenTestTags.ACCEPT)
    composeTestRule.onNodeWithTag(TermsScreenTestTags.ACCEPT).performClick()
  }

  private fun waitForNode(tag: String) {
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
  }

  /** Waits for the events list, where the app goes back once a request is sent, to confirm it. */
  private fun waitForRequestSent(eventTitle: String) {
    waitForNode(MyEventsTestTags.STAFF_SCREEN)
    val confirmation =
        composeTestRule.activity.getString(R.string.join_event_request_sent, eventTitle)
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodesWithText(confirmation).fetchSemanticsNodes().isNotEmpty()
    }
  }

  /** The credential Credential Manager would return for a fresh fake Google account. */
  private fun googleCredential(name: String = "Ada"): GoogleIdTokenCredential {
    val email = "volunteer-${UUID.randomUUID()}@example.com"
    return GoogleIdTokenCredential.Builder()
        .setId(email)
        .setIdToken(AuthEmulator.fakeGoogleIdToken("google-" + UUID.randomUUID(), email, name))
        .build()
  }

  private companion object {
    const val TIMEOUT_MILLIS = 20_000L

    /** A version of the terms older than every published one. */
    const val OLDER_TERMS = "2026-01"

    /** Long enough for the coordinator to resolve the target and the publisher to write once. */
    const val PUBLISH_TIMEOUT_MILLIS = 30_000L

    /** How the indicator describes a position the emulator confirmed. */
    const val SHARED_DESCRIPTION = "Location shared with your team"

    const val COORDINATE_TOLERANCE = 1e-9

    val GENEVA = GeoPosition(46.2044, 6.1432)

    const val EVENT_TITLE = "City Marathon"
  }
}

/** A sharer that sends nothing, so no test opens the system share sheet. */
private object NoEventSharer : EventSharer {
  override fun share(eventTitle: String, joinCode: String) = Unit

  override suspend fun shareImage(eventTitle: String, joinCode: String) = Unit
}
