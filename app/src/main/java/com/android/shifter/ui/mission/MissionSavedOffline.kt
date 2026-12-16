// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.mission

import androidx.lifecycle.SavedStateHandle
import com.swent.shifter.R
import com.swent.shifter.model.Saved
import com.swent.shifter.ui.components.BackStackMessage
import com.swent.shifter.ui.components.putMessage

/**
 * How the mission form tells the Overview, under it, that the mission it added is kept on this
 * phone until the connection is back: the form is left at once, so the Overview says it (see
 * [BackStackMessage]). Its value is always true.
 */
val MissionSavedOffline =
    BackStackMessage<Boolean>("missionSavedOffline") { resources, _ ->
      resources.getString(R.string.add_mission_saved_offline)
    }

/**
 * Leaves [MissionSavedOffline] in [handle], the saved state of the screen under the form, when
 * [saved] still waits to be sent, so that screen says it once back. Nothing otherwise, nor without
 * a screen under the form.
 */
fun leaveMissionSavedOffline(handle: SavedStateHandle?, saved: Saved<*>) {
  if (saved.pending) handle?.putMessage(MissionSavedOffline, true)
}
