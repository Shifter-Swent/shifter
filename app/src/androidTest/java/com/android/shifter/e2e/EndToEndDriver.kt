// Co-authored-by: Codex <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.e2e

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.swent.shifter.R
import com.swent.shifter.firebase.AuthEmulator
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.firebase.FirestoreEmulatorAdmin
import com.swent.shifter.model.RepositoryProviderFactory
import com.swent.shifter.model.chat.TestReadMarkers
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.location.FusedLocationProvider
import com.swent.shifter.model.location.LocationProvider
import com.swent.shifter.model.shift.slotOf
import com.swent.shifter.model.sync.TestSyncTimes
import com.swent.shifter.model.theme.TestThemes
import com.swent.shifter.model.tutorial.TutorialProgress
import com.swent.shifter.model.user.TestAccountLocalData
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.ui.authentication.ChooseModeTestTags
import com.swent.shifter.ui.authentication.SignInScreenTestTags
import com.swent.shifter.ui.chat.ChatTestTags
import com.swent.shifter.ui.chat.MessageActionsTestTags
import com.swent.shifter.ui.components.PhotoPicker
import com.swent.shifter.ui.components.PhotoPickerFactory
import com.swent.shifter.ui.components.shifts.ShiftGridTestTags
import com.swent.shifter.ui.event.CreateEventFlowTestTags
import com.swent.shifter.ui.event.CreateEventScreenTestTags
import com.swent.shifter.ui.event.JoinEventScreenTestTags
import com.swent.shifter.ui.event.pickEventEnd
import com.swent.shifter.ui.event.pickEventStart
import com.swent.shifter.ui.events.MyEventsTestTags
import com.swent.shifter.ui.legal.TermsScreenTestTags
import com.swent.shifter.ui.membership.MembershipRequestsTestTags
import com.swent.shifter.ui.mission.AddMissionScreenTestTags
import com.swent.shifter.ui.mission.AssignDialogTestTags
import com.swent.shifter.ui.mission.AssigneePickerTestTags
import com.swent.shifter.ui.navigation.OrganizerTabs
import com.swent.shifter.ui.navigation.ShifterNavHost
import com.swent.shifter.ui.overview.OrganizerOverviewScreenTestTags
import com.swent.shifter.ui.people.PeopleScreenTestTags
import com.swent.shifter.ui.schedule.AutoScheduleTestTags
import com.swent.shifter.ui.settings.DeleteAccountDialogTestTags
import com.swent.shifter.ui.settings.SettingsScreenTestTags
import com.swent.shifter.ui.shifts.ShiftsScreenTestTags
import com.swent.shifter.ui.team.CreateTeamFormTestTags
import com.swent.shifter.ui.team.TeamIcon
import com.swent.shifter.ui.team.TeamSetupScreenTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import com.swent.shifter.ui.tutorial.TutorialTestTags
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Drives the whole app through its screens for the end-to-end tests, as several people use it on
 * one phone, on the Auth and Firestore emulators.
 *
 * Only the Google account picker and the Photo Picker are replaced, as the system ones cannot be
 * driven: the first answers with whichever account [signInAs] is about to use, the second with a
 * photo of the test's own. Every document a test writes is registered in [createdPaths] and deleted
 * by [cleanUp], with the accounts.
 */
class EndToEndDriver(
    private val composeTestRule:
        AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity>
) {

  /** The production repositories, on the emulators, which the tests also read Firestore with. */
  val repositories =
      RepositoryProviderFactory.create(
          FirestoreEmulator.firestore,
          AuthEmulator.auth,
          TestReadMarkers.freshRepository(),
          TestAccountLocalData(),
          TestSyncTimes.freshRepository(),
          TestThemes.freshRepository(),
      )

  val context: Context
    get() = InstrumentationRegistry.getInstrumentation().targetContext

  /** Documents written by the test, deleted afterwards, children before their parents. */
  val createdPaths = mutableListOf<String>()

  /** The photo the cover photo picker answers with, written to the app's cache, deleted after. */
  private val coverPhoto: Lazy<File> = lazy {
    File.createTempFile("cover", ".png", context.cacheDir).also { file ->
      val photo = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888)
      photo.eraseColor(Color.rgb(46, 125, 50))
      file.outputStream().use { photo.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
  }

  private val photoPicker: PhotoPickerFactory = { onPicked ->
    PhotoPicker { onPicked(Uri.fromFile(coverPhoto.value).toString()) }
  }

  /** The account the picker answers with on the next sign-in. */
  private var pickedAccount: GoogleAccount? = null

  private val accountPicker =
      object :
          CredentialManager by CredentialManager.create(
              InstrumentationRegistry.getInstrumentation().targetContext
          ) {
        override suspend fun getCredential(
            context: Context,
            request: GetCredentialRequest,
        ): GetCredentialResponse =
            GetCredentialResponse(checkNotNull(pickedAccount) { "No account picked" }.credential())
      }

  /** Shows the app signed out, as on its first launch. */
  fun launchApp(locationProvider: LocationProvider? = null) {
    AuthEmulator.auth.signOut()
    composeTestRule.setContent {
      val context = LocalContext.current
      // Without a provider, the app reads the device's position, as in production.
      val provider = locationProvider ?: remember(context) { FusedLocationProvider(context) }
      ShifterTheme {
        ShifterNavHost(
            isSignedIn = false,
            repositories = repositories,
            tutorialProgress = remember(context) { TutorialProgress(context) },
            credentialManager = accountPicker,
            locationProvider = provider,
            photoPicker = photoPicker,
        )
      }
    }
  }

  /**
   * Runs [steps] with the app cut from the backend, as on a phone without network, then connects it
   * again, even when [steps] fail. Only this phone's Firestore client is cut, not the emulator, and
   * not Auth: its writes stay on the phone until then, and its reads come from the phone's cache.
   * Each switch waits until Firestore has made it, so the steps start offline and what follows
   * starts online.
   */
  fun withoutConnection(steps: () -> Unit) {
    runBlocking { FirestoreEmulator.firestore.disableNetwork().await() }
    try {
      steps()
    } finally {
      runBlocking { FirestoreEmulator.firestore.enableNetwork().await() }
    }
  }

  /** Deletes what the test wrote, then signs out and removes the accounts. */
  fun cleanUp() {
    try {
      // The one Firestore client is shared by every test of the run: none may start offline.
      runBlocking {
        FirestoreEmulator.firestore.enableNetwork().await()
        // A test that failed offline leaves the signed-in user's writes queued: they must reach
        // the emulator before the deletion, not after it.
        withTimeoutOrNull(TIMEOUT_MILLIS) {
          FirestoreEmulator.firestore.waitForPendingWrites().await()
        }
      }
      runBlocking { createdPaths.forEach { FirestoreEmulatorAdmin.deleteDocument(it) } }
    } finally {
      // Even when a deletion fails, so the next tests do not find these accounts.
      AuthEmulator.auth.signOut()
      AuthEmulator.clearAccounts()
      if (coverPhoto.isInitialized()) coverPhoto.value.delete()
    }
  }

  /** The accounts signed in once already, which have a profile and are not asked their mode. */
  private val knownAccounts = mutableSetOf<GoogleAccount>()

  /**
   * Signs in, the picker answering with [account], and waits for the events of the mode it
   * [enters]. A new account must accept the terms and be asked its mode first, and [chooses] it; an
   * account signed in before must not be asked again. Returns the user's id and registers their
   * profile for cleanup.
   */
  fun signInAs(
      account: GoogleAccount,
      chooses: UserMode = UserMode.VOLUNTEER,
      enters: UserMode = chooses,
  ): String {
    pickedAccount = account
    click(SignInScreenTestTags.LOGIN_BUTTON)
    val events =
        if (enters == UserMode.ORGANIZER) MyEventsTestTags.ORGANIZER_SCREEN
        else MyEventsTestTags.STAFF_SCREEN
    if (knownAccounts.add(account)) {
      click(TermsScreenTestTags.ACCEPT)
      click(
          if (chooses == UserMode.ORGANIZER) ChooseModeTestTags.ORGANIZER
          else ChooseModeTestTags.VOLUNTEER
      )
      click(ChooseModeTestTags.CONFIRM)
      // A new account's first choice of a mode opens its tutorial, left at once.
      click(TutorialTestTags.SKIP)
      waitForNode(events)
    } else {
      waitForNode(events)
      composeTestRule.onNodeWithTag(TermsScreenTestTags.SCREEN).assertDoesNotExist()
      composeTestRule.onNodeWithTag(ChooseModeTestTags.SCREEN).assertDoesNotExist()
    }
    val uid = checkNotNull(repositories.authRepository.currentUser()).uid
    if ("users/$uid" !in createdPaths) {
      createdPaths += "users/$uid"
      createdPaths += "publicProfiles/$uid"
    }
    return uid
  }

  /**
   * Deletes the signed-in account from Settings, confirming with [account] at the picker, and waits
   * for the sign-in screen the deletion ends on. The account is new again afterwards, so signing in
   * with it asks for the terms and the mode once more.
   */
  fun deleteAccount(account: GoogleAccount) {
    pickedAccount = account
    click(MyEventsTestTags.AVATAR)
    waitForNode(SettingsScreenTestTags.DELETE_ACCOUNT)
    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.DELETE_ACCOUNT)
        .performScrollTo()
        .performClick()
    click(DeleteAccountDialogTestTags.CONFIRM)
    waitForNode(SignInScreenTestTags.LOGIN_BUTTON)
    knownAccounts.remove(account)
  }

  /** Signs out from Settings, opened from the avatar of the events list on screen. */
  fun signOut() {
    click(MyEventsTestTags.AVATAR)
    waitForNode(SettingsScreenTestTags.SIGN_OUT_BUTTON)
    // Under the Notifications section, Sign out may be out of view.
    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.SIGN_OUT_BUTTON)
        .performScrollTo()
        .performClick()
    waitForNode(SignInScreenTestTags.LOGIN_BUTTON)
  }

  /**
   * Fills every step of the event creation with valid values, the event lasting from [start] to
   * [end], and creates it on Review. Both fall on a fifth minute, the only ones the time picker's
   * dial offers (see [pickEventStart]).
   */
  fun fillAndSubmitEventForm(title: String, start: LocalDateTime, end: LocalDateTime) {
    fun field(tag: String) = composeTestRule.onNodeWithTag(tag).performScrollTo()
    field(CreateEventScreenTestTags.TITLE_FIELD).performTextInput(title)
    field(CreateEventScreenTestTags.DESCRIPTION_FIELD).performTextInput("Open-air festival")
    field(CreateEventScreenTestTags.typeChip(EventType.MUSIC)).performClick()
    click(CreateEventFlowTestTags.NEXT_BUTTON)
    field(CreateEventScreenTestTags.ADDRESS_FIELD).performTextInput("Nyon")
    click(CreateEventFlowTestTags.NEXT_BUTTON)
    composeTestRule.pickEventStart(start)
    composeTestRule.pickEventEnd(end)
    click(CreateEventFlowTestTags.NEXT_BUTTON)
    click(CreateEventScreenTestTags.SUBMIT_BUTTON)
  }

  /** Adds a team through the saved event's Overview and returns to the events. */
  fun createTeamFromEvents(eventId: String, name: String) {
    click(MyEventsTestTags.eventCard(eventId))
    click(OrganizerOverviewScreenTestTags.MANAGE_TEAMS_BUTTON)
    waitForNode(TeamSetupScreenTestTags.ACTIVE_FORM)
    createTeam(name)
    click(TeamSetupScreenTestTags.PROCEED_BUTTON)
    waitForNode(OrganizerOverviewScreenTestTags.SCREEN)
    backTo(MyEventsTestTags.ORGANIZER_SCREEN)
  }

  /** Fills the open team form with a team called [name] and creates it. */
  fun createTeam(name: String) {
    fun inForm(tag: String) =
        composeTestRule.onNode(
            hasTestTag(tag) and hasAnyAncestor(hasTestTag(TeamSetupScreenTestTags.ACTIVE_FORM))
        )
    inForm(CreateTeamFormTestTags.NAME_FIELD).performTextInput(name)
    inForm(CreateTeamFormTestTags.ICON_SELECTOR).performClick()
    composeTestRule.onNodeWithTag(CreateTeamFormTestTags.iconOption(TeamIcon.TRUCK)).performClick()
    inForm(CreateTeamFormTestTags.DESCRIPTION_FIELD).performTextInput("What $name does")
    inForm(CreateTeamFormTestTags.SUBMIT_BUTTON).performScrollTo().performClick()
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onAllNodesWithTag(TeamSetupScreenTestTags.ACTIVE_FORM)
          .fetchSemanticsNodes()
          .isEmpty()
    }
  }

  /**
   * From the organizer's Overview of [eventId], which has no slot open yet, opens the slots of
   * [day] starting at [hours] on the Shifts screen, then comes back to the Overview. Each tap is
   * saved at once, so the next one waits for Firestore to hold it. Returns the ids of the shifts
   * opened, registered for cleanup before the event.
   */
  fun openShifts(eventId: String, day: LocalDate, hours: List<Int>): List<String> {
    click(OrganizerOverviewScreenTestTags.SHIFTS_BUTTON)
    // Without a slot open, the screen offers its one action to open the first ones.
    waitForNode(ShiftsScreenTestTags.EMPTY)
    click(ShiftsScreenTestTags.EDIT)
    val ids = hours.map { slotOf(day, it, ZoneId.systemDefault()).shiftId }
    hours.forEachIndexed { index, hour ->
      click(ShiftGridTestTags.slot(day, hour))
      composeTestRule.waitUntil(TIMEOUT_MILLIS) {
        runBlocking { repositories.shiftRepository.getShifts(eventId) }.map { it.id }.toSet() ==
            ids.take(index + 1).toSet()
      }
    }
    ids.forEach {
      createdPaths.add(0, "events/$eventId/shifts/$it")
      createdPaths.add(0, "events/$eventId/publicShifts/$it")
    }
    click(ShiftsScreenTestTags.DONE)
    backTo(OrganizerOverviewScreenTestTags.SCREEN)
    return ids
  }

  /**
   * From the volunteer events, finds the event titled [eventTitle] by [joinCode] and applies to the
   * team [teamId], or to none when null, for an event that has no team (#1083), picking the open
   * slots of [shifts], each a day and the hour its slot starts at.
   */
  fun applyWithCode(
      joinCode: String,
      eventTitle: String,
      teamId: String?,
      shifts: List<Pair<LocalDate, Int>> = emptyList(),
  ) {
    click(MyEventsTestTags.SCAN_QR_BUTTON)
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.JOIN_CODE_FIELD)
        .performTextInput(joinCode)
    click(JoinEventScreenTestTags.FIND_BUTTON)
    // The step sheet opens on the event's details, then Next leads to its teams.
    waitForNode(JoinEventScreenTestTags.EVENT_TITLE)
    composeTestRule
        .onNodeWithTag(JoinEventScreenTestTags.EVENT_TITLE)
        .assertTextContains(eventTitle)
    click(JoinEventScreenTestTags.NEXT_BUTTON)
    if (teamId == null) {
      waitForNode(JoinEventScreenTestTags.NO_TEAMS)
    } else {
      waitForNode(JoinEventScreenTestTags.teamOption(teamId))
      composeTestRule
          .onNodeWithTag(JoinEventScreenTestTags.teamOption(teamId))
          .performScrollTo()
          .performClick()
    }
    // An event with shifts has them on a last step, after the team.
    if (shifts.isNotEmpty()) click(JoinEventScreenTestTags.NEXT_BUTTON)
    shifts.forEach { (day, hour) ->
      val slot = ShiftGridTestTags.slot(day, hour)
      waitForNode(slot)
      // The grid scrolls with the screen; its cells scroll sideways, within the grid.
      composeTestRule.onNodeWithTag(ShiftGridTestTags.GRID).performScrollTo()
      composeTestRule.onNodeWithTag(slot).performClick()
    }
    // The button stays pinned under the last step, out of the scrolling part.
    click(JoinEventScreenTestTags.APPLY_BUTTON)
    // Once sent, the app goes back to the events list, which confirms the request.
    waitForNode(MyEventsTestTags.STAFF_SCREEN)
    val confirmation = context.getString(R.string.join_event_request_sent, eventTitle)
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodesWithText(confirmation).fetchSemanticsNodes().isNotEmpty()
    }
  }

  /**
   * From the organizer's event, opens People → Requests and accepts the requests of [volunteerIds],
   * each once the screen shows it accepted.
   */
  fun acceptRequests(vararg volunteerIds: String) {
    click(OrganizerTabs.People.testTag)
    click(PeopleScreenTestTags.REQUESTS_TAB)
    val accepted = context.getString(R.string.membership_requests_status_accepted)
    volunteerIds.forEach { id ->
      click(MembershipRequestsTestTags.acceptButton(id))
      composeTestRule.waitUntil(TIMEOUT_MILLIS) {
        textOrNull(MembershipRequestsTestTags.status(id), useUnmergedTree = true) == accepted
      }
    }
  }

  /**
   * Writes [text] in the open channel and sends it, as an announcement when [announcement], which
   * only those who may announce there are offered. Waits until the field is empty again, as it is
   * once the message is sent.
   */
  fun sendChatMessage(text: String, announcement: Boolean = false) {
    if (announcement) click(ChatTestTags.ANNOUNCEMENT_TOGGLE)
    waitForNode(ChatTestTags.INPUT)
    composeTestRule.onNodeWithTag(ChatTestTags.INPUT).performTextInput(text)
    click(ChatTestTags.SEND_BUTTON)
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule
          .onNodeWithTag(ChatTestTags.INPUT)
          .fetchSemanticsNode()
          .config
          .getOrElseNullable(SemanticsProperties.EditableText) { null }
          ?.text
          .isNullOrEmpty()
    }
  }

  /**
   * Opens the actions of the message [messageId] of the open channel once it shows, through its
   * long-press action, the one TalkBack's double-tap and hold also runs.
   */
  fun openMessageActions(messageId: String) {
    val message = ChatTestTags.message(messageId)
    waitForNode(message)
    composeTestRule.onNodeWithTag(ChatTestTags.MESSAGES).performScrollToNode(hasTestTag(message))
    composeTestRule.onNodeWithTag(message).performSemanticsAction(SemanticsActions.OnLongClick)
    waitForNode(MessageActionsTestTags.SHEET)
  }

  /**
   * Fills the mission form for [teamId], on the event's first day from [startHour] to an hour
   * later, and saves it. The start picker opens on the event's start, at [eventStartHour]: a later
   * [startHour] is picked on its dial. The end one is moved to the next hour on its dial.
   * [assigneeId] is picked among the team's members. An [address] places the mission by its address
   * alone: a point is chosen on a map, which a Compose test cannot tap (#747).
   */
  fun addMissionForTeam(
      teamId: String,
      title: String,
      startHour: Int,
      assigneeId: String? = null,
      eventStartHour: Int = startHour,
      address: String? = null,
  ) {
    composeTestRule.onNodeWithTag(AddMissionScreenTestTags.TITLE_FIELD).performTextInput(title)
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.DESCRIPTION_FIELD)
        .performTextInput("Build the stage before the first concert")
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.teamChip(teamId))
        .performScrollTo()
        .performClick()
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.START_FIELD)
        .performScrollTo()
        .performClick()
    // The picker opens on the event's start: its hour is only tapped when the mission starts later.
    if (startHour != eventStartHour) tapDialHour(startHour)
    click(AddMissionScreenTestTags.PICKER_CONFIRM)
    composeTestRule.onNodeWithTag(AddMissionScreenTestTags.END_FIELD).performClick()
    tapDialHour((startHour + 1) % 24)
    click(AddMissionScreenTestTags.PICKER_CONFIRM)
    assigneeId?.let {
      // The candidates are the team's members, loaded once the team is chosen.
      waitForNode(AssigneePickerTestTags.option(it))
      composeTestRule
          .onNodeWithTag(AssigneePickerTestTags.option(it))
          .performScrollTo()
          .performClick()
    }
    // Typed, not chosen on the map, which no Compose test can tap: the mission is then placed by
    // its address alone, with no point.
    address?.let {
      composeTestRule
          .onNodeWithTag(AddMissionScreenTestTags.ADDRESS_FIELD)
          .performScrollTo()
          .performTextInput(it)
    }
    composeTestRule
        .onNodeWithTag(AddMissionScreenTestTags.SUBMIT_BUTTON)
        .performScrollTo()
        .performClick()
  }

  /**
   * Taps [hour] on the dial of the open time picker, once it shows. The 24-hour picker names each
   * hour of its dial "<hour> hours", in English.
   */
  private fun tapDialHour(hour: Int) {
    val name = "$hour hours"
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodesWithContentDescription(name).fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithContentDescription(name).performClick()
  }

  /**
   * From the organizer's Overview, generates the schedule, checks that it proposes [proposedName]
   * first for [missionId] and nobody for [unstaffedMissionId], left to fill by hand, which
   * [unavailableId] cannot be picked for either, accepts it, and waits for the Overview again.
   */
  fun generateAndAcceptSchedule(
      missionId: String,
      proposedName: String,
      unstaffedMissionId: String,
      unavailableId: String,
  ) {
    waitForNode(OrganizerOverviewScreenTestTags.GENERATE_SCHEDULE_BUTTON)
    composeTestRule
        .onNodeWithTag(OrganizerOverviewScreenTestTags.GENERATE_SCHEDULE_BUTTON)
        .performScrollTo()
        .performClick()
    val proposed = AutoScheduleTestTags.proposedChip(missionId, 0)
    waitForNode(proposed)
    // The chip merges the name into itself.
    composeTestRule.onNodeWithTag(proposed).assertTextContains(proposedName, substring = true)
    waitForNode(AutoScheduleTestTags.toFill(unstaffedMissionId))
    composeTestRule
        .onNodeWithTag(AutoScheduleTestTags.proposedChip(unstaffedMissionId, 0))
        .assertDoesNotExist()
    composeTestRule
        .onNodeWithTag(AutoScheduleTestTags.assign(unstaffedMissionId))
        .performScrollTo()
        .performClick()
    val unavailable = AssigneePickerTestTags.option(unavailableId)
    waitForNode(unavailable)
    composeTestRule.onNodeWithTag(unavailable).assertIsNotEnabled()
    click(AssignDialogTestTags.CANCEL)
    click(AutoScheduleTestTags.ACCEPT)
    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      composeTestRule.onAllNodesWithTag(AutoScheduleTestTags.SCREEN).fetchSemanticsNodes().isEmpty()
    }
    waitForNode(OrganizerOverviewScreenTestTags.SCREEN)
  }

  /** The text of an event card's status, the word [label] next to its dot. */
  fun badge(label: Int) = context.getString(label)

  /** Presses the device Back until the screen tagged [tag] shows, as a user would. */
  fun backTo(tag: String) {
    repeat(MAX_BACK_PRESSES) {
      if (composeTestRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()) return
      composeTestRule.waitForIdle()
      composeTestRule.runOnUiThread {
        composeTestRule.activity.onBackPressedDispatcher.onBackPressed()
      }
      composeTestRule.waitForIdle()
    }
    waitForNode(tag)
  }

  fun click(tag: String) {
    waitForNode(tag)
    composeTestRule.onNodeWithTag(tag).performClick()
  }

  /**
   * Waits until the node tagged [tag] shows. [useUnmergedTree] finds one that a clickable parent
   * merges into itself, such as a badge on a card. [timeoutMillis] lengthens the wait for a node
   * that only shows once a write has timed out.
   */
  fun waitForNode(
      tag: String,
      useUnmergedTree: Boolean = false,
      timeoutMillis: Long = TIMEOUT_MILLIS,
  ) {
    composeTestRule.waitUntil(timeoutMillis) {
      composeTestRule.onAllNodesWithTag(tag, useUnmergedTree).fetchSemanticsNodes().isNotEmpty()
    }
  }

  fun textOf(node: SemanticsNodeInteraction): String =
      node.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text }

  /**
   * The text of the node tagged [tag], or null while it is not on screen. [useUnmergedTree] as in
   * [waitForNode].
   */
  fun textOrNull(tag: String, useUnmergedTree: Boolean = false): String? =
      composeTestRule
          .onAllNodesWithTag(tag, useUnmergedTree)
          .fetchSemanticsNodes()
          .firstOrNull()
          ?.let { node ->
            node.config
                .getOrElseNullable(SemanticsProperties.Text) { null }
                ?.joinToString("") { it.text }
          }

  /**
   * A Google account, the same person on every sign-in: the Auth emulator maps its fixed subject to
   * the same Firebase user each time. Its [name] is the display name the app shows for that user.
   */
  class GoogleAccount(val name: String) {
    private val subject = "google-${UUID.randomUUID()}"
    private val email = "${name.lowercase()}-${UUID.randomUUID()}@example.com"

    fun credential(): GoogleIdTokenCredential =
        GoogleIdTokenCredential.Builder()
            .setId(email)
            .setIdToken(AuthEmulator.fakeGoogleIdToken(subject, email, name))
            .build()
  }

  companion object {
    const val TIMEOUT_MILLIS = 20_000L
    private const val MAX_BACK_PRESSES = 4
  }
}
