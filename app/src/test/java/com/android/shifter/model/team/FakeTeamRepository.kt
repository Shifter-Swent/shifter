// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.team

import com.swent.shifter.model.Saved
import com.swent.shifter.model.Synced
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * In-memory [TeamRepository] for unit tests.
 *
 * A team without an id gets one assigned in creation order, so a test can assert on it. Setting
 * [failure] makes every call throw it, to exercise error handling, and [offline] makes the writes
 * kept on the phone, as pending.
 *
 * [observeTeamsByEvent] follows the fake's own writes, and [failure] or [fromCache] set while it is
 * collected, like a Firestore listener. A test editing [teams] directly calls [teamsChanged] for
 * the change to reach it.
 *
 * It deliberately does not repeat the argument checks of [FirestoreTeamRepository], which the
 * emulator tests already cover: this fake answers what a ViewModel asks of a backend, it is not a
 * second implementation of the contract.
 *
 * @param initialTeams the teams the fake starts with, for a test that reads rather than creates.
 */
class FakeTeamRepository(initialTeams: List<Team> = emptyList()) : TeamRepository {

  /** Every team the fake holds: the ones it was seeded with, then those created, in order. */
  val teams: MutableList<Team> = initialTeams.toMutableList()

  /** A flow, so that a failure set while the teams are followed ends the flow, like a listener. */
  private val failures = MutableStateFlow<Exception?>(null)

  var failure: Exception?
    get() = failures.value
    set(value) {
      failures.value = value
    }

  /** Whether the teams followed come from the cache, as offline. */
  private val cacheOnly = MutableStateFlow(false)

  var fromCache: Boolean
    get() = cacheOnly.value
    set(value) {
      cacheOnly.value = value
    }

  /** Bumped by every change of [teams], so their followers read them again. */
  private val version = MutableStateFlow(0)

  /** Tells the followers of the teams that [teams] was edited directly. */
  fun teamsChanged() {
    version.value++
  }

  /** Counts creations only, so a seeded team can never take the id of a created one. */
  private var createdCount = 0

  /**
   * Whether [createTeam] and [updateTeam] answer their write as kept on the phone, unconfirmed by
   * the backend, and store the team [Team.pending], so its followers see it waiting to be synced.
   * Nothing confirms it later: a team written offline stays pending, even once this is set back.
   */
  var offline: Boolean = false

  /**
   * Like the real repository, a team is created under its own id when it has one, which a second
   * creation overwrites in place, or else under an id assigned in creation order.
   */
  override suspend fun createTeam(team: Team): Saved<Team> {
    failure?.let { throw it }
    val persisted = team.copy(id = team.id.ifBlank { "team-${++createdCount}" }, pending = false)
    val stored = persisted.copy(pending = offline)
    val index = teams.indexOfFirst { it.eventId == team.eventId && it.id == persisted.id }
    if (index < 0) teams += stored else teams[index] = stored
    teamsChanged()
    return Saved(persisted, pending = offline)
  }

  override suspend fun getTeam(eventId: String, teamId: String): Team? {
    failure?.let { throw it }
    return teams.firstOrNull { it.eventId == eventId && it.id == teamId }
  }

  override suspend fun getTeamsByEvent(eventId: String): List<Team> {
    failure?.let { throw it }
    return teams.filter { it.eventId == eventId }
  }

  /** The teams of the event, as their cards show them: every team has one, as in the backend. */
  override suspend fun getTeamChoices(eventId: String): List<TeamChoice> =
      getTeamsByEvent(eventId).map(Team::toChoice)

  override fun observeTeamsByEvent(eventId: String): Flow<Synced<List<Team>>> =
      combine(version, failures, cacheOnly) { _, failure, cached ->
            failure?.let { throw it }
            Synced(teams.filter { it.eventId == eventId }, cached)
          }
          // A change to another event's teams leaves them as they are: not emitted, like a
          // Firestore listener that only sees its own query.
          .distinctUntilChanged()

  override suspend fun getTeamsOfMember(eventId: String, userId: String): List<Team> {
    failure?.let { throw it }
    return teams.filter { it.eventId == eventId && userId in it.memberIds }
  }

  override suspend fun getTeamsManagedBy(eventId: String, userId: String): List<Team> {
    failure?.let { throw it }
    return teams.filter { it.eventId == eventId && it.managerId == userId }
  }

  /**
   * Like the backend, the member appointed leaves the members and the previous manager goes back to
   * them, in the same write.
   */
  override suspend fun setManager(eventId: String, teamId: String, managerId: String?) {
    update(eventId, teamId) {
      it.copy(managerId = managerId, memberIds = it.membersAfterAppointing(managerId))
    }
  }

  /** Adding a member twice has no effect, as `arrayUnion` guarantees on the backend. */
  override suspend fun addMember(eventId: String, teamId: String, userId: String) {
    update(eventId, teamId) {
      if (userId in it.memberIds) it else it.copy(memberIds = it.memberIds + userId)
    }
  }

  /** The fields each [updateTeam] was given, in order, null for one left as it is. */
  val updates = mutableListOf<TeamFieldsUpdate>()

  /** The team each written [updateTeam] call gave for its public card in full, null for none. */
  val cardsWritten = mutableListOf<Team?>()

  /** Writes nothing when no field is given, like the real repository. */
  override suspend fun updateTeam(
      eventId: String,
      teamId: String,
      name: String?,
      description: String?,
      icon: String?,
      updated: Team?,
  ): Saved<Unit> {
    failure?.let { throw it }
    // Nothing to write is no write, as in the real repository.
    if (name == null && description == null && icon == null) return Saved(Unit)
    updates += TeamFieldsUpdate(teamId, name, description, icon)
    cardsWritten += updated
    update(eventId, teamId) {
      it.copy(
          name = name ?: it.name,
          description = description ?: it.description,
          icon = icon ?: it.icon,
          pending = it.pending || offline,
      )
    }
    return Saved(Unit, pending = offline)
  }

  override suspend fun removeMember(eventId: String, teamId: String, userId: String) {
    update(eventId, teamId) { it.copy(memberIds = it.memberIds - userId) }
  }

  /**
   * Only the team goes: the fake holds no missions, messages, positions or applications, so it
   * keeps none. Deleting a missing team has no effect, like on the backend.
   */
  override suspend fun deleteTeam(eventId: String, teamId: String): Int {
    failure?.let { throw it }
    teams.removeAll { it.eventId == eventId && it.id == teamId }
    teamsChanged()
    return 0
  }

  /** The events whose public cards were asked for, in order. */
  val publicCardsEnsured = mutableListOf<String>()

  /**
   * Thrown by [ensurePublicCards] alone, unlike [failure], so that writing the cards can fail while
   * the teams are still read.
   */
  var publicCardsFailure: Exception? = null

  /** The fake holds no cards: it records the call, or throws [publicCardsFailure]. */
  override suspend fun ensurePublicCards(eventId: String) {
    publicCardsEnsured += eventId
    publicCardsFailure?.let { throw it }
  }

  /**
   * Replaces the team in place, so the order teams were created in is preserved.
   *
   * Throws [TeamRepositoryException.NotFound] when the team does not exist, like the backend: a
   * silent no-op would let a test pass where production throws.
   */
  private fun update(eventId: String, teamId: String, change: (Team) -> Team) {
    failure?.let { throw it }
    val index = teams.indexOfFirst { it.eventId == eventId && it.id == teamId }
    if (index < 0) throw TeamRepositoryException.NotFound()
    teams[index] = change(teams[index])
    teamsChanged()
  }
}

/** The fields an [FakeTeamRepository.updateTeam] call was given, null for one left as it is. */
data class TeamFieldsUpdate(
    val teamId: String,
    val name: String?,
    val description: String?,
    val icon: String?,
)
