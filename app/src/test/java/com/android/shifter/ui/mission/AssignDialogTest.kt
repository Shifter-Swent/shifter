// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.mission

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.R
import com.swent.shifter.model.mission.AssigneeOption
import com.swent.shifter.model.schedule.TimeSlot
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AssignDialogTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val calls = mutableListOf<String>()

  private fun showDialog(assigning: AssignState) {
    composeTestRule.setContent {
      ShifterTheme {
        AssignDialog(
            assigning = assigning,
            onToggle = { calls += "toggle $it" },
            onRetry = { calls += "retry" },
            onSave = { calls += "save" },
            onDismiss = { calls += "dismiss" },
        )
      }
    }
  }

  @Test
  fun assignDialog_reportsEachTapToItsCallback() {
    showDialog(assigning())

    composeTestRule.onNodeWithTag(AssignDialogTestTags.OVER_LIMIT).assertDoesNotExist()
    composeTestRule.onNodeWithTag(AssignDialogTestTags.ERROR).assertDoesNotExist()
    composeTestRule.onNodeWithTag(AssignDialogTestTags.OUTSIDE_SHIFTS).assertDoesNotExist()
    composeTestRule.onNodeWithTag(AssigneePickerTestTags.option("u2")).performClick()
    composeTestRule.onNodeWithTag(AssignDialogTestTags.SAVE).assertIsEnabled().performClick()
    composeTestRule.onNodeWithTag(AssignDialogTestTags.CANCEL).performClick()

    assertEquals(listOf("toggle u2", "save", "dismiss"), calls)
  }

  @Test
  fun retry_afterTheCandidatesFailed_isReportedAndSaveStaysOff() {
    showDialog(assigning(candidates = emptyList(), loadFailed = true))

    composeTestRule.onNodeWithTag(AssigneePickerTestTags.RETRY).performClick()

    assertEquals(listOf("retry"), calls)
    composeTestRule.onNodeWithTag(AssignDialogTestTags.SAVE).assertIsNotEnabled()
  }

  @Test
  fun loadFailed_offline_saysAConnectionIsNeeded() {
    showDialog(assigning(candidates = emptyList(), loadFailed = true, needsConnection = true))

    composeTestRule
        .onNodeWithTag(AssigneePickerTestTags.LOAD_ERROR)
        .assertTextEquals(
            ApplicationProvider.getApplicationContext<Context>()
                .getString(R.string.assignee_picker_needs_connection)
        )
  }

  @Test
  fun refusedOutsideShifts_saysWhy() {
    showDialog(assigning(outsideShiftsRefused = true))

    composeTestRule.onNodeWithTag(AssignDialogTestTags.OUTSIDE_SHIFTS).assertIsDisplayed()
  }

  @Test
  fun assignDialog_whileTheCandidatesLoad_cannotSave() {
    showDialog(assigning(candidates = emptyList(), isLoading = true))

    composeTestRule.onNodeWithTag(AssignDialogTestTags.SAVE).assertIsNotEnabled()
  }

  @Test
  fun assignDialog_withTooManyPicked_saysSoAndCannotSave() {
    showDialog(assigning(limit = 1, selectedIds = listOf("u1", "u2")))

    composeTestRule
        .onNodeWithTag(AssignDialogTestTags.OVER_LIMIT)
        .assertTextEquals("This mission now needs only 1 person. Unpick some to save.")
    composeTestRule.onNodeWithTag(AssignDialogTestTags.SAVE).assertIsNotEnabled()
  }

  @Test
  fun assignDialog_whileSaving_cannotBeSavedCancelledNorPicked() {
    showDialog(assigning(isSaving = true))

    composeTestRule.onNodeWithTag(AssignDialogTestTags.SAVE).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(AssignDialogTestTags.CANCEL).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(AssigneePickerTestTags.option("u2")).assertIsNotEnabled()
  }

  @Test
  fun saving_showsTheIndicatorOnSave() {
    showDialog(assigning(isSaving = true))

    composeTestRule
        .onNodeWithTag(AssignDialogTestTags.SAVING, useUnmergedTree = true)
        .assertIsDisplayed()
        .assertContentDescriptionEquals(
            ApplicationProvider.getApplicationContext<Context>()
                .getString(R.string.assign_dialog_saving)
        )
    composeTestRule.onNodeWithTag(AssignDialogTestTags.SAVE).assert(!hasText("Save"))
  }

  @Test
  fun notSaving_showsTheLabel() {
    showDialog(assigning())

    composeTestRule
        .onNodeWithTag(AssignDialogTestTags.SAVING, useUnmergedTree = true)
        .assertDoesNotExist()
    composeTestRule.onNodeWithTag(AssignDialogTestTags.SAVE).assertTextEquals("Save")
  }

  @Test
  fun pressBack_closesTheDialog() {
    showDialog(assigning())

    pressBack()

    composeTestRule.runOnIdle { assertEquals(listOf("dismiss"), calls) }
  }

  @Test
  fun pressBack_whileSaving_keepsTheDialogOpen() {
    showDialog(assigning(isSaving = true))

    pressBack()

    composeTestRule.runOnIdle { assertEquals(emptyList<String>(), calls) }
  }

  @Test
  fun assignDialog_afterAFailedSave_showsTheError() {
    showDialog(assigning(saveFailed = true))

    composeTestRule
        .onNodeWithTag(AssignDialogTestTags.ERROR)
        .assertIsDisplayed()
        .assertTextEquals("Could not save who is assigned. Try again.")
    composeTestRule.onNodeWithTag(AssignDialogTestTags.SAVE).assertIsEnabled()
  }

  @Test
  fun assignDialog_afterASaveOffline_saysItNeedsAConnection() {
    showDialog(assigning(saveFailed = true, saveNeedsConnection = true))

    composeTestRule
        .onNodeWithTag(AssignDialogTestTags.ERROR)
        .assertIsDisplayed()
        .assertTextEquals("Assigning volunteers needs a connection.")
    composeTestRule.onNodeWithTag(AssignDialogTestTags.SAVE).assertIsEnabled()
  }

  @Test
  fun assignDialog_withSomeoneBusy_namesTheMissionInTheWay() {
    showDialog(assigning(saveFailed = true, busyWith = "Gate"))

    composeTestRule
        .onNodeWithTag(AssignDialogTestTags.ERROR)
        .assertIsDisplayed()
        .assertTextEquals("Someone you picked is already on \"Gate\" at that time.")
    composeTestRule.onNodeWithTag(AssignDialogTestTags.SAVE).assertIsEnabled()
  }

  @Test
  fun assignDialog_withSomeoneBusyAndNamed_namesThemAndTheMission() {
    showDialog(assigning(saveFailed = true, busyWith = "Gate", busyName = "Ada"))

    composeTestRule
        .onNodeWithTag(AssignDialogTestTags.ERROR)
        .assertIsDisplayed()
        .assertTextEquals("Ada is already on \"Gate\" at that time.")
  }

  @Test
  fun assignDialog_withSomeoneLocked_showsThemPickedButNotTappable() {
    showDialog(assigning(selectedIds = listOf("u1"), lockedIds = setOf("u1")))

    composeTestRule.onNodeWithTag(AssigneePickerTestTags.option("u1")).assertIsOn()
    composeTestRule.onNodeWithTag(AssigneePickerTestTags.option("u1")).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(AssigneePickerTestTags.option("u2")).assertIsEnabled()
    // Screen readers say why they can't be unpicked, unlike a row blocked by the limit.
    composeTestRule
        .onNodeWithTag(AssigneePickerTestTags.option("u1"))
        .assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Already assigned")
        )
    composeTestRule
        .onNodeWithTag(AssigneePickerTestTags.option("u2"))
        .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
  }

  @Test
  fun assignDialog_withSomeoneOutsideTheirShifts_saysWhyTheyCannotBePicked() {
    val shifts = listOf(TimeSlot(at(8), at(10)))
    showDialog(
        assigning(
            limit = 3,
            slot = TimeSlot(at(14), at(15)),
            candidates =
                listOf(
                    AssigneeOption("u1", "Ada", shifts = shifts),
                    AssigneeOption("u2", "Bob", shifts = shifts),
                    AssigneeOption("u3", "Cléo", shifts = null),
                ),
            selectedIds = listOf("u1"),
        )
    )

    // Ada is already on the mission: she can still be unpicked.
    composeTestRule
        .onNodeWithTag(AssigneePickerTestTags.option("u1"))
        .assertIsEnabled()
        .assertTextEquals("Ada", "Their shifts don't cover this mission")
    composeTestRule
        .onNodeWithTag(AssigneePickerTestTags.option("u2"))
        .assertIsNotEnabled()
        .assertTextEquals("Bob", "Their shifts don't cover this mission")
    composeTestRule
        .onNodeWithTag(AssigneePickerTestTags.option("u3"))
        .assertIsEnabled()
        .assertTextEquals("Cléo")
  }

  private fun at(hour: Long): Instant = Instant.EPOCH.plusSeconds(hour * 3600)

  /** The people picked for a mission needing [limit] of them, among Ada and Bob by default. */
  private fun assigning(
      limit: Int = 2,
      slot: TimeSlot? = null,
      candidates: List<AssigneeOption> =
          listOf(
              AssigneeOption("u1", "Ada", shifts = null),
              AssigneeOption("u2", "Bob", shifts = null),
          ),
      selectedIds: List<String> = listOf("u1"),
      isLoading: Boolean = false,
      loadFailed: Boolean = false,
      needsConnection: Boolean = false,
      isSaving: Boolean = false,
      saveFailed: Boolean = false,
      saveNeedsConnection: Boolean = false,
      lockedIds: Set<String> = emptySet(),
      busyWith: String? = null,
      busyName: String? = null,
      outsideShiftsRefused: Boolean = false,
  ) =
      AssignState(
          missionId = "m1",
          title = "Bar",
          limit = limit,
          selection =
              AssigneeSelection(
                  slot = slot,
                  candidates = candidates,
                  selectedIds = selectedIds,
                  isLoading = isLoading,
                  loadFailed = loadFailed,
                  needsConnection = needsConnection,
                  lockedIds = lockedIds,
              ),
          isSaving = isSaving,
          saveFailed = saveFailed,
          saveNeedsConnection = saveNeedsConnection,
          busyWith = busyWith,
          busyName = busyName,
          outsideShiftsRefused = outsideShiftsRefused,
      )
}
