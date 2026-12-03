// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import com.swent.shifter.model.team.TeamRepository

/** The role a person has on the map, which tells the signed-in user who they are. */
enum class PersonRole {
  VOLUNTEER,
  MANAGER,
  ORGANIZER,
}

/**
 * Who the map shows to the signed-in user, and where their positions are read.
 *
 * @property people the ids of the people followed, each with their role.
 * @property channels the ids of the teams whose shared positions are read, each with the people of
 *   [people] whose position is taken there. A channel may still hold the position of someone else,
 *   such as a volunteer who left its team, which is never shown.
 */
data class MapAudience(
    val people: Map<String, PersonRole> = emptyMap(),
    val channels: Map<String, Set<String>> = emptyMap(),
)

/** Gives the map's [MapAudience] of the user [userId] in the event [eventId]. */
fun interface MapAudienceSource {
  suspend fun of(eventId: String, userId: String): MapAudience
}

/** The [MapAudienceSource] of each role. */
object MapAudiences {

  /**
   * A manager's: the volunteers of the teams they manage, read in those teams' channels. Nobody
   * else is shown, so a user who manages no team follows nobody.
   */
  fun manager(teamRepository: TeamRepository): MapAudienceSource =
      MapAudienceSource { eventId, userId ->
        val teams = teamRepository.getTeamsManagedBy(eventId, userId)
        MapAudience(
            people = teams.flatMap { it.memberIds }.associateWith { PersonRole.VOLUNTEER },
            channels = teams.associate { it.id to it.memberIds.toSet() },
        )
      }
}
