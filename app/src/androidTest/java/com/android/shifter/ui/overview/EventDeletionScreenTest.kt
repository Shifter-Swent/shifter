// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.overview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.mission.AssignDialogTestTags
import com.swent.shifter.ui.mission.AssignState
import com.swent.shifter.ui.mission.AssigneeSelection
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The deletion of an event on the organizer's Overview: its menu, its dialogs and its page. */
@RunWith(AndroidJUnit4::class)
class EventDeletionScreenTest {

  @get:Rule val compose = createComposeRule()

  private val now = Instant.parse("2027-06-20T12:00:00Z")
  // Connected: the connection is known to work, so that finishing a deletion may be tried.
  private val loaded = OrganizerOverviewUiState(isLoading = false, connected = true)

  private fun show(
      deletion: EventDeletion,
      actions: OrganizerOverviewActions = OrganizerOverviewActions(),
  ) = show({ loaded.copy(deletion = deletion) }, actions)

  /** Shows the Overview of [state], read again whenever a state it reads changes. */
  private fun show(
      state: () -> OrganizerOverviewUiState,
      actions: OrganizerOverviewActions = OrganizerOverviewActions(),
  ) {
    compose.setContent {
      ShifterTheme(darkTheme = true) {
        OrganizerOverviewContent(
            state = state(),
            actions = actions,
            now = now,
            zone = ZoneOffset.UTC,
            eventTitle = "Beach cleanup",
        )
      }
    }
  }

  @Test
  fun menu_opensWithDeleteTheEvent_andTheItemReportsTheChoice() {
    var deleteClicks = 0
    compose.setContent { ShifterTheme(darkTheme = true) { DeleteEventMenu { deleteClicks++ } } }

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.DELETE_EVENT_ITEM).assertDoesNotExist()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.MENU_BUTTON).performClick()
    compose.onNodeWithText("Delete the event").assertIsDisplayed()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.DELETE_EVENT_ITEM).performClick()

    assertEquals(1, deleteClicks)
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.DELETE_EVENT_ITEM).assertDoesNotExist()
  }

  @Test
  fun menu_dismissedWithoutAChoice_closesWithoutAsking() {
    var deleteClicks = 0
    compose.setContent { ShifterTheme(darkTheme = true) { DeleteEventMenu { deleteClicks++ } } }
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.MENU_BUTTON).performClick()

    pressBack()

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.DELETE_EVENT_ITEM).assertDoesNotExist()
    assertEquals(0, deleteClicks)
    // And it opens again.
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.MENU_BUTTON).performClick()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.DELETE_EVENT_ITEM).assertIsDisplayed()
  }

  @Test
  fun none_showsTheOverviewWithoutAnyDialog() {
    show(EventDeletion.NONE)

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.SCREEN).assertIsDisplayed()
    compose.onNodeWithTag(DeleteEventDialogTestTags.DIALOG).assertDoesNotExist()
    compose.onNodeWithTag(DeleteEventDialogTestTags.FAILED_DIALOG).assertDoesNotExist()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.DELETION_UNFINISHED).assertDoesNotExist()
  }

  @Test
  fun confirming_asksAboutTheEvent_andItsButtonsReportTheChoice() {
    var deleted = 0
    var kept = 0
    show(
        EventDeletion.CONFIRMING,
        OrganizerOverviewActions(onDeleteEvent = { deleted++ }, onKeepEvent = { kept++ }),
    )

    compose.onNodeWithText("Are you sure you want to delete Beach cleanup?").assertIsDisplayed()
    compose.onNodeWithTag(DeleteEventDialogTestTags.CANCEL_BUTTON).performClick()
    compose.onNodeWithTag(DeleteEventDialogTestTags.CONFIRM_BUTTON).performClick()

    assertEquals(1, kept)
    assertEquals(1, deleted)
  }

  @Test
  fun confirming_backPressKeepsTheEvent() {
    var kept = 0
    show(EventDeletion.CONFIRMING, OrganizerOverviewActions(onKeepEvent = { kept++ }))

    pressBack()

    compose.waitForIdle()
    assertEquals(1, kept)
  }

  @Test
  fun deleting_disablesTheButtons_andBackPressDoesNotCloseIt() {
    var kept = 0
    show(EventDeletion.DELETING, OrganizerOverviewActions(onKeepEvent = { kept++ }))

    compose
        .onNodeWithText("Deleting…")
        .assertIsDisplayed()
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    compose.onNodeWithTag(DeleteEventDialogTestTags.CONFIRM_BUTTON).assertIsNotEnabled()
    compose.onNodeWithTag(DeleteEventDialogTestTags.CANCEL_BUTTON).assertIsNotEnabled()
    pressBack()

    compose.waitForIdle()
    compose.onNodeWithTag(DeleteEventDialogTestTags.DIALOG).assertIsDisplayed()
    assertEquals(0, kept)
  }

  @Test
  fun deleting_inTime_showsNeitherTheSlowMessageNorTheWayBack() {
    show(EventDeletion.DELETING)

    compose.onNodeWithTag(DeleteEventDialogTestTags.SLOW_MESSAGE).assertDoesNotExist()
    compose.onNodeWithTag(DeleteEventDialogTestTags.LEAVE_BUTTON).assertDoesNotExist()
    compose.onNodeWithTag(DeleteEventDialogTestTags.CANCEL_BUTTON).assertIsDisplayed()
  }

  @Test
  fun deleting_whenSlow_saysItAndOffersToGoBackToTheEvents() {
    var left = 0
    var kept = 0
    show(
        { loaded.copy(deletion = EventDeletion.DELETING, deletionSlow = true) },
        OrganizerOverviewActions(onLeave = { left++ }, onKeepEvent = { kept++ }),
    )

    compose
        .onNodeWithTag(DeleteEventDialogTestTags.SLOW_MESSAGE)
        .assertIsDisplayed()
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    compose.onNodeWithText("Deleting…").assertIsDisplayed()
    compose.onNodeWithTag(DeleteEventDialogTestTags.CONFIRM_BUTTON).assertIsNotEnabled()
    // The way back replaces "No, keep it": a deletion running cannot be called off.
    compose.onNodeWithTag(DeleteEventDialogTestTags.CANCEL_BUTTON).assertDoesNotExist()
    pressBack()
    compose.waitForIdle()
    compose.onNodeWithTag(DeleteEventDialogTestTags.DIALOG).assertIsDisplayed()
    compose.onNodeWithTag(DeleteEventDialogTestTags.LEAVE_BUTTON).performClick()

    assertEquals(1, left)
    assertEquals(0, kept)
  }

  @Test
  fun confirming_offline_saysDeletingNeedsAConnection_andCannotBeConfirmed() {
    var deleted = 0
    var kept = 0
    show(
        { loaded.copy(deletion = EventDeletion.CONFIRMING, offline = true) },
        OrganizerOverviewActions(onDeleteEvent = { deleted++ }, onKeepEvent = { kept++ }),
    )

    compose
        .onNodeWithTag(DeleteEventDialogTestTags.OFFLINE_MESSAGE)
        .assertIsDisplayed()
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    compose.onNodeWithTag(DeleteEventDialogTestTags.CONFIRM_BUTTON).assertIsNotEnabled()
    compose.onNodeWithTag(DeleteEventDialogTestTags.CANCEL_BUTTON).assertIsEnabled()
    compose.onNodeWithTag(DeleteEventDialogTestTags.CANCEL_BUTTON).performClick()

    assertEquals(0, deleted)
    assertEquals(1, kept)
  }

  @Test
  fun confirming_online_hasNoOfflineMessage_andCanBeConfirmed() {
    show(EventDeletion.CONFIRMING)

    compose.onNodeWithTag(DeleteEventDialogTestTags.OFFLINE_MESSAGE).assertDoesNotExist()
    compose.onNodeWithTag(DeleteEventDialogTestTags.CONFIRM_BUTTON).assertIsEnabled()
  }

  @Test
  fun deleting_whileOffline_doesNotSayItNeedsAConnection() {
    show({ loaded.copy(deletion = EventDeletion.DELETING, offline = true) })

    compose.onNodeWithTag(DeleteEventDialogTestTags.OFFLINE_MESSAGE).assertDoesNotExist()
    compose.onNodeWithText("Deleting…").assertIsDisplayed()
  }

  @Test
  fun notDeleted_whileOffline_canStillTryAgain() {
    var deleted = 0
    show(
        { loaded.copy(deletion = EventDeletion.NOT_DELETED, offline = true) },
        OrganizerOverviewActions(onDeleteEvent = { deleted++ }),
    )

    compose.onNodeWithText("Retry").assertIsEnabled().performClick()

    assertEquals(1, deleted)
  }

  @Test
  fun notDeleted_offersToRetryOrCancel() {
    var deleted = 0
    var kept = 0
    show(
        EventDeletion.NOT_DELETED,
        OrganizerOverviewActions(onDeleteEvent = { deleted++ }, onKeepEvent = { kept++ }),
    )

    compose.onNodeWithTag(DeleteEventDialogTestTags.FAILED_DIALOG).assertIsDisplayed()
    compose.onNodeWithTag(DeleteEventDialogTestTags.DIALOG).assertDoesNotExist()
    compose.onNodeWithText("Retry").performClick()
    compose.onNodeWithText("Cancel").performClick()

    assertEquals(1, deleted)
    assertEquals(1, kept)
  }

  @Test
  fun notDeleted_backPressCancels() {
    var kept = 0
    show(EventDeletion.NOT_DELETED, OrganizerOverviewActions(onKeepEvent = { kept++ }))

    pressBack()

    compose.waitForIdle()
    assertEquals(1, kept)
  }

  @Test
  fun unfinished_replacesTheOverviewWithTheFinishPage() {
    var finished = 0
    show(EventDeletion.UNFINISHED, OrganizerOverviewActions(onFinishDeletion = { finished++ }))

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.DELETION_UNFINISHED).assertIsDisplayed()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.SCREEN).assertDoesNotExist()
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_ERROR)
        .assertDoesNotExist()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_BUTTON).assertIsEnabled()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_BUTTON).performClick()

    assertEquals(1, finished)
  }

  @Test
  fun unfinished_hidesTheAssignDialog() {
    val assigning =
        AssignState("m1", "Set up the collection", limit = 2, AssigneeSelection(slot = null))
    show({ loaded.copy(deletion = EventDeletion.UNFINISHED, assigning = assigning) })

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.DELETION_UNFINISHED).assertIsDisplayed()
    compose.onNodeWithTag(AssignDialogTestTags.DIALOG).assertDoesNotExist()
  }

  @Test
  fun finishing_disablesTheButtonAndSaysItIsWorking() {
    show(EventDeletion.FINISHING)

    compose.onNodeWithText("Finishing the deletion…").assertIsDisplayed()
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_BUTTON)
        .assertIsNotEnabled()
  }

  @Test
  fun finishing_inTime_showsNeitherTheSlowMessageNorTheWayBack() {
    show(EventDeletion.FINISHING)

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_SLOW).assertDoesNotExist()
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_LEAVE_BUTTON)
        .assertDoesNotExist()
  }

  @Test
  fun finishing_whenSlow_saysItAndOffersToGoBackToTheEvents() {
    var left = 0
    show(
        { loaded.copy(deletion = EventDeletion.FINISHING, deletionSlow = true) },
        OrganizerOverviewActions(onLeave = { left++ }),
    )

    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_SLOW)
        .assertIsDisplayed()
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_BUTTON)
        .assertIsNotEnabled()
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_LEAVE_BUTTON)
        .performClick()

    assertEquals(1, left)
  }

  @Test
  fun unfinished_offline_saysFinishingNeedsAConnection_andOffersToGoBack() {
    var finished = 0
    var left = 0
    show(
        { loaded.copy(deletion = EventDeletion.UNFINISHED, connected = false, offline = true) },
        OrganizerOverviewActions(onFinishDeletion = { finished++ }, onLeave = { left++ }),
    )

    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_OFFLINE)
        .assertIsDisplayed()
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_BUTTON)
        .assertIsNotEnabled()
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_LEAVE_BUTTON)
        .performClick()

    assertEquals(0, finished)
    assertEquals(1, left)
  }

  @Test
  fun unfinished_untilTheConnectionIsKnown_saysItIsChecked_andCannotBeFinished() {
    var finished = 0
    show(
        { loaded.copy(deletion = EventDeletion.UNFINISHED, connected = false) },
        OrganizerOverviewActions(onFinishDeletion = { finished++ }),
    )

    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_CHECKING)
        .assertIsDisplayed()
    compose.onNodeWithText("Checking the connection…").assertIsDisplayed()
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_OFFLINE)
        .assertDoesNotExist()
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_BUTTON)
        .assertIsNotEnabled()
    // Nothing to leave yet: the check is short, and the way back only shows once offline.
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_LEAVE_BUTTON)
        .assertDoesNotExist()
    assertEquals(0, finished)
  }

  @Test
  fun unfinished_whenTheListsCannotBeRead_canStillBeFinished() {
    // Nothing is known of the connection then: a button that never works would be worse.
    var finished = 0
    show(
        { loaded.copy(deletion = EventDeletion.UNFINISHED, connected = false, loadFailed = true) },
        OrganizerOverviewActions(onFinishDeletion = { finished++ }),
    )

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_BUTTON).performClick()

    assertEquals(1, finished)
  }

  @Test
  fun unfinished_online_hasNoStatusLineNorWayBack() {
    show(EventDeletion.UNFINISHED)

    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_OFFLINE)
        .assertDoesNotExist()
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_CHECKING)
        .assertDoesNotExist()
    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_LEAVE_BUTTON)
        .assertDoesNotExist()
  }

  @Test
  fun finishing_whenTheConnectionIsLost_keepsTheSpinner_andNoOfflineMessage() {
    // The deletion already runs: the slow message, not the offline one, tells what to do.
    show({ loaded.copy(deletion = EventDeletion.FINISHING, connected = false, offline = true) })

    compose
        .onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_OFFLINE)
        .assertDoesNotExist()
    compose.onNodeWithText("Finishing the deletion…").assertIsDisplayed()
  }

  @Test
  fun unfinished_withALateFlag_doesNotShowTheSlowMessage() {
    // The flag is only meant while the deletion is being finished.
    show({ loaded.copy(deletion = EventDeletion.UNFINISHED, deletionSlow = true) })

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_SLOW).assertDoesNotExist()
  }

  @Test
  fun stillUnfinished_showsTheError_andTheButtonWorksAgain() {
    show(EventDeletion.STILL_UNFINISHED)

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_ERROR).assertIsDisplayed()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.FINISH_DELETION_BUTTON).assertIsEnabled()
  }

  @Test
  fun deleted_leavesTheEventOnce() {
    var left = 0
    var state by mutableStateOf(loaded.copy(deletion = EventDeletion.DELETED))
    show({ state }, OrganizerOverviewActions(onDeleted = { left++ }))
    compose.waitForIdle()

    // Another change while it stays deleted, as a listener may still bring one meanwhile.
    state = state.copy(isLoading = true)

    compose.waitForIdle()
    assertEquals(1, left)
  }

  @Test
  fun deleted_drawsNothingOfTheOverviewWhileLeaving() {
    val assigning =
        AssignState("m1", "Set up the collection", limit = 2, AssigneeSelection(slot = null))
    show({ loaded.copy(deletion = EventDeletion.DELETED, assigning = assigning) })

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.SCREEN).assertDoesNotExist()
    compose.onNodeWithTag(AssignDialogTestTags.DIALOG).assertDoesNotExist()
    compose.onNodeWithTag(DeleteEventDialogTestTags.DIALOG).assertDoesNotExist()
    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.DELETION_UNFINISHED).assertDoesNotExist()
  }

  @Test
  fun notYetDeleted_doesNotLeaveTheEvent() {
    var left = 0
    show(EventDeletion.DELETING, OrganizerOverviewActions(onDeleted = { left++ }))

    compose.waitForIdle()
    assertEquals(0, left)
  }
}
