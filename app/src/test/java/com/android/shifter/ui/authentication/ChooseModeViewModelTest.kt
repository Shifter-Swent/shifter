// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.authentication

import android.os.Looper
import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.R
import com.swent.shifter.model.authentication.AuthUser
import com.swent.shifter.model.authentication.FakeAuthRepository
import com.swent.shifter.model.user.CURRENT_TERMS_VERSION
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.model.user.UserRepositoryException
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ChooseModeViewModelTest {

  private val auth = FakeAuthRepository(ADA)
  private val users = FakeUserRepository()
  private val viewModel = ChooseModeViewModel(auth, users)

  /** Taps [mode] and confirms it, as the screen does. */
  private fun choose(mode: UserMode, chooser: ChooseModeViewModel = viewModel) {
    chooser.select(mode)
    chooser.confirm()
    idle()
  }

  private fun idle() = shadowOf(Looper.getMainLooper()).idle()

  @Test
  fun confirm_whenTheAccountIsBeingDeleted_offersToFinishItInsteadOfSigningOut() {
    runBlocking {
      users.getOrCreateUser(ADA.uid, "Ada", "ada@example.com", CURRENT_TERMS_VERSION)
      users.deleteAccountData(ADA.uid)
    }

    choose(UserMode.VOLUNTEER)

    assertTrue(viewModel.uiState.value.deleting)
    assertNull("the tombstone is not an error to be shown", viewModel.uiState.value.error)
    assertEquals(0, auth.signOutCalls)
  }

  @Test
  fun select_asksForAConfirmationWithoutSavingAnything() {
    viewModel.select(UserMode.ORGANIZER)
    idle()

    assertEquals(UserMode.ORGANIZER, viewModel.uiState.value.confirming)
    assertFalse(viewModel.uiState.value.saving)
    assertNull(viewModel.uiState.value.entered)
    assertTrue(users.users.isEmpty())
  }

  @Test
  fun cancel_goesBackToTheChoiceWithoutSavingAnything() {
    viewModel.select(UserMode.ORGANIZER)

    viewModel.cancel()
    idle()

    assertEquals(ChooseModeUiState(), viewModel.uiState.value)
    assertTrue(users.users.isEmpty())
  }

  @Test
  fun cancel_thenChoosingTheOtherMode_createsTheProfileWithTheOther() {
    viewModel.select(UserMode.ORGANIZER)
    viewModel.cancel()

    choose(UserMode.VOLUNTEER)

    assertEquals(UserMode.VOLUNTEER, users.users.getValue(UID).mode)
    assertEquals(UserMode.VOLUNTEER, viewModel.uiState.value.entered)
  }

  @Test
  fun confirm_withoutAModeSelected_doesNothing() {
    viewModel.confirm()
    idle()

    assertEquals(ChooseModeUiState(), viewModel.uiState.value)
    assertTrue(users.users.isEmpty())
  }

  @Test
  fun confirm_closesTheConfirmationWhileSaving() {
    viewModel.select(UserMode.VOLUNTEER)

    viewModel.confirm()

    assertNull(viewModel.uiState.value.confirming)
    assertTrue(viewModel.uiState.value.saving)
  }

  @Test
  fun select_whileSaving_isIgnored() {
    viewModel.select(UserMode.VOLUNTEER)
    viewModel.confirm()

    // A tap reaching the screen before the spinner replaces the choices.
    viewModel.select(UserMode.ORGANIZER)

    assertNull(viewModel.uiState.value.confirming)
    idle()
    assertEquals(UserMode.VOLUNTEER, users.users.getValue(UID).mode)
  }

  @Test
  fun choose_organizer_createsTheProfileWithItAndEntersIt() {
    choose(UserMode.ORGANIZER)

    val profile = users.users.getValue(UID)
    assertEquals(UserMode.ORGANIZER, profile.mode)
    assertEquals("Ada", profile.displayName)
    assertEquals("ada@example.com", profile.email)
    assertEquals(UserMode.ORGANIZER, viewModel.uiState.value.entered)
    // Still saving while the screen leaves, so the choices do not show again.
    assertTrue(viewModel.uiState.value.saving)
  }

  @Test
  fun choose_volunteer_createsTheProfileWithItAndEntersIt() {
    choose(UserMode.VOLUNTEER)

    assertEquals(UserMode.VOLUNTEER, users.users.getValue(UID).mode)
    assertEquals(UserMode.VOLUNTEER, viewModel.uiState.value.entered)
  }

  @Test
  fun choose_recordsTheCurrentTermsOnTheNewProfile() {
    choose(UserMode.VOLUNTEER)

    // The user came here through the terms, which could not be saved before the profile existed:
    // they are saved with it.
    assertEquals(CURRENT_TERMS_VERSION, users.users.getValue(UID).acceptedTermsVersion)
  }

  @Test
  fun choose_accountWithoutNameOrEmail_createsTheProfileWithEmptyFields() {
    val anonymous = FakeAuthRepository(AuthUser(uid = UID, email = null, displayName = null))

    choose(UserMode.VOLUNTEER, ChooseModeViewModel(anonymous, users))

    val profile = users.users.getValue(UID)
    assertEquals("", profile.displayName)
    assertEquals("", profile.email)
  }

  @Test
  fun choose_profileCreatedMeanwhile_entersItsSavedMode() {
    users.users[UID] =
        User(
            uid = UID,
            displayName = "Ada",
            email = "",
            createdAt = Instant.EPOCH,
            mode = UserMode.VOLUNTEER,
        )

    choose(UserMode.ORGANIZER)

    // The mode already saved is never replaced here: only Settings changes it.
    assertEquals(UserMode.VOLUNTEER, users.users.getValue(UID).mode)
    assertEquals(UserMode.VOLUNTEER, viewModel.uiState.value.entered)
    // The terms the user has just accepted are saved on it all the same.
    assertEquals(CURRENT_TERMS_VERSION, users.users.getValue(UID).acceptedTermsVersion)
  }

  @Test
  fun choose_failure_showsTheErrorThenSignsOut() {
    users.failure = UserRepositoryException.Unavailable()

    choose(UserMode.ORGANIZER)

    assertEquals(R.string.choose_mode_error_profile, viewModel.uiState.value.error)
    assertNull(viewModel.uiState.value.entered)
    assertFalse(viewModel.uiState.value.saving)
    // Signed out only once the error is shown, as signing out leaves this screen.
    assertEquals(0, auth.signOutCalls)

    viewModel.onErrorShown()

    assertNull(viewModel.uiState.value.error)
    assertEquals(1, auth.signOutCalls)
    assertNull(auth.currentUser())
  }

  @Test
  fun choose_withoutSession_doesNothing() {
    val signedOut = ChooseModeViewModel(FakeAuthRepository(), users)

    choose(UserMode.ORGANIZER, signedOut)

    assertTrue(users.users.isEmpty())
    // Back to the choice: the confirmation does not stay open on a Continue that does nothing.
    assertEquals(ChooseModeUiState(), signedOut.uiState.value)
  }

  @Test
  fun choose_afterAModeWasEntered_isIgnored() {
    choose(UserMode.VOLUNTEER)

    choose(UserMode.ORGANIZER)

    assertEquals(UserMode.VOLUNTEER, users.users.getValue(UID).mode)
    assertEquals(UserMode.VOLUNTEER, viewModel.uiState.value.entered)
  }

  @Test
  fun onEnteredHandled_clearsTheEvent() {
    choose(UserMode.VOLUNTEER)

    viewModel.onEnteredHandled()

    assertNull(viewModel.uiState.value.entered)
  }

  @Test
  fun choose_whileTheScreenLeaves_isIgnored() {
    choose(UserMode.VOLUNTEER)
    viewModel.onEnteredHandled()

    // A second tap during the transition must not navigate again.
    choose(UserMode.ORGANIZER)

    assertTrue(viewModel.uiState.value.saving)
    assertNull(viewModel.uiState.value.entered)
    assertEquals(UserMode.VOLUNTEER, users.users.getValue(UID).mode)
  }

  @Test
  fun factory_createsViewModelOnTheGivenRepositories() {
    val built =
        ChooseModeViewModel.factory(auth, users)
            .create(ChooseModeViewModel::class.java, CreationExtras.Empty)

    choose(UserMode.ORGANIZER, built)

    assertEquals(UserMode.ORGANIZER, users.users.getValue(UID).mode)
  }

  private companion object {
    const val UID = "uid-1"
    val ADA = AuthUser(uid = UID, email = "ada@example.com", displayName = "Ada")
  }
}
