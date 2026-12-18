// Co-authored-by: OpenAI Codex (GPT-6) <codex@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Fable 5.1 <noreply@anthropic.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.mission

import androidx.lifecycle.viewmodel.CreationExtras
import com.swent.shifter.model.Saved
import com.swent.shifter.model.event.Event
import com.swent.shifter.model.event.EventLocation
import com.swent.shifter.model.event.EventRepository
import com.swent.shifter.model.event.EventType
import com.swent.shifter.model.location.GeoPosition
import com.swent.shifter.model.mission.AssigneeCandidates
import com.swent.shifter.model.mission.AssigneeOption
import com.swent.shifter.model.mission.FakeMissionRepository
import com.swent.shifter.model.mission.Mission
import com.swent.shifter.model.mission.MissionLocation
import com.swent.shifter.model.mission.MissionRepository
import com.swent.shifter.model.mission.MissionRepositoryException
import com.swent.shifter.model.mission.isCompleted
import com.swent.shifter.model.schedule.TimeSlot
import com.swent.shifter.model.team.FakeTeamRepository
import com.swent.shifter.model.team.Team
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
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
class AddMissionViewModelTest {

  private val dispatcher = StandardTestDispatcher()
  private val zone = ZoneId.of("Europe/Zurich")
  /** 1 June 2027, 12:00 in Zurich. */
  private val now = Instant.parse("2027-06-01T10:00:00Z")
  private val clock = Clock.fixed(now, zone)

  private val eventDay = LocalDate.of(2027, 6, 20)
  private val organizerId = "organizer-1"
  private val managerId = "manager-1"

  /** The teams of the event, as the organizer sees them. Only Logistics has [managerId]. */
  private val teams = listOf(TeamOption("logistics", "Logistics"), TeamOption("bar", "Bar"))

  /** Local Food Drive, 20 June 2027 from 10:00 to 18:00 in Zurich. */
  private val event =
      Event(
          id = "event-1",
          organizerId = organizerId,
          title = "Local Food Drive",
          description = "Collect food for the local food bank",
          type = EventType.FOOD,
          startAt = eventDay.atTime(10, 0).atZone(zone).toInstant(),
          endAt = eventDay.atTime(18, 0).atZone(zone).toInstant(),
          location = EventLocation(address = "Grand Place, Lille"),
          createdAt = now,
      )

  /** The day Europe/Zurich skips 02:00 to 03:00, so those local times do not exist. */
  private val clocksForward = LocalDate.of(2027, 3, 28)

  /** The same event moved over the night the clocks go forward, from 20:00 to 06:00. */
  private val nightEvent =
      event.copy(
          startAt = clocksForward.minusDays(1).atTime(20, 0).atZone(zone).toInstant(),
          endAt = clocksForward.atTime(6, 0).atZone(zone).toInstant(),
      )

  private lateinit var missions: FakeMissionRepository
  private lateinit var events: StubEventRepository
  private lateinit var teamRepository: FakeTeamRepository
  private lateinit var viewModel: AddMissionViewModel

  /** Who is signed in; the organizer unless a test says otherwise. */
  private var userId: String? = organizerId

  /** Who may be assigned, by team id, null standing for "General". */
  private val candidatesByTeam =
      mapOf(
          "logistics" to
              listOf(
                  AssigneeOption("ana", "Ana", shifts = null),
                  AssigneeOption("ben", "Ben", shifts = null),
                  AssigneeOption("cleo", "Cléo", shifts = null),
              ),
          "bar" to listOf(AssigneeOption("dan", "Dan", shifts = null)),
          null to listOf(AssigneeOption("eva", "Eva", shifts = null)),
      )

  /** Thrown by every load of the candidates when set. */
  private var candidatesFailure: Exception? = null

  /** When set, the candidates of the "logistics" team only arrive once it completes. */
  private var logisticsAnswer: CompletableDeferred<List<AssigneeOption>>? = null

  private val candidates = AssigneeCandidates { _, teamId ->
    candidatesFailure?.let { throw it }
    logisticsAnswer
        ?.takeIf { teamId == "logistics" }
        ?.let {
          return@AssigneeCandidates it.await()
        }
    candidatesByTeam[teamId].orEmpty()
  }

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    missions = FakeMissionRepository(clock)
    events = StubEventRepository(event)
    teamRepository =
        FakeTeamRepository(
            listOf(
                team("logistics", "Logistics", event.id, managerId = managerId),
                team("bar", "Bar", event.id),
                // Managed by the same manager, but in another event.
                team("stage", "Stage", "event-2", managerId = managerId),
            )
        )
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  /** Creates the ViewModel and lets it load the event. */
  private fun TestScope.openForm(eventId: String = event.id) {
    viewModel = newViewModel(eventId)
    advanceUntilIdle()
  }

  private fun newViewModel(eventId: String = event.id) =
      AddMissionViewModel(eventId, missions, events, teamRepository, candidates, { userId }, clock)

  private fun team(id: String, name: String, eventId: String, managerId: String? = null) =
      Team(
          id = id,
          eventId = eventId,
          name = name,
          description = "",
          icon = "",
          managerId = managerId,
          createdAt = now,
      )

  private fun fillValidForm() {
    viewModel.onTitleChange("  Sort the food donations ")
    viewModel.onDescriptionChange("Sort the products and check the expiry dates. ")
    viewModel.onTeamChange("logistics")
    repeat(2) { viewModel.onIncreaseVolunteers() }
    viewModel.onStartTimeChange(LocalTime.of(14, 0))
    viewModel.onEndTimeChange(LocalTime.of(15, 30))
  }

  private val state
    get() = viewModel.uiState.value

  @Test
  fun loadingTheEvent_exposesItsPeriodAndPreselectsItsDay() = runTest {
    openForm()

    assertEquals(
        EventPeriod(
            title = "Local Food Drive",
            start = LocalDateTime.of(eventDay, LocalTime.of(10, 0)),
            end = LocalDateTime.of(eventDay, LocalTime.of(18, 0)),
        ),
        state.event,
    )
    assertFalse(state.isLoadingEvent)
    assertFalse(state.loadFailed)
    assertEquals(eventDay, state.day)
    assertEquals(teams, state.teams)
    assertTrue(state.canSubmit)
  }

  @Test
  fun beforeTheEventLoads_theFormCannotBeSubmitted() = runTest {
    viewModel = newViewModel()

    assertTrue(state.isLoadingEvent)
    assertFalse(state.canSubmit)
    viewModel.save()
    advanceUntilIdle()

    assertTrue(missions.created.isEmpty())
    assertTrue(state.errors.isEmpty())
  }

  @Test
  fun anUnknownEvent_failsToLoad() = runTest {
    openForm(eventId = "missing")

    assertNull(state.event)
    assertTrue(state.loadFailed)
    assertFalse(state.canSubmit)
  }

  @Test
  fun aFailingRepository_failsToLoad_andRetryingRecovers() = runTest {
    events.failure = IllegalStateException("offline")
    openForm()
    assertTrue(state.loadFailed)

    events.failure = null
    viewModel.loadEvent()
    advanceUntilIdle()

    assertFalse(state.loadFailed)
    assertEquals("Local Food Drive", state.event?.title)
  }

  @Test
  fun editingFields_updatesStateWithoutValidating() = runTest {
    openForm()

    viewModel.onTitleChange("A")
    viewModel.onDescriptionChange("B")
    viewModel.onDayChange(eventDay)
    viewModel.onStartTimeChange(LocalTime.of(20, 0))

    assertEquals("A", state.title)
    assertEquals("B", state.description)
    assertEquals(LocalTime.of(20, 0), state.startTime)
    assertTrue(state.errors.isEmpty())
  }

  @Test
  fun teams_canBeSelectedAndResetToGeneral_butAnUnknownOneIsIgnored() = runTest {
    openForm()
    assertNull(state.teamId)

    viewModel.onTeamChange("bar")
    assertEquals("bar", state.teamId)

    viewModel.onTeamChange("unknown")
    assertEquals("bar", state.teamId)

    viewModel.onTeamChange(null)
    assertNull(state.teamId)
  }

  @Test
  fun theOrganizer_choosesAmongEveryTeamOfTheEventOrGeneral() = runTest {
    openForm()

    assertEquals(teams, state.teams)
    assertTrue(state.canChooseGeneral)
    assertNull(state.teamId)
    assertFalse(state.notAllowed)
  }

  @Test
  fun aManager_choosesOnlyAmongTheTeamsTheyManage_withOneSelected() = runTest {
    userId = managerId
    openForm()

    assertEquals(listOf(TeamOption("logistics", "Logistics")), state.teams)
    assertFalse(state.canChooseGeneral)
    assertEquals("logistics", state.teamId)
    assertFalse(state.notAllowed)
    assertTrue(state.canSubmit)
  }

  @Test
  fun aManager_cannotSwitchToGeneralOrToATeamTheyDoNotManage() = runTest {
    userId = managerId
    openForm()

    viewModel.onTeamChange(null)
    viewModel.onTeamChange("bar")

    assertEquals("logistics", state.teamId)
  }

  @Test
  fun aManager_createsTheMissionForTheirTeam() = runTest {
    userId = managerId
    openForm()
    viewModel.onTitleChange("Unload the truck")
    viewModel.onDescriptionChange("Bring the crates to the storage room.")
    viewModel.onStartTimeChange(LocalTime.of(11, 0))
    viewModel.onEndTimeChange(LocalTime.of(12, 0))

    viewModel.save()
    advanceUntilIdle()

    assertEquals("logistics", missions.created.single().teamId)
  }

  @Test
  fun aUserWhoIsNeitherOrganizerNorManager_isNotAllowed() = runTest {
    userId = "volunteer-1"
    openForm()

    assertTrue(state.notAllowed)
    assertFalse(state.loadFailed)
    assertTrue(state.teams.isEmpty())
    assertFalse(state.canSubmit)
    viewModel.onTitleChange("Sneaky")
    viewModel.save()
    advanceUntilIdle()
    assertTrue(missions.created.isEmpty())
  }

  @Test
  fun nobodySignedIn_isNotAllowed() = runTest {
    userId = null
    openForm()

    assertTrue(state.notAllowed)
    assertFalse(state.canSubmit)
  }

  @Test
  fun failingToLoadTheTeams_failsToLoad_andRetryingRecovers() = runTest {
    teamRepository.failure = IllegalStateException("offline")
    openForm()
    assertTrue(state.loadFailed)
    assertFalse(state.canSubmit)

    teamRepository.failure = null
    viewModel.loadEvent()
    advanceUntilIdle()

    assertFalse(state.loadFailed)
    assertEquals(teams, state.teams)
  }

  @Test
  fun retrying_keepsTheSelectedTeamWhenItIsStillOffered() = runTest {
    openForm()
    viewModel.onTeamChange("bar")

    viewModel.loadEvent()
    advanceUntilIdle()

    assertEquals("bar", state.teamId)
  }

  @Test
  fun volunteersNeeded_startsAtOneAndNeverGoesBelow() = runTest {
    openForm()
    assertEquals(1, state.volunteersNeeded)

    viewModel.onDecreaseVolunteers()
    assertEquals(1, state.volunteersNeeded)

    viewModel.onIncreaseVolunteers()
    viewModel.onIncreaseVolunteers()
    assertEquals(3, state.volunteersNeeded)

    viewModel.onDecreaseVolunteers()
    assertEquals(2, state.volunteersNeeded)
  }

  @Test
  fun save_withEmptyForm_reportsEveryMissingField() = runTest {
    openForm()

    viewModel.save()

    assertEquals(
        setOf(
            MissionFormError.TITLE_EMPTY,
            MissionFormError.DESCRIPTION_EMPTY,
            MissionFormError.START_MISSING,
        ),
        state.errors,
    )
    assertTrue(missions.created.isEmpty())
  }

  @Test
  fun submit_withPersistentErrors_requestsFocusAgain() = runTest {
    openForm()
    assertEquals(0, state.rejectedSubmissions)
    viewModel.save()
    assertEquals(1, state.rejectedSubmissions)

    viewModel.onTitleChange("Logistics")
    assertEquals(1, state.rejectedSubmissions)
    assertTrue(state.errors.isNotEmpty())

    viewModel.save()
    assertEquals(2, state.rejectedSubmissions)
    viewModel.save()
    assertEquals(3, state.rejectedSubmissions)
  }

  @Test
  fun save_withoutEndTime_reportsIt() = runTest {
    openForm()
    viewModel.onTitleChange("Sort")
    viewModel.onDescriptionChange("Sort the products")
    viewModel.onStartTimeChange(LocalTime.of(14, 0))

    viewModel.save()

    assertEquals(setOf(MissionFormError.END_MISSING), state.errors)
  }

  @Test
  fun onEndTimeChange_equalToTheStart_showsTheErrorAtOnce() = runTest {
    openForm()
    viewModel.onStartTimeChange(LocalTime.of(14, 0))

    viewModel.onEndTimeChange(LocalTime.of(14, 0))

    // Before any submit: the empty title and description still wait for it.
    assertEquals(setOf(MissionFormError.END_NOT_AFTER_START), state.errors)
    assertEquals(MissionFormError.END_NOT_AFTER_START, state.errorFor(MissionFormField.SCHEDULE))
  }

  @Test
  fun onEndTimeChange_fixingTheSlot_clearsTheErrorAtOnce() = runTest {
    openForm()
    viewModel.onStartTimeChange(LocalTime.of(14, 0))
    viewModel.onEndTimeChange(LocalTime.of(14, 0))

    viewModel.onEndTimeChange(LocalTime.of(15, 30))

    assertTrue(state.errors.isEmpty())
  }

  @Test
  fun onEndTimeChange_outsideTheEventHours_showsTheErrorAtOnce() = runTest {
    openForm()
    viewModel.onStartTimeChange(LocalTime.of(17, 0))

    // The event ends at 18:00.
    viewModel.onEndTimeChange(LocalTime.of(19, 0))

    assertEquals(setOf(MissionFormError.OUTSIDE_EVENT), state.errors)
  }

  @Test
  fun onDayChange_toTheDayTheClocksSkipTheStart_showsTheErrorAtOnce() = runTest {
    events = StubEventRepository(nightEvent)
    openForm()
    viewModel.onStartTimeChange(LocalTime.of(2, 30))
    viewModel.onEndTimeChange(LocalTime.of(3, 15))

    // The day is chosen last: the slot is checked against it at once, before any submit.
    viewModel.onDayChange(clocksForward)

    assertEquals(setOf(MissionFormError.SKIPPED_BY_CLOCK_CHANGE), state.errors)
  }

  @Test
  fun onStartTimeChange_withoutTheEnd_showsNoErrorYet() = runTest {
    openForm()

    viewModel.onStartTimeChange(LocalTime.of(14, 0))

    // A missing end waits for the submit, like any field left empty.
    assertTrue(state.errors.isEmpty())
  }

  @Test
  fun save_endingWhenItStarts_reportsIt() = runTest {
    openForm()
    fillValidForm()
    viewModel.onEndTimeChange(LocalTime.of(14, 0))

    viewModel.save()

    assertEquals(setOf(MissionFormError.END_NOT_AFTER_START), state.errors)
    assertEquals(MissionFormError.END_NOT_AFTER_START, state.errorFor(MissionFormField.SCHEDULE))
  }

  @Test
  fun save_endingBeforeItStarts_endsTheNextDayWithinTheEvent() = runTest {
    openForm()
    fillValidForm()
    viewModel.onStartTimeChange(LocalTime.of(17, 0))
    viewModel.onEndTimeChange(LocalTime.of(9, 0))

    assertTrue(state.endsNextDay)
    viewModel.save()

    // 17:00 to 09:00 the next morning overflows an event ending at 18:00 the same day.
    assertEquals(setOf(MissionFormError.OUTSIDE_EVENT), state.errors)
    assertTrue(missions.created.isEmpty())
  }

  @Test
  fun save_crossingMidnightWithinANightEvent_createsTheMissionUntilTheNextDay() = runTest {
    // A festival night, 21 June 18:00 to 22 June 03:00.
    events =
        StubEventRepository(
            event.copy(
                startAt = eventDay.plusDays(1).atTime(18, 0).atZone(zone).toInstant(),
                endAt = eventDay.plusDays(2).atTime(3, 0).atZone(zone).toInstant(),
            )
        )
    openForm()
    fillValidForm()
    viewModel.onStartTimeChange(LocalTime.of(22, 0))
    viewModel.onEndTimeChange(LocalTime.of(2, 0))

    viewModel.save()
    advanceUntilIdle()

    assertTrue(state.errors.isEmpty())
    val mission = missions.created.single()
    assertEquals(eventDay.plusDays(1).atTime(22, 0).atZone(zone).toInstant(), mission.startAt)
    assertEquals(eventDay.plusDays(2).atTime(2, 0).atZone(zone).toInstant(), mission.endAt)
  }

  @Test
  fun save_inTheHourTheClocksSkip_reportsItOnTheTimes() = runTest {
    events = StubEventRepository(nightEvent)
    openForm()
    fillValidForm()
    viewModel.onDayChange(clocksForward)
    viewModel.onStartTimeChange(LocalTime.of(2, 30))
    viewModel.onEndTimeChange(LocalTime.of(3, 15))

    viewModel.save()
    advanceUntilIdle()

    // 02:30 is stored as 03:30, after the 03:15 end, which the repository refuses.
    assertEquals(setOf(MissionFormError.SKIPPED_BY_CLOCK_CHANGE), state.errors)
    assertEquals(
        MissionFormError.SKIPPED_BY_CLOCK_CHANGE,
        state.errorFor(MissionFormField.SCHEDULE),
    )
    assertNull(state.saveFailure)
    assertTrue(missions.created.isEmpty())

    // The skipped hour itself, stored as a slot of no duration.
    viewModel.onStartTimeChange(LocalTime.of(2, 0))
    viewModel.onEndTimeChange(LocalTime.of(3, 0))

    assertEquals(setOf(MissionFormError.SKIPPED_BY_CLOCK_CHANGE), state.errors)
  }

  @Test
  fun save_overTheNightTheClocksGoForward_createsTheMission() = runTest {
    events = StubEventRepository(nightEvent)
    openForm()
    fillValidForm()
    viewModel.onStartTimeChange(LocalTime.of(23, 0))
    viewModel.onEndTimeChange(LocalTime.of(4, 0))

    viewModel.save()
    advanceUntilIdle()

    // Five hours on the clock, four of real time: both times exist, so the slot stands.
    assertTrue(state.errors.isEmpty())
    val mission = missions.created.single()
    assertEquals(clocksForward.minusDays(1).atTime(23, 0).atZone(zone).toInstant(), mission.startAt)
    assertEquals(clocksForward.atTime(4, 0).atZone(zone).toInstant(), mission.endAt)
  }

  @Test
  fun save_startingInTheSkippedHour_reportsItEvenWhenTheSlotWouldStore() = runTest {
    events = StubEventRepository(nightEvent)
    openForm()
    fillValidForm()
    viewModel.onDayChange(clocksForward)
    viewModel.onStartTimeChange(LocalTime.of(2, 30))
    viewModel.onEndTimeChange(LocalTime.of(4, 0))

    viewModel.save()
    advanceUntilIdle()

    // 02:30 is stored as 03:30, so this would be kept as half an hour of the 90 minutes
    // asked for: a slot the repositories accept, and the form still refuses.
    assertEquals(setOf(MissionFormError.SKIPPED_BY_CLOCK_CHANGE), state.errors)
    assertTrue(missions.created.isEmpty())
  }

  @Test
  fun save_endingInTheSkippedHour_createsTheMission() = runTest {
    events = StubEventRepository(nightEvent)
    openForm()
    fillValidForm()
    viewModel.onStartTimeChange(LocalTime.of(23, 0))
    viewModel.onEndTimeChange(LocalTime.of(2, 30))

    viewModel.save()
    advanceUntilIdle()

    // Only the end is skipped, which moves it to 03:30 without shortening the slot.
    assertTrue(state.errors.isEmpty())
    val mission = missions.created.single()
    assertEquals(clocksForward.minusDays(1).atTime(23, 0).atZone(zone).toInstant(), mission.startAt)
    assertEquals(clocksForward.atTime(3, 30).atZone(zone).toInstant(), mission.endAt)
  }

  @Test
  fun endsNextDay_isFalseUntilBothTimesAreSetAndTheEndIsEarlier() = runTest {
    openForm()
    assertFalse(state.endsNextDay)

    viewModel.onStartTimeChange(LocalTime.of(22, 0))
    assertFalse(state.endsNextDay)

    viewModel.onEndTimeChange(LocalTime.of(23, 0))
    assertFalse(state.endsNextDay)

    viewModel.onEndTimeChange(LocalTime.of(1, 0))
    assertTrue(state.endsNextDay)
  }

  @Test
  fun save_withTooLongTitleAndDescription_reportsThem() = runTest {
    openForm()
    fillValidForm()
    // Surrounding blanks are trimmed before counting, so they alone cannot make a text too long.
    viewModel.onTitleChange(" " + "a".repeat(AddMissionUiState.TITLE_MAX_LENGTH) + " ")
    viewModel.onDescriptionChange("b".repeat(AddMissionUiState.DESCRIPTION_MAX_LENGTH))

    viewModel.save()
    advanceUntilIdle()
    assertTrue(state.errors.isEmpty())

    openForm()
    fillValidForm()
    viewModel.onTitleChange("a".repeat(AddMissionUiState.TITLE_MAX_LENGTH + 1))
    viewModel.onDescriptionChange("b".repeat(AddMissionUiState.DESCRIPTION_MAX_LENGTH + 1))

    viewModel.save()

    assertEquals(
        setOf(MissionFormError.TITLE_TOO_LONG, MissionFormError.DESCRIPTION_TOO_LONG),
        state.errors,
    )
  }

  @Test
  fun save_outsideTheEventHours_reportsIt() = runTest {
    openForm()
    fillValidForm()
    viewModel.onStartTimeChange(LocalTime.of(17, 0))
    viewModel.onEndTimeChange(LocalTime.of(18, 30))

    viewModel.save()

    assertEquals(setOf(MissionFormError.OUTSIDE_EVENT), state.errors)
  }

  @Test
  fun save_onAnotherDay_reportsIt() = runTest {
    openForm()
    fillValidForm()
    viewModel.onDayChange(eventDay.plusDays(1))

    viewModel.save()

    assertEquals(setOf(MissionFormError.OUTSIDE_EVENT), state.errors)
  }

  @Test
  fun save_exactlyOnTheEventBounds_isAccepted() = runTest {
    openForm()
    fillValidForm()
    viewModel.onStartTimeChange(LocalTime.of(10, 0))
    viewModel.onEndTimeChange(LocalTime.of(18, 0))

    viewModel.save()
    advanceUntilIdle()

    assertTrue(state.errors.isEmpty())
    assertEquals(1, missions.created.size)
  }

  @Test
  fun afterAFailedSubmit_errorsFollowEveryEdit() = runTest {
    openForm()
    viewModel.save()
    assertTrue(MissionFormError.TITLE_EMPTY in state.errors)

    viewModel.onTitleChange("Sort")

    assertFalse(MissionFormError.TITLE_EMPTY in state.errors)
    assertTrue(MissionFormError.DESCRIPTION_EMPTY in state.errors)
  }

  @Test
  fun save_withValidForm_createsTheMission() = runTest {
    openForm()
    fillValidForm()

    viewModel.save()
    assertTrue(state.isSaving)
    advanceUntilIdle()

    val expected =
        Mission(
            id = missions.created.single().id,
            eventId = "event-1",
            title = "Sort the food donations",
            description = "Sort the products and check the expiry dates.",
            teamId = "logistics",
            volunteersNeeded = 3,
            startAt = eventDay.atTime(14, 0).atZone(zone).toInstant(),
            endAt = eventDay.atTime(15, 30).atZone(zone).toInstant(),
            createdAt = now,
        )
    assertEquals(listOf(expected), missions.created)
    assertEquals(expected, state.savedMission)
    assertFalse(state.isSaving)
    assertNull(state.saveFailure)
    assertFalse(state.savedOffline)
  }

  @Test
  fun save_offline_leavesWithTheMissionSavedOnThePhone() = runTest {
    openForm()
    fillValidForm()
    missions.offline = true

    viewModel.save()
    advanceUntilIdle()

    // Kept on the phone until the connection is back: saved, not failed. The listeners see it
    // pending, while the form has the mission it wrote.
    assertEquals(missions.created.single().copy(pending = false), state.savedMission)
    assertTrue(state.savedOffline)
    assertNull(state.saveFailure)
    assertFalse(state.isSaving)
    assertFalse(state.canSubmit)
  }

  @Test
  fun save_retryAfterAFailure_keepsTheSameId() = runTest {
    val sentIds = mutableListOf<String>()
    val failingOnce =
        object : MissionRepository by missions {
          override suspend fun createMission(mission: Mission): Saved<Mission> {
            sentIds += mission.id
            if (sentIds.size == 1) throw MissionRepositoryException.Unknown()
            return missions.createMission(mission)
          }
        }
    viewModel =
        AddMissionViewModel(
            event.id,
            failingOnce,
            events,
            teamRepository,
            candidates,
            { userId },
            clock,
        )
    advanceUntilIdle()
    fillValidForm()

    viewModel.save()
    advanceUntilIdle()
    assertNotNull(state.saveFailure)
    viewModel.save()
    advanceUntilIdle()

    // The first write may still reach the backend: the retry overwrites it rather than adding one.
    assertEquals(2, sentIds.size)
    assertTrue(sentIds.first().isNotBlank())
    assertEquals(sentIds.first(), sentIds.last())
    assertEquals(sentIds.first(), missions.created.single().id)
  }

  @Test
  fun save_withGeneral_createsAMissionWithoutTeam() = runTest {
    openForm()
    fillValidForm()
    viewModel.onTeamChange(null)

    viewModel.save()
    advanceUntilIdle()

    assertNull(missions.created.single().teamId)
  }

  @Test
  fun save_isIgnoredWhileSaving() = runTest {
    openForm()
    fillValidForm()

    viewModel.save()
    viewModel.save()
    advanceUntilIdle()

    assertEquals(1, missions.created.size)
  }

  @Test
  fun save_isIgnoredAfterSuccess() = runTest {
    openForm()
    fillValidForm()

    viewModel.save()
    advanceUntilIdle()
    assertFalse(state.canSubmit)
    // A second tap before the screen is left must not create the mission twice.
    viewModel.save()
    advanceUntilIdle()

    assertEquals(1, missions.created.size)
  }

  @Test
  fun onSaveHandled_marksTheSavedMissionAsHandled() = runTest {
    openForm()
    fillValidForm()
    viewModel.save()
    advanceUntilIdle()
    assertFalse(state.savedMissionHandled)

    viewModel.onSaveHandled()

    assertTrue(state.savedMissionHandled)
  }

  @Test
  fun openingTheForm_loadsWhoMayBeAssignedToTheSelectedTeam() = runTest {
    openForm()

    // The organizer starts on "General".
    assertEquals(listOf(AssigneeOption("eva", "Eva", shifts = null)), state.assignees.candidates)
    assertFalse(state.assignees.isLoading)

    userId = managerId
    openForm()

    // A manager starts on the team they manage.
    assertEquals(listOf("ana", "ben", "cleo"), state.assignees.candidates.map { it.id })
  }

  @Test
  fun changingTheTeam_clearsTheSelectionAndLoadsItsCandidates() = runTest {
    openForm()
    viewModel.onTeamChange("logistics")
    advanceUntilIdle()
    viewModel.onToggleAssignee("ana")
    assertEquals(listOf("ana"), state.assignees.selectedIds)

    viewModel.onTeamChange("bar")
    assertTrue("the new team's candidates are loading", state.assignees.isLoading)
    advanceUntilIdle()

    assertEquals(emptyList<String>(), state.assignees.selectedIds)
    assertEquals(listOf(AssigneeOption("dan", "Dan", shifts = null)), state.assignees.candidates)
  }

  @Test
  fun onTeamChange_beforeThePreviousTeamLoads_ignoresItsAnswer() = runTest {
    val answer = CompletableDeferred<List<AssigneeOption>>()
    logisticsAnswer = answer
    openForm()

    viewModel.onTeamChange("logistics")
    viewModel.onTeamChange("bar")
    advanceUntilIdle()
    answer.complete(listOf(AssigneeOption("ana", "Ana", shifts = null)))
    advanceUntilIdle()

    assertEquals(listOf(AssigneeOption("dan", "Dan", shifts = null)), state.assignees.candidates)
  }

  @Test
  fun selectingTheSameTeamAgain_keepsTheSelection() = runTest {
    openForm()
    viewModel.onTeamChange("logistics")
    advanceUntilIdle()
    viewModel.onToggleAssignee("ana")

    viewModel.onTeamChange("logistics")
    advanceUntilIdle()

    assertEquals(listOf("ana"), state.assignees.selectedIds)
  }

  @Test
  fun toggleAssignee_picksNoMorePeopleThanNeeded() = runTest {
    openForm()
    viewModel.onTeamChange("logistics")
    advanceUntilIdle()

    viewModel.onToggleAssignee("ana")
    viewModel.onToggleAssignee("ben")
    assertEquals("one person is needed", listOf("ana"), state.assignees.selectedIds)

    viewModel.onIncreaseVolunteers()
    viewModel.onToggleAssignee("ben")
    viewModel.onToggleAssignee("ana")
    assertEquals(listOf("ben"), state.assignees.selectedIds)
  }

  @Test
  fun decreaseVolunteers_neverGoesBelowThePeopleAssigned() = runTest {
    openForm()
    viewModel.onTeamChange("logistics")
    advanceUntilIdle()
    repeat(2) { viewModel.onIncreaseVolunteers() }
    viewModel.onToggleAssignee("ana")
    viewModel.onToggleAssignee("ben")

    repeat(3) { viewModel.onDecreaseVolunteers() }

    assertEquals(2, state.volunteersNeeded)
    assertEquals(2, state.minVolunteers)
  }

  @Test
  fun save_savesThePeoplePicked() = runTest {
    openForm()
    fillValidForm()
    advanceUntilIdle()
    viewModel.onToggleAssignee("cleo")
    viewModel.onToggleAssignee("ana")

    viewModel.save()
    advanceUntilIdle()

    assertEquals(listOf("cleo", "ana"), missions.created.single().assigneeIds)
  }

  /**
   * A mission recorded once it is over keeps the people picked, so they show in its attendance: the
   * app allows it on purpose, as the rules do (#1122). From its very end, where it is completed.
   */
  @Test
  fun save_ofAMissionEndingNow_keepsThePeoplePicked() = runTest {
    saveWithAnaAt(eventDay.atTime(15, 30).atZone(zone).toInstant())

    assertEquals(listOf("ana"), missions.created.single().assigneeIds)
  }

  @Test
  fun save_ofAMissionAlreadyOver_keepsThePeoplePicked() = runTest {
    saveWithAnaAt(eventDay.plusDays(1).atTime(9, 0).atZone(zone).toInstant())

    assertEquals(listOf("ana"), missions.created.single().assigneeIds)
    assertTrue(state.errors.isEmpty())
  }

  /**
   * Fills the form for 14:00 to 15:30 with Ana, and saves it with the clock at [at], for the form
   * and for the repository alike, so the mission is completed when it is created.
   */
  private fun TestScope.saveWithAnaAt(at: Instant) {
    val clockAt = Clock.fixed(at, zone)
    missions = FakeMissionRepository(clockAt)
    viewModel =
        AddMissionViewModel(
            event.id,
            missions,
            events,
            teamRepository,
            candidates,
            { userId },
            clockAt,
        )
    advanceUntilIdle()
    fillValidForm()
    advanceUntilIdle()
    viewModel.onToggleAssignee("ana")
    viewModel.save()
    advanceUntilIdle()
    val created = missions.created.single()
    assertTrue(isCompleted(created.completed, created.endAt, at))
  }

  /** Opens the form with Ana free from 14:00 to 16:00 only, and fills it for 14:00 to 15:30. */
  private fun TestScope.openFormWithAnaFreeFromTwoToFour() {
    val shift = TimeSlot(at(14), at(16))
    logisticsAnswer =
        CompletableDeferred(
            listOf(
                AssigneeOption("ana", "Ana", shifts = listOf(shift)),
                AssigneeOption("ben", "Ben", shifts = null),
            )
        )
    openForm()
    fillValidForm()
    advanceUntilIdle()
  }

  private fun at(hour: Int) = eventDay.atTime(hour, 0).atZone(zone).toInstant()

  @Test
  fun toggleAssignee_outsideTheirShifts_isIgnored() = runTest {
    openFormWithAnaFreeFromTwoToFour()
    viewModel.onEndTimeChange(LocalTime.of(17, 0))

    viewModel.onToggleAssignee("ana")
    viewModel.onToggleAssignee("ben")

    assertEquals(listOf("ben"), state.assignees.selectedIds)
  }

  @Test
  fun save_withSomeoneOutsideTheirShifts_isRefusedUntilUnpicked() = runTest {
    openFormWithAnaFreeFromTwoToFour()
    viewModel.onToggleAssignee("ana")
    assertEquals(listOf("ana"), state.assignees.selectedIds)
    viewModel.onEndTimeChange(LocalTime.of(17, 0))
    assertTrue("not before the first save", state.errors.isEmpty())

    viewModel.save()
    advanceUntilIdle()

    assertEquals(setOf(MissionFormError.ASSIGNEE_OUTSIDE_SHIFTS), state.errors)
    assertTrue(missions.created.isEmpty())

    viewModel.onToggleAssignee("ana")
    assertTrue(state.errors.isEmpty())
    viewModel.save()
    advanceUntilIdle()

    assertEquals(emptyList<String>(), missions.created.single().assigneeIds)
  }

  @Test
  fun save_withTheTimeMovedBackIntoTheirShifts_savesThem() = runTest {
    openFormWithAnaFreeFromTwoToFour()
    viewModel.onToggleAssignee("ana")
    viewModel.onEndTimeChange(LocalTime.of(17, 0))
    viewModel.save()

    viewModel.onEndTimeChange(LocalTime.of(16, 0))
    assertTrue(state.errors.isEmpty())
    viewModel.save()
    advanceUntilIdle()

    assertEquals(listOf("ana"), missions.created.single().assigneeIds)
  }

  @Test
  fun changingTheTeam_clearsTheErrorOfWhoWasPicked() = runTest {
    openFormWithAnaFreeFromTwoToFour()
    viewModel.onToggleAssignee("ana")
    viewModel.onEndTimeChange(LocalTime.of(17, 0))
    viewModel.save()
    assertEquals(setOf(MissionFormError.ASSIGNEE_OUTSIDE_SHIFTS), state.errors)

    viewModel.onTeamChange("bar")
    advanceUntilIdle()

    assertTrue(state.errors.isEmpty())
  }

  @Test
  fun candidatesLoadedAfterTheTime_areCheckedAgainstIt() = runTest {
    val answer = CompletableDeferred<List<AssigneeOption>>()
    logisticsAnswer = answer
    openForm()
    fillValidForm()
    advanceUntilIdle()

    answer.complete(listOf(AssigneeOption("ana", "Ana", shifts = listOf(TimeSlot(at(10), at(12))))))
    advanceUntilIdle()
    viewModel.onToggleAssignee("ana")

    assertEquals(emptyList<String>(), state.assignees.selectedIds)
  }

  @Test
  fun save_withNobodyPicked_savesAMissionWithoutAssignees() = runTest {
    openForm()
    fillValidForm()
    advanceUntilIdle()

    viewModel.save()
    advanceUntilIdle()

    assertEquals(emptyList<String>(), missions.created.single().assigneeIds)
  }

  @Test
  fun candidatesFailure_isReportedAndCanBeRetried() = runTest {
    candidatesFailure = IllegalStateException("offline")
    openForm()

    assertTrue(state.assignees.loadFailed)
    assertFalse(state.assignees.isLoading)

    candidatesFailure = null
    viewModel.retryLoadAssignees()
    advanceUntilIdle()

    assertFalse(state.assignees.loadFailed)
    assertEquals(listOf(AssigneeOption("eva", "Eva", shifts = null)), state.assignees.candidates)
  }

  @Test
  fun factory_createsAViewModelForTheEvent() = runTest {
    viewModel =
        AddMissionViewModel.factory(
                event.id,
                missions,
                events,
                teamRepository,
                candidates,
                { userId },
                clock,
            )
            .create(AddMissionViewModel::class.java, CreationExtras.Empty)
    advanceUntilIdle()

    assertEquals("Local Food Drive", state.event?.title)
    assertEquals(teams, state.teams)
  }

  @Test
  fun save_whenTheRepositoryFails_reportsItUntilShown() = runTest {
    openForm()
    fillValidForm()
    missions.failure = IllegalStateException("offline")

    viewModel.save()
    advanceUntilIdle()
    val failure = state.saveFailure

    assertTrue(checkNotNull(failure).retryable)
    assertFalse(state.isSaving)
    assertNull(state.savedMission)

    // Its Snackbar stays while the user types.
    viewModel.onTitleChange("Sort the donations")
    assertSame(failure, state.saveFailure)
  }

  @Test
  fun onErrorShown_forgetsTheFailureAndKeepsWhatWasTyped() = runTest {
    openForm()
    fillValidForm()
    val typed = state
    missions.failure = IllegalStateException("offline")
    viewModel.save()
    advanceUntilIdle()

    viewModel.onErrorShown()

    assertNull(state.saveFailure)
    assertEquals(typed.title, state.title)
    assertEquals(typed.description, state.description)
    assertEquals(typed.day, state.day)
    assertEquals(typed.startTime, state.startTime)
    assertEquals(typed.endTime, state.endTime)
    assertTrue(state.canSubmit)
  }

  @Test
  fun save_retriedAfterAFailure_addsTheMission() = runTest {
    openForm()
    fillValidForm()
    missions.failure = IllegalStateException("offline")
    viewModel.save()
    advanceUntilIdle()

    // Retry, as the Snackbar does once it is gone.
    viewModel.onErrorShown()
    missions.failure = null
    viewModel.save()
    advanceUntilIdle()

    assertNull(state.saveFailure)
    assertNotNull(state.savedMission)
  }

  @Test
  fun save_failingAgainAfterRetry_reportsANewFailure() = runTest {
    openForm()
    fillValidForm()
    missions.failure = IllegalStateException("offline")
    viewModel.save()
    advanceUntilIdle()
    val first = state.saveFailure

    viewModel.onErrorShown()
    viewModel.save()
    advanceUntilIdle()

    assertNotNull(state.saveFailure)
    assertNotSame(first, state.saveFailure)
  }

  /**
   * Types [address] and chooses [position] on the map, as the user does; the event must be loaded.
   */
  private fun fillLocation(address: String, position: GeoPosition) {
    viewModel.onAddressChange(address)
    pick(position)
  }

  /** Picks [position] on the map, as a drag of it coming to rest under the pin does. */
  private fun pick(position: GeoPosition) = viewModel.onLocationPicked(position)

  @Test
  fun save_withoutLocation_createsAMissionThatIsNotGeoTimed() = runTest {
    openForm()
    fillValidForm()

    viewModel.save()
    advanceUntilIdle()

    assertNull(missions.created.single().location)
  }

  @Test
  fun save_withLocation_createsAGeoTimedMission() = runTest {
    openForm()
    fillValidForm()
    fillLocation("  Grand Place, Lille ", LILLE)

    viewModel.save()
    advanceUntilIdle()

    assertEquals(MissionLocation("Grand Place, Lille", LILLE), missions.created.single().location)
  }

  @Test
  fun save_withAnAddressAndNoPoint_placesTheMissionByItsAddress() = runTest {
    openForm()
    fillValidForm()
    viewModel.onAddressChange("  Grand Place, Lille ")

    viewModel.save()
    advanceUntilIdle()

    assertEquals(MissionLocation("Grand Place, Lille"), missions.created.single().location)
    assertTrue(state.errors.isEmpty())
  }

  @Test
  fun save_offline_withAnAddressAndNoPoint_keepsItOnThePhone() = runTest {
    openForm()
    fillValidForm()
    viewModel.onAddressChange("Grand Place, Lille")
    missions.offline = true

    viewModel.save()
    advanceUntilIdle()

    assertEquals(MissionLocation("Grand Place, Lille"), missions.created.single().location)
    assertTrue(state.savedOffline)
    assertNull(state.saveFailure)
  }

  @Test
  fun save_withAPlaceAndNoAddress_asksForTheAddress() = runTest {
    openForm()
    fillValidForm()
    pick(LILLE)

    viewModel.save()
    advanceUntilIdle()

    assertEquals(setOf(MissionFormError.ADDRESS_MISSING), state.errors)
    assertTrue(missions.created.isEmpty())
  }

  @Test
  fun clearLocation_afterAFailedSubmit_removesTheMissingAddressError() = runTest {
    openForm()
    fillValidForm()
    pick(LILLE)
    viewModel.save()
    assertTrue(MissionFormError.ADDRESS_MISSING in state.errors)

    viewModel.onClearLocation()

    assertTrue(state.errors.isEmpty())
  }

  /** The event of the form, held at [position]. */
  private fun eventAt(position: GeoPosition) {
    events = StubEventRepository(event.copy(location = EventLocation("Grand Place", position)))
  }

  @Test
  fun openForm_withAnEventOnTheMap_givesTheMapItsPlace() = runTest {
    eventAt(LILLE)
    openForm()

    // The map opens there while the mission has no point of its own.
    assertEquals(LILLE, state.eventPosition)
    assertNull(state.position)
  }

  @Test
  fun locationPicked_setsThePoint() = runTest {
    openForm()

    pick(OUCHY)

    assertEquals(OUCHY, state.position)
  }

  @Test
  fun locationPicked_onAnotherPoint_changesThePlaceAndKeepsTheAddress() = runTest {
    openForm()
    fillLocation("Grand Place, Lille", LILLE)

    pick(OUCHY)

    assertEquals(OUCHY, state.position)
    assertEquals("Grand Place, Lille", state.address)
  }

  @Test
  fun locationPicked_afterASubmit_asksForTheAddress() = runTest {
    openForm()
    viewModel.save()
    assertTrue(state.errors.isNotEmpty())

    pick(OUCHY)

    // The form is revalidated as for any other change: a point needs an address.
    assertTrue(MissionFormError.ADDRESS_MISSING in state.errors)
  }

  @Test
  fun locationPicked_whileSaving_isIgnored() = runTest {
    openForm()
    fillValidForm()
    fillLocation("Grand Place, Lille", LILLE)
    viewModel.save()
    assertTrue(state.isSaving)

    // A drag still settling as the save starts, then Remove tapped before the map is disabled.
    pick(OUCHY)
    viewModel.onClearLocation()
    advanceUntilIdle()

    assertEquals(LILLE, state.position)
    assertEquals(MissionLocation("Grand Place, Lille", LILLE), missions.created.single().location)
  }

  @Test
  fun clearLocation_removesThePointAndKeepsTheAddress() = runTest {
    openForm()
    fillValidForm()
    fillLocation("Grand Place, Lille", LILLE)

    viewModel.onClearLocation()

    assertEquals("Grand Place, Lille", state.address)
    assertNull(state.position)
    viewModel.save()
    advanceUntilIdle()
    assertEquals(MissionLocation("Grand Place, Lille"), missions.created.single().location)
  }

  @Test
  fun clearLocationThenTheAddress_addsAMissionWithoutALocation() = runTest {
    openForm()
    fillValidForm()
    fillLocation("Grand Place, Lille", LILLE)

    viewModel.onClearLocation()
    viewModel.onAddressChange(" ")

    viewModel.save()
    advanceUntilIdle()
    assertNull(missions.created.single().location)
  }

  @Test
  fun save_afterPicking_savesThePickedPosition() = runTest {
    openForm()
    fillValidForm()
    viewModel.onAddressChange("Ouchy, Lausanne")
    pick(OUCHY)

    viewModel.save()
    advanceUntilIdle()

    assertEquals(
        MissionLocation("Ouchy, Lausanne", GeoPosition(46.5069, 6.6266)),
        missions.created.single().location,
    )
  }

  @Test
  fun save_overlappingAMissionOfTheSameTeam_reportsTheConflictAndClearsOnEdit() = runTest {
    val existing =
        missions
            .createMission(
                Mission(
                    eventId = "event-1",
                    title = "Unload the trucks",
                    description = "Unload the donations.",
                    teamId = "logistics",
                    volunteersNeeded = 2,
                    startAt = eventDay.atTime(15, 0).atZone(zone).toInstant(),
                    endAt = eventDay.atTime(16, 0).atZone(zone).toInstant(),
                    location = MissionLocation("Grand Place, Lille", GeoPosition(50.6366, 3.0635)),
                    createdAt = now,
                )
            )
            .value
    openForm()
    fillValidForm()
    fillLocation("Grand Place, Lille", LILLE)

    viewModel.save()
    advanceUntilIdle()

    assertEquals(
        MissionConflict(
            title = "Unload the trucks",
            start = LocalDateTime.of(eventDay, LocalTime.of(15, 0)),
            end = LocalDateTime.of(eventDay, LocalTime.of(16, 0)),
        ),
        state.conflict,
    )
    assertNull(state.saveFailure)
    assertFalse(state.isSaving)
    assertNull(state.savedMission)
    assertEquals(listOf(existing), missions.created)

    viewModel.onTeamChange("bar")
    assertNull(state.conflict)
    viewModel.save()
    advanceUntilIdle()
    assertEquals(2, missions.created.size)
  }

  @Test
  fun eventPeriod_containsOnlySlotsWithinIt() {
    val period =
        EventPeriod(
            title = "Festival",
            start = LocalDateTime.of(2027, 7, 21, 18, 0),
            end = LocalDateTime.of(2027, 7, 22, 2, 0),
        )

    assertTrue(period.contains(at(21, 18, 0), at(21, 23, 0)))
    assertTrue(period.contains(at(21, 23, 0), at(22, 2, 0)))
    assertTrue(period.contains(at(22, 0, 30), at(22, 2, 0)))
    assertFalse(period.contains(at(21, 17, 0), at(21, 19, 0)))
    assertFalse(period.contains(at(22, 1, 0), at(22, 3, 0)))
  }

  @Test
  fun missionSlot_putsAnEarlierEndOnTheNextDay() {
    val day = LocalDate.of(2027, 7, 21)

    assertEquals(
        at(21, 14, 0) to at(21, 15, 30),
        missionSlot(day, LocalTime.of(14, 0), LocalTime.of(15, 30)),
    )
    assertEquals(
        at(21, 22, 0) to at(22, 2, 0),
        missionSlot(day, LocalTime.of(22, 0), LocalTime.of(2, 0)),
    )
    // An equal end stays on the same day: validation reports it rather than reading 24 hours.
    assertEquals(
        at(21, 14, 0) to at(21, 14, 0),
        missionSlot(day, LocalTime.of(14, 0), LocalTime.of(14, 0)),
    )
  }

  /**
   * A mission of [teamId] on the event day, from [startHour] for an hour and a half in the hall,
   * needing 3 people, with [assigneeIds] assigned.
   */
  private suspend fun storedMission(
      vararg assigneeIds: String,
      startHour: Int = 14,
      teamId: String? = "logistics",
  ): Mission =
      missions
          .createMission(
              Mission(
                  eventId = event.id,
                  title = "Sort the food donations",
                  description = "Sort the products.",
                  teamId = teamId,
                  volunteersNeeded = 3,
                  startAt = eventDay.atTime(startHour, 0).atZone(zone).toInstant(),
                  endAt = eventDay.atTime(startHour + 1, 30).atZone(zone).toInstant(),
                  location = MissionLocation("Hall B", LILLE),
                  assigneeIds = assigneeIds.toList(),
                  createdAt = Instant.parse("2027-05-01T08:00:00Z"),
              )
          )
          .value

  /** Opens the form on the mission [missionId] and lets it load. */
  private fun TestScope.openEdit(
      missionId: String,
      clock: Clock = this@AddMissionViewModelTest.clock,
  ) {
    viewModel =
        AddMissionViewModel(
            event.id,
            missions,
            events,
            teamRepository,
            candidates,
            { userId },
            clock,
            missionId,
        )
    advanceUntilIdle()
  }

  @Test
  fun edit_prefillsTheFormWithTheMission() = runTest {
    val stored = storedMission("ana")

    openEdit(stored.id)

    assertTrue(state.isEditing)
    assertEquals("Sort the food donations", state.title)
    assertEquals("Sort the products.", state.description)
    assertEquals("logistics", state.teamId)
    assertEquals(3, state.volunteersNeeded)
    assertEquals(eventDay, state.day)
    assertEquals(LocalTime.of(14, 0), state.startTime)
    assertEquals(LocalTime.of(15, 30), state.endTime)
    assertEquals("Hall B", state.address)
    assertEquals(LILLE, state.position)
    assertEquals(1, state.assigneeCount)
  }

  @Test
  fun edit_save_updatesTheMissionWithoutCreatingOne() = runTest {
    val stored = storedMission("ana")
    openEdit(stored.id)

    viewModel.onTitleChange("Welcome the donors")
    viewModel.onEndTimeChange(LocalTime.of(16, 0))
    viewModel.save()
    advanceUntilIdle()

    val expected =
        stored.copy(
            title = "Welcome the donors",
            endAt = eventDay.atTime(16, 0).atZone(zone).toInstant(),
        )
    assertEquals(listOf(expected), missions.created)
    assertEquals(expected, state.savedMission)
  }

  @Test
  fun edit_intoTheHourTheClocksSkip_reportsItWithoutSaving() = runTest {
    events = StubEventRepository(nightEvent)
    // A clock before that night, so the mission is over for neither the form nor the fake.
    val beforeTheNight = Clock.fixed(Instant.parse("2027-03-01T10:00:00Z"), zone)
    missions = FakeMissionRepository(beforeTheNight)
    val stored =
        missions
            .createMission(
                Mission(
                    eventId = event.id,
                    title = "Close the bar",
                    description = "Clean and lock up.",
                    volunteersNeeded = 1,
                    startAt = clocksForward.minusDays(1).atTime(23, 0).atZone(zone).toInstant(),
                    endAt = clocksForward.atTime(4, 0).atZone(zone).toInstant(),
                    createdAt = Instant.parse("2027-02-01T08:00:00Z"),
                )
            )
            .value
    openEdit(stored.id, clock = beforeTheNight)

    viewModel.onDayChange(clocksForward)
    viewModel.onStartTimeChange(LocalTime.of(2, 30))
    viewModel.onEndTimeChange(LocalTime.of(3, 15))
    viewModel.save()
    advanceUntilIdle()

    assertEquals(setOf(MissionFormError.SKIPPED_BY_CLOCK_CHANGE), state.errors)
    assertNull(state.savedMission)
    assertEquals(listOf(stored), missions.created)

    // Still refused with an end the stored slot would survive, which is only shortened.
    viewModel.onEndTimeChange(LocalTime.of(4, 0))
    viewModel.save()
    advanceUntilIdle()

    assertEquals(setOf(MissionFormError.SKIPPED_BY_CLOCK_CHANGE), state.errors)
    assertNull(state.savedMission)
    assertEquals(listOf(stored), missions.created)
  }

  @Test
  fun edit_keepsTheTeamAndTheAssignees() = runTest {
    val stored = storedMission("ana")
    openEdit(stored.id)

    viewModel.onTeamChange("bar")
    viewModel.onToggleAssignee("ben")
    viewModel.save()
    advanceUntilIdle()

    assertEquals("logistics", state.teamId)
    assertEquals(listOf("ana"), missions.created.single().assigneeIds)
    assertTrue(state.assignees.selectedIds.isEmpty())
  }

  @Test
  fun edit_overlappingAnotherMission_namesThatMission() = runTest {
    // Its own title differs, so a conflict naming the edited mission would be caught.
    changed(storedMission()) { it.copy(title = "Unload the trucks") }
    val stored = storedMission(startHour = 16)
    openEdit(stored.id)

    viewModel.onStartTimeChange(LocalTime.of(14, 30))
    viewModel.onEndTimeChange(LocalTime.of(16, 0))
    viewModel.save()
    advanceUntilIdle()

    assertEquals(
        MissionConflict(
            "Unload the trucks",
            eventDay.atTime(14, 0),
            eventDay.atTime(15, 30),
        ),
        state.conflict,
    )
    assertNull(state.savedMission)
  }

  @Test
  fun edit_afterAssigneesChangedMeanwhile_keepsThem() = runTest {
    val stored = storedMission("ana")
    openEdit(stored.id)
    // Ben is assigned from the Overview while the form is open.
    missions.updateAssignees(event.id, stored.id, listOf("ana", "ben"))

    viewModel.onTitleChange("Welcome the donors")
    viewModel.save()
    advanceUntilIdle()

    val saved = missions.created.single()
    assertEquals("Welcome the donors", saved.title)
    assertEquals(listOf("ana", "ben"), saved.assigneeIds)
  }

  @Test
  fun edit_overlappingBelowTheAssignees_reportsTheConflict() = runTest {
    storedMission()
    val stored = storedMission("ana", "ben", startHour = 16)
    openEdit(stored.id)
    // Cléo is assigned meanwhile, so the need below is also too low.
    missions.updateAssignees(event.id, stored.id, listOf("ana", "ben", "cleo"))

    viewModel.onDecreaseVolunteers()
    viewModel.onStartTimeChange(LocalTime.of(14, 0))
    viewModel.onEndTimeChange(LocalTime.of(15, 30))
    viewModel.save()
    advanceUntilIdle()

    assertEquals("Sort the food donations", state.conflict?.title)
    assertNull(state.belowAssignees)
    assertNull(state.savedMission)
  }

  @Test
  fun edit_completedWhileOpenAndOverlapping_saysItIsCompleted() = runTest {
    storedMission()
    val stored = storedMission(startHour = 16)
    openEdit(stored.id)
    missions.markCompleted(event.id, stored.id)

    viewModel.onStartTimeChange(LocalTime.of(14, 0))
    viewModel.onEndTimeChange(LocalTime.of(15, 30))
    viewModel.save()
    advanceUntilIdle()

    assertTrue(state.missionCompleted)
    assertNull(state.conflict)
    assertNull(state.savedMission)
  }

  @Test
  fun edit_belowTheAssignees_reportsTheCount() = runTest {
    val stored = storedMission("ana")
    openEdit(stored.id)
    // Two more people are assigned from the Overview while the form is open.
    missions.updateAssignees(event.id, stored.id, listOf("ana", "ben", "cleo"))

    repeat(2) { viewModel.onDecreaseVolunteers() }
    viewModel.save()
    advanceUntilIdle()

    assertEquals(3, state.belowAssignees)
    assertEquals(3, state.minVolunteers)
    // Raised back to the people assigned, so the stepper starts from a valid need.
    assertEquals(3, state.volunteersNeeded)
    assertNull(state.savedMission)
  }

  @Test
  fun edit_retryLoadAssignees_loadsNothing() = runTest {
    openEdit(storedMission("ana").id)

    viewModel.retryLoadAssignees()
    advanceUntilIdle()

    // The candidates of logistics would be listed if they had been loaded.
    assertEquals(AssigneeSelection(slot = null), state.assignees)
  }

  @Test
  fun edit_decreaseVolunteers_stopsAtTheAssigneeCount() = runTest {
    openEdit(storedMission("ana", "ben").id)

    repeat(3) { viewModel.onDecreaseVolunteers() }

    assertEquals(2, state.volunteersNeeded)
  }

  @Test
  fun edit_ofAMissingMission_showsNotFound() = runTest {
    openEdit("missing")

    assertTrue(state.missionNotFound)
    assertFalse(state.canSubmit)
  }

  @Test
  fun edit_ofACompletedMission_cannotBeSaved() = runTest {
    val stored = storedMission()
    missions.markCompleted(event.id, stored.id)
    openEdit(stored.id)

    viewModel.onTitleChange("Too late")
    viewModel.save()
    advanceUntilIdle()

    assertTrue(state.missionCompleted)
    assertFalse(state.canSubmit)
    assertEquals("Sort the food donations", missions.created.single().title)
  }

  @Test
  fun edit_ofAMissionCompletedWhileOpen_saysItIsCompleted() = runTest {
    val stored = storedMission()
    openEdit(stored.id)
    assertFalse(state.missionCompleted)
    // Closed by its manager while the organizer is still editing it.
    missions.markCompleted(event.id, stored.id)

    viewModel.onTitleChange("Too late")
    viewModel.save()
    advanceUntilIdle()

    assertTrue(state.missionCompleted)
    assertNull(state.saveFailure)
    assertFalse(state.canSubmit)
    assertEquals("Sort the food donations", missions.created.single().title)
  }

  @Test
  fun edit_invalidValues_showTheFieldErrors() = runTest {
    val stored = storedMission()
    openEdit(stored.id)

    viewModel.onTitleChange(" ")
    viewModel.save()
    advanceUntilIdle()

    assertEquals(MissionFormError.TITLE_EMPTY, state.errorFor(MissionFormField.TITLE))
    assertEquals(stored, missions.created.single())
  }

  /** The event now ends at 06:00 the next day, so night missions fit in it. */
  private fun extendTheEventOverNight() {
    events =
        StubEventRepository(
            event.copy(endAt = eventDay.plusDays(1).atTime(6, 0).atZone(zone).toInstant())
        )
  }

  /** The stored mission once [change] is saved on it directly, as another device would. */
  private suspend fun changed(stored: Mission, change: (Mission) -> Mission): Mission {
    missions.updateMission(change(stored))
    return checkNotNull(missions.getMission(event.id, stored.id))
  }

  @Test
  fun edit_crossingMidnight_roundTripsUnchanged() = runTest {
    extendTheEventOverNight()
    val night =
        changed(storedMission()) {
          it.copy(
              startAt = eventDay.atTime(22, 0).atZone(zone).toInstant(),
              endAt = eventDay.plusDays(1).atTime(2, 0).atZone(zone).toInstant(),
          )
        }
    openEdit(night.id)

    viewModel.save()
    advanceUntilIdle()

    assertTrue(state.endsNextDay)
    assertEquals(listOf(night), missions.created)
  }

  @Test
  fun edit_untouchedLocation_keepsItAsStored() = runTest {
    // Spaces around the stored address are kept too, so the place is not seen as changed.
    val precise = MissionLocation(" Hall B ", GeoPosition(50.636612345, 3.063598765))
    val stored = changed(storedMission()) { it.copy(location = precise) }
    openEdit(stored.id)

    viewModel.onTitleChange("Welcome the donors")
    viewModel.save()
    advanceUntilIdle()

    assertEquals(precise, missions.created.single().location)
  }

  @Test
  fun edit_placeMoved_savesTheNewPoint() = runTest {
    val stored = storedMission()
    openEdit(stored.id)

    pick(OUCHY)
    viewModel.save()
    advanceUntilIdle()

    assertEquals(MissionLocation("Hall B", OUCHY), missions.created.single().location)
  }

  @Test
  fun edit_untouchedAddressOnlyLocation_keepsItAsStored() = runTest {
    val addressOnly = MissionLocation(" Hall B ")
    val stored = changed(storedMission()) { it.copy(location = addressOnly) }
    openEdit(stored.id)

    viewModel.onTitleChange("Welcome the donors")
    viewModel.save()
    advanceUntilIdle()

    assertEquals(addressOnly, missions.created.single().location)
  }

  @Test
  fun edit_pointRemoved_keepsTheMissionAtItsAddress() = runTest {
    val stored = storedMission()
    openEdit(stored.id)

    viewModel.onClearLocation()
    viewModel.save()
    advanceUntilIdle()

    assertEquals(MissionLocation("Hall B"), missions.created.single().location)
  }

  @Test
  fun edit_pointAddedToAnAddress_savesBoth() = runTest {
    val stored = changed(storedMission()) { it.copy(location = MissionLocation("Hall B")) }
    openEdit(stored.id)

    pick(OUCHY)
    viewModel.save()
    advanceUntilIdle()

    assertEquals(MissionLocation("Hall B", OUCHY), missions.created.single().location)
  }

  @Test
  fun edit_addressChanged_savesItWithTheSamePoint() = runTest {
    val stored = storedMission()
    openEdit(stored.id)

    viewModel.onAddressChange(" Hall C ")
    viewModel.save()
    advanceUntilIdle()

    assertEquals(MissionLocation("Hall C", LILLE), missions.created.single().location)
  }

  @Test
  fun edit_ofADayLongMission_cannotBeSaved() = runTest {
    extendTheEventOverNight()
    val dayLong =
        changed(storedMission()) {
          it.copy(
              startAt = eventDay.atTime(10, 0).atZone(zone).toInstant(),
              endAt = eventDay.plusDays(1).atTime(10, 0).atZone(zone).toInstant(),
          )
        }

    openEdit(dayLong.id)

    assertTrue(state.slotNotEditable)
    assertFalse(state.canSubmit)
  }

  @Test
  fun save_whenRefused_reportsAFailureWithoutRetry() = runTest {
    openForm()
    fillValidForm()
    missions.failure = MissionRepositoryException.PermissionDenied()

    viewModel.save()
    advanceUntilIdle()

    assertFalse(checkNotNull(state.saveFailure).retryable)
    assertNull(state.savedMission)
  }

  @Test
  fun edit_whenRefused_reportsAFailureWithoutRetry() = runTest {
    openEdit(storedMission().id)
    missions.failure = MissionRepositoryException.PermissionDenied()

    viewModel.save()
    advanceUntilIdle()

    assertFalse(checkNotNull(state.saveFailure).retryable)
    assertNull(state.savedMission)
  }

  @Test
  fun edit_saveFailure_reportsIt() = runTest {
    openEdit(storedMission().id)
    missions.failure = IllegalStateException("backend down")

    viewModel.save()
    advanceUntilIdle()

    assertNotNull(state.saveFailure)
    assertNull(state.savedMission)
  }

  @Test
  fun edit_offline_saysItNeedsAConnectionAndClearsOnEdit() = runTest {
    openEdit(storedMission().id)
    missions.failure = MissionRepositoryException.Unavailable()

    viewModel.save()
    advanceUntilIdle()

    assertTrue(state.needsConnection)
    assertNull(state.saveFailure)
    assertNull(state.savedMission)
    assertTrue(state.canSubmit)

    viewModel.onTitleChange("Welcome the donors")
    assertFalse(state.needsConnection)
  }

  @Test
  fun edit_saveAfterNeedingAConnection_clearsIt() = runTest {
    openEdit(storedMission().id)
    missions.failure = MissionRepositoryException.Unavailable()
    viewModel.save()
    advanceUntilIdle()

    missions.failure = null
    viewModel.save()
    advanceUntilIdle()

    assertFalse(state.needsConnection)
    assertNotNull(state.savedMission)
  }

  @Test
  fun edit_missionDeletedMeanwhile_showsNotFound() = runTest {
    openEdit(storedMission().id)
    missions.failure = MissionRepositoryException.NotFound()

    viewModel.save()
    advanceUntilIdle()

    assertTrue(state.missionNotFound)
    assertFalse(state.canSubmit)
  }

  @Test
  fun edit_byTheManagerOfAnotherTeam_isNotAllowed() = runTest {
    val bar = storedMission(teamId = "bar")
    userId = managerId

    openEdit(bar.id)

    assertTrue(state.notAllowed)
    assertFalse(state.canSubmit)
  }

  @Test
  fun edit_ofAGeneralMissionByAManager_isNotAllowed() = runTest {
    // A General mission has no team, so no manager: only the organizer changes it.
    val general = storedMission(teamId = null)
    userId = managerId

    openEdit(general.id)

    assertTrue(state.notAllowed)
    assertFalse(state.canSubmit)
  }

  @Test
  fun edit_byTheManagerOfItsTeam_isAllowed() = runTest {
    val stored = storedMission()
    userId = managerId

    openEdit(stored.id)

    assertFalse(state.notAllowed)
    assertTrue(state.canSubmit)
  }

  /** [hour]:[minute] on [dayOfMonth] July 2027. */
  private fun at(dayOfMonth: Int, hour: Int, minute: Int) =
      LocalDateTime.of(2027, 7, dayOfMonth, hour, minute)

  private companion object {
    val LILLE = GeoPosition(50.6366, 3.0635)
    val OUCHY = GeoPosition(46.5069, 6.6266)
  }
}

/** [EventRepository] that only knows [event]; setting [failure] makes every call throw it. */
private class StubEventRepository(private val event: Event) : EventRepository {

  var failure: Exception? = null

  override suspend fun createEvent(event: Event, teams: List<Team>): Event =
      throw UnsupportedOperationException()

  override suspend fun getEvent(eventId: String): Event? {
    failure?.let { throw it }
    return event.takeIf { it.id == eventId }
  }

  override suspend fun getEventByJoinCode(joinCode: String): Event? =
      throw UnsupportedOperationException()

  override suspend fun getEventsByOrganizer(organizerId: String): List<Event> =
      throw UnsupportedOperationException()

  override suspend fun deleteEvent(eventId: String) = throw UnsupportedOperationException()

  override suspend fun getDeletedEvents(userId: String) = throw UnsupportedOperationException()

  override suspend fun removeDeletedEvent(userId: String, eventId: String) =
      throw UnsupportedOperationException()

  override suspend fun removeAllDeletedEvents(userId: String) =
      throw UnsupportedOperationException()
}
