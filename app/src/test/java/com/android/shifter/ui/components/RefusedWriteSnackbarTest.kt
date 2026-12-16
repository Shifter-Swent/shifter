// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.components

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.R
import com.swent.shifter.model.RefusedWrite
import com.swent.shifter.model.ShownRefusal
import com.swent.shifter.model.WriteKind
import com.swent.shifter.ui.theme.ShifterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The message telling the user a change kept on the phone was refused (#1058). */
@RunWith(AndroidJUnit4::class)
class RefusedWriteSnackbarTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val dismissed = mutableListOf<ShownRefusal>()
  private var refusal by mutableStateOf<ShownRefusal?>(null)

  private fun show(write: RefusedWrite?) {
    refusal = write?.let { ShownRefusal(it, number = 0) }
    composeTestRule.setContent {
      ShifterTheme { RefusedWriteSnackbar(refusal, onDismiss = { dismissed += it }) }
    }
  }

  private fun string(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)

  private fun assertShows(write: RefusedWrite, text: String) {
    show(write)
    composeTestRule.onNodeWithText(text).assertExists()
  }

  @Test
  fun aMissionRefused_isNamed() =
      assertShows(
          RefusedWrite(WriteKind.MISSION_CREATED, "Set up the stands"),
          string(R.string.refused_write_mission_created, "Set up the stands"),
      )

  @Test
  fun aMissionRefusedWithoutItsTitle_saysANewMission() =
      assertShows(
          RefusedWrite(WriteKind.MISSION_CREATED),
          string(R.string.refused_write_mission_created_unnamed),
      )

  @Test
  fun aMissionCompletionRefused_isTold() =
      assertShows(
          RefusedWrite(WriteKind.MISSION_COMPLETED),
          string(R.string.refused_write_mission_completed),
      )

  @Test
  fun aTeamCreationRefused_isNamed() =
      assertShows(
          RefusedWrite(WriteKind.TEAM_CREATED, "Logistics"),
          string(R.string.refused_write_team_created, "Logistics"),
      )

  @Test
  fun aTeamCreationRefusedWithoutItsName_saysANewTeam() =
      assertShows(
          RefusedWrite(WriteKind.TEAM_CREATED),
          string(R.string.refused_write_team_created_unnamed),
      )

  @Test
  fun aTeamUpdateRefused_isNamed() =
      assertShows(
          RefusedWrite(WriteKind.TEAM_UPDATED, "Logistics"),
          string(R.string.refused_write_team_updated, "Logistics"),
      )

  @Test
  fun aTeamUpdateRefusedWithoutItsName_saysATeam() =
      assertShows(
          RefusedWrite(WriteKind.TEAM_UPDATED),
          string(R.string.refused_write_team_updated_unnamed),
      )

  @Test
  fun aSlotClosingRefused_isTold() =
      assertShows(RefusedWrite(WriteKind.SLOT_CLOSED), string(R.string.refused_write_slot_closed))

  @Test
  fun aManualCheckInRefused_namesTheVolunteer() =
      assertShows(
          RefusedWrite(WriteKind.MANUAL_CHECK_IN, "Ann"),
          string(R.string.refused_write_manual_check_in, "Ann"),
      )

  @Test
  fun aManualCheckInRefusedWithoutAName_saysAVolunteer() =
      assertShows(
          RefusedWrite(WriteKind.MANUAL_CHECK_IN),
          string(R.string.refused_write_manual_check_in_unnamed),
      )

  @Test
  fun aBlockRefused_isTold() =
      assertShows(RefusedWrite(WriteKind.USER_BLOCKED), string(R.string.refused_write_user_blocked))

  @Test
  fun anUnblockRefused_isTold() =
      assertShows(
          RefusedWrite(WriteKind.USER_UNBLOCKED),
          string(R.string.refused_write_user_unblocked),
      )

  @Test
  fun aReportRefused_isTold() =
      assertShows(
          RefusedWrite(WriteKind.MESSAGE_REPORTED),
          string(R.string.refused_write_message_reported),
      )

  @Test
  fun reportsHandledRefused_areTold() =
      assertShows(
          RefusedWrite(WriteKind.REPORTS_HANDLED),
          string(R.string.refused_write_reports_handled),
      )

  @Test
  fun aMessageRemovalRefused_isTold() =
      assertShows(
          RefusedWrite(WriteKind.MESSAGE_REMOVED),
          string(R.string.refused_write_message_removed),
      )

  @Test
  fun aSelfCheckInRefused_saysTheAppTriesAgain() =
      assertShows(
          RefusedWrite(WriteKind.SELF_CHECK_IN),
          string(R.string.refused_write_self_check_in),
      )

  @Test
  fun aLabelOnAKindWithoutOne_isLeftOut() =
      assertShows(
          RefusedWrite(WriteKind.SLOT_CLOSED, "Morning"),
          string(R.string.refused_write_slot_closed),
      )

  @Test
  fun nothingRefused_showsNothing() {
    show(null)

    composeTestRule.onNodeWithText(string(R.string.refused_write_dismiss)).assertDoesNotExist()
  }

  @Test
  fun ok_dismissesItAndReportsIt() {
    val write = RefusedWrite(WriteKind.SLOT_CLOSED)
    show(write)

    composeTestRule.onNodeWithText(string(R.string.refused_write_dismiss)).performClick()

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText(string(R.string.refused_write_slot_closed)).assertDoesNotExist()
    assertEquals(listOf(ShownRefusal(write, number = 0)), dismissed)
  }

  @Test
  fun aRefusalTakenAway_isNoLongerShownNorReported() {
    show(RefusedWrite(WriteKind.SLOT_CLOSED))
    composeTestRule.onNodeWithText(string(R.string.refused_write_slot_closed)).assertExists()

    refusal = null

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText(string(R.string.refused_write_slot_closed)).assertDoesNotExist()
    composeTestRule.onNodeWithTag(RefusedWriteSnackbarTestTags.SNACKBAR).assertExists()
    assertEquals(emptyList<ShownRefusal>(), dismissed)
  }
}
