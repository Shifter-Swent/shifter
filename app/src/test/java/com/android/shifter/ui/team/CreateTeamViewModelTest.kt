// Co-authored-by: OpenAI Codex (GPT-6) <codex@openai.com>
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
    viewModel = CreateTeamViewModel(eventId, teams, clock)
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
  fun isBlank_untilAnyFieldIsTypedOrChosen() {
    assertTrue(state.isBlank)

    // Spaces alone are dropped on submit, so they leave the form blank.
    viewModel.onNameChange("  ")
    assertTrue(state.isBlank)

    viewModel.onNameChange("Logistics")
    assertFalse(state.isBlank)
    viewModel.onNameChange("")
    viewModel.onDescriptionChange("Move the equipment")
    assertFalse(state.isBlank)
    viewModel.onDescriptionChange("")
    viewModel.onIconChange("box")
    assertFalse(state.isBlank)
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
  fun submit_withPersistentErrors_requestsFocusAgain() = runTest {
    assertEquals(0, state.rejectedSubmissions)
    submit()
    assertEquals(1, state.rejectedSubmissions)

    viewModel.onNameChange("Logistics")
    assertEquals(1, state.rejectedSubmissions)
    assertTrue(state.errors.isNotEmpty())

    submit()
    assertEquals(2, state.rejectedSubmissions)
    submit()
    assertEquals(3, state.rejectedSubmissions)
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
    viewModel = CreateTeamViewModel(eventId, repository, clock)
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
    viewModel = CreateTeamViewModel(eventId, repository, ticking)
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
        CreateTeamViewModel.factory(eventId, teams, clock)
            .create(CreateTeamViewModel::class.java, CreationExtras.Empty)

    fillValidForm()
    submit()

    val created = teams.teams.single()
    assertEquals(eventId, created.eventId)
    assertEquals(now, created.createdAt)
  }

  // ── Editing a team (#226, #1078) ──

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
    viewModel = CreateTeamViewModel(eventId, teams, clock, logistics)
  }

  /** Saves and lets the write complete. */
  private fun TestScope.save() {
    viewModel.save()
    advanceUntilIdle()
  }

  /** A repository whose [TeamRepository.updateTeam] waits for [release] before writing. */
  private fun gatedRepository(release: CompletableDeferred<Unit>): TeamRepository =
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

  /** Edits [logistics] over a repository whose writes wait for [release]. */
  private fun editLogisticsGated(release: CompletableDeferred<Unit>) {
    teams.teams += logistics
    viewModel = CreateTeamViewModel(eventId, gatedRepository(release), clock, logistics)
  }

  @Test
  fun editing_opensOnTheTeamWithoutWaitingForASubmitToShowErrors() {
    editLogistics()

    assertEquals("Logistics", state.name)
    assertEquals("truck", state.icon)
    assertEquals("Move the equipment around the site", state.description)
    assertTrue(state.isEditable)
    assertFalse(state.hasChanges)
    // An error shows as soon as it appears.
    viewModel.onNameChange(" ")
    assertEquals(TeamFormError.NAME_EMPTY, state.errorFor(TeamFormField.NAME))
  }

  @Test
  fun editing_writesNothingBeforeSave() = runTest {
    editLogistics()

    viewModel.onNameChange("Supply")
    viewModel.onIconChange("wine")
    viewModel.onDescriptionChange("Bring the water")
    advanceUntilIdle()

    assertEquals(emptyList<TeamFieldsUpdate>(), teams.updates)
    assertEquals(listOf(logistics), teams.teams)
  }

  @Test
  fun hasChanges_followsTheFieldsComparedWithTheTeam() {
    editLogistics()

    viewModel.onNameChange("Supply")
    assertTrue(state.hasChanges)
    viewModel.onNameChange("Logistics")
    assertFalse(state.hasChanges)
    viewModel.onIconChange("wine")
    assertTrue(state.hasChanges)
    viewModel.onIconChange("truck")
    viewModel.onDescriptionChange("Other")
    assertTrue(state.hasChanges)
  }

  @Test
  fun hasChanges_ignoresSurroundingWhitespace() {
    editLogistics()

    viewModel.onNameChange("  Logistics ")
    viewModel.onDescriptionChange(" Move the equipment around the site  ")

    assertFalse(state.hasChanges)
  }

  @Test
  fun hasChanges_forANewTeam_isNeverSet() {
    fillValidForm()

    assertFalse(state.hasChanges)
  }

  @Test
  fun save_writesTheTrimmedFieldsAndKeepsTheRest() = runTest {
    editLogistics()

    viewModel.onNameChange("  Supply ")
    viewModel.onIconChange("wine")
    save()

    assertEquals(listOf(logistics.copy(name = "Supply", icon = "wine")), teams.teams)
  }

  @Test
  fun save_reportsTheTeamSaved() = runTest {
    editLogistics()

    viewModel.onNameChange("Supply")
    save()

    assertEquals(Saved(logistics.copy(name = "Supply"), pending = false), state.saved)
    assertFalse(state.isSaving)
    assertNull(state.saveFailure)
    assertFalse(state.hasChanges)
  }

  @Test
  fun save_whileSaving_blocksTheFormAndIsNotRepeated() = runTest {
    val release = CompletableDeferred<Unit>()
    editLogisticsGated(release)
    viewModel.onNameChange("Supply")

    viewModel.save()
    runCurrent()
    assertTrue(state.isSaving)
    assertFalse(state.canSubmit)
    viewModel.save()
    release.complete(Unit)
    advanceUntilIdle()

    assertEquals(1, teams.updates.size)
  }

  @Test
  fun save_onceSaved_isIgnoredUntilTheScreenHandledIt() = runTest {
    editLogistics()
    viewModel.onNameChange("Supply")
    save()

    viewModel.onNameChange("Bar")
    viewModel.save()
    advanceUntilIdle()

    assertFalse(state.isEditable)
    assertEquals(1, teams.updates.size)
  }

  @Test
  fun onSavedHandled_forgetsTheSaveAndReopensTheForm() = runTest {
    editLogistics()
    viewModel.onNameChange("Supply")
    save()

    viewModel.onSavedHandled()

    assertNull(state.saved)
    assertTrue(state.isEditable)
    // A later edit of the same team saves again.
    viewModel.onNameChange("Bar")
    save()
    assertEquals("Bar", teams.teams.single().name)
  }

  @Test
  fun save_withInvalidName_showsTheErrorAndWritesNothing() = runTest {
    editLogistics()

    viewModel.onNameChange(" ")
    viewModel.onDescriptionChange("Bring the water")
    save()

    assertEquals(TeamFormError.NAME_EMPTY, state.errorFor(TeamFormField.NAME))
    assertEquals(emptyList<TeamFieldsUpdate>(), teams.updates)
    assertNull(state.saved)
    assertFalse(state.isSaving)
  }

  @Test
  fun save_withEveryFieldInvalid_showsEveryErrorAtOnce() = runTest {
    editLogistics()

    viewModel.onNameChange(name(NAME_TOO_LONG))
    viewModel.onIconChange(" ")
    viewModel.onDescriptionChange("")
    save()

    assertEquals(
        setOf(
            TeamFormError.NAME_TOO_LONG,
            TeamFormError.ICON_MISSING,
            TeamFormError.DESCRIPTION_EMPTY,
        ),
        state.errors,
    )
    assertEquals(emptyList<TeamFieldsUpdate>(), teams.updates)
  }

  @Test
  fun save_withTooLongDescription_refusesIt() = runTest {
    editLogistics()

    viewModel.onDescriptionChange(description(DESCRIPTION_TOO_LONG))
    save()

    assertEquals(TeamFormError.DESCRIPTION_TOO_LONG, state.errorFor(TeamFormField.DESCRIPTION))
    assertEquals(emptyList<TeamFieldsUpdate>(), teams.updates)
  }

  @Test
  fun save_afterAnInvalidAttempt_savesOnceTheFieldIsFixed() = runTest {
    editLogistics()
    viewModel.onNameChange(" ")
    save()

    viewModel.onNameChange("Supply")
    assertTrue(state.errors.isEmpty())
    save()

    assertEquals("Supply", teams.teams.single().name)
  }

  @Test
  fun save_writesOnlyTheFieldsChanged() = runTest {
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
  fun save_givesTheWholeTeamForItsCard() = runTest {
    editLogistics()

    viewModel.onDescriptionChange("Bring the water")
    save()

    assertEquals(listOf(logistics.copy(description = "Bring the water")), teams.cardsWritten)
  }

  @Test
  fun save_withNothingChanged_writesNothingAndIsSaved() = runTest {
    editLogistics()

    save()

    assertEquals(emptyList<TeamFieldsUpdate>(), teams.updates)
    assertEquals(logistics, state.saved?.value)
  }

  @Test
  fun save_withOnlyWhitespaceAdded_writesNothing() = runTest {
    editLogistics()

    viewModel.onNameChange(" Logistics ")
    save()

    assertEquals(emptyList<TeamFieldsUpdate>(), teams.updates)
  }

  @Test
  fun save_offline_reportsTheTeamAsPending() = runTest {
    editLogistics()
    teams.offline = true

    viewModel.onNameChange("Supply")
    save()

    assertEquals(true, state.saved?.pending)
    assertNull(state.saveFailure)
  }

  @Test
  fun save_thatFails_keepsTheFieldsAndReportsTheFailure() = runTest {
    editLogistics()
    teams.failure = TeamRepositoryException.Unavailable()
    viewModel.onNameChange("Supply")
    viewModel.onIconChange("wine")

    save()

    assertEquals("Supply", state.name)
    assertEquals("wine", state.icon)
    assertTrue(state.hasChanges)
    assertNull(state.saved)
    assertFalse(state.isSaving)
    assertTrue(state.isEditable)
    assertEquals(true, state.saveFailure?.retryable)
  }

  @Test
  fun save_refused_isNotRetryable() = runTest {
    editLogistics()
    teams.failure = TeamRepositoryException.PermissionDenied()
    viewModel.onNameChange("Supply")

    save()

    assertEquals(false, state.saveFailure?.retryable)
  }

  @Test
  fun save_withAnUnknownFailure_isRetryable() = runTest {
    editLogistics()
    teams.failure = TeamRepositoryException.Unknown()
    viewModel.onNameChange("Supply")

    save()

    assertEquals(true, state.saveFailure?.retryable)
  }

  @Test
  fun save_ofATeamThatIsGone_isNotRetryable() = runTest {
    editLogistics()
    teams.failure = TeamRepositoryException.NotFound()
    viewModel.onNameChange("Supply")

    save()

    assertEquals(false, state.saveFailure?.retryable)
  }

  @Test
  fun save_afterAFailure_canBeRetried() = runTest {
    editLogistics()
    teams.failure = TeamRepositoryException.Unavailable()
    viewModel.onNameChange("Supply")
    save()

    teams.failure = null
    save()

    assertEquals("Supply", teams.teams.single().name)
    assertNull(state.saveFailure)
    assertEquals("Supply", state.saved?.value?.name)
  }

  @Test
  fun save_failingTwice_givesTwoDistinctFailures() = runTest {
    editLogistics()
    teams.failure = TeamRepositoryException.Unavailable()
    viewModel.onNameChange("Supply")
    save()
    val first = state.saveFailure

    save()

    assertTrue(state.saveFailure !== first)
  }

  @Test
  fun onErrorShown_afterAFailedSave_forgetsTheFailureAndKeepsTheFields() = runTest {
    editLogistics()
    teams.failure = TeamRepositoryException.Unavailable()
    viewModel.onNameChange("Supply")
    save()

    viewModel.onErrorShown()

    assertNull(state.saveFailure)
    assertEquals("Supply", state.name)
  }

  @Test
  fun save_afterAFailure_clearsTheFailureWhileItRuns() = runTest {
    val release = CompletableDeferred<Unit>()
    editLogisticsGated(release)
    teams.failure = TeamRepositoryException.Unavailable()
    viewModel.onNameChange("Supply")
    release.complete(Unit)
    save()
    assertTrue(state.saveFailure != null)

    teams.failure = null
    viewModel.save()

    assertNull(state.saveFailure)
  }

  @Test
  fun save_finishingOnceTheCardIsGone_leavesAFormTheNextEditCanReuse() = runTest {
    val release = CompletableDeferred<Unit>()
    editLogisticsGated(release)
    viewModel.onNameChange("Supply")
    viewModel.save()
    runCurrent()

    // The card left the screen mid-write, e.g. its team was deleted elsewhere: nobody collects the
    // state, and the write still ends in a consistent one.
    release.complete(Unit)
    advanceUntilIdle()

    assertFalse(state.isSaving)
    assertEquals("Supply", state.saved?.value?.name)
    assertNull(state.saveFailure)
    // The card that opens next consumes the outcome, then edits from the team as saved.
    viewModel.onSavedHandled()
    assertTrue(state.isEditable)
    assertFalse(state.hasChanges)
    assertEquals("Supply", state.name)
  }

  @Test
  fun save_whenTheViewModelIsClearedMidWrite_reportsNoFailure() = runTest {
    teams.teams += logistics
    val store = ViewModelStore()
    val release = CompletableDeferred<Unit>()
    val created =
        CreateTeamViewModel.factory(eventId, gatedRepository(release), clock, logistics)
            .create(CreateTeamViewModel::class.java, CreationExtras.Empty)
    store.put("form", created)
    created.onNameChange("Supply")
    created.save()
    runCurrent()

    store.clear()
    release.complete(Unit)
    advanceUntilIdle()

    assertNull(created.uiState.value.saveFailure)
  }

  /**
   * Edits [logistics] over a repository that, as Firestore does online, lists the local write to
   * the form before the server refuses it, then lists the team as it was: the rollback.
   */
  private fun editLogisticsRefusedAfterListing() {
    teams.teams += logistics
    val refusing =
        object : TeamRepository by teams {
          override suspend fun updateTeam(
              eventId: String,
              teamId: String,
              name: String?,
              description: String?,
              icon: String?,
              updated: Team?,
          ): Saved<Unit> {
            viewModel.onTeamChanged(logistics.copy(name = name ?: logistics.name))
            throw TeamRepositoryException.PermissionDenied()
          }
        }
    viewModel = CreateTeamViewModel(eventId, refusing, clock, logistics)
  }

  @Test
  fun save_refusedAfterTheLocalWriteWasListed_keepsTheDraftAndItsChanges() = runTest {
    editLogisticsRefusedAfterListing()
    viewModel.onNameChange("Logs")

    save()
    // The rollback: the backend lists the team as it was.
    viewModel.onTeamChanged(logistics)

    assertEquals("Logs", state.name)
    assertTrue(state.hasChanges)
    assertEquals(false, state.saveFailure?.retryable)
  }

  @Test
  fun save_refusedAfterTheLocalWriteWasListed_stillWritesTheChangeOnTheNextSave() = runTest {
    editLogisticsRefusedAfterListing()
    viewModel.onNameChange("Logs")
    save()
    viewModel.onTeamChanged(logistics)

    viewModel.save()
    advanceUntilIdle()

    // Nothing is taken for saved: the write is tried again, and refused again.
    assertNull(state.saved)
    assertEquals(false, state.saveFailure?.retryable)
  }

  @Test
  fun save_refusedThenAnotherOrganizerRenames_keepsTheDraft() = runTest {
    editLogisticsRefusedAfterListing()
    viewModel.onNameChange("Logs")
    save()

    viewModel.onTeamChanged(logistics.copy(name = "Supply"))

    assertEquals("Logs", state.name)
    assertTrue(state.hasChanges)
  }

  @Test
  fun save_withNothingChangedBack_forgetsTheFailureHeld() = runTest {
    editLogistics()
    teams.failure = TeamRepositoryException.Unavailable()
    viewModel.onNameChange("Supply")
    save()
    assertTrue(state.saveFailure != null)

    // The Snackbar may not have said it yet when the organizer undoes the change and saves.
    viewModel.onNameChange("Logistics")
    save()

    assertNull(state.saveFailure)
    assertEquals("Logistics", state.saved?.value?.name)
  }

  @Test
  fun editingAfterAFailedSave_keepsTheFailureUntilShown() = runTest {
    editLogistics()
    teams.failure = TeamRepositoryException.Unavailable()
    viewModel.onNameChange("Supply")
    save()

    viewModel.onNameChange("Supply 2")

    assertTrue(state.saveFailure != null)
  }

  @Test
  fun discard_putsTheTeamBackAndWritesNothing() = runTest {
    editLogistics()
    viewModel.onNameChange("Supply")
    viewModel.onIconChange("wine")
    viewModel.onDescriptionChange("Bring the water")

    viewModel.discard()
    advanceUntilIdle()

    assertEquals("Logistics", state.name)
    assertEquals("truck", state.icon)
    assertEquals("Move the equipment around the site", state.description)
    assertFalse(state.hasChanges)
    assertEquals(emptyList<TeamFieldsUpdate>(), teams.updates)
  }

  @Test
  fun discard_clearsTheErrors() = runTest {
    editLogistics()
    viewModel.onNameChange(" ")
    save()
    assertTrue(state.errors.isNotEmpty())

    viewModel.discard()

    assertTrue(state.errors.isEmpty())
  }

  @Test
  fun discard_afterAFailedSave_dropsTheFailedDraftAndItsFailure() = runTest {
    editLogistics()
    teams.failure = TeamRepositoryException.Unavailable()
    viewModel.onNameChange("Supply")
    save()

    viewModel.discard()

    assertEquals("Logistics", state.name)
    assertNull(state.saveFailure)
  }

  @Test
  fun discard_whileSaving_isIgnored() = runTest {
    val release = CompletableDeferred<Unit>()
    editLogisticsGated(release)
    viewModel.onNameChange("Supply")
    viewModel.save()
    runCurrent()

    viewModel.discard()
    release.complete(Unit)
    advanceUntilIdle()

    assertEquals("Supply", teams.teams.single().name)
    assertEquals("Supply", state.name)
  }

  @Test
  fun discard_afterASave_goesBackToTheSavedTeamNotTheOldOne() = runTest {
    editLogistics()
    viewModel.onNameChange("Supply")
    save()
    viewModel.onSavedHandled()
    viewModel.onNameChange("Bar")

    viewModel.discard()

    assertEquals("Supply", state.name)
  }

  @Test
  fun discard_onANewTeam_doesNothing() {
    fillValidForm()

    viewModel.discard()

    assertEquals("Logistics", state.name)
  }

  @Test
  fun save_onANewTeam_doesNothing() = runTest {
    fillValidForm()

    save()

    assertEquals(emptyList<Team>(), teams.teams)
    assertNull(state.saved)
  }

  @Test
  fun onTeamChanged_bringsTheNewerValuesIntoTheFieldsNotChanged() = runTest {
    editLogistics()
    viewModel.onNameChange("Supply")

    viewModel.onTeamChanged(logistics.copy(description = "Keep the stock", icon = "wine"))

    assertEquals("Supply", state.name)
    assertEquals("Keep the stock", state.description)
    assertEquals("wine", state.icon)
  }

  @Test
  fun onTeamChanged_updatesWhatDiscardGoesBackTo() = runTest {
    editLogistics()
    viewModel.onNameChange("Supply")
    viewModel.onTeamChanged(logistics.copy(name = "Warehouse"))

    viewModel.discard()

    assertEquals("Warehouse", state.name)
  }

  @Test
  fun onTeamChanged_whenTheDraftMatchesTheNewTeam_hasNoChange() = runTest {
    editLogistics()
    viewModel.onNameChange("Supply")

    viewModel.onTeamChanged(logistics.copy(name = "Supply"))

    assertFalse(state.hasChanges)
  }

  @Test
  fun onTeamChanged_afterASave_isNotTakenBackByTheNextSave() = runTest {
    editLogistics()
    viewModel.onNameChange("Supply")
    save()
    viewModel.onSavedHandled()
    // Another organizer rewrote the description meanwhile.
    val described = logistics.copy(name = "Supply", description = "Keep the stock")
    teams.teams[0] = described
    viewModel.onTeamChanged(described)

    viewModel.onIconChange("wine")
    save()

    assertEquals(described.copy(icon = "wine"), teams.teams.single())
  }

  @Test
  fun onTeamChanged_whileASaveWaits_keepsTheNewerValueOfTheFieldsNotWritten() = runTest {
    val release = CompletableDeferred<Unit>()
    editLogisticsGated(release)
    viewModel.onNameChange("Supply")
    viewModel.save()
    runCurrent()
    // Meanwhile, another organizer rewrote the description.
    viewModel.onTeamChanged(logistics.copy(description = "Keep the stock"))
    release.complete(Unit)
    advanceUntilIdle()
    viewModel.onSavedHandled()

    viewModel.onIconChange("wine")
    viewModel.save()
    advanceUntilIdle()

    // The description is not part of the second write either, so it is never taken back.
    assertEquals(TeamFieldsUpdate("logistics", null, null, "wine"), teams.updates.last())
    assertEquals("Keep the stock", state.description)
  }

  @Test
  fun onTeamChanged_forANewTeamOrOfAnotherTeam_changesNothing() = runTest {
    viewModel.onTeamChanged(logistics)
    assertEquals("", state.name)

    editLogistics()
    viewModel.onTeamChanged(logistics.copy(id = "bar", name = "Bar"))
    assertEquals("Logistics", state.name)
  }

  private companion object {
    const val NAME_TOO_LONG = CreateTeamViewModel.NAME_MAX_LENGTH + 1
    const val DESCRIPTION_TOO_LONG = CreateTeamViewModel.DESCRIPTION_MAX_LENGTH + 1
  }
}
