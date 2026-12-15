// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.ui.team

import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.Saved
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import com.swent.shifter.model.team.TeamFieldsUpdate
import com.swent.shifter.model.team.TeamRepository
import com.swent.shifter.model.team.TeamRepositoryException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CreateTeamViewModelTest {

  /** Every failed save reported by the ViewModel edited, as the screen is told of them. */
  private val failures = mutableListOf<Unit>()

  private val dispatcher = StandardTestDispatcher()
  private val zone = ZoneId.of("Europe/Zurich")

  /** 1 June 2027, 12:00 in Zurich. */
  private val now = Instant.parse("2027-06-01T10:00:00Z")
  private val clock = Clock.fixed(now, zone)

  private val eventId = "event-1"

  private lateinit var teams: FakeTeamRepository
  private lateinit var viewModel: CreateTeamViewModel

  private val state
    get() = viewModel.uiState.value

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    teams = FakeTeamRepository()
    viewModel = CreateTeamViewModel(eventId, teams, clock, onSaveFailed = {})
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  /** Fills the three fields of the form with values that pass every rule. */
  private fun fillValidForm() {
    viewModel.onNameChange("Logistics")
    viewModel.onIconChange("box")
    viewModel.onDescriptionChange("Move the equipment around the site")
  }

  /** Submits and lets the write complete. */
  private fun TestScope.submit() {
    viewModel.createTeam()
    advanceUntilIdle()
  }

  /** A name of exactly [length] characters. */
  private fun name(length: Int) = "a".repeat(length)

  /** A description of exactly [length] characters. */
  private fun description(length: Int) = "b".repeat(length)

  @Test
  fun initialState_isAnEmptyForm() {
    assertEquals("", state.name)
    assertNull(state.icon)
    assertEquals("", state.description)
    assertEquals(emptySet<TeamFormError>(), state.errors)
    assertFalse(state.isSaving)
    assertNull(state.saveFailure)
    assertNull(state.createdTeam)
    assertFalse(state.createdTeamHandled)
    assertTrue(state.canSubmit)
  }

  @Test
  fun editsBeforeTheFirstSubmit_areNotValidated() {
    viewModel.onNameChange("Logistics")
    viewModel.onNameChange("")
    viewModel.onDescriptionChange("")

    assertEquals(emptySet<TeamFormError>(), state.errors)
  }

  @Test
  fun submit_withoutAName_reportsItUnderTheNameField() = runTest {
    viewModel.onIconChange("box")
    viewModel.onDescriptionChange("Move the equipment around the site")
    submit()

    assertEquals(TeamFormError.NAME_EMPTY, state.errorFor(TeamFormField.NAME))
    assertNull(state.errorFor(TeamFormField.ICON))
    assertNull(state.errorFor(TeamFormField.DESCRIPTION))
  }

  @Test
  fun submit_withABlankName_reportsAnEmptyName() = runTest {
    fillValidForm()
    viewModel.onNameChange("   ")
    submit()

    assertEquals(TeamFormError.NAME_EMPTY, state.errorFor(TeamFormField.NAME))
  }

  /** Nothing picked yet, so the icon is still null. */
  @Test
  fun submit_withoutAnIcon_reportsItUnderTheIconField() = runTest {
    viewModel.onNameChange("Logistics")
    viewModel.onDescriptionChange("Move the equipment around the site")
    submit()

    assertEquals(TeamFormError.ICON_MISSING, state.errorFor(TeamFormField.ICON))
    assertNull(state.errorFor(TeamFormField.NAME))
    assertNull(state.errorFor(TeamFormField.DESCRIPTION))
  }

  /** A whitespace-only identifier is invalid, even if it is not empty. */
  @Test
  fun submit_withABlankIcon_reportsItAsMissing() = runTest {
    fillValidForm()
    viewModel.onIconChange("   ")
    submit()

    assertEquals(TeamFormError.ICON_MISSING, state.errorFor(TeamFormField.ICON))
    assertEquals(emptyList<Any>(), teams.teams)
  }

  /** Padding never reaches the backend: the stored identifier has to match the catalogue. */
  @Test
  fun createTeam_persistsTheTrimmedIcon() = runTest {
    fillValidForm()
    viewModel.onIconChange("  box  ")
    submit()

    assertEquals(emptySet<TeamFormError>(), state.errors)
    assertEquals("box", teams.teams.single().icon)
  }

  @Test
  fun submit_withoutADescription_reportsItUnderTheDescriptionField() = runTest {
    viewModel.onNameChange("Logistics")
    viewModel.onIconChange("box")
    submit()

    assertEquals(TeamFormError.DESCRIPTION_EMPTY, state.errorFor(TeamFormField.DESCRIPTION))
    assertNull(state.errorFor(TeamFormField.NAME))
    assertNull(state.errorFor(TeamFormField.ICON))
  }

  @Test
  fun submit_withABlankDescription_reportsAnEmptyDescription() = runTest {
    fillValidForm()
    viewModel.onDescriptionChange("   ")
    submit()

    assertEquals(TeamFormError.DESCRIPTION_EMPTY, state.errorFor(TeamFormField.DESCRIPTION))
  }

  @Test
  fun submit_withAnEmptyForm_reportsEveryFieldAtOnce() = runTest {
    submit()

    assertEquals(
        setOf(
            TeamFormError.NAME_EMPTY,
            TeamFormError.ICON_MISSING,
            TeamFormError.DESCRIPTION_EMPTY,
        ),
        state.errors,
    )
  }

  @Test
  fun afterTheFirstSubmit_errorsFollowTheEdits() = runTest {
    submit()

    viewModel.onNameChange("Logistics")
    assertEquals(
        setOf(TeamFormError.ICON_MISSING, TeamFormError.DESCRIPTION_EMPTY),
        state.errors,
    )

    viewModel.onIconChange("welcome")
    assertEquals(setOf(TeamFormError.DESCRIPTION_EMPTY), state.errors)

    viewModel.onDescriptionChange("Greet the volunteers")
    assertEquals(emptySet<TeamFormError>(), state.errors)
  }

  @Test
  fun submit_withANameOfExactlyTheMaximum_createsTheTeam() = runTest {
    fillValidForm()
    viewModel.onNameChange(name(CreateTeamViewModel.NAME_MAX_LENGTH))
    submit()

    assertEquals(emptySet<TeamFormError>(), state.errors)
    assertEquals(CreateTeamViewModel.NAME_MAX_LENGTH, teams.teams.single().name.length)
  }

  @Test
  fun submit_withANameOneCharacterTooLong_reportsIt() = runTest {
    fillValidForm()
    viewModel.onNameChange(name(CreateTeamViewModel.NAME_MAX_LENGTH + 1))
    submit()

    assertEquals(TeamFormError.NAME_TOO_LONG, state.errorFor(TeamFormField.NAME))
    assertEquals(emptyList<Any>(), teams.teams)
  }

  @Test
  fun submit_withADescriptionOfExactlyTheMaximum_createsTheTeam() = runTest {
    fillValidForm()
    viewModel.onDescriptionChange(description(CreateTeamViewModel.DESCRIPTION_MAX_LENGTH))
    submit()

    assertEquals(emptySet<TeamFormError>(), state.errors)
    assertEquals(
        CreateTeamViewModel.DESCRIPTION_MAX_LENGTH,
        teams.teams.single().description.length,
    )
  }

  @Test
  fun submit_withADescriptionOneCharacterTooLong_reportsIt() = runTest {
    fillValidForm()
    viewModel.onDescriptionChange(description(CreateTeamViewModel.DESCRIPTION_MAX_LENGTH + 1))
    submit()

    assertEquals(TeamFormError.DESCRIPTION_TOO_LONG, state.errorFor(TeamFormField.DESCRIPTION))
    assertEquals(emptyList<Any>(), teams.teams)
  }

  /** Padding is trimmed away before the limit is applied, so it cannot push an entry over it. */
  @Test
  fun submit_withSurroundingWhitespace_doesNotCountItTowardTheLimits() = runTest {
    fillValidForm()
    viewModel.onNameChange("   " + name(CreateTeamViewModel.NAME_MAX_LENGTH) + "   ")
    viewModel.onDescriptionChange(
        "   " + description(CreateTeamViewModel.DESCRIPTION_MAX_LENGTH) + "   "
    )
    submit()

    assertEquals(emptySet<TeamFormError>(), state.errors)
    val created = teams.teams.single()
    assertEquals(name(CreateTeamViewModel.NAME_MAX_LENGTH), created.name)
    assertEquals(description(CreateTeamViewModel.DESCRIPTION_MAX_LENGTH), created.description)
  }

  @Test
  fun afterAFailedSubmit_shorteningAnOverlongFieldClearsItsError() = runTest {
    fillValidForm()
    viewModel.onNameChange(name(CreateTeamViewModel.NAME_MAX_LENGTH + 1))
    viewModel.onDescriptionChange(description(CreateTeamViewModel.DESCRIPTION_MAX_LENGTH + 1))
    submit()
    assertEquals(
        setOf(TeamFormError.NAME_TOO_LONG, TeamFormError.DESCRIPTION_TOO_LONG),
        state.errors,
    )

    viewModel.onNameChange(name(CreateTeamViewModel.NAME_MAX_LENGTH))
    assertEquals(setOf(TeamFormError.DESCRIPTION_TOO_LONG), state.errors)

    viewModel.onDescriptionChange(description(CreateTeamViewModel.DESCRIPTION_MAX_LENGTH))
    assertEquals(emptySet<TeamFormError>(), state.errors)
  }

  @Test
  fun createTeam_persistsTheEventTheTrimmedTextsTheIconAndTheClock() = runTest {
    viewModel.onNameChange("  Logistics  ")
    viewModel.onIconChange("kitchen")
    viewModel.onDescriptionChange("  Move the equipment around the site  ")
    submit()

    val created = teams.teams.single()
    assertEquals(eventId, created.eventId)
    assertEquals("Logistics", created.name)
    assertEquals("Move the equipment around the site", created.description)
    assertEquals("kitchen", created.icon)
    assertEquals(now, created.createdAt)
  }

  /**
   * Appointing a manager, assigning volunteers, sizing the staffing need and placing the check-in
   * zone all happen afterwards, from the team itself.
   */
  @Test
  fun createTeam_leavesEverythingConfiguredLaterUnset() = runTest {
    fillValidForm()
    submit()

    val created = teams.teams.single()
    assertNull(created.managerId)
    assertEquals(emptyList<String>(), created.memberIds)
    assertNull(created.volunteersNeeded)
  }

  @Test
  fun createTeam_exposesTheTeamAsStored() = runTest {
    fillValidForm()
    submit()

    assertEquals(Saved(teams.teams.single(), pending = false), state.createdTeam)
    assertTrue(teams.teams.single().id.isNotBlank())
    assertFalse(state.isSaving)
    assertNull(state.saveFailure)
    // The team exists: the form is done, and waits to be taken away rather than edited.
    assertFalse(state.isEditable)
  }

  @Test
  fun createTeam_whileSaving_doesNotCreateTheTeamTwice() = runTest {
    fillValidForm()

    viewModel.createTeam()
    assertTrue(state.isSaving)
    assertFalse(state.canSubmit)
    viewModel.createTeam()
    advanceUntilIdle()

    assertEquals(1, teams.teams.size)
  }

  @Test
  fun createTeam_afterItSucceeded_doesNotCreateTheTeamTwice() = runTest {
    fillValidForm()
    submit()

    submit()

    assertEquals(1, teams.teams.size)
    assertEquals(teams.teams.single().id, state.createdTeam?.value?.id)
  }

  @Test
  fun createTeam_whenRefused_reportsAFailureWithoutRetry() = runTest {
    fillValidForm()
    teams.failure = TeamRepositoryException.PermissionDenied()
    submit()

    assertFalse(checkNotNull(state.saveFailure).retryable)
    assertNull(state.createdTeam)
  }

  @Test
  fun createTeam_whenTheRepositoryFails_reportsItAndCanBeRetried() = runTest {
    fillValidForm()
    teams.failure = IllegalStateException("offline")
    submit()

    assertTrue(checkNotNull(state.saveFailure).retryable)
    assertFalse(state.isSaving)
    assertNull(state.createdTeam)
    assertTrue(state.canSubmit)
    assertTrue(state.isEditable)

    teams.failure = null
    submit()

    assertNull(state.saveFailure)
    assertEquals(teams.teams.single().id, state.createdTeam?.value?.id)
  }

  @Test
  fun createTeam_retriedAfterAFailure_keepsTheSameId() = runTest {
    val ids = mutableListOf<String>()
    var refuse = true
    val repository =
        object : TeamRepository by teams {
          override suspend fun createTeam(team: Team): Saved<Team> {
            ids += team.id
            // The first attempt reached the backend, but its answer was lost.
            val saved = teams.createTeam(team)
            if (refuse) {
              refuse = false
              error("connection lost")
            }
            return saved
          }
        }
    viewModel = CreateTeamViewModel(eventId, repository, clock, onSaveFailed = {})
    fillValidForm()
    submit()
    assertNotNull(state.saveFailure)

    submit()

    assertEquals(2, ids.size)
    assertTrue(ids[0].isNotBlank())
    assertEquals(ids[0], ids[1])
    // Written twice under the same id, the team is stored once.
    assertEquals(listOf(ids[0]), teams.teams.map { it.id })
    assertEquals(ids[0], state.createdTeam?.value?.id)
  }

  @Test
  fun createTeam_retriedLater_keepsWhenItWasMade() = runTest {
    val stamps = mutableListOf<Instant>()
    var refuse = true
    val repository =
        object : TeamRepository by teams {
          override suspend fun createTeam(team: Team): Saved<Team> {
            stamps += team.createdAt
            if (refuse) {
              refuse = false
              error("connection lost")
            }
            return teams.createTeam(team)
          }
        }
    // Each reading of the clock a minute later than the one before.
    var minutes = 0L
    val ticking =
        object : Clock() {
          override fun instant(): Instant = now.plusSeconds(60 * minutes++)

          override fun getZone(): ZoneId = zone

          override fun withZone(zone: ZoneId): Clock = this
        }
    viewModel = CreateTeamViewModel(eventId, repository, ticking, onSaveFailed = {})
    fillValidForm()
    submit()

    submit()

    // The retry rewrites the same team, made when it was first tried.
    assertEquals(listOf(stamps[0], stamps[0]), stamps)
    assertEquals(stamps[0], teams.teams.single().createdAt)
  }

  @Test
  fun createTeam_offline_reportsTheTeamAsPending() = runTest {
    teams.offline = true
    fillValidForm()

    submit()

    assertEquals(true, state.createdTeam?.pending)
    assertEquals("Logistics", state.createdTeam?.value?.name)
    assertFalse(state.isSaving)
    assertNull(state.saveFailure)
    // Kept on the phone, the team is done: the form waits to be taken away.
    assertFalse(state.isEditable)
  }

  @Test
  fun editingAfterAFailure_keepsItUntilShown() = runTest {
    fillValidForm()
    teams.failure = IllegalStateException("offline")
    submit()
    val failure = state.saveFailure

    viewModel.onNameChange("Logistics team")

    // Its Snackbar stays while the organizer types.
    assertSame(failure, state.saveFailure)
    assertEquals("Logistics team", state.name)
  }

  @Test
  fun onErrorShown_forgetsTheFailureAndKeepsWhatWasTyped() = runTest {
    fillValidForm()
    teams.failure = IllegalStateException("offline")
    submit()

    viewModel.onErrorShown()

    assertNull(state.saveFailure)
    assertEquals("Logistics", state.name)
    assertEquals("box", state.icon)
    assertEquals("Move the equipment around the site", state.description)
    assertTrue(state.canSubmit)
  }

  @Test
  fun createTeam_failingAgainAfterRetry_reportsANewFailure() = runTest {
    fillValidForm()
    teams.failure = IllegalStateException("offline")
    submit()
    val first = state.saveFailure

    // Retry, as the Snackbar does once it is gone.
    viewModel.onErrorShown()
    submit()

    assertNotNull(state.saveFailure)
    assertNotSame(first, state.saveFailure)
  }

  @Test
  fun createTeam_withAnInvalidForm_neverReachesTheRepository() = runTest {
    teams.failure = IllegalStateException("the repository must not be called")

    submit()

    assertEquals(emptyList<Any>(), teams.teams)
    assertNull(state.saveFailure)
    assertTrue(state.errors.isNotEmpty())
  }

  @Test
  fun onTeamCreatedHandled_marksTheCreationAsHandledAndKeepsTheTeam() = runTest {
    fillValidForm()
    submit()

    viewModel.onTeamCreatedHandled()

    assertTrue(state.createdTeamHandled)
    assertEquals(teams.teams.single().id, state.createdTeam?.value?.id)
  }

  @Test
  fun factory_createsAViewModelForTheEventWithTheSuppliedDependencies() = runTest {
    viewModel =
        CreateTeamViewModel.factory(eventId, teams, clock, onSaveFailed = {})
            .create(CreateTeamViewModel::class.java, CreationExtras.Empty)

    fillValidForm()
    submit()

    val created = teams.teams.single()
    assertEquals(eventId, created.eventId)
    assertEquals(now, created.createdAt)
  }

  // ── Editing a team (#226) ──

  private val logistics =
      Team(
          id = "logistics",
          eventId = eventId,
          name = "Logistics",
          description = "Move the equipment around the site",
          icon = "truck",
          managerId = "manager",
          memberIds = listOf("volunteer"),
          createdAt = now,
      )

  /** Edits [logistics], which the backend already holds. */
  private fun editLogistics() {
    teams.teams += logistics
    viewModel = CreateTeamViewModel(eventId, teams, clock, logistics) { failures += Unit }
  }

  /** Saves and lets the write complete. */
  private fun TestScope.save() {
    viewModel.saveChanges()
    advanceUntilIdle()
  }

  @Test
  fun saveChanges_withInvalidName_savesValidDescriptionAndIcon() = runTest {
    editLogistics()
    viewModel.onNameChange("")
    viewModel.onDescriptionChange("Bring the water")
    viewModel.onIconChange("wine")
    save()

    assertEquals(
        logistics.copy(description = "Bring the water", icon = "wine"),
        teams.teams.single(),
    )
    assertEquals(TeamFormError.NAME_EMPTY, state.errorFor(TeamFormField.NAME))
  }

  @Test
  fun saveChanges_withInvalidDescriptionAndIcon_savesValidName() = runTest {
    editLogistics()
    viewModel.onDescriptionChange("")
    viewModel.onIconChange("")
    viewModel.onNameChange("Supply")
    save()

    assertEquals(logistics.copy(name = "Supply"), teams.teams.single())
  }

  @Test
  fun saveChanges_whenViewModelIsCleared_finishesTheInFlightWrite() = runTest {
    checkSavesAfterClearing(queueSecond = false)
  }

  @Test
  fun saveChanges_whenViewModelIsCleared_finishesTheQueuedWrite() = runTest {
    checkSavesAfterClearing(queueSecond = true)
  }

  private fun TestScope.checkSavesAfterClearing(queueSecond: Boolean) {
    teams.teams += logistics
    val release = CompletableDeferred<Unit>()
    val started = mutableListOf<String>()
    val repository =
        object : TeamRepository by teams {
          override suspend fun updateTeam(
              eventId: String,
              teamId: String,
              name: String?,
              description: String?,
              icon: String?,
              updated: Team?,
          ): Saved<Unit> {
            started += checkNotNull(name)
            release.await()
            return teams.updateTeam(eventId, teamId, name, description, icon, updated)
          }
        }
    viewModel = CreateTeamViewModel(eventId, repository, clock, logistics) { failures += Unit }
    val store = ViewModelStore()
    store.put("editor", viewModel)
    viewModel.onNameChange("Supply")
    viewModel.saveChanges()
    runCurrent()
    if (queueSecond) {
      viewModel.onNameChange("Bar")
      viewModel.saveChanges()
      runCurrent()
    }
    assertEquals(listOf("Supply"), started)
    store.clear()
    release.complete(Unit)
    advanceUntilIdle()

    assertEquals(if (queueSecond) listOf("Supply", "Bar") else listOf("Supply"), started)
    assertEquals(if (queueSecond) "Bar" else "Supply", teams.teams.single().name)
  }

  @Test
  fun saveChanges_withOverlappingWrites_waitsBeforeStartingTheNext() = runTest {
    checkOverlappingSaves(firstFails = false, secondFails = false)
  }

  @Test
  fun saveChanges_withFirstWriteFailing_stillSavesTheLatestSnapshot() = runTest {
    checkOverlappingSaves(firstFails = true, secondFails = false)
  }

  @Test
  fun saveChanges_withSecondWriteFailing_retriesFromTheConfirmedState() = runTest {
    checkOverlappingSaves(firstFails = false, secondFails = true)
  }

  private suspend fun TestScope.checkOverlappingSaves(firstFails: Boolean, secondFails: Boolean) {
    teams.teams += logistics
    val gates = List(2) { CompletableDeferred<Unit>() }
    val started = mutableListOf<String>()
    val repository =
        object : TeamRepository by teams {
          override suspend fun updateTeam(
              eventId: String,
              teamId: String,
              name: String?,
              description: String?,
              icon: String?,
              updated: Team?,
          ): Saved<Unit> {
            val index = started.size
            started += checkNotNull(name)
            if (index < gates.size) gates[index].await()
            if ((index == 0 && firstFails) || (index == 1 && secondFails)) error("denied")
            return teams.updateTeam(eventId, teamId, name, description, icon, updated)
          }
        }
    viewModel = CreateTeamViewModel(eventId, repository, clock, logistics) { failures += Unit }
    viewModel.onNameChange("Supply")
    viewModel.saveChanges()
    runCurrent()
    viewModel.onNameChange("Bar")
    viewModel.saveChanges()
    runCurrent()
    // Even if the second response is ready first, its request must wait for the first write.
    gates[1].complete(Unit)
    runCurrent()
    assertEquals(listOf("Supply"), started)
    gates[0].complete(Unit)
    advanceUntilIdle()
    assertEquals(listOf("Supply", "Bar"), started)
    assertEquals(if (secondFails) "Supply" else "Bar", teams.teams.single().name)
    // One report per failed write.
    assertEquals(listOf(firstFails, secondFails).count { it }, failures.size)
    // A refused name goes back to the one kept, which the backend holds.
    assertEquals(if (secondFails) "Supply" else "Bar", state.name)
    // A return to an older value must be written, rather than skipped after late confirmation.
    viewModel.onNameChange("Logistics")
    save()
    assertEquals("Logistics", teams.teams.single().name)
  }

  @Test
  fun editing_opensOnTheTeamWithoutWaitingForASubmitToShowErrors() {
    editLogistics()

    assertEquals("Logistics", state.name)
    assertEquals("truck", state.icon)
    assertEquals("Move the equipment around the site", state.description)
    assertTrue(state.isEditable)
    // There is no submit, so an error shows as soon as it appears.
    viewModel.onNameChange(" ")
    assertEquals(TeamFormError.NAME_EMPTY, state.errorFor(TeamFormField.NAME))
  }

  @Test
  fun saveChanges_writesTheTrimmedFieldsAndKeepsTheRest() = runTest {
    editLogistics()

    viewModel.onNameChange("  Supply ")
    viewModel.onIconChange("wine")
    save()

    assertEquals(
        listOf(logistics.copy(name = "Supply", icon = "wine")),
        teams.teams,
    )
    assertEquals(emptyList<Unit>(), failures)
  }

  @Test
  fun saveChanges_writesOnlyTheFieldsChanged() = runTest {
    editLogistics()

    viewModel.onDescriptionChange("Bring the water")
    save()

    // The name and the icon are left to whatever the backend holds, e.g. another organizer's.
    assertEquals(
        listOf(TeamFieldsUpdate("logistics", null, "Bring the water", null)),
        teams.updates,
    )
  }

  @Test
  fun saveChanges_givesTheWholeTeamForItsCard() = runTest {
    editLogistics()

    viewModel.onDescriptionChange("Bring the water")
    save()

    // A team created before the cards may have none: the card is written in full when it may be.
    assertEquals(listOf(logistics.copy(description = "Bring the water")), teams.cardsWritten)
  }

  @Test
  fun saveChanges_offlineThenRefusedOnReconnect_sendsTheFieldAgainWhenSavedAgain() = runTest {
    editLogistics()
    teams.offline = true
    viewModel.onNameChange("Supply")
    save()
    // Back online, the backend refuses the rename: the listener brings the old name back.
    teams.offline = false
    teams.teams[0] = logistics
    viewModel.onTeamChanged(logistics)
    assertEquals("Logistics", state.name)

    viewModel.onNameChange("Supply")
    save()

    // The rename the backend never took is sent again, not taken as already saved.
    assertEquals(TeamFieldsUpdate("logistics", "Supply", null, null), teams.updates.last())
    assertEquals(listOf(logistics.copy(name = "Supply")), teams.teams)
  }

  @Test
  fun saveChanges_offline_doesNotHoldBackTheNextSave() = runTest {
    editLogistics()
    teams.offline = true

    viewModel.onNameChange("Supply")
    save()
    viewModel.onIconChange("wine")
    save()

    // The rename kept on the phone counts as done: the next save sends the icon alone.
    assertEquals(
        listOf(
            TeamFieldsUpdate("logistics", "Supply", null, null),
            TeamFieldsUpdate("logistics", null, null, "wine"),
        ),
        teams.updates,
    )
    assertEquals(emptyList<Unit>(), failures)
    assertEquals(
        listOf(logistics.copy(name = "Supply", icon = "wine", pending = true)),
        teams.teams,
    )
  }

  @Test
  fun saveChanges_withNothingChanged_writesNothing() = runTest {
    editLogistics()
    teams.failure = IllegalStateException("must not be called")

    viewModel.onNameChange("Logistics ")
    save()

    assertEquals(emptyList<Unit>(), failures)
  }

  @Test
  fun saveChanges_withAnInvalidField_keepsTheSavedTeam() = runTest {
    editLogistics()

    viewModel.onNameChange("")
    save()
    viewModel.onNameChange(name(CreateTeamViewModel.NAME_MAX_LENGTH + 1))
    save()

    assertEquals(listOf(logistics), teams.teams)
    assertEquals(TeamFormError.NAME_TOO_LONG, state.errorFor(TeamFormField.NAME))
  }

  @Test
  fun saveChanges_thatFails_bringsTheFieldsNotChangedSinceBackToTheTeamKept() = runTest {
    editLogistics()
    teams.failure = IllegalStateException("denied")

    viewModel.onNameChange("Supply")
    viewModel.onIconChange("wine")
    viewModel.onDescriptionChange("Bring the water")
    save()

    assertEquals(listOf(Unit), failures)
    assertEquals("Logistics", state.name)
    assertEquals("truck", state.icon)
    assertEquals("Move the equipment around the site", state.description)
  }

  @Test
  fun saveChanges_thatFails_leavesTheFieldsItDidNotChange() = runTest {
    editLogistics()
    teams.failure = IllegalStateException("denied")
    viewModel.onDescriptionChange("Bring the water")
    // The name is being typed on, its trailing space not saved.
    viewModel.onNameChange("Logistics ")

    save()

    assertEquals("Logistics ", state.name)
  }

  @Test
  fun saveChanges_sameValueQueuedBehindARefusal_isNotSentAgain() = runTest {
    teams.teams += logistics
    val release = CompletableDeferred<Unit>()
    val sent = mutableListOf<String>()
    val repository =
        object : TeamRepository by teams {
          override suspend fun updateTeam(
              eventId: String,
              teamId: String,
              name: String?,
              description: String?,
              icon: String?,
              updated: Team?,
          ): Saved<Unit> {
            sent += checkNotNull(name)
            release.await()
            error("denied")
          }
        }
    viewModel = CreateTeamViewModel(eventId, repository, clock, logistics) { failures += Unit }
    viewModel.onNameChange("Supply")
    viewModel.saveChanges()
    runCurrent()
    viewModel.saveChanges()
    runCurrent()

    release.complete(Unit)
    advanceUntilIdle()

    // The refusal took the name back, so the queued save had nothing left to send.
    assertEquals(listOf("Supply"), sent)
    assertEquals(listOf(Unit), failures)
    assertEquals("Logistics", state.name)
  }

  @Test
  fun saveChanges_refusedAfterItsOwnValueCameIn_followsTheBackendAfterwards() = runTest {
    teams.teams += logistics
    val release = CompletableDeferred<Unit>()
    val repository =
        object : TeamRepository by teams {
          override suspend fun updateTeam(
              eventId: String,
              teamId: String,
              name: String?,
              description: String?,
              icon: String?,
              updated: Team?,
          ): Saved<Unit> {
            release.await()
            error("denied")
          }
        }
    viewModel = CreateTeamViewModel(eventId, repository, clock, logistics) { failures += Unit }
    viewModel.onNameChange("Supply")
    viewModel.saveChanges()
    runCurrent()
    // Firestore lists the write before the server refuses it.
    viewModel.onTeamChanged(logistics.copy(name = "Supply"))
    release.complete(Unit)
    advanceUntilIdle()

    // Meanwhile, another organizer renamed the team: the field, back to the team kept, follows.
    viewModel.onTeamChanged(logistics.copy(name = "Stock"))

    assertEquals("Stock", state.name)
  }

  @Test
  fun saveChanges_thatFails_isReportedThenTriedAgain() = runTest {
    editLogistics()
    teams.failure = IllegalStateException("denied")

    viewModel.onDescriptionChange("Bring the water")
    save()
    // Typing on does not take the failure back.
    viewModel.onDescriptionChange("Bring the water around")

    assertEquals(listOf(Unit), failures)
    // The change was not saved, so the next save sends it again.
    teams.failure = null
    save()
    assertEquals("Bring the water around", teams.teams.single().description)
  }

  @Test
  fun onTeamChanged_bringsTheNewerValuesIntoTheFieldsNotChanged() = runTest {
    editLogistics()
    viewModel.onNameChange("Supply")

    viewModel.onTeamChanged(logistics.copy(name = "Stock", description = "Keep the stock"))

    // The name being edited keeps its text; the description and icon follow the backend.
    assertEquals("Supply", state.name)
    assertEquals("Keep the stock", state.description)
    assertEquals("truck", state.icon)
  }

  @Test
  fun onTeamChanged_thenSavingTheIconOnly_keepsTheNewerName() = runTest {
    editLogistics()
    // Another organizer renamed the team after this form opened on its older values.
    val renamed = logistics.copy(name = "Stock")
    teams.teams[0] = renamed

    viewModel.onTeamChanged(renamed)
    viewModel.onIconChange("wine")
    save()

    assertEquals(listOf(renamed.copy(icon = "wine")), teams.teams)
  }

  @Test
  fun onTeamChanged_whileASaveWaits_keepsTheNewerValueOfTheFieldsNotChanged() = runTest {
    teams.teams += logistics
    val release = CompletableDeferred<Unit>()
    val repository =
        object : TeamRepository by teams {
          override suspend fun updateTeam(
              eventId: String,
              teamId: String,
              name: String?,
              description: String?,
              icon: String?,
              updated: Team?,
          ): Saved<Unit> {
            release.await()
            return teams.updateTeam(eventId, teamId, name, description, icon, updated)
          }
        }
    viewModel = CreateTeamViewModel(eventId, repository, clock, logistics) { failures += Unit }
    viewModel.onNameChange("Supply")
    viewModel.saveChanges()
    runCurrent()
    // Queued behind the rename, this save only changes the icon.
    viewModel.onIconChange("wine")
    viewModel.saveChanges()
    runCurrent()
    // Meanwhile, another organizer rewrote the description.
    val described = logistics.copy(name = "Supply", description = "Keep the stock")
    viewModel.onTeamChanged(described)
    release.complete(Unit)
    advanceUntilIdle()

    assertEquals(listOf(described.copy(icon = "wine")), teams.teams)
  }

  @Test
  fun onTeamChanged_forANewTeamOrOfAnotherTeam_changesNothing() = runTest {
    viewModel.onTeamChanged(logistics)
    assertEquals("", state.name)

    editLogistics()
    viewModel.onTeamChanged(logistics.copy(id = "bar", name = "Bar"))
    assertEquals("Logistics", state.name)
  }

  @Test
  fun saveChanges_whenTheWriteIsCancelled_reportsNoFailure() = runTest {
    editLogistics()
    teams.failure = CancellationException("cancelled")

    viewModel.onNameChange("Supply")
    save()

    assertEquals(emptyList<Unit>(), failures)
    // The change was not confirmed, so the next save sends it again.
    teams.failure = null
    save()
    assertEquals("Supply", teams.teams.single().name)
  }

  @Test
  fun saveChanges_twoFailingInARow_goBackToWhatTheBackendHolds() = runTest {
    editLogistics()
    teams.failure = IllegalStateException("denied")

    viewModel.onNameChange("Supply")
    viewModel.saveChanges()
    viewModel.onNameChange("Bar")
    viewModel.saveChanges()
    advanceUntilIdle()
    // Back to the first value, which the backend never took: it is sent again.
    teams.failure = null
    viewModel.onNameChange("Supply")
    save()

    assertEquals("Supply", teams.teams.single().name)
  }

  @Test
  fun saveChanges_onANewTeam_doesNothing() = runTest {
    fillValidForm()

    save()

    assertEquals(emptyList<Team>(), teams.teams)
  }
}
