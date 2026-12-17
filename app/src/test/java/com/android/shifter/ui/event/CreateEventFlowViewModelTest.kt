// Co-authored-by: OpenAI Codex (GPT-6) <codex@openai.com>
// Co-authored-by: Codex <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.event.CoverPhotoCompressor
import com.swent.shifter.model.event.EventRepositoryException
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.FakeEventCoverRepository
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.model.network.Connectivity
import com.swent.shifter.model.shift.FakeShiftRepository
import com.swent.shifter.model.shift.slotOf
import com.swent.shifter.ui.team.TeamFormError
import com.swent.shifter.ui.team.TeamIcon
import com.swent.shifter.utils.MainDispatcherRule
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CreateEventFlowViewModelTest {

  @get:Rule val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

  /** 1 June 2027, 12:00 in Zurich. */
  private val clock = Clock.fixed(Instant.parse("2027-06-01T10:00:00Z"), ZoneId.of("Europe/Zurich"))

  private val repository = FakeEventRepository()
  private val shiftRepository = FakeShiftRepository()
  private val savedState = SavedStateHandle()
  private val coverPhotos =
      object : CoverPhotoCompressor {
        override suspend fun compress(photoUri: String) = byteArrayOf(1)

        override fun keep(photoUri: String) = Unit

        override fun release(photoUri: String) = Unit
      }
  private val form =
      CreateEventViewModel(
          repository,
          FakeEventCoverRepository(),
          coverPhotos,
          { "organizer-1" },
          clock,
          savedState,
      )
  private var disconnected = false

  // Built in the test, once the rule made the test dispatcher the main one: the flow follows the
  // form from its init, in a scope bound to the main dispatcher of that moment.
  private val flow by lazy {
    CreateEventFlowViewModel(
        form,
        shiftRepository,
        savedState,
        Connectivity { disconnected },
        clock,
    )
  }

  private val step
    get() = flow.step.value

  private val errors
    get() = form.uiState.value.errors

  private val teams
    get() = flow.teams.value

  private val shifts
    get() = flow.shifts.value

  private fun fillDetails() {
    form.onTitleChange("Paléo Festival")
    form.onTypeChange(EventType.MUSIC)
    form.onDescriptionChange("Open-air music festival")
  }

  private fun fillDates() {
    form.onStartDateChange(LocalDate.of(2027, 7, 21))
    form.onStartTimeChange(LocalTime.of(14, 0))
    form.onEndDateChange(LocalDate.of(2027, 7, 26))
    form.onEndTimeChange(LocalTime.of(23, 30))
  }

  /** Fills the team form open with a valid team called [name]. */
  private fun fillTeam(name: String = "Logistics") {
    flow.onTeamNameChange(name)
    flow.onTeamIconChange(TeamIcon.TRUCK.id)
    flow.onTeamDescriptionChange("Set up the site")
  }

  /** Fills the steps up to the dates and opens Teams. */
  private fun reachTeams() {
    fillDetails()
    flow.next()
    form.onAddressChange("Nyon")
    flow.next()
    fillDates()
    flow.next()
  }

  /** Fills the steps up to Teams, with one team, and goes to Shift selection. */
  private fun reachShifts() {
    reachTeams()
    fillTeam()
    flow.next()
  }

  /** Fills every step, opening [FIRST_DAY_16] and [LAST_DAY_22], and goes to Review. */
  private fun reachReview() {
    reachShifts()
    flow.toggleSlot(FIRST_DAY_16)
    flow.toggleSlot(LAST_DAY_22)
    flow.next()
  }

  @Test
  fun start_isOnTheDetailsWithNoError() {
    assertEquals(CreateEventStep.DETAILS, step)
    assertTrue(errors.isEmpty())
  }

  @Test
  fun next_withEmptyDetails_staysAndShowsOnlyTheirErrors() {
    flow.next()

    assertEquals(CreateEventStep.DETAILS, step)
    assertEquals(
        setOf(
            EventFormError.TITLE_EMPTY,
            EventFormError.TYPE_MISSING,
            EventFormError.DESCRIPTION_EMPTY,
        ),
        errors,
    )
  }

  @Test
  fun next_withValidDetails_goesToTheLocation() {
    fillDetails()

    flow.next()

    assertEquals(CreateEventStep.LOCATION, step)
    assertTrue(errors.isEmpty())
  }

  @Test
  fun next_withoutAddress_staysOnTheLocationWithItsError() {
    fillDetails()
    flow.next()

    flow.next()

    assertEquals(CreateEventStep.LOCATION, step)
    assertEquals(setOf(EventFormError.ADDRESS_EMPTY), errors)
  }

  @Test
  fun next_withInvalidDates_staysOnTheDatesWithTheirErrors() {
    fillDetails()
    flow.next()
    form.onAddressChange("Nyon")
    flow.next()
    form.onStartDateChange(LocalDate.of(2027, 6, 1))
    form.onStartTimeChange(LocalTime.of(12, 0))
    form.onEndDateChange(LocalDate.of(2027, 6, 1))
    form.onEndTimeChange(LocalTime.of(11, 0))

    flow.next()

    assertEquals(CreateEventStep.DATES, step)
    assertEquals(
        setOf(EventFormError.START_IN_PAST, EventFormError.END_NOT_AFTER_START),
        errors,
    )
  }

  @Test
  fun next_withValidDates_opensTheTeamsOnAnEmptyForm() {
    reachTeams()

    assertEquals(CreateEventStep.TEAMS, step)
    assertTrue(teams.teams.isEmpty())
    assertEquals("", teams.form?.name)
  }

  @Test
  fun next_onTheTeamsWithoutTeam_dropsTheEmptyFormAndGoesToTheShifts() {
    reachTeams()

    flow.next()

    // A team is optional: volunteers then apply without one (#1083).
    assertEquals(CreateEventStep.SHIFTS, step)
    assertTrue(teams.teams.isEmpty())
    assertNull(teams.form)
  }

  fun next_withValidDates_goesToTheShiftsOverTheEventsDays() {
    reachShifts()

    assertEquals(CreateEventStep.SHIFTS, step)
    assertEquals((21..26).map { LocalDate.of(2027, 7, it) }, shifts.days)
    assertEquals(
        Instant.parse("2027-07-21T12:00:00Z")..Instant.parse("2027-07-26T21:30:00Z"),
        shifts.period,
    )
  }

  @Test
  fun toggleSlot_opensThenClosesTheSlotWithoutWriting() {
    reachShifts()

    flow.toggleSlot(FIRST_DAY_16)
    assertEquals(setOf(FIRST_DAY_16), shifts.slots)

    flow.toggleSlot(FIRST_DAY_16)
    assertTrue(shifts.slots.isEmpty())
    assertTrue(shiftRepository.shifts.isEmpty())
  }

  @Test
  fun toggleSlot_outsideTheEvent_isIgnored() {
    reachShifts()

    flow.toggleSlot(slotOf(LocalDate.of(2027, 7, 21), 10, ZURICH))

    assertTrue(shifts.slots.isEmpty())
  }

  @Test
  fun toggleSlot_beforeTheDatesSayAPeriod_isIgnored() {
    flow.toggleSlot(FIRST_DAY_16)

    assertTrue(shifts.slots.isEmpty())
  }

  @Test
  fun next_withNoSlotOpen_staysAndSaysWhy() {
    reachShifts()

    flow.next()

    assertEquals(CreateEventStep.SHIFTS, step)
    assertTrue(shifts.missing)
    flow.toggleSlot(FIRST_DAY_16)
    assertFalse(shifts.missing)
  }

  @Test
  fun next_withATeamAndASlot_goesToTheReviewWithoutWriting() {
    reachReview()

    assertEquals(CreateEventStep.REVIEW, step)
    assertEquals(listOf("Logistics"), teams.teams.map { it.name })
    assertNull(teams.form)
    assertEquals(2, shifts.slotDays)
    assertEquals(4L, shifts.openHours)
    assertTrue(repository.events.isEmpty())
    assertEquals(0, repository.createCalls)
    assertTrue(shiftRepository.shifts.isEmpty())
  }

  @Test
  fun next_withAnInvalidFormOpen_staysWithItsErrors() {
    reachTeams()
    flow.onTeamNameChange("Logistics")

    flow.next()

    assertEquals(CreateEventStep.TEAMS, step)
    assertEquals(
        setOf(TeamFormError.ICON_MISSING, TeamFormError.DESCRIPTION_EMPTY),
        teams.form?.errors,
    )
    assertEquals(1, teams.form?.rejectedSubmissions)
  }

  @Test
  fun next_withAnEmptyFormUnderATeam_closesItAndGoesOn() {
    reachTeams()
    fillTeam()
    flow.saveTeam()
    flow.addTeam()

    flow.next()

    assertEquals(CreateEventStep.SHIFTS, step)
    assertNull(teams.form)
    assertEquals(1, teams.teams.size)
  }

  @Test
  fun saveTeam_trimsItAndClosesTheForm() {
    reachTeams()
    flow.onTeamNameChange("  Bar ")
    flow.onTeamIconChange(TeamIcon.WINE.id)
    flow.onTeamDescriptionChange(" Drinks ")

    assertTrue(flow.saveTeam())

    val team = teams.teams.single()
    assertEquals("Bar" to "Drinks", team.name to team.description)
    assertEquals(TeamIcon.WINE.id, team.icon)
    assertEquals(clock.instant(), team.createdAt)
    assertNull(teams.form)
  }

  @Test
  fun teamFormErrors_followEveryEditOnceSaveWasTried() {
    reachTeams()
    assertFalse(flow.saveTeam())

    flow.onTeamNameChange("Bar")

    assertEquals(
        setOf(TeamFormError.ICON_MISSING, TeamFormError.DESCRIPTION_EMPTY),
        teams.form?.errors,
    )
  }

  @Test
  fun editTeam_changesItInPlace() {
    reachTeams()
    fillTeam("Bar")
    flow.saveTeam()
    flow.addTeam()
    fillTeam("Logistics")
    flow.saveTeam()
    val bar = teams.teams.first()

    flow.editTeam(bar.id)
    assertEquals("Bar", teams.form?.name)
    flow.onTeamNameChange("Kitchen")
    flow.saveTeam()

    assertEquals(listOf("Kitchen", "Logistics"), teams.teams.map { it.name })
    assertEquals(bar.id, teams.teams.first().id)
  }

  @Test
  fun cancelTeam_leavesTheTeamEditedAsItWas() {
    reachTeams()
    fillTeam()
    flow.saveTeam()
    flow.editTeam(teams.teams.single().id)
    flow.onTeamNameChange("Kitchen")

    flow.cancelTeam()

    assertEquals("Logistics", teams.teams.single().name)
    assertNull(teams.form)
  }

  @Test
  fun addOrEditTeam_whileAFormIsOpen_isIgnored() {
    reachTeams()
    fillTeam()
    flow.saveTeam()
    flow.addTeam()
    flow.onTeamNameChange("Bar")

    flow.addTeam()
    flow.editTeam(teams.teams.single().id)

    assertEquals("Bar", teams.form?.name)
    assertNull(teams.editingTeamId)
  }

  @Test
  fun deleteTeam_takesItOutAndClosesItsForm() {
    reachTeams()
    fillTeam()
    flow.saveTeam()
    val team = teams.teams.single()
    flow.editTeam(team.id)

    flow.deleteTeam(team.id)

    assertTrue(teams.teams.isEmpty())
    assertNull(teams.form)
  }

  @Test
  fun deleteTeam_keepsTheFormOfAnotherTeam() {
    reachTeams()
    fillTeam("Bar")
    flow.saveTeam()
    flow.addTeam()
    fillTeam("Logistics")
    flow.saveTeam()
    flow.editTeam(teams.teams.last().id)

    flow.deleteTeam(teams.teams.first().id)

    assertEquals(listOf("Logistics"), teams.teams.map { it.name })
    assertEquals("Logistics", teams.form?.name)
  }

  @Test
  fun movingTheDates_dropsTheSlotsOutsideThem() = runTest {
    reachReview()

    form.onEndDateChange(LocalDate.of(2027, 7, 25))
    advanceUntilIdle()

    assertEquals(setOf(FIRST_DAY_16), shifts.slots)
    assertEquals(1, shifts.slotDays)
    assertEquals((21..25).map { LocalDate.of(2027, 7, it) }, shifts.days)
  }

  @Test
  fun datesHalfwayChanged_keepTheSlots() = runTest {
    reachReview()

    form.onEndDateChange(LocalDate.of(2027, 7, 20))
    advanceUntilIdle()

    assertNull(shifts.period)
    assertEquals(setOf(FIRST_DAY_16, LAST_DAY_22), shifts.slots)
  }

  @Test
  fun create_withEverySlotDropped_opensTheShiftsWithoutWriting() {
    reachReview()
    flow.edit(CreateEventStep.DATES)
    form.onStartDateChange(LocalDate.of(2027, 7, 27))
    form.onStartTimeChange(LocalTime.of(10, 0))
    form.onEndDateChange(LocalDate.of(2027, 7, 27))
    form.onEndTimeChange(LocalTime.of(12, 0))

    flow.retry()

    assertEquals(CreateEventStep.SHIFTS, step)
    assertTrue(shifts.missing)
    assertTrue(repository.events.isEmpty())
  }

  @Test
  fun create_opensTheSlotsOnceTheEventExists() = runTest {
    reachReview()

    flow.next()
    advanceUntilIdle()

    val created = checkNotNull(form.uiState.value.createdEvent)
    assertEquals(listOf(FIRST_DAY_16, LAST_DAY_22), shiftRepository.shifts.map { it.slot })
    assertTrue(shiftRepository.shifts.all { it.eventId == created.id })
    assertEquals(created, shifts.readyEvent)
    assertFalse(shifts.isOpening)
  }

  @Test
  fun create_beforeTheSlotsAreOpen_isNotReady() = runTest {
    reachReview()

    flow.next()

    assertNull(shifts.readyEvent)
  }

  @Test
  fun openingFailing_offline_saysItAndKeepsTheEvent() = runTest {
    shiftRepository.offline = true
    reachReview()

    flow.next()
    advanceUntilIdle()

    assertEquals(SlotsOpenError.OFFLINE, shifts.openError)
    assertEquals(1, repository.events.size)
    assertNull(shifts.readyEvent)
  }

  @Test
  fun openingFailing_otherwise_saysItFailed() = runTest {
    shiftRepository.failure = IllegalStateException("refused")
    reachReview()

    flow.next()
    advanceUntilIdle()

    assertEquals(SlotsOpenError.FAILED, shifts.openError)
  }

  @Test
  fun openingFailing_nextTriesTheSlotsAgainOnTheSameEvent() = runTest {
    shiftRepository.offline = true
    reachReview()
    flow.next()
    advanceUntilIdle()

    shiftRepository.offline = false
    flow.next()
    advanceUntilIdle()

    val created = checkNotNull(form.uiState.value.createdEvent)
    assertEquals(1, repository.events.size)
    assertEquals(2, shiftRepository.shifts.size)
    assertNull(shifts.openError)
    assertEquals(created, shifts.readyEvent)
  }

  @Test
  fun openingFailing_afterARetryFromAnotherStep_opensTheReview() = runTest {
    repository.failure = IllegalStateException("server down")
    shiftRepository.offline = true
    reachReview()
    flow.next()
    advanceUntilIdle()
    flow.edit(CreateEventStep.DETAILS)

    repository.failure = null
    flow.retry()
    advanceUntilIdle()

    assertEquals(SlotsOpenError.OFFLINE, shifts.openError)
    assertEquals(CreateEventStep.REVIEW, step)
  }

  @Test
  fun movingTheDates_onceCreated_keepsTheSlotsToOpen() = runTest {
    shiftRepository.offline = true
    reachReview()
    flow.next()
    advanceUntilIdle()

    // The dates are still editable on the step the Retry of a failed save was tapped on.
    form.onEndDateChange(LocalDate.of(2027, 7, 21))
    advanceUntilIdle()
    shiftRepository.offline = false
    flow.next()
    advanceUntilIdle()

    assertEquals(setOf(FIRST_DAY_16, LAST_DAY_22), shifts.slots)
    assertEquals(2, shiftRepository.shifts.size)
    assertEquals(form.uiState.value.createdEvent, shifts.readyEvent)
  }

  @Test
  fun openingFailing_skipGoesOnWithoutTheSlots() = runTest {
    shiftRepository.offline = true
    reachReview()
    flow.next()
    advanceUntilIdle()

    flow.skipSlots()

    assertEquals(form.uiState.value.createdEvent, shifts.readyEvent)
    assertNull(shifts.openError)
    assertTrue(shiftRepository.shifts.isEmpty())
  }

  @Test
  fun skipSlots_withoutAFailure_isIgnored() {
    reachReview()

    flow.skipSlots()

    assertNull(shifts.readyEvent)
  }

  @Test
  fun toggleSlot_onceCreated_isIgnored() = runTest {
    reachReview()
    flow.next()

    flow.toggleSlot(FIRST_DAY_16)
    advanceUntilIdle()

    assertEquals(2, shiftRepository.shifts.size)
  }

  @Test
  fun slots_areRestoredFromTheSavedState() {
    reachReview()

    val restored = CreateEventFlowViewModel(form, shiftRepository, savedState)

    assertEquals(setOf(FIRST_DAY_16, LAST_DAY_22), restored.shifts.value.slots)
    assertEquals(2, restored.shifts.value.slotDays)
  }

  @Test
  fun checkedField_errorFollowsEveryEdit() {
    flow.next()

    form.onTitleChange("Paléo Festival")

    assertFalse(EventFormError.TITLE_EMPTY in errors)
    assertTrue(EventFormError.TYPE_MISSING in errors)
  }

  @Test
  fun back_returnsToThePreviousStepKeepingTheFields() {
    fillDetails()
    flow.next()
    form.onAddressChange("Nyon")

    flow.back()

    assertEquals(CreateEventStep.DETAILS, step)
    assertEquals("Paléo Festival", form.uiState.value.title)
    assertEquals("Nyon", form.uiState.value.address)
  }

  @Test
  fun back_onTheFirstStep_staysThere() {
    flow.back()

    assertEquals(CreateEventStep.DETAILS, step)
  }

  @Test
  fun edit_fromTheReview_opensTheStepItNames() {
    reachReview()

    flow.edit(CreateEventStep.LOCATION)

    assertEquals(CreateEventStep.LOCATION, step)
  }

  @Test
  fun edit_fromAnotherStep_isIgnored() {
    fillDetails()
    flow.next()

    flow.edit(CreateEventStep.DATES)

    assertEquals(CreateEventStep.LOCATION, step)
  }

  @Test
  fun create_onTheReview_writesTheEventWithItsTeamsAtOnce() = runTest {
    reachReview()

    flow.next()
    advanceUntilIdle()

    val created = repository.events.single()
    assertEquals(1, repository.createCalls)
    assertEquals(created.joinCode, form.uiState.value.createdEvent?.joinCode)
    assertEquals("Paléo Festival", created.title)
    assertEquals("Nyon", created.location.address)
    val team = checkNotNull(repository.teams[created.id]).single()
    assertEquals("Logistics" to created.id, team.name to team.eventId)
    assertEquals(teams.teams.single().id, team.id)
  }

  @Test
  fun create_failing_writesNeitherTheEventNorItsTeamsAndKeepsTheDraft() = runTest {
    reachReview()
    val draft = teams.teams
    repository.failure = IllegalStateException("server down")

    flow.next()
    advanceUntilIdle()

    assertTrue(repository.events.isEmpty())
    assertTrue(repository.teams.isEmpty())
    assertTrue(checkNotNull(form.uiState.value.saveFailure).retryable)
    assertEquals(CreateEventStep.REVIEW, step)
    assertEquals(draft, teams.teams)
    assertEquals(setOf(FIRST_DAY_16, LAST_DAY_22), shifts.slots)
    assertTrue(shiftRepository.shifts.isEmpty())
  }

  @Test
  fun create_offline_writesNothingAndSaysItNeedsAConnection() = runTest {
    reachReview()
    disconnected = true
    repository.failure = EventRepositoryException.Unavailable()

    flow.next()
    advanceUntilIdle()

    assertTrue(flow.offline.value)
    assertTrue(form.uiState.value.offline)
    assertTrue(repository.events.isEmpty())
    assertTrue(repository.teams.isEmpty())
    assertEquals(1, teams.teams.size)
  }

  @Test
  fun retry_afterReconnecting_clearsOfflineAndCreatesTheDraftOnce() = runTest {
    reachReview()
    disconnected = true
    repository.failure = EventRepositoryException.Unavailable()
    flow.next()
    advanceUntilIdle()
    assertTrue(flow.offline.value)

    disconnected = false
    repository.failure = null
    flow.retry()
    advanceUntilIdle()

    assertFalse(flow.offline.value)
    assertFalse(form.uiState.value.offline)
    assertEquals(repository.events.single().id, shifts.readyEvent?.id)
  }

  @Test
  fun retry_afterAFailure_writesTheTeamsAsTheyWereChanged() = runTest {
    reachReview()
    repository.failure = IllegalStateException("server down")
    flow.next()
    advanceUntilIdle()
    val teamId = teams.teams.single().id
    flow.edit(CreateEventStep.TEAMS)
    flow.editTeam(teamId)
    flow.onTeamNameChange("Bar")
    flow.saveTeam()

    repository.failure = null
    flow.retry()
    advanceUntilIdle()

    val created = repository.events.single()
    val written = checkNotNull(repository.teams[created.id]).single()
    assertEquals(teamId to "Bar", written.id to written.name)
    assertEquals(created.id, shifts.readyEvent?.id)
  }

  @Test
  fun retry_afterAnUnconfirmedSave_writesTheSameTeamsInTheSamePlace() = runTest {
    reachReview()
    repository.unconfirmedWrites = true
    flow.next()
    advanceUntilIdle()
    assertTrue(form.uiState.value.saveUnconfirmed)

    repository.unconfirmedWrites = false
    flow.retry()
    advanceUntilIdle()

    val created = repository.events.single()
    assertEquals(teams.teams.map { it.id }, repository.teams[created.id]?.map { it.id })
    assertEquals(created.id, shifts.readyEvent?.id)
  }

  @Test
  fun deleteTeam_afterAnUnconfirmedSave_isIgnored() = runTest {
    reachReview()
    repository.unconfirmedWrites = true
    flow.next()
    advanceUntilIdle()
    val team = teams.teams.single()

    flow.edit(CreateEventStep.TEAMS)
    flow.deleteTeam(team.id)

    // The event may exist with the team: the retry writes it again rather than leave it behind.
    assertEquals(listOf(team), teams.teams)
  }

  @Test
  fun deleteTeam_afterAnUnconfirmedSaveThenAFailedRetry_isStillIgnored() = runTest {
    reachReview()
    repository.unconfirmedWrites = true
    flow.next()
    advanceUntilIdle()
    repository.unconfirmedWrites = false
    repository.failure = EventRepositoryException.Unavailable()
    flow.retry()
    advanceUntilIdle()
    assertFalse(form.uiState.value.saveUnconfirmed)
    val team = teams.teams.single()

    flow.edit(CreateEventStep.TEAMS)
    flow.deleteTeam(team.id)

    assertEquals(listOf(team), teams.teams)
  }

  @Test
  fun mayBeWritten_isRestoredFromTheSavedState() = runTest {
    reachReview()
    repository.unconfirmedWrites = true
    flow.next()
    advanceUntilIdle()

    val restored =
        CreateEventViewModel(
            repository,
            FakeEventCoverRepository(),
            coverPhotos,
            { "organizer-1" },
            clock,
            savedState,
        )

    assertTrue(restored.uiState.value.mayBeWritten)
  }

  @Test
  fun create_withoutATeam_writesTheEventAloneAndEnds() = runTest {
    reachTeams()
    flow.next()
    flow.toggleSlot(FIRST_DAY_16)
    flow.next()

    flow.next()
    advanceUntilIdle()

    val created = checkNotNull(form.uiState.value.createdEvent)
    assertEquals(listOf(created.id), repository.events.map { it.id })
    assertEquals(emptyList<Any>(), repository.teams[created.id])
    assertEquals(created, shifts.readyEvent)
  }

  @Test
  fun createdEvent_restoredAfterAndroidStoppedTheApp_opensItsSlots() = runTest {
    reachReview()
    shiftRepository.offline = true
    flow.next()
    advanceUntilIdle()
    assertNotNull(shifts.openError)

    // Android stops the app: the form and the flow come back from the same handle.
    shiftRepository.offline = false
    val restoredForm =
        CreateEventViewModel(
            repository,
            FakeEventCoverRepository(),
            coverPhotos,
            { "organizer-1" },
            clock,
            savedState,
        )
    val restored = CreateEventFlowViewModel(restoredForm, shiftRepository, savedState)
    advanceUntilIdle()

    assertEquals(1, repository.createCalls)
    assertEquals(2, shiftRepository.shifts.size)
    assertEquals(restoredForm.uiState.value.createdEvent, restored.shifts.value.readyEvent)
  }

  @Test
  fun addTeam_onceTheDraftIsFull_isIgnored() {
    reachTeams()
    repeat(CreateEventTeamsUiState.MAX_NEW_TEAMS) {
      fillTeam("Team $it")
      flow.saveTeam()
      flow.addTeam()
    }

    assertTrue(teams.isFull)
    assertNull(teams.form)
    assertEquals(CreateEventTeamsUiState.MAX_NEW_TEAMS, teams.teams.size)
  }

  @Test
  fun next_afterReconnecting_clearsTheOfflineNotice() {
    disconnected = true
    assertTrue(flow.offline.value)
    fillDetails()
    disconnected = false

    flow.next()

    assertFalse(flow.offline.value)
  }

  @Test
  fun next_afterDisconnecting_reportsOfflineUntilReconnectedOnBack() {
    assertFalse(flow.offline.value)
    fillDetails()
    disconnected = true
    flow.next()
    assertTrue(flow.offline.value)

    disconnected = false
    flow.back()
    assertFalse(flow.offline.value)
  }

  @Test
  fun edit_afterDisconnecting_refreshesConnectivity() {
    reachReview()
    disconnected = true
    flow.edit(CreateEventStep.DETAILS)
    assertTrue(flow.offline.value)
  }

  @Test
  fun closeTeamForm_dropsAnEmptyNewTeamAndKeepsAFilledOne() {
    reachTeams()
    fillTeam()
    flow.saveTeam()
    flow.addTeam()

    assertTrue(flow.closeTeamForm())
    assertNull(teams.form)

    flow.addTeam()
    fillTeam("Bar")
    assertTrue(flow.closeTeamForm())
    assertEquals(listOf("Logistics", "Bar"), teams.teams.map { it.name })
  }

  @Test
  fun closeTeamForm_withAnInvalidEdit_keepsItOpenWithItsErrors() {
    reachTeams()
    fillTeam()
    flow.saveTeam()
    flow.editTeam(teams.teams.single().id)
    flow.onTeamNameChange(" ")

    assertFalse(flow.closeTeamForm())

    assertEquals(setOf(TeamFormError.NAME_EMPTY), teams.form?.errors)
  }

  @Test
  fun teams_onceTheEventExists_canNoLongerChange() = runTest {
    reachReview()
    flow.next()
    advanceUntilIdle()
    val written = teams.teams

    flow.edit(CreateEventStep.TEAMS)
    flow.addTeam()
    flow.onTeamNameChange("Bar")
    flow.cancelTeam()
    flow.deleteTeam(written.single().id)
    flow.next()
    advanceUntilIdle()

    assertEquals(CreateEventStep.REVIEW, step)
    assertEquals(written, teams.teams)
    assertNull(teams.form)
    assertEquals(1, repository.createCalls)
  }

  @Test
  fun create_whileSaving_ignoresTheSteps() = runTest {
    reachReview()
    flow.next()

    flow.back()
    flow.edit(CreateEventStep.DETAILS)
    flow.next()

    assertEquals(CreateEventStep.REVIEW, step)
    advanceUntilIdle()
    assertEquals(1, repository.createCalls)
  }

  @Test
  fun retry_afterAFailedSave_createsTheEventFromAnotherStep() = runTest {
    repository.failure = IllegalStateException("server down")
    reachReview()
    flow.next()
    advanceUntilIdle()
    assertNotNull(form.uiState.value.saveFailure)
    flow.edit(CreateEventStep.DETAILS)
    form.onTitleChange("Paléo")

    repository.failure = null
    flow.retry()
    advanceUntilIdle()

    assertEquals(CreateEventStep.DETAILS, step)
    assertEquals(listOf("Paléo"), repository.events.map { it.title })
  }

  @Test
  fun retry_whileSaving_isIgnored() = runTest {
    reachReview()
    flow.next()

    flow.retry()
    advanceUntilIdle()

    assertEquals(1, repository.createCalls)
  }

  @Test
  fun create_withAFieldInvalidSinceItsStep_opensThatStepWithItsError() {
    reachReview()
    // A field emptied behind the flow's back, as a stale value restored would be.
    form.onTitleChange(" ")

    flow.next()

    assertEquals(CreateEventStep.DETAILS, step)
    assertEquals(setOf(EventFormError.TITLE_EMPTY), errors)
    assertTrue(repository.events.isEmpty())
  }

  @Test
  fun create_withAnEndBeforeTheStart_opensTheDates() {
    reachReview()
    form.onEndDateChange(LocalDate.of(2027, 7, 20))

    flow.next()

    assertEquals(CreateEventStep.DATES, step)
    assertEquals(setOf(EventFormError.END_NOT_AFTER_START), errors)
  }

  @Test
  fun stepAndTeams_areRestoredFromTheSavedState() {
    reachReview()

    val restored = CreateEventFlowViewModel(form, shiftRepository, savedState, clock = clock)

    assertEquals(CreateEventStep.REVIEW, restored.step.value)
    assertEquals(teams.teams, restored.teams.value.teams)
    assertNull(restored.teams.value.form)
  }

  @Test
  fun step_unknownInTheSavedState_isTheFirst() {
    val restored =
        CreateEventFlowViewModel(
            form,
            shiftRepository,
            SavedStateHandle(mapOf("createEvent.step" to "X")),
        )

    assertEquals(CreateEventStep.DETAILS, restored.step.value)
  }

  @Test
  fun teams_notMatchingUpInTheSavedState_areNone() {
    val saved =
        SavedStateHandle(
            mapOf(
                "createEvent.teamIds" to arrayListOf("a", "b"),
                "createEvent.teamNames" to arrayListOf("Bar"),
            )
        )

    val restored = CreateEventFlowViewModel(form, shiftRepository, saved)

    assertTrue(restored.teams.value.teams.isEmpty())
    assertNotNull(restored.teams.value.form)
  }

  @Test
  fun factory_buildsTheFlowOverTheForm() {
    val built =
        CreateEventFlowViewModel.factory(form, shiftRepository, savedState, Connectivity.UNKNOWN)
            .create(CreateEventFlowViewModel::class.java, CreationExtras.Empty)

    assertEquals(CreateEventStep.DETAILS, built.step.value)
  }

  private companion object {
    val ZURICH: ZoneId = ZoneId.of("Europe/Zurich")

    /** 16:00 to 18:00 on the first day of the event, and 22:00 to midnight on its last. */
    val FIRST_DAY_16 = slotOf(LocalDate.of(2027, 7, 21), 16, ZURICH)
    val LAST_DAY_22 = slotOf(LocalDate.of(2027, 7, 26), 22, ZURICH)
  }
}
