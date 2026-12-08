// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.team

import com.swent.shifter.model.Synced
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * In-memory [TeamRepository] for unit tests.
 *
 * Ids are assigned in creation order, so a test can assert on them. Setting [failure] makes every
 * call throw it, to exercise error handling.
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

  override suspend fun createTeam(team: Team): Team {
    failure?.let { throw it }
    val persisted = team.copy(id = "team-${++createdCount}")
    teams += persisted
    teamsChanged()
    return persisted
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

  override suspend fun updateTeam(
      eventId: String,
      teamId: String,
      name: String,
      description: String,
      icon: String,
  ) {
    update(eventId, teamId) { it.copy(name = name, description = description, icon = icon) }
  }

  override suspend fun removeMember(eventId: String, teamId: String, userId: String) {
    update(eventId, teamId) { it.copy(memberIds = it.memberIds - userId) }
  }

  /**
   * Only the team goes: the fake holds no missions, messages, positions or applications. Deleting a
   * missing team has no effect, like on the backend.
   */
  override suspend fun deleteTeam(eventId: String, teamId: String) {
    failure?.let { throw it }
    teams.removeAll { it.eventId == eventId && it.id == teamId }
    teamsChanged()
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
