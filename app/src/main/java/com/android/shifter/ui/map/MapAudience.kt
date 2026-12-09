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
 * @property missionTeamIds the ids of the teams whose missions the map shows, or null to show every
 *   mission of the event. Whatever the teams, the map also shows the General missions, which belong
 *   to no team, and the missions the user is assigned to.
 * @property readOneByOne whether each person is read on their own, as the rules give a team's
 *   members, instead of the whole channel at once, which only a team's manager may read.
 */
data class MapAudience(
    val people: Map<String, PersonRole> = emptyMap(),
    val channels: Map<String, Set<String>> = emptyMap(),
    val missionTeamIds: Set<String>? = null,
    val readOneByOne: Boolean = false,
)

/** Gives the map's [MapAudience] of the user [userId] in the event [eventId]. */
fun interface MapAudienceSource {
  suspend fun of(eventId: String, userId: String): MapAudience
}

/** The [MapAudienceSource] of each role. */
object MapAudiences {

  /**
   * A volunteer's or a manager's, on the event's staff: the missions of the teams they belong to or
   * manage, and the volunteers of the teams they manage, read in those teams' channels. Nobody else
   * is followed, so a user who manages no team follows nobody, and a user in no team sees only the
   * General missions and their own.
   */
  fun staff(teamRepository: TeamRepository): MapAudienceSource =
      MapAudienceSource { eventId, userId ->
        val managed = teamRepository.getTeamsManagedBy(eventId, userId)
        val joined = teamRepository.getTeamsOfMember(eventId, userId)
        MapAudience(
            people = managed.flatMap { it.memberIds }.associateWith { PersonRole.VOLUNTEER },
            channels = managed.associate { it.id to it.memberIds.toSet() },
            missionTeamIds = (managed + joined).map { it.id }.toSet(),
        )
      }

  /**
   * A volunteer's: the missions of the teams they are in, and the teammates and the manager of each
   * of those teams, each read on their own in their team's channel, since the rules let a member
   * read one position at a time. Nobody else is shown, so nobody of another team, and never the
   * user themself.
   */
  fun volunteer(teamRepository: TeamRepository): MapAudienceSource =
      MapAudienceSource { eventId, userId ->
        val teams = teamRepository.getTeamsOfMember(eventId, userId)
        val people = mutableMapOf<String, PersonRole>()
        val channels = mutableMapOf<String, Set<String>>()
        for (team in teams) {
          val manager = team.managerId?.takeIf { it != userId }
          val teammates = team.memberIds.filter { it != userId && it != manager }
          // A person who is a manager in one team and a volunteer in another keeps the role of
          // the manager.
          teammates.forEach { people.putIfAbsent(it, PersonRole.VOLUNTEER) }
          manager?.let { people[it] = PersonRole.MANAGER }
          channels[team.id] = teammates.toSet() + listOfNotNull(manager)
        }
        MapAudience(
            people,
            channels,
            missionTeamIds = teams.map { it.id }.toSet(),
            readOneByOne = true,
        )
      }

  /**
   * The audience of the volunteers' app: a user who manages a team gets the [staff]'s, so they
   * follow their volunteers, and anyone else the [volunteer]'s.
   */
  fun volunteerApp(teamRepository: TeamRepository): MapAudienceSource {
    val ofManager = staff(teamRepository)
    val ofVolunteer = volunteer(teamRepository)
    return MapAudienceSource { eventId, userId ->
      val managed = teamRepository.getTeamsManagedBy(eventId, userId).isNotEmpty()
      (if (managed) ofManager else ofVolunteer).of(eventId, userId)
    }
  }
}
