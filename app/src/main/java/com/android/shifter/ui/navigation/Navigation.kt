// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.swent.shifter.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavHostController
import com.swent.shifter.R
import com.swent.shifter.model.chat.ChannelKind
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.notification.NotificationTarget
import com.swent.shifter.model.user.UserMode
import kotlinx.serialization.Serializable

/*
 * SignedOut
 *   └── SignIn
 * Starting: reads the mode saved on the profile, then enters Volunteer or Organizer
 * AcceptingTerms(mode): asks for the current terms, then enters mode, or ChoosingMode without one
 * ChoosingMode: asks a user without a profile Volunteer or Organizer, once
 * Volunteer
 *   ├── Events (VM-00) (+ Tutorial), ProfileSettings (+ BlockedPeople, Tutorial), QrApply (+ Scan)
 *   └── VolunteerEvent(eventId, eventTitle): Overview (VM-01) (+ AddMission, EditMission),
 *       Map, Chat (+ Channel)
 * Organizer
 *   ├── Events (OR-00) (+ Tutorial), ProfileSettings (+ BlockedPeople, Tutorial),
 *   │     CreateEvent → TeamSetup(eventId)
 *   │     → EventCreated(eventId)
 *   └── OrganizerEvent(eventId, eventTitle): Overview (+ AddMission, ManageTeams, ManageShifts,
 *       AutoSchedule), People, Map, Chat (+ Channel), Sharing
 *
 * Links between types are getters, not vals, to avoid initialization cycles.
 */

sealed interface App {
  val start: Any
}

sealed interface Destination {
  val title: String
}

sealed interface Tab {
  val home: Destination
  /** The name under its [icon] in the bar, shared by the tabs of both sets that open one screen. */
  @get:StringRes val label: Int
  val icon: ImageVector
  val testTag: String
  val set: TabSet
}

/** The tabs of one Event mode, in display order. */
sealed interface TabSet {
  val all: List<Tab>
  val home: Tab
}

/**
 * A chat channel opened on top of the Chat tab of either mode: the channel of the team [teamId] for
 * [ChannelKind.TEAM], or one of the event's for the other kinds, with no [teamId]. Its [name] is in
 * the route, so the bar shows it without loading the team; a team's channel opened without it, as
 * from the now card, shows the name of the team once read.
 */
sealed interface ChannelScreen : Destination {
  val kind: ChannelKind
  val teamId: String?
  val name: String?
  override val title: String
    get() = name.orEmpty()

  /** The channel this screen shows, in the event [eventId]. */
  fun channelId(eventId: String): ChatChannelId =
      when (kind) {
        ChannelKind.TEAM -> ChatChannelId.Team(eventId, checkNotNull(teamId))
        ChannelKind.GENERAL -> ChatChannelId.General(eventId)
        ChannelKind.ADMIN -> ChatChannelId.Admin(eventId)
      }
}

/**
 * The channel where a volunteer contacts the manager of [mission]: its team's, opened without a
 * name so the bar shows the team's once read. A mission without a team is managed by the organizer,
 * reached in the event's general channel, named [generalName].
 */
fun contactChannel(mission: Mission, generalName: String): VolunteerEventScreen.Channel =
    mission.teamId?.let { VolunteerEventScreen.Channel(ChannelKind.TEAM, it, name = null) }
        ?: VolunteerEventScreen.Channel(ChannelKind.GENERAL, null, generalName)

/**
 * One event opened in Event mode. Screens inside read [eventId] from this graph's back stack entry.
 */
sealed interface EventMode {
  val eventId: String
  /** The event's name, shown in the top bar of its tabs; passed when the event is opened. */
  val eventTitle: String
  val tabs: TabSet
  /** The events list this event is opened from. */
  val list: Destination
}

// ── Signed out ──────────────────────────────────────────────────────────────

@Serializable
data object SignedOut : App {
  override val start
    get() = SignIn

  /**
   * The only sign-in: the mode is the one saved on the profile, or chosen once in [ChoosingMode].
   */
  @Serializable
  data object SignIn : Destination {
    override val title = "Sign in"
  }
}

// ── Starting ────────────────────────────────────────────────────────────────

/** Opened at launch with a session, while the mode saved on the profile is read. */
@Serializable
data object Starting : App {
  override val start
    get() = Loading

  @Serializable
  data object Loading : Destination {
    override val title = "Loading"
  }
}

// ── Accepting the terms ─────────────────────────────────────────────────────

/**
 * Opened for a signed-in user who has not accepted the current terms of use and privacy policy:
 * they accept them, or sign out.
 *
 * @property mode the mode saved on the user's profile, entered once they accept, or `null` without
 *   a profile: they then go on to [ChoosingMode], which saves the acceptance with the profile.
 */
@Serializable
data class AcceptingTerms(val mode: UserMode?) : App {
  override val start
    get() = Terms

  @Serializable
  data object Terms : Destination {
    // "Our terms have changed" on screen for a user with a profile; the route has one title.
    override val title = "Before you start"
  }
}

// ── Choosing the mode ───────────────────────────────────────────────────────

/**
 * Opened for a signed-in user without a profile, once they accepted the terms in [AcceptingTerms]:
 * they choose Volunteer or Organizer once, and their profile is created with it.
 */
@Serializable
data object ChoosingMode : App {
  override val start
    get() = Choice

  @Serializable
  data object Choice : Destination {
    override val title = "Choose your mode"
  }
}

// ── Finishing a deletion ────────────────────────────────────────────────────

/**
 * Opened for a signed-in user whose account deletion started: they finish it or sign out, and the
 * app is never entered, since the account can no longer be used.
 */
@Serializable
data object FinishingDeletion : App {
  override val start
    get() = Finish

  @Serializable
  data object Finish : Destination {
    override val title = "Finish deleting your account"
  }
}

// ── Volunteer ───────────────────────────────────────────────────────────────

@Serializable
data object Volunteer : App {
  override val start
    get() = Events

  @Serializable
  data object Events : Destination {
    override val title = "My events"
  }

  @Serializable
  data object ProfileSettings : Destination {
    override val title = "Profile & Settings"
  }

  /** The people the user blocked, opened from [ProfileSettings]. */
  @Serializable
  data object BlockedPeople : Destination {
    override val title = "Blocked people"
  }

  /**
   * The tutorial of the mode, opened on top of [Events] the first time an account chooses the mode
   * on this phone, and from [ProfileSettings]: leaving it returns where it was opened.
   */
  @Serializable
  data object Tutorial : Destination {
    override val title = "Tutorial"
  }

  @Serializable
  data object QrApply : Destination {
    override val title = "Join an event"
  }

  @Serializable
  data object Scan : Destination {
    override val title = "Scan a QR code"
  }
}

@Serializable
data class VolunteerEvent(override val eventId: String, override val eventTitle: String) :
    EventMode {
  override val tabs
    get() = VolunteerTabs

  override val list
    get() = Volunteer.Events
}

object VolunteerTabs : TabSet {
  override val all
    get() = listOf(Overview, Map, Chat)

  override val home
    get() = Overview

  @Serializable
  data object Overview : Tab {
    override val home
      get() = VolunteerEventScreen.Overview

    override val label = R.string.navigation_tab_overview
    override val icon = Icons.Outlined.Dashboard
    override val testTag = NavigationTestTags.OVERVIEW_TAB
    override val set
      get() = VolunteerTabs
  }

  @Serializable
  data object Map : Tab {
    override val home
      get() = VolunteerEventScreen.Map

    override val label = R.string.navigation_tab_map
    override val icon = Icons.Filled.Map
    override val testTag = NavigationTestTags.MAP_TAB
    override val set
      get() = VolunteerTabs
  }

  @Serializable
  data object Chat : Tab {
    override val home
      get() = VolunteerEventScreen.Chat

    override val label = R.string.navigation_tab_chat
    override val icon = Icons.AutoMirrored.Filled.Chat
    override val testTag = NavigationTestTags.CHAT_TAB
    override val set
      get() = VolunteerTabs
  }
}

sealed interface VolunteerEventScreen : Destination {
  @Serializable
  data object Overview : VolunteerEventScreen {
    override val title = "Overview"
  }

  /** Mission creation form of a manager, opened on top of the event's Overview. */
  @Serializable
  data object AddMission : VolunteerEventScreen {
    override val title = "Add mission"
  }

  /** The same form editing [missionId], a mission of a team the manager leads. */
  @Serializable
  data class EditMission(val missionId: String) : VolunteerEventScreen {
    override val title
      get() = "Edit mission"
  }

  @Serializable
  data object Map : VolunteerEventScreen {
    override val title = "Map"
  }

  @Serializable
  data object Chat : VolunteerEventScreen {
    override val title = "Chat"
  }

  /** A chat channel, opened from the Chat tab. */
  @Serializable
  data class Channel(
      override val kind: ChannelKind,
      override val teamId: String?,
      override val name: String?,
  ) : VolunteerEventScreen, ChannelScreen
}

// ── Organizer ───────────────────────────────────────────────────────────────

@Serializable
data object Organizer : App {
  override val start
    get() = Events

  @Serializable
  data object Events : Destination {
    override val title = "My organized events"
  }

  @Serializable
  data object ProfileSettings : Destination {
    override val title = "Profile & Settings"
  }

  /** The people the user blocked, opened from [ProfileSettings]. */
  @Serializable
  data object BlockedPeople : Destination {
    override val title = "Blocked people"
  }

  /**
   * The tutorial of the mode, opened on top of [Events] the first time an account chooses the mode
   * on this phone, and from [ProfileSettings]: leaving it returns where it was opened.
   */
  @Serializable
  data object Tutorial : Destination {
    override val title = "Tutorial"
  }

  @Serializable
  data object CreateEvent : Destination {
    override val title = "Create event"
  }

  /**
   * Teams of the event [eventId] just created, in place of the creation form: the event is already
   * saved, so Back from here returns to the events list rather than to a form that would save it
   * again.
   */
  @Serializable
  data class TeamSetup(val eventId: String) : Destination {
    override val title
      get() = "Team setup"
  }

  /** Shows the join code of the event [eventId] just created, in place of the creation form. */
  @Serializable
  data class EventCreated(val eventId: String) : Destination {
    override val title
      get() = "Event created"
  }
}

@Serializable
data class OrganizerEvent(override val eventId: String, override val eventTitle: String) :
    EventMode {
  override val tabs
    get() = OrganizerTabs

  override val list
    get() = Organizer.Events
}

object OrganizerTabs : TabSet {
  override val all
    get() = listOf(Overview, People, Map, Chat, Sharing)

  override val home
    get() = Overview

  @Serializable
  data object Overview : Tab {
    override val home
      get() = OrganizerEventScreen.Overview

    override val label = R.string.navigation_tab_overview
    override val icon = Icons.Outlined.Dashboard
    override val testTag = NavigationTestTags.OVERVIEW_TAB
    override val set
      get() = OrganizerTabs
  }

  @Serializable
  data object People : Tab {
    override val home
      get() = OrganizerEventScreen.People

    override val label = R.string.navigation_tab_people
    override val icon = Icons.Filled.People
    override val testTag = NavigationTestTags.PEOPLE_TAB
    override val set
      get() = OrganizerTabs
  }

  @Serializable
  data object Map : Tab {
    override val home
      get() = OrganizerEventScreen.Map

    override val label = R.string.navigation_tab_map
    override val icon = Icons.Filled.Map
    override val testTag = NavigationTestTags.MAP_TAB
    override val set
      get() = OrganizerTabs
  }

  @Serializable
  data object Chat : Tab {
    override val home
      get() = OrganizerEventScreen.Chat

    override val label = R.string.navigation_tab_chat
    override val icon = Icons.AutoMirrored.Filled.Chat
    override val testTag = NavigationTestTags.CHAT_TAB
    override val set
      get() = OrganizerTabs
  }

  @Serializable
  data object Sharing : Tab {
    override val home
      get() = OrganizerEventScreen.Sharing

    override val label = R.string.navigation_tab_share
    override val icon = Icons.Filled.QrCode2
    override val testTag = NavigationTestTags.SHARING_TAB
    override val set
      get() = OrganizerTabs
  }
}

sealed interface OrganizerEventScreen : Destination {
  @Serializable
  data object Overview : OrganizerEventScreen {
    override val title = "Overview"
  }

  /** Mission creation form, opened on top of the event's Overview. */
  @Serializable
  data object AddMission : OrganizerEventScreen {
    override val title = "Add mission"
  }

  /** Edit form of the mission [missionId], opened on top of the event's Overview. */
  @Serializable
  data class EditMission(val missionId: String) : OrganizerEventScreen {
    override val title
      get() = "Edit mission"
  }

  /** Teams of an event that already exists, opened on top of its Overview. */
  @Serializable
  data object ManageTeams : OrganizerEventScreen {
    override val title = "Manage teams"
  }

  /** The 2 h slots of the event in a week grid, opened on top of its Overview. */
  @Serializable
  data object ManageShifts : OrganizerEventScreen {
    override val title = "Shifts"
  }

  /** The proposed schedule of the event, opened on top of its Overview by Generate schedule. */
  @Serializable
  data object AutoSchedule : OrganizerEventScreen {
    override val title = "Proposed schedule"
  }

  @Serializable
  data object People : OrganizerEventScreen {
    override val title = "People"
  }

  @Serializable
  data object Map : OrganizerEventScreen {
    override val title = "Map"
  }

  @Serializable
  data object Chat : OrganizerEventScreen {
    override val title = "Chat"
  }

  /** The event's join code and its QR code, to share with volunteers. */
  @Serializable
  data object Sharing : OrganizerEventScreen {
    override val title = "Share"
  }

  /** A chat channel, opened from the Chat tab. */
  @Serializable
  data class Channel(
      override val kind: ChannelKind,
      override val teamId: String?,
      override val name: String?,
  ) : OrganizerEventScreen, ChannelScreen
}

/**
 * Opens sign-in without a session. With one, [Starting] reads the mode saved on the profile before
 * entering it.
 */
fun startApp(isSignedIn: Boolean): App = if (isSignedIn) Starting else SignedOut

/** The app a user of [mode] enters. */
fun appOfMode(mode: UserMode): App =
    when (mode) {
      UserMode.VOLUNTEER -> Volunteer
      UserMode.ORGANIZER -> Organizer
    }

/** The tutorial of [mode], in the app of that mode. */
fun tutorialOf(mode: UserMode): Destination =
    when (mode) {
      UserMode.VOLUNTEER -> Volunteer.Tutorial
      UserMode.ORGANIZER -> Organizer.Tutorial
    }

/**
 * The names of an event's own channels, shown in the bar of one a notification opens, as the list
 * of channels names them.
 */
data class ChannelNames(val general: String, val admin: String)

/**
 * The key, in the saved state of an organizer's event graph, asking its People tab to open on the
 * membership requests rather than the participants, as a notification of new requests does.
 */
const val OPEN_REQUESTS_KEY = "openRequests"

/**
 * Whether this screen is in the Volunteer or the Organizer side of the app: past sign-in, the
 * loading of the profile and the choice of a mode, from My Events on.
 */
fun NavBackStackEntry.isInEventsApp(): Boolean =
    destination.hierarchy.any { it.hasRoute(Volunteer::class) || it.hasRoute(Organizer::class) }

/**
 * The key, in the saved state of a volunteer's event graph, asking its Planning to open on a day
 * rather than today, as a notification about a mission does: the day as `LocalDate.toString()`.
 */
const val OPEN_DAY_KEY = "openDay"

/**
 * The key, in the saved state of an event graph, asking its Overview to open on the missions of a
 * team, as a notification about that team does: the team's id. A volunteer who is not a manager has
 * no team filter, and ignores it.
 */
const val OPEN_TEAM_KEY = "openTeam"

/**
 * The key, in the saved state of an event graph, asking its Overview to show a mission, as a
 * notification about that mission does: the mission's id. The Overview of a manager or of the
 * organizer opens on its day, with every team listed, and brings it into view; a volunteer who is
 * not a manager ignores it.
 */
const val REVEAL_MISSION_KEY = "revealMission"

// ── Navigation actions ──────────────────────────────────────────────────────

@Composable
fun rememberNavigationActions(navController: NavHostController): NavigationActions =
    remember(navController) { NavigationActions(navController) }

open class NavigationActions(private val navController: NavHostController) {

  /** Clears the whole back stack: sign in, sign out, or switch between Volunteer and Organizer. */
  open fun enterApp(app: App) {
    navController.navigate(app) {
      popUpTo(navController.graph.id) { inclusive = true }
      launchSingleTop = true
    }
  }

  /**
   * Returns to sign-in when the session ends, unless already signed out: Settings navigates there
   * itself after signing out, and entering it twice would recreate the sign-in screen.
   */
  open fun exitToSignIn() {
    if (!isInApp(SignedOut)) enterApp(SignedOut)
  }

  /** Opens an event on top of its events list, replacing any event already open. */
  open fun enterEvent(event: EventMode) {
    // Clear by route class so tabs absent from the current graph are harmless.
    event.tabs.all.forEach { navController.clearBackStack(it::class) }
    navController.navigate(event) {
      popUpTo(event.list)
      launchSingleTop = true
    }
  }

  open fun exitEvent(event: EventMode) {
    navController.popBackStack(event.list, inclusive = false)
  }

  /** Each tab keeps its own stack. Tapping the current tab goes back to its root. */
  open fun switchTab(tab: Tab) {
    if (isOnTab(tab)) {
      navController.popBackStack(tab.home, inclusive = false)
      return
    }
    navController.navigate(tab) {
      popUpTo(tab.set.home.home) { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  /**
   * Opens [channel] on top of the root of the Chat [tab] of the mode, wherever the user is: a
   * channel left open there is dropped, so the one asked for gets its own screen rather than
   * reusing that channel's.
   */
  open fun openChannel(tab: Tab, channel: ChannelScreen) {
    navController.clearBackStack(tab::class)
    switchTab(tab)
    navigateTo(channel)
  }

  /**
   * Opens the screen of a notification tapped, [target], on top of the events list of its mode, so
   * Back leads there as if the user had opened it. A target of the other mode enters that mode for
   * this visit only: the mode saved on the profile does not change, so this works offline.
   *
   * @param channelNames the names of the event's own channels, for the bar of a channel opened.
   */
  open fun openTarget(target: NotificationTarget, channelNames: ChannelNames) {
    when (target) {
      is NotificationTarget.MyEvents -> enterApp(appOfMode(target.mode))
      is NotificationTarget.EventOverview -> {
        val event = enterEventOf(target.mode, target.eventId, target.eventTitle)
        target.teamId?.let { eventState(event)[OPEN_TEAM_KEY] = it }
      }
      is NotificationTarget.Planning -> {
        val event = enterEventOf(UserMode.VOLUNTEER, target.eventId, target.eventTitle)
        eventState(event)[OPEN_DAY_KEY] = target.day
      }
      is NotificationTarget.Mission -> {
        val event = enterEventOf(target.mode, target.eventId, target.eventTitle)
        eventState(event)[REVEAL_MISSION_KEY] = target.missionId
      }
      is NotificationTarget.Channel -> {
        val event = enterEventOf(target.mode, target.eventId, target.eventTitle)
        // A team's channel is opened without a name, so its bar shows the team's once read.
        val name =
            when (target.kind) {
              ChannelKind.TEAM -> null
              ChannelKind.GENERAL -> channelNames.general
              ChannelKind.ADMIN -> channelNames.admin
            }
        when (event) {
          is VolunteerEvent ->
              openChannel(
                  VolunteerTabs.Chat,
                  VolunteerEventScreen.Channel(target.kind, target.teamId, name),
              )
          is OrganizerEvent ->
              openChannel(
                  OrganizerTabs.Chat,
                  OrganizerEventScreen.Channel(target.kind, target.teamId, name),
              )
        }
      }
      is NotificationTarget.Requests -> {
        val event = enterEventOf(UserMode.ORGANIZER, target.eventId, target.eventTitle)
        eventState(event)[OPEN_REQUESTS_KEY] = true
        switchTab(OrganizerTabs.People)
      }
    }
  }

  /** The saved state of the graph of [event], just entered, where its screens read what to show. */
  private fun eventState(event: EventMode) =
      when (event) {
        is VolunteerEvent -> navController.getBackStackEntry<VolunteerEvent>().savedStateHandle
        is OrganizerEvent -> navController.getBackStackEntry<OrganizerEvent>().savedStateHandle
      }

  /** Enters the app of [mode], then opens the event [eventId] in it, on its Overview. */
  private fun enterEventOf(mode: UserMode, eventId: String, eventTitle: String): EventMode {
    enterApp(appOfMode(mode))
    val event =
        when (mode) {
          UserMode.VOLUNTEER -> VolunteerEvent(eventId, eventTitle)
          UserMode.ORGANIZER -> OrganizerEvent(eventId, eventTitle)
        }
    enterEvent(event)
    return event
  }

  /**
   * Whether the user is in the Volunteer or the Organizer app, where the screen of a notification
   * may open, rather than signing in or choosing their mode.
   */
  open fun isInEitherApp(): Boolean = isInApp(Volunteer) || isInApp(Organizer)

  open fun navigateTo(destination: Destination) {
    navController.navigate(destination) { launchSingleTop = true }
  }

  /** Opens the Settings of the mode the current screen belongs to, so as not to leave that mode. */
  open fun openSettings() {
    navigateTo(if (isInApp(Organizer)) Organizer.ProfileSettings else Volunteer.ProfileSettings)
  }

  /** Ignored during a transition, so a double tap doesn't pop two screens. */
  open fun goBack() {
    if (navController.currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) {
      navController.popBackStack()
    }
  }

  open fun backTo(destination: Destination) {
    navController.popBackStack(destination, inclusive = false)
  }

  /** Whether the current screen belongs to [app]. */
  open fun isInApp(app: App): Boolean =
      navController.currentDestination?.hierarchy?.any { it.hasRoute(app::class) } == true

  private fun isOnTab(tab: Tab): Boolean =
      navController.currentDestination?.hierarchy?.any { it.hasRoute(tab::class) } == true
}
