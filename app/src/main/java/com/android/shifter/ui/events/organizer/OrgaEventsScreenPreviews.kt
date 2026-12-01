// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events.organizer

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.swent.shifter.ui.events.EventBadge
import com.swent.shifter.ui.events.MyEventsUiState
import com.swent.shifter.ui.events.SampleMyEvents
import com.swent.shifter.ui.theme.ShifterTheme

// Previews of OrgaEventsContent, kept apart from the screen itself: they are tooling the IDE
// renders and no test ever runs, so coverage is told to leave this file alone.

@Preview
@Composable
private fun OrgaEventsContentPreview() {
  ShifterTheme {
    OrgaEventsContent(
        state =
            MyEventsUiState(
                upcoming = SampleMyEvents.organizer.filter { it.badge != EventBadge.ENDED }
            ),
        avatarInitial = "J",
        onTabSelected = {},
        onOpenEvent = {},
        onCreateEventClick = {},
        onAvatarClick = {},
    )
  }
}
