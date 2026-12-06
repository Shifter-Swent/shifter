// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.legal

import android.os.Looper
import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.authentication.AuthUser
import com.swent.shifter.model.authentication.FakeAuthRepository
import com.swent.shifter.model.user.CURRENT_TERMS_VERSION
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserMode
import com.swent.shifter.model.user.UserRepositoryException
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class TermsViewModelTest {

  private val auth = FakeAuthRepository(AuthUser(uid = UID, email = null, displayName = "Ada"))

  /** A profile that accepted an older version of the terms. */
  private val users =
      FakeUserRepository(
          listOf(
              User(
                  uid = UID,
                  displayName = "Ada",
                  email = "",
                  mode = UserMode.ORGANIZER,
                  acceptedTermsVersion = "2026-01",
              )
          )
      )
  private val viewModel = TermsViewModel(auth, users, hasProfile = false)
  private val returning = TermsViewModel(auth, users, hasProfile = true)

  private fun accept(terms: TermsViewModel) {
    terms.accept()
    shadowOf(Looper.getMainLooper()).idle()
  }

  @Test
  fun initially_waitsForTheUser() {
    assertEquals(TermsUiState(), viewModel.uiState.value)
    // A user who accepted an older version is told the terms have changed.
    assertEquals(TermsUiState(updated = true), returning.uiState.value)
  }

  @Test
  fun accept_goesOnAndLeaves() {
    viewModel.accept()

    assertEquals(TermsUiState(accepted = true, leaving = true), viewModel.uiState.value)
  }

  @Test
  fun accept_withoutProfile_savesNothing() {
    accept(viewModel)

    // The mode choice saves the acceptance with the profile it creates.
    assertEquals("2026-01", users.users.getValue(UID).acceptedTermsVersion)
  }

  @Test
  fun accept_withAProfile_savesTheCurrentTermsAndGoesOn() {
    accept(returning)

    assertEquals(CURRENT_TERMS_VERSION, users.users.getValue(UID).acceptedTermsVersion)
    assertEquals(
        TermsUiState(accepted = true, leaving = true, updated = true),
        returning.uiState.value,
    )
  }

  @Test
  fun accept_withAProfileOffline_goesOnWithoutWaiting() {
    // Offline, the acceptance is saved locally but its write returns only once reconnected.
    users.unconfirmedWrite = CompletableDeferred()

    accept(returning)

    assertTrue(returning.uiState.value.accepted)
  }

  @Test
  fun accept_withAProfileRefused_stillGoesOn() {
    // The server refusing the acceptance once online: the next launch asks again.
    users.unconfirmedWrite =
        CompletableDeferred<Unit>().apply {
          completeExceptionally(UserRepositoryException.PermissionDenied())
        }

    accept(returning)

    assertTrue(returning.uiState.value.accepted)
  }

  @Test
  fun onAcceptedHandled_clearsTheEventButStaysLeaving() {
    viewModel.accept()

    viewModel.onAcceptedHandled()

    assertFalse(viewModel.uiState.value.accepted)
    assertTrue(viewModel.uiState.value.leaving)
  }

  @Test
  fun accept_whileTheScreenLeaves_isIgnored() {
    viewModel.accept()
    viewModel.onAcceptedHandled()

    // A second tap during the transition must not go on again.
    viewModel.accept()

    assertFalse(viewModel.uiState.value.accepted)
  }

  @Test
  fun signOut_endsTheSession() {
    viewModel.signOut()

    assertEquals(1, auth.signOutCalls)
    assertNull(auth.currentUser())
  }

  @Test
  fun signOut_failure_staysOnTheTerms() {
    auth.signOutResult = Result.failure(IllegalStateException("offline"))

    viewModel.signOut()

    assertEquals(TermsUiState(), viewModel.uiState.value)
    assertNotNull(auth.currentUser())
  }

  @Test
  fun factory_createsViewModelOnTheGivenRepository() {
    val built =
        TermsViewModel.factory(auth, users, hasProfile = true)
            .create(TermsViewModel::class.java, CreationExtras.Empty)

    accept(built)

    assertTrue(built.uiState.value.updated)
    assertEquals(CURRENT_TERMS_VERSION, users.users.getValue(UID).acceptedTermsVersion)
  }

  private companion object {
    const val UID = "uid-1"
  }
}
