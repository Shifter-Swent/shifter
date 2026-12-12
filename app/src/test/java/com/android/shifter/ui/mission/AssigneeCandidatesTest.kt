// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.mission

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
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers [RepositoryAssigneeCandidates] and [AssigneeSelection.toggle]. */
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

  @Test
  fun failedToLoad_offlineShifts_saysAConnectionIsNeeded() {
    val failed = AssigneeSelection(slot = null, isLoading = true)

    assertEquals(
        AssigneeSelection(slot = null, loadFailed = true, needsConnection = true),
        failed.failedToLoad(ShiftRepositoryException.Unavailable()),
    )
    assertEquals(
        AssigneeSelection(slot = null, loadFailed = true, needsConnection = false),
        failed.failedToLoad(IllegalStateException("team unreadable")),
    )
  }

  @Test
  fun toggle_outsideTheirShifts_isIgnored() {
    val ana = AssigneeOption("ana", "Ana", listOf(slot(8, 10), slot(10, 12)))
    fun picked(slot: TimeSlot?) =
        AssigneeSelection(slot, candidates = listOf(ana)).toggle("ana", limit = 1).selectedIds

    assertEquals("within a shift", listOf("ana"), picked(slot(8, 9)))
    assertEquals("across two shifts that touch", listOf("ana"), picked(slot(9, 12)))
    assertEquals("the time is unknown", listOf("ana"), picked(null))
    assertEquals("starts too early", emptyList<String>(), picked(slot(7, 9)))
    assertEquals("ends too late", emptyList<String>(), picked(slot(11, 13)))
    assertEquals("at another time", emptyList<String>(), picked(slot(14, 15)))
  }

  @Test
  fun toggle_withAGapBetweenTheirShifts_isIgnored() {
    val ana = AssigneeOption("ana", "Ana", listOf(slot(8, 10), slot(12, 14)))
    val selection = AssigneeSelection(slot(9, 13), candidates = listOf(ana))

    assertEquals(selection, selection.toggle("ana", limit = 1))
  }

  @Test
  fun toggle_someonePickedOutsideTheirShifts_unpicksThem() {
    val ana = AssigneeOption("ana", "Ana", listOf(slot(8, 10)))
    val selection =
        AssigneeSelection(slot(14, 15), candidates = listOf(ana), selectedIds = listOf("ana"))

    assertEquals(emptyList<String>(), selection.toggle("ana", limit = 1).selectedIds)
  }

  @Test
  fun toggle_picksUpToTheLimitAndUnpicks() {
    val selection =
        AssigneeSelection(
            slot = null,
            candidates =
                listOf(
                    AssigneeOption("a", "A", shifts = null),
                    AssigneeOption("b", "B", shifts = null),
                ),
        )

    val one = selection.toggle("a", limit = 1)
    assertEquals(listOf("a"), one.selectedIds)
    assertEquals("the limit is reached", one, one.toggle("b", limit = 1))
    assertEquals(emptyList<String>(), one.toggle("a", limit = 1).selectedIds)
  }

  @Test
  fun toggle_ignoresSomeoneWhoIsNotACandidate() {
    val selection =
        AssigneeSelection(slot = null, candidates = listOf(AssigneeOption("a", "A", shifts = null)))

    assertEquals(selection, selection.toggle("stranger", limit = 3))
  }

  @Test
  fun toggle_ignoresSomeoneLocked() {
    val selection =
        AssigneeSelection(
            slot = null,
            candidates = listOf(AssigneeOption("a", "A", shifts = null)),
            selectedIds = listOf("a"),
            lockedIds = setOf("a"),
        )

    assertEquals(selection, selection.toggle("a", limit = 3))
  }

  @Test
  fun selection_withSomeoneLockedButNotPicked_isRefused() {
    // They could never be picked, and saving the selection would unassign them.
    assertThrows(IllegalArgumentException::class.java) {
      AssigneeSelection(
          slot = null,
          candidates = listOf(AssigneeOption("a", "A", shifts = null)),
          lockedIds = setOf("a"),
      )
    }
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
