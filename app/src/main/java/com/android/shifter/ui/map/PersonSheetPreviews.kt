// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.ui.theme.ShifterTheme

// Previews of PersonSheet, kept apart from the screen: they are tooling the IDE renders and no test
// ever runs, so coverage is told to leave this file alone.

private val THERE = GeoPosition(46.52, 6.57)

private val WATER_TEAM = ChatChannelId.Team("festival", "water")

/**
 * As in the Figma: a volunteer 120 m away, a stale manager while the user's position is unknown,
 * and an organizer without a name nor a team.
 */
@Preview(
    name = "Dark",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
    backgroundColor = 0xFF151D27,
)
@Preview(
    name = "Light",
    uiMode = Configuration.UI_MODE_NIGHT_NO,
    showBackground = true,
    backgroundColor = 0xFFEEF2F7,
)
@Composable
private fun PersonSheetPreview() {
  ShifterTheme {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      PersonSheet(
          SelectedPerson(
              MapPerson(
                  "maya",
                  PersonRole.VOLUNTEER,
                  "Maya Rossi",
                  THERE,
                  minutesAgo = 2,
                  isStale = false,
                  teams = listOf("Water team"),
                  channel = WATER_TEAM,
              ),
              distanceMeters = 120.0,
          ),
          onDismiss = {},
          onContact = {},
      )
      PersonSheet(
          SelectedPerson(
              MapPerson(
                  "alex",
                  PersonRole.MANAGER,
                  "Alex Martin",
                  THERE,
                  minutesAgo = 25,
                  isStale = true,
                  teams = listOf("Water team"),
                  channel = WATER_TEAM,
              ),
              distanceMeters = null,
          ),
          onDismiss = {},
          onContact = {},
      )
      PersonSheet(
          SelectedPerson(
              MapPerson(
                  "lea",
                  PersonRole.ORGANIZER,
                  null,
                  THERE,
                  minutesAgo = 0,
                  isStale = false,
                  channel = ChatChannelId.Admin("festival"),
              ),
              distanceMeters = 1_840.0,
          ),
          onDismiss = {},
          onContact = {},
      )
    }
  }
}
