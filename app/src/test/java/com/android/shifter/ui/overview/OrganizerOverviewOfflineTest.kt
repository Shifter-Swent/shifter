// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.overview

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swent.shifter.ui.components.OfflineNoticeTestTags
import com.swent.shifter.ui.components.time.formatLastSynced
import com.swent.shifter.ui.theme.ShifterTheme
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The offline notice of the organizer's Overview, and when it says the event last synced. */
@RunWith(AndroidJUnit4::class)
class OrganizerOverviewOfflineTest {

  @get:Rule val compose = createComposeRule()

  private fun show(state: OrganizerOverviewUiState) {
    compose.setContent {
      ShifterTheme {
        OrganizerOverviewContent(state, OrganizerOverviewActions(), now = Instant.now())
      }
    }
  }

  private fun lastSynced() =
      compose.onNodeWithTag(OfflineNoticeTestTags.LAST_SYNCED, useUnmergedTree = true)

  @Test
  fun offline_afterASync_saysWhenItLastSynced() {
    val syncedAt = Instant.now().minus(Duration.ofMinutes(20))
    show(OrganizerOverviewUiState(isLoading = false, offline = true, lastSyncedAt = syncedAt))

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.OFFLINE_NOTICE).assertIsDisplayed()
    val resources = ApplicationProvider.getApplicationContext<Context>().resources
    lastSynced()
        .assertTextEquals(
            formatLastSynced(resources, syncedAt, Instant.now(), ZoneId.systemDefault())
        )
  }

  @Test
  fun offline_neverSynced_saysNoTime() {
    show(OrganizerOverviewUiState(isLoading = false, offline = true))

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.OFFLINE_NOTICE).assertIsDisplayed()
    lastSynced().assertDoesNotExist()
  }

  @Test
  fun online_showsNoSyncTime() {
    show(OrganizerOverviewUiState(isLoading = false, lastSyncedAt = Instant.now()))

    compose.onNodeWithTag(OrganizerOverviewScreenTestTags.OFFLINE_NOTICE).assertDoesNotExist()
    lastSynced().assertDoesNotExist()
  }
}
