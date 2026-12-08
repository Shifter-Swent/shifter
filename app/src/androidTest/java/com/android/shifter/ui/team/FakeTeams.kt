// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.ui.team

import com.swent.shifter.model.Synced
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamChoice
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.toChoice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The teams of the event, in memory: the fakes of the unit tests live in `src/test` and are out of
 * reach here. Ids are assigned in creation order, and [failure] makes every call throw.
 *
 * A deletion waits for [deletionAnswer] when one is set, then throws [deletionFailure] if set.
 *
 * [observeTeamsByEvent] follows the fake's own writes and [fromCache], like a Firestore listener. A
 * creation is listed at once, then waits for [creationAnswer] when one is set before it returns, as
 * a write the backend has not confirmed yet. An update is listed at once too, then waits for
 * [beforeUpdate], and is taken back if it fails. A test editing [teams] directly calls
 * [teamsChanged] for the change to reach the followers.
 */
internal class FakeTeams(initialTeams: List<Team> = emptyList()) : TeamRepository {
  val teams: MutableList<Team> = initialTeams.toMutableList()
  var failure: Exception? = null
  var beforeUpdate: suspend () -> Unit = {}

  /** The names of the updates, in the order they were asked for, before [beforeUpdate] waits. */
  val updatedNames = mutableListOf<String>()
  var deletionAnswer: CompletableDeferred<Unit>? = null
  var deletionFailure: Exception? = null
  var creationAnswer: CompletableDeferred<Unit>? = null
  private var createdCount = 0

  /** Bumped by every change of [teams], so their followers read them again. */
  private val version = MutableStateFlow(0)

  private val cacheOnly = MutableStateFlow(false)

  /** Whether the teams followed come from the cache, as offline. */
  var fromCache: Boolean
    get() = cacheOnly.value
    set(value) {
      cacheOnly.value = value
    }

  /** Tells the followers of the teams that [teams] was edited directly. */
  fun teamsChanged() {
    version.value++
  }

  override suspend fun createTeam(team: Team): Team {
    failure?.let { throw it }
    val created = team.copy(id = "team-${++createdCount}")
    teams += created
    teamsChanged()
    creationAnswer?.await()
    return created
  }

  override suspend fun getTeamsByEvent(eventId: String): List<Team> {
    failure?.let { throw it }
    return teams.filter { it.eventId == eventId }
  }

  override suspend fun getTeamChoices(eventId: String): List<TeamChoice> =
      getTeamsByEvent(eventId).map(Team::toChoice)

  override fun observeTeamsByEvent(eventId: String): Flow<Synced<List<Team>>> =
      combine(version, cacheOnly) { _, cached -> Synced(getTeamsByEvent(eventId), cached) }
          .distinctUntilChanged()

  override suspend fun getTeam(eventId: String, teamId: String): Team? = null

  override suspend fun getTeamsOfMember(eventId: String, userId: String): List<Team> = emptyList()

  override suspend fun getTeamsManagedBy(eventId: String, userId: String): List<Team> = emptyList()

  override suspend fun setManager(eventId: String, teamId: String, managerId: String?) = Unit

  override suspend fun updateTeam(
      eventId: String,
      teamId: String,
      name: String,
      description: String,
      icon: String,
  ) {
    updatedNames += name
    val index = teams.indexOfFirst { it.id == teamId }
    val before = teams[index]
    // Listed at once, as a write Firestore holds locally, then taken back if refused.
    teams[index] = before.copy(name = name, description = description, icon = icon)
    teamsChanged()
    try {
      beforeUpdate()
      failure?.let { throw it }
    } catch (e: Exception) {
      teams[teams.indexOfFirst { it.id == teamId }] = before
      teamsChanged()
      throw e
    }
  }

  override suspend fun addMember(eventId: String, teamId: String, userId: String) = Unit

  override suspend fun removeMember(eventId: String, teamId: String, userId: String) = Unit

  override suspend fun deleteTeam(eventId: String, teamId: String) {
    deletionAnswer?.await()
    deletionFailure?.let { throw it }
    teams.removeAll { it.eventId == eventId && it.id == teamId }
    teamsChanged()
  }

  /** The fake holds no cards: Team setup asks for them, and nothing reads them. */
  override suspend fun ensurePublicCards(eventId: String) = Unit
}
