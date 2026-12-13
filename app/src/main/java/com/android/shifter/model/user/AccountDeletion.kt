// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

import com.swent.shifter.model.block.BlockRepository
import com.swent.shifter.model.event.EventCoverRepository
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.mission.MissionRepository
import com.swent.shifter.model.notification.NotificationInbox

/**
 * Deletes everything of an account the client is able to delete, in the order the deletion policy
 * requires, reusing each repository's own deletion. Its caller then deletes the Firebase Auth
 * account; what no client may reach is left to the administrative cleanup, which finds this account
 * again through the `deletionRequests` entry the tombstone commit writes.
 *
 * The order is not free:
 * 1. The events the account owns are read **from the server** and stop the deletion: an event whose
 *    organizer is gone can no longer be run or deleted by anyone. The tombstone is read first, so
 *    that refusal can say whether the account can still be kept.
 * 2. The events reached only through a mission are read before anything is left, since a mission
 *    freed later is no longer found and its event would never be left.
 * 3. The tombstone commit comes next, and is what makes the rest permitted: the rules open the
 *    deletion's writes only to a uid whose public profile is already a tombstone, and the same
 *    tombstone is what stops this account from creating another event. The owned events are read
 *    once more right after it, the last moment a create from another device could have slipped in,
 *    and still before anything of the account is swept.
 * 4. Participation goes before the missions, so that an assignment kept for its attendance grants
 *    no write afterwards: creating a check-in needs the volunteer to still be a participant,
 *    whoever writes it.
 * 5. The inbox, the blocked users, the notices of deleted events and the covers left without their
 *    event go last: the first three hang under a profile that is already gone, the covers were
 *    uploaded for events never created (#923), and no other step depends on them. The account owns
 *    no event by then, so none of its covers still has one.
 *
 * It returns only once every one of those has been confirmed, so a caller may report the deletion
 * as done — and must not before. [UserRepository.deleteAccountData] is skipped when the tombstone
 * is already on the server, which is what makes a second call finish a deletion stopped halfway:
 * leaving an event, freeing a mission and the four sweeps all leave nothing to do when they are run
 * again. A commit that failed may still have landed, which is why the tombstone is read from the
 * server rather than assumed from the failure.
 *
 * @throws UserRepositoryException.OwnsEvents when the account still owns an event, before anything
 *   is written, or when one was created just before the tombstone, which the second read catches.
 * @throws UserRepositoryException when the tombstone cannot be read or committed, and the exception
 *   of the repository that refused for every other step. The uid must be the signed-in user, which
 *   each of them enforces; a user change mid-way fails the step that sees it.
 */
class AccountDeletion(
    private val users: UserRepository,
    private val events: EventRepository,
    private val memberships: MembershipRequestRepository,
    private val missions: MissionRepository,
    private val inbox: NotificationInbox,
    private val blocked: BlockRepository,
    private val covers: EventCoverRepository,
) {

  suspend fun delete(uid: String) {
    // Read before the refusal below, which has to say whether the account can still be kept.
    val alreadyStarted = users.hasDeletionTombstone(uid)
    refuseWhileOwningEvents(uid, alreadyStarted)
    val reachedThroughAMission = missions.assignedMissionEvents(uid)
    if (!alreadyStarted) users.deleteAccountData(uid)
    refuseWhileOwningEvents(uid, alreadyStarted = true)
    memberships.leaveEveryEvent(uid, reachedThroughAMission)
    missions.leaveAssignedMissions(uid)
    inbox.deleteAll(uid)
    blocked.deleteAll(uid)
    events.removeAllDeletedEvents(uid)
    covers.deleteOrphans(uid)
  }

  private suspend fun refuseWhileOwningEvents(uid: String, alreadyStarted: Boolean) {
    val owned = events.getEventsByOrganizerFromServer(uid).map { it.id }
    if (owned.isNotEmpty()) throw UserRepositoryException.OwnsEvents(owned, alreadyStarted)
  }
}
