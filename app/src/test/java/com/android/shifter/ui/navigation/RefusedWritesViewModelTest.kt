// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.navigation

import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.WriteKind
import com.swent.shifter.model.authentication.AuthUser
import com.swent.shifter.ui.components.ShownRefusal
import com.swent.shifter.utils.MainDispatcherRule
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** The refusals told to the user, one at a time, until they sign out (#1058). */
class RefusedWritesViewModelTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  private val refusedWrites = RefusedWrites()
  private val authState = MutableStateFlow<AuthUser?>(AuthUser("organizer", null, null))
  private val mission = RefusedWrite(WriteKind.MISSION_CREATED, "Set up the stands")
  private val slot = RefusedWrite(WriteKind.SLOT_CLOSED)

  private fun viewModel() = RefusedWritesViewModel(refusedWrites, authState)

  @Test
  fun current_withNothingRefused_isNull() {
    assertNull(viewModel().current.value)
  }

  @Test
  fun current_withAWriteRefusedBefore_showsIt() {
    refusedWrites.report(mission)

    assertEquals(mission, viewModel().current.value?.write)
  }

  @Test
  fun current_whenAWriteIsRefused_showsIt() {
    val viewModel = viewModel()

    refusedWrites.report(mission)

    assertEquals(mission, viewModel.current.value?.write)
  }

  @Test
  fun current_withTwoRefused_showsTheOldestUntilDismissed() {
    val viewModel = viewModel()
    refusedWrites.report(mission)
    refusedWrites.report(slot)

    assertEquals(mission, viewModel.current.value?.write)
    viewModel.dismiss(checkNotNull(viewModel.current.value))

    assertEquals(slot, viewModel.current.value?.write)
    assertEquals(listOf(slot), refusedWrites.refused.value)
  }

  @Test
  fun dismiss_ofTheLast_leavesNothingToShow() {
    val viewModel = viewModel()
    refusedWrites.report(mission)

    viewModel.dismiss(checkNotNull(viewModel.current.value))

    assertNull(viewModel.current.value)
    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)
  }

  @Test
  fun dismiss_ofAWriteRefusedTwice_showsItAgainAsAnotherRefusal() {
    val viewModel = viewModel()
    refusedWrites.report(slot)
    refusedWrites.report(slot)
    val first = checkNotNull(viewModel.current.value)

    viewModel.dismiss(first)

    val second = checkNotNull(viewModel.current.value)
    assertEquals(slot, second.write)
    assertNotEquals(first, second)
  }

  @Test
  fun dismiss_twice_dismissesOnlyOnce() {
    val viewModel = viewModel()
    refusedWrites.report(slot)
    refusedWrites.report(mission)
    val shown = checkNotNull(viewModel.current.value)

    viewModel.dismiss(shown)
    viewModel.dismiss(shown)

    assertEquals(mission, viewModel.current.value?.write)
    assertEquals(listOf(mission), refusedWrites.refused.value)
  }

  @Test
  fun dismiss_ofARefusalNoLongerShown_changesNothing() {
    val viewModel = viewModel()
    refusedWrites.report(mission)

    viewModel.dismiss(ShownRefusal(slot, number = 0))

    assertEquals(mission, viewModel.current.value?.write)
    assertEquals(listOf(mission), refusedWrites.refused.value)
  }

  @Test
  fun signOut_forgetsTheRefusals() {
    val viewModel = viewModel()
    refusedWrites.report(mission)
    refusedWrites.report(slot)

    authState.value = null

    assertNull(viewModel.current.value)
    assertEquals(emptyList<RefusedWrite>(), refusedWrites.refused.value)
  }

  @Test
  fun signedIn_keepsTheRefusals() {
    refusedWrites.report(mission)
    val viewModel = viewModel()

    authState.value = AuthUser("organizer", "organizer@example.com", null)

    assertEquals(mission, viewModel.current.value?.write)
  }
}
