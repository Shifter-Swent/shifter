// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Fable 5.1 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.swent.shifter.R
import com.swent.shifter.firebase.AuthEmulator
import com.swent.shifter.firebase.FirestoreEmulator
import com.swent.shifter.model.RepositoryProviderFactory
import com.swent.shifter.model.chat.TestReadMarkers
import com.swent.shifter.model.notification.NotificationKind
import com.swent.shifter.model.sync.TestSyncTimes
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.theme.TestThemes
import com.swent.shifter.model.theme.ThemeChoice
import com.swent.shifter.model.user.PublicProfile
import com.swent.shifter.model.user.TestAccountLocalData
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.model.user.UserRepository
import com.swent.shifter.ui.theme.ShifterTheme
import java.util.UUID
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Tests [SettingsRoute] with the production ViewModel, built by its factory as `ShifterNavHost`
 * builds it, from repositories wired to the emulators, so signing out really clears a Firebase
 * session.
 */
@RunWith(AndroidJUnit4::class)
class SettingsRouteTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val repositories =
      RepositoryProviderFactory.create(
          FirestoreEmulator.firestore,
          AuthEmulator.auth,
          TestReadMarkers.freshRepository(),
          TestAccountLocalData(),
          TestSyncTimes.freshRepository(),
          TestThemes.freshRepository(),
      )
  private val repository = repositories.authRepository
  private val credentialManager = RecordingCredentialManager()

  @Before
  fun setUp() {
    AuthEmulator.auth.signOut()
    AuthEmulator.clearAccounts()
  }

  @After
  fun tearDown() {
    AuthEmulator.auth.signOut()
    AuthEmulator.clearAccounts()
  }

  @Test
  fun signOut_clearsTheSessionAndTheCredentialsThenReportsIt() {
    runBlocking { repository.signInWithGoogle(googleCredential()).getOrThrow() }
    assertNotNull(AuthEmulator.auth.currentUser)
    var signedOut = 0
    composeTestRule.setContent {
      ShifterTheme {
        SettingsRoute(
            onBack = {},
            onSignedOut = { signedOut++ },
            onModeChanged = {},
            onOpenBlockedPeople = {},
            onReplayTutorial = {},
            viewModel =
                viewModel(factory = SettingsViewModel.factory(repositories, UserMode.VOLUNTEER)),
            deletion = viewModel(factory = AccountDeletionViewModel.factory(repositories)),
            onDeletionStarted = {},
            credentialManager = credentialManager,
        )
      }
    }

    composeTestRule
        .onNodeWithTag(SettingsScreenTestTags.SIGN_OUT_BUTTON)
        .performScrollTo()
        .performClick()

    composeTestRule.waitUntil(TIMEOUT_MILLIS) { signedOut == 1 }
    assertNull(AuthEmulator.auth.currentUser)
    assertEquals(1, credentialManager.clearCalls)
  }

  @Test
  fun changeMode_savesTheOtherModeThenReportsIt() {
    val modes = ModeRecorder()
    val changedTo = mutableListOf<UserMode>()
    setRoute(modes, onModeChanged = { changedTo += it })

    changeModeButton().performClick()

    composeTestRule.waitUntil(TIMEOUT_MILLIS) { changedTo.isNotEmpty() }
    assertEquals(listOf(UserMode.ORGANIZER), modes.saved)
    assertEquals(listOf(UserMode.ORGANIZER), changedTo)
  }

  @Test
  fun changeMode_withoutAnswer_reportsTheOtherModeAtOnce() {
    val modes = ModeRecorder(answers = false)
    val changedTo = mutableListOf<UserMode>()
    setRoute(modes, onModeChanged = { changedTo += it })

    changeModeButton().performClick()

    composeTestRule.waitUntil(TIMEOUT_MILLIS) { changedTo.isNotEmpty() }
    assertEquals(listOf(UserMode.ORGANIZER), modes.saved)
    assertEquals(listOf(UserMode.ORGANIZER), changedTo)
  }

  @Test
  fun theme_chosenHere_isKeptOnThePhoneAndShownAsInUse() {
    setRoute(ModeRecorder(), onModeChanged = {})

    composeTestRule.onNodeWithTag(SettingsScreenTestTags.THEME).performScrollTo().performClick()
    composeTestRule.onNodeWithTag(SettingsScreenTestTags.theme(ThemeChoice.DARK)).performClick()

    composeTestRule.waitUntil(TIMEOUT_MILLIS) {
      repositories.themeRepository.choice.value == ThemeChoice.DARK
    }
    // The theme is kept before the screen hears of it, so let the screen catch up first.
    composeTestRule.waitForIdle()
    // The row shows the theme the app really draws, which the repository reports back.
    val dark =
        InstrumentationRegistry.getInstrumentation()
            .targetContext
            .getString(R.string.settings_theme_dark)
    composeTestRule.onNodeWithTag(SettingsScreenTestTags.THEME).assertTextContains(dark)
  }

  /** The screen scrolls since the Notifications section (#620): the button may be out of view. */
  private fun changeModeButton() =
      composeTestRule.onNodeWithTag(SettingsScreenTestTags.CHANGE_MODE_BUTTON).performScrollTo()

  private fun setRoute(modes: ModeRecorder, onModeChanged: (UserMode) -> Unit) {
    runBlocking { repository.signInWithGoogle(googleCredential()).getOrThrow() }
    val viewModel =
        SettingsViewModel(
            repository,
            modes,
            repositories.membershipRequestRepository,
            repositories.teamRepository,
            UserMode.VOLUNTEER,
            repositories.localSharingConsent,
            repositories.themeRepository,
        )
    composeTestRule.setContent {
      ShifterTheme {
        SettingsRoute(
            onBack = {},
            onSignedOut = {},
            onModeChanged = onModeChanged,
            onOpenBlockedPeople = {},
            onReplayTutorial = {},
            viewModel = viewModel,
            deletion = viewModel(factory = AccountDeletionViewModel.factory(repositories)),
            onDeletionStarted = {},
            credentialManager = credentialManager,
        )
      }
    }
  }

  /** Records the modes saved; unless [answers], the server never confirms them, as offline. */
  private class ModeRecorder(private val answers: Boolean = true) : UserRepository {
    val saved = mutableListOf<UserMode>()

    override suspend fun setMode(uid: String, mode: UserMode) {
      saved += mode
      if (!answers) awaitCancellation()
    }

    override suspend fun hasCachedDeletionTombstone(uid: String) = false

    override suspend fun cachedDeletionTombstones(): Set<String> = emptySet()

    override suspend fun getUser(uid: String): User? = null

    override suspend fun getOrCreateUser(
        uid: String,
        displayName: String,
        email: String,
        acceptedTermsVersion: String?,
        mode: UserMode?,
    ): User = throw UnsupportedOperationException()

    override suspend fun acceptTerms(uid: String, version: String) =
        throw UnsupportedOperationException()

    override suspend fun getPublicProfile(uid: String): PublicProfile? = null

    override suspend fun deleteAccountData(uid: String) = throw UnsupportedOperationException()

    override suspend fun setLocationSharing(
        uid: String,
        enabled: Boolean,
        sharedIn: Collection<Team>,
    ) = throw UnsupportedOperationException()

    override fun observeLocationSharing(uid: String): Flow<Boolean> = flowOf(false)

    override suspend fun setNotificationEnabled(
        uid: String,
        kind: NotificationKind,
        enabled: Boolean,
    ) = throw UnsupportedOperationException()

    override fun observeDisabledNotifications(uid: String): Flow<Set<NotificationKind>> =
        flowOf(emptySet())
  }

  /** The credential Credential Manager would return for a fresh fake Google account. */
  private fun googleCredential(): GoogleIdTokenCredential {
    val email = "volunteer-${UUID.randomUUID()}@example.com"
    return GoogleIdTokenCredential.Builder()
        .setId(email)
        .setIdToken(AuthEmulator.fakeGoogleIdToken("google-" + UUID.randomUUID(), email, "Ada"))
        .build()
  }

  /** A [CredentialManager] that only records that its state was cleared. */
  private class RecordingCredentialManager :
      CredentialManager by CredentialManager.create(
          InstrumentationRegistry.getInstrumentation().targetContext
      ) {
    var clearCalls = 0

    override suspend fun clearCredentialState(request: ClearCredentialStateRequest) {
      clearCalls++
    }
  }

  private companion object {
    const val TIMEOUT_MILLIS = 20_000L
  }
}
