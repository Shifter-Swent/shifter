// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.mission

/**
 * Thrown when a mission would overlap [conflictingMission]:
 * - by [MissionRepository.createMission] and [MissionRepository.updateMission], when the mission
 *   [conflictsWith][Mission.conflictsWith] an existing one of its team, so the form can tell the
 *   organizer which mission is in the way;
 * - by [MissionRepository.addAssignees], when someone added already holds a mission whose slot
 *   [overlaps][Mission.overlaps] it (#784), so they are never booked twice.
 *
 * @property conflictingMission the existing mission in the way.
 * @property busyUserId the person added who already holds [conflictingMission], so the screen can
 *   name them; null when no one is added, on a creation or an update.
 */
class MissionOverlapException(val conflictingMission: Mission, val busyUserId: String? = null) :
    Exception("The mission overlaps the mission '${conflictingMission.id}'")
