// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.ui.theme.ShifterTheme

// Previews of PersonDot, kept apart from the screen: they are tooling the IDE renders and no test
// ever runs, so coverage is told to leave this file alone.

private val HERE = GeoPosition(46.52, 6.57)

private fun person(name: String?, role: PersonRole, isStale: Boolean = false) =
    MapPerson(
        name.orEmpty(),
        role,
        name,
        HERE,
        minutesAgo = 0,
        isStale = isStale,
        channel = ChatChannelId.Admin("festival"),
    )

/**
 * A volunteer, a manager, an organizer, a stale position, a one-word name and an unknown one, on
 * each map.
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
private fun PersonDotPreview() {
  ShifterTheme {
    Row(
        modifier = Modifier.padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      PersonDot(person("Maya Rossi", PersonRole.VOLUNTEER))
      PersonDot(person("Ana Xavier", PersonRole.MANAGER))
      PersonDot(person("Léa Bernard", PersonRole.ORGANIZER))
      PersonDot(person("Jonas Dubois", PersonRole.VOLUNTEER, isStale = true))
      PersonDot(person("Alice", PersonRole.VOLUNTEER))
      PersonDot(person(null, PersonRole.VOLUNTEER))
    }
  }
}
