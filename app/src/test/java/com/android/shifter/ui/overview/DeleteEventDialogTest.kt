// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.overview

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What the organizer's confirmation of a deletion tells about the members (#802). */
@RunWith(AndroidJUnit4::class)
class DeleteEventDialogTest {

  @get:Rule val compose = createComposeRule()

  private val now = Instant.parse("2025-06-10T10:00:00Z")

  private fun show(membersWillBeTold: Boolean) {
    compose.setContent {
      ShifterTheme {
        DeleteEventDialog(
            eventTitle = "City Marathon",
            deletion = EventDeletion.CONFIRMING,
            slow = false,
            offline = false,
            onConfirm = {},
            onKeep = {},
            onLeave = {},
            membersWillBeTold = membersWillBeTold,
        )
      }
    }
  }

  private fun periodEndingIn(offset: Duration) =
      OrganizerOverviewUiState(eventPeriod = now.minus(Duration.ofDays(1))..now.plus(offset))

  @Test
  fun confirmation_withMembersToTell_saysTheyWillSeeTheDeletion() {
    show(membersWillBeTold = true)

    compose.onNodeWithTag(DeleteEventDialogTestTags.DIALOG).assertIsDisplayed()
    compose.onNodeWithText(MEMBERS_TOLD, substring = true).assertIsDisplayed()
  }

  @Test
  fun confirmation_withoutMembersToTell_staysSilentAboutThem() {
    show(membersWillBeTold = false)

    compose.onNodeWithTag(DeleteEventDialogTestTags.DIALOG).assertIsDisplayed()
    compose.onNodeWithText(MEMBERS_TOLD, substring = true).assertDoesNotExist()
  }

  @Test
  fun membersWillBeTold_whenTheEventIsNotOver_isTrue() {
    assertTrue(periodEndingIn(Duration.ofHours(3)).membersWillBeTold(now))
  }

  @Test
  fun membersWillBeTold_whenTheEventIsOver_isFalse() {
    assertFalse(periodEndingIn(Duration.ZERO).membersWillBeTold(now))
    assertFalse(periodEndingIn(Duration.ofHours(-3)).membersWillBeTold(now))
  }

  @Test
  fun membersWillBeTold_beforeTheEventIsRead_isFalse() {
    assertFalse(OrganizerOverviewUiState().membersWillBeTold(now))
  }

  private companion object {
    const val MEMBERS_TOLD = "Members will see that it was deleted"
  }
}
