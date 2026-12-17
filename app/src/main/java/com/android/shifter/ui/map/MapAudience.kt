// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.map

import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.location.LiveLocationTarget
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import java.util.concurrent.ConcurrentHashMap

/**
 * The role a person has on the map, which tells the signed-in user who they are. The roles go from
 * the lowest to the highest, so a person seen with several of them keeps the highest.
 */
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
 * @property readOneByOne the ids of the channels where each person is read on their own, as the
 *   rules give a team's members, instead of the whole channel at once, which only a team's manager
 *   may read.
 * @property teamNames the name of each team read for this audience, by id, so it costs no read of
 *   its own: the expanded card of a mission names its team with it (#880), and a person's card the
 *   teams their position is read in (#886). A team the user is not part of is not read, so the
 *   cards of its missions leave the team out. The [LiveLocationTarget.STAFF_CHANNEL] is no team, so
 *   it has no name and the organizer's card has no team.
 * @property chatTeamIds the ids of the teams whose chat channel the user may open, as the rules
 *   give it to a team's members, its manager and the event's organizer: the teams they are in or
 *   manage, every team for the organizer. A person's card reaches them in the channel of a team of
 *   theirs among these (#887). A person read in another channel, another team's manager or the
 *   organizer in the [LiveLocationTarget.STAFF_CHANNEL], is followed by a manager alone, and is
 *   reached in the event's admin channel, which the rules open to every team's manager.
 */
data class MapAudience(
    val people: Map<String, PersonRole> = emptyMap(),
    val channels: Map<String, Set<String>> = emptyMap(),
    val missionTeamIds: Set<String>? = null,
    val readOneByOne: Set<String> = emptySet(),
    val teamNames: Map<String, String> = emptyMap(),
    val chatTeamIds: Set<String> = emptySet(),
)

/**
 * Gives the map's [MapAudience] of the user [userId] in the event [eventId].
 *
 * Only Kotlin code implements it, so its default method needs no `DefaultImpls` class for Java
 * callers: that class would never run.
 */
@JvmDefaultWithoutCompatibility
fun interface MapAudienceSource {
  suspend fun of(eventId: String, userId: String): MapAudience

  /**
   * The audience the missions of [userId] in [eventId] are loaded with, for its
   * [MapAudience.missionTeamIds] and [MapAudience.teamNames]: [of] by default. A source that shows
   * every mission whatever the audience returns an empty one without reading it, so the missions
   * never wait for, nor fail with, the read of the people.
   */
  suspend fun missionAudience(eventId: String, userId: String): MapAudience = of(eventId, userId)
}

/** The [MapAudienceSource] of each role. */
object MapAudiences {

  /**
   * A volunteer's or a manager's, on the event's staff: the missions of the teams they belong to or
   * manage, the volunteers of the teams they manage, read in those teams' channels, and the
   * managers of the event's other teams. A user who manages a team also follows the event's
   * organizer, read in the event's [LiveLocationTarget.STAFF_CHANNEL], which the rules give its
   * managers alone. Nobody else is followed, so a user who manages no team follows nobody, and a
   * user in no team sees only the General missions and their own.
   */
  fun staff(teamRepository: TeamRepository, eventRepository: EventRepository): MapAudienceSource {
    val organizers = Organizers(eventRepository)
    return MapAudienceSource { eventId, userId ->
      val managed = teamRepository.getTeamsManagedBy(eventId, userId)
      val joined = teamRepository.getTeamsOfMember(eventId, userId)
      ofManager(managed, joined) +
          organizers.audienceOf(eventId, userId, managed) +
          teamRepository.otherManagers(eventId, managed)
    }
  }

  /**
   * A volunteer's: the missions of the teams they are in, and the teammates and the manager of each
   * of those teams, each read on their own in their team's channel, since the rules let a member
   * read one position at a time. Nobody else is shown, so nobody of another team, and never the
   * user themself.
   */
  fun volunteer(teamRepository: TeamRepository): MapAudienceSource =
      MapAudienceSource { eventId, userId ->
        ofMember(teamRepository.getTeamsOfMember(eventId, userId), userId)
      }

  /**
   * The audience of the volunteers' app: the [staff]'s for the teams the user manages, so they
   * follow their volunteers, the other teams' managers and the event's organizer, and the
   * [volunteer]'s for the other teams they are in, so a manager who also volunteers in another team
   * still sees their teammates and their manager there. The teams are read once for both.
   */
  fun volunteerApp(
      teamRepository: TeamRepository,
      eventRepository: EventRepository,
  ): MapAudienceSource {
    val organizers = Organizers(eventRepository)
    return MapAudienceSource { eventId, userId ->
      val managed = teamRepository.getTeamsManagedBy(eventId, userId)
      val joined = teamRepository.getTeamsOfMember(eventId, userId)
      val managedIds = managed.map { it.id }.toSet()
      // On a channel in both, `+` keeps the left one: a team the user is in keeps the channel of
      // [ofMember], which already holds its manager.
      ofManager(managed, joined) +
          ofMember(joined.filter { it.id !in managedIds }, userId) +
          organizers.audienceOf(eventId, userId, managed) +
          teamRepository.otherManagers(eventId, managed)
    }
  }

  /**
   * The organizer's: every mission of the event, and the staff of every team of the event, its
   * volunteers and its manager, read in that team's channel, which the rules let the organizer read
   * whole. A person who manages one team and is a volunteer in another keeps the role of a manager,
   * and the organizer never follows themself. The missions are shown without reading the teams, so
   * without their names.
   */
  fun organizer(teamRepository: TeamRepository): MapAudienceSource =
      object : MapAudienceSource {
        override suspend fun of(eventId: String, userId: String): MapAudience {
          val teams = teamRepository.getTeamsByEvent(eventId)
          return staffOf(teams, userId).copy(chatTeamIds = teams.map { it.id }.toSet())
        }

        override suspend fun missionAudience(eventId: String, userId: String) = MapAudience()
      }

  /**
   * The managers of the teams of the event other than [managed], for a user who manages them: each
   * read on their own in their team's channel, since the rules let a manager get another team's
   * manager's position, never list that team's channel. A user who manages no team gets nobody, and
   * the teams are then not read, as the rules would refuse each of those positions.
   */
  private suspend fun TeamRepository.otherManagers(
      eventId: String,
      managed: List<Team>,
  ): MapAudience {
    if (managed.isEmpty()) return MapAudience()
    val managedIds = managed.map { it.id }.toSet()
    // The other teams managed by someone else, not those managed by nobody yet.
    val others = getTeamsByEvent(eventId).filter { it.id !in managedIds && it.managerId != null }
    val channels = others.associate { team -> team.id to setOfNotNull(team.managerId) }
    return MapAudience(
        people = channels.values.flatten().associateWith { PersonRole.MANAGER },
        channels = channels,
        missionTeamIds = emptySet(),
        readOneByOne = channels.keys,
        // Already read, so the card of each of these managers names their team.
        teamNames = others.namesById(),
    )
  }

  /** The audience of a manager of [managed] who is also in [joined]. */
  private fun ofManager(managed: List<Team>, joined: List<Team>) =
      MapAudience(
          people = managed.flatMap { it.memberIds }.associateWith { PersonRole.VOLUNTEER },
          channels = managed.associate { it.id to it.memberIds.toSet() },
          missionTeamIds = (managed + joined).map { it.id }.toSet(),
          teamNames = (managed + joined).namesById(),
          chatTeamIds = (managed + joined).map { it.id }.toSet(),
      )

  /**
   * The organizer of each event, read in its [LiveLocationTarget.STAFF_CHANNEL]. An event's
   * organizer never changes, so it is read from [eventRepository] once per event, rather than each
   * minute with the teams; an event not found is read again the next time.
   */
  private class Organizers(private val eventRepository: EventRepository) {
    private val known = ConcurrentHashMap<String, String>()

    /**
     * The organizer of [eventId] for [userId] who manages [managed]: nobody when they manage no
     * team, since the rules would refuse them that channel every minute, nor when they are the
     * organizer or the event is unknown.
     */
    suspend fun audienceOf(eventId: String, userId: String, managed: List<Team>): MapAudience {
      if (managed.isEmpty()) return MapAudience()
      val organizerId = organizerOf(eventId)?.takeIf { it != userId } ?: return MapAudience()
      return MapAudience(
          people = mapOf(organizerId to PersonRole.ORGANIZER),
          channels = mapOf(LiveLocationTarget.STAFF_CHANNEL to setOf(organizerId)),
      )
    }

    private suspend fun organizerOf(eventId: String): String? =
        known[eventId]
            ?: eventRepository.getEvent(eventId)?.organizerId?.also { known[eventId] = it }
  }

  /** The audience of [userId] as a member of [teams], each person read on their own. */
  private fun ofMember(teams: List<Team>, userId: String): MapAudience {
    val staff = staffOf(teams, userId)
    return staff.copy(
        missionTeamIds = teams.map { it.id }.toSet(),
        readOneByOne = staff.channels.keys.toSet(),
        teamNames = teams.namesById(),
        chatTeamIds = teams.map { it.id }.toSet(),
    )
  }

  /**
   * The people of [teams] but [userId], each team's members as volunteers and its manager as a
   * manager, read in that team's channel; the missions are left to the caller. A person who is a
   * manager in one team and a volunteer in another keeps the role of the manager.
   */
  private fun staffOf(teams: List<Team>, userId: String): MapAudience {
    val people = mutableMapOf<String, PersonRole>()
    val channels = mutableMapOf<String, Set<String>>()
    for (team in teams) {
      val manager = team.managerId?.takeIf { it != userId }
      val teammates = team.memberIds.filter { it != userId && it != manager }
      teammates.forEach { people.putIfAbsent(it, PersonRole.VOLUNTEER) }
      manager?.let { people[it] = PersonRole.MANAGER }
      channels[team.id] = teammates.toSet() + listOfNotNull(manager)
    }
    return MapAudience(people, channels)
  }

  /** The name of each of these teams, by id. */
  private fun List<Team>.namesById(): Map<String, String> = associate { it.id to it.name }

  /**
   * Both audiences at once, such as the one of the teams a user manages and the one of the teams
   * they are only in. A person seen in both with two roles keeps the highest, such as a manager who
   * volunteers in another team, or the organizer who is a member of a team the user manages.
   */
  private operator fun MapAudience.plus(other: MapAudience) =
      MapAudience(
          people =
              (people.keys + other.people.keys).associateWith { id ->
                listOfNotNull(people[id], other.people[id]).max()
              },
          channels = other.channels + channels,
          missionTeamIds = missionTeamIds.orEmpty() + other.missionTeamIds.orEmpty(),
          readOneByOne = other.readOneByOne + readOneByOne,
          teamNames = teamNames + other.teamNames,
          chatTeamIds = chatTeamIds + other.chatTeamIds,
      )
}
