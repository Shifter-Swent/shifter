// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import com.swent.shifter.model.block.BlockRepositoryException
import com.swent.shifter.model.block.BlockedUser
import com.swent.shifter.model.block.FakeBlockRepository
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserRepositoryException
import com.swent.shifter.utils.MainDispatcherRule
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BlockedPeopleViewModelTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  private val blocks = FakeBlockRepository(clock = { LATER })
  private val users =
      FakeUserRepository(listOf(user(ME, "Liam"), user(MAYA, "Maya Bernard"), user(SAM, " ")))

  private fun viewModel(currentUserId: String? = ME) =
      BlockedPeopleViewModel(blocks, users) { currentUserId }

  @Test
  fun load_listsThePeopleBlockedWithTheirNames_mostRecentFirst() = runTest {
    blocks.add(ME, BlockedUser(MAYA, EARLIER))
    blocks.add(ME, BlockedUser(SAM, LATER))
    blocks.add(OTHER, BlockedUser(MAYA, EARLIER))

    val state = viewModel().uiState.value

    assertFalse(state.isLoading)
    assertFalse(state.loadFailed)
    assertEquals(
        listOf(BlockedPerson(SAM, null, LATER), BlockedPerson(MAYA, "Maya Bernard", EARLIER)),
        state.people,
    )
  }

  @Test
  fun load_withSomeoneWithoutProfile_hasNoName() = runTest {
    blocks.add(ME, BlockedUser("gone", EARLIER))

    assertEquals(listOf(BlockedPerson("gone", null, EARLIER)), viewModel().uiState.value.people)
  }

  @Test
  fun load_whenTheNamesCannotBeRead_stillListsThePeople() = runTest {
    blocks.add(ME, BlockedUser(MAYA, EARLIER))
    users.failure = UserRepositoryException.Unavailable()

    val state = viewModel().uiState.value

    assertFalse(state.loadFailed)
    assertEquals(listOf(MAYA), state.people.map { it.userId })
  }

  @Test
  fun load_withNobodyBlocked_showsAnEmptyList() = runTest {
    val state = viewModel().uiState.value

    assertFalse(state.isLoading)
    assertTrue(state.people.isEmpty())
  }

  @Test
  fun load_whenTheListFails_showsTheErrorUntilARetryReadsIt() = runTest {
    blocks.add(ME, BlockedUser(MAYA, EARLIER))
    blocks.failure = BlockRepositoryException.Unknown()
    val viewModel = viewModel()
    assertTrue(viewModel.uiState.value.loadFailed)

    blocks.failure = null
    viewModel.load()

    val state = viewModel.uiState.value
    assertFalse(state.loadFailed)
    assertEquals(listOf(MAYA), state.people.map { it.userId })
  }

  @Test
  fun load_withNobodySignedIn_fails() = runTest {
    assertTrue(viewModel(currentUserId = null).uiState.value.loadFailed)
  }

  @Test
  fun people_blockedFromTheChat_showUpInRealTime() = runTest {
    val viewModel = viewModel()

    blocks.block(ME, MAYA)

    assertEquals(
        listOf(BlockedPerson(MAYA, "Maya Bernard", LATER)),
        viewModel.uiState.value.people,
    )
  }

  @Test
  fun unblock_takesThePersonOffTheList() = runTest {
    blocks.add(ME, BlockedUser(MAYA, EARLIER))
    blocks.add(ME, BlockedUser(SAM, LATER))
    val viewModel = viewModel()

    viewModel.unblock(MAYA)

    assertEquals(listOf(SAM), viewModel.uiState.value.people.map { it.userId })
    assertEquals(listOf(SAM), blocks.blocked(ME).first().map { it.userId })
  }

  @Test
  fun unblock_whenItFails_tellsTheUserOnce() = runTest {
    blocks.add(ME, BlockedUser(MAYA, EARLIER))
    val viewModel = viewModel()
    blocks.failure = BlockRepositoryException.Unknown()

    viewModel.unblock(MAYA)
    assertEquals(
        BlockedPerson(MAYA, "Maya Bernard", EARLIER),
        viewModel.uiState.value.unblockFailed,
    )

    viewModel.onUnblockErrorShown()
    assertNull(viewModel.uiState.value.unblockFailed)
  }

  private fun user(uid: String, name: String) =
      User(uid = uid, displayName = name, email = "$uid@example.com", createdAt = EARLIER)

  private companion object {
    const val ME = "me"
    const val MAYA = "maya"
    const val SAM = "sam"
    const val OTHER = "other"
    val EARLIER: Instant = Instant.parse("2027-06-19T09:30:00Z")
    val LATER: Instant = Instant.parse("2027-06-20T09:30:00Z")
  }
}
