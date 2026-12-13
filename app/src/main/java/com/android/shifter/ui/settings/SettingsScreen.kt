// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import androidx.annotation.StringRes
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.swent.shifter.R
import com.swent.shifter.model.notification.NotificationKind
import com.swent.shifter.model.notification.channelDescription
import com.swent.shifter.model.notification.channelDescriptionArgs
import com.swent.shifter.model.notification.channelName
import com.swent.shifter.model.theme.ThemeChoice
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.ui.components.FailureSnackbar
import com.swent.shifter.ui.components.ShifterTopBar
import com.swent.shifter.ui.components.showFailure
import com.swent.shifter.ui.legal.LegalPage
import com.swent.shifter.ui.legal.LegalPageRow
import com.swent.shifter.ui.permission.openAppSettings
import com.swent.shifter.ui.theme.ShifterTheme
import com.swent.shifter.ui.theme.shifterColors

object SettingsScreenTestTags {
  const val SCREEN = "SettingsScreen"
  const val SIGN_OUT_BUTTON = "SettingsSignOutButton"
  const val CHANGE_MODE_BUTTON = "SettingsChangeModeButton"
  const val LOCATION_SHARING_SWITCH = "SettingsLocationSharingSwitch"
  const val LOCATION_SHARING_NOTICE = "SettingsLocationSharingNotice"
  const val NOTIFICATIONS_NOTICE = "SettingsNotificationsNotice"
  const val NOTIFICATIONS_OFF_BANNER = "SettingsNotificationsOffBanner"
  const val OPEN_NOTIFICATION_SETTINGS_BUTTON = "SettingsOpenNotificationSettingsButton"
  const val PRIVACY_POLICY = "SettingsPrivacyPolicy"
  const val TERMS_OF_USE = "SettingsTermsOfUse"
  const val BLOCKED_PEOPLE = "SettingsBlockedPeople"
  const val DELETE_ACCOUNT = "SettingsDeleteAccount"
  const val REPLAY_TUTORIAL = "SettingsReplayTutorial"

  /** The row naming the theme in use, which opens the menu of them all. */
  const val THEME = "SettingsTheme"

  /** An entry of the theme menu, one per theme offered. */
  fun theme(choice: ThemeChoice) = "SettingsTheme_${choice.name}"

  /** What the Appearance section says when a theme could not be kept on the phone. */
  const val THEME_NOTICE = "SettingsThemeNotice"

  fun notificationGroup(group: NotificationGroup) = "SettingsNotificationGroup_${group.name}"

  fun notificationSwitch(kind: NotificationKind) = "SettingsNotificationSwitch_${kind.name}"
}

/**
 * [SettingsScreen] wired to its [SettingsViewModel]: signs the user out, then calls [onSignedOut]
 * so the caller can leave the signed-in graph, or changes their mode, then calls [onModeChanged]
 * with the new one. A failed sign-out is said in the Snackbar, whose Retry signs out again.
 * [onOpenBlockedPeople] opens the list of the people the user blocked, and [onReplayTutorial] the
 * tutorial of the mode.
 */
@Composable
fun SettingsRoute(
    onBack: () -> Unit,
    onSignedOut: () -> Unit,
    onModeChanged: (UserMode) -> Unit,
    onOpenBlockedPeople: () -> Unit,
    onReplayTutorial: () -> Unit,
    viewModel: SettingsViewModel,
    deletion: AccountDeletionViewModel,
    onDeletionStarted: () -> Unit,
    credentialManager: CredentialManager = CredentialManager.create(LocalContext.current),
) {
  val context = LocalContext.current
  val uiState by viewModel.uiState.collectAsState()
  val deletionState by deletion.state.collectAsState()
  var asking by rememberSaveable { mutableStateOf(false) }
  val snackbarHostState = remember { SnackbarHostState() }
  val deletionFailed = stringResource(R.string.delete_account_failed)
  // Whether a deletion has run since the dialog opened, so that a return to Idle is read as
  // a picker closed by hand and not as a failure just answered.
  var wasRunning by remember { mutableStateOf(false) }
  val retry = stringResource(R.string.retry)
  val deleting = deletionState is AccountDeletionState.Running
  // The button and the Retry of a failed sign-out wait for the same actions to end.
  val signOut = { if (canSignOut(uiState, deleting)) viewModel.signOut(credentialManager) }
  // Read again on each resume, so the banner leaves once notifications are turned on in Android,
  // where its button leads, without restarting the app (#764).
  var notificationsOn by remember { mutableStateOf(context.notificationsEnabled()) }
  LifecycleResumeEffect(Unit) {
    notificationsOn = context.notificationsEnabled()
    onPauseOrDispose {}
  }

  LaunchedEffect(uiState.modeChanged) {
    uiState.modeChanged?.let {
      onModeChanged(it)
      viewModel.onModeChangeHandled()
    }
  }

  FailureSnackbar(
      failure = uiState.signOutFailure,
      message = stringResource(R.string.settings_sign_out_failed),
      hostState = snackbarHostState,
      onShown = viewModel::onErrorShown,
      onRetry = { signOut() },
  )

  LaunchedEffect(uiState.signedOut) {
    if (uiState.signedOut) {
      onSignedOut()
      viewModel.onSignedOutHandled()
    }
  }

  // The ViewModel Settings opens starts Idle, so every state below belongs to a deletion of its
  // own: nothing of this screen has to outlive a recreation to know that.
  LaunchedEffect(deletionState) {
    when (val current = deletionState) {
      // The account is gone and the session with it, so sign-in is all that is left.
      is AccountDeletionState.Finished -> onSignedOut()
      // The picker was closed by hand: nothing was asked of the server, and nothing is said.
      is AccountDeletionState.Idle -> if (wasRunning) asking = false
      is AccountDeletionState.Running -> wasRunning = true
      // An attempt that destroyed nothing, which the user is told of and may make again.
      is AccountDeletionState.Failed -> {
        asking = false
        // Said once and then forgotten, whether or not Retry asks again, so neither a
        // return to Settings nor a recreation reports an attempt already answered.
        val retried = snackbarHostState.showFailure(deletionFailed, retry)
        wasRunning = false
        deletion.failureShown()
        asking = retried
      }
      // Started, or impossible to prove it did not: the app is closed to the account from here on.
      is AccountDeletionState.MustFinish,
      is AccountDeletionState.Unreachable -> onDeletionStarted()
      // The events go first either way; a deletion already started is finished from its own screen.
      is AccountDeletionState.OwnsEvents -> if (current.mustFinish) onDeletionStarted()
      else -> Unit
    }
  }

  if (asking) {
    DeleteAccountDialog(
        state = deletionState,
        onConfirm = { deletion.start(context, credentialManager) },
        onDismiss = { asking = false },
    )
  }

  SettingsScreen(
      state = uiState,
      onBack = onBack,
      onChangeMode = viewModel::changeMode,
      onSignOut = signOut,
      onReplayTutorial = onReplayTutorial,
      onLocationSharingChange = viewModel::setLocationSharing,
      onNotificationChange = viewModel::setNotificationEnabled,
      onThemeChange = viewModel::setTheme,
      notificationsOff = !notificationsOn,
      onOpenNotificationSettings = context::openAppSettings,
      onOpenBlockedPeople = onOpenBlockedPeople,
      onDeleteAccount = { asking = true },
      deleting = deleting,
      snackbarHostState = snackbarHostState,
  )
}

/**
 * Profile & Settings screen (Figma "Shifter · Settings"): the Appearance section, with the theme
 * the app draws itself in, then the Notifications section, with one switch per kind of notification
 * of the mode, then the Privacy and safety section, with the location sharing switch and the people
 * blocked, then the About section, with the privacy policy, the terms of use and the tutorial of
 * the mode, then the change of mode and the Sign out action.
 *
 * Stateless: the caller changes the mode, signs the user out and navigates, and saves the switches.
 */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onBack: () -> Unit,
    onChangeMode: () -> Unit,
    onSignOut: () -> Unit,
    onReplayTutorial: () -> Unit,
    modifier: Modifier = Modifier,
    onLocationSharingChange: (Boolean) -> Unit = {},
    onNotificationChange: (NotificationKind, Boolean) -> Unit = { _, _ -> },
    onThemeChange: (ThemeChoice) -> Unit = {},
    /** True when Android shows no notification of Shifter, whatever the switches say. */
    notificationsOff: Boolean = false,
    onOpenNotificationSettings: () -> Unit = {},
    onOpenBlockedPeople: () -> Unit = {},
    onDeleteAccount: () -> Unit = {},
    /** True while a deletion runs: every action that would leave or change the account waits. */
    deleting: Boolean = false,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
  Scaffold(
      modifier = modifier.fillMaxSize().testTag(SettingsScreenTestTags.SCREEN),
      containerColor = MaterialTheme.colorScheme.background,
      snackbarHost = { SnackbarHost(snackbarHostState) },
      topBar = { ShifterTopBar(title = stringResource(R.string.settings_title), onBack = onBack) },
  ) { padding ->
    Column(
        modifier = Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
      AppearanceSection(state, onThemeChange)
      NotificationsSection(
          state,
          onNotificationChange,
          notificationsOff,
          onOpenNotificationSettings,
      )
      // In both modes: the position is published whatever the mode, since the same account may
      // volunteer at another event, and the sharing indicator opens this screen to stop it.
      PrivacySection(state, onLocationSharingChange, onOpenBlockedPeople)
      AboutSection(state.mode, onReplayTutorial, snackbarHostState)
      ChangeModeButton(
          mode = state.mode,
          enabled = !state.changingMode && !deleting,
          onClick = onChangeMode,
      )
      SignOutButton(enabled = canSignOut(state, deleting), onClick = onSignOut)
      DeleteAccountButton(enabled = !deleting, onClick = onDeleteAccount)
    }
  }
}

/**
 * Whether signing out may start, for the button and the Retry of a failed sign-out alike: not while
 * a deletion runs, nor while a change of location sharing is saved, which would make its remaining
 * reads fail before anything is written, with the error shown on a screen already left. Waiting is
 * bounded: once written, the change is either confirmed or queued by Firestore.
 */
private fun canSignOut(state: SettingsUiState, deleting: Boolean): Boolean =
    !state.savingLocationSharing && !deleting

/** Switches to the mode other than [mode]. */
@Composable
private fun ChangeModeButton(mode: UserMode, enabled: Boolean, onClick: () -> Unit) {
  OutlinedButton(
      onClick = onClick,
      enabled = enabled,
      modifier =
          Modifier.fillMaxWidth().height(48.dp).testTag(SettingsScreenTestTags.CHANGE_MODE_BUTTON),
      shape = RoundedCornerShape(16.dp),
  ) {
    Text(
        text =
            stringResource(
                when (mode) {
                  UserMode.VOLUNTEER -> R.string.settings_switch_to_organizer
                  UserMode.ORGANIZER -> R.string.settings_switch_to_volunteer
                }
            ),
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
    )
  }
}

/** Figma "Settings section": a muted title over [content], its cards of rows and their notes. */
@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
        text = title.uppercase(),
        color = MaterialTheme.shifterColors.mutedText,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
    )
    content()
  }
}

/** Figma "Grouped preferences": the rows of [content] on one rounded card. */
@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
  Column(
      modifier =
          Modifier.fillMaxWidth()
              .clip(RoundedCornerShape(22.dp))
              .background(MaterialTheme.colorScheme.surfaceContainer),
      content = content,
  )
}

/** What a section tells about its switches, in red when [isError]. */
@Composable
private fun SettingsNotice(
    message: String,
    isError: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
) {
  Text(
      text = message,
      fontSize = 11.sp,
      lineHeight = 16.sp,
      color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
      modifier = modifier.testTag(testTag),
  )
}

/**
 * Figma "Settings section" Privacy and safety: the location sharing switch, then the row that opens
 * the people blocked.
 */
@Composable
private fun PrivacySection(
    state: SettingsUiState,
    onLocationSharingChange: (Boolean) -> Unit,
    onOpenBlockedPeople: () -> Unit,
) {
  SettingsSection(stringResource(R.string.settings_privacy_section)) {
    SettingsCard {
      LocationSharingRow(state, onLocationSharingChange)
      HorizontalDivider(
          modifier = Modifier.padding(horizontal = 14.dp),
          color = MaterialTheme.colorScheme.outlineVariant,
      )
      BlockedPeopleRow(onOpenBlockedPeople)
    }
  }
}

/**
 * Figma "Settings section" Appearance: the theme the app draws itself in, and what to do when the
 * last one could not be kept on the phone.
 */
@Composable
private fun AppearanceSection(state: SettingsUiState, onThemeChange: (ThemeChoice) -> Unit) {
  SettingsSection(stringResource(R.string.settings_appearance_section)) {
    SettingsCard { ThemeRow(state.theme, onThemeChange) }
    if (state.themeSaveFailed) {
      SettingsNotice(
          message = stringResource(R.string.settings_theme_save_failed),
          isError = true,
          testTag = SettingsScreenTestTags.THEME_NOTICE,
          modifier = Modifier.padding(horizontal = 14.dp),
      )
    }
  }
}

/**
 * Figma "Settings row" Theme: its name, then the [theme] in use and, under it, the menu offering
 * the others, on the card's own surface and type. The whole row opens it, so TalkBack reads the row
 * as one.
 */
@Composable
private fun ThemeRow(theme: ThemeChoice, onChange: (ThemeChoice) -> Unit) {
  // Saved, so a rotation keeps the menu open on what was being picked.
  var expanded by rememberSaveable { mutableStateOf(false) }
  val colors = MaterialTheme.colorScheme
  Row(
      modifier =
          Modifier.fillMaxWidth()
              .clickable(
                  role = Role.DropdownList,
                  onClickLabel = stringResource(R.string.settings_theme_choose),
              ) {
                expanded = true
              }
              .padding(horizontal = 14.dp, vertical = THEME_ROW_PADDING)
              .testTag(SettingsScreenTestTags.THEME),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
        text = stringResource(R.string.settings_theme_title),
        modifier = Modifier.weight(1f),
        color = colors.onSurface,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold,
    )
    // The selector and its menu are as wide as each other, so the menu opens under the selector,
    // flush with it on both sides, rather than from the left of the row.
    Box(modifier = Modifier.width(THEME_MENU_WIDTH)) {
      Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
            text = stringResource(theme.label),
            color = colors.onSurfaceVariant,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        Icon(
            Icons.Filled.KeyboardArrowDown,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
      }
      ThemeMenu(
          expanded = expanded,
          theme = theme,
          onChange = {
            onChange(it)
            expanded = false
          },
          onDismiss = { expanded = false },
      )
    }
  }
}

/**
 * Figma "Theme menu": every theme on the card's own surface, the one in use carrying the weight the
 * rows give a title. As wide as the selector it opens under, and under the card rather than over
 * the row, so the two read as one setting. No outline: the surface carries it in the dark theme and
 * the shadow, all the white one needs over a white card, in the light one.
 */
@Composable
private fun ThemeMenu(
    expanded: Boolean,
    theme: ThemeChoice,
    onChange: (ThemeChoice) -> Unit,
    onDismiss: () -> Unit,
) {
  DropdownMenu(
      expanded = expanded,
      onDismissRequest = onDismiss,
      modifier = Modifier.width(THEME_MENU_WIDTH),
      offset = DpOffset(0.dp, THEME_ROW_PADDING + 4.dp),
      shape = RoundedCornerShape(16.dp),
      containerColor = MaterialTheme.shifterColors.menuBackground,
      shadowElevation = 3.dp,
  ) {
    ThemeChoice.entries.forEach { choice ->
      val chosen = choice == theme
      DropdownMenuItem(
          text = {
            Text(
                text = stringResource(choice.label),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                // The weight rather than the primary blue, which does not reach 4.5:1 on the menu
                // in the dark theme.
                fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
            )
          },
          onClick = { onChange(choice) },
          contentPadding = PaddingValues(horizontal = 14.dp),
          // The weight is the only visual sign of it, so it is said out loud too.
          modifier =
              Modifier.testTag(SettingsScreenTestTags.theme(choice)).semantics {
                selected = chosen
              },
      )
    }
  }
}

/** Above and below the content of the theme row, which its menu clears to sit under the card. */
private val THEME_ROW_PADDING = 16.dp

/** Wide enough for the longest theme, so the selector and its menu line up on both sides. */
private val THEME_MENU_WIDTH = 160.dp

@get:StringRes
private val ThemeChoice.label: Int
  get() =
      when (this) {
        ThemeChoice.SYSTEM -> R.string.settings_theme_system
        ThemeChoice.DARK -> R.string.settings_theme_dark
        ThemeChoice.LIGHT -> R.string.settings_theme_light
      }

/**
 * Figma "Settings section" Notifications: one switch per kind, in the groups of the mode (see
 * [NotificationGroup.shownIn]), then where the choices are saved and why they could not be read.
 * Above them, while Android shows no notification of Shifter, the [NotificationsOffBanner].
 */
@Composable
private fun NotificationsSection(
    state: SettingsUiState,
    onChange: (NotificationKind, Boolean) -> Unit,
    notificationsOff: Boolean,
    onOpenSettings: () -> Unit,
) {
  SettingsSection(stringResource(R.string.settings_notifications_section)) {
    // The switches stay as they are: they keep the user's choices for when notifications are back.
    if (notificationsOff) NotificationsOffBanner(onOpenSettings)
    NotificationGroup.shownIn(state.mode).forEach { group ->
      Column(
          modifier = Modifier.testTag(SettingsScreenTestTags.notificationGroup(group)),
          verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
            text = stringResource(group.title),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 6.dp),
        )
        SettingsCard {
          group.kinds.forEachIndexed { index, kind ->
            if (index > 0) {
              HorizontalDivider(
                  modifier = Modifier.padding(horizontal = 14.dp),
                  color = MaterialTheme.colorScheme.outlineVariant,
              )
            }
            NotificationRow(kind, state, onChange)
          }
        }
      }
    }
    Text(
        text = stringResource(R.string.settings_notifications_help),
        color = MaterialTheme.shifterColors.mutedText,
        fontSize = 11.sp,
        lineHeight = 16.sp,
    )
    state.notificationsNotice
        ?.takeIf { state.notificationsNoticeKind == null }
        ?.let { notice ->
          SettingsNotice(
              message = stringResource(notice.message),
              isError = true,
              testTag = SettingsScreenTestTags.NOTIFICATIONS_NOTICE,
              modifier = Modifier.padding(horizontal = 14.dp),
          )
        }
  }
}

/**
 * Figma "Settings row" of a kind: its name, when it is sent and a refusal, then its switch, shown
 * on but disabled until the choices are read. The whole row toggles, so TalkBack reads it as one.
 */
@Composable
private fun NotificationRow(
    kind: NotificationKind,
    state: SettingsUiState,
    onChange: (NotificationKind, Boolean) -> Unit,
) {
  val disabled = state.disabledNotifications
  val checked = kind !in disabled.orEmpty()
  val enabled = disabled != null
  Row(
      modifier =
          Modifier.fillMaxWidth()
              .toggleable(
                  value = checked,
                  enabled = enabled,
                  role = Role.Switch,
                  onValueChange = { onChange(kind, it) },
              )
              .padding(14.dp)
              .testTag(SettingsScreenTestTags.notificationSwitch(kind)),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
      Text(
          text = stringResource(kind.channelName),
          color = MaterialTheme.colorScheme.onSurface,
          fontSize = 13.sp,
          lineHeight = 18.sp,
          fontWeight = FontWeight.SemiBold,
      )
      Text(
          text = stringResource(kind.channelDescription, *kind.channelDescriptionArgs),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          fontSize = 11.sp,
          lineHeight = 16.sp,
      )
      state.notificationsNotice
          ?.takeIf { state.notificationsNoticeKind == kind }
          ?.let { notice ->
            SettingsNotice(
                message = stringResource(notice.message),
                isError = true,
                testTag = SettingsScreenTestTags.NOTIFICATIONS_NOTICE,
            )
          }
    }
    Switch(checked = checked, onCheckedChange = null, enabled = enabled)
  }
}

/**
 * Figma "Settings row" Location: an icon, the setting, its explanation and its notice, then the
 * switch. The notice stays under the switch, as a notification's does, rather than below the card,
 * where it would read as one about the people blocked.
 */
@Composable
private fun LocationSharingRow(state: SettingsUiState, onChange: (Boolean) -> Unit) {
  IconSettingsRow(
      tileColor = MaterialTheme.shifterColors.locationIconBackground,
      title = stringResource(R.string.settings_location_sharing_title),
      // An organizer is told why the setting is theirs: it follows the person, not the mode (#901).
      explanation =
          stringResource(
              if (state.mode == UserMode.ORGANIZER)
                  R.string.settings_location_sharing_explanation_organizer
              else R.string.settings_location_sharing_explanation
          ),
      icon = {
        Icon(
            painter = painterResource(R.drawable.ic_location_target),
            contentDescription = null,
            tint = MaterialTheme.shifterColors.locationIcon,
        )
      },
      notice = {
        state.locationSharingNotice?.let { notice ->
          SettingsNotice(
              message = stringResource(notice.message),
              isError = notice != LocationSharingNotice.SAVED_OFFLINE,
              testTag = SettingsScreenTestTags.LOCATION_SHARING_NOTICE,
          )
        }
      },
  ) {
    Switch(
        checked = state.locationSharing == true,
        onCheckedChange = onChange,
        enabled = state.locationSharing != null && !state.savingLocationSharing,
        modifier = Modifier.testTag(SettingsScreenTestTags.LOCATION_SHARING_SWITCH),
    )
  }
}

/** Figma "Settings row" Blocked people: an icon, what it holds, and a chevron to open the list. */
@Composable
private fun BlockedPeopleRow(onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  IconSettingsRow(
      tileColor = colors.errorContainer,
      title = stringResource(R.string.settings_blocked_people),
      explanation = stringResource(R.string.settings_blocked_people_explanation),
      modifier =
          Modifier.clickable(
                  role = Role.Button,
                  onClickLabel = stringResource(R.string.settings_blocked_people_open),
                  onClick = onClick,
              )
              .testTag(SettingsScreenTestTags.BLOCKED_PEOPLE),
      icon = {
        Icon(
            Icons.Outlined.Block,
            contentDescription = null,
            tint = colors.error,
            modifier = Modifier.size(18.dp),
        )
      },
  ) {
    Icon(
        Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = null,
        tint = colors.onSurfaceVariant,
    )
  }
}

/**
 * Figma "Settings row" with an icon: the [icon] on its tile of [tileColor], the setting, its
 * explanation and any [notice], then [trailing], such as a switch or a chevron.
 */
@Composable
private fun IconSettingsRow(
    tileColor: Color,
    title: String,
    explanation: String,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    notice: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit,
) {
  Row(
      modifier = modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
        modifier = Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(tileColor),
        contentAlignment = Alignment.Center,
    ) {
      icon()
    }
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(
          text = title,
          color = MaterialTheme.colorScheme.onSurface,
          fontSize = 13.sp,
          lineHeight = 18.sp,
          fontWeight = FontWeight.SemiBold,
      )
      Text(
          text = explanation,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          fontSize = 11.sp,
          lineHeight = 16.sp,
      )
      notice()
    }
    trailing()
  }
}

/**
 * Figma "Settings section" About: the privacy policy and the terms of use, opened in the browser,
 * then the tutorial of [mode], replayed in the app. A page that cannot open is said in the Snackbar
 * of [snackbarHostState].
 */
@Composable
private fun AboutSection(
    mode: UserMode,
    onReplayTutorial: () -> Unit,
    snackbarHostState: SnackbarHostState,
) {
  SettingsSection(stringResource(R.string.settings_about_section)) {
    SettingsCard {
      LegalPageRow(
          LegalPage.PRIVACY_POLICY,
          snackbarHostState = snackbarHostState,
          modifier = Modifier.testTag(SettingsScreenTestTags.PRIVACY_POLICY),
      )
      HorizontalDivider(
          modifier = Modifier.padding(horizontal = 14.dp),
          color = MaterialTheme.colorScheme.outlineVariant,
      )
      LegalPageRow(
          LegalPage.TERMS_OF_USE,
          snackbarHostState = snackbarHostState,
          modifier = Modifier.testTag(SettingsScreenTestTags.TERMS_OF_USE),
      )
      HorizontalDivider(
          modifier = Modifier.padding(horizontal = 14.dp),
          color = MaterialTheme.colorScheme.outlineVariant,
      )
      ReplayTutorialRow(mode, onReplayTutorial)
    }
  }
}

/** Figma "Replay the tutorial": opens the tutorial of [mode], whenever the user wants to see it. */
@Composable
private fun ReplayTutorialRow(mode: UserMode, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  IconSettingsRow(
      tileColor = MaterialTheme.shifterColors.locationIconBackground,
      title = stringResource(R.string.settings_replay_tutorial),
      explanation =
          stringResource(
              when (mode) {
                UserMode.VOLUNTEER -> R.string.settings_replay_tutorial_volunteer
                UserMode.ORGANIZER -> R.string.settings_replay_tutorial_organizer
              }
          ),
      modifier =
          Modifier.clickable(
                  role = Role.Button,
                  onClickLabel = stringResource(R.string.settings_replay_tutorial_open),
                  onClick = onClick,
              )
              .testTag(SettingsScreenTestTags.REPLAY_TUTORIAL),
      icon = {
        Icon(
            Icons.Outlined.Replay,
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(18.dp),
        )
      },
  ) {
    Icon(
        Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = null,
        tint = colors.onSurfaceVariant,
    )
  }
}

private val LocationSharingNotice.message: Int
  get() =
      when (this) {
        LocationSharingNotice.LOAD_FAILED -> R.string.settings_location_sharing_load_failed
        LocationSharingNotice.SAVE_FAILED -> R.string.settings_location_sharing_save_failed
        LocationSharingNotice.SAVED_OFFLINE -> R.string.settings_location_sharing_saved_offline
      }

private val NotificationsNotice.message: Int
  get() =
      when (this) {
        NotificationsNotice.LOAD_FAILED -> R.string.settings_notifications_load_failed
        NotificationsNotice.SAVE_FAILED -> R.string.settings_notifications_save_failed
      }

@Composable
private fun SignOutButton(enabled: Boolean, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  OutlinedButton(
      onClick = onClick,
      enabled = enabled,
      modifier =
          Modifier.fillMaxWidth().height(48.dp).testTag(SettingsScreenTestTags.SIGN_OUT_BUTTON),
      shape = RoundedCornerShape(16.dp),
      border = BorderStroke(1.dp, MaterialTheme.shifterColors.signoutOutline),
      colors =
          ButtonDefaults.outlinedButtonColors(
              containerColor = colors.errorContainer,
              contentColor = colors.onErrorContainer,
          ),
  ) {
    Text(
        text = stringResource(R.string.settings_sign_out),
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
    )
  }
}

/** Figma "Settings · Delete my account": the row that opens the confirmation, and what it does. */
@Composable
private fun DeleteAccountButton(enabled: Boolean, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.testTag(SettingsScreenTestTags.DELETE_ACCOUNT),
        colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
    ) {
      Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
      Spacer(Modifier.width(8.dp))
      Text(
          text = stringResource(R.string.settings_delete_account),
          fontSize = 13.sp,
          fontWeight = FontWeight.SemiBold,
      )
    }
    Text(
        text = stringResource(R.string.settings_delete_account_explanation),
        color = colors.onSurfaceVariant,
        fontSize = 11.sp,
    )
  }
}

@Preview
@Composable
private fun SettingsScreenPreview() {
  ShifterTheme {
    SettingsScreen(
        state =
            SettingsUiState(
                locationSharing = true,
                disabledNotifications = setOf(NotificationKind.ANNOUNCEMENT),
            ),
        onBack = {},
        onChangeMode = {},
        onSignOut = {},
        onReplayTutorial = {},
    )
  }
}

/**
 * Whether Android shows Shifter's notifications: false with the permission refused on Android 13+,
 * or with every notification of the app turned off, as the engine reads it before posting.
 */
private fun Context.notificationsEnabled() =
    NotificationManagerCompat.from(this).areNotificationsEnabled()
