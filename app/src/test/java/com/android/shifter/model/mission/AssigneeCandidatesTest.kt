// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.mission

import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.FakeMembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.schedule.TimeSlot
import com.swent.shifter.model.shift.FakeShiftRepository
import com.swent.shifter.model.shift.Shift
import com.swent.shifter.model.shift.ShiftRepositoryException
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.user.FakeUserRepository
import com.swent.shifter.model.user.User
import com.swent.shifter.model.user.UserRepositoryException
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers [RepositoryAssigneeCandidates]. */
class AssigneeCandidatesTest {

  private val teams =
      FakeTeamRepository(
          listOf(
              Team(
                  id = "logistics",
                  eventId = "event-1",
                  name = "Logistics",
                  description = "",
                  icon = "",
                  managerId = "manager",
                  memberIds = listOf("zoe", "ana", "ghost"),
                  createdAt = Instant.EPOCH,
              )
          )
      )
  private val requests = FakeMembershipRequestRepository()
  private val users =
      FakeUserRepository(listOf(user("zoe", "Zoé"), user("ana", "ana"), user("ben", "Ben")))
  private val shifts = FakeShiftRepository()
  private val candidates = RepositoryAssigneeCandidates(teams, requests, shifts, users)

  @Test
  fun load_forATeam_returnsItsMembersSortedByNameWithTheUnnamedLast() = runTest {
    assertEquals(
        listOf(
            AssigneeOption("ana", "ana", shifts = null),
            AssigneeOption("zoe", "Zoé", shifts = null),
            AssigneeOption("ghost", null, shifts = null),
        ),
        candidates.load("event-1", "logistics"),
    )
  }

  @Test
  fun load_forAMissingTeam_returnsNobody() = runTest {
    assertEquals(emptyList<AssigneeOption>(), candidates.load("event-1", "bar"))
  }

  @Test
  fun load_forGeneral_returnsOnlyTheAcceptedParticipants() = runTest {
    requests.add("event-1", request("ben", MembershipRequestStatus.ACCEPTED))
    requests.add("event-1", request("ana", MembershipRequestStatus.PENDING))
    requests.add("event-1", request("zoe", MembershipRequestStatus.REJECTED))
    requests.add("event-2", request("zoe", MembershipRequestStatus.ACCEPTED))

    assertEquals(
        listOf(AssigneeOption("ben", "Ben", shifts = null)),
        candidates.load("event-1", null),
    )
  }

  @Test
  fun load_whenAProfileCannotBeRead_keepsThePersonWithoutAName() = runTest {
    users.failure = UserRepositoryException.Unavailable()

    assertEquals(
        listOf("zoe", "ana", "ghost"),
        candidates.load("event-1", "logistics").map { it.id },
    )
  }

  @Test
  fun load_whenTheRequestsCannotBeRead_fails() = runTest {
    val failure = IllegalStateException("offline")
    requests.failure = failure

    assertSame(failure, runCatching { candidates.load("event-1", null) }.exceptionOrNull())
  }

  @Test
  fun load_withShifts_givesEachPersonTheOnesTheyChose() = runTest {
    requests.add("event-1", request("ben", MembershipRequestStatus.ACCEPTED))
    shifts.put(shift(hour = 8, "ana", "ben"))
    shifts.put(shift(hour = 10, "ana"))
    shifts.put(shift(hour = 12, "zoe", eventId = "event-2"))

    // Zoé chose none in this event, which has shifts: she cannot work any of its missions.
    assertEquals(
        mapOf(
            "ana" to listOf(slot(8, 10), slot(10, 12)),
            "zoe" to emptyList(),
            "ghost" to emptyList(),
        ),
        candidates.load("event-1", "logistics").associate { it.id to it.shifts },
    )
    assertEquals(
        mapOf("ben" to listOf(slot(8, 10))),
        candidates.load("event-1", null).associate { it.id to it.shifts },
    )
  }

  @Test
  fun load_inAnEventWithShifts_makesWhoChoseNoneUnavailable() = runTest {
    shifts.put(shift(hour = 8, "ana"))
    val zoe = candidates.load("event-1", "logistics").single { it.id == "zoe" }

    assertTrue(zoe.isOutsideShifts(slot(8, 9)))
  }

  @Test
  fun load_inAnEventWithoutShifts_letsAnyoneBePickedAtAnyTime() = runTest {
    shifts.put(shift(hour = 8, "ana", eventId = "event-2"))
    val zoe = candidates.load("event-1", "logistics").single { it.id == "zoe" }

    assertFalse(zoe.isOutsideShifts(slot(8, 9)))
  }

  @Test
  fun load_whenTheShiftsCannotBeRead_fails() = runTest {
    val failure = ShiftRepositoryException.Unavailable()
    shifts.failure = failure

    assertSame(failure, runCatching { candidates.load("event-1", "logistics") }.exceptionOrNull())
  }

  @Test
  fun load_offline_failsAsTheShiftsMayBeStale() = runTest {
    shifts.put(shift(hour = 8, "ana"))
    shifts.offline = true

    assertTrue(
        runCatching { candidates.load("event-1", "logistics") }.exceptionOrNull()
            is ShiftRepositoryException.Unavailable
    )
  }

  private fun user(uid: String, name: String) = User(uid = uid, displayName = name, email = "")

  private fun request(userId: String, status: MembershipRequestStatus) =
      MembershipRequest(
          userId = userId,
          teamId = "logistics",
          availability = listOf(AvailabilitySlot(Instant.EPOCH, Instant.EPOCH.plusSeconds(3600))),
          status = status,
          createdAt = Instant.EPOCH,
      )

  private fun slot(from: Long, to: Long) =
      TimeSlot(Instant.EPOCH.plusSeconds(from * 3600), Instant.EPOCH.plusSeconds(to * 3600))

  /** The shift of two hours from [hour], chosen by [volunteerIds]. */
  private fun shift(hour: Long, vararg volunteerIds: String, eventId: String = "event-1") =
      Shift(
          eventId = eventId,
          volunteerIds = volunteerIds.toList(),
          startAt = slot(hour, hour + 2).start,
          endAt = slot(hour, hour + 2).end,
          createdAt = Instant.EPOCH,
      )
}
