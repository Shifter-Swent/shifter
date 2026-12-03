// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.model.time.formatDay
import com.swent.shifter.ui.navigation.NavigationTestTags
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BlockedPeopleScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  private var backs = 0
  private var retries = 0
  private val unblocked = mutableListOf<String>()

  private fun setScreen(state: BlockedPeopleUiState) {
    composeTestRule.setContent {
      ShifterTheme {
        BlockedPeopleScreen(
            state = state,
            onBack = { backs++ },
            onUnblock = { unblocked += it },
            onRetry = { retries++ },
            zone = ZoneOffset.UTC,
            today = TODAY,
        )
      }
    }
  }

  private fun tag(tag: String) = composeTestRule.onNodeWithTag(tag)

  private fun showPeople(vararg people: BlockedPerson) =
      setScreen(BlockedPeopleUiState(people = people.toList(), isLoading = false))

  @Test
  fun loading_showsTheSpinner() {
    setScreen(BlockedPeopleUiState(isLoading = true))

    tag(BlockedPeopleTestTags.LOADING).assertIsDisplayed()
  }

  @Test
  fun empty_saysNobodyIsBlocked() {
    showPeople()

    tag(BlockedPeopleTestTags.EMPTY).assertIsDisplayed()
  }

  @Test
  fun loadFailed_retry_readsTheListAgain() {
    setScreen(BlockedPeopleUiState(isLoading = false, loadFailed = true))

    tag(BlockedPeopleTestTags.LOAD_FAILED).assertIsDisplayed()
    tag(BlockedPeopleTestTags.RETRY).performClick()

    assertEquals(1, retries)
  }

  @Test
  fun people_showTheirNameAndWhenTheyWereBlocked() {
    val earlier = LocalDate.of(2027, 6, 2)
    showPeople(
        BlockedPerson("maya", "Maya Bernard", at(TODAY)),
        BlockedPerson("sam", "Sam", at(TODAY.minusDays(1))),
        BlockedPerson("gone", null, at(earlier)),
    )

    for (id in listOf("maya", "sam", "gone")) {
      tag(BlockedPeopleTestTags.row(id)).assertIsDisplayed()
    }
    composeTestRule.onNodeWithText("Maya Bernard").assertIsDisplayed()
    composeTestRule.onNodeWithText("Blocked today").assertIsDisplayed()
    composeTestRule.onNodeWithText("Blocked yesterday").assertIsDisplayed()
    composeTestRule.onNodeWithText("Unnamed member").assertIsDisplayed()
    composeTestRule.onNodeWithText("Blocked on ${earlier.formatDay()}").assertIsDisplayed()
  }

  @Test
  fun unblock_unblocksThePersonOfItsRow() {
    showPeople(
        BlockedPerson("maya", "Maya Bernard", at(TODAY)),
        BlockedPerson("sam", "Sam", at(TODAY)),
    )

    tag(BlockedPeopleTestTags.unblock("sam")).performClick()

    assertEquals(listOf("sam"), unblocked)
  }

  @Test
  fun unblock_saysWhomItUnblocks() {
    showPeople(BlockedPerson("maya", "Maya Bernard", at(TODAY)))

    composeTestRule
        .onNode(hasContentDescription("Unblock Maya Bernard") and hasText("Unblock"))
        .assertIsDisplayed()
  }

  @Test
  fun back_leavesTheScreen() {
    showPeople()

    tag(NavigationTestTags.GO_BACK_BUTTON).performClick()

    assertEquals(1, backs)
  }

  private fun at(day: LocalDate): Instant = day.atTime(9, 30).toInstant(ZoneOffset.UTC)

  private companion object {
    val TODAY: LocalDate = LocalDate.of(2027, 6, 20)
  }
}
