// Co-authored-by: Codex <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.Saved
import com.swent.shifter.model.event.CoverPhotoCompressor
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.event.FakeEventCoverRepository
import com.swent.shifter.model.event.FakeEventRepository
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import com.swent.shifter.ui.team.TeamFormError
import com.swent.shifter.ui.team.TeamIcon
import com.swent.shifter.utils.MainDispatcherRule
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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
  private val teamRepository = FakeTeamRepository()

  /** The name of the team whose writing fails, while the others are written. */
  private var failingTeam: String? = null

  /** When set, every team writing waits for it. */
  private var teamGate: CompletableDeferred<Unit>? = null

  /** How many team writings were asked for. */
  private var teamWrites = 0
  private val teamsOfTheFlow =
      object : TeamRepository by teamRepository {
        override suspend fun createTeam(team: Team): Saved<Team> {
          teamWrites++
          teamGate?.await()
          if (team.name == failingTeam) throw IllegalStateException("server down")
          return teamRepository.createTeam(team)
        }
      }
  // Built in the test, once the rule made the test dispatcher the main one: the flow follows the
  // form from its init, in a scope bound to the main dispatcher of that moment.
  private val flow by lazy { CreateEventFlowViewModel(form, teamsOfTheFlow, savedState, clock) }

  private val step
    get() = flow.step.value

  private val errors
    get() = form.uiState.value.errors

  private val teams
    get() = flow.teams.value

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

  /** Fills every step, with one team, and goes to Review. */
  private fun reachReview() {
    reachTeams()
    fillTeam()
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
  fun next_onTheTeamsWithoutTeam_staysAndSaysWhy() {
    reachTeams()

    flow.next()

    assertEquals(CreateEventStep.TEAMS, step)
    assertTrue(teams.missing)
    // The form is untouched: its own errors would not say a team is missing.
    assertTrue(teams.form?.errors.orEmpty().isEmpty())
  }

  @Test
  fun next_withAFilledForm_keepsItsTeamAndGoesToTheReviewWithoutWriting() {
    reachReview()

    assertEquals(CreateEventStep.REVIEW, step)
    assertEquals(listOf("Logistics"), teams.teams.map { it.name })
    assertNull(teams.form)
    assertTrue(repository.events.isEmpty())
    assertTrue(teamRepository.teams.isEmpty())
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
    // The form's own errors say what is wrong.
    assertFalse(teams.missing)
  }

  @Test
  fun next_withAnEmptyFormUnderATeam_closesItAndGoesOn() {
    reachTeams()
    fillTeam()
    flow.saveTeam()
    flow.addTeam()

    flow.next()

    assertEquals(CreateEventStep.REVIEW, step)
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
  fun addingATeam_takesBackWhyNextWaited() {
    reachTeams()
    flow.next()

    fillTeam()
    flow.saveTeam()

    assertFalse(teams.missing)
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
  fun create_onTheReview_writesTheEventOnceThenItsTeams() = runTest {
    reachReview()

    flow.next()
    advanceUntilIdle()

    val created = repository.events.single()
    assertEquals(created.joinCode, form.uiState.value.createdEvent?.joinCode)
    assertEquals("Paléo Festival", created.title)
    assertEquals("Nyon", created.location.address)
    val team = teamRepository.teams.single()
    assertEquals("Logistics" to created.id, team.name to team.eventId)
    assertEquals(teams.teams.single().id, team.id)
    assertEquals(created.id, teams.createdEvent?.id)
  }

  /** Creates the event with one team, its writing failing with [failure]. */
  private fun TestScope.createWithTeamsFailing(failure: Exception) {
    reachReview()
    teamRepository.failure = failure
    flow.next()
    advanceUntilIdle()
  }

  @Test
  fun create_withTheTeamsFailing_keepsTheEventAndSaysIt() = runTest {
    createWithTeamsFailing(IllegalStateException("server down"))

    assertEquals(1, repository.events.size)
    assertTrue(checkNotNull(teams.failure).retryable)
    assertNull(teams.createdEvent)
    assertFalse(teams.isCreating)
  }

  @Test
  fun create_withTheTeamsRefused_offersNoRetry() = runTest {
    createWithTeamsFailing(TeamRepositoryException.PermissionDenied())

    assertFalse(checkNotNull(teams.failure).retryable)
  }

  @Test
  fun retry_afterTheTeamsFailed_writesThemUnderTheSameEvent() = runTest {
    createWithTeamsFailing(IllegalStateException("server down"))
    flow.onTeamsErrorShown()
    assertNull(teams.failure)

    teamRepository.failure = null
    flow.retry()
    advanceUntilIdle()

    assertEquals(1, repository.events.size)
    assertEquals(repository.events.map { it.id }, listOfNotNull(teams.createdEvent?.id))
    assertEquals(listOf(repository.events.single().id), teamRepository.teams.map { it.eventId })
  }

  @Test
  fun next_onceTheEventExists_writesOnlyTheTeamsLeft() = runTest {
    reachTeams()
    fillTeam("Bar")
    flow.saveTeam()
    flow.addTeam()
    fillTeam("Logistics")
    flow.next()
    failingTeam = "Logistics"
    flow.next()
    advanceUntilIdle()
    assertNotNull(teams.failure)
    // Bar was written: renamed here, it would take its name back if written again.
    teamRepository.teams[0] = teamRepository.teams[0].copy(name = "Kept")

    failingTeam = null
    flow.next()
    advanceUntilIdle()

    assertEquals(listOf("Kept", "Logistics"), teamRepository.teams.map { it.name })
    assertNotNull(teams.createdEvent)
  }

  @Test
  fun nextOrRetry_whileTheTeamsAreWritten_writeNothingMore() = runTest {
    reachReview()
    val gate = CompletableDeferred<Unit>()
    teamGate = gate
    flow.next()
    advanceUntilIdle()
    assertTrue(teams.isCreating)

    flow.next()
    flow.retry()
    gate.complete(Unit)
    advanceUntilIdle()

    assertEquals(1, teamWrites)
    assertNotNull(teams.createdEvent)
  }

  @Test
  fun create_withNoTeamRestored_opensTheTeamsAndSaysWhy() = runTest {
    // A Review kept by an older version of the app, which had no Teams.
    val restored =
        CreateEventFlowViewModel(
            form,
            teamsOfTheFlow,
            SavedStateHandle(mapOf("createEvent.step" to "REVIEW")),
        )
    fillDetails()
    form.onAddressChange("Nyon")
    fillDates()

    restored.next()
    advanceUntilIdle()

    assertEquals(CreateEventStep.TEAMS, restored.step.value)
    assertTrue(restored.teams.value.missing)
    assertNotNull(restored.teams.value.form)
    assertTrue(repository.events.isEmpty())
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
    assertEquals(1, teamRepository.teams.size)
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
    assertEquals(1, repository.events.size)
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

    assertEquals(1, repository.events.size)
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

    val restored = CreateEventFlowViewModel(form, teamsOfTheFlow, savedState, clock)

    assertEquals(CreateEventStep.REVIEW, restored.step.value)
    assertEquals(teams.teams, restored.teams.value.teams)
    assertNull(restored.teams.value.form)
  }

  @Test
  fun step_unknownInTheSavedState_isTheFirst() {
    val restored =
        CreateEventFlowViewModel(
            form,
            teamRepository,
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

    val restored = CreateEventFlowViewModel(form, teamRepository, saved)

    assertTrue(restored.teams.value.teams.isEmpty())
    assertNotNull(restored.teams.value.form)
  }

  @Test
  fun factory_buildsTheFlowOverTheForm() {
    val built =
        CreateEventFlowViewModel.factory(form, teamRepository, savedState)
            .create(CreateEventFlowViewModel::class.java, CreationExtras.Empty)

    assertEquals(CreateEventStep.DETAILS, built.step.value)
  }
}
