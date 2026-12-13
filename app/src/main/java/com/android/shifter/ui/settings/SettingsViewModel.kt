// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Fable 5.1 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.exceptions.ClearCredentialException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swent.shifter.model.RepositoryProvider
import com.swent.shifter.model.authentication.AuthRepository
import com.swent.shifter.model.location.LocalSharingConsent
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.notification.NotificationKind
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.theme.ThemeChoice
import com.swent.shifter.model.theme.ThemeRepository
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.model.user.UserRepositoryException
import com.swent.shifter.ui.components.ActionFailure
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the location sharing setting has to tell the volunteer, under its switch. */
enum class LocationSharingNotice {
  /** The setting could not be read, so the switch stays disabled. */
  LOAD_FAILED,
  /** The change was refused or could not be prepared: the switch is back where it was. */
  SAVE_FAILED,
  /** The change is saved on the device but the server has not confirmed it yet. */
  SAVED_OFFLINE,
}

/** A notice of the Notifications section: [SAVE_FAILED] goes under its switch. */
enum class NotificationsNotice {
  /** The choices could not be read, so the switches stay disabled. */
  LOAD_FAILED,
  /** The server refused the change: the switch is back where it was. */
  SAVE_FAILED,
}

data class SettingsUiState(
    /** The mode the user is in, which the change of mode leaves. */
    val mode: UserMode = UserMode.VOLUNTEER,
    /**
     * The last sign-out failed, until the screen has said it (see
     * [SettingsViewModel.onErrorShown]).
     */
    val signOutFailure: ActionFailure<Unit>? = null,
    /** One-shot event: set once signed out, reset once the screen has navigated. */
    val signedOut: Boolean = false,
    /**
     * True once a change of mode has started: Settings leaves for the new mode, so the button stays
     * disabled until it has left.
     */
    val changingMode: Boolean = false,
    /** One-shot event: the mode changed to, reset once the screen has navigated. */
    val modeChanged: UserMode? = null,
    /** Whether the volunteer shares their location, `null` until it is read. */
    val locationSharing: Boolean? = null,
    /** True while a change of [locationSharing] is being saved: the switch waits for it. */
    val savingLocationSharing: Boolean = false,
    val locationSharingNotice: LocationSharingNotice? = null,
    /**
     * The kinds of notifications turned off on the profile, with the changes made on this phone
     * that the server has not confirmed yet; `null` until read.
     */
    val disabledNotifications: Set<NotificationKind>? = null,
    val notificationsNotice: NotificationsNotice? = null,
    /** The kind [notificationsNotice] is about, shown under its switch; `null` for the section. */
    val notificationsNoticeKind: NotificationKind? = null,
    /** The theme the app draws itself in, chosen on this phone. */
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
    /** True when the last theme chosen could not be kept on the phone, told under the choices. */
    val themeSaveFailed: Boolean = false,
)

/**
 * Signs the user out, changes the mode saved on their profile from [mode] to the other one, turns
 * their consent to share their location with their teams on and off (#404), and each kind of
 * notification (#620), and chooses the theme the app draws itself in. Sharing the position itself
 * is not done here (#377).
 */
class SettingsViewModel(
    private val repository: AuthRepository,
    private val userRepository: UserRepository,
    private val membershipRequestRepository: MembershipRequestRepository,
    private val teamRepository: TeamRepository,
    mode: UserMode,
    /**
     * The shared local sharing decision the foreground publisher also reads (#377): the one
     * instance [RepositoryProvider] holds, passed through [factory]. Required, so that leaving it
     * out of the wiring fails to compile rather than giving Settings an instance of its own that
     * the publisher never reads.
     */
    private val localSharingConsent: LocalSharingConsent,
    /**
     * The theme chosen on this phone, the one state the application root follows too, so that a
     * choice made here shows everywhere at once.
     */
    private val themeRepository: ThemeRepository,
) : ViewModel() {
  private val _uiState =
      MutableStateFlow(SettingsUiState(mode = mode, theme = themeRepository.choice.value))
  val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

  /** The last save started for each kind of notification, used on the main thread only. */
  private val lastNotificationSaves = mutableMapOf<NotificationKind, Any>()

  /**
   * The theme asked for and not kept yet, which the next choice is compared against so that a tap
   * is never lost; the choices still show only the theme kept. Main thread only.
   */
  private var themeAskedFor: ThemeChoice? = null

  /** How many choices are still being kept, [themeAskedFor] holding the last of them. */
  private var themeSavesInFlight = 0

  init {
    loadLocationSharing()
    observeNotifications()
    observeTheme()
  }

  /** Follows the theme kept on the phone, so the choices show the one the app really draws. */
  private fun observeTheme() {
    viewModelScope.launch {
      themeRepository.choice.collect { theme -> _uiState.update { it.copy(theme = theme) } }
    }
  }

  /**
   * Chooses the theme the app draws itself in. The repository keeps it on the phone and applies it
   * in one step, so the whole app follows as soon as it is kept, and a failure leaves it on the
   * theme it was drawing and is told under the choices. Each choice reports its own outcome, and
   * they are kept in the order they were asked for, so the last one has the last word.
   *
   * A theme already in use, or asked for and still being kept, is not asked for again: tapping it
   * only takes back what the last failure said, which is about a theme no longer wanted.
   */
  fun setTheme(theme: ThemeChoice) {
    _uiState.update { it.copy(themeSaveFailed = false) }
    if (theme == (themeAskedFor ?: _uiState.value.theme)) return
    themeAskedFor = theme
    themeSavesInFlight++
    // Undispatched, as the change of mode is: the write is handed to the repository before
    // Settings can leave and cancel viewModelScope, which would otherwise drop the choice.
    viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
      val failed =
          try {
            themeRepository.choose(theme)
            false
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            Log.w(TAG, "Could not save the theme", e)
            true
          }
      // Once none is left, the theme drawn is the one shown again, so the same choice may be
      // asked for once more. Until then the last one asked for is what a new choice differs from:
      // forgetting it here would let a tap on the theme being drawn be taken for no change, while
      // a choice made after it is still to land.
      if (--themeSavesInFlight == 0) themeAskedFor = null
      _uiState.update { it.copy(themeSaveFailed = failed) }
    }
  }

  /**
   * Saves the other mode on the profile and raises [SettingsUiState.modeChanged] at once, online
   * and offline, without waiting for the server (#842). The mode grants no rights, and Firestore
   * applies the write on this phone at once, so the app also reopens in the new mode offline, then
   * sends it on reconnection. Settings has left by the time the server answers, so a refusal is
   * only logged.
   */
  fun changeMode() {
    val state = _uiState.value
    val uid = repository.currentUser()?.uid
    if (state.changingMode || uid == null) return
    val target = if (state.mode == UserMode.VOLUNTEER) UserMode.ORGANIZER else UserMode.VOLUNTEER

    // Undispatched, so the write reaches Firestore before Settings leaves and cancels
    // viewModelScope: Firestore then keeps it, and NonCancellable still waits for the answer.
    viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
      withContext(NonCancellable) {
        try {
          userRepository.setMode(uid, target)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.w(TAG, "Could not change the mode", e)
        }
      }
    }
    _uiState.update { it.copy(changingMode = true, modeChanged = target) }
  }

  /** Marks the change of mode as handled, so the screen does not navigate again. */
  fun onModeChangeHandled() {
    _uiState.update { it.copy(modeChanged = null) }
  }

  private fun loadLocationSharing() {
    val uid = repository.currentUser()?.uid ?: return
    viewModelScope.launch {
      try {
        val enabled = userRepository.getUser(uid)?.locationSharingEnabled
        _uiState.update {
          it.copy(
              locationSharing = enabled,
              locationSharingNotice =
                  if (enabled == null) LocationSharingNotice.LOAD_FAILED else null,
          )
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        _uiState.update { it.copy(locationSharingNotice = LocationSharingNotice.LOAD_FAILED) }
      }
    }
  }

  /**
   * Turns location sharing on or off. The switch moves at once and goes back if the change fails.
   *
   * Turning it off deletes the position shared in every team the user is in, as a volunteer or as
   * its manager (#888), in the same commit as the setting (see
   * [UserRepository.setLocationSharing]), which also deletes the one in the staff channel of the
   * events they organize (#889). The teams are those of every event they were accepted to, not only
   * the running ones: deleting a position that is not there is harmless, and reading each event's
   * period would cost as many reads as it saves. Offline, they come from the cache, so a team never
   * opened on this device is missed: the publisher removes that position if a session starts in
   * that team before the event ends (#377), and otherwise it stays readable until the event's
   * period is over.
   *
   * Offline, the server does not confirm the change before [SAVE_TIMEOUT_MILLIS]: it is then kept
   * as saved, since Firestore sends it when the device reconnects, and the volunteer is told so.
   */
  fun setLocationSharing(enabled: Boolean) {
    val state = _uiState.value
    val uid = repository.currentUser()?.uid
    val previous = state.locationSharing
    if (uid == null || previous == null || state.savingLocationSharing) return
    // Tell the foreground publisher at once, before the teams are read or anything is written, so
    // turning sharing off stops GPS now rather than after the lookups and the Firestore round-trip
    // (#377). Turning it on only drops a pending off: consent is not published before it is valid.
    if (enabled) localSharingConsent.release(uid) else localSharingConsent.turnOff(uid)
    _uiState.update {
      it.copy(locationSharing = enabled, savingLocationSharing = true, locationSharingNotice = null)
    }
    viewModelScope.launch {
      try {
        val confirmed = saveLocationSharing(uid, enabled)
        _uiState.update {
          it.copy(
              savingLocationSharing = false,
              locationSharingNotice = if (confirmed) null else LocationSharingNotice.SAVED_OFFLINE,
          )
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        // Nothing was written, so the local decision is dropped and the publisher follows the
        // unchanged Firestore consent again, rather than a value that never reached the backend.
        // Synchronous, so it still runs if Settings has already left and the scope is cancelling.
        localSharingConsent.release(uid)
        _uiState.update {
          it.copy(
              locationSharing = previous,
              savingLocationSharing = false,
              locationSharingNotice = LocationSharingNotice.SAVE_FAILED,
          )
        }
      }
    }
  }

  /**
   * Writes [enabled] on [uid]'s profile, in the same commit as the removal of their position in
   * their teams when it is off, then confirms the local decision. False when the server has not
   * answered before [SAVE_TIMEOUT_MILLIS], the write staying queued.
   *
   * Leaving Settings cancels viewModelScope, which would otherwise drop a change still reading the
   * teams before it is written, while the switch already showed it saved. Once written, the change
   * no longer needs this coroutine: Firestore keeps it queued.
   */
  private suspend fun saveLocationSharing(uid: String, enabled: Boolean): Boolean =
      withContext(NonCancellable) {
        val teams = if (enabled) emptyList() else teamsOf(uid)
        val result =
            withTimeoutOrNull(SAVE_TIMEOUT_MILLIS.milliseconds) {
              userRepository.setLocationSharing(uid, enabled, teams)
            }
        // The off is now persisted, or queued offline: confirm it, so the next consent the
        // publisher observes ends the local decision and Firestore drives again, without
        // resuming GPS from the stale true in between (#377). Usually that is a later on: the
        // write's own off reached the publisher while the decision was pending (Firestore
        // commits locally before the server answers) and was held off as such. Inside
        // NonCancellable, so it still confirms if Settings has left the screen.
        if (!enabled) localSharingConsent.confirmOff(uid)
        result != null
      }

  /** The teams [uid] is a member or the manager of, in every event they were accepted to. */
  private suspend fun teamsOf(uid: String): List<Team> = coroutineScope {
    membershipRequestRepository
        .getMembershipRequestsByUId(uid)
        .filterValues { it.status == MembershipRequestStatus.ACCEPTED }
        .keys
        .flatMap { eventId ->
          listOf(
              async { teamRepository.getTeamsOfMember(eventId, uid) },
              async { teamRepository.getTeamsManagedBy(eventId, uid) },
          )
        }
        .awaitAll()
        .flatten()
        .distinct()
  }

  /**
   * Follows the kinds turned off, so a change shows at once, whether made on this phone or another
   * one, or undone by Firestore after a refusal. Nothing read after [LOAD_TIMEOUT_MILLIS] is told.
   * A failure, even after a first value, disables the switches: a lost connection is told and tried
   * again every [RETRY_DELAY_MILLIS], any other failure only told.
   */
  private fun observeNotifications() {
    val uid = repository.currentUser()?.uid ?: return
    viewModelScope.launch {
      delay(LOAD_TIMEOUT_MILLIS)
      if (_uiState.value.disabledNotifications == null) reportNotificationsNotLoaded()
    }
    viewModelScope.launch {
      userRepository
          .observeDisabledNotifications(uid)
          .retryWhen { cause, _ -> // NOSONAR: only SharedFlow.retryWhen is deprecated (S1874)
            val retry = cause is UserRepositoryException.Unavailable
            if (retry) {
              reportNotificationsNotLoaded()
              delay(RETRY_DELAY_MILLIS)
            }
            retry
          }
          .catch { e ->
            if (e !is Exception) throw e
            Log.w(TAG, "Could not observe the notification choices", e)
            reportNotificationsNotLoaded()
          }
          .collect { saved ->
            _uiState.update {
              it.copy(
                  disabledNotifications = saved,
                  notificationsNotice =
                      it.notificationsNotice.takeUnless { notice ->
                        notice == NotificationsNotice.LOAD_FAILED
                      },
              )
            }
          }
    }
  }

  /**
   * Tells under the section that the choices could not be loaded, and disables the switches until
   * they are read again: no longer followed, they would not move when tapped.
   */
  private fun reportNotificationsNotLoaded() {
    _uiState.update {
      it.copy(
          disabledNotifications = null,
          notificationsNotice = NotificationsNotice.LOAD_FAILED,
          notificationsNoticeKind = null,
      )
    }
  }

  /**
   * Turns notifications of [kind] on or off without waiting for the server: Firestore applies the
   * change on this phone at once, so [observeNotifications] moves the switch, and sends it when it
   * can, the writes in order. Only the last save of [kind] tells under its switch if the server
   * refused it.
   */
  fun setNotificationEnabled(kind: NotificationKind, enabled: Boolean) {
    val uid = repository.currentUser()?.uid
    if (uid == null || _uiState.value.disabledNotifications == null) return
    val save = Any()
    lastNotificationSaves[kind] = save
    _uiState.update { it.copy(notificationsNotice = null, notificationsNoticeKind = null) }
    viewModelScope.launch {
      val notice =
          try {
            userRepository.setNotificationEnabled(uid, kind, enabled)
            null
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            Log.w(TAG, "Could not save the notification choice", e)
            NotificationsNotice.SAVE_FAILED
          }
      if (lastNotificationSaves[kind] !== save) return@launch // A later change of kind tells.
      lastNotificationSaves.remove(kind)
      if (notice != null) {
        _uiState.update { it.copy(notificationsNotice = notice, notificationsNoticeKind = kind) }
      }
    }
  }

  /**
   * Closes the Firebase session, then clears the Credential Manager state so the next sign-in
   * offers the account picker again. If Firebase fails the user stays signed in and nothing is
   * cleared; a failure to clear the credentials does not keep a signed-out user on this screen.
   */
  fun signOut(credentialManager: CredentialManager) {
    viewModelScope.launch {
      repository
          .signOut()
          .onFailure { error ->
            // The exception's text is technical: logged, never shown.
            Log.w(TAG, "Could not sign out", error)
            _uiState.update { it.copy(signOutFailure = ActionFailure(Unit)) }
          }
          .onSuccess {
            try {
              // The auth-state listener leaves this screen as soon as Firebase signs out, which
              // cancels viewModelScope: the cleanup must still finish.
              withContext(NonCancellable) {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
              }
            } catch (e: ClearCredentialException) {
              Log.w(TAG, "Could not clear the credential state", e)
            }
            _uiState.update { it.copy(signedOut = true) }
          }
    }
  }

  /** Marks the sign-out event as handled, so the screen does not navigate again. */
  fun onSignedOutHandled() {
    _uiState.update { it.copy(signedOut = false) }
  }

  /** Forgets the failed sign-out once the screen has said it, so that it is said only once. */
  fun onErrorShown() {
    _uiState.update { it.copy(signOutFailure = null) }
  }

  companion object {
    private const val TAG = "SettingsViewModel"

    /**
     * How long to wait for the server to confirm a change of location sharing before keeping it as
     * saved offline, as for the other offline writes.
     */
    const val SAVE_TIMEOUT_MILLIS = 10_000L

    /** How long the notification choices may take to load before it is told. */
    internal const val LOAD_TIMEOUT_MILLIS = 10_000L

    /** How long to wait before observing the notification choices again, the network lost. */
    internal const val RETRY_DELAY_MILLIS = 10_000L

    /**
     * Builds the factory for `viewModel(factory = ...)`, since this ViewModel needs constructor
     * arguments. [mode] is the mode of the app Settings is opened from.
     */
    fun factory(repositories: RepositoryProvider, mode: UserMode): ViewModelProvider.Factory =
        viewModelFactory {
          initializer {
            SettingsViewModel(
                repositories.authRepository,
                repositories.userRepository,
                repositories.membershipRequestRepository,
                repositories.teamRepository,
                mode,
                repositories.localSharingConsent,
                repositories.themeRepository,
            )
          }
        }
  }
}
