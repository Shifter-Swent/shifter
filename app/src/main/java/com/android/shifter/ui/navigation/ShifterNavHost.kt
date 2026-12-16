// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.swent.shifter.R
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.authentication.AuthRepository
import com.swent.shifter.model.chat.ChannelKind
import com.swent.shifter.model.event.AndroidCoverPhotoCompressor
import com.swent.shifter.model.location.FusedLocationProvider
import com.swent.shifter.model.location.LocationProvider
import com.swent.shifter.model.mission.RepositoryAssigneeCandidates
import com.swent.shifter.model.notification.NotificationTarget
import com.swent.shifter.model.scan.CameraQrScanner
import com.swent.shifter.model.scan.QrScanner
import com.swent.shifter.model.tutorial.TutorialProgress
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.ui.attendance.AttendanceViewModel
import com.swent.shifter.ui.attendance.EventOverviewScreen
import com.swent.shifter.ui.authentication.ChooseModeScreen
import com.swent.shifter.ui.authentication.ChooseModeViewModel
import com.swent.shifter.ui.authentication.SignInScreen
import com.swent.shifter.ui.authentication.SignInViewModel
import com.swent.shifter.ui.authentication.StartScreen
import com.swent.shifter.ui.authentication.StartViewModel
import com.swent.shifter.ui.authentication.deletionStarted
import com.swent.shifter.ui.chat.ChatChannelsScreen
import com.swent.shifter.ui.chat.ChatChannelsViewModel
import com.swent.shifter.ui.chat.TeamChatScreen
import com.swent.shifter.ui.chat.TeamChatViewModel
import com.swent.shifter.ui.checkin.AutoCheckInViewModel
import com.swent.shifter.ui.components.PhotoPickerFactory
import com.swent.shifter.ui.components.RefusedWriteSnackbar
import com.swent.shifter.ui.components.ShifterNavigationBar
import com.swent.shifter.ui.components.ShifterNavigationBarHeight
import com.swent.shifter.ui.components.ShifterTopBar
import com.swent.shifter.ui.components.rememberSystemPhotoPicker
import com.swent.shifter.ui.event.CreateEventFlowScreen
import com.swent.shifter.ui.event.CreateEventFlowViewModel
import com.swent.shifter.ui.event.CreateEventViewModel
import com.swent.shifter.ui.event.EventCreatedScreen
import com.swent.shifter.ui.event.EventCreatedViewModel
import com.swent.shifter.ui.event.JoinEventScreen
import com.swent.shifter.ui.event.JoinEventViewModel
import com.swent.shifter.ui.event.RequestSentSnackbar
import com.swent.shifter.ui.event.putRequestSent
import com.swent.shifter.ui.events.EventCardUi
import com.swent.shifter.ui.events.MembershipEventWithdrawer
import com.swent.shifter.ui.events.MyEventsLoader
import com.swent.shifter.ui.events.MyEventsViewModel
import com.swent.shifter.ui.events.OrganizerEventsLoader
import com.swent.shifter.ui.events.RepositoryEventCoverReader
import com.swent.shifter.ui.events.StaffEventsLoader
import com.swent.shifter.ui.events.StaffEventsViewModel
import com.swent.shifter.ui.events.avatarInitial
import com.swent.shifter.ui.events.components.EventSwitcher
import com.swent.shifter.ui.events.components.EventTopBarLayout
import com.swent.shifter.ui.events.organizer.OrgaEventsScreen
import com.swent.shifter.ui.events.staff.ChangeShiftsViewModel
import com.swent.shifter.ui.events.staff.StaffEventsScreen
import com.swent.shifter.ui.legal.TermsScreen
import com.swent.shifter.ui.legal.TermsViewModel
import com.swent.shifter.ui.location.LiveLocationPublishing
import com.swent.shifter.ui.location.LocalLocationSharing
import com.swent.shifter.ui.location.LocationSharingUi
import com.swent.shifter.ui.location.LocationSharingViewModel
import com.swent.shifter.ui.map.MapAudienceSource
import com.swent.shifter.ui.map.MapAudiences
import com.swent.shifter.ui.map.MapScreen
import com.swent.shifter.ui.map.MapViewModel
import com.swent.shifter.ui.membership.MembershipRequestVM
import com.swent.shifter.ui.mission.AddMissionScreen
import com.swent.shifter.ui.mission.AddMissionViewModel
import com.swent.shifter.ui.overview.DeleteEventMenu
import com.swent.shifter.ui.overview.ManagerAutoCheckIn
import com.swent.shifter.ui.overview.OrganizerOverviewScreen
import com.swent.shifter.ui.overview.OrganizerOverviewViewModel
import com.swent.shifter.ui.overview.VolunteerOverview
import com.swent.shifter.ui.overview.hidesTheOverview
import com.swent.shifter.ui.overview.isUnfinished
import com.swent.shifter.ui.people.ParticipantsViewModel
import com.swent.shifter.ui.people.PeopleScreen
import com.swent.shifter.ui.people.PeopleTab
import com.swent.shifter.ui.people.ReportActions
import com.swent.shifter.ui.people.ReportsCallbacks
import com.swent.shifter.ui.people.ReportsViewModel
import com.swent.shifter.ui.planning.PlanningViewModel
import com.swent.shifter.ui.scan.ScanScreen
import com.swent.shifter.ui.scan.toScanResult
import com.swent.shifter.ui.schedule.AutoScheduleScreen
import com.swent.shifter.ui.schedule.AutoScheduleViewModel
import com.swent.shifter.ui.settings.AccountDeletionState
import com.swent.shifter.ui.settings.AccountDeletionViewModel
import com.swent.shifter.ui.settings.BlockedPeopleRoute
import com.swent.shifter.ui.settings.BlockedPeopleViewModel
import com.swent.shifter.ui.settings.FinishDeletionRoute
import com.swent.shifter.ui.settings.SettingsRoute
import com.swent.shifter.ui.settings.SettingsViewModel
import com.swent.shifter.ui.sharing.AndroidEventSharer
import com.swent.shifter.ui.sharing.EventSharer
import com.swent.shifter.ui.sharing.SharingScreen
import com.swent.shifter.ui.shifts.ShiftsScreen
import com.swent.shifter.ui.shifts.ShiftsViewModel
import com.swent.shifter.ui.team.TeamSetupMode
import com.swent.shifter.ui.team.TeamSetupScreen
import com.swent.shifter.ui.team.TeamSetupViewModel
import com.swent.shifter.ui.tutorial.TutorialScreen
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filter

/**
 * The app's navigation graph, with what every screen shares: the volunteer's position published
 * while the app is in the foreground, and its state shown in the top bars (#405).
 *
 * @param isSignedIn Whether a session was restored at launch; only read for the start destination,
 *   which then reads the mode saved on the profile.
 * @param repositories The repositories the screens' ViewModels are built from. It has no default,
 *   so a test cannot reach the production backend by forgetting to pass the emulator ones.
 * @param tutorialProgress Which modes' tutorial has already opened by itself for an account on this
 *   phone.
 * @param credentialManager The Google account picker of sign-in, and what sign-out clears. A test
 *   passes one that answers with a fake account, as the system picker cannot be driven.
 * @param locationProvider The user's position, for the volunteer's automatic check-in and the map
 *   of either mode.
 * @param eventSharer What sends an event's join code to another app from its Sharing tab. A test
 *   passes a fake, as the system share sheet cannot be driven.
 * @param qrScanner The camera that reads the event's QR code to join it. A test passes a fake one.
 * @param photoPicker The picker of an event's cover photo at its creation. A test passes one that
 *   gives a photo of its own, as the system Photo Picker cannot be driven.
 * @param notificationTarget The screen of the notification tapped, opened once the user is in the
 *   app: at once when they already are, else once signed in and their mode read or chosen.
 * @param onNotificationTargetOpened Called once [notificationTarget] is open, so it is not opened
 *   again.
 */
@Composable
fun ShifterNavHost(
    isSignedIn: Boolean,
    repositories: RepositoryProvider,
    tutorialProgress: TutorialProgress,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    credentialManager: CredentialManager =
        LocalContext.current.let { context ->
          remember(context) { CredentialManager.create(context) }
        },
    locationProvider: LocationProvider =
        LocalContext.current.let { context ->
          remember(context) { FusedLocationProvider(context) }
        },
    eventSharer: EventSharer =
        LocalContext.current.let { context -> remember(context) { AndroidEventSharer(context) } },
    qrScanner: QrScanner =
        LocalContext.current.let { context ->
          remember(context) { CameraQrScanner(context.applicationContext) }
        },
    photoPicker: PhotoPickerFactory = { rememberSystemPhotoPicker(it) },
    notificationTarget: NotificationTarget? = null,
    onNotificationTargetOpened: () -> Unit = {},
) {
  val nav = rememberNavigationActions(navController)
  val locationSharing: LocationSharingViewModel =
      viewModel(factory = LocationSharingViewModel.factory(repositories))

  // Shares the signed-in volunteer's position while the app is in the foreground, whatever the
  // screen below. Here at the root so it survives navigation, rather than on an event screen.
  LiveLocationPublishing(
      repositories = repositories,
      locationProvider = locationProvider,
      onSharingStates = locationSharing::onSharingStates,
  )

  val sharingStates by locationSharing.sharingStates.collectAsState()
  val sharingLabels by locationSharing.labels.collectAsState()
  val sharing =
      LocationSharingUi(
          states = sharingStates,
          labels = sharingLabels,
          onOpen = locationSharing::loadLabels,
          onOpenSettings = nav::openSettings,
          onRefreshStatus = locationProvider::refreshStatus,
      )
  // Over every screen, as a change kept on the phone can be refused once its screen is closed.
  Box(modifier = Modifier.fillMaxSize()) {
    // Every top bar reads the sharing from here, rather than each screen passing it on.
    CompositionLocalProvider(LocalLocationSharing provides sharing) {
      ShifterNavGraph(
          isSignedIn,
          repositories,
          tutorialProgress,
          modifier,
          navController,
          nav,
          credentialManager,
          locationProvider,
          eventSharer,
          qrScanner,
          photoPicker,
          notificationTarget,
          onNotificationTargetOpened,
      )
    }
    RefusedWritesMessage(
        repositories,
        navController,
        Modifier.align(Alignment.BottomCenter),
    )
  }
}

/**
 * Tells the user about a change the backend refused after it was kept on the phone (#1058), at the
 * bottom of whatever screen is open, above the bar of an event's tabs when it is shown.
 */
@Composable
private fun RefusedWritesMessage(
    repositories: RepositoryProvider,
    navController: NavHostController,
    modifier: Modifier = Modifier,
) {
  val viewModel: RefusedWritesViewModel =
      viewModel(factory = RefusedWritesViewModel.factory(repositories))
  val refusal by viewModel.current.collectAsState()
  val entry by navController.currentBackStackEntryAsState()
  val aboveTabs = entry?.isTabHome() == true
  RefusedWriteSnackbar(
      refusal,
      onDismiss = viewModel::dismiss,
      modifier =
          modifier
              .navigationBarsPadding()
              // Edge to edge, the window is not resized for the keyboard: above it, a refusal
              // arriving while a form is typed in is seen. The bars' insets are already consumed.
              .imePadding()
              .padding(bottom = if (aboveTabs) ShifterNavigationBarHeight else 0.dp),
  )
}

/**
 * Enters the app of a [mode] the user has just chosen. The first time [userId] chooses it on this
 * phone, its tutorial opens on top of My Events, which it leaves to. Otherwise, or when a
 * notification is waiting to open ([targetWaiting]), or without a session, [enterAppOrTarget]
 * decides.
 */
private fun NavigationActions.enterChosenMode(
    mode: UserMode,
    userId: String?,
    tutorialProgress: TutorialProgress,
    targetWaiting: Boolean,
    enterAppOrTarget: (UserMode) -> Unit,
) {
  if (userId == null || targetWaiting || tutorialProgress.isSeen(userId, mode))
      enterAppOrTarget(mode)
  else {
    // Saved as soon as it opens, so it opens once even if the app is closed on it.
    tutorialProgress.markSeen(userId, mode)
    enterApp(appOfMode(mode))
    navigateTo(tutorialOf(mode))
  }
}

/** The destinations of [ShifterNavHost], whose parameters it takes. */
@Composable
private fun ShifterNavGraph(
    isSignedIn: Boolean,
    repositories: RepositoryProvider,
    tutorialProgress: TutorialProgress,
    modifier: Modifier,
    navController: NavHostController,
    nav: NavigationActions,
    credentialManager: CredentialManager,
    locationProvider: LocationProvider,
    eventSharer: EventSharer,
    qrScanner: QrScanner,
    photoPicker: PhotoPickerFactory,
    notificationTarget: NotificationTarget?,
    onNotificationTargetOpened: () -> Unit,
) {
  val auth = repositories.authRepository
  // Read on every load, so the lists follow the account signed in at that time.
  val currentUserId = { auth.currentUser()?.uid }
  val start = remember { startApp(isSignedIn) }
  val switching = remember(repositories, nav) { EventSwitching(repositories, currentUserId, nav) }
  val tabsHost =
      remember(nav, navController, switching) { EventTabsHost(nav, navController, switching) }
  // Returns to sign-in whenever the SDK reports no session: signed out, an account disabled or
  // deleted on the server (found at the next token refresh, see AuthRepository.authState), or a
  // session already gone at launch. exitToSignIn does nothing when already on sign-in.
  LaunchedEffect(auth, nav) { auth.authState.filter { it == null }.collect { nav.exitToSignIn() } }
  LaunchedEffect(auth, nav) { leaveARestoredSessionBeingDeleted(auth, nav, repositories) }
  KeepAnUnfinishedDeletionOnItsPage(navController, nav, repositories, currentUserId)

  val channelNames =
      ChannelNames(
          general = stringResource(R.string.chat_channel_general),
          admin = stringResource(R.string.chat_channel_admin),
      )
  val waitingTarget by rememberUpdatedState(notificationTarget)
  val onTargetOpened by rememberUpdatedState(onNotificationTargetOpened)
  // Enters the app of the user's mode, or the screen of the notification tapped, in its own mode,
  // when one waits for the user to be signed in.
  val enterAppOrTarget = { mode: UserMode ->
    val target = waitingTarget
    if (target == null) nav.enterApp(appOfMode(mode))
    else {
      nav.openTarget(target, channelNames)
      onTargetOpened()
    }
  }
  val enterChosenMode = { mode: UserMode ->
    nav.enterChosenMode(
        mode,
        currentUserId(),
        tutorialProgress,
        waitingTarget != null,
        enterAppOrTarget,
    )
  }
  // A notification tapped while in the app opens at once. On sign-in, while the mode is read or
  // chosen, it waits for enterAppOrTarget.
  LaunchedEffect(notificationTarget) {
    if (notificationTarget != null && nav.isInEitherApp()) {
      nav.openTarget(notificationTarget, channelNames)
      onTargetOpened()
    }
  }

  NavHost(navController, startDestination = start, modifier = modifier) {
    navigation<SignedOut>(startDestination = SignedOut.SignIn) {
      // The user enters the mode saved on their profile, or accepts the terms and chooses a mode
      // without a profile.
      composable<SignedOut.SignIn> {
        SignInScreen(
            authViewModel =
                viewModel(
                    factory =
                        SignInViewModel.factory(
                            auth,
                            repositories.userRepository,
                            repositories.accountLocalData,
                            Dispatchers.IO,
                        )
                ),
            credentialManager = credentialManager,
            onSignedIn = { saved -> enterAppOrTarget(saved) },
            onNewAccount = { nav.enterApp(AcceptingTerms(mode = null)) },
            onTermsChanged = { mode -> nav.enterApp(AcceptingTerms(mode)) },
            onDeleting = { nav.enterApp(FinishingDeletion) },
        )
      }
    }

    navigation<Starting>(startDestination = Starting.Loading) {
      composable<Starting.Loading> {
        StartScreen(
            viewModel =
                viewModel(
                    factory =
                        StartViewModel.factory(
                            auth,
                            repositories.userRepository,
                            repositories.accountLocalData,
                            Dispatchers.IO,
                        )
                ),
            onModeRead = { mode -> enterAppOrTarget(mode) },
            onNoProfile = { nav.enterApp(AcceptingTerms(mode = null)) },
            onTermsChanged = { mode -> nav.enterApp(AcceptingTerms(mode)) },
            onDeleting = { nav.enterApp(FinishingDeletion) },
        )
      }
    }

    // The current terms come first: a user without a profile then chooses their mode, which saves
    // them with it, and one with a profile enters its mode.
    navigation<AcceptingTerms>(startDestination = AcceptingTerms.Terms) {
      composable<AcceptingTerms.Terms> { entry ->
        val mode =
            remember(entry) {
              navController.getBackStackEntry<AcceptingTerms>().toRoute<AcceptingTerms>().mode
            }
        TermsScreen(
            viewModel =
                viewModel(
                    factory =
                        TermsViewModel.factory(
                            auth,
                            repositories.userRepository,
                            hasProfile = mode != null,
                        )
                ),
            onAccepted = {
              if (mode == null) nav.enterApp(ChoosingMode) else enterAppOrTarget(mode)
            },
        )
      }
    }

    navigation<ChoosingMode>(startDestination = ChoosingMode.Choice) {
      composable<ChoosingMode.Choice> {
        ChooseModeScreen(
            viewModel =
                viewModel(factory = ChooseModeViewModel.factory(auth, repositories.userRepository)),
            onModeChosen = enterChosenMode,
            onDeleting = { nav.enterApp(FinishingDeletion) },
        )
      }
    }

    navigation<FinishingDeletion>(startDestination = FinishingDeletion.Finish) {
      composable<FinishingDeletion.Finish> {
        FinishDeletionRoute(
            viewModel = viewModel(factory = AccountDeletionViewModel.factory(repositories)),
            onFinished = { nav.enterApp(SignedOut) },
            onAccountKept = { nav.enterApp(Starting) },
            credentialManager = credentialManager,
        )
      }
    }

    navigation<Volunteer>(startDestination = Volunteer.Events) {
      composable<Volunteer.Events> { entry ->
        val viewModel: StaffEventsViewModel =
            viewModel(
                factory =
                    StaffEventsViewModel.factory(
                        loader =
                            StaffEventsLoader(
                                repositories.eventRepository,
                                repositories.membershipRequestRepository,
                                repositories.teamRepository,
                                currentUserId,
                            ),
                        withdrawer =
                            MembershipEventWithdrawer(
                                repositories.membershipRequestRepository,
                                currentUserId,
                            ),
                        covers = RepositoryEventCoverReader(repositories.eventCoverRepository),
                        currentUserId = currentUserId,
                        syncTimes = repositories.syncTimeRepository,
                    )
            )
        val changeShiftsViewModel: ChangeShiftsViewModel =
            viewModel(
                factory =
                    ChangeShiftsViewModel.factory(
                        repositories.eventRepository,
                        repositories.membershipRequestRepository,
                        repositories.shiftRepository,
                        currentUserId,
                    )
            )
        RefreshOnReturn(viewModel)
        val snackbarHostState = remember { SnackbarHostState() }
        RequestSentSnackbar(entry.savedStateHandle, snackbarHostState)
        StaffEventsScreen(
            viewModel = viewModel,
            changeShiftsViewModel = changeShiftsViewModel,
            avatarInitial = remember { avatarInitial(auth.currentUser()) },
            onOpenEvent = { card -> nav.enterEvent(VolunteerEvent(card.id, card.title)) },
            onScanQrClick = { nav.navigateTo(Volunteer.QrApply) },
            onAvatarClick = { nav.navigateTo(Volunteer.ProfileSettings) },
            snackbarHostState = snackbarHostState,
        )
      }
      composable<Volunteer.ProfileSettings> {
        SettingsRoute(
            onBack = nav::goBack,
            onSignedOut = { nav.enterApp(SignedOut) },
            onModeChanged = enterChosenMode,
            onOpenBlockedPeople = { nav.navigateTo(Volunteer.BlockedPeople) },
            onReplayTutorial = { nav.navigateTo(Volunteer.Tutorial) },
            viewModel =
                viewModel(factory = SettingsViewModel.factory(repositories, UserMode.VOLUNTEER)),
            deletion =
                viewModel(
                    factory =
                        AccountDeletionViewModel.factory(repositories, AccountDeletionState.Idle)
                ),
            onDeletionStarted = { nav.enterApp(FinishingDeletion) },
            credentialManager = credentialManager,
        )
      }
      composable<Volunteer.BlockedPeople> {
        BlockedPeopleDestination(repositories, currentUserId, nav)
      }
      composable<Volunteer.Tutorial> {
        TutorialScreen(mode = UserMode.VOLUNTEER, onDone = nav::goBack)
      }
      composable<Volunteer.QrApply> { entry ->
        // On the event, Back returns to the code; on the code, the screen's Back and the device's
        // leave it, back to the events list. Once a request is sent, the list confirms it.
        val joinEvent = joinEventViewModel(entry, repositories, currentUserId)
        JoinEventScreen(
            viewModel = joinEvent,
            onLeave = nav::goBack,
            onScanQrCode = {
              // The error of a code typed before would show as the result of the scan.
              joinEvent.changeCode()
              nav.navigateTo(Volunteer.Scan)
            },
            onRequestSent = { eventTitle ->
              navController
                  .getBackStackEntry<Volunteer.Events>()
                  .savedStateHandle
                  .putRequestSent(eventTitle)
              nav.backTo(Volunteer.Events)
            },
        )
      }
      composable<Volunteer.Scan> { entry ->
        // A code read fills in the join screen under it, which looks its event up, as typed. The
        // scan shows what it found: Continue goes back to the join screen, showing the event.
        val joinEntry = remember(entry) { navController.getBackStackEntry<Volunteer.QrApply>() }
        val joinEvent = joinEventViewModel(joinEntry, repositories, currentUserId)
        val joinState by joinEvent.uiState.collectAsState()
        // Leaving any other way, the system Back included, drops the result, even one still looked
        // up: the join screen keeps the code read, filled in.
        val leave = {
          joinEvent.cancelLookup()
          nav.goBack()
        }
        ScanScreen(
            scanner = qrScanner,
            onCodeScanned = joinEvent::onCodeScanned,
            onEnterCode = leave,
            onBack = leave,
            result = joinState.toScanResult(),
            onContinue = nav::goBack,
            onScanAgain = joinEvent::changeCode,
        )
      }
      navigation<VolunteerEvent>(startDestination = VolunteerTabs.home) {
        tab<VolunteerTabs.Overview, VolunteerEventScreen.Overview, VolunteerEvent>(
            VolunteerTabs.Overview,
            tabsHost,
            // The Overview lays out its own content, so it is not put in the stand-in page.
            built = true,
            content = { entry, event ->
              val eventId = event.eventId
              val userId = currentUserId()
              // Asked by a notification, read once as OPEN_REQUESTS_KEY is: the screens then keep
              // the day and the team picked through a rotation.
              val dayToOpen =
                  remember(entry) {
                    eventRequest<VolunteerEvent, String>(navController, OPEN_DAY_KEY)
                        ?.let(LocalDate::parse)
                  }
              val teamToOpen =
                  remember(entry) {
                    eventRequest<VolunteerEvent, String>(navController, OPEN_TEAM_KEY)
                  }
              val missionToReveal =
                  remember(entry) {
                    eventRequest<VolunteerEvent, String>(navController, REVEAL_MISSION_KEY)
                  }
              // No session: authState above is already on its way back to sign-in, and nobody is
              // the manager of anything, so no event is loaded on behalf of an empty user.
              if (userId != null) {
                val viewModel: AttendanceViewModel =
                    viewModel(factory = AttendanceViewModel.factory(eventId, userId, repositories))
                // The missions are followed live; following them again on each return also takes
                // the screen out of a failure, such as a listener refused, without a Retry.
                RefreshOnReturn(viewModel::refresh)
                val generalChannel = stringResource(R.string.chat_channel_general)
                // One per Overview, whichever branch it shows: a manager can be assigned to
                // missions too (#319).
                val autoCheckIn: AutoCheckInViewModel =
                    viewModel(
                        factory =
                            AutoCheckInViewModel.factory(
                                repositories.missionRepository,
                                repositories.checkInRepository,
                                locationProvider,
                                currentUserId,
                            )
                    )
                EventOverviewScreen(
                    viewModel = viewModel,
                    clock = repositories.minuteClock,
                    managerAutoCheckIn = { ManagerAutoCheckIn(autoCheckIn) },
                    // The now card shows the whole team, so the Map opens as its tab, with no
                    // mission of its own to center on.
                    onViewOnMap = { nav.switchTab(VolunteerTabs.Map) },
                    onAddMission = { nav.navigateTo(VolunteerEventScreen.AddMission) },
                    onEditMission = {
                      // A second pencil tapped before the form opens would reuse its entry, with
                      // the first mission's ViewModel: only the Overview still on top may open one.
                      if (entry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                        nav.navigateTo(VolunteerEventScreen.EditMission(it))
                      }
                    },
                    initialTeamId = teamToOpen,
                    revealMissionId = missionToReveal,
                    volunteerOverview = {
                      VolunteerOverview(
                          planning =
                              viewModel(
                                  factory =
                                      PlanningViewModel.factory(
                                          eventId,
                                          repositories.missionRepository,
                                          repositories.checkInRepository,
                                          repositories.eventRepository,
                                          repositories.minuteClock,
                                          repositories.syncTimeRepository,
                                          currentUserId,
                                      )
                              ),
                          autoCheckIn = autoCheckIn,
                          clock = repositories.minuteClock,
                          onOpenOnMap = { mission ->
                            navController
                                .getBackStackEntry<VolunteerEvent>()
                                .savedStateHandle[OPEN_MISSION_KEY] = mission.id
                            nav.switchTab(VolunteerTabs.Map)
                          },
                          onContact = { mission ->
                            // As for the pencil, a second tap before the channel opens is ignored.
                            if (entry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                              nav.openChannel(
                                  VolunteerTabs.Chat,
                                  contactChannel(mission, generalChannel),
                              )
                            }
                          },
                          initialDay = dayToOpen,
                      )
                    },
                )
              }
            },
        ) {
          composable<VolunteerEventScreen.AddMission> { entry ->
            // The event's id is in the route of the event graph this screen belongs to.
            val eventId =
                remember(entry) {
                  navController
                      .getBackStackEntry<VolunteerEvent>()
                      .toRoute<VolunteerEvent>()
                      .eventId
                }
            AddMissionRoute(eventId, repositories, currentUserId, onBack = nav::goBack)
          }
          composable<VolunteerEventScreen.EditMission> { entry ->
            val eventId =
                remember(entry) {
                  navController
                      .getBackStackEntry<VolunteerEvent>()
                      .toRoute<VolunteerEvent>()
                      .eventId
                }
            val missionId =
                remember(entry) { entry.toRoute<VolunteerEventScreen.EditMission>().missionId }
            AddMissionRoute(eventId, repositories, currentUserId, nav::goBack, missionId)
          }
        }
        mapTab<VolunteerTabs.Map, VolunteerEventScreen.Map, VolunteerEvent>(
            VolunteerTabs.Map,
            tabsHost,
            repositories,
            currentUserId,
            locationProvider,
            // Each user sees the missions of their teams; a manager also follows the volunteers
            // of the teams they manage and the event's organizer, and a volunteer their
            // teammates and manager.
            audience =
                MapAudiences.volunteerApp(
                    repositories.teamRepository,
                    repositories.eventRepository,
                ),
        )
        chatTab<
            VolunteerTabs.Chat,
            VolunteerEventScreen.Chat,
            VolunteerEventScreen.Channel,
            VolunteerEvent,
        >(
            VolunteerTabs.Chat,
            asOrganizer = false,
            tabsHost,
            repositories,
            currentUserId,
            channel = VolunteerEventScreen::Channel,
        )
      }
    }

    navigation<Organizer>(startDestination = Organizer.Events) {
      composable<Organizer.Events> {
        val viewModel: MyEventsViewModel =
            viewModel(
                factory =
                    MyEventsViewModel.factory(
                        loader = OrganizerEventsLoader(repositories.eventRepository, currentUserId),
                        covers = RepositoryEventCoverReader(repositories.eventCoverRepository),
                    )
            )
        RefreshOnReturn(viewModel)
        OrgaEventsScreen(
            viewModel = viewModel,
            avatarInitial = remember { avatarInitial(auth.currentUser()) },
            onOpenEvent = { card -> nav.enterEvent(OrganizerEvent(card.id, card.title)) },
            onCreateEventClick = { nav.navigateTo(Organizer.CreateEvent) },
            onAvatarClick = { nav.navigateTo(Organizer.ProfileSettings) },
        )
      }
      composable<Organizer.ProfileSettings> {
        SettingsRoute(
            onBack = nav::goBack,
            onSignedOut = { nav.enterApp(SignedOut) },
            onModeChanged = enterChosenMode,
            onOpenBlockedPeople = { nav.navigateTo(Organizer.BlockedPeople) },
            onReplayTutorial = { nav.navigateTo(Organizer.Tutorial) },
            viewModel =
                viewModel(factory = SettingsViewModel.factory(repositories, UserMode.ORGANIZER)),
            deletion =
                viewModel(
                    factory =
                        AccountDeletionViewModel.factory(repositories, AccountDeletionState.Idle)
                ),
            onDeletionStarted = { nav.enterApp(FinishingDeletion) },
            credentialManager = credentialManager,
        )
      }
      composable<Organizer.BlockedPeople> {
        BlockedPeopleDestination(repositories, currentUserId, nav)
      }
      composable<Organizer.Tutorial> {
        TutorialScreen(mode = UserMode.ORGANIZER, onDone = nav::goBack)
      }
      composable<Organizer.CreateEvent> { entry ->
        // The application's, so the ViewModel, which outlives a rotation, holds no Activity.
        val contentResolver = LocalContext.current.applicationContext.contentResolver
        val form: CreateEventViewModel =
            viewModel(
                factory =
                    CreateEventViewModel.factory(
                        repositories.eventRepository,
                        repositories.eventCoverRepository,
                        AndroidCoverPhotoCompressor(contentResolver),
                        currentUserId,
                        // Where the form is kept while Android stops the app: this handle comes
                        // back with the screen, and keeps the step too.
                        savedState = entry.savedStateHandle,
                    )
            )
        CreateEventFlowScreen(
            flow =
                viewModel(factory = CreateEventFlowViewModel.factory(form, entry.savedStateHandle)),
            form = form,
            onEventCreated = { event ->
              // The form gives way to the teams of the event it just saved. Dropping the form
              // first means Back from there returns to the events list instead of to a form that
              // would create a second event.
              nav.backTo(Organizer.Events)
              nav.navigateTo(Organizer.TeamSetup(event.id))
            },
            onClose = nav::goBack,
            photoPicker = photoPicker,
        )
      }
      composable<Organizer.TeamSetup> { entry ->
        val eventId = entry.toRoute<Organizer.TeamSetup>().eventId
        TeamSetupScreen(
            viewModel =
                viewModel(
                    factory = TeamSetupViewModel.factory(eventId, repositories.teamRepository)
                ),
            // The event is saved either way: both ways out of here lead forward, never back to
            // the form, and neither deletes it.
            onBack = { nav.backTo(Organizer.Events) },
            onProceed = {
              nav.backTo(Organizer.Events)
              nav.navigateTo(Organizer.EventCreated(eventId))
            },
        )
      }
      composable<Organizer.EventCreated> { entry ->
        // The code is read back from the backend, as the route only carries the event's id.
        val eventId = entry.toRoute<Organizer.EventCreated>().eventId
        EventCreatedScreen(
            viewModel =
                viewModel(
                    factory = EventCreatedViewModel.factory(repositories.eventRepository, eventId)
                ),
            onDone = { nav.backTo(Organizer.Events) },
        )
      }
      navigation<OrganizerEvent>(startDestination = OrganizerTabs.home) {
        tab<OrganizerTabs.Overview, OrganizerEventScreen.Overview, OrganizerEvent>(
            OrganizerTabs.Overview,
            tabsHost,
            topBarActions = { entry, event, tabsHidden ->
              overviewTopBarActions(
                  navController,
                  entry,
                  event.eventId,
                  repositories,
                  currentUserId,
                  tabsHidden,
              )
            },
            hidesTabs = { entry, event ->
              organizerOverviewViewModel(
                      navController,
                      entry,
                      event.eventId,
                      repositories,
                      currentUserId,
                  )
                  .deletionHidesTheOverview()
            },
            content = { entry, event ->
              val viewModel =
                  organizerOverviewViewModel(
                      navController,
                      entry,
                      event.eventId,
                      repositories,
                      currentUserId,
                  )
              // Shows the missions added while the creation form was on top.
              RefreshOnReturn(viewModel::refresh)
              // Asked by a notification about a team, read once as OPEN_REQUESTS_KEY is: the
              // ViewModel then keeps the team picked.
              val teamToOpen =
                  remember(entry) {
                    eventRequest<OrganizerEvent, String>(navController, OPEN_TEAM_KEY)
                  }
              LaunchedEffect(teamToOpen) { teamToOpen?.let(viewModel::openTeam) }
              // And about a mission: shown on its day, with every team, once the missions are
              // read.
              val missionToReveal =
                  remember(entry) {
                    eventRequest<OrganizerEvent, String>(navController, REVEAL_MISSION_KEY)
                  }
              LaunchedEffect(missionToReveal) { missionToReveal?.let(viewModel::openMission) }
              // Set by the proposed schedule once saved, and said once here.
              val scheduleSaved by
                  entry.savedStateHandle
                      .getStateFlow<Int?>(SCHEDULE_SAVED_KEY, null)
                      .collectAsState()
              OrganizerOverviewScreen(
                  viewModel = viewModel,
                  clock = repositories.minuteClock,
                  eventTitle = event.eventTitle,
                  onAddMission = { nav.navigateTo(OrganizerEventScreen.AddMission) },
                  onManageTeams = { nav.navigateTo(OrganizerEventScreen.ManageTeams) },
                  onManageShifts = { nav.navigateTo(OrganizerEventScreen.ManageShifts) },
                  onGenerateSchedule = { nav.navigateTo(OrganizerEventScreen.AutoSchedule) },
                  scheduleSaved = scheduleSaved,
                  onScheduleSavedShown = { entry.savedStateHandle[SCHEDULE_SAVED_KEY] = null },
                  // Back to the events, which pops the event's graph: its ViewModel is cleared,
                  // and its listeners stop.
                  onDeleted = { nav.leaveEvent(OrganizerTabs) },
                  onEditMission = {
                    // A second row tapped before the form opens would reuse its entry, with the
                    // first mission's ViewModel: only the Overview still on top may open one.
                    if (entry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                      nav.navigateTo(OrganizerEventScreen.EditMission(it))
                    }
                  },
              )
            },
        ) {
          composable<OrganizerEventScreen.AddMission> { entry ->
            // The event's id is in the route of the event graph this screen belongs to.
            val eventId = eventRoute<OrganizerEvent>(navController, entry).eventId
            AddMissionRoute(eventId, repositories, currentUserId, onBack = nav::goBack)
          }
          composable<OrganizerEventScreen.EditMission> { entry ->
            val eventId =
                remember(entry) {
                  navController
                      .getBackStackEntry<OrganizerEvent>()
                      .toRoute<OrganizerEvent>()
                      .eventId
                }
            val missionId =
                remember(entry) { entry.toRoute<OrganizerEventScreen.EditMission>().missionId }
            AddMissionRoute(eventId, repositories, currentUserId, nav::goBack, missionId)
          }
          composable<OrganizerEventScreen.ManageShifts> { entry ->
            // The event's id is in the route of the event graph this screen belongs to.
            val eventId = eventRoute<OrganizerEvent>(navController, entry).eventId
            ShiftsScreen(
                viewModel =
                    viewModel(
                        factory =
                            ShiftsViewModel.factory(
                                eventId,
                                repositories.shiftRepository,
                                repositories.eventRepository,
                            )
                    ),
                onBack = nav::goBack,
            )
          }
          composable<OrganizerEventScreen.ManageTeams> { entry ->
            // The event's id is in the route of the event graph this screen belongs to.
            val eventId =
                remember(entry) {
                  navController
                      .getBackStackEntry<OrganizerEvent>()
                      .toRoute<OrganizerEvent>()
                      .eventId
                }
            TeamSetupScreen(
                viewModel =
                    viewModel(
                        factory = TeamSetupViewModel.factory(eventId, repositories.teamRepository)
                    ),
                // Both ways out return to the Overview, which reloads and lists the new teams.
                onBack = nav::goBack,
                onProceed = { nav.goBack() },
                mode = TeamSetupMode.MANAGEMENT,
            )
          }
          composable<OrganizerEventScreen.AutoSchedule> { entry ->
            // The event's id is in the route of the event graph this screen belongs to.
            val eventId = eventRoute<OrganizerEvent>(navController, entry).eventId
            AutoScheduleScreen(
                viewModel =
                    viewModel(
                        factory =
                            AutoScheduleViewModel.factory(
                                eventId,
                                repositories.missionRepository,
                                repositories.teamRepository,
                                repositories.membershipRequestRepository,
                                repositories.userRepository,
                                repositories.eventRepository,
                                RepositoryAssigneeCandidates(
                                    repositories.teamRepository,
                                    repositories.membershipRequestRepository,
                                    repositories.shiftRepository,
                                    repositories.userRepository,
                                ),
                            )
                    ),
                clock = repositories.minuteClock,
                onCancel = nav::goBack,
                onSaved = { assignments ->
                  // The Overview it returns to says how many were assigned, and reloads them.
                  navController.previousBackStackEntry
                      ?.savedStateHandle
                      ?.set(SCHEDULE_SAVED_KEY, assignments)
                  nav.goBack()
                },
            )
          }
        }
        navigation<OrganizerTabs.People>(startDestination = OrganizerTabs.People.home) {
          composable<OrganizerEventScreen.People> { entry ->
            BackHandler { nav.leaveEvent(OrganizerTabs) }
            // The event's id is in the route of the event graph this screen belongs to.
            val event = eventRoute<OrganizerEvent>(navController, entry)
            val eventId = event.eventId
            // Asked by a notification of new requests. Read once: the tab picked is then saved by
            // the screen, so coming back to People later shows the tab left. Read in composition,
            // as openTarget always enters the app afresh: People is then a new entry, never one
            // already shown.
            val initialTab =
                remember(entry) {
                  val handle = navController.getBackStackEntry<OrganizerEvent>().savedStateHandle
                  if (handle.remove<Boolean>(OPEN_REQUESTS_KEY) == true) PeopleTab.REQUESTS
                  else PeopleTab.PARTICIPANTS
                }
            val requests: MembershipRequestVM =
                viewModel(
                    factory =
                        MembershipRequestVM.factory(
                            eventId,
                            repositories.membershipRequestRepository,
                            repositories.userRepository,
                            repositories.eventRepository,
                            repositories.teamRepository,
                        )
                )
            val participants: ParticipantsViewModel =
                viewModel(
                    factory =
                        ParticipantsViewModel.factory(
                            eventId,
                            repositories.membershipRequestRepository,
                            repositories.teamRepository,
                            repositories.userRepository,
                        )
                )
            val reports: ReportsViewModel =
                viewModel(
                    factory =
                        ReportsViewModel.factory(
                            eventId,
                            repositories.reportRepository,
                            repositories.userRepository,
                            repositories.teamRepository,
                            repositories.chatRepository,
                            repositories.membershipRequestRepository,
                            currentUserId,
                        )
                )
            // Shows the participants that changed while another tab was on top; the requests and
            // the reports are followed live.
            RefreshOnReturn(participants::load)
            // PeopleScreen draws its own bottom bar, so it is not wrapped in a TabPage.
            PeopleScreen(
                uiState = requests.uiState.collectAsState().value,
                onAccept = requests::accept,
                onReject = requests::reject,
                onRetry = requests::loadRequests,
                onSelectTeam = requests::selectTeam,
                participants = participants.uiState.collectAsState().value,
                onReloadParticipants = participants::load,
                onAppointManager = participants::appointManager,
                onRemoveManager = participants::removeManager,
                onMoveToTeam = participants::moveToTeam,
                eventTitle = event.eventTitle,
                onBack = { nav.leaveEvent(OrganizerTabs) },
                switcher =
                    switching.switcherOf<OrganizerEvent>(
                        navController,
                        entry,
                        OrganizerTabs.People,
                    ),
                onNavigate = nav::switchTab,
                onManagerChangeFailureShown = participants::onManagerChangeFailureShown,
                reports = reports.uiState.collectAsState().value,
                reportsCallbacks =
                    ReportsCallbacks(
                        actions =
                            ReportActions(
                                onDismiss = reports::dismiss,
                                onDeleteMessage = reports::deleteMessage,
                                onRemoveSender = reports::removeSender,
                            ),
                        onRetry = reports::load,
                        onNoticeShown = reports::onNoticeShown,
                    ),
                clock = repositories.minuteClock,
                initialTab = initialTab,
            )
          }
        }
        mapTab<OrganizerTabs.Map, OrganizerEventScreen.Map, OrganizerEvent>(
            OrganizerTabs.Map,
            tabsHost,
            repositories,
            currentUserId,
            // Shows the organizer where they are, to them alone: the map shares nothing.
            locationProvider,
            // The organizer sees every mission, and the volunteers and managers of every team.
            audience = MapAudiences.organizer(repositories.teamRepository),
        )
        chatTab<
            OrganizerTabs.Chat,
            OrganizerEventScreen.Chat,
            OrganizerEventScreen.Channel,
            OrganizerEvent,
        >(
            OrganizerTabs.Chat,
            asOrganizer = true,
            tabsHost,
            repositories,
            currentUserId,
            channel = OrganizerEventScreen::Channel,
        )
        tab<OrganizerTabs.Sharing, OrganizerEventScreen.Sharing, OrganizerEvent>(
            OrganizerTabs.Sharing,
            tabsHost,
            built = true,
            content = { _, event ->
              SharingScreen(
                  viewModel =
                      viewModel(
                          factory =
                              EventCreatedViewModel.factory(
                                  repositories.eventRepository,
                                  event.eventId,
                              )
                      ),
                  sharer = eventSharer,
              )
            },
        )
      }
    }
  }
}

/**
 * Registers [tab] as its own graph, so it keeps its own back stack: its home screen, showing
 * [content], given its back stack entry and event route, under a bar with the event's name and a
 * back button leaving the event, and the [screens] opened on top of it. [topBarActions] gives the
 * actions on the right of the bar, such as a menu, for this tab only, or null for none; it is told
 * whether the tabs are hidden. [hidesTabs] tells whether the bar listing the event's tabs gives way
 * to [content], which is then alone.
 */
private inline fun <reified T : Tab, reified S : Destination, reified E : EventMode> NavGraphBuilder
    .tab(
    tab: Tab,
    host: EventTabsHost,
    built: Boolean = false,
    noinline topBarActions:
        @Composable
        (NavBackStackEntry, E, Boolean) -> (@Composable () -> Unit)? =
        { _, _, _ ->
          null
        },
    noinline hidesTabs: @Composable (NavBackStackEntry, E) -> Boolean = { _, _ -> false },
    noinline content: @Composable (NavBackStackEntry, E) -> Unit = { _, _ -> },
    crossinline screens: NavGraphBuilder.() -> Unit = {},
) {
  val nav = host.nav
  val navController = host.navController
  navigation<T>(startDestination = tab.home) {
    composable<S> { entry ->
      val event = eventRoute<E>(navController, entry)
      val tabsHidden = hidesTabs(entry, event)
      TabPage(
          tab,
          nav,
          event.eventTitle,
          host.switching.switcherOf<E>(navController, entry, tab),
          actions = topBarActions(entry, event, tabsHidden),
          showsTabs = !tabsHidden,
      ) { padding ->
        // Consumed, so the content, e.g. its imePadding, does not leave room for the bars again.
        Box(modifier = Modifier.padding(padding).consumeWindowInsets(padding)) {
          if (built) content(entry, event) else PlaceholderPage { content(entry, event) }
        }
      }
    }
    screens()
  }
}

/**
 * The key, in the saved state of an event's graph, of the mission its Map tab is asked to open: the
 * tabs share no ViewModel, and the Map's route takes no argument as the home of its tab.
 */
private const val OPEN_MISSION_KEY = "openMission"

/**
 * What a notification asks the screens of the event graph [E] under [key], such as [OPEN_DAY_KEY],
 * taken out as it is read so it is shown once: the screen keeps it from then on.
 */
private inline fun <reified E : Any, T> eventRequest(
    navController: NavHostController,
    key: String,
): T? = navController.getBackStackEntry<E>().savedStateHandle.remove<T>(key)

/**
 * The key, in the saved state of the organizer's Overview, of how many people the proposed schedule
 * just assigned: set when it is saved, then cleared once the Overview has said it.
 */
private const val SCHEDULE_SAVED_KEY = "scheduleSaved"

/**
 * Registers the Map [tab] of the event open in the graph [E], showing its missions on a map, the
 * user's position read from [locationProvider], and the people of the user's [audience] who share
 * their position. Without [audience], the map shows nobody.
 */
private inline fun <reified T : Tab, reified S : Destination, reified E : EventMode> NavGraphBuilder
    .mapTab(
    tab: Tab,
    host: EventTabsHost,
    repositories: RepositoryProvider,
    noinline currentUserId: () -> String?,
    locationProvider: LocationProvider,
    audience: MapAudienceSource? = null,
) {
  val nav = host.nav
  val navController = host.navController
  navigation<T>(startDestination = tab.home) {
    composable<S> { entry ->
      val event = eventRoute<E>(navController, entry)
      val viewModel: MapViewModel =
          viewModel(
              factory =
                  MapViewModel.factory(
                      event.eventId,
                      repositories.eventRepository,
                      repositories.missionRepository,
                      currentUserId,
                      repositories.minuteClock,
                      locationProvider,
                      liveLocations = repositories.liveLocationRepository,
                      audience = audience,
                      userRepository = repositories.userRepository,
                  )
          )
      // A mission another tab asked to show, such as the now card's "View on map": read once, so
      // coming back to the map later does not open it again.
      val handle = remember(entry) { navController.getBackStackEntry<E>().savedStateHandle }
      val missionToOpen by handle.getStateFlow<String?>(OPEN_MISSION_KEY, null).collectAsState()
      LaunchedEffect(missionToOpen) {
        missionToOpen?.let {
          viewModel.openMission(it)
          handle[OPEN_MISSION_KEY] = null
        }
      }
      TabPage(
          tab,
          nav,
          event.eventTitle,
          host.switching.switcherOf<E>(navController, entry, tab),
      ) { padding ->
        MapScreen(viewModel = viewModel, contentPadding = padding)
      }
    }
  }
}

/**
 * Registers the Chat [tab] of the event open in the graph [E]: the event's channels and the team
 * channels the user can open, every team's for its organizer ([asOrganizer]), and on top of it the
 * channel picked, as the destination [channel] makes of its kind, team id (for a team's channel)
 * and name, under a bar with that name, where the organizer may announce in the event's channels.
 */
private inline fun <
    reified T : Tab,
    reified S : Destination,
    reified C : ChannelScreen,
    reified E : EventMode,
> NavGraphBuilder.chatTab(
    tab: Tab,
    asOrganizer: Boolean,
    host: EventTabsHost,
    repositories: RepositoryProvider,
    noinline currentUserId: () -> String?,
    noinline channel: (kind: ChannelKind, teamId: String?, name: String?) -> C,
) {
  val nav = host.nav
  val navController = host.navController
  tab<T, S, E>(
      tab,
      host,
      built = true,
      content = { entry, event ->
        ChatChannelsScreen(
            viewModel =
                viewModel(
                    factory =
                        ChatChannelsViewModel.factory(
                            event.eventId,
                            asOrganizer,
                            repositories,
                            currentUserId,
                        )
                ),
            onOpenChannel = { kind, teamId, name ->
              // A second channel tapped before the first opens would reuse its entry, with the
              // first channel's ViewModel: only the list still on top may open one.
              if (entry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                nav.navigateTo(channel(kind, teamId, name))
              }
            },
        )
      },
  ) {
    composable<C> { entry ->
      val event = eventRoute<E>(navController, entry)
      val route = remember(entry) { entry.toRoute<C>() }
      val chat: TeamChatViewModel =
          viewModel(
              factory =
                  TeamChatViewModel.factory(
                      route.channelId(event.eventId),
                      asOrganizer,
                      repositories,
                      currentUserId,
                  )
          )
      // A team's channel opened without its name shows the team's once read.
      val chatState by chat.uiState.collectAsState()
      val title = route.name ?: chatState.teamName ?: stringResource(R.string.chat_channel_team)
      Scaffold(topBar = { ShifterTopBar(title, onBack = nav::goBack) }) { padding ->
        TeamChatScreen(
            viewModel = chat,
            channelName = title,
            eventName = event.eventTitle,
            // The bar's height is already taken, so the field only rises by the keyboard's.
            modifier = Modifier.padding(padding).consumeWindowInsets(padding),
        )
      }
    }
  }
}

/** The event open in the graph [E], decoded once and kept for [entry]. */
@Composable
private inline fun <reified E : EventMode> eventRoute(
    navController: NavHostController,
    entry: NavBackStackEntry,
): E = remember(navController, entry) { navController.getBackStackEntry<E>().toRoute<E>() }

/** Goes back from an event to the list of events it was opened from. */
private fun NavigationActions.leaveEvent(set: TabSet) {
  when (set) {
    VolunteerTabs -> backTo(Volunteer.Events)
    OrganizerTabs -> backTo(Organizer.Events)
  }
}

/**
 * Reloads [viewModel] each time its list comes back on top, so it shows what changed while another
 * screen was open, such as a request just sent. The first resume is skipped, since the ViewModel
 * already loads once created.
 */
@Composable
private fun RefreshOnReturn(viewModel: MyEventsViewModel) = RefreshOnReturn(viewModel::refresh)

/** Calls [refresh] each time the screen comes back on top, but not when it is first shown. */
@Composable
private fun RefreshOnReturn(refresh: () -> Unit) {
  // Saveable, as the list leaves the composition while another screen is on top of it.
  var shownOnce by rememberSaveable { mutableStateOf(false) }
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (shownOnce) refresh() else shownOnce = true }
}

/**
 * The mission form of the event [eventId], for its organizer or the manager of one of its teams:
 * the form itself offers each only what they may create. It adds a mission, or edits [missionId]
 * when given.
 *
 * @param onBack goes back to the event's Overview, once the mission is saved or when the user
 *   leaves the form.
 */
@Composable
private fun AddMissionRoute(
    eventId: String,
    repositories: RepositoryProvider,
    currentUserId: () -> String?,
    onBack: () -> Unit,
    missionId: String? = null,
) {
  AddMissionScreen(
      viewModel =
          viewModel(
              factory =
                  AddMissionViewModel.factory(
                      eventId,
                      repositories.missionRepository,
                      repositories.eventRepository,
                      repositories.teamRepository,
                      RepositoryAssigneeCandidates(
                          repositories.teamRepository,
                          repositories.membershipRequestRepository,
                          repositories.shiftRepository,
                          repositories.userRepository,
                      ),
                      currentUserId,
                      missionId = missionId,
                  )
          ),
      // Back to the event's overview, the mission saved.
      onMissionSaved = { onBack() },
      onBack = onBack,
  )
}

/**
 * Sends a session whose deletion started to the screen that finishes it.
 *
 * A back stack saved by the activity reopens the destination it was on, skipping the loading screen
 * that decides whether the account may use the app, so the same gate is read here instead. The
 * manifest declares no configChanges, so every recreation reads it, a rotation included: the cached
 * tombstone, then the server. Only an account whose deletion started is navigated; an ordinary one
 * keeps the destination it was on.
 */
private suspend fun leaveARestoredSessionBeingDeleted(
    auth: AuthRepository,
    nav: NavigationActions,
    repositories: RepositoryProvider,
) {
  val uid = auth.currentUser()?.uid
  if (uid == null || nav.isInApp(Starting) || nav.isInApp(FinishingDeletion)) return
  val localData = repositories.accountLocalData
  val deleting = deletionStarted(uid, repositories.userRepository, localData, Dispatchers.IO)
  // The session is read again: it may have ended while the gate was read, and the account signed
  // in after it must never be sent to another account's deletion.
  if (deleting && auth.currentUser()?.uid == uid && !nav.isInApp(FinishingDeletion)) {
    nav.enterApp(FinishingDeletion)
  }
}

/**
 * Keeps an organizer on the page that finishes the deletion of the event they are in, while it is
 * unfinished: whichever way they came in (their events, the switcher of the bar, or a notification
 * opening another tab), any screen of the event but its Overview sends them back to it. The
 * Overview ViewModel that says so is the event graph's, which the Overview shares.
 */
@Composable
private fun KeepAnUnfinishedDeletionOnItsPage(
    navController: NavHostController,
    nav: NavigationActions,
    repositories: RepositoryProvider,
    currentUserId: () -> String?,
) {
  val entry = navController.currentBackStackEntryAsState().value ?: return
  if (entry.destination.hierarchy.none { it.hasRoute(OrganizerEvent::class) }) return
  val event = eventRoute<OrganizerEvent>(navController, entry)
  val state =
      organizerOverviewViewModel(navController, entry, event.eventId, repositories, currentUserId)
          .uiState
          .collectAsState()
  val unfinished by remember(state) { derivedStateOf { state.value.deletion.isUnfinished } }
  val onOverview = entry.destination.hasRoute(OrganizerEventScreen.Overview::class)
  // Keyed by the screen too, so a redirection that did not take place is tried again.
  LaunchedEffect(unfinished, entry) {
    if (unfinished && !onOverview) nav.switchTab(OrganizerTabs.Overview)
  }
}

/**
 * The organizer's Overview ViewModel of the event [eventId], kept by the event's graph that [entry]
 * is in rather than by the Overview: the screen, the menu in the top bar, the bar of tabs and the
 * guard of an unfinished deletion all get the same one, even from another tab.
 */
@Composable
private fun organizerOverviewViewModel(
    navController: NavHostController,
    entry: NavBackStackEntry,
    eventId: String,
    repositories: RepositoryProvider,
    currentUserId: () -> String?,
): OrganizerOverviewViewModel =
    viewModel(
        viewModelStoreOwner =
            remember(navController, entry) { navController.getBackStackEntry<OrganizerEvent>() },
        factory =
            OrganizerOverviewViewModel.factory(
                eventId,
                repositories,
                RepositoryAssigneeCandidates(
                    repositories.teamRepository,
                    repositories.membershipRequestRepository,
                    repositories.shiftRepository,
                    repositories.userRepository,
                ),
                currentUserId,
            ),
    )

/**
 * The actions of the top bar of the Overview of [eventId]: the menu to delete the event. It shares
 * the screen's ViewModel, which it asks to delete. It stays under the dialogs, which take every
 * touch, and goes, with its bubble, with the Overview: once [deletionHidesTheOverview], that is
 * once only finishing an unfinished deletion is left, or once the event is deleted.
 */
@Composable
private fun overviewTopBarActions(
    navController: NavHostController,
    entry: NavBackStackEntry,
    eventId: String,
    repositories: RepositoryProvider,
    currentUserId: () -> String?,
    deletionHidesTheOverview: Boolean,
): (@Composable () -> Unit)? {
  val viewModel =
      organizerOverviewViewModel(navController, entry, eventId, repositories, currentUserId)
  return if (deletionHidesTheOverview) null
  else {
    { DeleteEventMenu(onDelete = viewModel::askToDelete) }
  }
}

/**
 * Whether the deletion of the event hides its Overview, as [hidesTheOverview] says. Only a change
 * of this answer recomposes the caller, not each change of the Overview.
 */
@Composable
private fun OrganizerOverviewViewModel.deletionHidesTheOverview(): Boolean {
  val state = uiState.collectAsState()
  val hidden by remember(state) { derivedStateOf { state.value.deletion.hidesTheOverview } }
  return hidden
}

/** Stand-in for a screen that is not built yet: the padded page of its [content], if any. */
@Composable
private fun PlaceholderPage(content: @Composable () -> Unit) {
  Column(modifier = Modifier.fillMaxSize().padding(16.dp)) { content() }
}

/**
 * A tab of an event showing [content], under a top bar with its title, a way out of the event and
 * the [switcher] to the user's other events, and above the floating bar listing the other tabs of
 * the event. [content] fills the page, and gets the padding that keeps it clear of the bars.
 * [actions], if any, are shown on the right of the top bar. Without [showsTabs], the floating bar
 * is gone and [content] is the only screen of the event, as when only finishing its deletion is
 * left.
 */
@Composable
private fun TabPage(
    current: Tab,
    nav: NavigationActions,
    eventTitle: String,
    switcher: EventSwitcher,
    actions: (@Composable () -> Unit)? = null,
    showsTabs: Boolean = true,
    content: @Composable (PaddingValues) -> Unit,
) {
  BackHandler { nav.leaveEvent(current.set) }
  // Back from an event leads to the list of events, so the button shows a list.
  EventTopBarLayout(
      eventTitle,
      onBack = { nav.leaveEvent(current.set) },
      switcher,
      actions = actions,
  ) { topBar ->
    Scaffold(
        topBar = topBar,
        bottomBar = {
          if (showsTabs) ShifterNavigationBar(current.set.all, current, nav::switchTab)
        },
    ) { padding ->
      content(padding)
    }
  }
}

/**
 * What every tab of an event is given: the [nav]igation, its [navController], and the [switching]
 * to the user's other events from the title of its bar.
 */
private class EventTabsHost(
    val nav: NavigationActions,
    val navController: NavHostController,
    val switching: EventSwitching,
)

/**
 * Lets the title of an event's tabs switch to another of the user's events (#895): they are the
 * upcoming ones of the events list the event was opened from, read by its loader, and the one
 * picked is entered in the same mode, on the tab the user was on (#1133).
 */
private class EventSwitching(
    private val repositories: RepositoryProvider,
    private val currentUserId: () -> String?,
    private val nav: NavigationActions,
) {

  /**
   * The switcher of the event open in the graph [E], shown on [entry], the root of its [tab]. Its
   * events are read once per visit of the event, in the graph's entry, which its tabs share.
   */
  @Composable
  inline fun <reified E : EventMode> switcherOf(
      navController: NavHostController,
      entry: NavBackStackEntry,
      tab: Tab,
  ): EventSwitcher {
    val graph = remember(navController, entry) { navController.getBackStackEntry<E>() }
    return switcherOf(eventRoute<E>(navController, entry), tab, graph)
  }

  /** The switcher of [event], shown on its [tab], whose events are kept in [owner]. */
  @Composable
  fun switcherOf(event: EventMode, tab: Tab, owner: ViewModelStoreOwner): EventSwitcher {
    val events: MyEventsViewModel =
        viewModel(
            viewModelStoreOwner = owner,
            // The menu shows no cover, so none is downloaded.
            factory = MyEventsViewModel.factory(loaderOf(event), covers = { null }),
        )
    val state by events.uiState.collectAsState()
    return EventSwitcher(
        events = state.switchable(event.eventId),
        currentId = event.eventId,
        onSelect = { card -> nav.switchEvent(event.another(card), tab) },
        isLoading = state.isLoading,
        loadFailed = state.loadFailed,
        onRetry = events::refresh,
    )
  }

  /** The loader of the events list [event] was opened from. */
  private fun loaderOf(event: EventMode): MyEventsLoader =
      when (event) {
        is VolunteerEvent ->
            StaffEventsLoader(
                repositories.eventRepository,
                repositories.membershipRequestRepository,
                repositories.teamRepository,
                currentUserId,
            )
        is OrganizerEvent -> OrganizerEventsLoader(repositories.eventRepository, currentUserId)
      }

  /** The event of [card], in the same mode as this one. */
  private fun EventMode.another(card: EventCardUi): EventMode =
      when (this) {
        is VolunteerEvent -> VolunteerEvent(card.id, card.title)
        is OrganizerEvent -> OrganizerEvent(card.id, card.title)
      }
}

/**
 * The join screen's ViewModel, kept in [owner], the join screen's entry, which the scan fills too.
 */
@Composable
private fun joinEventViewModel(
    owner: ViewModelStoreOwner,
    repositories: RepositoryProvider,
    currentUserId: () -> String?,
): JoinEventViewModel =
    viewModel(
        viewModelStoreOwner = owner,
        factory =
            JoinEventViewModel.factory(
                repositories.eventRepository,
                repositories.membershipRequestRepository,
                repositories.teamRepository,
                repositories.shiftRepository,
                currentUserId,
            ),
    )

/** The people the user blocked, where Back returns to Settings. */
@Composable
private fun BlockedPeopleDestination(
    repositories: RepositoryProvider,
    currentUserId: () -> String?,
    nav: NavigationActions,
) {
  BlockedPeopleRoute(
      viewModel =
          viewModel(
              factory =
                  BlockedPeopleViewModel.factory(
                      repositories.blockRepository,
                      repositories.userRepository,
                      currentUserId,
                  )
          ),
      onBack = nav::goBack,
  )
}
