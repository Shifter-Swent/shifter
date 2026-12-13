// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

import com.swent.shifter.model.block.BlockRepository
import com.swent.shifter.model.event.EventCoverRepository
import com.swent.shifter.model.event.EventCoverRepositoryException
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.mission.MissionRepository
import com.swent.shifter.model.notification.NotificationInbox
import com.swent.shifter.ui.events.testEvent
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * What [AccountDeletion] adds over the repositories it calls: the order their rules need, the
 * organizer check that stops the deletion, and finishing one that was interrupted. What each
 * repository then deletes is covered by its own tests.
 */
class AccountDeletionTest {

  private val users = mockk<UserRepository>(relaxed = true)
  private val events = mockk<EventRepository>(relaxed = true)
  private val memberships = mockk<MembershipRequestRepository>(relaxed = true)
  private val missions = mockk<MissionRepository>(relaxed = true)
  private val inbox = mockk<NotificationInbox>(relaxed = true)
  private val blocked = mockk<BlockRepository>(relaxed = true)
  private val covers = mockk<EventCoverRepository>(relaxed = true)

  private val deletion =
      AccountDeletion(users, events, memberships, missions, inbox, blocked, covers)

  @Test
  fun delete_runsEveryStepInTheOrderTheRulesNeed() = runTest {
    coEvery { events.getEventsByOrganizerFromServer(UID) } returns emptyList()
    coEvery { users.hasDeletionTombstone(UID) } returns false
    coEvery { missions.assignedMissionEvents(UID) } returns setOf("e1")

    deletion.delete(UID)

    coVerifyOrder {
      // The tombstone is read before the first ownership read, which is what makes alreadyStarted
      // a fact; the owned events are read before anything happens and once more right after the
      // tombstone; the missions are found before anything is left; participation goes before the
      // missions it would otherwise keep writable; and the four sweeps go last.
      users.hasDeletionTombstone(UID)
      events.getEventsByOrganizerFromServer(UID)
      missions.assignedMissionEvents(UID)
      users.deleteAccountData(UID)
      events.getEventsByOrganizerFromServer(UID)
      memberships.leaveEveryEvent(UID, setOf("e1"))
      missions.leaveAssignedMissions(UID)
      inbox.deleteAll(UID)
      blocked.deleteAll(UID)
      events.removeAllDeletedEvents(UID)
      covers.deleteOrphans(UID)
    }
  }

  @Test
  fun delete_whenTheCoverSweepFails_isNotReportedAsDone() = runTest {
    coEvery { events.getEventsByOrganizerFromServer(UID) } returns emptyList()
    coEvery { users.hasDeletionTombstone(UID) } returns false
    coEvery { missions.assignedMissionEvents(UID) } returns emptySet()
    val failure = EventCoverRepositoryException.Unavailable()
    coEvery { covers.deleteOrphans(UID) } throws failure

    val thrown = runCatching { deletion.delete(UID) }.exceptionOrNull()

    // The caller must not delete the authentication account: a second call finishes the sweep.
    assertSame(failure, thrown)
    coVerify { blocked.deleteAll(UID) }
  }

  @Test
  fun delete_whileTheUserOwnsAnEvent_deletesNothing() = runTest {
    coEvery { events.getEventsByOrganizerFromServer(UID) } returns listOf(testEvent("e1"))
    coEvery { users.hasDeletionTombstone(UID) } returns false

    val thrown = runCatching { deletion.delete(UID) }.exceptionOrNull()

    val refused = thrown as? UserRepositoryException.OwnsEvents
    assertEquals(listOf("e1"), refused?.eventIds)
    assertEquals(false, refused?.alreadyStarted)
    coVerify(exactly = 0) {
      users.deleteAccountData(any())
      memberships.leaveEveryEvent(any(), any())
      missions.leaveAssignedMissions(any())
      inbox.deleteAll(any())
      blocked.deleteAll(any())
      covers.deleteOrphans(any())
    }
  }

  // The two below run on the real fakes rather than mocks: a deletion already started is a state of
  // the stored data, and FakeUserRepository refuses a second commit exactly as the rules do, so
  // committing again fails the test instead of being asserted away.
  private val storedUsers = FakeUserRepository()
  private val storedEvents = FakeEventRepository()
  private val resuming =
      AccountDeletion(storedUsers, storedEvents, memberships, missions, inbox, blocked, covers)

  /** Leaves [UID] where a deletion stopped right after its tombstone commit. */
  private suspend fun tombstoned() {
    storedUsers.getOrCreateUser(UID, "Ada", "ada@shifter.test", TERMS)
    storedUsers.deleteAccountData(UID)
  }

  @Test
  fun delete_whenTheTombstoneIsAlreadyOnTheServer_finishesWithoutCommittingAgain() = runTest {
    tombstoned()
    coEvery { missions.assignedMissionEvents(UID) } returns emptySet()

    resuming.delete(UID)

    coVerify {
      memberships.leaveEveryEvent(UID, emptySet())
      missions.leaveAssignedMissions(UID)
      inbox.deleteAll(UID)
      blocked.deleteAll(UID)
      covers.deleteOrphans(UID)
    }
  }

  @Test
  fun delete_resumedWhileAnEventIsStillOwned_saysTheAccountCannotBeKept() = runTest {
    tombstoned()
    storedEvents.createEvent(testEvent("e1").copy(organizerId = UID))

    val thrown = runCatching { resuming.delete(UID) }.exceptionOrNull()

    val refused = thrown as? UserRepositoryException.OwnsEvents
    assertEquals(listOf("e1"), refused?.eventIds)
    // The tombstone is committed, so the refusal must not suggest the account is untouched.
    assertEquals(true, refused?.alreadyStarted)
    coVerify(exactly = 0) { memberships.leaveEveryEvent(any(), any()) }
  }

  @Test
  fun delete_whenAnEventWasCreatedBeforeTheTombstone_isNotReportedAsDone() = runTest {
    coEvery { events.getEventsByOrganizerFromServer(UID) } returnsMany
        listOf(emptyList(), listOf(testEvent("e2")))
    coEvery { users.hasDeletionTombstone(UID) } returns false
    coEvery { missions.assignedMissionEvents(UID) } returns emptySet()

    val thrown = runCatching { deletion.delete(UID) }.exceptionOrNull()

    val refused = thrown as? UserRepositoryException.OwnsEvents
    assertEquals(listOf("e2"), refused?.eventIds)
    // The tombstone is already committed, which the caller is told, and nothing was swept yet.
    assertEquals(true, refused?.alreadyStarted)
    coVerify(exactly = 0) {
      memberships.leaveEveryEvent(any(), any())
      missions.leaveAssignedMissions(any())
      inbox.deleteAll(any())
      blocked.deleteAll(any())
      covers.deleteOrphans(any())
    }
  }

  private companion object {
    const val UID = "u1"
    const val TERMS = "2026-11"
  }
}
