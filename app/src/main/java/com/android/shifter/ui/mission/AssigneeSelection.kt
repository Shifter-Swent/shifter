// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.mission

import com.swent.shifter.model.mission.AssigneeOption
import com.swent.shifter.model.schedule.TimeSlot
import com.swent.shifter.model.shift.ShiftRepositoryException

/**
 * The people who may be assigned to a mission, and who is picked among them.
 *
 * @property slot when the mission takes place, which the shifts of whoever is picked must cover, or
 *   null while it is unknown: anyone can then be picked.
 * @property candidates who may be assigned, empty while they load.
 * @property selectedIds the ids of the candidates picked, in the order they were picked.
 * @property isLoading whether [candidates] are being loaded.
 * @property loadFailed whether loading [candidates] failed.
 * @property needsConnection whether that load failed as the shifts cannot be read offline: who is
 *   free for the mission cannot be told without the backend.
 * @property lockedIds the people picked who cannot be unpicked, always also in [selectedIds]: those
 *   already on a mission the proposed schedule only adds to, which never removes anyone. Each one
 *   counts in "Assigned: n/m" even without a row, so whoever builds the selection lists them in
 *   [candidates] too, former members included, as the Overview does for the people it assigns.
 * @throws IllegalArgumentException if someone in [lockedIds] is not in [selectedIds]: they could
 *   then never be picked, and a save of [selectedIds] would unassign them.
 */
data class AssigneeSelection(
    val slot: TimeSlot?,
    val candidates: List<AssigneeOption> = emptyList(),
    val selectedIds: List<String> = emptyList(),
    val isLoading: Boolean = false,
    val loadFailed: Boolean = false,
    val needsConnection: Boolean = false,
    val lockedIds: Set<String> = emptySet(),
) {

  init {
    require(selectedIds.containsAll(lockedIds)) { "Every locked person must be picked" }
  }

  /** This selection once loading its candidates failed with [cause]. */
  fun failedToLoad(cause: Exception): AssigneeSelection =
      copy(
          isLoading = false,
          loadFailed = true,
          needsConnection = cause is ShiftRepositoryException.Unavailable,
      )

  /** Whether [candidate] cannot work the mission, as the shifts they chose do not cover it. */
  fun isOutsideShifts(candidate: AssigneeOption): Boolean =
      slot != null && candidate.isOutsideShifts(slot)

  /**
   * Whether someone picked, other than those in [kept], cannot work the mission, e.g. since its
   * time changed. [kept] holds who is already assigned, who stays whatever their shifts.
   */
  fun picksOutsideShifts(kept: Collection<String>): Boolean = candidates.any {
    it.id in selectedIds && it.id !in kept && isOutsideShifts(it)
  }

  /**
   * Unpicks the candidate [id] if picked, and picks them otherwise, unless [limit] people are
   * already picked or the mission is outside their shifts. An id that is not a candidate, or is
   * locked, is ignored.
   */
  fun toggle(id: String, limit: Int): AssigneeSelection =
      when {
        id in lockedIds -> this
        id in selectedIds -> copy(selectedIds = selectedIds - id)
        selectedIds.size >= limit -> this
        candidates.none { it.id == id && !isOutsideShifts(it) } -> this
        else -> copy(selectedIds = selectedIds + id)
      }
}
