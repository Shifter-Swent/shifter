// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.mission

/**
 * The missions assigned to a user, as [MissionRepository.observeMissionsAssignedTo] reads them.
 *
 * @property missions the missions, earliest [Mission.startAt] first.
 * @property fromCache whether they come from the phone's cache because the backend has not
 *   answered, e.g. offline: they may be out of date until a list that is not from the cache comes.
 */
data class AssignedMissions(val missions: List<Mission>, val fromCache: Boolean = false)
