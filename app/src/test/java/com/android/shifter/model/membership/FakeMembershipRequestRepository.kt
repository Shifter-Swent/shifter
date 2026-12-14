// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.membership

import com.swent.shifter.model.Synced
import com.swent.shifter.model.team.TeamRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * In-memory [MembershipRequestRepository] for unit tests.
 *
 * It does not record the shifts a request names in their `volunteerIds`, as that link is the
 * backend's (#594): a test that needs a chosen shift seeds it in a `FakeShiftRepository`.
 *
 * Its `observe` methods emit the requests again after each change.
 *
 * @property failure when set, every call throws it, to simulate a backend error.
 * @param teams when set, decisions and withdrawals keep the requested team's members in step, like
 *   the backend does. Left null, tests that do not look at teams need not create them.
 */
class FakeMembershipRequestRepository(
    var failure: Exception? = null,
    private val teams: TeamRepository? = null,
) : MembershipRequestRepository {

  /** Requests keyed by event id, then by the volunteer's user id. */
  private val requests = mutableMapOf<String, MutableMap<String, MembershipRequest>>()

  /** What [observeMembershipRequestsByUId] says of its requests, as a listener offline would. */
  var requestsFromCache = false

  /** Bumped by every change of the requests, so their followers read them again. */
  private val version = MutableStateFlow(0)

  /** Accepted volunteers of each event, kept in step with the requests like the backend does. */
  val participants = mutableMapOf<String, MutableSet<String>>()

  /** Stores [request] for [eventId] as is, to set up a test. */
  fun add(eventId: String, request: MembershipRequest) {
    requests.getOrPut(eventId) { mutableMapOf() }[request.userId] =
        request.copy(id = request.userId)
    changed()
  }

  override suspend fun apply(eventId: String, request: MembershipRequest): MembershipRequest {
    failure?.let { throw it }
    val byUser = requests.getOrPut(eventId) { mutableMapOf() }
    return byUser
        .getOrPut(request.userId) {
          request.copy(id = request.userId, status = MembershipRequestStatus.PENDING)
        }
        .also { changed() }
  }

  override suspend fun accept(eventId: String, userId: String) {
    refuseWithoutTeam(eventId, userId)
    val request = decide(eventId, userId, MembershipRequestStatus.ACCEPTED)
    participants.getOrPut(eventId) { mutableSetOf() } += userId
    teams?.addMember(eventId, checkNotNull(request.teamId), userId)
  }

  override suspend fun reject(eventId: String, userId: String) {
    refuseWithoutTeam(eventId, userId)
    val request = decide(eventId, userId, MembershipRequestStatus.REJECTED)
    participants.getOrPut(eventId) { mutableSetOf() } -= userId
    leaveTeam(eventId, request.teamId, userId)
  }

  override suspend fun undoRejection(eventId: String, userId: String) {
    decide(
        eventId,
        userId,
        MembershipRequestStatus.PENDING,
        expected = MembershipRequestStatus.REJECTED,
    )
  }

  override suspend fun withdraw(eventId: String, userId: String, notifyManager: Boolean) {
    failure?.let { throw it }
    val request = requests[eventId]?.remove(userId)
    changed()
    participants[eventId]?.remove(userId)
    if (request?.status == MembershipRequestStatus.ACCEPTED) {
      leaveTeam(eventId, request.teamId, userId)
    }
  }

  /**
   * Deletes the requests of [userId] whatever their status, for an account deletion, and notifies
   * nobody. [alsoLeaving] is accepted and ignored: the fakes model neither the participants nor the
   * teams, so an event reached only through a mission has nothing here to take.
   */
  override suspend fun leaveEveryEvent(userId: String, alsoLeaving: Set<String>) {
    failure?.let { throw it }
    requests.values.forEach { byUser -> byUser.remove(userId) }
    changed()
  }

  /**
   * Like the backend, the volunteer leaves their team, when it still exists, for [teamId], and
   * their request follows; already in [teamId], they are only put back among its members if they
   * are missing from them. Given teams, a manager or a missing [teamId] is refused with
   * [MembershipRequestRepositoryException.Unknown].
   */
  override suspend fun moveToTeam(eventId: String, userId: String, teamId: String) {
    failure?.let { throw it }
    val request = requests[eventId]?.get(userId)
    if (request?.status != MembershipRequestStatus.ACCEPTED) {
      throw MembershipRequestRepositoryException.Unknown()
    }
    val teams = teams
    if (teams == null) {
      requests.getValue(eventId)[userId] = request.copy(teamId = teamId)
      changed()
      return
    }
    val target =
        teams.getTeam(eventId, teamId) ?: throw MembershipRequestRepositoryException.Unknown()
    if (request.teamId == teamId) {
      // Back among the members of the team their request names, if they went missing from it.
      if (userId !in target.memberIds && target.managerId != userId) {
        teams.addMember(eventId, teamId, userId)
      }
      return
    }
    val previous = request.teamId?.let { teams.getTeam(eventId, it) }
    if (previous?.managerId == userId) throw MembershipRequestRepositoryException.Unknown()
    if (previous != null) teams.removeMember(eventId, previous.id, userId)
    teams.addMember(eventId, teamId, userId)
    requests.getValue(eventId)[userId] = request.copy(teamId = teamId)
    changed()
  }

  /** Like the backend, only a pending request can change its shifts. */
  override suspend fun updateShifts(
      eventId: String,
      userId: String,
      shiftIds: List<String>,
      availability: List<AvailabilitySlot>,
  ) {
    failure?.let { throw it }
    val request = requests[eventId]?.get(userId)
    if (request?.status != MembershipRequestStatus.PENDING) {
      throw MembershipRequestRepositoryException.Unknown()
    }
    requests.getValue(eventId)[userId] =
        request.copy(shiftIds = shiftIds, availability = availability)
    changed()
  }

  /**
   * Like the backend, a request that names no team (#1083) cannot be decided yet. The injected
   * [failure] comes first, as the backend's connection would fail before it reads the request.
   */
  private fun refuseWithoutTeam(eventId: String, userId: String) {
    failure?.let { throw it }
    val request = requests[eventId]?.get(userId) ?: return
    if (request.teamId == null) throw MembershipRequestRepositoryException.Unknown()
  }

  /**
   * Takes [userId] out of the team [teamId], and out of its management when they lead it; nothing
   * when [teamId] is null, a request of no team (#1083).
   */
  private suspend fun leaveTeam(eventId: String, teamId: String?, userId: String) {
    if (teamId == null) return
    val teams = teams ?: return
    // The interface only demotes a manager back into the members, whom they then leave as well.
    if (teams.getTeam(eventId, teamId)?.managerId == userId) {
      teams.setManager(eventId, teamId, null)
    }
    teams.removeMember(eventId, teamId, userId)
  }

  override suspend fun getMembershipRequest(eventId: String, userId: String): MembershipRequest? {
    failure?.let { throw it }
    return requests[eventId]?.get(userId)
  }

  override suspend fun getMembershipRequestsByEId(eventId: String): List<MembershipRequest> {
    failure?.let { throw it }
    return requests[eventId]?.values?.toList().orEmpty()
  }

  override fun observeMembershipRequestsByEId(eventId: String): Flow<List<MembershipRequest>> =
      version.map {
        getMembershipRequestsByEId(eventId)
      }

  override suspend fun getMembershipRequestsByUId(userId: String): Map<String, MembershipRequest> {
    failure?.let { throw it }
    return requests
        .mapNotNull { (eventId, byUser) -> byUser[userId]?.let { eventId to it } }
        .toMap()
  }

  override fun observeMembershipRequestsByUId(
      userId: String
  ): Flow<Synced<Map<String, MembershipRequest>>> = version.map {
    Synced(getMembershipRequestsByUId(userId), requestsFromCache)
  }

  private fun changed() = version.update { it + 1 }

  /**
   * Sets the status of an existing request and returns it, failing like the backend when there is
   * none, or when it is not [expected], if given.
   */
  private fun decide(
      eventId: String,
      userId: String,
      status: MembershipRequestStatus,
      expected: MembershipRequestStatus? = null,
  ): MembershipRequest {
    failure?.let { throw it }
    val byUser = requests[eventId]
    val request =
        byUser?.get(userId)
            ?: throw MembershipRequestRepositoryException.Unknown(
                IllegalStateException("No request from '$userId' for event '$eventId'")
            )
    if (expected != null && request.status != expected) {
      throw MembershipRequestRepositoryException.Conflict(request.status)
    }
    return request.copy(status = status).also {
      byUser[userId] = it
      changed()
    }
  }
}
