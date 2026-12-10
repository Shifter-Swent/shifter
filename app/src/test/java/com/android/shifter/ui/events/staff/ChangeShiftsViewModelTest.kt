// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.events.staff

import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.model.membership.AvailabilitySlot
import com.swent.shifter.model.membership.FakeMembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequest
import com.swent.shifter.model.membership.MembershipRequestRepository
import com.swent.shifter.model.membership.MembershipRequestRepositoryException
import com.swent.shifter.model.membership.MembershipRequestStatus
import com.swent.shifter.model.shift.FakeShiftRepository
import com.swent.shifter.model.shift.Shift
import com.swent.shifter.model.shift.ShiftRepository
import com.swent.shifter.model.shift.ShiftRepositoryException
import com.swent.shifter.model.shift.ShiftSlot
import com.swent.shifter.utils.MainDispatcherRule
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChangeShiftsViewModelTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

  private val friday18 = shift("2026-06-19T16:00:00Z")
  private val saturday10 = shift("2026-06-20T08:00:00Z")
  private val saturday12 = shift("2026-06-20T10:00:00Z")

  private val events = FakeEventRepository().apply { events += EVENT }
  private val shifts = FakeShiftRepository(listOf(friday18, saturday10, saturday12))
  private val requests =
      FakeMembershipRequestRepository().apply { add(EVENT.id, request(friday18, saturday10)) }
  private var clock = NOW
  private var userId: String? = UID

  private fun viewModel(
      requests: MembershipRequestRepository = this.requests,
      shifts: ShiftRepository = this.shifts,
  ) = ChangeShiftsViewModel(events, requests, shifts, { userId }, { clock })

  private suspend fun savedRequest() = requests.getMembershipRequest(EVENT.id, UID)!!

  @Test
  fun open_presetsTheShiftsOfTheRequest() = runTest {
    val viewModel = viewModel()

    viewModel.open(EVENT.id)
    assertTrue(viewModel.uiState.value.isLoading)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(state.isOpen)
    assertFalse(state.isLoading)
    assertEquals(EVENT, state.event)
    assertEquals(listOf(friday18.slot, saturday10.slot, saturday12.slot), state.shiftPicking.shifts)
    assertEquals(setOf(friday18.id, saturday10.id), state.shiftPicking.pickedShiftIds)
    assertTrue(state.canSave)
    assertNull(state.error)
  }

  @Test
  fun open_onceAShiftHasStarted_keepsOnlyTheRequestOnesAmongTheStartedOnes() = runTest {
    // Friday 18 is the request's and has started: it stays, to be let go. Saturday 10 is not.
    requests.add(EVENT.id, request(friday18))
    clock = saturday10.startAt
    val viewModel = viewModel()

    viewModel.open(EVENT.id)
    advanceUntilIdle()

    val picking = viewModel.uiState.value.shiftPicking
    assertEquals(listOf(friday18.slot, saturday12.slot), picking.shifts)
    assertEquals(setOf(friday18.id), picking.pickedShiftIds)
  }

  @Test
  fun pick_addsAShiftAndLetsGoOfAPickedOne() = runTest {
    val viewModel = viewModel()
    viewModel.open(EVENT.id)
    advanceUntilIdle()

    viewModel.onShiftPicked(saturday12.id)
    viewModel.onShiftPicked(friday18.id)
    // A shift the grid does not offer changes nothing.
    viewModel.onShiftPicked("unknown")

    assertEquals(
        setOf(saturday10.id, saturday12.id),
        viewModel.uiState.value.shiftPicking.pickedShiftIds,
    )
  }

  @Test
  fun save_ofAShiftOthersChose_sendsItWithoutSeeingThem() = runTest {
    // Two volunteers the candidate cannot see already chose Saturday 12–14 (#474).
    shifts.put(saturday12.copy(volunteerIds = listOf("volunteer-2", "volunteer-3")))
    val viewModel = viewModel()
    viewModel.open(EVENT.id)
    advanceUntilIdle()

    viewModel.onShiftPicked(saturday12.id)
    viewModel.save()
    advanceUntilIdle()

    assertFalse(viewModel.uiState.value.isOpen)
    assertEquals(listOf(friday18.id, saturday10.id, saturday12.id), savedRequest().shiftIds)
  }

  @Test
  fun pick_ofAShiftStartedSinceTheSheetOpened_isIgnored() = runTest {
    val viewModel = viewModel()
    viewModel.open(EVENT.id)
    advanceUntilIdle()
    clock = saturday12.startAt

    viewModel.onShiftPicked(saturday12.id)

    assertEquals(
        setOf(friday18.id, saturday10.id),
        viewModel.uiState.value.shiftPicking.pickedShiftIds,
    )
  }

  @Test
  fun save_withNoShiftLeftPicked_isRefused() = runTest {
    val viewModel = viewModel()
    viewModel.open(EVENT.id)
    advanceUntilIdle()

    viewModel.onShiftPicked(friday18.id)
    viewModel.onShiftPicked(saturday10.id)
    assertFalse(viewModel.uiState.value.canSave)
    viewModel.save()
    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.isOpen)
    assertEquals(listOf(friday18.id, saturday10.id), savedRequest().shiftIds)
  }

  @Test
  fun save_storesTheShiftsAndTheirJoinedSlotsThenClosesTheSheet() = runTest {
    val viewModel = viewModel()
    viewModel.open(EVENT.id)
    advanceUntilIdle()
    viewModel.onShiftPicked(friday18.id)
    viewModel.onShiftPicked(saturday12.id)

    viewModel.save()
    assertTrue(viewModel.uiState.value.isSaving)
    advanceUntilIdle()

    val saved = savedRequest()
    assertEquals(listOf(saturday10.id, saturday12.id), saved.shiftIds)
    // Saturday 10–12 and 12–14 are back to back: one slot from 10 to 14.
    assertEquals(listOf(AvailabilitySlot(saturday10.startAt, saturday12.endAt)), saved.availability)
    assertFalse(viewModel.uiState.value.isOpen)
  }

  @Test
  fun saveFailure_keepsTheSheetWithItsPicksAndAMessage() = runTest {
    val viewModel = viewModel()
    viewModel.open(EVENT.id)
    advanceUntilIdle()
    viewModel.onShiftPicked(saturday12.id)
    requests.failure = MembershipRequestRepositoryException.Unknown()

    viewModel.save()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(state.isOpen)
    assertFalse(state.isSaving)
    assertEquals(ChangeShiftsError.SAVE_FAILED, state.error)
    assertEquals(
        setOf(friday18.id, saturday10.id, saturday12.id),
        state.shiftPicking.pickedShiftIds,
    )

    // Trying again works once the backend answers.
    requests.failure = null
    viewModel.save()
    advanceUntilIdle()
    assertFalse(viewModel.uiState.value.isOpen)
    assertEquals(listOf(friday18.id, saturday10.id, saturday12.id), savedRequest().shiftIds)
  }

  @Test
  fun saveFailure_offline_saysSoAndCanTryAgain() = runTest {
    val viewModel = viewModel()
    viewModel.open(EVENT.id)
    advanceUntilIdle()
    requests.failure = MembershipRequestRepositoryException.Unavailable()

    viewModel.save()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(state.isOpen)
    assertEquals(ChangeShiftsError.OFFLINE, state.error)
    assertTrue(state.canSave)
  }

  @Test
  fun save_onceTheOrganizerAnsweredMeanwhile_saysTheShiftsCanNoLongerChange() = runTest {
    val viewModel = viewModel()
    viewModel.open(EVENT.id)
    advanceUntilIdle()
    viewModel.onShiftPicked(saturday12.id)
    requests.accept(EVENT.id, UID)

    viewModel.save()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(state.isOpen)
    assertEquals(ChangeShiftsError.NO_LONGER_PENDING, state.error)
    assertFalse(state.canSave)
    // Picking no longer brings Save back.
    viewModel.onShiftPicked(friday18.id)
    assertEquals(ChangeShiftsError.NO_LONGER_PENDING, viewModel.uiState.value.error)
    assertFalse(viewModel.uiState.value.canSave)
  }

  @Test
  fun save_whenTheOrganizerClosedAPickedShift_unticksItAndSaysSo() = runTest {
    val closing =
        object : MembershipRequestRepository by requests {
          override suspend fun updateShifts(
              eventId: String,
              userId: String,
              shiftIds: List<String>,
              availability: List<AvailabilitySlot>,
          ) = throw MembershipRequestRepositoryException.ShiftClosed(saturday12.id)
        }
    val viewModel = viewModel(closing)
    viewModel.open(EVENT.id)
    advanceUntilIdle()
    viewModel.onShiftPicked(saturday12.id)
    // Closed on the organizer's side, but the fake still lists it: the exception alone takes it
    // out.
    viewModel.save()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(state.isOpen)
    assertEquals(ChangeShiftsError.SHIFT_CLOSED, state.error)
    assertEquals(listOf(friday18.slot, saturday10.slot), state.shiftPicking.shifts)
    assertEquals(setOf(friday18.id, saturday10.id), state.shiftPicking.pickedShiftIds)
  }

  @Test
  fun save_whenTheShiftsCannotBeReadAgain_stillUnticksTheClosedOne() = runTest {
    val closing =
        object : MembershipRequestRepository by requests {
          override suspend fun updateShifts(
              eventId: String,
              userId: String,
              shiftIds: List<String>,
              availability: List<AvailabilitySlot>,
          ) {
            shifts.failure = ShiftRepositoryException.Unavailable()
            throw MembershipRequestRepositoryException.ShiftClosed(friday18.id)
          }
        }
    val viewModel = viewModel(closing)
    viewModel.open(EVENT.id)
    advanceUntilIdle()

    viewModel.save()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(ChangeShiftsError.SHIFT_CLOSED, state.error)
    assertEquals(listOf(saturday10.slot, saturday12.slot), state.shiftPicking.shifts)
    assertEquals(setOf(saturday10.id), state.shiftPicking.pickedShiftIds)
  }

  @Test
  fun save_withAStartedShiftOfTheRequest_keepsIt() = runTest {
    // The event runs: Friday 18 has started, but it is the request's, so it can be kept.
    clock = friday18.startAt.plusSeconds(3_600)
    val viewModel = viewModel()
    viewModel.open(EVENT.id)
    advanceUntilIdle()

    viewModel.onShiftPicked(friday18.id)
    viewModel.onShiftPicked(friday18.id)
    viewModel.onShiftPicked(saturday12.id)
    viewModel.save()
    advanceUntilIdle()

    assertFalse(viewModel.uiState.value.isOpen)
    assertEquals(listOf(friday18.id, saturday10.id, saturday12.id), savedRequest().shiftIds)
  }

  @Test
  fun save_onceTheEventHasEnded_sendsNothingAndSaysSo() = runTest {
    val viewModel = viewModel()
    viewModel.open(EVENT.id)
    advanceUntilIdle()
    viewModel.onShiftPicked(saturday12.id)
    clock = EVENT.endAt

    viewModel.save()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(state.isOpen)
    assertEquals(ChangeShiftsError.EVENT_ENDED, state.error)
    assertFalse(state.canSave)
    assertEquals(listOf(friday18.id, saturday10.id), savedRequest().shiftIds)
    // Picking no longer brings Save back.
    viewModel.onShiftPicked(friday18.id)
    assertEquals(ChangeShiftsError.EVENT_ENDED, viewModel.uiState.value.error)
    assertFalse(viewModel.uiState.value.canSave)
  }

  @Test
  fun saveFailure_onceTheEventEndedMeanwhile_saysItHasEnded() = runTest {
    val ending =
        object : MembershipRequestRepository by requests {
          override suspend fun updateShifts(
              eventId: String,
              userId: String,
              shiftIds: List<String>,
              availability: List<AvailabilitySlot>,
          ) {
            clock = EVENT.endAt
            throw MembershipRequestRepositoryException.Unavailable()
          }
        }
    val viewModel = viewModel(ending)
    viewModel.open(EVENT.id)
    advanceUntilIdle()

    viewModel.save()
    advanceUntilIdle()

    assertEquals(ChangeShiftsError.EVENT_ENDED, viewModel.uiState.value.error)
    assertFalse(viewModel.uiState.value.canSave)
  }

  @Test
  fun save_ofANewPickStartedSince_dropsItInsteadOfSending() = runTest {
    val viewModel = viewModel()
    viewModel.open(EVENT.id)
    advanceUntilIdle()
    viewModel.onShiftPicked(saturday12.id)
    clock = saturday12.startAt

    viewModel.save()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(state.isOpen)
    // Friday 18 and Saturday 10 have started too, but are the request's: they stay.
    assertEquals(listOf(friday18.slot, saturday10.slot), state.shiftPicking.shifts)
    assertEquals(setOf(friday18.id, saturday10.id), state.shiftPicking.pickedShiftIds)
    assertEquals(listOf(friday18.id, saturday10.id), savedRequest().shiftIds)
  }

  @Test
  fun open_onceTheOrganizerAnswered_saysTheShiftsCanNoLongerChange() = runTest {
    requests.add(
        EVENT.id,
        request(friday18).copy(status = MembershipRequestStatus.ACCEPTED),
    )
    val viewModel = viewModel()

    viewModel.open(EVENT.id)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(state.isOpen)
    assertEquals(ChangeShiftsError.NO_LONGER_PENDING, state.error)
    assertNull(state.event)
    assertFalse(state.canSave)
  }

  @Test
  fun open_onceTheEventHasEnded_saysTheShiftsCanNoLongerChange() = runTest {
    clock = EVENT.endAt
    val viewModel = viewModel()

    viewModel.open(EVENT.id)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(state.isOpen)
    assertEquals(ChangeShiftsError.EVENT_ENDED, state.error)
    assertNull(state.event)
    assertFalse(state.canSave)
  }

  @Test
  fun open_ofAnEventWithoutShifts_saysThereIsNothingToPick() = runTest {
    val wholeEvent =
        MembershipRequest(
            userId = UID,
            teamId = "team-a",
            availability = listOf(AvailabilitySlot(EVENT.startAt, EVENT.endAt)),
            createdAt = NOW,
        )
    val requests = FakeMembershipRequestRepository().apply { add(EVENT.id, wholeEvent) }
    val viewModel = viewModel(requests = requests, shifts = FakeShiftRepository(emptyList()))

    viewModel.open(EVENT.id)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(state.isOpen)
    assertEquals(ChangeShiftsError.NO_SHIFTS, state.error)
    assertFalse(state.canSave)
  }

  @Test
  fun open_withTheRequestShiftsMissing_cannotLoadInsteadOfSayingThereAreNone() = runTest {
    // Offline, shifts never cached come back empty, while the request names some.
    val viewModel = viewModel(shifts = FakeShiftRepository(emptyList()))

    viewModel.open(EVENT.id)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(ChangeShiftsError.LOAD_FAILED, state.error)
    assertFalse(state.error!!.isFinal)
    assertFalse(state.canSave)
  }

  @Test
  fun retry_afterAFailedLoad_loadsTheShifts() = runTest {
    shifts.failure = ShiftRepositoryException.Unavailable()
    val viewModel = viewModel()
    viewModel.open(EVENT.id)
    advanceUntilIdle()
    shifts.failure = null

    viewModel.retry()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertNull(state.error)
    assertEquals(setOf(friday18.id, saturday10.id), state.shiftPicking.pickedShiftIds)
    assertTrue(state.canSave)
  }

  @Test
  fun retry_onceLoaded_isIgnored() = runTest {
    val viewModel = viewModel()
    viewModel.open(EVENT.id)
    advanceUntilIdle()
    viewModel.onShiftPicked(saturday12.id)

    viewModel.retry()
    advanceUntilIdle()

    // The pick made since opening is kept: nothing was loaded again.
    assertEquals(
        setOf(friday18.id, saturday10.id, saturday12.id),
        viewModel.uiState.value.shiftPicking.pickedShiftIds,
    )
  }

  @Test
  fun open_whenTheShiftsCannotBeLoaded_saysSo() = runTest {
    shifts.failure = ShiftRepositoryException.Unavailable()
    val viewModel = viewModel()

    viewModel.open(EVENT.id)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(state.isOpen)
    assertFalse(state.isLoading)
    assertEquals(ChangeShiftsError.LOAD_FAILED, state.error)
    assertFalse(state.canSave)
  }

  @Test
  fun close_dropsTheChanges() = runTest {
    val viewModel = viewModel()
    viewModel.open(EVENT.id)
    advanceUntilIdle()
    viewModel.onShiftPicked(saturday12.id)

    viewModel.close()
    assertFalse(viewModel.uiState.value.isOpen)
    // Once closed, there is nothing left to save.
    viewModel.save()
    advanceUntilIdle()

    assertFalse(viewModel.uiState.value.isOpen)
    assertEquals(listOf(friday18.id, saturday10.id), savedRequest().shiftIds)
  }

  @Test
  fun close_whileLoading_stopsTheLoadWithoutAnError() = runTest {
    val answer = CompletableDeferred<Unit>()
    val slow =
        object : ShiftRepository by shifts {
          override suspend fun getShiftSlots(eventId: String): List<ShiftSlot> {
            answer.await()
            return shifts.getShiftSlots(eventId)
          }
        }
    val viewModel = viewModel(shifts = slow)
    viewModel.open(EVENT.id)
    advanceUntilIdle()

    viewModel.close()
    answer.complete(Unit)
    advanceUntilIdle()

    assertEquals(ChangeShiftsUiState(), viewModel.uiState.value)
  }

  @Test
  fun close_whileSaving_isIgnoredUntilTheAnswer() = runTest {
    val answer = CompletableDeferred<Unit>()
    val slow =
        object : MembershipRequestRepository by requests {
          override suspend fun updateShifts(
              eventId: String,
              userId: String,
              shiftIds: List<String>,
              availability: List<AvailabilitySlot>,
          ) {
            answer.await()
            requests.updateShifts(eventId, userId, shiftIds, availability)
          }
        }
    val viewModel = viewModel(slow)
    viewModel.open(EVENT.id)
    advanceUntilIdle()
    viewModel.onShiftPicked(saturday12.id)
    viewModel.save()
    advanceUntilIdle()

    viewModel.close()
    viewModel.open("other-event")
    viewModel.onShiftPicked(friday18.id)
    assertTrue(viewModel.uiState.value.isSaving)
    assertEquals(EVENT.id, viewModel.uiState.value.eventId)
    assertTrue(friday18.id in viewModel.uiState.value.shiftPicking.pickedShiftIds)

    answer.complete(Unit)
    advanceUntilIdle()
    assertFalse(viewModel.uiState.value.isOpen)
    assertEquals(listOf(friday18.id, saturday10.id, saturday12.id), savedRequest().shiftIds)
  }

  @Test
  fun open_ofAnEventThatIsGone_saysTheShiftsCanNoLongerChange() = runTest {
    val viewModel = viewModel()

    viewModel.open("deleted-event")
    advanceUntilIdle()

    assertEquals(ChangeShiftsError.NO_LONGER_PENDING, viewModel.uiState.value.error)
    assertFalse(viewModel.uiState.value.canSave)
  }

  @Test
  fun open_withoutASignedInUser_cannotLoad() = runTest {
    userId = null
    val viewModel = viewModel()

    viewModel.open(EVENT.id)
    advanceUntilIdle()

    assertEquals(ChangeShiftsError.LOAD_FAILED, viewModel.uiState.value.error)
  }

  @Test
  fun save_onceSignedOut_keepsTheSheetWithAMessage() = runTest {
    val viewModel = viewModel()
    viewModel.open(EVENT.id)
    advanceUntilIdle()
    userId = null

    viewModel.save()
    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.isOpen)
    assertFalse(viewModel.uiState.value.isSaving)
    // Trying again cannot work: the volunteer has to sign in again.
    assertEquals(ChangeShiftsError.LOAD_FAILED, viewModel.uiState.value.error)
  }

  @Test
  fun factory_createsAViewModelOnTheRealClock() = runTest {
    val viewModel =
        ChangeShiftsViewModel.factory(events, requests, shifts) { UID }
            .create(ChangeShiftsViewModel::class.java, CreationExtras.Empty)

    viewModel.open(EVENT.id)
    advanceUntilIdle()

    // The event is over on the real clock.
    assertEquals(ChangeShiftsError.EVENT_ENDED, viewModel.uiState.value.error)
  }

  private fun shift(startAt: String): Shift {
    val start = Instant.parse(startAt)
    return Shift(
        eventId = EVENT.id,
        startAt = start,
        endAt = start.plusSeconds(7_200),
        createdAt = NOW,
    )
  }

  private fun request(vararg picked: Shift) =
      MembershipRequest(
          userId = UID,
          teamId = "team-a",
          availability = picked.map { AvailabilitySlot(it.startAt, it.endAt) },
          shiftIds = picked.map(Shift::id),
          createdAt = NOW,
      )

  private companion object {
    const val UID = "volunteer-1"
    val NOW: Instant = Instant.parse("2026-06-01T10:00:00Z")
    val EVENT =
        Event(
            id = "summer",
            organizerId = "organizer-1",
            title = "Summer Festival",
            description = "A festival by the lake.",
            type = EventType.MUSIC,
            startAt = Instant.parse("2026-06-19T15:00:00Z"),
            endAt = Instant.parse("2026-06-21T11:00:00Z"),
            location = EventLocation("Lakeside Park"),
            createdAt = NOW,
        )
  }
}
