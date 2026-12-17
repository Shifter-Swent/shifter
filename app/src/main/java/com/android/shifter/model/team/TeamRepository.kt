// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.model.team

import com.swent.shifter.model.RefusedWrites
import com.swent.shifter.model.Saved
import com.swent.shifter.model.Synced
import kotlinx.coroutines.flow.Flow

/**
 * Read and write access to the teams of the events, independent of any backend.
 *
 * ViewModels depend on this interface and never on an implementation, so the Firestore repository
 * can be replaced by a fake in unit tests.
 *
 * The manager of a team is never one of its members: [Team.managerId] and [Team.memberIds] are
 * disjoint, so "the teams I manage" and "the teams I belong to" are two separate queries.
 *
 * Every method throws a [TeamRepositoryException] when the backend fails, and an
 * [IllegalArgumentException] for invalid input.
 */
interface TeamRepository {

  /**
   * Persists [team] under its event, with its public card, and returns it as stored: under
   * [Team.id] when it is not blank, so a retry of the same creation writes the same team again, or
   * else under an id the backend assigns. Not meant to edit a team: [updateTeam] does that.
   *
   * The wait for the backend is bounded (#181): offline, the team is kept on the phone and sent
   * once the connection is back, and the answer is [Saved.pending]. A refusal that comes after the
   * wait, e.g. on reconnect once the event has closed, takes the team out of the lists that observe
   * it, and is reported, with the team's name, to [RefusedWrites] (#1058).
   *
   * Throws [IllegalArgumentException] when the team has no event, or when its manager is also
   * listed among its members.
   */
  suspend fun createTeam(team: Team): Saved<Team>

  /**
   * Returns the team identified by [teamId] in the event [eventId], or null when that event has no
   * such team.
   */
  suspend fun getTeam(eventId: String, teamId: String): Team?

  /**
   * Returns every team of the event [eventId], or an empty list when there is none. Only the
   * event's organizer and participants may read them all; a candidate reads [getTeamChoices].
   */
  suspend fun getTeamsByEvent(eventId: String): List<Team>

  /**
   * Returns what any signed-in user may see of the teams of the event [eventId], from their public
   * cards (#474): what a candidate picks a team from, before applying. An empty list when there is
   * none.
   */
  suspend fun getTeamChoices(eventId: String): List<TeamChoice>

  /**
   * Follows the teams of the event [eventId], as [getTeamsByEvent] reads them, emitting them again
   * on every change. Offline, they come from the cache, marked [Synced.fromCache], and come again
   * once the backend confirms them, changed or not. A team written on this phone is [Team.pending]
   * until the backend confirms it, then comes again. A failure ends the flow with a
   * [TeamRepositoryException].
   */
  fun observeTeamsByEvent(eventId: String): Flow<Synced<List<Team>>>

  /** Returns the teams of the event [eventId] that [userId] belongs to as a volunteer. */
  suspend fun getTeamsOfMember(eventId: String, userId: String): List<Team>

  /** Returns the teams of the event [eventId] that [userId] manages. */
  suspend fun getTeamsManagedBy(eventId: String, userId: String): List<Team>

  /**
   * Appoints [managerId], a member of the team, as its manager, or leaves the team without one when
   * it is null. A team has at most one manager, so the previous one, if any, goes back to
   * [Team.memberIds], while the member appointed leaves them, both in the same write.
   *
   * Throws [IllegalArgumentException] when [managerId] is neither a member nor the current manager,
   * and [TeamRepositoryException.NotFound] when the team does not exist.
   *
   * Appointing someone takes them out of the members, so a Firestore-backed implementation deletes
   * the position they shared with this team in the same write (#305); leaving the team without a
   * manager deletes nothing, the previous one going back to the members. The in-memory fakes do not
   * model it.
   */
  suspend fun setManager(eventId: String, teamId: String, managerId: String?)

  /**
   * Replaces the [name], the [description] and the [icon] of the team that are not null, and only
   * them: a field left null keeps its value, even when another organizer changes it at the same
   * time, and so do its members and its manager. Its public card, which shows these three fields,
   * changes with them. With all three null, nothing is written.
   *
   * [updated] is the team as it is once these fields are written. When given, the card gets its
   * three fields in full where it may still be missing, e.g. before [ensurePublicCards] could run
   * offline, so a team created before the cards gets a complete one; the team itself only ever gets
   * the fields changed.
   *
   * The wait for the backend is bounded (#181): offline, the change is kept on the phone and sent
   * once the connection is back, and the answer is [Saved.pending]. A refusal that comes after the
   * wait puts the fields back in the lists that observe the team, and is reported, with the team's
   * name, to [RefusedWrites] (#1058).
   *
   * Throws [TeamRepositoryException.NotFound] when the team does not exist.
   */
  suspend fun updateTeam(
      eventId: String,
      teamId: String,
      name: String? = null,
      description: String? = null,
      icon: String? = null,
      updated: Team? = null,
  ): Saved<Unit>

  /**
   * Adds [userId] to the members of the team. Adding a member twice has no effect.
   *
   * Throws [IllegalArgumentException] when [userId] manages the team, and
   * [TeamRepositoryException.NotFound] when the team does not exist.
   */
  suspend fun addMember(eventId: String, teamId: String, userId: String)

  /**
   * Removes [userId] from the members of the team. Removing someone who is not a member has no
   * effect.
   *
   * A Firestore-backed implementation also deletes the position [userId] shared with this team, in
   * the same write (#305), so their former team stops seeing it; the position they shared with
   * another team of the event is left alone. The in-memory fakes do not model it.
   *
   * It is therefore not the way to take out the team's manager, who is never one of its members:
   * the rules of that position let anyone but its owner take it out only once the commit leaves its
   * owner out of the team, which this write does not do for a manager, so a Firestore-backed
   * implementation reports [TeamRepositoryException.PermissionDenied] instead, leaving the members
   * as they were; the in-memory fakes, holding no position, refuse nothing. Replacing a manager is
   * [setManager]'s work.
   *
   * Throws [TeamRepositoryException.NotFound] when the team does not exist.
   */
  suspend fun removeMember(eventId: String, teamId: String, userId: String)

  /**
   * Deletes the team with everything that belongs to it: its missions with their check-ins, its
   * chat messages and the positions its members and its manager shared with it. Its members stay
   * participants of the event, without a team, and its manager stops managing it. Its pending
   * applications stay pending, without a team, with the shifts they chose (#581): the organizer
   * still decides them, and an accepted volunteer has no team until moved to one. Deleting a team
   * that no longer exists has no effect.
   *
   * Returns how many pending applications were kept without a team, so that the organizer can be
   * told (#581): 0 when the team no longer existed.
   *
   * The deletion takes several writes, the team going last, so one interrupted halfway (connection
   * lost, app killed) is completed by calling it again. Until then, the team's chat accepts no
   * message.
   *
   * It needs a connection. Offline from the start, it fails with
   * [TeamRepositoryException.Unavailable] before deleting anything. If the connection drops
   * halfway, it either fails the same way at its next read, or waits for the connection to come
   * back while a write is queued: a caller that wants a time limit sets its own.
   *
   * Throws [TeamRepositoryException.PermissionDenied] when the user is not the event's organizer,
   * and also when an application to the team is accepted or rejected, e.g. from another device,
   * while the deletion runs: the last write then fails whole. Unlike the first case, trying again
   * completes the deletion, as that application is no longer pending. An application withdrawn
   * while the deletion runs makes it fail too, and trying again completes it as well.
   */
  suspend fun deleteTeam(eventId: String, teamId: String): Int

  /**
   * Gives every team of the event [eventId] its public card, what any signed-in user may see of it
   * (#474): its name, description and icon. [createTeam], [updateTeam] and [deleteTeam] keep the
   * card of a team equal to it, but a team created before the cards existed has none, so the
   * organizer's screens call this to write the cards missing, and those that differ from their
   * team. A card already equal to its team is not written again, so a second call writes nothing.
   *
   * Only the event's organizer writes cards: anyone else gets
   * [TeamRepositoryException.PermissionDenied]. It reads from the server, so offline it fails with
   * [TeamRepositoryException.Unavailable] without writing anything.
   */
  suspend fun ensurePublicCards(eventId: String)
}
