// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.legal

import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.authentication.AuthUser
import com.swent.shifter.model.authentication.FakeAuthRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TermsViewModelTest {

  private val auth = FakeAuthRepository(AuthUser(uid = "uid-1", email = null, displayName = "Ada"))
  private val viewModel = TermsViewModel(auth)

  @Test
  fun initially_waitsForTheUser() {
    assertEquals(TermsUiState(), viewModel.uiState.value)
  }

  @Test
  fun accept_goesOnAndLeaves() {
    viewModel.accept()

    assertEquals(TermsUiState(accepted = true, leaving = true), viewModel.uiState.value)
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
        TermsViewModel.factory(auth).create(TermsViewModel::class.java, CreationExtras.Empty)

    built.signOut()

    assertEquals(1, auth.signOutCalls)
  }
}
