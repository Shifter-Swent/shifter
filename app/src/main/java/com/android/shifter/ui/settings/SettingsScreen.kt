// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import com.swent.shifter.R
import com.swent.shifter.model.notification.NotificationKind
import com.swent.shifter.model.notification.channelDescription
import com.swent.shifter.model.notification.channelDescriptionArgs
import com.swent.shifter.model.notification.channelName
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.ui.components.ShifterTopBar
import com.swent.shifter.ui.legal.LegalPage
import com.swent.shifter.ui.legal.LegalPageRow
import com.swent.shifter.ui.theme.ShifterTheme
import com.swent.shifter.ui.theme.shifterColors

object SettingsScreenTestTags {
  const val SCREEN = "SettingsScreen"
  const val SIGN_OUT_BUTTON = "SettingsSignOutButton"
  const val CHANGE_MODE_BUTTON = "SettingsChangeModeButton"
  const val LOCATION_SHARING_SWITCH = "SettingsLocationSharingSwitch"
  const val LOCATION_SHARING_NOTICE = "SettingsLocationSharingNotice"
  const val NOTIFICATIONS_NOTICE = "SettingsNotificationsNotice"
  const val PRIVACY_POLICY = "SettingsPrivacyPolicy"
  const val TERMS_OF_USE = "SettingsTermsOfUse"

  fun notificationGroup(group: NotificationGroup) = "SettingsNotificationGroup_${group.name}"

  fun notificationSwitch(kind: NotificationKind) = "SettingsNotificationSwitch_${kind.name}"
}

/**
 * [SettingsScreen] wired to its [SettingsViewModel]: signs the user out, then calls [onSignedOut]
 * so the caller can leave the signed-in graph, or changes their mode, then calls [onModeChanged]
 * with the new one. A failed sign-out is shown as a toast, a failed change of mode in a Snackbar
 * with Retry.
 */
@Composable
fun SettingsRoute(
    onBack: () -> Unit,
    onSignedOut: () -> Unit,
    onModeChanged: (UserMode) -> Unit,
    viewModel: SettingsViewModel,
    credentialManager: CredentialManager = CredentialManager.create(LocalContext.current),
) {
  val context = LocalContext.current
  val uiState by viewModel.uiState.collectAsState()
  val snackbarHostState = remember { SnackbarHostState() }
  val modeChangeError = stringResource(R.string.settings_change_mode_error)
  val retry = stringResource(R.string.settings_retry)

  LaunchedEffect(uiState.modeChanged) {
    uiState.modeChanged?.let {
      onModeChanged(it)
      viewModel.onModeChangeHandled()
    }
  }

  LaunchedEffect(uiState.modeChangeFailed) {
    if (uiState.modeChangeFailed) {
      // Reported once dismissed: resetting the flag earlier would restart this effect, cancelling
      // the Snackbar.
      // Long: offline, the user needs time to get the network back before tapping Retry.
      val result =
          snackbarHostState.showSnackbar(
              modeChangeError,
              actionLabel = retry,
              duration = SnackbarDuration.Long,
          )
      viewModel.onModeChangeErrorShown()
      if (result == SnackbarResult.ActionPerformed) viewModel.changeMode()
    }
  }

  LaunchedEffect(uiState.errorMsg) {
    uiState.errorMsg?.let {
      Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
      viewModel.clearErrorMsg()
    }
  }

  LaunchedEffect(uiState.signedOut) {
    if (uiState.signedOut) {
      onSignedOut()
      viewModel.onSignedOutHandled()
    }
  }

  SettingsScreen(
      state = uiState,
      onBack = onBack,
      onChangeMode = viewModel::changeMode,
      onSignOut = { viewModel.signOut(credentialManager) },
      onLocationSharingChange = viewModel::setLocationSharing,
      onNotificationChange = viewModel::setNotificationEnabled,
      snackbarHostState = snackbarHostState,
  )
}

/**
 * Profile & Settings screen (Figma "Shifter · Settings"): the Notifications section, with one
 * switch per kind of notification of the mode, then the Privacy and location section, with the
 * location sharing switch, then the About section, with the privacy policy and the terms of use,
 * then the change of mode and the Sign out action.
 *
 * Stateless: the caller changes the mode, signs the user out and navigates, and saves the switches.
 */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onBack: () -> Unit,
    onChangeMode: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    onLocationSharingChange: (Boolean) -> Unit = {},
    onNotificationChange: (NotificationKind, Boolean) -> Unit = { _, _ -> },
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
  Scaffold(
      modifier = modifier.fillMaxSize().testTag(SettingsScreenTestTags.SCREEN),
      containerColor = MaterialTheme.colorScheme.background,
      topBar = { ShifterTopBar(title = stringResource(R.string.settings_title), onBack = onBack) },
      snackbarHost = { SnackbarHost(snackbarHostState) },
  ) { padding ->
    Column(
        modifier = Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
      NotificationsSection(state, onNotificationChange)
      // In both modes: the position is published whatever the mode, since the same account may
      // volunteer at another event, and the sharing indicator opens this screen to stop it.
      PrivacySection(state, onLocationSharingChange)
      AboutSection()
      ChangeModeButton(mode = state.mode, enabled = !state.changingMode, onClick = onChangeMode)
      // Signing out while a change of location sharing is saved would make its remaining reads
      // fail before anything is written, with the error shown on a screen already left. Waiting is
      // bounded: once written, the change is either confirmed or queued by Firestore.
      SignOutButton(enabled = !state.savingLocationSharing, onClick = onSignOut)
    }
  }
}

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

/** Figma "Settings section" Privacy and location: the location sharing switch and its notice. */
@Composable
private fun PrivacySection(state: SettingsUiState, onLocationSharingChange: (Boolean) -> Unit) {
  SettingsSection(stringResource(R.string.settings_privacy_section)) {
    SettingsCard { LocationSharingRow(state, onLocationSharingChange) }
    state.locationSharingNotice?.let { notice ->
      SettingsNotice(
          message = stringResource(notice.message),
          isError = notice != LocationSharingNotice.SAVED_OFFLINE,
          testTag = SettingsScreenTestTags.LOCATION_SHARING_NOTICE,
          modifier = Modifier.padding(horizontal = 14.dp),
      )
    }
  }
}

/**
 * Figma "Settings section" Notifications: one switch per kind, in the groups of the mode (see
 * [NotificationGroup.shownIn]), then where the choices are saved and why they could not be read.
 */
@Composable
private fun NotificationsSection(
    state: SettingsUiState,
    onChange: (NotificationKind, Boolean) -> Unit,
) {
  SettingsSection(stringResource(R.string.settings_notifications_section)) {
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

/** Figma "Settings row" Location: an icon, the setting and its explanation, then the switch. */
@Composable
private fun LocationSharingRow(state: SettingsUiState, onChange: (Boolean) -> Unit) {
  Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
        modifier =
            Modifier.size(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.shifterColors.locationIconBackground),
        contentAlignment = Alignment.Center,
    ) {
      Image(painter = painterResource(R.drawable.ic_location_target), contentDescription = null)
    }
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(
          text = stringResource(R.string.settings_location_sharing_title),
          color = MaterialTheme.colorScheme.onSurface,
          fontSize = 13.sp,
          lineHeight = 18.sp,
          fontWeight = FontWeight.SemiBold,
      )
      Text(
          text = stringResource(R.string.settings_location_sharing_explanation),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          fontSize = 11.sp,
          lineHeight = 16.sp,
      )
    }
    Switch(
        checked = state.locationSharing == true,
        onCheckedChange = onChange,
        enabled = state.locationSharing != null && !state.savingLocationSharing,
        modifier = Modifier.testTag(SettingsScreenTestTags.LOCATION_SHARING_SWITCH),
    )
  }
}

/**
 * Figma "Settings section" About: the privacy policy and the terms of use, opened in the browser.
 */
@Composable
private fun AboutSection() {
  SettingsSection(stringResource(R.string.settings_about_section)) {
    SettingsCard {
      LegalPageRow(
          LegalPage.PRIVACY_POLICY,
          modifier = Modifier.testTag(SettingsScreenTestTags.PRIVACY_POLICY),
      )
      HorizontalDivider(
          modifier = Modifier.padding(horizontal = 14.dp),
          color = MaterialTheme.colorScheme.outlineVariant,
      )
      LegalPageRow(
          LegalPage.TERMS_OF_USE,
          modifier = Modifier.testTag(SettingsScreenTestTags.TERMS_OF_USE),
      )
    }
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
    )
  }
}
